@file:OptIn(ExperimentalMaterial3Api::class)
package com.av123.video.ui.components.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import coil.compose.AsyncImage
import com.av123.video.R
import com.av123.video.data.model.Episode
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.prefs.DEFAULT_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.ui.components.AppGlassSheet
import com.av123.video.ui.components.AppPopup
import com.av123.video.ui.components.GlassSurfacePresets
import com.av123.video.ui.components.LocalCurrentOverlayZIndex
import com.av123.video.ui.components.LocalOverlayHazeState
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import dev.chrisbanes.haze.glass.SurfaceProfile
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 隔离进度读取的时间显示文本：仅此叶子节点随 200ms 轮询重组。
 */
@Composable
internal fun PlaybackTimeText(
    progressState: PlaybackProgressState,
    overridePositionMs: Long? = null
) {
    val position = overridePositionMs ?: progressState.positionMs
    val duration = progressState.durationMs
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = formatDuration(position),
            color = Color.White,
            fontSize = AppTypeScale.Label,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = " / ${formatDuration(duration)}",
            color = Color.White.copy(alpha = 0.65f),
            fontSize = AppTypeScale.Label,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false
        )
    }
}

private val DEFAULT_PROGRESS_THUMB_SIZE = DEFAULT_PROGRESS_THUMB_DIAMETER_DP.dp

/**
 * 进度条缓存分片颜色（普通自动缓存与离线缓存统一使用）：
 * 基于主题 `tertiary` 适当加深/提纯并提高不透明度，在深色播放器底栏上清晰可辨且不压过 `primary` 已播进度。
 */
@Composable
internal fun rememberPlayerCacheSegmentColor(): Color {
    val tertiary = MaterialTheme.colorScheme.tertiary
    val primary = MaterialTheme.colorScheme.primary
    return remember(tertiary, primary) {
        val enriched = lerp(tertiary, primary, 0.24f)
        val toned = if (enriched.luminance() > 0.32f) {
            lerp(enriched, Color(0xFF3E1F2B), 0.30f)
        } else {
            enriched
        }
        toned.copy(alpha = 0.88f)
    }
}

/** 略微提亮的已播进度条颜色，让已播区域的深色缓存分段对比更清晰 */
@Composable
internal fun rememberPlayerActiveTrackColor(): Color {
    val primary = MaterialTheme.colorScheme.primary
    return remember(primary) {
        lerp(primary, Color.White, 0.22f)
    }
}

/**
 * 统一绘制播放进度条上的实时内存缓冲（仅播放点前方）与分段缓存覆盖层。
 * 已播区域与未播区域的磁盘缓存分段统一使用 [cacheColor]，保持视觉同色。
 */
internal fun DrawScope.drawPlayerTrackOverlays(
    playFrac: Float,
    bufferedFraction: Float,
    cachedSlots: List<SegmentCacheState>,
    cacheColor: Color,
    bufferedColor: Color = Color.White.copy(alpha = 0.38f)
) {
    if (bufferedFraction > playFrac) {
        val startX = playFrac * size.width
        val width = (bufferedFraction - playFrac) * size.width
        drawRect(
            color = bufferedColor,
            topLeft = Offset(startX, 0f),
            size = Size(width = width, height = size.height)
        )
    }
    if (cachedSlots.isNotEmpty()) {
        val count = cachedSlots.size
        val slotW = size.width / count.toFloat()
        cachedSlots.forEachIndexed { index, state ->
            if (state != SegmentCacheState.UNCACHED) {
                val startX = index * slotW
                drawRect(
                    color = cacheColor,
                    topLeft = Offset(startX, 0f),
                    size = Size(
                        width = (slotW + 0.5f).coerceAtLeast(1f),
                        height = size.height
                    )
                )
            }
        }
    }
}

/** 按候选顺序选取首位非空、非占位符且未加载失败的女优头像 URL */
internal fun resolveActressThumbAvatarUrl(
    enabled: Boolean,
    candidateAvatarUrls: List<String>,
    failedUrls: Set<String>
): String? {
    if (!enabled) return null
    return candidateAvatarUrls.firstOrNull { url ->
        url !in failedUrls && isUsableAvatarUrl(url)
    }
}

