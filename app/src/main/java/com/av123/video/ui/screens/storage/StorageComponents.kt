package com.av123.video.ui.screens.storage

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.repository.CacheBreakdown
import com.av123.video.data.repository.CacheKind
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun percentText(bytes: Long, total: Long): String {
    if (bytes <= 0L || total <= 0L) return "0%"
    val percent = bytes.toDouble() / total * 100.0
    return when {
        percent >= 10.0 -> "${percent.roundToInt()}%"
        percent >= 1.0 -> String.format(Locale.ROOT, "%.1f%%", percent)
        else -> "<0.1%"
    }
}

@Composable
internal fun CacheKind.title(): String = when (this) {
    CacheKind.MEDIA -> stringResource(R.string.storage_kind_media)
    CacheKind.MP4_RANGE -> stringResource(R.string.storage_kind_mp4_range)
    CacheKind.IMAGE -> stringResource(R.string.storage_kind_image)
    CacheKind.PAGE -> stringResource(R.string.storage_kind_page)
    CacheKind.OTHER -> stringResource(R.string.storage_kind_other)
    // 新入口文案：resources 未改，沿用范围内源码常量
    CacheKind.DOWNLOADS -> MANUAL_DOWNLOAD_TITLE
}

internal fun CacheKind.icon(): ImageVector = when (this) {
    CacheKind.MEDIA -> AppIcons.PlayArrowOutline
    CacheKind.MP4_RANGE -> AppIcons.VideoLibraryOutline
    CacheKind.IMAGE -> AppIcons.ImageOutline
    CacheKind.PAGE -> AppIcons.DescriptionOutline
    CacheKind.OTHER -> AppIcons.LanguageOutline
    CacheKind.DOWNLOADS -> AppIcons.FileDownload
}

/** 手动下载入口文案（范围锁：不新增 strings.xml 条目） */
internal const val MANUAL_DOWNLOAD_TITLE = "手动下载"
internal const val MANUAL_DOWNLOAD_ENTRY_SUBTITLE = "独立存储 · 无容量上限 · 一键清理不会触碰"
internal const val MANUAL_DOWNLOAD_HINT =
    "手动下载独立存放，不计入自动缓存上限，也不会被一键清理或清理已看完删除；请从本入口逐个或批量删除。"
internal const val MANUAL_DOWNLOAD_DELETE_TITLE = "删除手动下载？"
internal const val MANUAL_DOWNLOAD_DELETE_BODY =
    "将删除《%1\$s》的 %2\$d 个已下载分片（共 %3\$s），不会影响观看历史、收藏与自动缓存。"
internal const val MANUAL_DOWNLOAD_BATCH_DELETE_TITLE = "批量删除手动下载？"
internal const val MANUAL_DOWNLOAD_BATCH_DELETE_BODY =
    "将删除已选中的 %1\$d 项手动下载（共 %2\$s），不会影响观看历史、收藏与自动缓存。"
internal const val MANUAL_DOWNLOAD_DELETE_ALL_TITLE = "删除全部手动下载？"
internal const val MANUAL_DOWNLOAD_DELETE_ALL_BODY =
    "将删除全部 %1\$d 项手动下载（共 %2\$s），不会影响观看历史、收藏与自动缓存。"
internal const val LOW_STORAGE_WARNING_BYTES = 1L * 1024L * 1024L * 1024L

internal data class DeviceStorageSpaceInfo(
    val availableBytes: Long,
    val totalBytes: Long
) {
    val isLowSpace: Boolean
        get() = availableBytes in 0L until LOW_STORAGE_WARNING_BYTES
}

internal fun readAvailableStorageSpace(dir: File): DeviceStorageSpaceInfo? = runCatching {
    val target = if (dir.exists()) dir else dir.parentFile ?: dir
    val stat = android.os.StatFs(target.absolutePath)
    DeviceStorageSpaceInfo(
        availableBytes = stat.availableBytes.coerceAtLeast(0L),
        totalBytes = stat.totalBytes.coerceAtLeast(0L)
    )
}.getOrNull()

internal fun formatAvailableSpaceNotice(info: DeviceStorageSpaceInfo): String = if (info.isLowSpace) {
    "可用空间不足（仅剩 ${formatCacheSize(info.availableBytes)}）"
} else {
    "设备可用空间 ${formatCacheSize(info.availableBytes)}"
}

