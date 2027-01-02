package com.av123.video.ui.screens.downloads

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.av123.video.R
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppGlassPill
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.GlassSurfacePresets
import com.av123.video.ui.components.RollingNumberText
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.components.rememberThrottledValue
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.storage.SegmentCoverageBar
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.screens.storage.extractCleanCacheTitle
import com.av123.video.ui.screens.storage.formatCompactCacheCode
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

internal val DOWNLOADS_TAB_BAR_HEIGHT: Dp = 44.dp
private val DOWNLOADS_TAB_PILL_HEIGHT: Dp = 38.dp
private val DOWNLOADS_TAB_PILL_INNER_PADDING: Dp = 3.dp
private val DOWNLOADS_ACTION_ROW_HEIGHT: Dp = 36.dp

/**
 * 离线与下载液态玻璃分段胶囊栏：
 * - 居中紧凑宽度（避免通栏拉伸导致两侧留白过多），对齐站点切换胶囊比例；
 * - 浅色模式补充克制的柔和细边，深色 OLED 模式保持无描边纯净观感；
 * - 滑动指示块在 `graphicsLayer` 阶段读取 `pagerState.currentPage + currentPageOffsetFraction`，
 *   保持与 [HorizontalPager] 的 120Hz 实时跟手同步且避免组合期逐帧重组；
 * - 显式暴露 `Role.Tab` 与 `selected` 语义，兼容无障碍与界面测试断言。
 */
