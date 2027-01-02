package com.av123.video.ui.components

import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.av123.video.LocalTabActive
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 骨架屏波纹占位：浅灰底 + 循环扫过的高亮微光带，用于封面加载中 / 无封面时的空白占位。
 * 颜色取自主题 onSurface，浅色/深色模式均适配；图片加载完成后会覆盖在其上。
 */
@Composable
fun Modifier.shimmerPlaceholder(): Modifier {
    val isTabActive = LocalTabActive.current
    val baseColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    if (!isTabActive) {
        // 隐藏 Tab 或被浮层遮盖时跳过无限动画，仅保留静态占位底色
        return this.drawWithContent {
            drawRect(color = baseColor)
            drawContent()
        }
    }
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = Motion.SKELETON_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerProgress"
    )
    val highlightColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    return this.drawWithContent {
        drawRect(color = baseColor)
        val w = size.width
        // 高光带从左侧外扫入、向右移出
        val startX = -w + progress * w * 2f
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, highlightColor, Color.Transparent),
                start = Offset(startX, 0f),
                end = Offset(startX + w, 0f)
            )
        )
        drawContent()
    }
}

@Composable
private fun VideoCoverImage(
    video: Video,
    modifier: Modifier = Modifier,
    onLoaded: () -> Unit,
    onFailed: () -> Unit
) {
    val context = LocalContext.current
    var useFallbackCover by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(false) }
    val activeCoverUrl = when {
        useFallbackCover && video.fallbackCoverUrl.isNotBlank() -> video.fallbackCoverUrl
        video.coverUrl.isNotBlank() -> video.coverUrl
        else -> video.fallbackCoverUrl
    }
    if (activeCoverUrl.isNotBlank()) {
        val model = remember(
            activeCoverUrl,
            video.fallbackCoverUrl,
            video.code,
            video.id,
            video.siteId,
            video.isCoverResolvedFromPeer,
            video.isManualCover,
            useFallbackCover
        ) {
            CoverCacheManager.buildCardImageRequest(
                context = context,
                rawCoverUrl = activeCoverUrl,
                fallbackCoverUrl = if (useFallbackCover) "" else video.fallbackCoverUrl,
                codeOrId = video.code.ifBlank { video.id },
                isStandard123 = CoverCacheManager.isStandard123Cover(video) && !useFallbackCover,
                isManualCover = video.isManualCover
            )
        }
        AsyncImage(
            model = model,
            contentDescription = video.title,
            contentScale = ContentScale.Fit,
            onSuccess = { onLoaded() },
            onError = {
                if (!useFallbackCover &&
                    video.fallbackCoverUrl.isNotBlank() &&
                    video.fallbackCoverUrl != activeCoverUrl
                ) {
                    useFallbackCover = true
                } else {
                    onFailed()
                }
            },
            modifier = modifier
        )
    } else {
        LaunchedEffect(activeCoverUrl) {
            onFailed()
        }
    }
}

/**
 * 视频封面：有 coverUrl 用 Coil 加载网络图片，加载中显示波纹占位，无封面或加载失败时停在静态底色。
 */
@Composable
fun VideoCover(
    video: Video,
    modifier: Modifier = Modifier,
    ratio: Float = CoverUrlPolicy.aspectRatioForSite(video.siteId)
) {
    val hasCover = video.coverUrl.isNotBlank() || video.fallbackCoverUrl.isNotBlank()
    var imageLoaded by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(false) }
    var imageFailed by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(!hasCover) }
    val placeholderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    Box(
        modifier = modifier
            .aspectRatio(ratio)
            .clip(
                RoundedCornerShape(
                    topStart = AppShapes.CompactRadius,
                    topEnd = AppShapes.CompactRadius
                )
            )
            .then(
                when {
                    imageLoaded || imageFailed -> Modifier.background(placeholderColor)
                    else -> Modifier.shimmerPlaceholder()
                }
            )
    ) {
        VideoCoverImage(
            video = video,
            modifier = Modifier.fillMaxSize(),
            onLoaded = { imageLoaded = true },
            onFailed = { imageFailed = true }
        )
        if (video.qualityBadge.isNotBlank()) {
            QualityBadge(
                text = video.qualityBadge,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            )
        }
        if (video.durationText.isNotBlank()) {
            DurationBadge(
                text = video.durationText,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
            )
        }
    }
}

/** 角标专用紧凑圆角与配色（HD 仿 Guru 网页 `.k4` 比例；时长胶囊沿用 `AppShapes.Small` 保持圆润） */
private val QualityBadgeShape = RoundedCornerShape(2.5.dp)
private val DurationBadgeShape = AppShapes.Small
private val QualityBadgeBorderColor = Color(0xFFFFCB00)
private val QualityBadgeBgColor = Color(0xFF262626)
private val QualityBadgeTextColor = Color(0xFFFFDD55)
private val OverlayBadgeBgColor = Color.Black.copy(alpha = 0.60f)