/** 四类共用一套线性图标与配色：环、行首图标、图例三点一致 */
@Composable
internal fun CacheKind.shareColor(): Color {
    val primary = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    return when (this) {
        CacheKind.MEDIA -> primary
        CacheKind.MP4_RANGE -> lerp(primary, MaterialTheme.colorScheme.secondary, 0.55f)
        CacheKind.IMAGE -> lerp(primary, surface, 0.45f)
        CacheKind.PAGE -> lerp(primary, surface, 0.68f)
        // 第四类也用主题色系，避免灰图标看起来像没染色
        CacheKind.OTHER -> MaterialTheme.colorScheme.tertiary
        CacheKind.DOWNLOADS -> lerp(MaterialTheme.colorScheme.tertiary, primary, 0.35f)
    }
}

@Composable
internal fun CacheKind.subtitle(breakdown: CacheBreakdown?): String {
    if (breakdown == null) return stringResource(R.string.storage_dash)
    val total = breakdown.totalBytes
    val count = when (this) {
        CacheKind.MEDIA -> if (breakdown.mediaClearable) {
            stringResource(R.string.storage_media_sub, breakdown.mediaCount)
        } else {
            stringResource(R.string.storage_media_sub_busy, breakdown.mediaCount)
        }
        CacheKind.MP4_RANGE -> if (breakdown.mp4RangeClearable) {
            stringResource(R.string.storage_mp4_range_sub, breakdown.mp4RangeSpanCount)
        } else {
            stringResource(R.string.storage_mp4_range_sub_busy, breakdown.mp4RangeSpanCount)
        }
        CacheKind.IMAGE -> stringResource(R.string.storage_image_sub, breakdown.imageCount)
        CacheKind.PAGE -> stringResource(
            R.string.storage_page_sub,
            breakdown.pageStats.listLikeCount,
            breakdown.pageStats.detailCount
        )
        CacheKind.OTHER -> stringResource(R.string.storage_other_sub)
        CacheKind.DOWNLOADS -> "${breakdown.manualDownloadCount} 部"
    }
    // 手动下载不计入自动缓存总额，占比改用自身口径显示，避免出现 >100% 的误导数字
    if (this == CacheKind.DOWNLOADS) {
        return "$count · 独立统计"
    }
    return "$count · ${percentText(breakdown.bytesOf(this), total)}"
}

@Composable
internal fun CacheKind.hint(): String = when (this) {
    CacheKind.MEDIA -> stringResource(R.string.storage_hint_media)
    CacheKind.MP4_RANGE -> stringResource(R.string.storage_hint_mp4_range)
    CacheKind.IMAGE -> stringResource(R.string.storage_hint_image)
    CacheKind.PAGE -> stringResource(R.string.storage_hint_page)
    CacheKind.OTHER -> stringResource(R.string.storage_hint_other)
    CacheKind.DOWNLOADS -> MANUAL_DOWNLOAD_HINT
}

@Composable
internal fun StorageCard(content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Large,
        colors = CardDefaults.elevatedCardColors(containerColor = appCardContainerColor()),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(18.dp), content = content)
    }
}

/**
 * 存储总览的「手动下载」独立入口卡片：条目数、占用与箭头。
 * 与四类自动缓存并列但不参与勾选和一键清理。
 */
@Composable
internal fun ManualDownloadEntryCard(
    breakdown: CacheBreakdown?,
    onClick: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val context = LocalContext.current
    var freeSpaceInfo by remember(context) { mutableStateOf<DeviceStorageSpaceInfo?>(null) }
    LaunchedEffect(context, breakdown) {
        freeSpaceInfo = withContext(Dispatchers.IO) {
            readAvailableStorageSpace(context.filesDir)
        }
    }
    StorageCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    haptics.tick()
                    onClick()
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = AppIcons.FileDownload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = MANUAL_DOWNLOAD_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = MANUAL_DOWNLOAD_ENTRY_SUBTITLE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val currentFreeSpace = freeSpaceInfo
                if (currentFreeSpace != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = formatAvailableSpaceNotice(currentFreeSpace),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (currentFreeSpace.isLowSpace) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = breakdown?.let { formatCacheSize(it.manualDownloadBytes) }
                    ?: stringResource(R.string.storage_calculating),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun StorageListCard(content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Large,
        colors = CardDefaults.elevatedCardColors(containerColor = appCardContainerColor()),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Column(content = content)
    }
}

@Composable
internal fun StorageDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 52.dp, end = 12.dp),
        thickness = 0.8.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    )
}