/** 计算进度条圆点（默认圆点或女优头像）当前应呈现的直径（dp） */
@Composable
internal fun rememberProgressThumbSize(
    showingAvatar: Boolean,
    avatarSizeDp: Int,
    isDragging: Boolean,
    dragZoomEnabled: Boolean,
    isMiniBar: Boolean = false
): Dp {
    val targetDp = if (!showingAvatar) {
        DEFAULT_PROGRESS_THUMB_SIZE.value
    } else if (isMiniBar) {
        // 与胶囊共用同一公式，避免轨道几何漂移导致端点错位
        resolveMiniSeekThumbDiameterDp(
            avatarSizeDp = avatarSizeDp,
            showAvatar = true,
            dragZoomEnabled = isDragging && dragZoomEnabled
        )
    } else {
        val baseDp = avatarSizeDp.toFloat()
        if (isDragging && dragZoomEnabled) baseDp * AVATAR_THUMB_DRAG_SCALE else baseDp
    }
    val animatedSize by animateDpAsState(
        targetValue = targetDp.dp,
        animationSpec = tween(durationMillis = 150),
        label = "progressThumbSize"
    )
    return animatedSize
}

/**
 * 共享进度条指示点：开启头像且存在有效非占位图片时渲染圆形白边头像，
 * 使用 [requiredSize] 保证大尺寸与拖动放大时始终保持正圆不被压扁；
 * 加载失败自动回退下一候选或恢复默认 14dp 纯白圆点。
 */