@Composable
internal fun DownloadsGlassTabBar(
    pagerState: PagerState,
    activeCount: Int,
    completedCount: Int,
    hazeState: dev.chrisbanes.haze.HazeState?,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val pillStyle = GlassStyles.switcherPillStyle(mode = glassMode)

    val activeLabel = if (activeCount > 0) {
        stringResource(R.string.downloads_tab_active_count, activeCount)
    } else {
        stringResource(R.string.downloads_tab_active)
    }
    val completedLabel = if (completedCount > 0) {
        stringResource(R.string.downloads_tab_completed_count, completedCount)
    } else {
        stringResource(R.string.downloads_tab_completed)
    }
    val labels = listOf(activeLabel, completedLabel)
    val indicatorColor = if (glassMode == LiquidGlassMode.NONE) {
        scheme.primaryContainer
    } else {
        scheme.primaryContainer.copy(alpha = if (isDark) 0.64f else 0.90f)
    }
    val lightBorderModifier = if (!isDark) {
        Modifier.border(
            width = 0.6.dp,
            color = scheme.outlineVariant.copy(alpha = 0.34f),
            shape = AppShapes.Pill
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        AppGlassPill(
            hazeState = hazeState,
            style = pillStyle,
            shape = AppShapes.Pill,
            elevation = GlassSurfacePresets.Pill,
            fallbackColor = scheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .widthIn(min = 236.dp, max = 284.dp)
                .height(DOWNLOADS_TAB_PILL_HEIGHT)
                .then(lightBorderModifier)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(DOWNLOADS_TAB_PILL_INNER_PADDING)
            ) {
                val segmentWidth = maxWidth / 2f
                val segmentWidthPx = with(density) { segmentWidth.toPx() }
                Box(
                    modifier = Modifier
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val fraction = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                .coerceIn(0f, 1f)
                            translationX = fraction * segmentWidthPx
                        }
                        .clip(AppShapes.Pill)
                        .background(indicatorColor)
                )
                Row(modifier = Modifier.fillMaxSize()) {
                    labels.forEachIndexed { index, label ->
                        val selected = pagerState.currentPage == index
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(AppShapes.Pill)
                                .selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    onClick = {
                                        if (!selected) {
                                            haptics.tick()
                                            onSelectPage(index)
                                        }
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (selected) scheme.primary else scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 离线与下载双标签滑动主体：与 [DownloadsGlassTabBar] 共享同一 [pagerState]，
 * 支持点击标签平滑翻页与左右手势滑动切换「正在下载」「已离线」。
 * 独立调用（如测试场景）且 [showTabBar] 为 true 时自带顶部液态玻璃胶囊栏。
 */
@Composable
internal fun DownloadsPagerContent(
    activeTasks: List<OfflineDownloadTask>,
    offlineVideos: List<CachedVideoMedia>,
    watchPercents: Map<String, Int> = emptyMap(),
    episodeCounts: Map<String, Int> = emptyMap(),
    isMediaVideoActive: (String) -> Boolean = { false },
    deletingVideoKey: String? = null,
    pinningVideoKey: String? = null,
    selectionMode: Boolean = false,
    selectedActiveKeys: Set<String> = emptySet(),
    selectedCompletedKeys: Set<String> = emptySet(),
    initialPage: Int = if (activeTasks.isNotEmpty()) 0 else 1,
    pagerState: PagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, 1),
        pageCount = { 2 }
    ),
    showTabBar: Boolean = true,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    onOpenVideo: (siteId: String, rawVideoId: String) -> Unit = { _, _ -> },
    onPauseTask: (OfflineDownloadTask) -> Unit = {},
    onResumeTask: (OfflineDownloadTask) -> Unit = {},
    onCancelTask: (OfflineDownloadTask) -> Unit = {},
    onPauseAll: () -> Unit = {},
    onResumeAll: () -> Unit = {},
    onEnterActiveSelection: (String) -> Unit = {},
    onToggleActiveSelection: (String) -> Unit = {},
    onEnterCompletedSelection: (String) -> Unit = {},
    onToggleCompletedSelection: (String) -> Unit = {},
    onUnpinOfflineVideo: (CachedVideoMedia) -> Unit = {},
    onRequestDeleteOfflineVideo: (CachedVideoMedia) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()

    Column(modifier = modifier) {
        if (showTabBar) {
            DownloadsGlassTabBar(
                pagerState = pagerState,
                activeCount = activeTasks.size,
                completedCount = offlineVideos.size,
                hazeState = null,
                onSelectPage = { page ->
                    scope.launch { pagerState.animateScrollToPage(page) }
                },
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
            )
        }

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { page ->
            when (page) {
                0 -> ActiveDownloadsTabPage(
                    activeTasks = activeTasks,
                    selectionMode = selectionMode,
                    selectedKeys = selectedActiveKeys,
                    topInset = topInset,
                    bottomInset = bottomInset,
                    onOpenVideo = onOpenVideo,
                    onPauseTask = onPauseTask,
                    onResumeTask = onResumeTask,
                    onCancelTask = onCancelTask,
                    onPauseAll = onPauseAll,
                    onResumeAll = onResumeAll,
                    onEnterSelection = onEnterActiveSelection,
                    onToggleSelection = onToggleActiveSelection
                )
                else -> CompletedOfflineTabPage(
                    offlineVideos = offlineVideos,
                    watchPercents = watchPercents,
                    episodeCounts = episodeCounts,
                    isMediaVideoActive = isMediaVideoActive,
                    deletingVideoKey = deletingVideoKey,
                    pinningVideoKey = pinningVideoKey,
                    selectionMode = selectionMode,
                    selectedKeys = selectedCompletedKeys,
                    topInset = topInset,
                    bottomInset = bottomInset,
                    onOpenVideo = onOpenVideo,
                    onEnterSelection = onEnterCompletedSelection,
                    onToggleSelection = onToggleCompletedSelection,
                    onUnpinOfflineVideo = onUnpinOfflineVideo,
                    onRequestDeleteOfflineVideo = onRequestDeleteOfflineVideo
                )
            }
        }
    }
}

@Composable
private fun ActiveDownloadsTabPage(
    activeTasks: List<OfflineDownloadTask>,
    selectionMode: Boolean,
    selectedKeys: Set<String>,
    topInset: Dp,
    bottomInset: Dp,
    onOpenVideo: (siteId: String, rawVideoId: String) -> Unit,
    onPauseTask: (OfflineDownloadTask) -> Unit,
    onResumeTask: (OfflineDownloadTask) -> Unit,
    onCancelTask: (OfflineDownloadTask) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onEnterSelection: (String) -> Unit,
    onToggleSelection: (String) -> Unit
) {
    if (activeTasks.isEmpty()) {
        EmptyState(
            icon = AppIcons.FileDownload,
            title = stringResource(R.string.downloads_active_empty_title),
            subtitle = stringResource(R.string.downloads_active_empty_hint),
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInset, bottom = bottomInset)
        )
        return
    }
    val downloadingCount = activeTasks.count { it.status == OfflineDownloadStatus.DOWNLOADING }
    val pausedOrFailedCount = activeTasks.count {
        it.status == OfflineDownloadStatus.PAUSED || it.status == OfflineDownloadStatus.FAILED
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topInset + 4.dp,
            bottom = 28.dp + bottomInset
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 固定高度汇总与批量控制行：任务状态切换时永不隐藏/增减高度，杜绝列表上下跳变
        item(key = "active-toolbar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DOWNLOADS_ACTION_ROW_HEIGHT),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (downloadingCount > 0) {
                        stringResource(
                            R.string.downloads_active_summary_downloading,
                            activeTasks.size,
                            downloadingCount
                        )
                    } else {
                        stringResource(R.string.downloads_active_summary, activeTasks.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 4.dp)
                )
                if (!selectionMode) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        TextButton(
                            onClick = onPauseAll,
                            enabled = downloadingCount > 0,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.downloads_pause_all),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        TextButton(
                            onClick = onResumeAll,
                            enabled = pausedOrFailedCount > 0,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.downloads_resume_all),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }

        items(activeTasks, key = { it.taskKey }) { task ->
            ActiveDownloadTaskCard(
                task = task,
                selectionMode = selectionMode,
                selected = task.taskKey in selectedKeys,
                onOpenVideo = { onOpenVideo(task.siteId, task.rawVideoId) },
                onLongClick = { onEnterSelection(task.taskKey) },
                onToggleSelect = { onToggleSelection(task.taskKey) },
                onPause = { onPauseTask(task) },
                onResume = { onResumeTask(task) },
                onCancel = { onCancelTask(task) }
            )
        }
    }
}

@Composable
private fun CompletedOfflineTabPage(
    offlineVideos: List<CachedVideoMedia>,
    watchPercents: Map<String, Int>,
    episodeCounts: Map<String, Int>,
    isMediaVideoActive: (String) -> Boolean,
    deletingVideoKey: String?,
    pinningVideoKey: String?,
    selectionMode: Boolean,
    selectedKeys: Set<String>,
    topInset: Dp,
    bottomInset: Dp,
    onOpenVideo: (siteId: String, rawVideoId: String) -> Unit,
    onEnterSelection: (String) -> Unit,
    onToggleSelection: (String) -> Unit,
    onUnpinOfflineVideo: (CachedVideoMedia) -> Unit,
    onRequestDeleteOfflineVideo: (CachedVideoMedia) -> Unit
) {
    if (offlineVideos.isEmpty()) {
        EmptyState(
            icon = AppIcons.CloudDone,
            title = stringResource(R.string.downloads_completed_empty_title),
            subtitle = stringResource(R.string.downloads_completed_empty_hint),
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInset, bottom = bottomInset)
        )
        return
    }
    val totalOfflineBytes = remember(offlineVideos) {
        offlineVideos.sumOf { it.bytes }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topInset + 4.dp,
            bottom = 28.dp + bottomInset
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "completed-summary") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DOWNLOADS_ACTION_ROW_HEIGHT),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = stringResource(
                        R.string.downloads_completed_summary,
                        offlineVideos.size,
                        formatCacheSize(totalOfflineBytes)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
        items(offlineVideos, key = { it.cacheItemKey }) { item ->
            val active = isMediaVideoActive(item.videoId)
            OfflineCompletedVideoCard(
                item = item,
                watchPercent = watchPercents[item.cacheItemKey] ?: 0,
                effectiveEpisodeCount = maxOf(
                    item.episodeCount,
                    episodeCounts[item.videoId] ?: 1
                ),
                active = active,
                deleting = deletingVideoKey == item.cacheItemKey,
                pinning = pinningVideoKey == item.cacheItemKey,
                selectionMode = selectionMode,
                selected = item.cacheItemKey in selectedKeys,
                onClick = {
                    if (item.isKnownVideo) {
                        onOpenVideo(item.siteId, item.rawVideoId)
                    }
                },
                onLongClick = {
                    if (!active) onEnterSelection(item.cacheItemKey)
                },
                onToggleSelect = {
                    if (!active) onToggleSelection(item.cacheItemKey)
                },
                onPinToggle = { onUnpinOfflineVideo(item) },
                onDeleteClick = { onRequestDeleteOfflineVideo(item) },
                // 离线下载与自动缓存锁定不是同一存储逻辑，已离线列表不展示锁定/解锁按钮
                showPinToggle = false
            )
        }
    }
}

