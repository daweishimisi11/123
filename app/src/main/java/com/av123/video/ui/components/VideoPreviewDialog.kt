package com.av123.video.ui.components

import com.av123.video.ui.components.player.describePlaybackError
import com.av123.video.ui.components.player.recordPlaybackErrorLog
import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import android.graphics.Path
import android.graphics.RectF
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.view.View
import android.view.ViewOutlineProvider
import coil.compose.AsyncImage
import com.av123.video.R
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.ui.lock.LocalAppLockState
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion

/** 纯引用容器：记录卡片/封面最新根坐标而不触发组合期状态更新（保护滚动热路径） */
internal class PreviewBoundsRef {
    var value: Rect? = null
}

/**
 * 记录最近一次长按触发预览的封面/卡片在根坐标系中的矩形，
 * 供 [VideoPreviewDialog] 做连续展开起点使用。
 */
class PreviewAnchorState {
    var boundsInRoot: Rect? = null
        private set

    fun record(bounds: Rect?) {
        boundsInRoot = bounds?.takeIf { it.isValidForPreviewAnchor() }
    }

    fun clear() {
        boundsInRoot = null
    }
}

val LocalPreviewAnchorState = staticCompositionLocalOf<PreviewAnchorState?> { null }

internal data class PreviewExpandTransform(
    val translationX: Float,
    val translationY: Float,
    val scaleX: Float,
    val scaleY: Float,
    val alpha: Float
)

internal fun Rect.isValidForPreviewAnchor(): Boolean {
    return left.isFinite() &&
        top.isFinite() &&
        right.isFinite() &&
        bottom.isFinite() &&
        width > 0f &&
        height > 0f
}

/**
 * 计算预览弹窗从 [sourceBounds] 展开至居中目标 [targetBounds] 的逐帧变换。
 * - 使用等比缩放避免视频画面与圆角拉伸畸变；
 * - 允许弹簧轻微过冲（[0f..1.15f]）作用于位移与缩放，透明度始终钳制在 [0f..1f]；
 * - 无有效锚点时自动回退为中心 0.86f -> 1f 缩放淡入；
 * - 锚点存在但目标尚未完成首帧布局时保持透明，避免先在屏幕中心闪一帧。
 */
internal fun computePreviewExpandTransform(
    sourceBounds: Rect?,
    targetBounds: Rect?,
    progress: Float
): PreviewExpandTransform {
    val motionP = if (progress.isFinite()) progress.coerceIn(0f, 1.15f) else 1f
    val visualP = motionP.coerceIn(0f, 1f)
    val hasSource = sourceBounds?.isValidForPreviewAnchor() == true
    val hasTarget = targetBounds?.isValidForPreviewAnchor() == true

    if (!hasSource) {
        val fallbackScale = 0.86f + 0.14f * motionP
        return PreviewExpandTransform(
            translationX = 0f,
            translationY = 0f,
            scaleX = fallbackScale,
            scaleY = fallbackScale,
            alpha = visualP
        )
    }

    if (!hasTarget) {
        return PreviewExpandTransform(
            translationX = 0f,
            translationY = 0f,
            scaleX = 1f,
            scaleY = 1f,
            alpha = if (visualP >= 1f) 1f else 0f
        )
    }

    val startScale = (sourceBounds.width / targetBounds.width).coerceIn(0.22f, 1.2f)
    val startTx = sourceBounds.center.x - targetBounds.center.x
    val startTy = sourceBounds.center.y - targetBounds.center.y
    val scale = startScale + (1f - startScale) * motionP
    // 起手即保持较清晰不透明度，快速升至 1f，避免卡片飞行前半程发虚不明显
    val alpha = if (visualP <= 0f) 0f else (0.35f + 0.65f * (visualP / 0.22f).coerceIn(0f, 1f))
    return PreviewExpandTransform(
        translationX = startTx * (1f - motionP),
        translationY = startTy * (1f - motionP),
        scaleX = scale,
        scaleY = scale,
        alpha = alpha
    )
}

