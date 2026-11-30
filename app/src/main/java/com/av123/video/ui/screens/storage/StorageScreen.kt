package com.av123.video.ui.screens.storage

import com.av123.video.ui.icons.AppIcons

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.prefs.CacheBudgetPreset
import com.av123.video.data.repository.CacheBreakdown
import com.av123.video.data.repository.CacheKind
import com.av123.video.data.repository.CacheManager
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.data.repository.selectCompletedClearableVideos
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 存储空间总览：环形占用 + 行内勾选 + 自动缓存上限调节。
 * 勾选只由复选框切换（点行文字进只读明细），默认全选；
 * 清理按钮按选中项求和。手动离线与锁定视频独立统计，不占自动缓存上限。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(onBack: () -> Unit, onOpenKind: (CacheKind) -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val resumeTick = rememberResumeTick()
    val appSettingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val appSettings = appSettingsState.settings

    var breakdown by remember { mutableStateOf<CacheBreakdown?>(null) }
    var selected by remember { mutableStateOf<Set<CacheKind>>(emptySet()) }
    var selectionReady by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    var showBudgetSheet by remember { mutableStateOf(false) }

    LaunchedEffect(resumeTick, appSettings.cacheBudgetPreset) {
        val current = runCatching { container.cacheManager.breakdown() }.getOrNull()
        breakdown = current
        if (current != null) {
            val eligible = eligibleKinds(current)
            // 首次进入默认全选；之后刷新只剔除已清空/不可清理的项，保留用户的手动选择
            selected = if (selectionReady) selected.intersect(eligible) else eligible
            selectionReady = true
        }
    }

    val eligible = breakdown?.let(::eligibleKinds) ?: emptySet()
    val allSelected = eligible.isNotEmpty() && selected.containsAll(eligible)
    val chosen = selected.filter { it in eligible }
    val chosenBytes = breakdown?.let { current -> chosen.sumOf { current.bytesOf(it) } } ?: 0L

    fun toggle(kind: CacheKind) {
        if (kind !in eligible) return
        selected = if (kind in selected) selected - kind else selected + kind
    }

    fun clearChosen() {
        val before = breakdown ?: return
        val target = chosen.toSet()
        if (target.isEmpty() || clearing) return
        clearing = true
        showConfirm = false
        scope.launch {
            val result = runCatching { container.cacheManager.clear(target) }.getOrNull()
            val after = runCatching { container.cacheManager.breakdown() }.getOrNull()
            breakdown = after
            selected = selected - target
            if (after != null) selected = selected.intersect(eligibleKinds(after))
            clearing = false
            val freed = (before.totalBytes - (after?.totalBytes ?: before.totalBytes))
                .coerceAtLeast(0L)
            val text = when {
                result == null -> resources.getString(R.string.storage_clear_failed)
                !result.mediaCacheCleared -> resources.getString(
                    R.string.storage_cleared_media_busy,
                    formatCacheSize(freed)
                )
                else -> resources.getString(R.string.storage_cleared, formatCacheSize(freed))
            }
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    val haptics = rememberAppHaptics()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.storage_title)) },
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
            item {
                StorageSummaryCard(
                    breakdown = breakdown,
                    budgetBytes = appSettings.cacheBudgetPreset.bytes,
                    onKindClick = onOpenKind
                )
            }

            item { StorageSectionTitle() }
            item {
                StorageListCard {
                    CacheKind.entries.forEachIndexed { index, kind ->
                        if (index > 0) StorageDivider()
                        StorageKindRow(
                            kind = kind,
                            breakdown = breakdown,
                            checked = kind in selected,
                            enabled = kind in eligible,
                            onToggle = { toggle(kind) },
                            onClick = { onOpenKind(kind) }
                        )
                    }
                }
            }
            item {
                StorageBudgetCard(
                    budgetPreset = appSettings.cacheBudgetPreset,
                    wifiOnlyOffline = appSettings.wifiOnlyOfflineDownload,
                    onOpenBudgetPicker = {
                        haptics.tick()
                        showBudgetSheet = true
                    },
                    onWifiOnlyChange = { enabled ->
                        scope.launch { container.settingsStore.setWifiOnlyOfflineDownload(enabled) }
                    }
                )
            }
            item {
                Text(
                    text = stringResource(R.string.storage_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
            item {
                Button(
                    onClick = {
                        haptics.confirm()
                        showConfirm = true
                    },
                    enabled = chosen.isNotEmpty() && !clearing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text(
                        text = when {
                            clearing -> stringResource(R.string.storage_clearing)
                            chosen.isEmpty() -> stringResource(R.string.storage_clear_nothing)
                            allSelected -> stringResource(
                                R.string.storage_clear_all,
                                formatCacheSize(chosenBytes)
                            )
                            else -> stringResource(
                                R.string.storage_clear_selected,
                                formatCacheSize(chosenBytes)
                            )
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showConfirm) {
        val current = breakdown
        if (current != null && chosen.isNotEmpty()) {
            // 标题在组合期取好：joinToString 的 lambda 不是组合上下文
            val titles = CacheKind.entries.associateWith { it.title() }
            val detail = chosen.joinToString(" · ") { kind ->
                "${titles.getValue(kind)} ${formatCacheSize(current.bytesOf(kind))}"
            }
            AlertDialog(
                onDismissRequest = { showConfirm = false },
                title = {
                    Text(
                        if (allSelected) {
                            stringResource(R.string.storage_confirm_all_title)
                        } else {
                            stringResource(R.string.storage_confirm_selected_title)
                        }
                    )
                },
                text = {
                    Text(
                        stringResource(
                            R.string.storage_confirm_selected_body,
                            detail,
                            formatCacheSize(chosenBytes)
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            haptics.confirm()
                            clearChosen()
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text(stringResource(R.string.storage_confirm_clear))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showConfirm = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    }

    if (showBudgetSheet) {
        CacheBudgetPickerSheet(
            current = appSettings.cacheBudgetPreset,
            onSelect = { preset ->
                showBudgetSheet = false
                scope.launch {
                    container.settingsStore.setCacheBudgetPreset(preset)
                    val applied = container.cacheManager.applyDefaultBudget(preset.bytes)
                    breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
                    val label = formatCacheSize(preset.bytes)
                    val msg = if (applied.deferred) {
                        resources.getString(R.string.storage_budget_deferred, label)
                    } else {
                        resources.getString(R.string.storage_budget_applied, label)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showBudgetSheet = false }
        )
    }
}

/** 单类缓存明细：展示占用构成；视频分片页额外按视频归类并支持跳转播放、锁定、清理已看完与单项清理 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageDetailScreen(
    kind: CacheKind,
    onBack: () -> Unit,
    onVideoClick: (String) -> Unit = {}
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val resumeTick = rememberResumeTick()
    val revision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()
    var breakdown by remember { mutableStateOf<CacheBreakdown?>(null) }
    var mediaVideos by remember { mutableStateOf<List<CachedVideoMedia>>(emptyList()) }
    var watchPercents by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var episodeCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var completedClearable by remember { mutableStateOf<List<CachedVideoMedia>>(emptyList()) }
    var pendingDeleteVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }
    var deletingVideoKey by remember { mutableStateOf<String?>(null) }
    var pinningVideoKey by remember { mutableStateOf<String?>(null) }
    var showCleanFinishedConfirm by remember { mutableStateOf(false) }
    var previewTitleVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }
    var previewCoverVideo by remember { mutableStateOf<CachedVideoMedia?>(null) }

    suspend fun refreshMediaDetails() {
        breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
        if (kind == CacheKind.MEDIA) {
            val items = runCatching { container.cacheManager.mediaVideos() }
                .getOrDefault(emptyList())
            mediaVideos = items
            val records = runCatching { container.historyRepository.getAllRecords() }
                .getOrDefault(emptyList())
            val recordById = records.associateBy { it.video.id }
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
            episodeCounts = items.associate { item ->
                val maxEp = maxOf(
                    item.episodeCount,
                    recordById[item.videoId]?.video?.episodeCount ?: 1
                )
                item.videoId to maxEp
            }
            completedClearable = selectCompletedClearableVideos(
                items = items,
                records = records,
                isVideoActive = { container.cacheManager.isMediaVideoActive(it) }
            )
        }
    }

    LaunchedEffect(resumeTick, kind, revision) {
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
            container.offlineDownloadManager.notifyCacheChanged()
            refreshMediaDetails()
            deletingVideoKey = null
            val message = if (cleared) {
                resources.getString(R.string.storage_cleared, formatCacheSize(beforeBytes))
            } else {
                resources.getString(R.string.storage_media_video_busy)
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun togglePinVideo(target: CachedVideoMedia) {
        if (!target.isKnownVideo || pinningVideoKey != null) return
        pinningVideoKey = target.cacheItemKey
        scope.launch {
            val ok = if (target.isPinned) {
                runCatching {
                    container.cacheManager.unpinMediaVideo(target.videoId, target.episodeIndex)
                }.getOrDefault(false)
            } else {
                runCatching {
                    container.cacheManager.pinMediaVideo(target.videoId, episodeIndex = target.episodeIndex)
                }.getOrDefault(false)
            }
            container.offlineDownloadManager.notifyCacheChanged()
            refreshMediaDetails()
            pinningVideoKey = null
            val msg = when {
                target.isPinned && ok -> resources.getString(R.string.storage_media_unpinned_toast)
                target.isPinned && !ok -> resources.getString(R.string.storage_media_unpin_failed)
                ok -> resources.getString(R.string.storage_media_pinned_toast)
                else -> resources.getString(R.string.storage_clear_failed)
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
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
            val msg = if (res != null) {
                resources.getString(
                    R.string.storage_media_clean_finished_done,
                    res.clearedCount,
                    formatCacheSize(res.freedBytes)
                )
            } else {
                resources.getString(R.string.storage_clear_failed)
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val haptics = rememberAppHaptics()
    Scaffold(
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
            item { StorageCompositionCard(kind = kind, breakdown = breakdown) }
            if (kind == CacheKind.MEDIA) {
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
                                onVideoClick(item.videoId)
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
                        }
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
        AlertDialog(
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
        AlertDialog(
            onDismissRequest = { pendingDeleteVideo = null },
            title = { Text(stringResource(R.string.storage_media_video_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.storage_media_video_confirm_body,
                        displayTitle,
                        confirmTarget.segmentCount,
                        formatCacheSize(confirmTarget.bytes)
                    )
                )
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
        AlertDialog(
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
                            Toast.makeText(
                                context,
                                resources.getString(R.string.player_url_copied),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    ) {
                        Text(stringResource(R.string.storage_media_copy_title))
                    }
                    if (titleTarget.isKnownVideo) {
                        TextButton(
                            onClick = {
                                haptics.tick()
                                previewTitleVideo = null
                                onVideoClick(titleTarget.videoId)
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
        Dialog(
            onDismissRequest = { previewCoverVideo = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { previewCoverVideo = null }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AsyncImage(
                        model = coverTarget.coverUrl,
                        contentDescription = caption.ifBlank { coverTarget.title },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 520.dp)
                            .clip(AppShapes.Medium)
                    )
                    if (caption.isNotBlank()) {
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.9f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun eligibleKinds(breakdown: CacheBreakdown): Set<CacheKind> =
    CacheKind.entries.filter { breakdown.bytesOf(it) > 0 && breakdown.clearableOf(it) }.toSet()

private fun percentText(bytes: Long, total: Long): String {
    if (bytes <= 0L || total <= 0L) return "0%"
    val percent = bytes.toDouble() / total * 100.0
    return when {
        percent >= 10.0 -> "${percent.roundToInt()}%"
        percent >= 1.0 -> String.format(Locale.ROOT, "%.1f%%", percent)
        else -> "<0.1%"
    }
}

@Composable
private fun CacheKind.title(): String = when (this) {
    CacheKind.MEDIA -> stringResource(R.string.storage_kind_media)
    CacheKind.IMAGE -> stringResource(R.string.storage_kind_image)
    CacheKind.PAGE -> stringResource(R.string.storage_kind_page)
    CacheKind.OTHER -> stringResource(R.string.storage_kind_other)
}

private fun CacheKind.icon(): ImageVector = when (this) {
    CacheKind.MEDIA -> AppIcons.PlayArrowOutline
    CacheKind.IMAGE -> AppIcons.ImageOutline
    CacheKind.PAGE -> AppIcons.DescriptionOutline
    CacheKind.OTHER -> AppIcons.LanguageOutline
}

/** 四类共用一套线性图标与配色：环、行首图标、图例三点一致 */
@Composable
private fun CacheKind.shareColor(): Color {
    val primary = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    return when (this) {
        CacheKind.MEDIA -> primary
        CacheKind.IMAGE -> lerp(primary, surface, 0.45f)
        CacheKind.PAGE -> lerp(primary, surface, 0.68f)
        // 第四类也用主题色系，避免灰图标看起来像没染色
        CacheKind.OTHER -> MaterialTheme.colorScheme.tertiary
    }
}

@Composable
private fun CacheKind.subtitle(breakdown: CacheBreakdown?): String {
    if (breakdown == null) return stringResource(R.string.storage_dash)
    val total = breakdown.totalBytes
    val count = when (this) {
        CacheKind.MEDIA -> if (breakdown.mediaClearable) {
            stringResource(R.string.storage_media_sub, breakdown.mediaCount)
        } else {
            stringResource(R.string.storage_media_sub_busy, breakdown.mediaCount)
        }
        CacheKind.IMAGE -> stringResource(R.string.storage_image_sub, breakdown.imageCount)
        CacheKind.PAGE -> stringResource(
            R.string.storage_page_sub,
            breakdown.pageStats.listLikeCount,
            breakdown.pageStats.detailCount
        )
        CacheKind.OTHER -> stringResource(R.string.storage_other_sub)
    }
    return "$count · ${percentText(breakdown.bytesOf(this), total)}"
}

@Composable
private fun CacheKind.hint(): String = when (this) {
    CacheKind.MEDIA -> stringResource(R.string.storage_hint_media)
    CacheKind.IMAGE -> stringResource(R.string.storage_hint_image)
    CacheKind.PAGE -> stringResource(R.string.storage_hint_page)
    CacheKind.OTHER -> stringResource(R.string.storage_hint_other)
}

@Composable
private fun StorageCard(content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Large,
        colors = CardDefaults.elevatedCardColors(containerColor = appCardContainerColor()),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(18.dp), content = content)
    }
}

@Composable
private fun StorageListCard(content: @Composable ColumnScope.() -> Unit) {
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
private fun StorageDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 52.dp, end = 12.dp),
        thickness = 0.8.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    )
}

@Composable
private fun StorageSummaryCard(
    breakdown: CacheBreakdown?,
    budgetBytes: Long,
    onKindClick: (CacheKind) -> Unit
) {
    StorageCard {
        val total = breakdown?.totalBytes ?: 0L
        CacheDonut(
            breakdown = breakdown,
            onKindClick = onKindClick,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(184.dp)
        )

        Spacer(Modifier.height(10.dp))
        val used = formatCacheSize(total)
        val limitBytes = budgetBytes.coerceAtLeast(1L)
        val limitLabel = formatCacheSize(limitBytes)
        val percent = (total * 100L / limitBytes).toInt()
        Text(
            text = stringResource(R.string.storage_used_of_limit, used, limitLabel, percent),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )

        if (breakdown != null) {
            val fraction by animateFloatAsState(
                targetValue = (total.toFloat() / limitBytes).coerceIn(0f, 1f),
                animationSpec = tween(400),
                label = "cacheUsage"
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        val caption = when {
            breakdown == null -> stringResource(R.string.storage_dash)
            breakdown.totalBytes == 0L -> stringResource(R.string.storage_empty_caption)
            breakdown.mediaBytes == 0L -> stringResource(R.string.storage_media_cleared)
            else -> stringResource(
                R.string.storage_media_share_count,
                percentText(breakdown.mediaBytes, breakdown.totalBytes),
                breakdown.mediaCount
            )
        }
        Text(
            text = caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        if (breakdown != null && breakdown.offlineBytes > 0L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.storage_offline_separate_note,
                    formatCacheSize(breakdown.offlineBytes)
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun StorageBudgetCard(
    budgetPreset: CacheBudgetPreset,
    wifiOnlyOffline: Boolean,
    onOpenBudgetPicker: () -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit
) {
    StorageListCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenBudgetPicker)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.storage_budget_title),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.storage_budget_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = formatCacheSize(budgetPreset.bytes),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp)
            )
        }
        StorageDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.storage_offline_wifi_only),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.storage_offline_wifi_only_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = wifiOnlyOffline,
                onCheckedChange = onWifiOnlyChange
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CacheBudgetPickerSheet(
    current: CacheBudgetPreset,
    onSelect: (CacheBudgetPreset) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = stringResource(R.string.storage_budget_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.storage_budget_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            CacheBudgetPreset.entries.forEach { preset ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.Medium)
                        .clickable { onSelect(preset) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = preset == current,
                        onClick = { onSelect(preset) }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatCacheSize(preset.bytes),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (preset == current) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun CacheDonut(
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
                // 环带拖动旋转：最终停在放手角度，但带着手势速度做一次弹性收尾
                val padPx = 8.dp.toPx()
                val strokePx = 40.dp.toPx()
                var lastAngle = 0f
                var lastTime = 0L
                var angularVelocity = 0f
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
                detectDragGestures(
                    onDragStart = { offset ->
                        isDragging = inRing(offset)
                        if (isDragging) {
                            rotationJob?.cancel()
                            lastAngle = angleOf(offset)
                            lastTime = System.nanoTime()
                            angularVelocity = 0f
                        }
                    },
                    onDrag = { change, _ ->
                        if (isDragging) {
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
                    },
                    onDragEnd = {
                        if (isDragging) {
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
                    },
                    onDragCancel = { isDragging = false }
                )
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
                CacheKind.entries.forEach { kind ->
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
    CacheKind.entries.forEach { kind ->
        val bytes = breakdown.bytesOf(kind)
        if (bytes <= 0L) return@forEach
        val sweep = bytes.toFloat() / total * 360f
        if (fromTop >= start && fromTop < start + sweep) return kind
        start += sweep
    }
    return null
}

@Composable
private fun StorageSectionTitle() {
    Text(
        text = stringResource(R.string.storage_section_kinds),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 6.dp)
    )
}

@Composable
private fun CacheCheckbox(checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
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

@Composable
private fun StorageKindRow(
    kind: CacheKind,
    breakdown: CacheBreakdown?,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit
) {
    val bytes = breakdown?.bytesOf(kind) ?: 0L
    val clearable = breakdown?.clearableOf(kind) ?: true
    // 行首图标统一用主题主色：分类色只留给圆环，避免第四类看起来掉队
    val color = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CacheCheckbox(checked = checked, enabled = enabled, onToggle = onToggle)
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = kind.icon(),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = kind.title(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (bytes > 0L) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = kind.subtitle(breakdown),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = breakdown?.let { formatCacheSize(it.bytesOf(kind)) }
                    ?: stringResource(R.string.storage_dash),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (clearable) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (!clearable) {
                Text(
                    text = stringResource(R.string.storage_media_busy),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(20.dp)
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
private fun StorageCompositionCard(kind: CacheKind, breakdown: CacheBreakdown?) {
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
                    value = stringResource(R.string.storage_page_limit_value)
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
    onDeleteClick: (CachedVideoMedia) -> Unit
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
                    text = stringResource(R.string.storage_media_videos_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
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
                    text = stringResource(R.string.storage_media_videos_empty),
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
                        onDeleteClick = { onDeleteClick(item) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CachedVideoMediaRow(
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
    onDeleteClick: () -> Unit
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
            Box(
                modifier = Modifier
                    .width(92.dp)
                    .height(60.dp)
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
                    AsyncImage(
                        model = item.coverUrl,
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
            if (item.isKnownVideo) {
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

private val DASH_TITLE_PREFIX_REGEX = Regex("""^[A-Za-z0-9][A-Za-z0-9\-_]{1,40}\s*[—–]\s*""")
private val CODE_PREFIX_REGEX = Regex("""^([A-Za-z0-9][A-Za-z0-9\-_]{1,40})\s*[—–]\s*""")
private val UNCENSORED_TOKEN_REGEX = Regex("""(?:[-_\s]+(?:UNCENSORED|LEAKED))+""", RegexOption.IGNORE_CASE)
private val FC2_PPV_PREFIX_REGEX = Regex("""^FC2[-_\s]*PPV[-_\s]*(\d+)""", RegexOption.IGNORE_CASE)

/** 将完整番号精简为缓存列表友好的短番号：无码后缀缩为 `-U`，`FC2-PPV-123456` 缩为 `FC2-123456` */
internal fun formatCompactCacheCode(
    rawCode: String,
    rawTitle: String,
    videoId: String
): String {
    val candidate = rawCode.trim()
        .ifBlank { CODE_PREFIX_REGEX.find(rawTitle.trim())?.groupValues?.getOrNull(1).orEmpty().trim() }
        .ifBlank { videoId.trim() }
    if (candidate.isBlank()) return ""

    val isUncensored = UNCENSORED_TOKEN_REGEX.containsMatchIn(candidate) ||
        videoId.contains("uncensored", ignoreCase = true)
    var normalized = UNCENSORED_TOKEN_REGEX.replace(candidate.uppercase(Locale.ROOT), "")
        .trim('-', '_', ' ')
    normalized = FC2_PPV_PREFIX_REGEX.replace(normalized) { match ->
        "FC2-${match.groupValues[1]}"
    }
    if (isUncensored && normalized.isNotBlank() && !normalized.endsWith("-U")) {
        normalized = "$normalized-U"
    }
    return normalized
}

/** 剥离标题开头与番号重复的前缀（如 `CAWB-069-Uncensored-Leaked — `），让正文标题显示更多内容 */
internal fun extractCleanCacheTitle(rawTitle: String, rawCode: String): String {
    val trimmed = rawTitle.trim()
    if (trimmed.isBlank()) return ""
    val afterDash = DASH_TITLE_PREFIX_REGEX.replaceFirst(trimmed, "").trim()
    if (afterDash.isNotBlank() && afterDash != trimmed) return afterDash
    if (rawCode.isNotBlank() && trimmed.startsWith(rawCode, ignoreCase = true)) {
        val rest = trimmed.substring(rawCode.length).trimStart(' ', '-', '—', '–', ':')
        if (rest.isNotBlank()) return rest
    }
    return trimmed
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
