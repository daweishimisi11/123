package com.av123.video.ui.screens.downloads

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.av123.video.LocalBottomBarInset
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.ui.components.AppGlassPill
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.GlassSurfacePresets
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.data.model.Video
import com.av123.video.ui.screens.storage.MANUAL_DOWNLOAD_DELETE_BODY
import com.av123.video.ui.screens.storage.MANUAL_DOWNLOAD_DELETE_TITLE
import com.av123.video.ui.screens.storage.SegmentCoverageBar
import com.av123.video.ui.screens.storage.extractCleanCacheTitle
import com.av123.video.ui.screens.storage.formatCompactCacheCode
import com.av123.video.ui.screens.storage.withLocal123Covers
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberDownloadNotificationPermissionRequester
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt


internal val DOWNLOADS_TAB_BAR_HEIGHT: Dp = 50.dp
private val DOWNLOADS_TAB_PILL_HEIGHT: Dp = 40.dp
private val DOWNLOADS_TAB_PILL_INNER_PADDING: Dp = 3.dp

/**
 * 离线与下载液态玻璃分段胶囊栏：
 * - 复用 [AppGlassPill] 与 [GlassStyles.switcherPillStyle]，在 `NONE` 档自动回退纯实色；
 * - 滑动指示块在 `graphicsLayer` 阶段读取 `pagerState.currentPage + currentPageOffsetFraction`，
 *   保持与 [HorizontalPager] 的 120Hz 实时跟手同步且避免组合期逐帧重组；
 * - 显式暴露 `Role.Tab` 与 `selected` 语义，兼容无障碍与界面测试断言。
 */