private val DOWNLOAD_CARD_COVER_WIDTH = 122.dp
private val DOWNLOAD_CARD_COVER_SHAPE = AppShapes.Compact
private val DOWNLOAD_CARD_SHAPE = AppShapes.Large

private fun splitCompactByteProgress(downloaded: Long, total: Long): Pair<String, String> {
    val dlText = formatCacheSize(downloaded)
    val totalText = formatCacheSize(total)
    val dlUnit = dlText.substringAfterLast(' ', "")
    val totalUnit = totalText.substringAfterLast(' ', "")
    return if (dlUnit.isNotBlank() && dlUnit == totalUnit) {
        dlText.substringBeforeLast(' ') to "/$totalText"
    } else {
        dlText to " / $totalText"
    }
}

@Composable
private fun DownloadCardDurationBadge(
    text: String,
    modifier: Modifier = Modifier
) {
    if (text.isBlank()) return
    Box(
        modifier = modifier
            .padding(5.dp)
            .clip(AppShapes.Badge)
            .background(Color.Black.copy(alpha = 0.68f))
            .padding(horizontal = 5.dp, vertical = 1.5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Medium
            ),
            color = Color.White,
            maxLines = 1
        )
    }
}

@Composable
private fun DownloadCardCornerTag(
    text: String,
    modifier: Modifier = Modifier
) {
    if (text.isBlank()) return
    Box(
        modifier = modifier
            .padding(5.dp)
            .clip(AppShapes.Badge)
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 5.dp, vertical = 1.5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.5.sp,
                lineHeight = 11.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = Color.White.copy(alpha = 0.94f),
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OfflineCompletedVideoCard(
    item: CachedVideoMedia,
    watchPercent: Int,
    effectiveEpisodeCount: Int,
    active: Boolean,
    deleting: Boolean,
    pinning: Boolean,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit = {},
    onPinToggle: () -> Unit,
    onDeleteClick: () -> Unit,
    showPinToggle: Boolean
) {
    val unattributedTitle = stringResource(R.string.storage_media_unattributed_title)
    val compactCode = remember(item.code, item.title, item.videoId, item.isMp4File) {
        if (item.isKnownVideo && !(item.isMp4File && item.code.isBlank())) {
            formatCompactCacheCode(item.code, item.title, item.videoId)
        } else {
            ""
        }
    }
    val cleanTitle = remember(item.title, item.code) {
        if (item.isKnownVideo) extractCleanCacheTitle(item.title, item.code) else unattributedTitle
    }
    val codeAccentColor = if (item.isPinned) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.primary
    }
    val headline = buildAnnotatedString {
        if (compactCode.isNotBlank()) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = codeAccentColor)) {
                append(compactCode)
            }
            if (cleanTitle.isNotBlank() && !cleanTitle.equals(compactCode, ignoreCase = true)) {
                append(" ")
                append(cleanTitle)
            }
        } else {
            append(cleanTitle.ifBlank { item.videoId.ifBlank { unattributedTitle } })
        }
    }

    val episodeTag = if (item.isKnownVideo && (effectiveEpisodeCount > 1 || item.episodeIndex > 0)) {
        item.episodeLabel.ifBlank {
            stringResource(R.string.history_episode_badge, item.episodeIndex + 1)
        }
    } else {
        ""
    }
    val coverAspect = remember(item.siteId) { CoverUrlPolicy.aspectRatioForSite(item.siteId) }
    val minCoverHeight = if (coverAspect > 1.6f) 69.dp else 81.dp
    val metaLabel = when {
        item.isMp4File && watchPercent > 0 -> "已看 $watchPercent%"
        item.isMp4File -> stringResource(R.string.downloads_mode_mp4_full)
        item.totalSegments > 0 && watchPercent > 0 -> "${item.segmentCount}/${item.totalSegments} · 已看 $watchPercent%"
        item.totalSegments > 0 -> "${item.segmentCount}/${item.totalSegments} 分片"
        watchPercent > 0 -> "已看 $watchPercent%"
        else -> stringResource(R.string.detail_offline_meta_completed)
    }
    val sizeText = formatCacheSize(item.bytes)
    val selectionBorder = if (selectionMode && selected) {
        Modifier.border(
            width = 1.2.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
            shape = DOWNLOAD_CARD_SHAPE
        )
    } else {
        Modifier
    }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .then(selectionBorder)
            .clip(DOWNLOAD_CARD_SHAPE)
            .combinedClickable(
                enabled = if (selectionMode) !active else (item.isKnownVideo || !active),
                onClick = { if (selectionMode) onToggleSelect() else onClick() },
                onLongClick = { if (selectionMode) onToggleSelect() else onLongClick() }
            ),
        shape = DOWNLOAD_CARD_SHAPE,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (selectionMode && selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            } else {
                appCardContainerColor()
            }
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val context = LocalContext.current
            Box(
                modifier = Modifier
                    .width(DOWNLOAD_CARD_COVER_WIDTH)
                    .aspectRatio(coverAspect)
                    .clip(DOWNLOAD_CARD_COVER_SHAPE)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (item.coverUrl.isNotBlank()) {
                    val model = remember(
                        item.coverUrl,
                        item.fallbackCoverUrl,
                        item.code,
                        item.rawVideoId,
                        item.isStandard123Cover,
                        item.isManualCover
                    ) {
                        CoverCacheManager.buildCardImageRequest(
                            context = context,
                            rawCoverUrl = item.coverUrl,
                            fallbackCoverUrl = item.fallbackCoverUrl,
                            codeOrId = item.code.ifBlank { item.rawVideoId },
                            isStandard123 = item.isStandard123Cover,
                            isManualCover = item.isManualCover
                        )
                    }
                    AsyncImage(
                        model = model,
                        contentDescription = cleanTitle.ifBlank { compactCode },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.VideoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
                if (item.isKnownVideo && !selectionMode) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.52f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                DownloadCardCornerTag(
                    text = episodeTag,
                    modifier = Modifier.align(Alignment.TopStart)
                )
                DownloadCardDurationBadge(
                    text = item.durationText,
                    modifier = Modifier.align(Alignment.BottomEnd)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = minCoverHeight),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = metaLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = sizeText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                        if (!item.isMp4File && item.coverageSlots.isNotEmpty()) {
                            SegmentCoverageBar(slots = item.coverageSlots)
                        } else if (watchPercent > 0) {
                            LinearProgressIndicator(
                                progress = { (watchPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(CircleShape),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                gapSize = 0.dp,
                                drawStopIndicator = {}
                            )
                        }
                    }

                    if (selectionMode) {
                        if (active) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                            ) {
                                Text(
                                    text = stringResource(R.string.storage_media_busy),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        } else {
                            Checkbox(
                                checked = selected,
                                onCheckedChange = { onToggleSelect() },
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (item.isKnownVideo && showPinToggle) {
                                IconButton(
                                    onClick = onPinToggle,
                                    enabled = !pinning && (!item.isPinned || !active),
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = if (item.isPinned) AppIcons.Lock else AppIcons.LockOpen,
                                        contentDescription = stringResource(
                                            if (item.isPinned) R.string.storage_media_unpin_cd
                                            else R.string.storage_media_pin_cd
                                        ),
                                        tint = if (item.isPinned) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (active) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                                ) {
                                    Text(
                                        text = stringResource(R.string.storage_media_busy),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = onDeleteClick,
                                    enabled = !deleting,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Delete,
                                        contentDescription = stringResource(R.string.storage_media_video_clear_cd),
                                        tint = MaterialTheme.colorScheme.error.copy(
                                            alpha = if (deleting) 0.4f else 0.85f
                                        ),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActiveDownloadTaskCard(
    task: OfflineDownloadTask,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onOpenVideo: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit = {},
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val compactCode = remember(task.code, task.title, task.videoId, task.isByteProgress) {
        if (task.isByteProgress && task.code.isBlank()) ""
        else formatCompactCacheCode(task.code, task.title, task.videoId)
    }
    val cleanTitle = remember(task.title, task.code) {
        extractCleanCacheTitle(task.title, task.code)
    }
    val headline = buildAnnotatedString {
        if (compactCode.isNotBlank()) {
            withStyle(
                SpanStyle(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            ) {
                append(compactCode)
            }
            if (cleanTitle.isNotBlank() && !cleanTitle.equals(compactCode, ignoreCase = true)) {
                append(" ")
                append(cleanTitle)
            }
        } else {
            append(cleanTitle.ifBlank { task.rawVideoId })
        }
    }

    val episodeTag = if (task.episodeCount > 1 || task.episodeIndex > 0) {
        task.episodeLabel.ifBlank {
            stringResource(R.string.history_episode_badge, task.episodeIndex + 1)
        }
    } else if (task.mode == OfflineDownloadMode.TIME_RANGE) {
        stringResource(
            R.string.downloads_mode_range,
            formatDuration(task.rangeStartMs ?: 0L),
            formatDuration(task.rangeEndMs ?: 0L)
        )
    } else {
        ""
    }
    val isFailed = task.status == OfflineDownloadStatus.FAILED
    val threadText = if (task.isByteProgress && task.threadCount > 1) {
        stringResource(R.string.detail_offline_mp4_thread_badge, task.threadCount)
    } else {
        ""
    }
    // 去掉冗余的「正在下载 / 已暂停」文字（由右侧播放/暂停按钮直观表达），仅在失败时醒目标示
    val topLeftLabel = when {
        isFailed && threadText.isNotBlank() ->
            "${stringResource(R.string.detail_offline_status_failed)} · $threadText"
        isFailed -> stringResource(R.string.detail_offline_status_failed)
        else -> threadText
    }
    val pct = (task.progress * 100f).toInt().coerceIn(0, 100)
    val accentColor = when (task.status) {
        OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        OfflineDownloadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }
    val throttledBytesDownloaded = rememberThrottledValue(
        value = task.bytesDownloaded,
        minIntervalMs = 120L,
        immediateWhen = { it == 0L || (task.totalBytes > 0L && it >= task.totalBytes) }
    )
    val throttledCompletedSegments = rememberThrottledValue(
        value = task.completedSegments,
        minIntervalMs = 120L,
        immediateWhen = { it == 0 || (task.totalSegments > 0 && it >= task.totalSegments) }
    )
    val (rollingProgressValue, staticProgressSuffix) = when {
        task.isByteProgress && task.totalBytes > 0L ->
            splitCompactByteProgress(throttledBytesDownloaded, task.totalBytes)
        task.isByteProgress -> formatCacheSize(throttledBytesDownloaded) to ""
        else -> throttledCompletedSegments.toString() to "/${task.totalSegments} 分片"
    }
    val coverAspect = remember(task.siteId) { CoverUrlPolicy.aspectRatioForSite(task.siteId) }
    val minCoverHeight = if (coverAspect > 1.6f) 69.dp else 81.dp
    val selectionBorder = if (selectionMode && selected) {
        Modifier.border(
            width = 1.2.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
            shape = DOWNLOAD_CARD_SHAPE
        )
    } else {
        Modifier
    }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .then(selectionBorder)
            .clip(DOWNLOAD_CARD_SHAPE)
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelect() else onOpenVideo() },
                onLongClick = { if (selectionMode) onToggleSelect() else onLongClick() }
            ),
        shape = DOWNLOAD_CARD_SHAPE,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (selectionMode && selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            } else {
                appCardContainerColor()
            }
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val context = LocalContext.current
            Box(
                modifier = Modifier
                    .width(DOWNLOAD_CARD_COVER_WIDTH)
                    .aspectRatio(coverAspect)
                    .clip(DOWNLOAD_CARD_COVER_SHAPE)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (task.coverUrl.isNotBlank()) {
                    val model = remember(
                        task.coverUrl,
                        task.fallbackCoverUrl,
                        task.code,
                        task.videoId,
                        task.isStandard123Cover,
                        task.isManualCover
                    ) {
                        CoverCacheManager.buildCardImageRequest(
                            context = context,
                            rawCoverUrl = task.coverUrl,
                            fallbackCoverUrl = task.fallbackCoverUrl,
                            codeOrId = task.code.ifBlank { task.rawVideoId },
                            isStandard123 = task.isStandard123Cover,
                            isManualCover = task.isManualCover
                        )
                    }
                    AsyncImage(
                        model = model,
                        contentDescription = cleanTitle.ifBlank { compactCode },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.VideoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
                DownloadCardCornerTag(
                    text = episodeTag,
                    modifier = Modifier.align(Alignment.TopStart)
                )
                DownloadCardDurationBadge(
                    text = task.durationText,
                    modifier = Modifier.align(Alignment.BottomEnd)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = minCoverHeight),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (isFailed && !task.errorMessage.isNullOrBlank()) {
                    Text(
                        text = task.errorMessage,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val systemMotionEnabled = rememberSystemMotionEnabled()
                    val throttledPct = rememberThrottledValue(
                        value = pct,
                        minIntervalMs = 120L,
                        immediateWhen = { it == 0 || it == 100 }
                    )
                    val animatedProgress by animateFloatAsState(
                        targetValue = task.progress.coerceIn(0f, 1f),
                        animationSpec = if (systemMotionEnabled) Motion.NumberSpring else snap(),
                        label = "downloadTaskProgress"
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = topLeftLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = if (isFailed) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    accentColor
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(Modifier.width(6.dp))
                            RollingNumberText(
                                text = "$throttledPct%",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = accentColor,
                                maxLines = 1
                            )
                        }
                        LinearProgressIndicator(
                            progress = { animatedProgress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.5.dp)
                                .clip(CircleShape),
                            color = accentColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            gapSize = 0.dp,
                            drawStopIndicator = {}
                        )
                        val progressMetaStyle = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontFeatureSettings = "tnum"
                        )
                        Row(
                            modifier = Modifier.align(Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RollingNumberText(
                                text = rollingProgressValue,
                                style = progressMetaStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            if (staticProgressSuffix.isNotEmpty()) {
                                Text(
                                    text = staticProgressSuffix,
                                    style = progressMetaStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (selectionMode) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = { onToggleSelect() },
                            modifier = Modifier.size(32.dp)
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (task.status == OfflineDownloadStatus.DOWNLOADING ||
                                task.status == OfflineDownloadStatus.PAUSED ||
                                task.status == OfflineDownloadStatus.FAILED
                            ) {
                                val statusColorSpec = if (systemMotionEnabled) {
                                    Motion.MorphColorSpring
                                } else {
                                    snap<Color>()
                                }
                                val targetContainerColor = if (task.status == OfflineDownloadStatus.FAILED) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                                val targetContentColor = if (task.status == OfflineDownloadStatus.FAILED) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                }
                                val animatedContainerColor by animateColorAsState(
                                    targetValue = targetContainerColor,
                                    animationSpec = statusColorSpec,
                                    label = "downloadActionContainer"
                                )
                                val animatedContentColor by animateColorAsState(
                                    targetValue = targetContentColor,
                                    animationSpec = statusColorSpec,
                                    label = "downloadActionContent"
                                )
                                FilledTonalIconButton(
                                    onClick = if (task.status == OfflineDownloadStatus.DOWNLOADING) {
                                        onPause
                                    } else {
                                        onResume
                                    },
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = animatedContainerColor,
                                        contentColor = animatedContentColor
                                    ),
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    AnimatedContent(
                                        targetState = task.status,
                                        transitionSpec = {
                                            if (!systemMotionEnabled) {
                                                (EnterTransition.None togetherWith ExitTransition.None) using
                                                    SizeTransform(clip = false)
                                            } else {
                                                (scaleIn(
                                                    initialScale = 0.72f,
                                                    animationSpec = Motion.PopSpring
                                                ) + fadeIn(
                                                    animationSpec = tween(
                                                        durationMillis = Motion.OVERLAY_MS,
                                                        easing = Motion.StandardEasing
                                                    )
                                                )) togetherWith (scaleOut(
                                                    targetScale = 0.84f,
                                                    animationSpec = tween(
                                                        durationMillis = 110,
                                                        easing = Motion.EmphasizedAccelerateEasing
                                                    )
                                                ) + fadeOut(
                                                    animationSpec = tween(
                                                        durationMillis = 110,
                                                        easing = Motion.EmphasizedAccelerateEasing
                                                    )
                                                )) using SizeTransform(clip = false)
                                            }
                                        },
                                        contentAlignment = Alignment.Center,
                                        label = "downloadActionIconMorph"
                                    ) { status ->
                                        when (status) {
                                            OfflineDownloadStatus.DOWNLOADING -> Icon(
                                                imageVector = AppIcons.Pause,
                                                contentDescription = stringResource(R.string.detail_offline_pause),
                                                modifier = Modifier.size(17.dp)
                                            )
                                            OfflineDownloadStatus.PAUSED -> Icon(
                                                imageVector = AppIcons.PlayArrow,
                                                contentDescription = stringResource(R.string.detail_offline_resume),
                                                modifier = Modifier.size(17.dp)
                                            )
                                            else -> Icon(
                                                imageVector = AppIcons.Refresh,
                                                contentDescription = stringResource(R.string.detail_offline_action_retry),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            IconButton(
                                onClick = onCancel,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = stringResource(R.string.detail_offline_cancel),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
