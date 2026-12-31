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

/**
 * 离线与下载管理页：统一查看进行中任务（暂停 / 继续 / 重试 / 取消）
 * 与已离线锁定缓存的视频/选集（播放 / 解除锁定 / 删除）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onOpenStorage: () -> Unit
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()
    val requestNotificationPermissionOnce = rememberDownloadNotificationPermissionRequester()
    val snackbarHostState = remember { SnackbarHostState() }
    val resumeTick = rememberResumeTick()

    val hlsTasksMap by container.offlineDownloadManager.tasks.collectAsStateWithLifecycle()
    val mp4TasksMap by container.mp4DownloadManager.tasks.collectAsStateWithLifecycle()
    val tasksMap = remember(hlsTasksMap, mp4TasksMap) { hlsTasksMap + mp4TasksMap }
    val revision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()
    val activePlaybackRevision by container.cacheManager.activePlaybackRevision.collectAsStateWithLifecycle()
    val mappingRevision by container.crossSiteCoverResolver.mappingRevision.collectAsStateWithLifecycle()
    val isMediaVideoActive: (String) -> Boolean = remember(activePlaybackRevision) {
        { videoId -> container.cacheManager.isMediaVideoActive(videoId) }
    }

    val rawActiveTasks = remember(tasksMap) {
        tasksMap.values
            .filter {
                it.status == OfflineDownloadStatus.DOWNLOADING ||
                    it.status == OfflineDownloadStatus.PAUSED ||
                    it.status == OfflineDownloadStatus.FAILED
            }
            .sortedWith(
                compareByDescending<OfflineDownloadTask> { it.updatedAtMs }
                    .thenBy { it.taskKey }
            )
    }
    val rawActiveCoverKeys = remember(rawActiveTasks) {
        rawActiveTasks.map { task ->
            listOf(
                task.taskKey,
                task.status,
                task.coverUrl,
                task.fallbackCoverUrl,
                task.isCoverResolvedFromPeer,
                task.isManualCover
            )
        }
    }
    var activeTasks by remember { mutableStateOf(rawActiveTasks) }
    var activeCoverUpgrades by remember { mutableStateOf<Map<String, Video>>(emptyMap()) }
    LaunchedEffect(rawActiveCoverKeys, mappingRevision) {
        if (rawActiveTasks.isEmpty()) {
            activeCoverUpgrades = emptyMap()
        } else {
            val probes = rawActiveTasks.map { task ->
                Video(
                    id = task.rawVideoId,
                    title = task.title,
                    category = "",
                    code = task.code,
                    coverUrl = task.coverUrl,
                    fallbackCoverUrl = task.fallbackCoverUrl,
                    siteId = task.siteId,
                    isCoverResolvedFromPeer = task.isCoverResolvedFromPeer,
                    isManualCover = task.isManualCover
                )
            }
            val upgraded = runCatching {
                container.crossSiteCoverResolver.applyCachedCovers(probes)
            }.getOrNull()
            activeCoverUpgrades = if (upgraded == null) {
                emptyMap()
            } else {
                buildMap {
                    rawActiveTasks.forEachIndexed { idx, task ->
                        val next = upgraded.getOrElse(idx) { probes[idx] }
                        if (next.coverUrl != task.coverUrl ||
                            next.fallbackCoverUrl != task.fallbackCoverUrl ||
                            next.isCoverResolvedFromPeer != task.isCoverResolvedFromPeer ||
                            next.isManualCover != task.isManualCover
                        ) {
                            put(task.taskKey, next)
                        }
                    }
                }
            }
        }
    }
    activeTasks = remember(rawActiveTasks, activeCoverUpgrades) {
        if (activeCoverUpgrades.isEmpty()) {
            rawActiveTasks
        } else {
            rawActiveTasks.map { task ->
                val next = activeCoverUpgrades[task.taskKey] ?: return@map task
                task.copy(
                    coverUrl = next.coverUrl,
                    fallbackCoverUrl = next.fallbackCoverUrl,
                    isCoverResolvedFromPeer = next.isCoverResolvedFromPeer,
                    isManualCover = next.isManualCover
                )
            }
        }
    }

    var offlineVideos by remember { mutableStateOf<List<CachedVideoMedia>>(emptyList()) }
    var watchPercents by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var episodeCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var deletingVideoKey by remember { mutableStateOf<String?>(null) }
    var pinningVideoKey by remember { mutableStateOf<String?>(null) }
    var pendingDeleteVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }
    var previewTitleVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }

    suspend fun refreshOfflineVideos() {
        // 已离线 Tab 同时展示手动下载与用户钉住的普通缓存，两者归属不同但都存活于离线池
        val rawItems = (runCatching { container.cacheManager.mediaVideos() }.getOrDefault(emptyList()) +
            runCatching { container.cacheManager.manualDownloadVideos() }.getOrDefault(emptyList()))
            .filter { it.isPinned || it.offlineBytes > 0L }
            .distinctBy { it.cacheItemKey }
        val items = rawItems.withLocal123Covers(container.crossSiteCoverResolver)
        val records = runCatching { container.historyRepository.getAllRecords() }
            .getOrDefault(emptyList())
        val (enrichedItems, computedPercents, computedEpisodeCounts) = withContext(Dispatchers.Default) {
            val recordById = records.associateBy { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }
            val withDurations = items.map { item ->
                if (item.durationText.isNotBlank()) {
                    item
                } else {
                    val rec = recordById[item.videoId]
                    val fallbackDuration = when {
                        item.watchedDurationMs > 0L -> formatDuration(item.watchedDurationMs)
                        rec != null && rec.video.durationText.isNotBlank() -> rec.video.durationText
                        rec != null && rec.durationMs > 0L -> formatDuration(rec.durationMs)
                        else -> ""
                    }
                    if (fallbackDuration.isNotBlank()) item.copy(durationText = fallbackDuration) else item
                }
            }
            val percents = withDurations.associate { item ->
                val percent = when {
                    item.watchedDurationMs > 0L ->
                        ((item.watchedPositionMs.toFloat() / item.watchedDurationMs) * 100f)
                            .roundToInt().coerceIn(0, 100)
                    else -> {
                        val rec = recordById[item.videoId]
                        if (rec != null && rec.episodeIndex == item.episodeIndex && rec.durationMs > 0L) {
                            (rec.progress * 100f).roundToInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                    }
                }
                item.cacheItemKey to percent
            }
            val counts = withDurations.groupBy { it.videoId }.mapValues { (videoId, group) ->
                maxOf(
                    group.maxOf { it.episodeCount },
                    recordById[videoId]?.video?.episodeCount ?: 1
                )
            }
            Triple(withDurations, percents, counts)
        }
        offlineVideos = enrichedItems
        watchPercents = computedPercents
        episodeCounts = computedEpisodeCounts
    }

    LaunchedEffect(resumeTick, revision, mappingRevision) {
        refreshOfflineVideos()
    }

    fun deleteOfflineVideo(target: CachedVideoMedia) {
        if (deletingVideoKey != null) return
        deletingVideoKey = target.cacheItemKey
        pendingDeleteVideo = null
        val beforeBytes = target.bytes
        scope.launch {
            val cleared = runCatching {
                container.cacheManager.clearMediaVideo(
                    videoId = target.videoId,
                    episodeIndex = target.episodeIndex.takeIf { target.isKnownVideo }
                )
            }.getOrDefault(false)
            if (cleared) {
                container.offlineDownloadManager.removeTask(
                    target.videoId,
                    target.episodeIndex.takeIf { target.isKnownVideo }
                )
            }
            container.offlineDownloadManager.notifyCacheChanged()
            refreshOfflineVideos()
            deletingVideoKey = null
            snackbarHostState.showAppSnackbar(
                message = if (cleared) {
                    resources.getString(R.string.storage_cleared, formatCacheSize(beforeBytes))
                } else {
                    resources.getString(R.string.storage_media_video_busy)
                },
                tone = if (cleared) SnackbarTone.Success else SnackbarTone.Error
            )
        }
    }

    fun unpinOfflineVideo(target: CachedVideoMedia) {
        if (!target.isKnownVideo || pinningVideoKey != null) return
        pinningVideoKey = target.cacheItemKey
        scope.launch {
            val ok = runCatching {
                container.cacheManager.unpinMediaVideo(target.videoId, target.episodeIndex)
            }.getOrDefault(false)
            if (ok) {
                container.offlineDownloadManager.removeTask(target.videoId, target.episodeIndex)
            }
            container.offlineDownloadManager.notifyCacheChanged()
            refreshOfflineVideos()
            pinningVideoKey = null
            snackbarHostState.showAppSnackbar(
                message = resources.getString(
                    if (ok) R.string.storage_media_unpinned_toast
                    else R.string.storage_media_unpin_failed
                ),
                tone = if (ok) SnackbarTone.Success else SnackbarTone.Error
            )
        }
    }

    val pageHazeState = rememberHazeState()
    val initialPage = if (activeTasks.isNotEmpty()) 0 else 1
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, 1),
        pageCount = { 2 }
    )
    val totalHeaderInset = floatingHeaderTopInset() + DOWNLOADS_TAB_BAR_HEIGHT
    val bottomInset = LocalBottomBarInset.current
    Box(modifier = Modifier.fillMaxSize()) {
        DownloadsPagerContent(
            activeTasks = activeTasks,
            offlineVideos = offlineVideos,
            watchPercents = watchPercents,
            episodeCounts = episodeCounts,
            isMediaVideoActive = isMediaVideoActive,
            deletingVideoKey = deletingVideoKey,
            pinningVideoKey = pinningVideoKey,
            initialPage = initialPage,
            pagerState = pagerState,
            showTabBar = false,
            topInset = totalHeaderInset,
            bottomInset = bottomInset,
            onOpenVideo = { siteId, rawVideoId ->
                haptics.tick()
                onVideoClick(siteId, rawVideoId)
            },
            onPauseTask = { task ->
                haptics.tick()
                if (task.isByteProgress) {
                    container.mp4DownloadManager.pauseDownload(task.videoId, task.episodeIndex)
                } else {
                    container.offlineDownloadManager.pauseDownload(task.videoId, task.episodeIndex)
                }
            },
            onResumeTask = { task ->
                haptics.tick()
                requestNotificationPermissionOnce()
                val ok = if (task.isByteProgress) {
                    container.mp4DownloadManager.resumeDownload(task.videoId, task.episodeIndex)
                } else {
                    container.offlineDownloadManager.resumeDownload(
                        task.videoId,
                        task.episodeIndex
                    )
                }
                if (!ok) {
                    scope.launch {
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(R.string.downloads_resume_unavailable)
                        )
                    }
                }
            },
            onCancelTask = { task ->
                haptics.confirm()
                if (task.isByteProgress) {
                    container.mp4DownloadManager.cancelDownload(task.videoId, task.episodeIndex)
                } else {
                    container.offlineDownloadManager.cancelDownload(task.videoId, task.episodeIndex)
                }
            },
            onPauseAll = {
                haptics.tick()
                activeTasks
                    .filter { it.status == OfflineDownloadStatus.DOWNLOADING }
                    .forEach {
                        if (it.isByteProgress) {
                            container.mp4DownloadManager.pauseDownload(it.videoId, it.episodeIndex)
                        } else {
                            container.offlineDownloadManager.pauseDownload(it.videoId, it.episodeIndex)
                        }
                    }
            },
            onResumeAll = {
                haptics.tick()
                requestNotificationPermissionOnce()
                var anyUnavailable = false
                activeTasks
                    .filter {
                        it.status == OfflineDownloadStatus.PAUSED ||
                            it.status == OfflineDownloadStatus.FAILED
                    }
                    .forEach {
                        val ok = if (it.isByteProgress) {
                            container.mp4DownloadManager.resumeDownload(it.videoId, it.episodeIndex)
                        } else {
                            container.offlineDownloadManager.resumeDownload(
                                it.videoId,
                                it.episodeIndex
                            )
                        }
                        if (!ok) anyUnavailable = true
                    }
                if (anyUnavailable) {
                    scope.launch {
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(R.string.downloads_resume_unavailable)
                        )
                    }
                }
            },
            onPreviewTitle = { item ->
                haptics.tick()
                previewTitleVideo = item
            },
            onUnpinOfflineVideo = { item ->
                haptics.tick()
                unpinOfflineVideo(item)
            },
            onRequestDeleteOfflineVideo = { item ->
                haptics.confirm()
                pendingDeleteVideo = item
            },
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f)
        )

        FloatingGlassHeader(
            hazeState = pageHazeState,
            bottomHeight = DOWNLOADS_TAB_BAR_HEIGHT,
            overflowHeight = 32.dp,
            bottomContent = {
                DownloadsGlassTabBar(
                    pagerState = pagerState,
                    activeCount = activeTasks.size,
                    completedCount = offlineVideos.size,
                    hazeState = pageHazeState,
                    onSelectPage = { page ->
                        scope.launch { pagerState.animateScrollToPage(page) }
                    }
                )
            },
            modifier = Modifier.align(Alignment.TopCenter),
            navigationIcon = {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onBack()
                    },
                    hazeState = pageHazeState
                ) {
                    Icon(
                        AppIcons.ArrowBack,
                        contentDescription = stringResource(R.string.downloads_back)
                    )
                }
            },
            title = {
                FloatingHeaderTitle(text = stringResource(R.string.downloads_title))
            },
            actions = {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onOpenStorage()
                    },
                    hazeState = pageHazeState
                ) {
                    Icon(
                        imageVector = AppIcons.CleaningServices,
                        contentDescription = "存储空间"
                    )
                }
            }
        )

        AppSnackbarHost(
            snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
            hazeState = pageHazeState
        )
    }

    val confirmTarget = pendingDeleteVideo
    if (confirmTarget != null) {
        val confirmEpCount = maxOf(
            confirmTarget.episodeCount,
            episodeCounts[confirmTarget.videoId] ?: 1
        )
        val displayTitle = if (confirmTarget.isKnownVideo) {
            if (confirmEpCount > 1 || confirmTarget.episodeIndex > 0) {
                val epLabel = confirmTarget.episodeLabel.ifBlank {
                    stringResource(R.string.history_episode_badge, confirmTarget.episodeIndex + 1)
                }
                "${confirmTarget.title}（$epLabel）"
            } else {
                confirmTarget.title
            }
        } else {
            stringResource(R.string.storage_media_unattributed_title)
        }
        val isDownloadConfirm = confirmTarget.isManualDownload
        AppAlertDialog(
            onDismissRequest = { pendingDeleteVideo = null },
            title = {
                Text(
                    if (isDownloadConfirm) MANUAL_DOWNLOAD_DELETE_TITLE
                    else stringResource(R.string.storage_media_video_confirm_title)
                )
            },
            text = {
                if (confirmTarget.isMp4File) {
                    Text(
                        stringResource(
                            R.string.storage_media_mp4_delete_body,
                            displayTitle,
                            formatCacheSize(confirmTarget.bytes)
                        )
                    )
                } else if (isDownloadConfirm) {
                    Text(
                        MANUAL_DOWNLOAD_DELETE_BODY.format(
                            displayTitle,
                            confirmTarget.segmentCount,
                            formatCacheSize(confirmTarget.bytes)
                        )
                    )
                } else {
                    Text(
                        stringResource(
                            R.string.storage_media_video_confirm_body,
                            displayTitle,
                            confirmTarget.segmentCount,
                            formatCacheSize(confirmTarget.bytes)
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.confirm()
                        deleteOfflineVideo(confirmTarget)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.storage_confirm_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteVideo = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    val titleTarget = previewTitleVideo
    if (titleTarget != null) {
        val compactCode = if (titleTarget.isMp4File && titleTarget.code.isBlank()) {
            ""
        } else {
            formatCompactCacheCode(
                titleTarget.code,
                titleTarget.title,
                titleTarget.videoId
            )
        }
        val fullTitle = titleTarget.title.ifBlank { titleTarget.videoId }
        AppAlertDialog(
            onDismissRequest = { previewTitleVideo = null },
            title = {
                Text(
                    text = compactCode.ifBlank { stringResource(R.string.storage_media_full_title) },
                    color = if (compactCode.isNotBlank()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            },
            text = { Text(text = fullTitle) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            haptics.tick()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText(null, fullTitle))
                            previewTitleVideo = null
                            scope.launch {
                                snackbarHostState.showAppSnackbar(
                                    message = resources.getString(R.string.player_url_copied),
                                    tone = SnackbarTone.Success
                                )
                            }
                        }
                    ) {
                        Text(stringResource(R.string.storage_media_copy_title))
                    }
                    if (titleTarget.isKnownVideo) {
                        TextButton(
                            onClick = {
                                haptics.tick()
                                previewTitleVideo = null
                                onVideoClick(titleTarget.siteId, titleTarget.rawVideoId)
                            }
                        ) {
                            Text(stringResource(R.string.storage_media_play_video))
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { previewTitleVideo = null }) {
                    Text(stringResource(R.string.common_close))
                }
            }
        )
    }
}