/**
 * 封面上的清晰度角标：
 * - `"1080p"` / `"HD"` 仿 Guru 网页 `.k4` 样式（深炭底 + 明黄描边 + 明黄加粗 `HD` 文字，
 *   纯静态布局无模糊/着色器/动画，整体尺寸收紧至约 20.5×13.5dp，比例贴合原站 49:32）；
 * - 其他文本沿用与时长角标一致的深色半透小角标。
 */
@Composable
fun QualityBadge(text: String, modifier: Modifier = Modifier) {
    val isHdBadge = text.equals("1080p", ignoreCase = true) ||
        text.equals("HD", ignoreCase = true)
    if (isHdBadge) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .defaultMinSize(minWidth = 20.5.dp, minHeight = 13.5.dp)
                .clip(QualityBadgeShape)
                .background(QualityBadgeBgColor)
                .border(1.1.dp, QualityBadgeBorderColor, QualityBadgeShape)
                .padding(horizontal = 3.5.dp, vertical = 1.5.dp)
        ) {
            Text(
                text = "HD",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 8.5.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.2.sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle = LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.Both
                    )
                ),
                color = QualityBadgeTextColor,
                maxLines = 1
            )
        }
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .clip(DurationBadgeShape)
                .background(OverlayBadgeBgColor)
                .padding(horizontal = 4.5.dp, vertical = 2.5.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle = LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.Both
                    )
                ),
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

/** 封面上的时长角标（三站统一紧凑深色半透样式，与右上角 HD 徽章视觉高度协调） */
@Composable
fun DurationBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(DurationBadgeShape)
            .background(OverlayBadgeBgColor)
            .padding(horizontal = 4.5.dp, vertical = 2.5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Medium,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(
                    alignment = LineHeightStyle.Alignment.Center,
                    trim = LineHeightStyle.Trim.Both
                )
            ),
            color = Color.White,
            maxLines = 1
        )
    }
}

/** 带按压缩放反馈的卡片外壳；[onLongClick] 非空时长按卡片触发（用于封面预览） */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PressableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    anchorBoundsProvider: (() -> Rect?)? = null,
    shape: Shape = AppShapes.Compact,
    defaultElevation: Dp = 2.dp,
    pressedElevation: Dp = 6.dp,
    /** false = 内容直接落在页面底色上（视频卡），不画卡片底与阴影 */
    surface: Boolean = true,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val haptics = rememberAppHaptics()
    val previewAnchorState = LocalPreviewAnchorState.current
    val cardBoundsRef = remember { PreviewBoundsRef() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = Motion.PressSpring,
        label = "cardScale"
    )
    ElevatedCard(
        modifier = modifier
            .then(
                if (onLongClick != null && previewAnchorState != null && anchorBoundsProvider == null) {
                    Modifier.onGloballyPositioned { coords ->
                        cardBoundsRef.value = coords.boundsInRoot()
                    }
                } else {
                    Modifier
                }
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
                // 长按封面打开预览属有后果操作；普通点卡进详情保持静默
                onLongClick = onLongClick?.let { callback ->
                    {
                        haptics.confirm()
                        if (previewAnchorState != null) {
                            val resolvedBounds = anchorBoundsProvider?.invoke() ?: cardBoundsRef.value
                            previewAnchorState.record(resolvedBounds)
                        }
                        callback()
                    }
                }
            ),
        shape = shape,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (surface) appCardContainerColor() else Color.Transparent
        ),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = if (surface) defaultElevation else 0.dp,
            pressedElevation = if (surface) pressedElevation else 0.dp
        ),
        content = { content() }
    )
}

/** 网格视频卡片；[onLongClick] 非空时长按封面触发预览 */
@Composable
fun VideoGridCard(
    video: Video,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null
) {
    PressableCard(
        onClick = onClick,
        modifier = modifier,
        onLongClick = onLongClick
    ) {
        VideoCover(video = video, modifier = Modifier.fillMaxWidth())
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            val multiLine = video.code.isBlank()
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleSmall,
                minLines = if (multiLine && !isDefaultClusterSite(video.siteId)) 2 else 1,
                maxLines = if (multiLine) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            VideoMetaLine(video)
        }
    }
}

/**
 * 单列行（128dp 封面在左）：标题两行、下面接同一行观看数/发布时间。
 * 外壳与网格卡共用 [PressableCard]，圆角、按压反馈、卡片底一致。
 */
