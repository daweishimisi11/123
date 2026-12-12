package com.av123.video.ui.screens.storage

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.formatImageCacheLimitMb
import com.av123.video.data.prefs.formatMediaCacheLimitGb
import com.av123.video.data.repository.CacheBreakdown
import com.av123.video.data.repository.CacheKind
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.data.repository.selectCompletedClearableVideos
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.ZoomableCoverDialog
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 单类缓存明细：展示占用构成；视频分片页额外按视频归类并支持跳转播放、锁定、清理已看完与单项清理 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageDetailScreen(
    kind: CacheKind,
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit = { _, _ -> }
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val resumeTick = rememberResumeTick()
    val revision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()
    val mappingRevision by container.crossSiteCoverResolver.mappingRevision.collectAsStateWithLifecycle()
    val appSettingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val appSettings = appSettingsState.settings
    var breakdown by remember { mutableStateOf<CacheBreakdown?>(null) }
    var mediaVideos by remember { mutableStateOf<List<CachedVideoMedia>>(emptyList()) }
    var watchPercents by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var episodeCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var completedClearable by remember { mutableStateOf<List<CachedVideoMedia>>(emptyList()) }
    var pendingDeleteVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }
    var deletingVideoKey by remember { mutableStateOf<String?>(null) }
    var deletingAllDownloads by remember { mutableStateOf(false) }
    var pinningVideoKey by remember { mutableStateOf<String?>(null) }
    var showCleanFinishedConfirm by remember { mutableStateOf(false) }
    var previewTitleVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }
    var previewCoverVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }

    suspend fun refreshMediaDetails() {
        breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
        if (kind == CacheKind.MEDIA || kind == CacheKind.DOWNLOADS) {
            val rawItems = runCatching {
                if (kind == CacheKind.DOWNLOADS) {
                    container.cacheManager.manualDownloadVideos()
                } else {
                    container.cacheManager.mediaVideos()
                }
            }.getOrDefault(emptyList())
            val items = rawItems.withLocal123Covers(container.crossSiteCoverResolver)
            mediaVideos = items
            val records = runCatching { container.historyRepository.getAllRecords() }
                .getOrDefault(emptyList())
            val recordById = records.associateBy { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }
            watchPercents = items.associate { item ->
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
            episodeCounts = items.groupBy { it.videoId }.mapValues { (videoId, group) ->
                maxOf(
                    group.maxOf { it.episodeCount },
                    recordById[videoId]?.video?.episodeCount ?: 1
                )
            }
            completedClearable = if (kind == CacheKind.MEDIA) {
                selectCompletedClearableVideos(
                    items = items,
                    records = records,
                    isVideoActive = { container.cacheManager.isMediaVideoActive(it) }
                )
            } else {
                // 手动下载页不提供「清理已看完」
                emptyList()
            }
        }
    }

    LaunchedEffect(resumeTick, kind, revision, mappingRevision) {
        refreshMediaDetails()
    }

    fun deleteMediaVideo(target: CachedVideoMedia) {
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
            refreshMediaDetails()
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

    fun deleteAllDownloads() {
        if (deletingAllDownloads || mediaVideos.isEmpty()) return
        deletingAllDownloads = true
        val totalBytes = mediaVideos.sumOf { it.bytes }
        scope.launch {
            var deleted = 0
            for (item in mediaVideos) {
                val ok = runCatching {
                    container.cacheManager.clearMediaVideo(
                        videoId = item.videoId,
                        episodeIndex = item.episodeIndex.takeIf { item.isKnownVideo }
                    )
                }.getOrDefault(false)
                if (ok) {
                    deleted++
                    container.offlineDownloadManager.removeTask(
                        item.videoId,
                        item.episodeIndex.takeIf { item.isKnownVideo }
                    )
                }
            }
            container.offlineDownloadManager.notifyCacheChanged()
            refreshMediaDetails()
            deletingAllDownloads = false
            snackbarHostState.showAppSnackbar(
                message = "已删除 $deleted 部手动下载（${formatCacheSize(totalBytes)}）",
                tone = if (deleted > 0) SnackbarTone.Success else SnackbarTone.Error
            )
        }
    }

    fun togglePinVideo(target: CachedVideoMedia) {
        if (!target.isKnownVideo || pinningVideoKey != null) return
        pinningVideoKey = target.cacheItemKey
        scope.launch {
            val ok = if (target.isPinned) {
                runCatching {
                    container.cacheManager.unpinMediaVideo(target.videoId, target.episodeIndex)
                }.getOrDefault(false).also { unpinned ->
                    if (unpinned) {
                        container.offlineDownloadManager.removeTask(target.videoId, target.episodeIndex)
                    }
                }
            } else {
                runCatching {
                    container.cacheManager.pinMediaVideo(target.videoId, episodeIndex = target.episodeIndex)
                }.getOrDefault(false)
            }
            container.offlineDownloadManager.notifyCacheChanged()
            refreshMediaDetails()
            pinningVideoKey = null
            val (msg, tone) = when {
                target.isPinned && ok ->
                    resources.getString(R.string.storage_media_unpinned_toast) to SnackbarTone.Success
                target.isPinned && !ok ->
                    resources.getString(R.string.storage_media_unpin_failed) to SnackbarTone.Error
                ok ->
                    resources.getString(R.string.storage_media_pinned_toast) to SnackbarTone.Success
                else ->
                    resources.getString(R.string.storage_clear_failed) to SnackbarTone.Error
            }
            snackbarHostState.showAppSnackbar(message = msg, tone = tone)
        }
    }

    fun cleanFinishedVideos() {
        showCleanFinishedConfirm = false
        scope.launch {
            val records = runCatching { container.historyRepository.getAllRecords() }
                .getOrDefault(emptyList())
            val res = runCatching {
                container.cacheManager.clearCompletedMediaVideos(records)
            }.getOrNull()
            container.offlineDownloadManager.notifyCacheChanged()
            refreshMediaDetails()
            val (msg, tone) = if (res != null) {
                resources.getString(
                    R.string.storage_media_clean_finished_done,
                    res.clearedCount,
                    formatCacheSize(res.freedBytes)
                ) to SnackbarTone.Success
            } else {
                resources.getString(R.string.storage_clear_failed) to SnackbarTone.Error
            }
            snackbarHostState.showAppSnackbar(message = msg, tone = tone)
        }
    }

    val haptics = rememberAppHaptics()
    Scaffold(
        snackbarHost = {
            AppSnackbarHost(
                snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        },
        topBar = {
            TopAppBar(
                title = { Text(kind.title()) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        }
                    ) {
                        Icon(
                            AppIcons.ArrowBack,
                            contentDescription = stringResource(R.string.storage_back)
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { StorageDetailSummaryCard(kind = kind, breakdown = breakdown) }
            item { StorageCompositionCard(kind = kind, breakdown = breakdown, settings = appSettings) }
            if (kind == CacheKind.MEDIA || kind == CacheKind.DOWNLOADS) {
                item {
                    StorageCachedVideosCard(
                        videos = mediaVideos,
                        watchPercents = watchPercents,
                        episodeCounts = episodeCounts,
                        completedClearableBytes = completedClearable.sumOf { it.bytes },
                        completedClearableCount = completedClearable.size,
                        deletingVideoKey = deletingVideoKey,
                        pinningVideoKey = pinningVideoKey,
                        isVideoActive = { videoId ->
                            container.cacheManager.isMediaVideoActive(videoId)
                        },
                        onCleanFinishedClick = {
                            haptics.confirm()
                            showCleanFinishedConfirm = true
                        },
                        onVideoClick = { item ->
                            if (item.isKnownVideo) {
                                haptics.tick()
                                onVideoClick(item.siteId, item.rawVideoId)
                            }
                        },
                        onTitleLongClick = { item ->
                            haptics.tick()
                            previewTitleVideo = item
                        },
                        onCoverLongClick = { item ->
                            if (item.coverUrl.isNotBlank()) {
                                haptics.tick()
                                previewCoverVideo = item
                            }
                        },
                        onPinToggle = { item ->
                            haptics.tick()
                            togglePinVideo(item)
                        },
                        onDeleteClick = { item ->
                            haptics.confirm()
                            pendingDeleteVideo = item
                        },
                        showPinToggle = kind != CacheKind.DOWNLOADS,
                        onDeleteAllClick = if (kind == CacheKind.DOWNLOADS) {
                            { haptics.confirm(); deleteAllDownloads() }
                        } else {
                            null
                        },
                        listTitle = if (kind == CacheKind.DOWNLOADS) MANUAL_DOWNLOAD_TITLE else null,
                        emptyText = if (kind == CacheKind.DOWNLOADS) "暂无手动下载" else null
                    )
                }
            }
            item {
                Text(
                    text = kind.hint(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
        }
    }

    if (showCleanFinishedConfirm && completedClearable.isNotEmpty()) {
        val totalFreed = completedClearable.sumOf { it.bytes }
        AppAlertDialog(
            onDismissRequest = { showCleanFinishedConfirm = false },
            title = { Text(stringResource(R.string.storage_media_clean_finished_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.storage_media_clean_finished_body,
                        completedClearable.size,
                        formatCacheSize(totalFreed)
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.confirm()
                        cleanFinishedVideos()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.storage_confirm_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCleanFinishedConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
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
                "${confirmTarget.title}（${stringResource(R.string.history_episode_badge, confirmTarget.episodeIndex + 1)}）"
            } else {
                confirmTarget.title
            }
        } else {
            stringResource(R.string.storage_media_unattributed_title)
        }
        val isDownloadConfirm = kind == CacheKind.DOWNLOADS
        AppAlertDialog(
            onDismissRequest = { pendingDeleteVideo = null },
            title = {
                Text(
                    if (isDownloadConfirm) MANUAL_DOWNLOAD_DELETE_TITLE
                    else stringResource(R.string.storage_media_video_confirm_title)
                )
            },
            text = {
                if (isDownloadConfirm) {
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
                        deleteMediaVideo(confirmTarget)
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
        val compactCode = formatCompactCacheCode(titleTarget.code, titleTarget.title, titleTarget.videoId)
        val fullTitle = titleTarget.title.ifBlank {
            if (titleTarget.isKnownVideo) titleTarget.videoId
            else stringResource(R.string.storage_media_unattributed_title)
        }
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
            text = {
                SelectionContainer {
                    Text(
                        text = fullTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            haptics.tick()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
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

    val coverTarget = previewCoverVideo
    if (coverTarget != null && coverTarget.coverUrl.isNotBlank()) {
        val captionCode = formatCompactCacheCode(coverTarget.code, coverTarget.title, coverTarget.videoId)
        val captionTitle = extractCleanCacheTitle(coverTarget.title, coverTarget.code)
        val caption = listOf(captionCode, captionTitle)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" · ")
        ZoomableCoverDialog(
            coverUrl = coverTarget.coverUrl,
            fallbackCoverUrl = coverTarget.fallbackCoverUrl,
            codeOrId = coverTarget.code.ifBlank { coverTarget.rawVideoId },
            isStandard123 = coverTarget.isStandard123Cover,
            caption = caption,
            onDismiss = { previewCoverVideo = null }
        )
    }
}

@Composable
private fun StorageDetailSummaryCard(kind: CacheKind, breakdown: CacheBreakdown?) {
    StorageCard {
        Text(
            text = kind.title(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = breakdown?.let { formatCacheSize(it.bytesOf(kind)) }
                ?: stringResource(R.string.storage_calculating),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = kind.subtitle(breakdown),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun StorageCompositionCard(
    kind: CacheKind,
    breakdown: CacheBreakdown?,
    settings: AppSettings
) {
    StorageCard {
        Text(
            text = stringResource(R.string.storage_composition),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(10.dp))
        val share = breakdown?.let { percentText(it.bytesOf(kind), it.totalBytes) }
            ?: stringResource(R.string.storage_dash)
        when (kind) {
            CacheKind.MEDIA -> {
                StorageMetricRow(
                    label = stringResource(R.string.storage_media_segments),
                    value = stringResource(R.string.storage_count_segments, breakdown?.mediaCount ?: 0)
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_media_limit),
                    value = formatMediaCacheLimitGb(settings.mediaCacheLimitBytes)
                )
                if ((breakdown?.offlineBytes ?: 0L) > 0L) {
                    StorageMetricRow(
                        label = stringResource(R.string.storage_media_offline_size),
                        value = formatCacheSize(breakdown?.offlineBytes ?: 0L)
                    )
                }
                StorageMetricRow(
                    label = stringResource(R.string.storage_share),
                    value = share
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_media_policy),
                    value = stringResource(R.string.storage_media_policy_value)
                )
            }

            CacheKind.IMAGE -> {
                StorageMetricRow(
                    label = stringResource(R.string.storage_image_count),
                    value = stringResource(R.string.storage_count_images, breakdown?.imageCount ?: 0)
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_image_limit),
                    value = formatImageCacheLimitMb(settings.imageCacheLimitMb)
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_share),
                    value = share
                )
            }

            CacheKind.PAGE -> {
                val stats = breakdown?.pageStats
                StorageMetricRow(
                    label = stringResource(R.string.storage_page_feed),
                    value = stringResource(
                        R.string.storage_count_size,
                        stats?.feedCount ?: 0,
                        formatCacheSize(stats?.feedBytes ?: 0L)
                    )
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_page_list),
                    value = stringResource(
                        R.string.storage_count_size,
                        stats?.listCount ?: 0,
                        formatCacheSize(stats?.listBytes ?: 0L)
                    )
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_page_detail),
                    value = stringResource(
                        R.string.storage_count_size,
                        stats?.detailCount ?: 0,
                        formatCacheSize(stats?.detailBytes ?: 0L)
                    )
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_page_limit),
                    value = stringResource(R.string.storage_page_limit_value, settings.pageCacheMaxEntries)
                )
            }

            CacheKind.OTHER -> {
                StorageMetricRow(
                    label = stringResource(R.string.storage_other_webview),
                    value = formatCacheSize(breakdown?.webViewBytes ?: 0L)
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_other_temp),
                    value = formatCacheSize(breakdown?.tempBytes ?: 0L)
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_share),
                    value = share
                )
            }

            CacheKind.DOWNLOADS -> {
                StorageMetricRow(
                    label = "已下载条目",
                    value = "${breakdown?.manualDownloadCount ?: 0} 部"
                )
                StorageMetricRow(
                    label = "占用空间",
                    value = formatCacheSize(breakdown?.manualDownloadBytes ?: 0L)
                )
                StorageMetricRow(
                    label = stringResource(R.string.storage_media_policy),
                    value = "不参与自动淘汰与一键清理"
                )
            }
        }
    }
}

@Composable
private fun StorageCachedVideosCard(
    videos: List<CachedVideoMedia>,
    watchPercents: Map<String, Int>,
    episodeCounts: Map<String, Int>,
    completedClearableBytes: Long,
    completedClearableCount: Int,
    deletingVideoKey: String?,
    pinningVideoKey: String?,
    isVideoActive: (String) -> Boolean,
    onCleanFinishedClick: () -> Unit,
    onVideoClick: (CachedVideoMedia) -> Unit,
    onTitleLongClick: (CachedVideoMedia) -> Unit,
    onCoverLongClick: (CachedVideoMedia) -> Unit,
    onPinToggle: (CachedVideoMedia) -> Unit,
    onDeleteClick: (CachedVideoMedia) -> Unit,
    showPinToggle: Boolean = true,
    onDeleteAllClick: (() -> Unit)? = null,
    listTitle: String? = null,
    emptyText: String? = null
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Large,
        colors = CardDefaults.elevatedCardColors(containerColor = appCardContainerColor()),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = listTitle ?: stringResource(R.string.storage_media_videos_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (onDeleteAllClick != null && videos.isNotEmpty()) {
                    TextButton(onClick = onDeleteAllClick) {
                        Text("全部删除", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (completedClearableCount > 0 && completedClearableBytes > 0L) {
                    TextButton(
                        onClick = onCleanFinishedClick,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.storage_media_clean_finished,
                                formatCacheSize(completedClearableBytes)
                            ),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (videos.isEmpty()) {
                Text(
                    text = emptyText ?: stringResource(R.string.storage_media_videos_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                videos.forEachIndexed { index, item ->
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
                        active = isVideoActive(item.videoId),
                        deleting = deletingVideoKey == item.cacheItemKey,
                        pinning = pinningVideoKey == item.cacheItemKey,
                        onClick = { onVideoClick(item) },
                        onTitleLongClick = { onTitleLongClick(item) },
                        onCoverLongClick = { onCoverLongClick(item) },
                        onPinToggle = { onPinToggle(item) },
                        onDeleteClick = { onDeleteClick(item) },
                        showPinToggle = showPinToggle
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CachedVideoMediaRow(
    item: CachedVideoMedia,
    watchPercent: Int,
    effectiveEpisodeCount: Int,
    active: Boolean,
    deleting: Boolean,
    pinning: Boolean,
    onClick: () -> Unit,
    onTitleLongClick: () -> Unit,
    onCoverLongClick: () -> Unit,
    onPinToggle: () -> Unit,
    onDeleteClick: () -> Unit,
    showPinToggle: Boolean = true
) {
    val unattributedTitle = stringResource(R.string.storage_media_unattributed_title)
    val compactCode = remember(item.code, item.title, item.videoId) {
        if (item.isKnownVideo) formatCompactCacheCode(item.code, item.title, item.videoId) else ""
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
                append(" · ")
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
    val rawMetaLeft = when {
        item.totalSegments > 0 -> stringResource(
            R.string.storage_media_video_coverage_watch,
            item.segmentCount,
            item.totalSegments,
            watchPercent
        )
        item.isKnownVideo -> stringResource(
            R.string.storage_media_video_meta_watch,
            item.segmentCount,
            watchPercent
        )
        else -> stringResource(
            R.string.storage_media_video_meta,
            item.segmentCount
        )
    }
    val metaLeft = if (episodeTag.isNotBlank()) "$episodeTag · $rawMetaLeft" else rawMetaLeft
    val sizeText = formatCacheSize(item.bytes)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        // 上半区：放大封面缩略图 + 独占右侧全宽的 3 行标题，分别支持长按查看大图与完整标题
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val context = LocalContext.current
            Box(
                modifier = Modifier
                    .width(92.dp)
                    .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
                    .clip(AppShapes.Small)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .combinedClickable(
                        enabled = item.isKnownVideo || item.coverUrl.isNotBlank(),
                        onClick = { if (item.isKnownVideo) onClick() },
                        onLongClick = { if (item.coverUrl.isNotBlank()) onCoverLongClick() }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (item.coverUrl.isNotBlank()) {
                    val model = remember(
                        item.coverUrl,
                        item.fallbackCoverUrl,
                        item.code,
                        item.rawVideoId,
                        item.isStandard123Cover
                    ) {
                        CoverCacheManager.buildCardImageRequest(
                            context = context,
                            rawCoverUrl = item.coverUrl,
                            fallbackCoverUrl = item.fallbackCoverUrl,
                            codeOrId = item.code.ifBlank { item.rawVideoId },
                            isStandard123 = item.isStandard123Cover
                        )
                    }
                    AsyncImage(
                        model = model,
                        contentDescription = cleanTitle.ifBlank { compactCode },
                        contentScale = ContentScale.Crop,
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
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(AppShapes.Small)
                    .combinedClickable(
                        onClick = { if (item.isKnownVideo) onClick() },
                        onLongClick = onTitleLongClick
                    )
                    .padding(vertical = 2.dp)
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (item.coverageSlots.isNotEmpty()) {
            Spacer(Modifier.height(7.dp))
            SegmentCoverageBar(slots = item.coverageSlots)
        }

        Spacer(Modifier.height(4.dp))
        // 下半区占满整行宽度：「分片数/总数 · 已播百分比」不会被挤压截断，右侧紧邻大小与锁定/清理按钮
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppShapes.Small)
                .clickable(enabled = item.isKnownVideo, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = metaLeft,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = sizeText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.width(4.dp))
            if (item.isKnownVideo && showPinToggle) {
                IconButton(
                    onClick = onPinToggle,
                    enabled = !pinning && (!item.isPinned || !active),
                    modifier = Modifier.size(28.dp)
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
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            if (active) {
                Text(
                    text = stringResource(R.string.storage_media_busy),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            } else {
                IconButton(
                    onClick = onDeleteClick,
                    enabled = !deleting,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Delete,
                        contentDescription = stringResource(R.string.storage_media_video_clear_cd),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = if (deleting) 0.4f else 0.88f),
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** 零网络利用本地 `cover_mappings` / 离线仓库升级存储列表中的 LTX 封面 */
internal suspend fun List<CachedVideoMedia>.withLocal123Covers(
    resolver: CrossSiteCoverResolver
): List<CachedVideoMedia> {
    if (isEmpty()) return this
    val probes = mapNotNull { item ->
        if (!item.isKnownVideo || item.coverUrl.isBlank()) null
        else Video(
            id = item.rawVideoId,
            title = item.title,
            category = "",
            code = item.code,
            coverUrl = item.coverUrl,
            fallbackCoverUrl = item.fallbackCoverUrl,
            siteId = item.siteId,
            isCoverResolvedFromPeer = item.isCoverResolvedFromPeer
        )
    }
    if (probes.isEmpty()) return this
    val upgraded = runCatching { resolver.applyCachedCovers(probes) }.getOrNull() ?: return this
    val byKey = upgraded.associateBy { "${it.siteId}:${it.id}" }
    return map { item ->
        if (!item.isKnownVideo) item
        else {
            val match = byKey["${item.siteId}:${item.rawVideoId}"]
            if (match != null &&
                (match.coverUrl != item.coverUrl ||
                    match.fallbackCoverUrl != item.fallbackCoverUrl ||
                    match.isCoverResolvedFromPeer != item.isCoverResolvedFromPeer)
            ) {
                item.copy(
                    coverUrl = match.coverUrl,
                    fallbackCoverUrl = match.fallbackCoverUrl,
                    isCoverResolvedFromPeer = match.isCoverResolvedFromPeer
                )
            } else {
                item
            }
        }
    }
}
