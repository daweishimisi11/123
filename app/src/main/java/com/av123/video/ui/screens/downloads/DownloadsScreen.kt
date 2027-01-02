package com.av123.video.ui.screens.downloads

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.lock.LocalAppLockState
import com.av123.video.ui.screens.storage.MANUAL_DOWNLOAD_DELETE_BODY
import com.av123.video.ui.screens.storage.MANUAL_DOWNLOAD_DELETE_TITLE
import com.av123.video.ui.screens.storage.withLocal123Covers
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberDownloadNotificationPermissionRequester
import com.av123.video.ui.util.rememberResumeTick
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 离线与下载管理页：统一查看进行中任务（暂停 / 继续 / 重试 / 取消）
 * 与已离线锁定缓存的视频/选集（播放 / 解除锁定 / 删除），两个分栏均支持长按多选编辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onOpenStorage: () -> Unit
) {
    val container = LocalAppContainer.current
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

    // 按首次入列时间 createdAtMs 稳定降序（新任务固定在最上，暂停/继续/进度刷新不再互换位置）
    val rawActiveTasks = remember(tasksMap) {
        tasksMap.values
            .filter {
                it.status == OfflineDownloadStatus.DOWNLOADING ||
                    it.status == OfflineDownloadStatus.PAUSED ||
                    it.status == OfflineDownloadStatus.FAILED
            }
            .sortedWith(
                compareByDescending<OfflineDownloadTask> { it.createdAtMs }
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

    val activeTaskCacheKeys = remember(rawActiveTasks) {
        rawActiveTasks.map { "${it.videoId}#${it.episodeIndex}" }.toSet()
    }
    var offlineVideos by remember { mutableStateOf<List<CachedVideoMedia>>(emptyList()) }
    var watchPercents by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var episodeCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var deletingVideoKey by remember { mutableStateOf<String?>(null) }
    var pinningVideoKey by remember { mutableStateOf<String?>(null) }
    var pendingDeleteVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }
    var pendingBatchDeleteVideos by remember { mutableStateOf<List<CachedVideoMedia>?>(null) }
    var pendingBatchCancelTasks by remember { mutableStateOf<List<OfflineDownloadTask>?>(null) }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedActiveKeys by remember { mutableStateOf(emptySet<String>()) }
    var selectedCompletedKeys by remember { mutableStateOf(emptySet<String>()) }

    fun exitSelection() {
        selectionMode = false
        selectedActiveKeys = emptySet()
        selectedCompletedKeys = emptySet()
    }

    BackHandler(enabled = selectionMode) {
        exitSelection()
    }

    suspend fun refreshOfflineVideos() {
        // 已离线 Tab 仅展示已完成的离线下载（HLS 须全部落盘升格为 kind=download，MP4 仅已完结），
        // 并排除仍处于队列中的活跃/暂停/失败任务，避免未下载完的分片混入「已离线」或计入总大小。
        val rawItems = runCatching { container.cacheManager.manualDownloadVideos() }
            .getOrDefault(emptyList())
            .filter { it.offlineBytes > 0L && it.cacheItemKey !in activeTaskCacheKeys }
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
                        item.watchedDurationMs > 0L -> formatDurationOrEmpty(item.watchedDurationMs)
                        rec != null && rec.video.durationText.isNotBlank() -> rec.video.durationText
                        rec != null && rec.durationMs > 0L -> formatDurationOrEmpty(rec.durationMs)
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

    LaunchedEffect(resumeTick, revision, mappingRevision, activeTaskCacheKeys) {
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

    fun deleteOfflineVideosBatch(targets: List<CachedVideoMedia>) {
        if (targets.isEmpty()) return
        pendingBatchDeleteVideos = null
        exitSelection()
        scope.launch {
            var deletedCount = 0
            var skippedCount = 0
            var freedBytes = 0L
            targets.forEach { target ->
                if (isMediaVideoActive(target.videoId)) {
                    skippedCount++
                } else {
                    val cleared = runCatching {
                        container.cacheManager.clearMediaVideo(
                            videoId = target.videoId,
                            episodeIndex = target.episodeIndex.takeIf { target.isKnownVideo }
                        )
                    }.getOrDefault(false)
                    if (cleared) {
                        deletedCount++
                        freedBytes += target.bytes
                        container.offlineDownloadManager.removeTask(
                            target.videoId,
                            target.episodeIndex.takeIf { target.isKnownVideo }
                        )
                    } else {
                        skippedCount++
                    }
                }
            }
            container.offlineDownloadManager.notifyCacheChanged()
            refreshOfflineVideos()
            val message = when {
                deletedCount == 0 && skippedCount > 0 ->
                    resources.getString(R.string.storage_media_video_busy)
                skippedCount > 0 ->
                    resources.getString(R.string.downloads_batch_deleted_with_skip, deletedCount, skippedCount)
                else ->
                    resources.getString(
                        R.string.downloads_batch_deleted_toast,
                        deletedCount,
                        formatCacheSize(freedBytes)
                    )
            }
            snackbarHostState.showAppSnackbar(
                message = message,
                tone = if (deletedCount > 0) SnackbarTone.Success else SnackbarTone.Error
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

    fun cancelTasks(tasks: List<OfflineDownloadTask>) {
        tasks.forEach { task ->
            if (task.isByteProgress) {
                container.mp4DownloadManager.cancelDownload(task.videoId, task.episodeIndex)
            } else {
                container.offlineDownloadManager.cancelDownload(task.videoId, task.episodeIndex)
            }
        }
    }

    fun pauseTasks(tasks: List<OfflineDownloadTask>) {
        tasks.filter { it.status == OfflineDownloadStatus.DOWNLOADING }.forEach { task ->
            if (task.isByteProgress) {
                container.mp4DownloadManager.pauseDownload(task.videoId, task.episodeIndex)
            } else {
                container.offlineDownloadManager.pauseDownload(task.videoId, task.episodeIndex)
            }
        }
    }

    fun resumeTasks(tasks: List<OfflineDownloadTask>) {
        val candidates = tasks.filter {
            it.status == OfflineDownloadStatus.PAUSED ||
                it.status == OfflineDownloadStatus.FAILED
        }
        if (candidates.isEmpty()) return
        requestNotificationPermissionOnce()
        var anyUnavailable = false
        candidates.forEach { task ->
            val ok = if (task.isByteProgress) {
                container.mp4DownloadManager.resumeDownload(task.videoId, task.episodeIndex)
            } else {
                container.offlineDownloadManager.resumeDownload(task.videoId, task.episodeIndex)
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
    }

    val pageHazeState = rememberHazeState()
    val initialPage = if (activeTasks.isNotEmpty()) 0 else 1
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, 1),
        pageCount = { 2 }
    )
    // 切换分栏时退出多选编辑，避免跨 Tab 选择混淆
    LaunchedEffect(pagerState.currentPage) {
        if (selectionMode) exitSelection()
    }
    LaunchedEffect(activeTasks, offlineVideos, activePlaybackRevision) {
        val validActive = activeTasks.map { it.taskKey }.toSet()
        selectedActiveKeys = selectedActiveKeys intersect validActive
        val validCompleted = offlineVideos
            .filter { !isMediaVideoActive(it.videoId) }
            .map { it.cacheItemKey }
            .toSet()
        selectedCompletedKeys = selectedCompletedKeys intersect validCompleted
        if (selectionMode && pagerState.currentPage == 0 && validActive.isEmpty()) {
            exitSelection()
        } else if (selectionMode && pagerState.currentPage == 1 && validCompleted.isEmpty()) {
            exitSelection()
        }
    }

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
            selectionMode = selectionMode,
            selectedActiveKeys = selectedActiveKeys,
            selectedCompletedKeys = selectedCompletedKeys,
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
                pauseTasks(listOf(task))
            },
            onResumeTask = { task ->
                haptics.tick()
                resumeTasks(listOf(task))
            },
            onCancelTask = { task ->
                haptics.confirm()
                cancelTasks(listOf(task))
            },
            onPauseAll = {
                haptics.tick()
                pauseTasks(activeTasks)
            },
            onResumeAll = {
                haptics.tick()
                resumeTasks(activeTasks)
            },
            onEnterActiveSelection = { key ->
                haptics.confirm()
                selectionMode = true
                selectedActiveKeys = setOf(key)
                selectedCompletedKeys = emptySet()
            },
            onToggleActiveSelection = { key ->
                haptics.tick()
                selectedActiveKeys = if (key in selectedActiveKeys) {
                    selectedActiveKeys - key
                } else {
                    selectedActiveKeys + key
                }
            },
            onEnterCompletedSelection = { key ->
                haptics.confirm()
                selectionMode = true
                selectedCompletedKeys = setOf(key)
                selectedActiveKeys = emptySet()
            },
            onToggleCompletedSelection = { key ->
                haptics.tick()
                selectedCompletedKeys = if (key in selectedCompletedKeys) {
                    selectedCompletedKeys - key
                } else {
                    selectedCompletedKeys + key
                }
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

        val isActivePage = pagerState.currentPage == 0
        val selectableCompletedKeys = remember(offlineVideos, activePlaybackRevision) {
            offlineVideos.filter { !isMediaVideoActive(it.videoId) }.map { it.cacheItemKey }.toSet()
        }
        val selectedTasks = remember(activeTasks, selectedActiveKeys) {
            activeTasks.filter { it.taskKey in selectedActiveKeys }
        }
        val selectedCompletedItems = remember(offlineVideos, selectedCompletedKeys) {
            offlineVideos.filter { it.cacheItemKey in selectedCompletedKeys }
        }

        val motionEnabled = rememberSystemMotionEnabled()
        val isLockedOrPending = LocalAppLockState.current?.isLockedOrPendingRelock() == true
        val animateTopBars = motionEnabled && !isLockedOrPending
        val selectionTransitionState = remember { MutableTransitionState(selectionMode) }
        selectionTransitionState.targetState = selectionMode
        val currentCount = if (isActivePage) selectedActiveKeys.size else selectedCompletedKeys.size
        val currentAllSelected = if (isActivePage) {
            activeTasks.isNotEmpty() && selectedActiveKeys.size == activeTasks.size
        } else {
            selectableCompletedKeys.isNotEmpty() &&
                selectedCompletedKeys.size == selectableCompletedKeys.size
        }
        val currentCanPause = selectedTasks.any { it.status == OfflineDownloadStatus.DOWNLOADING }
        val currentCanResume = selectedTasks.any {
            it.status == OfflineDownloadStatus.PAUSED || it.status == OfflineDownloadStatus.FAILED
        }
        var lastCount by remember { mutableIntStateOf(0) }
        var lastAllSelected by remember { mutableStateOf(false) }
        var lastIsActiveTab by remember { mutableStateOf(isActivePage) }
        var lastCanPause by remember { mutableStateOf(false) }
        var lastCanResume by remember { mutableStateOf(false) }
        LaunchedEffect(
            selectionMode,
            currentCount,
            currentAllSelected,
            isActivePage,
            currentCanPause,
            currentCanResume
        ) {
            if (selectionMode) {
                lastCount = currentCount
                lastAllSelected = currentAllSelected
                lastIsActiveTab = isActivePage
                lastCanPause = currentCanPause
                lastCanResume = currentCanResume
            }
        }
        val selectionEnter = remember(animateTopBars) {
            if (animateTopBars) {
                fadeIn(
                    animationSpec = tween(
                        durationMillis = Motion.FADE_THROUGH_MS,
                        easing = Motion.EmphasizedDecelerateEasing
                    )
                ) + slideInVertically(
                    animationSpec = tween(
                        durationMillis = Motion.FADE_THROUGH_MS,
                        easing = Motion.EmphasizedDecelerateEasing
                    ),
                    initialOffsetY = { -it / 8 }
                )
            } else {
                EnterTransition.None
            }
        }
        val selectionExit = remember(animateTopBars) {
            if (animateTopBars) {
                fadeOut(
                    animationSpec = tween(
                        durationMillis = Motion.OVERLAY_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    )
                ) + slideOutVertically(
                    animationSpec = tween(
                        durationMillis = Motion.OVERLAY_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    ),
                    targetOffsetY = { -it / 8 }
                ) + scaleOut(
                    animationSpec = tween(
                        durationMillis = Motion.OVERLAY_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    ),
                    targetScale = 0.965f,
                    transformOrigin = TransformOrigin(0.5f, 0f)
                )
            } else {
                ExitTransition.None
            }
        }
        val isSelectionFullyShown = selectionMode &&
            selectionTransitionState.isIdle &&
            selectionTransitionState.currentState
        val normalBarInteractive = !selectionMode && selectionTransitionState.isIdle
        val normalBarAlpha by animateFloatAsState(
            targetValue = if (selectionMode) 0f else 1f,
            animationSpec = if (!animateTopBars) {
                snap()
            } else if (selectionMode) {
                tween(
                    durationMillis = Motion.OVERLAY_MS,
                    easing = Motion.EmphasizedAccelerateEasing
                )
            } else {
                tween(
                    durationMillis = Motion.FADE_THROUGH_MS,
                    easing = Motion.EmphasizedDecelerateEasing
                )
            },
            label = "downloadsNormalTopBarAlpha"
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            if (!isSelectionFullyShown) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = normalBarAlpha }
                        .then(
                            if (normalBarInteractive) {
                                Modifier
                            } else {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                                .changes
                                                .forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                        )
                ) {
                    FloatingGlassHeader(
                        hazeState = pageHazeState,
                        bottomHeight = DOWNLOADS_TAB_BAR_HEIGHT,
                        overflowHeight = 28.dp,
                        bottomContent = {
                            DownloadsGlassTabBar(
                                pagerState = pagerState,
                                activeCount = activeTasks.size,
                                completedCount = offlineVideos.size,
                                hazeState = pageHazeState,
                                onSelectPage = { page ->
                                    if (normalBarInteractive) {
                                        scope.launch { pagerState.animateScrollToPage(page) }
                                    }
                                }
                            )
                        },
                        navigationIcon = {
                            GlassIconButton(
                                onClick = {
                                    if (normalBarInteractive) {
                                        haptics.tick()
                                        onBack()
                                    }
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
                                    if (normalBarInteractive) {
                                        haptics.tick()
                                        onOpenStorage()
                                    }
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
                }
            }

            AnimatedVisibility(
                visibleState = selectionTransitionState,
                enter = selectionEnter,
                exit = selectionExit,
                label = "downloadsSelectionTopBar"
            ) {
                val isInteractive = transition.targetState == EnterExitState.Visible && !isLockedOrPending
                val displayIsActiveTab = if (isInteractive) isActivePage else lastIsActiveTab
                val displayCount = if (isInteractive) currentCount else lastCount
                val displayAllSelected = if (isInteractive) currentAllSelected else lastAllSelected
                val displayCanPause = if (isInteractive) currentCanPause else lastCanPause
                val displayCanResume = if (isInteractive) currentCanResume else lastCanResume
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isInteractive) {
                                Modifier
                            } else {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                                .changes
                                                .forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                        )
                ) {
                    DownloadsSelectionTopBar(
                        isActiveTab = displayIsActiveTab,
                        count = displayCount,
                        allSelected = displayAllSelected,
                        canPauseSelected = displayCanPause,
                        canResumeSelected = displayCanResume,
                        pagerState = pagerState,
                        activeCount = activeTasks.size,
                        completedCount = offlineVideos.size,
                        hazeState = pageHazeState,
                        onSelectPage = { page ->
                            if (isInteractive) {
                                scope.launch { pagerState.animateScrollToPage(page) }
                            }
                        },
                        onClose = {
                            if (isInteractive) exitSelection()
                        },
                        onToggleAll = {
                            if (!isInteractive) return@DownloadsSelectionTopBar
                            if (isActivePage) {
                                selectedActiveKeys = if (currentAllSelected) {
                                    emptySet()
                                } else {
                                    activeTasks.map { it.taskKey }.toSet()
                                }
                            } else {
                                selectedCompletedKeys = if (currentAllSelected) {
                                    emptySet()
                                } else {
                                    selectableCompletedKeys
                                }
                            }
                        },
                        onPauseSelected = {
                            if (!isInteractive) return@DownloadsSelectionTopBar
                            pauseTasks(selectedTasks)
                            exitSelection()
                        },
                        onResumeSelected = {
                            if (!isInteractive) return@DownloadsSelectionTopBar
                            resumeTasks(selectedTasks)
                            exitSelection()
                        },
                        onDeleteSelected = {
                            if (!isInteractive) return@DownloadsSelectionTopBar
                            if (isActivePage) {
                                if (selectedTasks.isNotEmpty()) {
                                    pendingBatchCancelTasks = selectedTasks
                                }
                            } else {
                                if (selectedCompletedItems.isNotEmpty()) {
                                    pendingBatchDeleteVideos = selectedCompletedItems
                                }
                            }
                        }
                    )
                }
            }
        }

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

    val batchOffline = pendingBatchDeleteVideos
    if (!batchOffline.isNullOrEmpty()) {
        val totalBytes = remember(batchOffline) { batchOffline.sumOf { it.bytes } }
        AppAlertDialog(
            onDismissRequest = { pendingBatchDeleteVideos = null },
            title = { Text(stringResource(R.string.downloads_batch_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.downloads_batch_delete_body,
                        batchOffline.size,
                        formatCacheSize(totalBytes)
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.confirm()
                        deleteOfflineVideosBatch(batchOffline)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.storage_confirm_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBatchDeleteVideos = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    val batchCancel = pendingBatchCancelTasks
    if (!batchCancel.isNullOrEmpty()) {
        AppAlertDialog(
            onDismissRequest = { pendingBatchCancelTasks = null },
            title = { Text(stringResource(R.string.downloads_batch_cancel_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.downloads_batch_cancel_body,
                        batchCancel.size
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.confirm()
                        pendingBatchCancelTasks = null
                        cancelTasks(batchCancel)
                        exitSelection()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.downloads_cancel_selected))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBatchCancelTasks = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

private fun formatDurationOrEmpty(ms: Long): String =
    com.av123.video.ui.util.formatDuration(ms)

/**
 * 下载管理页多选编辑悬浮顶栏：保持与普通模式相同的 [DOWNLOADS_TAB_BAR_HEIGHT] 底部高度，
 * 避免进入/退出多选时列表发生纵向跳动。
 */
@Composable
private fun DownloadsSelectionTopBar(
    isActiveTab: Boolean,
    count: Int,
    allSelected: Boolean,
    canPauseSelected: Boolean,
    canResumeSelected: Boolean,
    pagerState: androidx.compose.foundation.pager.PagerState,
    activeCount: Int,
    completedCount: Int,
    hazeState: HazeState?,
    onSelectPage: (Int) -> Unit,
    onClose: () -> Unit,
    onToggleAll: () -> Unit,
    onPauseSelected: () -> Unit,
    onResumeSelected: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    val haptics = rememberAppHaptics()
    FloatingGlassHeader(
        hazeState = hazeState,
        bottomHeight = DOWNLOADS_TAB_BAR_HEIGHT,
        overflowHeight = 28.dp,
        bottomContent = {
            DownloadsGlassTabBar(
                pagerState = pagerState,
                activeCount = activeCount,
                completedCount = completedCount,
                hazeState = hazeState,
                onSelectPage = onSelectPage
            )
        },
        navigationIcon = {
            GlassIconButton(
                onClick = {
                    haptics.tick()
                    onClose()
                },
                hazeState = hazeState
            ) {
                Icon(
                    AppIcons.Close,
                    contentDescription = stringResource(R.string.downloads_exit_selection)
                )
            }
        },
        title = {
            FloatingHeaderTitle(
                text = stringResource(R.string.downloads_selected_count, count)
            )
        },
        actions = {
            GlassButtonGroup(
                hazeState = hazeState,
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                if (isActiveTab && canPauseSelected) {
                    GlassGroupIconButton(
                        onClick = {
                            haptics.tick()
                            onPauseSelected()
                        }
                    ) {
                        Icon(
                            AppIcons.Pause,
                            contentDescription = stringResource(R.string.downloads_pause_selected)
                        )
                    }
                }
                if (isActiveTab && canResumeSelected) {
                    GlassGroupIconButton(
                        onClick = {
                            haptics.tick()
                            onResumeSelected()
                        }
                    ) {
                        Icon(
                            AppIcons.PlayArrow,
                            contentDescription = stringResource(R.string.downloads_resume_selected)
                        )
                    }
                }
                GlassGroupIconButton(
                    onClick = {
                        haptics.tick()
                        onToggleAll()
                    }
                ) {
                    Icon(
                        if (allSelected) AppIcons.Deselect else AppIcons.SelectAll,
                        contentDescription = stringResource(
                            if (allSelected) R.string.downloads_deselect_all
                            else R.string.downloads_select_all
                        )
                    )
                }
                GlassGroupIconButton(
                    onClick = {
                        haptics.confirm()
                        onDeleteSelected()
                    },
                    enabled = count > 0
                ) {
                    Icon(
                        AppIcons.Delete,
                        contentDescription = stringResource(
                            if (isActiveTab) R.string.downloads_cancel_selected
                            else R.string.downloads_delete_selected
                        )
                    )
                }
            }
        }
    )
}