/**
 * 封面长按预览弹窗：静音、循环自动播放网页 data-preview 指向的预览视频
 * （主流视频站 hover 预览的同款交互）。
 *
 * 注意：预览地址虽以 .png 结尾，服务器实际返回的是 mp4 内容（隐式 mp4），
 * 因此 MediaItem 显式声明 [MimeTypes.VIDEO_MP4]，强制走 progressive 提取器，
 * 避免按扩展名推断异常。播放器为弹窗内独立实例，关闭即释放，
 * 与详情页的共享播放器互不影响。
 *
 * 交互：点击遮罩外区域关闭弹窗；点击预览视频本身通过 [onVideoClick]
 * 进入对应播放页；提供 [sourceBounds] 时从封面区域连续展开。
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPreviewDialog(
    video: Video,
    onDismiss: () -> Unit,
    onVideoClick: (Video) -> Unit,
    sourceBounds: Rect? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val appLockState = LocalAppLockState.current
    val isAppLocked = appLockState?.unlocked == false
    val isLockedOrPending = appLockState?.isLockedOrPendingRelock() == true
    val motionEnabled = rememberSystemMotionEnabled()
    val frozenSourceBounds = remember(video.siteId, video.id, video.previewUrl) {
        sourceBounds?.takeIf { it.isValidForPreviewAnchor() }
    }

    val player = remember(video.previewUrl) {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            // 地址以 .png 结尾但实为 mp4 内容（隐式 mp4），显式声明 MIME 走 progressive
            val mediaItem = androidx.media3.common.MediaItem.Builder()
                .setUri(video.previewUrl)
                .setMimeType(MimeTypes.VIDEO_MP4)
                .build()
            setMediaItem(mediaItem)
            volume = 0f // 预览静音自动播放
            repeatMode = Player.REPEAT_MODE_ALL
            prepare()
            playWhenReady = !isAppLocked
        }
    }

    // 生命周期与锁屏联动：切后台/锁屏暂停，仅未锁定回前台或解锁后恢复；关闭弹窗时释放播放器
    var wasPlayingBeforePause by remember(player) { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, player, appLockState) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    if (!isAppLocked) {
                        wasPlayingBeforePause = player.playWhenReady
                    }
                    player.playWhenReady = false
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingBeforePause && appLockState?.isLockedOrPendingRelock() != true) {
                        player.playWhenReady = true
                        wasPlayingBeforePause = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
        }
    }
    LaunchedEffect(isAppLocked, player) {
        if (isAppLocked) {
            if (player.playWhenReady) {
                wasPlayingBeforePause = true
                player.playWhenReady = false
            }
        } else if (wasPlayingBeforePause) {
            player.playWhenReady = true
            wasPlayingBeforePause = false
        }
    }

    var playbackState by remember(player) { mutableIntStateOf(player.playbackState) }
    var playerError by remember(player) { mutableStateOf<PlaybackException?>(player.playerError) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
            }

            override fun onPlayerErrorChanged(e: PlaybackException?) {
                playerError = e
                if (e != null) {
                    recordPlaybackErrorLog(
                        context = context.applicationContext,
                        error = e,
                        storageVideoKey = "${video.siteId}:${video.id}",
                        episodeIndex = 0,
                        playbackUrl = video.previewUrl,
                        playbackHeaders = emptyMap()
                    )
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 已迁入主 Window 内嵌浮层宿主：卡片直接实时采样根 hazeSource 折射背后画面，
    // 不再依赖独立弹窗窗口透明系统栏与外壳整窗模糊 workaround
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val overlayHazeState = LocalOverlayHazeState.current
    val glassStyle = GlassStyles.alertStyle(mode = glassMode)
    val overlayZIndex = LocalCurrentOverlayZIndex.current
    val scrimBase = if (isDarkTheme) 0.44f else 0.34f
    val targetBoundsState = remember { mutableStateOf<Rect?>(null) }
    val expandProgress = remember(video.siteId, video.id, video.previewUrl) {
        Animatable(if (motionEnabled && !isLockedOrPending) 0f else 1f)
    }

    LaunchedEffect(isLockedOrPending) {
        if (isLockedOrPending) {
            // 锁屏/待重锁瞬间立即归零并销毁预览，确保不残留任何过渡态或播放器
            expandProgress.snapTo(0f)
            onDismiss()
        }
    }

    val hasAnchor = frozenSourceBounds != null
    val targetBoundsReady = targetBoundsState.value != null
    LaunchedEffect(video.siteId, video.id, video.previewUrl, motionEnabled, isLockedOrPending, hasAnchor, targetBoundsReady) {
        if (isLockedOrPending) return@LaunchedEffect
        if (!motionEnabled) {
            expandProgress.snapTo(1f)
            return@LaunchedEffect
        }
        if (hasAnchor && !targetBoundsReady) return@LaunchedEffect
        expandProgress.animateTo(
            targetValue = 1f,
            animationSpec = if (hasAnchor) Motion.PreviewExpandSpring else Motion.PreviewExpand
        )
    }

    // 关闭外层 AppDialog 默认的 160ms 淡入，避免把从封面弹出的前段轨迹遮住
    AppDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        ),
        animateContentEnter = false
    ) {
        val isOverlayExiting = LocalOverlayIsExiting.current
        LaunchedEffect(isOverlayExiting, isLockedOrPending, motionEnabled, hasAnchor) {
            if (isOverlayExiting && !isLockedOrPending && motionEnabled && hasAnchor) {
                expandProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = OVERLAY_EXIT_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    )
                )
            }
        }
        val previewCardBody: @Composable () -> Unit = {
            Column {
                    // 预览播放区：16:9，裁剪填充（与封面一致）；
                    // 顶部两角随卡片圆角裁剪，否则视频黑底直角会顶出圆角。
                    // 点击视频本身进入对应播放页（父级 Surface 仅消费点击防关闭）。
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                            .background(Color.Black)
                            .clickable { onVideoClick(video) }
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                // 从 XML inflate：surface_type 只能通过布局属性设置，
                                // TextureView 保证圆角 outline 裁剪在 Android 12 以下也生效
                                (LayoutInflater.from(ctx)
                                    .inflate(R.layout.preview_player_view, FrameLayout(ctx), false) as PlayerView)
                                    .apply {
                                        // Compose 的 Modifier.clip 裁剪不到原生 PlayerView 画面，
                                        // 必须直接在 view 上按顶部圆角 outline 裁剪（只圆顶部两角）
                                        outlineProvider = object : ViewOutlineProvider() {
                                            override fun getOutline(view: View, viewOutline: android.graphics.Outline) {
                                                val radius = view.resources.displayMetrics.density * 20f
                                                val path = Path().apply {
                                                    addRoundRect(
                                                        RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()),
                                                        // addRoundRect 八元组顺序：左上、右上、右下、左下（各 x,y）
                                                        floatArrayOf(
                                                            radius, radius,
                                                            radius, radius,
                                                            0f, 0f,
                                                            0f, 0f
                                                        ),
                                                        Path.Direction.CW
                                                    )
                                                }
                                                viewOutline.setPath(path)
                                            }
                                        }
                                        clipToOutline = true
                                        this.player = player
                                    }
                            },
                            onRelease = { it.player = null },
                            modifier = Modifier.fillMaxSize()
                        )

                        // 加载中：缓冲转圈
                        if (playerError == null &&
                            (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_BUFFERING)
                        ) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(36.dp)
                            )
                        }

                        // 播放失败：回退展示封面
                        if (playerError != null) {
                            val previewErrDetails = remember(playerError) {
                                describePlaybackError(context, playerError, video.previewUrl)
                            }
                            if (video.coverUrl.isNotBlank()) {
                                val fallbackModel = remember(
                                    video.coverUrl,
                                    video.fallbackCoverUrl,
                                    video.code,
                                    video.id,
                                    video.siteId,
                                    video.isCoverResolvedFromPeer,
                                    video.isManualCover
                                ) {
                                    CoverCacheManager.buildCardImageRequest(
                                        context = context,
                                        rawCoverUrl = video.coverUrl,
                                        fallbackCoverUrl = video.fallbackCoverUrl,
                                        codeOrId = video.code.ifBlank { video.id },
                                        isStandard123 = CoverCacheManager.isStandard123Cover(video),
                                        isManualCover = video.isManualCover
                                    )
                                }
                                AsyncImage(
                                    model = fallbackModel,
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Text(
                                text = previewErrDetails.userMessage.ifBlank {
                                    stringResource(R.string.video_preview_unavailable)
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(horizontal = 16.dp)
                                    .clip(AppShapes.Small)
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }

                        // “预览”角标
                        Text(
                            text = stringResource(R.string.video_preview),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(10.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }

                    // 标题与元信息
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = video.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = AppIcons.PlayCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = buildList {
                                    if (video.code.isNotBlank()) add(video.code)
                                    if (video.durationText.isNotBlank()) add(video.durationText)
                                    if (video.viewsCompactDisplay.isNotBlank()) add(video.viewsCompactDisplay)
                                }.joinToString("  ·  "),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val alpha = if (isLockedOrPending) 0f else scrimBase * expandProgress.value.coerceIn(0f, 1f)
                    if (alpha > 0f) {
                        drawRect(color = Color.Black.copy(alpha = alpha))
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.Center
        ) {
            val cardModifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .onPlaced { coords ->
                    val placedBounds = coords.boundsInRoot()
                    if (placedBounds.isValidForPreviewAnchor() && targetBoundsState.value != placedBounds) {
                        targetBoundsState.value = placedBounds
                    }
                }
                .graphicsLayer {
                    if (isLockedOrPending) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val transform = computePreviewExpandTransform(
                        sourceBounds = if (motionEnabled) frozenSourceBounds else null,
                        targetBounds = targetBoundsState.value,
                        progress = expandProgress.value
                    )
                    translationX = transform.translationX
                    translationY = transform.translationY
                    scaleX = transform.scaleX
                    scaleY = transform.scaleY
                    alpha = transform.alpha
                }
                // 拦截卡片区域点击，避免点到内容时关闭弹窗
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* 消费点击 */ }

            AppGlassSheet(
                overlayHazeState = overlayHazeState,
                overlayZIndex = if (overlayZIndex > 0f) overlayZIndex else 1f,
                style = glassStyle,
                shape = AppShapes.ExtraLarge,
                modifier = cardModifier,
                elevation = GlassSurfacePresets.SheetOrDialog,
                fallbackColor = MaterialTheme.colorScheme.surface,
                fallbackTonalElevation = 6.dp,
            ) {
                previewCardBody()
            }
        }
    }
}

/**
 * 收藏 / 关注类“点亮”动效：当 [active] 由 false 变为 true 时，
 * 图标先收缩到 0.4 再冲到 1.3，最后带回弹地落回 1.0（点赞式 pop）；
 * 变为 false 时立即复位，不做动画。
 *
 * 返回当前缩放值，调用方挂在图标上即可：
 * ```
 * val scale = rememberTogglePopScale(active = isFavorite)
 * Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
 * ```
 * 初始即 active（如进页面时该内容已收藏）不会弹，只在状态翻转时触发。
 */
@Composable
fun rememberTogglePopScale(active: Boolean): Float {
    val scale = remember { Animatable(1f) }
    LaunchedEffect(active) {
        if (active) {
            scale.snapTo(0.4f)
            scale.animateTo(1.3f, animationSpec = Motion.Overlay)
            scale.animateTo(targetValue = 1f, animationSpec = Motion.PopSpring)
        } else {
            scale.snapTo(1f)
        }
    }
    return scale.value
}