@Composable
internal fun CacheDonut(
    breakdown: CacheBreakdown?,
    onKindClick: (CacheKind) -> Unit,
    modifier: Modifier = Modifier
) {
    val total = breakdown?.totalBytes ?: 0L
    val colors = CacheKind.entries.associateWith { it.shareColor() }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    val scope = rememberCoroutineScope()
    var pressedKind by remember { mutableStateOf<CacheKind?>(null) }
    val pressed = remember { Animatable(0f) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    val dragScale by animateFloatAsState(
        targetValue = if (isDragging) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow),
        label = "donutDragScale"
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                val scale = (1f + pressed.value * 0.015f) * dragScale
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(breakdown) {
                // 环带拖动旋转：最终停在放手角度，但带着手势速度做一次弹性收尾。
                // 只有按下点落在环带上才接管手势：环心（图例区）与环外的拖动一律不消费，
                // 否则整张缓存卡会变成页面竖向滚动的死区（detectDragGestures 一过阈值就吞事件）。
                val padPx = 8.dp.toPx()
                val strokePx = 40.dp.toPx()
                var rotationJob: Job? = null
                fun angleOf(offset: Offset): Float {
                    val dx = offset.x - size.width / 2f
                    val dy = offset.y - size.height / 2f
                    return Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
                }
                fun inRing(offset: Offset): Boolean {
                    val dx = offset.x - size.width / 2f
                    val dy = offset.y - size.height / 2f
                    val radius = sqrt(dx * dx + dy * dy)
                    val outer = size.width / 2f - padPx
                    return radius >= outer - strokePx && radius <= outer
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!inRing(down.position)) return@awaitEachGesture
                    // 先过触摸阈值再接管，短按仍然交给旁边的点击手势（点环带查看分类）
                    val slop = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                    } ?: return@awaitEachGesture
                    rotationJob?.cancel()
                    isDragging = true
                    var lastAngle = angleOf(slop.position)
                    var lastTime = System.nanoTime()
                    var angularVelocity = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        val current = angleOf(change.position)
                        var delta = current - lastAngle
                        if (delta > 180f) delta -= 360f
                        if (delta < -180f) delta += 360f
                        val now = System.nanoTime()
                        val elapsed = (now - lastTime) / 1_000_000_000f
                        if (elapsed > 0.0001f) angularVelocity = delta / elapsed
                        lastTime = now
                        rotationDeg += delta
                        lastAngle = current
                    }
                    isDragging = false
                    val releaseAngle = rotationDeg
                    val releaseVelocity = angularVelocity.coerceIn(-900f, 900f)
                    // 目标就是放手角度：靠速度产生过冲再收回，不回 12 点
                    rotationJob = scope.launch {
                        animate(
                            initialValue = releaseAngle,
                            targetValue = releaseAngle,
                            initialVelocity = releaseVelocity,
                            animationSpec = spring(
                                dampingRatio = 0.42f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ) { value, _ -> rotationDeg = value }
                    }
                }
            }
            .pointerInput(breakdown) {
                val padPx = 8.dp.toPx()
                val strokePx = 40.dp.toPx()
                detectTapGestures(
                    onPress = press@ { offset ->
                        val current = breakdown ?: return@press
                        val kind = hitTestKind(
                            offset = offset,
                            size = size,
                            padPx = padPx,
                            strokePx = strokePx,
                            rotationDeg = rotationDeg,
                            breakdown = current
                        ) ?: return@press
                        pressedKind = kind
                        scope.launch {
                            pressed.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(
                                    dampingRatio = 0.5f,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                        tryAwaitRelease()
                        scope.launch {
                            pressed.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = 0.7f,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                            if (pressed.value < 0.01f) pressedKind = null
                        }
                    },
                    onTap = tap@ { offset ->
                        val current = breakdown ?: return@tap
                        hitTestKind(
                            offset = offset,
                            size = size,
                            padPx = padPx,
                            strokePx = strokePx,
                            rotationDeg = rotationDeg,
                            breakdown = current
                        )?.let(onKindClick)
                    }
                )
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 8.dp.toPx()
            val stroke = 40.dp.toPx()
            val inset = pad + stroke / 2f
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val baseTopLeft = Offset(inset, inset)
            if (total <= 0L) {
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = baseTopLeft,
                    size = arcSize,
                    style = Stroke(width = stroke)
                )
            } else {
                val gap = 3f
                var start = -90f + rotationDeg
                CacheKind.clearableKinds.forEach { kind ->
                    val bytes = breakdown?.bytesOf(kind) ?: 0L
                    if (bytes <= 0L) return@forEach
                    val sweep = bytes.toFloat() / total * 360f
                    val isPressed = kind == pressedKind
                    val pop = if (isPressed) pressed.value else 0f
                    val mid = Math.toRadians((start + sweep / 2f).toDouble())
                    val popPx = pop * 6.dp.toPx()
                    drawArc(
                        color = colors.getValue(kind).copy(
                            alpha = if (pressedKind != null && !isPressed) 0.55f else 1f
                        ),
                        startAngle = start + gap / 2f,
                        // 页面与网页缓存可能只占 0.1%，给一个最小可见角，精确数值仍由行内百分比给出
                        sweepAngle = (sweep - gap).coerceAtLeast(1.5f),
                        useCenter = false,
                        topLeft = baseTopLeft + Offset(
                            cos(mid).toFloat() * popPx,
                            sin(mid).toFloat() * popPx
                        ),
                        size = arcSize,
                        style = Stroke(width = stroke + pop * 2.dp.toPx())
                    )
                    start += sweep
                }
            }
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (breakdown == null) {
                Text(
                    text = stringResource(R.string.storage_calculating),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val text = formatCacheSize(breakdown.totalBytes)
                Text(
                    text = text.substringBeforeLast(' '),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = text.substringAfterLast(' '),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 环带命中：返回点按角度所在的分类；中心留白与环外都不响应 */
private fun hitTestKind(
    offset: Offset,
    size: IntSize,
    padPx: Float,
    strokePx: Float,
    rotationDeg: Float,
    breakdown: CacheBreakdown
): CacheKind? {
    val total = breakdown.totalBytes
    if (total <= 0L) return null
    val dx = offset.x - size.width / 2f
    val dy = offset.y - size.height / 2f
    val radius = sqrt(dx * dx + dy * dy)
    val outer = size.width / 2f - padPx
    if (radius < outer - strokePx || radius > outer) return null
    val degrees = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
    val fromTop = ((degrees + 90f - rotationDeg) % 360f + 360f) % 360f
    var start = 0f
    CacheKind.clearableKinds.forEach { kind ->
        val bytes = breakdown.bytesOf(kind)
        if (bytes <= 0L) return@forEach
        val sweep = bytes.toFloat() / total * 360f
        if (fromTop >= start && fromTop < start + sweep) return kind
        start += sweep
    }
    return null
}

@Composable
internal fun CacheCheckbox(checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val container by animateColorAsState(
        targetValue = if (checked) primary else Color.Transparent,
        animationSpec = tween(160),
        label = "checkFill"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) primary else MaterialTheme.colorScheme.outline,
        animationSpec = tween(160),
        label = "checkBorder"
    )
    val haptics = rememberAppHaptics()
    val boxAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.4f,
        animationSpec = tween(160),
        label = "checkEnabled"
    )
    val markAlpha by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(160),
        label = "checkMark"
    )
    val markScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0.6f,
        animationSpec = tween(160),
        label = "checkScale"
    )
    Box(
        modifier = Modifier
            .size(40.dp)
            .graphicsLayer { alpha = boxAlpha }
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = {
                    haptics.tick()
                    onToggle()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(container)
                .border(1.5.dp, borderColor, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer {
                        alpha = markAlpha
                        scaleX = markScale
                        scaleY = markScale
                    }
            )
        }
    }
}

private val DASH_TITLE_PREFIX_REGEX = Regex("""^[A-Za-z0-9][A-Za-z0-9\-_]{1,40}\s*[—–]\s*""")
private val CODE_PREFIX_REGEX = Regex("""^([A-Za-z0-9][A-Za-z0-9\-_]{1,40})\s*[—–]\s*""")
private val LTX_CODE_SPACE_PREFIX_REGEX = Regex("""^([A-Za-z0-9]+(?:-[A-Za-z0-9]+)*-L)(?:\s|$)""", RegexOption.IGNORE_CASE)
private val UNCENSORED_TOKEN_REGEX = Regex("""(?:[-_\s]+(?:UNCENSORED|LEAKED))+""", RegexOption.IGNORE_CASE)
private val FC2_PPV_PREFIX_REGEX = Regex("""^FC2[-_\s]*PPV[-_\s]*(\d+)""", RegexOption.IGNORE_CASE)

/** 将完整番号精简为缓存列表友好的短番号：无码后缀缩为 `-U`、保留 `-L` 修复后缀、`FC2-PPV-123456` 缩为 `FC2-123456` */
internal fun formatCompactCacheCode(
    rawCode: String,
    rawTitle: String,
    videoId: String
): String {
    val ltxRestoredFromTitle = VideoCodeNormalizer.extractLtxRestoredCode(rawTitle)
    val normalizedTitle = VideoCodeNormalizer.normalizeDisplayTitle(rawTitle)
    val cleanId = videoId.trim().substringAfter(':')
    val candidate = rawCode.trim()
        .ifBlank { ltxRestoredFromTitle.takeIf { it.isNotBlank() }?.let { "$it-L" }.orEmpty() }
        .ifBlank { LTX_CODE_SPACE_PREFIX_REGEX.find(normalizedTitle)?.groupValues?.getOrNull(1).orEmpty().trim() }
        .ifBlank { CODE_PREFIX_REGEX.find(normalizedTitle)?.groupValues?.getOrNull(1).orEmpty().trim() }
        .ifBlank { cleanId }
    if (candidate.isBlank()) return ""

    val isLtxRestored = ltxRestoredFromTitle.isNotBlank() ||
        candidate.endsWith("-L", ignoreCase = true) ||
        LTX_CODE_SPACE_PREFIX_REGEX.containsMatchIn(normalizedTitle)
    val isUncensored = !isLtxRestored && (
        UNCENSORED_TOKEN_REGEX.containsMatchIn(candidate) ||
            cleanId.contains("uncensored", ignoreCase = true) ||
            candidate.endsWith("-U", ignoreCase = true)
        )
    var normalized = UNCENSORED_TOKEN_REGEX.replace(candidate.uppercase(Locale.ROOT), "")
        .trim('-', '_', ' ')
    normalized = FC2_PPV_PREFIX_REGEX.replace(normalized) { match ->
        "FC2-${match.groupValues[1]}"
    }
    if (isLtxRestored && normalized.isNotBlank() && !normalized.endsWith("-L")) {
        normalized = "$normalized-L"
    } else if (isUncensored && normalized.isNotBlank() && !normalized.endsWith("-U") && !normalized.endsWith("-L")) {
        normalized = "$normalized-U"
    }
    return normalized
}

/** 剥离标题开头与番号重复的前缀（如 `CAWB-069-U — ` / `SSNI-935-L `），让正文标题显示更多内容 */
internal fun extractCleanCacheTitle(rawTitle: String, rawCode: String): String {
    val normalizedTitle = VideoCodeNormalizer.normalizeDisplayTitle(rawTitle)
    if (normalizedTitle.isBlank()) return ""
    val afterDash = DASH_TITLE_PREFIX_REGEX.replaceFirst(normalizedTitle, "").trim()
    if (afterDash.isNotBlank() && afterDash != normalizedTitle) return afterDash
    val codeCandidates = listOf(
        VideoCodeNormalizer.normalizeDisplayCode(rawCode, isLtxRestored = normalizedTitle.contains("-L", ignoreCase = true)),
        rawCode.trim()
    ).filter { it.isNotBlank() }.distinct()
    for (candidate in codeCandidates) {
        if (normalizedTitle.startsWith(candidate, ignoreCase = true)) {
            val rest = normalizedTitle.substring(candidate.length).trimStart(' ', '-', '—', '–', ':')
            if (rest.isNotBlank()) return rest
        }
    }
    LTX_CODE_SPACE_PREFIX_REGEX.find(normalizedTitle)?.let { match ->
        val rest = normalizedTitle.substring(match.range.last + 1).trimStart(' ', '-', '—', '–', ':')
        if (rest.isNotBlank()) return rest
    }
    return normalizedTitle
}

/** 分段缓存覆盖率条：未缓存灰色，自动池随动态取色 primary，离线锁定用 tertiary */
@Composable
internal fun SegmentCoverageBar(
    slots: List<SegmentCacheState>,
    modifier: Modifier = Modifier
) {
    val uncachedColor = MaterialTheme.colorScheme.surfaceVariant
    val autoColor = MaterialTheme.colorScheme.primary
    val offlineColor = MaterialTheme.colorScheme.tertiary
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
    ) {
        drawRect(color = uncachedColor)
        if (slots.isEmpty()) return@Canvas
        val n = slots.size
        val slotWidth = size.width / n.toFloat()
        var i = 0
        while (i < n) {
            val state = slots[i]
            if (state == SegmentCacheState.UNCACHED) {
                i++
                continue
            }
            var j = i + 1
            while (j < n && slots[j] == state) j++
            val left = i * slotWidth
            val right = j * slotWidth
            drawRoundRect(
                color = if (state == SegmentCacheState.OFFLINE_PINNED) offlineColor else autoColor,
                topLeft = Offset(left, 0f),
                size = Size((right - left).coerceAtLeast(1f), size.height),
                cornerRadius = CornerRadius(size.height / 2f)
            )
            i = j
        }
    }
}