@Composable
fun VideoListRow(
    video: Video,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null
) {
    val previewAnchorState = LocalPreviewAnchorState.current
    val coverBoundsRef = remember { PreviewBoundsRef() }
    PressableCard(
        onClick = onClick,
        modifier = modifier,
        onLongClick = onLongClick,
        anchorBoundsProvider = if (onLongClick != null && previewAnchorState != null) {
            { coverBoundsRef.value }
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.Top
        ) {
            val hasCover = video.coverUrl.isNotBlank() || video.fallbackCoverUrl.isNotBlank()
            var imageLoaded by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(false) }
            var imageFailed by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(!hasCover) }
            val placeholderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
            Box(
                modifier = Modifier
                    .width(128.dp)
                    .aspectRatio(CoverUrlPolicy.aspectRatioForSite(video.siteId))
                    .then(
                        if (onLongClick != null && previewAnchorState != null) {
                            Modifier.onGloballyPositioned { coords ->
                                coverBoundsRef.value = coords.boundsInRoot()
                            }
                        } else {
                            Modifier
                        }
                    )
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        when {
                            imageLoaded || imageFailed -> Modifier.background(placeholderColor)
                            else -> Modifier.shimmerPlaceholder()
                        }
                    )
            ) {
                VideoCoverImage(
                    video = video,
                    modifier = Modifier.fillMaxSize(),
                    onLoaded = { imageLoaded = true },
                    onFailed = { imageFailed = true }
                )
                if (video.qualityBadge.isNotBlank()) {
                    QualityBadge(
                        text = video.qualityBadge,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                    )
                }
                if (video.durationText.isNotBlank()) {
                    DurationBadge(
                        text = video.durationText,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.titleSmall,
                    // 3 行：85dp 封面旁边可容纳 3×18sp 标题 + 元信息行，
                    // 行高由文字撑到约 92dp，封面仍顶部对齐
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                VideoMetaLine(video)
            }
        }
    }
}

/**
 * 横向列表用的紧凑卡片；[onLongClick] 非空时长按封面触发预览。
 * [progress] 非 null（0f..1f）时在底部显示播放进度条，用于“继续观看”。
 */
@Composable
fun VideoCompactCard(
    video: Video,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 168.dp,
    onLongClick: (() -> Unit)? = null,
    progress: Float? = null
) {
    PressableCard(
        onClick = onClick,
        modifier = modifier.width(width),
        onLongClick = onLongClick
    ) {
        VideoCover(video = video, modifier = Modifier.fillMaxWidth())
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            val multiLine = video.code.isBlank()
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleSmall,
                minLines = if (multiLine && !isDefaultClusterSite(video.siteId)) 2 else 1,
                maxLines = if (multiLine) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            VideoMetaLine(video)
            if (progress != null && progress > 0f) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                    gapSize = 0.dp,
                    drawStopIndicator = {}
                )
            }
        }
    }
}

@Composable
internal fun VideoMetaLine(video: Video) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val viewsText = video.viewsCompactDisplay
        if (viewsText.isNotBlank()) {
            MetaIcon(AppIcons.VisibilityOutline)
            Spacer(Modifier.width(3.dp))
            MetaText(viewsText)
        }
        val timeText = video.publishedAgo.ifBlank {
            if (video.year > 0) video.year.toString() else ""
        }
        if (timeText.isNotBlank()) {
            if (viewsText.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                MetaText("·")
                Spacer(Modifier.width(6.dp))
            }
            MetaIcon(AppIcons.ScheduleOutline)
            Spacer(Modifier.width(3.dp))
            MetaText(timeText, Modifier.weight(1f))
        }
    }
}

/** 副标题行内的小图标：眼睛=观看数，时钟=发布时间，颜色随副标题文字 */
@Composable
internal fun MetaIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(14.dp)
    )
}

/** 副标题行内的文字片段 */
@Composable
internal fun MetaText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** 首页精选大图卡片 */
@Composable
fun FeaturedCard(
    video: Video,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    PressableCard(
        onClick = onClick,
        modifier = modifier,
        shape = AppShapes.ExtraLarge,
        defaultElevation = 8.dp,
        pressedElevation = 12.dp
    ) {
        Box {
            val hasCover = video.coverUrl.isNotBlank() || video.fallbackCoverUrl.isNotBlank()
            var imageLoaded by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(false) }
            var imageFailed by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(!hasCover) }
            val placeholderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(CoverUrlPolicy.aspectRatioForSite(video.siteId))
                    .then(
                        when {
                            imageLoaded -> Modifier
                            imageFailed -> Modifier.background(placeholderColor)
                            else -> Modifier.shimmerPlaceholder()
                        }
                    )
            ) {
                VideoCoverImage(
                    video = video,
                    modifier = Modifier.fillMaxSize(),
                    onLoaded = { imageLoaded = true },
                    onFailed = { imageFailed = true }
                )
            }
            // 底部信息渐变遮罩
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.45f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.72f)
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
            ) {
                Text(
                    text = video.category,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f))
                        .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 区块标题：左侧标题文字；右侧可选操作（对应网页区块右上角的
 * "查看全部 →"链接），[actionText] 非空且 [onActionClick] 非空时才显示。
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium
        )
        if (actionText != null && onActionClick != null) {
            TextButton(
                onClick = onActionClick,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.labelLarge
                )
                Icon(
                    imageVector = AppIcons.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .size(16.dp)
                )
            }
        }
    }
}