@Composable
internal fun PlayerProgressThumb(
    thumbSize: Dp,
    activeAvatarUrl: String?,
    onAvatarLoadError: (String) -> Unit,
    modifier: Modifier = Modifier,
    borderWidthDp: Float = DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP,
    previewAvatarContent: (@Composable (Modifier) -> Unit)? = null
) {
    val showPreviewAvatar = previewAvatarContent != null
    val showRemoteAvatar = !showPreviewAvatar && activeAvatarUrl != null
    if (showPreviewAvatar || showRemoteAvatar) {
        val borderDp = borderWidthDp.coerceAtLeast(0f).dp
        Box(
            modifier = modifier
                .requiredSize(thumbSize)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            if (showPreviewAvatar) {
                previewAvatarContent.invoke(Modifier.fillMaxSize())
            } else if (activeAvatarUrl != null) {
                AsyncImage(
                    model = activeAvatarUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { onAvatarLoadError(activeAvatarUrl) },
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (borderDp > 0.dp) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(borderDp, Color.White, CircleShape)
                )
            }
        }
    } else {
        Box(
            modifier = modifier
                .requiredSize(thumbSize)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerProgressSlider(
    progressState: PlaybackProgressState,
    overridePositionMs: Long? = null,
    onSeek: (Long) -> Unit,
    onDragStateChange: (Boolean) -> Unit = {},
    abLoopState: AbLoopState = AbLoopState(),
    cachedSlots: List<SegmentCacheState> = emptyList(),
    useActressAvatar: Boolean = false,
    actressAvatarUrls: List<String> = emptyList(),
    avatarSizeDp: Int = DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP,
    avatarDragZoomEnabled: Boolean = true,
    avatarBorderWidthDp: Float = DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP,
    /** 容器最小高度：竖屏传更小的值让轨道贴近下方时间行 */
    minContainerHeightDp: Dp = PLAYER_SLIDER_CONTAINER_MIN_HEIGHT_DP.dp,
    previewAvatarContent: (@Composable (Modifier) -> Unit)? = null
) {
    val position = overridePositionMs ?: progressState.positionMs
    val safeDuration = progressState.durationMs.coerceAtLeast(0L)
    val bufferedPosition = progressState.bufferedPositionMs
    val sliderPosition = if (safeDuration > 0L) {
        (position.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (safeDuration > 0L) {
        (bufferedPosition.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    var draggingValue by remember { mutableFloatStateOf(-1f) }
    // 拖动起点（归一化 0..1）：胶囊只显示相对起点的秒数，拿不到起点则隐藏而非重复绝对时间
    var dragStartValue by remember { mutableFloatStateOf(-1f) }
    val isDragging = draggingValue >= 0f
    val currentValue = if (isDragging) draggingValue else sliderPosition
    val interactionSource = remember { MutableInteractionSource() }
    val dragStateChangeCallback by rememberUpdatedState(onDragStateChange)

    var failedAvatarUrls by remember(actressAvatarUrls) { mutableStateOf(emptySet<String>()) }
    val activeAvatarUrl = remember(useActressAvatar, actressAvatarUrls, failedAvatarUrls) {
        resolveActressThumbAvatarUrl(
            enabled = useActressAvatar,
            candidateAvatarUrls = actressAvatarUrls,
            failedUrls = failedAvatarUrls
        )
    }
    val showingAvatar = useActressAvatar && (previewAvatarContent != null || activeAvatarUrl != null)
    val thumbSize = rememberProgressThumbSize(
        showingAvatar = showingAvatar,
        avatarSizeDp = avatarSizeDp,
        isDragging = isDragging,
        dragZoomEnabled = avatarDragZoomEnabled
    )
    val cacheColor = rememberPlayerCacheSegmentColor()

    // 拖动状态上抛：父层据此暂停控制层自动隐藏计时；拖动被打断或组件销毁时强制复位
    LaunchedEffect(isDragging) { dragStateChangeCallback(isDragging) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Cancel) {
                draggingValue = -1f
                dragStartValue = -1f
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { dragStateChangeCallback(false) }
    }

    // 气泡与进度条之间的间距、当前指示点半径（随默认圆点或女优头像实时同步）
    // 间距与未呼出态小胶囊共用同一常量：两处都固定「滑块上沿 + 同一 gap」，视觉才一致
    val bubbleGap = SEEK_BUBBLE_THUMB_GAP_DP.dp
    val thumbRadius = thumbSize / 2f
    val containerHeight = maxOf(
        minContainerHeightDp,
        if (showingAvatar) avatarSizeDp.dp else DEFAULT_PROGRESS_THUMB_SIZE
    )

    // material3 1.5.0 自定义 thumb/track 的 Slider 仅保留 state 重载，桥接外部受控进度
    val sliderState = rememberSliderState(currentValue, 0, 0f..1f)
    sliderState.value = currentValue

    // 自定义 Layout：Slider 正常占位测量，时间气泡按自然尺寸测量后浮于圆点/头像上方，
    // 水平跟随中心，靠近两端时夹紧在进度条内，垂直溢出不影响布局且默认不裁剪
    Layout(
        content = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(containerHeight)
            ) {
                Slider(
                    state = sliderState,
                    onValueChange = { value ->
                        if (dragStartValue < 0f) dragStartValue = sliderPosition
                        draggingValue = value
                    },
                    interactionSource = interactionSource,
                    onValueChangeFinished = {
                        if (safeDuration > 0) {
                            onSeek((draggingValue * safeDuration).toLong())
                        }
                        draggingValue = -1f
                        dragStartValue = -1f
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                    ),
                    thumb = {
                        PlayerProgressThumb(
                            thumbSize = thumbSize,
                            activeAvatarUrl = activeAvatarUrl,
                            onAvatarLoadError = { failedUrl ->
                                failedAvatarUrls = failedAvatarUrls + failedUrl
                            },
                            borderWidthDp = avatarBorderWidthDp,
                            previewAvatarContent = if (useActressAvatar) previewAvatarContent else null
                        )
                    },
                    track = { state ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            SliderDefaults.Track(
                                sliderState = state,
                                modifier = Modifier.fillMaxSize(),
                                colors = SliderDefaults.colors(
                                    activeTrackColor = rememberPlayerActiveTrackColor(),
                                    inactiveTrackColor = Color.White.copy(alpha = 0.24f)
                                ),
                                drawStopIndicator = {},
                                thumbTrackGapSize = 0.dp
                            )
                            val playFrac = currentValue.coerceIn(0f, 1f)
                            if (bufferedFraction > playFrac || cachedSlots.isNotEmpty()) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    drawPlayerTrackOverlays(
                                        playFrac = playFrac,
                                        bufferedFraction = bufferedFraction,
                                        cachedSlots = cachedSlots,
                                        cacheColor = cacheColor
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (safeDuration > 0L &&
                    (abLoopState.pointAMs != null || abLoopState.pointBMs != null)
                ) {
                    val markerColor = Color(0xFFFFD54F)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val r = thumbRadius.toPx()
                        val trackW = (size.width - r * 2f).coerceAtLeast(1f)
                        val centerY = size.height / 2f
                        val aFrac = abLoopState.pointAMs?.let {
                            (it.toFloat() / safeDuration).coerceIn(0f, 1f)
                        }
                        val bFrac = abLoopState.pointBMs?.let {
                            (it.toFloat() / safeDuration).coerceIn(0f, 1f)
                        }
                        if (aFrac != null && bFrac != null && bFrac > aFrac) {
                            val aX = r + aFrac * trackW
                            val bX = r + bFrac * trackW
                            drawRoundRect(
                                color = markerColor.copy(alpha = 0.72f),
                                topLeft = Offset(aX, centerY - 2.dp.toPx()),
                                size = Size((bX - aX).coerceAtLeast(2.dp.toPx()), 4.dp.toPx()),
                                cornerRadius = CornerRadius(2.dp.toPx())
                            )
                        }
                        val tickW = 2.5.dp.toPx()
                        val tickH = 10.dp.toPx()
                        aFrac?.let { frac ->
                            val x = r + frac * trackW - tickW / 2f
                            drawRoundRect(
                                color = markerColor,
                                topLeft = Offset(x, centerY - tickH / 2f),
                                size = Size(tickW, tickH),
                                cornerRadius = CornerRadius(tickW / 2f)
                            )
                        }
                        bFrac?.let { frac ->
                            val x = r + frac * trackW - tickW / 2f
                            drawRoundRect(
                                color = markerColor,
                                topLeft = Offset(x, centerY - tickH / 2f),
                                size = Size(tickW, tickH),
                                cornerRadius = CornerRadius(tickW / 2f)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isDragging,
                enter = fadeIn(Motion.Overlay),
                exit = fadeOut(Motion.Overlay)
            ) {
                val previewPositionMs =
                    if (safeDuration > 0) (currentValue * safeDuration).toLong() else 0L
                val dragStartMs =
                    if (dragStartValue >= 0f && safeDuration > 0) {
                        (dragStartValue * safeDuration).toLong()
                    } else {
                        previewPositionMs
                    }
                SeekTimeBubble(
                    timeText = null,
                    deltaText = formatSeekDeltaSeconds(dragStartMs, previewPositionMs)
                )
            }
        },
        measurePolicy = { measurables, constraints ->
            val sliderPlaceable = measurables[0].measure(constraints)
            val bubblePlaceable = measurables.getOrNull(1)?.measure(Constraints())
            layout(sliderPlaceable.width, sliderPlaceable.height) {
                sliderPlaceable.placeRelative(0, 0)
                bubblePlaceable?.let { bubble ->
                    if (bubble.width > 0 && bubble.height > 0) {
                        // Material3 Slider 轨道两侧内缩一个圆点半径，圆心 = radius + fraction * (w - 2r)
                        val radiusPx = thumbRadius.roundToPx()
                        val centerX = radiusPx +
                            currentValue.coerceIn(0f, 1f) * (sliderPlaceable.width - radiusPx * 2)
                        val maxBubbleX = (sliderPlaceable.width - bubble.width).coerceAtLeast(0)
                        val bubbleX = (centerX.roundToInt() - bubble.width / 2)
                            .coerceIn(0, maxBubbleX)
                        // 胶囊底边固定贴在滑块（头像/圆点）**上沿**上方 gap 处：
                        // 容器顶部到滑块上沿的距离随容器高度与头像直径变化，写死 -height - gap
                        // 会让小头像时几乎贴住、更小时直接盖住圆点。
                        val thumbTopPx = (containerHeight / 2f - thumbRadius).roundToPx()
                        val bubbleY = thumbTopPx - bubbleGap.roundToPx() - bubble.height
                        bubble.placeRelative(bubbleX, bubbleY)
                    }
                }
            }
        }
    )
}

/** 底部控制栏统一胶囊按钮：激活态（弹出对应选项卡时）高亮描边与底色 */
@Composable
internal fun PlayerControlPillButton(
    text: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = Dp.Unspecified
) {
    val shape = CircleShape
    val primary = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .then(if (maxWidth != Dp.Unspecified) Modifier.widthIn(max = maxWidth) else Modifier)
            .height(30.dp)
            .clip(shape)
            .background(
                if (active) primary.copy(alpha = 0.30f)
                else Color.White.copy(alpha = 0.14f)
            )
            .border(
                width = if (active) 1.2.dp else 0.8.dp,
                color = if (active) primary else Color.White.copy(alpha = 0.18f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (active) Color.White else Color.White.copy(alpha = 0.94f),
            fontSize = AppTypeScale.Label,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun SpeedPopupMenu(
    expanded: Boolean,
    selected: Float,
    speedOptions: List<Float> = DEFAULT_PLAYBACK_SPEEDS,
    onSelected: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val options = speedOptions.ifEmpty { DEFAULT_PLAYBACK_SPEEDS }
    AboveAnchorPopup(expanded = expanded, onDismiss = onDismiss) {
        PlayerFloatingOptionCard(
            title = stringResource(R.string.player_speed_title),
            badge = "${formatPlaybackSpeed(selected)}x",
            minWidth = 112.dp,
            maxWidth = 144.dp
        ) {
            options.forEach { speed ->
                PlayerOptionTile(
                    label = "${formatPlaybackSpeed(speed)}x",
                    selected = abs(speed - selected) < 0.001f,
                    onClick = { onSelected(speed) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
internal fun EpisodePopupMenu(
    expanded: Boolean,
    episodes: List<Episode>,
    selectedEpisodeIndex: Int,
    onSelectEpisode: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    AboveAnchorPopup(expanded = expanded, onDismiss = onDismiss) {
        PlayerFloatingOptionCard(
            title = stringResource(R.string.player_episodes),
            badge = stringResource(R.string.player_episodes_count, episodes.size),
            minWidth = 124.dp,
            maxWidth = 176.dp
        ) {
            episodes.forEachIndexed { index, episode ->
                val label = episode.name.ifBlank {
                    stringResource(R.string.detail_episode_n, index + 1)
                }
                PlayerOptionTile(
                    label = label,
                    selected = index == selectedEpisodeIndex,
                    onClick = { onSelectEpisode(index) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
internal fun TrackPopupMenu(
    expanded: Boolean,
    tracks: List<VideoTrack>,
    selected: VideoTrack?,
    activeHeight: Int = 0,
    onSelected: (VideoTrack?) -> Unit,
    onDismiss: () -> Unit,
    externalQualityOptions: List<ExternalQualityOption> = emptyList(),
    selectedExternalQualityIndex: Int = 0,
    onExternalQualitySelected: (Int) -> Unit = {}
) {
    val autoLabel = resolveAutoTrackMenuLabel(
        autoLabel = stringResource(R.string.player_track_auto),
        activeHeight = activeHeight
    )
    AboveAnchorPopup(expanded = expanded, onDismiss = onDismiss) {
        PlayerFloatingOptionCard(
            title = stringResource(R.string.player_track_title),
            minWidth = 116.dp,
            maxWidth = 168.dp
        ) {
            if (externalQualityOptions.isNotEmpty()) {
                externalQualityOptions.forEach { option ->
                    PlayerOptionTile(
                        label = option.label,
                        selected = option.index == selectedExternalQualityIndex,
                        onClick = { onExternalQualitySelected(option.index) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                PlayerOptionTile(
                    label = autoLabel,
                    selected = selected == null,
                    onClick = { onSelected(null) },
                    modifier = Modifier.fillMaxWidth()
                )
                tracks.forEach { track ->
                    PlayerOptionTile(
                        label = track.label,
                        selected = track == selected,
                        onClick = { onSelected(track) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
internal fun AbRepeatPopupMenu(
    expanded: Boolean,
    abLoopState: AbLoopState,
    onSetPointA: () -> Unit,
    onSetPointB: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val unsetLabel = stringResource(R.string.player_ab_unset)
    val badge = when {
        abLoopState.isActive -> stringResource(R.string.player_ab_badge_active)
        abLoopState.pointAMs != null -> stringResource(R.string.player_ab_badge_a)
        else -> null
    }
    AboveAnchorPopup(expanded = expanded, onDismiss = onDismiss) {
        PlayerFloatingOptionCard(
            title = stringResource(R.string.player_ab_title),
            badge = badge,
            minWidth = 152.dp,
            maxWidth = 192.dp
        ) {
            PlayerOptionTile(
                label = stringResource(R.string.player_ab_set_a),
                trailingText = abLoopState.pointAMs?.let { formatDuration(it) } ?: unsetLabel,
                selected = abLoopState.pointAMs != null,
                onClick = onSetPointA,
                modifier = Modifier.fillMaxWidth()
            )
            PlayerOptionTile(
                label = stringResource(R.string.player_ab_set_b),
                trailingText = abLoopState.pointBMs?.let { formatDuration(it) } ?: unsetLabel,
                selected = abLoopState.pointBMs != null,
                onClick = onSetPointB,
                modifier = Modifier.fillMaxWidth()
            )
            if (abLoopState.pointAMs != null || abLoopState.pointBMs != null) {
                PlayerOptionTile(
                    label = stringResource(R.string.player_ab_clear),
                    selected = false,
                    onClick = onClear,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/** 固定弹出在锚点按钮正上方、水平居中且不越界的浮层定位器，避免遮挡底部控制栏与按钮本身 */
private class AboveAnchorPopupPositionProvider(
    private val gapPx: Int,
    private val marginPx: Int
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
        val centeredX = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val x = centeredX.coerceIn(marginPx, maxX)
        val y = (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(marginPx)
        return IntOffset(x, y)
    }
}

@Composable
private fun AboveAnchorPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    if (!expanded) return
    val density = LocalDensity.current
    val positionProvider = remember(density) {
        with(density) {
            AboveAnchorPopupPositionProvider(
                gapPx = 10.dp.roundToPx(),
                marginPx = 12.dp.roundToPx()
            )
        }
    }
    AppPopup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        val visibleState = remember {
            MutableTransitionState(false).apply { targetState = true }
        }
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(Motion.Overlay) + scaleIn(Motion.Overlay, initialScale = 0.94f)
        ) {
            content()
        }
    }
}

/** 播放器底部选项卡（倍速 / 选集 / 清晰度 / A-B）共用的深色液态玻璃竖排浮卡容器 */
@Composable
private fun PlayerFloatingOptionCard(
    title: String,
    minWidth: Dp,
    maxWidth: Dp,
    badge: String? = null,
    maxHeight: Dp = 212.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val glassMode = LocalLiquidGlassMode.current
    val overlayHazeState = LocalOverlayHazeState.current
    val overlayZIndex = LocalCurrentOverlayZIndex.current
    val cardBorder = remember { BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)) }
    val darkGlassStyle = GlassStyles.tintedGlassStyle(
        containerColor = Color(0xFF15161B),
        accentColor = Color(0xFF1E2028),
        mode = glassMode,
        surfaceProfile = SurfaceProfile.Squircle,
        ultraDarkAlpha = 0.72f,
        ultraLightAlpha = 0.72f,
        standardDarkAlpha = 0.84f,
        standardLightAlpha = 0.84f
    )
    AppGlassSheet(
        overlayHazeState = overlayHazeState,
        overlayZIndex = if (overlayZIndex > 0f) overlayZIndex else 1f,
        style = darkGlassStyle,
        shape = AppShapes.Large,
        elevation = GlassSurfacePresets.Menu.copy(
            darkElevation = 12.dp,
            lightElevation = 12.dp
        ),
        fallbackColor = Color(0xF015161B),
        fallbackTonalElevation = 0.dp,
        fallbackShadowElevation = 12.dp,
        glassBorder = cardBorder,
        fallbackBorder = cardBorder,
        propagateMinConstraints = true,
        modifier = Modifier
            .widthIn(min = minWidth, max = maxWidth)
            .heightIn(max = maxHeight)
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Max)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = AppTypeScale.Label,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                if (badge != null) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = badge,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = AppTypeScale.Caption,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
            HorizontalDivider(
                thickness = 0.8.dp,
                color = Color.White.copy(alpha = 0.09f)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                content = content
            )
        }
    }
}

@Composable
private fun PlayerOptionTile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingText: String? = null
) {
    val haptics = rememberAppHaptics()
    val primary = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(
                if (selected) primary.copy(alpha = 0.26f)
                else Color.White.copy(alpha = 0.08f)
            )
            .then(
                if (selected) Modifier.border(1.2.dp, primary, shape)
                else Modifier
            )
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (trailingText != null) Arrangement.SpaceBetween else Arrangement.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.84f),
            fontSize = AppTypeScale.Label,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (trailingText != null) TextAlign.Start else TextAlign.Center
        )
        if (trailingText != null) {
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = trailingText,
                color = if (selected) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.56f),
                fontSize = AppTypeScale.Caption,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
        }
    }
}

/** 弹窗右上角通用关闭按钮 */
@Composable
internal fun PopupCloseButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(28.dp)
    ) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = stringResource(R.string.common_close),
            tint = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.size(18.dp)
        )
    }
}
