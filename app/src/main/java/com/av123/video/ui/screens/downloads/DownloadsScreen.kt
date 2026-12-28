package com.av123.video.ui.screens.downloads

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassIconButton
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.material3.TopAppBar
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
import com.av123.video.ui.screens.storage.CachedVideoMediaRow
import com.av123.video.ui.screens.storage.MANUAL_DOWNLOAD_DELETE_BODY
import com.av123.video.ui.screens.storage.MANUAL_DOWNLOAD_DELETE_TITLE
import com.av123.video.ui.screens.storage.extractCleanCacheTitle
import com.av123.video.ui.screens.storage.formatCompactCacheCode
import com.av123.video.ui.screens.storage.withLocal123Covers
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.formatDuration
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
            .sortedByDescending { it.updatedAtMs }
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
        val (computedPercents, computedEpisodeCounts) = withContext(Dispatchers.Default) {
            val recordById = records.associateBy { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }
            val percents = items.associate { item ->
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
            val counts = items.groupBy { it.videoId }.mapValues { (videoId, group) ->
                maxOf(
                    group.maxOf { it.episodeCount },
                    recordById[videoId]?.video?.episodeCount ?: 1
                )
            }
            percents to counts
        }
        offlineVideos = items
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
    Box(modifier = Modifier.fillMaxSize()) {
        DownloadsPagerContent(
            activeTasks = activeTasks,
            offlineVideos = offlineVideos,
            watchPercents = watchPercents,
            episodeCounts = episodeCounts,
            isMediaVideoActive = isMediaVideoActive,
            deletingVideoKey = deletingVideoKey,
            pinningVideoKey = pinningVideoKey,
            initialPage = if (activeTasks.isNotEmpty()) 0 else 1,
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
                .padding(top = floatingHeaderTopInset())
        )

        FloatingGlassHeader(
            hazeState = pageHazeState,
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
                .navigationBarsPadding()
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

/**
 * 离线与下载双标签滑动主体：顶部 [PrimaryTabRow] 与下方 [HorizontalPager] 共享同一 [pagerState]，
 * 支持点击标签平滑翻页与左右手势滑动切换「正在下载」「已离线」。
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
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, 1),
        pageCount = { 2 }
    )

    Column(modifier = modifier) {
        PrimaryTabRow(selectedTabIndex = pagerState.currentPage) {
            Tab(
                selected = pagerState.currentPage == 0,
                onClick = {
                    haptics.tick()
                    scope.launch { pagerState.animateScrollToPage(0) }
                },
                text = {
                    Text(
                        text = if (activeTasks.isNotEmpty()) {
                            stringResource(R.string.downloads_tab_active_count, activeTasks.size)
                        } else {
                            stringResource(R.string.downloads_tab_active)
                        },
                        maxLines = 1
                    )
                }
            )
            Tab(
                selected = pagerState.currentPage == 1,
                onClick = {
                    haptics.tick()
                    scope.launch { pagerState.animateScrollToPage(1) }
                },
                text = {
                    Text(
                        text = if (offlineVideos.isNotEmpty()) {
                            stringResource(
                                R.string.downloads_tab_completed_count,
                                offlineVideos.size
                            )
                        } else {
                            stringResource(R.string.downloads_tab_completed)
                        },
                        maxLines = 1
                    )
                }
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
            modifier = Modifier.fillMaxSize()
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
            top = 12.dp,
            bottom = 28.dp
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
            modifier = Modifier.fillMaxSize()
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
            top = 12.dp,
            bottom = 28.dp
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
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = AppShapes.Large,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = appCardContainerColor()
                ),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    offlineVideos.forEachIndexed { index, item ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 8.dp),
                                thickness = 0.8.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                        CachedVideoMediaRow(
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
                            onCoverLongClick = {},
                            onPinToggle = { onUnpinOfflineVideo(item) },
                            onDeleteClick = { onRequestDeleteOfflineVideo(item) },
                            // 手动下载不能被解除锁定迁回自动池，只保留删除入口
                            showPinToggle = !item.isManualDownload
                        )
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
                append(" · ")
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
    } else {
        ""
    }
    val modeLabel = when {
        task.isByteProgress -> stringResource(R.string.downloads_mode_mp4_full)
        task.mode == OfflineDownloadMode.FULL_EPISODE -> stringResource(R.string.downloads_mode_full)
        else -> stringResource(
            R.string.downloads_mode_range,
            formatDuration(task.rangeStartMs ?: 0L),
            formatDuration(task.rangeEndMs ?: 0L)
        )
    }
    val statusLabel = when (task.status) {
        OfflineDownloadStatus.DOWNLOADING -> stringResource(R.string.detail_offline_status_downloading)
        OfflineDownloadStatus.PAUSED -> stringResource(R.string.detail_offline_status_paused)
        OfflineDownloadStatus.FAILED -> stringResource(R.string.detail_offline_status_failed)
        OfflineDownloadStatus.COMPLETED -> stringResource(R.string.detail_offline_status_completed)
        OfflineDownloadStatus.CANCELLED -> ""
    }
    val pct = (task.progress * 100f).toInt().coerceIn(0, 100)
    val isFailed = task.status == OfflineDownloadStatus.FAILED

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Large,
        colors = CardDefaults.elevatedCardColors(containerColor = appCardContainerColor()),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.Small)
                    .clickable(onClick = onOpenVideo),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val context = LocalContext.current
                Box(
                    modifier = Modifier
                        .width(92.dp)
                        .aspectRatio(CoverUrlPolicy.aspectRatioForSite(task.siteId))
                        .clip(AppShapes.Small)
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
                }
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            lineHeight = 18.sp
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = AppShapes.Small,
                            color = if (isFailed) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            }
                        ) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isFailed) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = if (episodeTag.isNotBlank()) "$episodeTag · $modeLabel" else modeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { task.progress },
                modifier = Modifier.fillMaxWidth(),
                gapSize = 0.dp,
                drawStopIndicator = {}
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (task.isByteProgress) {
                        if (task.totalBytes > 0L) {
                            "${formatCacheSize(task.bytesDownloaded)} / ${formatCacheSize(task.totalBytes)}（$pct%）"
                        } else {
                            "已下载 ${formatCacheSize(task.bytesDownloaded)}"
                        }
                    } else {
                        "${task.completedSegments}/${task.totalSegments} 分片（$pct%）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!task.isByteProgress) {
                    Text(
                        text = formatCacheSize(task.bytesDownloaded),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (!task.errorMessage.isNullOrBlank()) {
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (task.status) {
                    OfflineDownloadStatus.DOWNLOADING -> OutlinedButton(
                        onClick = onPause,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.detail_offline_pause))
                    }
                    OfflineDownloadStatus.PAUSED -> FilledTonalButton(
                        onClick = onResume,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.detail_offline_resume))
                    }
                    OfflineDownloadStatus.FAILED -> FilledTonalButton(
                        onClick = onResume,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.detail_offline_retry))
                    }
                    else -> {}
                }
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.detail_offline_cancel))
                }
            }
        }
    }
}