@Composable
internal fun DownloadsGlassTabBar(
    pagerState: PagerState,
    activeCount: Int,
    completedCount: Int,
    hazeState: HazeState?,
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
        scheme.primaryContainer.copy(alpha = if (isDark) 0.68f else 0.84f)
    }

    AppGlassPill(
        hazeState = hazeState,
        style = pillStyle,
        shape = AppShapes.Pill,
        elevation = GlassSurfacePresets.Pill,
        fallbackColor = scheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(DOWNLOADS_TAB_PILL_HEIGHT)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(DOWNLOADS_TAB_PILL_INNER_PADDING)
        ) {
            val segmentWidth = maxWidth / 2f
            val segmentWidthPx = with(density) { segmentWidth.toPx() }
            // 滑动选中底块（图层阶段读取连续翻页偏移，不触发重组）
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
    onPreviewTitle: (CachedVideoMedia) -> Unit = {},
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
                    topInset = topInset,
                    bottomInset = bottomInset,
                    onOpenVideo = onOpenVideo,
                    onPauseTask = onPauseTask,
                    onResumeTask = onResumeTask,
                    onCancelTask = onCancelTask,
                    onPauseAll = onPauseAll,
                    onResumeAll = onResumeAll
                )
                else -> CompletedOfflineTabPage(
                    offlineVideos = offlineVideos,
                    watchPercents = watchPercents,
                    episodeCounts = episodeCounts,
                    isMediaVideoActive = isMediaVideoActive,
                    deletingVideoKey = deletingVideoKey,
                    pinningVideoKey = pinningVideoKey,
                    topInset = topInset,
                    bottomInset = bottomInset,
                    onOpenVideo = onOpenVideo,
                    onPreviewTitle = onPreviewTitle,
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
    topInset: Dp,
    bottomInset: Dp,
    onOpenVideo: (siteId: String, rawVideoId: String) -> Unit,
    onPauseTask: (OfflineDownloadTask) -> Unit,
    onResumeTask: (OfflineDownloadTask) -> Unit,
    onCancelTask: (OfflineDownloadTask) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit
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
            top = topInset + 8.dp,
            bottom = 28.dp + bottomInset
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (downloadingCount > 1 || pausedOrFailedCount > 1) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (downloadingCount > 1) {
                        TextButton(onClick = onPauseAll) {
                            Text(stringResource(R.string.downloads_pause_all))
                        }
                    }
                    if (pausedOrFailedCount > 1) {
                        TextButton(onClick = onResumeAll) {
                            Text(stringResource(R.string.downloads_resume_all))
                        }
                    }
                }
            }
        }

        items(activeTasks, key = { it.taskKey }) { task ->
            ActiveDownloadTaskCard(
                task = task,
                onOpenVideo = { onOpenVideo(task.siteId, task.rawVideoId) },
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
    topInset: Dp,
    bottomInset: Dp,
    onOpenVideo: (siteId: String, rawVideoId: String) -> Unit,
    onPreviewTitle: (CachedVideoMedia) -> Unit,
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
            top = topInset + 8.dp,
            bottom = 28.dp + bottomInset
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                text = stringResource(
                    R.string.downloads_completed_summary,
                    offlineVideos.size,
                    formatCacheSize(totalOfflineBytes)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
        items(offlineVideos, key = { it.cacheItemKey }) { item ->
            OfflineCompletedVideoCard(
                item = item,
                watchPercent = watchPercents[item.cacheItemKey] ?: 0,
                effectiveEpisodeCount = maxOf(
                    item.episodeCount,
                    episodeCounts[item.videoId] ?: 1
                ),
                active = isMediaVideoActive(item.videoId),
                deleting = deletingVideoKey == item.cacheItemKey,
                pinning = pinningVideoKey == item.cacheItemKey,
                onClick = {
                    if (item.isKnownVideo) {
                        onOpenVideo(item.siteId, item.rawVideoId)
                    }
                },
                onTitleLongClick = { onPreviewTitle(item) },
                onPinToggle = { onUnpinOfflineVideo(item) },
                onDeleteClick = { onRequestDeleteOfflineVideo(item) },
                // 手动下载不能被解除锁定迁回自动池，只保留删除入口
                showPinToggle = !item.isManualDownload
            )
        }
    }
}

private val DOWNLOAD_CARD_COVER_WIDTH = 122.dp
private val DOWNLOAD_CARD_COVER_SHAPE = AppShapes.Compact
private val DOWNLOAD_CARD_SHAPE = AppShapes.Large

private fun formatCompactByteProgress(downloaded: Long, total: Long): String {
    val dlText = formatCacheSize(downloaded)
    val totalText = formatCacheSize(total)
    val dlUnit = dlText.substringAfterLast(' ', "")
    val totalUnit = totalText.substringAfterLast(' ', "")
    return if (dlUnit.isNotBlank() && dlUnit == totalUnit) {
        "${dlText.substringBeforeLast(' ')}/$totalText"
    } else {
        "$dlText / $totalText"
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
    onClick: () -> Unit,
    onTitleLongClick: () -> Unit,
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

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DOWNLOAD_CARD_SHAPE)
            .combinedClickable(
                enabled = item.isKnownVideo,
                onClick = onClick,
                onLongClick = onTitleLongClick
            ),
        shape = DOWNLOAD_CARD_SHAPE,
        colors = CardDefaults.elevatedCardColors(containerColor = appCardContainerColor()),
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
                if (item.isKnownVideo) {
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

@Composable
private fun ActiveDownloadTaskCard(
    task: OfflineDownloadTask,
    onOpenVideo: () -> Unit,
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
    val statusBaseLabel = when (task.status) {
        OfflineDownloadStatus.DOWNLOADING -> stringResource(R.string.detail_offline_status_downloading)
        OfflineDownloadStatus.PAUSED -> stringResource(R.string.detail_offline_status_paused)
        OfflineDownloadStatus.FAILED -> stringResource(R.string.detail_offline_status_failed)
        OfflineDownloadStatus.COMPLETED -> stringResource(R.string.detail_offline_status_completed)
        OfflineDownloadStatus.CANCELLED -> ""
    }
    val statusLabel = if (task.isByteProgress && task.threadCount > 1 && statusBaseLabel.isNotBlank()) {
        "$statusBaseLabel · " + stringResource(R.string.detail_offline_mp4_thread_badge, task.threadCount)
    } else {
        statusBaseLabel
    }
    val pct = (task.progress * 100f).toInt().coerceIn(0, 100)
    val isFailed = task.status == OfflineDownloadStatus.FAILED
    val accentColor = when (task.status) {
        OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        OfflineDownloadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }
    val progressText = when {
        task.isByteProgress && task.totalBytes > 0L ->
            formatCompactByteProgress(task.bytesDownloaded, task.totalBytes)
        task.isByteProgress -> formatCacheSize(task.bytesDownloaded)
        else -> "${task.completedSegments}/${task.totalSegments} 分片"
    }
    val coverAspect = remember(task.siteId) { CoverUrlPolicy.aspectRatioForSite(task.siteId) }
    val minCoverHeight = if (coverAspect > 1.6f) 69.dp else 81.dp

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DOWNLOAD_CARD_SHAPE)
            .clickable(onClick = onOpenVideo),
        shape = DOWNLOAD_CARD_SHAPE,
        colors = CardDefaults.elevatedCardColors(containerColor = appCardContainerColor()),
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

                // 右侧底部：状态 + 容量 + 细进度条 + 紧凑图标按钮（参考图2）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = accentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = accentColor,
                                maxLines = 1
                            )
                        }
                        LinearProgressIndicator(
                            progress = { task.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.5.dp)
                                .clip(CircleShape),
                            color = accentColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            gapSize = 0.dp,
                            drawStopIndicator = {}
                        )
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.5.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        when (task.status) {
                            OfflineDownloadStatus.DOWNLOADING -> FilledTonalIconButton(
                                onClick = onPause,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Pause,
                                    contentDescription = stringResource(R.string.detail_offline_pause),
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            OfflineDownloadStatus.PAUSED -> FilledTonalIconButton(
                                onClick = onResume,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.PlayArrow,
                                    contentDescription = stringResource(R.string.detail_offline_resume),
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            OfflineDownloadStatus.FAILED -> FilledTonalIconButton(
                                onClick = onResume,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Refresh,
                                    contentDescription = stringResource(R.string.detail_offline_action_retry),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            else -> {}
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
