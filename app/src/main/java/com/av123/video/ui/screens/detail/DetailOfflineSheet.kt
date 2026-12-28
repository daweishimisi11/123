package com.av123.video.ui.screens.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberRangeSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppModalBottomSheet
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.av123.video.R
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.player.AbLoopState
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.storage.SegmentCoverageBar
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics

private enum class DetailOfflineOption {
    FULL_EPISODE,
    PIN_WATCHED,
    TIME_RANGE
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineCacheSheet(
    coverage: EpisodeCoverageInfo,
    isPinned: Boolean,
    hasPlaybackSource: Boolean,
    offlineTask: OfflineDownloadTask?,
    abLoopState: AbLoopState,
    onDismiss: () -> Unit,
    onTogglePinWatched: () -> Unit,
    onStartDownload: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    onPauseTask: () -> Unit,
    onResumeTask: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    onCancelTask: () -> Unit,
    onDeleteEpisodeCache: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    isProgressiveMp4: Boolean = false
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = rememberAppHaptics()
    val uiState = remember(coverage, isPinned, offlineTask) {
        resolveDetailOfflineUiState(coverage, isPinned, offlineTask)
    }
    var selectedOption by remember { mutableStateOf(DetailOfflineOption.FULL_EPISODE) }
    var showModePickerInActiveTask by remember(uiState) { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val durationMs = coverage.totalDurationMs.coerceAtLeast(0L)
    var rangeStartFraction by remember(durationMs) { mutableFloatStateOf(0f) }
    var rangeEndFraction by remember(durationMs) { mutableFloatStateOf(1f) }
    LaunchedEffect(abLoopState, durationMs) {
        if (durationMs > 0L && abLoopState.pointAMs != null && abLoopState.pointBMs != null) {
            val a = abLoopState.pointAMs.coerceIn(0L, durationMs)
            val b = abLoopState.pointBMs.coerceIn(0L, durationMs)
            val low = minOf(a, b)
            val high = maxOf(a, b)
            if (high > low) {
                rangeStartFraction = (low.toFloat() / durationMs).coerceIn(0f, 1f)
                rangeEndFraction = (high.toFloat() / durationMs).coerceIn(0f, 1f)
            }
        }
    }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.detail_offline_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        haptics.tick()
                        onDismiss()
                        onOpenDownloads()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(stringResource(R.string.detail_offline_manage_all))
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (!(isProgressiveMp4 && uiState == DetailOfflineUiState.COMPLETED_FULL)) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = AppShapes.Medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isProgressiveMp4) {
                            val mp4Task = offlineTask?.takeIf { it.status != OfflineDownloadStatus.CANCELLED }
                            val summaryText = when {
                                mp4Task == null -> stringResource(R.string.detail_offline_mp4_summary_empty)
                                mp4Task.status == OfflineDownloadStatus.COMPLETED -> {
                                    val size = mp4Task.totalBytes.coerceAtLeast(mp4Task.bytesDownloaded)
                                    stringResource(
                                        R.string.detail_offline_mp4_completed_desc,
                                        formatCacheSize(size)
                                    )
                                }
                                mp4Task.totalBytes > 0L -> stringResource(
                                    R.string.detail_offline_mp4_summary_progress,
                                    formatCacheSize(mp4Task.bytesDownloaded),
                                    formatCacheSize(mp4Task.totalBytes),
                                    (mp4Task.progress * 100f).toInt().coerceIn(0, 100)
                                )
                                mp4Task.bytesDownloaded > 0L -> stringResource(
                                    R.string.detail_offline_mp4_summary_progress_unknown,
                                    formatCacheSize(mp4Task.bytesDownloaded)
                                )
                                else -> stringResource(R.string.detail_offline_mp4_summary_empty)
                            }
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (coverage.totalSegments > 0) {
                            val summaryText = if (coverage.cachedBytes > 0L) {
                                stringResource(
                                    R.string.detail_offline_coverage_summary_size,
                                    coverage.coveragePercent,
                                    coverage.cachedSegments,
                                    coverage.totalSegments,
                                    formatCacheSize(coverage.cachedBytes)
                                )
                            } else {
                                stringResource(
                                    R.string.detail_offline_coverage_summary,
                                    coverage.coveragePercent,
                                    coverage.cachedSegments,
                                    coverage.totalSegments
                                )
                            }
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            SegmentCoverageBar(slots = coverage.slots)
                        } else {
                            Text(
                                text = stringResource(R.string.detail_offline_no_manifest),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            when (uiState) {
                DetailOfflineUiState.DOWNLOADING,
                DetailOfflineUiState.PAUSED,
                DetailOfflineUiState.FAILED -> {
                    val task = offlineTask
                    if (task != null) {
                        OfflineActiveTaskCard(
                            task = task,
                            hasPlaybackSource = hasPlaybackSource,
                            onPauseTask = {
                                haptics.tick()
                                onPauseTask()
                            },
                            onResumeTask = {
                                haptics.tick()
                                onResumeTask(task.mode, task.rangeStartMs, task.rangeEndMs)
                            },
                            onCancelTask = {
                                haptics.tick()
                                onCancelTask()
                            }
                        )
                    }
                    if (!isProgressiveMp4) {
                        TextButton(
                            onClick = {
                                haptics.tick()
                                showModePickerInActiveTask = !showModePickerInActiveTask
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(
                                stringResource(
                                    if (showModePickerInActiveTask) R.string.detail_offline_hide_mode
                                    else R.string.detail_offline_change_mode
                                )
                            )
                        }
                        if (showModePickerInActiveTask) {
                            OfflineModePickerSection(
                                selectedOption = selectedOption,
                                onSelectOption = { selectedOption = it },
                                durationMs = durationMs,
                                rangeStartFraction = rangeStartFraction,
                                rangeEndFraction = rangeEndFraction,
                                onRangeChange = { start, end ->
                                    rangeStartFraction = start
                                    rangeEndFraction = end
                                },
                                abLoopState = abLoopState,
                                isPinned = isPinned,
                                isPartialOffline = false,
                                hasPlaybackSource = hasPlaybackSource,
                                isProgressiveMp4 = false,
                                onTogglePinWatched = {
                                    onTogglePinWatched()
                                    onDismiss()
                                },
                                onStartDownload = onStartDownload
                            )
                        }
                    }
                }

                DetailOfflineUiState.COMPLETED_FULL -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        shape = AppShapes.Medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        if (isProgressiveMp4) R.string.detail_offline_mp4_completed_title
                                        else R.string.detail_offline_completed_title
                                    ),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = if (isProgressiveMp4) {
                                        val size = offlineTask?.let {
                                            it.totalBytes.coerceAtLeast(it.bytesDownloaded)
                                        } ?: coverage.cachedBytes
                                        stringResource(
                                            R.string.detail_offline_mp4_completed_desc,
                                            formatCacheSize(size)
                                        )
                                    } else if (coverage.cachedBytes > 0L) {
                                        stringResource(
                                            R.string.detail_offline_completed_desc_size,
                                            formatCacheSize(coverage.cachedBytes)
                                        )
                                    } else {
                                        stringResource(R.string.detail_offline_completed_desc)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }

                    if (!isProgressiveMp4) {
                        OutlinedButton(
                            onClick = {
                                haptics.tick()
                                onTogglePinWatched()
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = AppIcons.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.detail_offline_unpin_to_auto))
                        }
                    }

                    FilledTonalButton(
                        onClick = {
                            haptics.confirm()
                            showDeleteConfirm = true
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = AppIcons.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(
                                if (isProgressiveMp4) R.string.detail_offline_mp4_delete_episode
                                else R.string.detail_offline_delete_episode
                            )
                        )
                    }
                }

                DetailOfflineUiState.PARTIAL_OFFLINE,
                DetailOfflineUiState.NOT_STARTED -> {
                    val isPartial = uiState == DetailOfflineUiState.PARTIAL_OFFLINE
                    if (isPartial) {
                        Text(
                            text = stringResource(R.string.detail_offline_partial_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    OfflineModePickerSection(
                        selectedOption = selectedOption,
                        onSelectOption = { selectedOption = it },
                        durationMs = durationMs,
                        rangeStartFraction = rangeStartFraction,
                        rangeEndFraction = rangeEndFraction,
                        onRangeChange = { start, end ->
                            rangeStartFraction = start
                            rangeEndFraction = end
                        },
                        abLoopState = abLoopState,
                        isPinned = isPinned,
                        isPartialOffline = isPartial,
                        hasPlaybackSource = hasPlaybackSource,
                        isProgressiveMp4 = isProgressiveMp4,
                        onTogglePinWatched = {
                            onTogglePinWatched()
                            onDismiss()
                        },
                        onStartDownload = onStartDownload
                    )
                    if (!isProgressiveMp4 && isPartial && coverage.cachedSegments > 0) {
                        TextButton(
                            onClick = {
                                haptics.confirm()
                                showDeleteConfirm = true
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text(stringResource(R.string.detail_offline_delete_episode))
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        val sizeText = if (isProgressiveMp4) {
            formatCacheSize(
                offlineTask?.let { it.totalBytes.coerceAtLeast(it.bytesDownloaded) }
                    ?: coverage.cachedBytes
            )
        } else if (coverage.cachedBytes > 0L) {
            formatCacheSize(coverage.cachedBytes)
        } else {
            "${coverage.cachedSegments} 分片"
        }
        AppAlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.detail_offline_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        if (isProgressiveMp4) R.string.detail_offline_mp4_delete_confirm_body
                        else R.string.detail_offline_delete_confirm_body,
                        sizeText
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDismiss()
                        onDeleteEpisodeCache()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.storage_confirm_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
private fun OfflineActiveTaskCard(
    task: OfflineDownloadTask,
    hasPlaybackSource: Boolean,
    onPauseTask: () -> Unit,
    onResumeTask: () -> Unit,
    onCancelTask: () -> Unit
) {
    val isFailed = task.status == OfflineDownloadStatus.FAILED
    val statusLabel = when (task.status) {
        OfflineDownloadStatus.DOWNLOADING ->
            stringResource(R.string.detail_offline_status_downloading)
        OfflineDownloadStatus.PAUSED ->
            stringResource(R.string.detail_offline_status_paused)
        OfflineDownloadStatus.COMPLETED ->
            stringResource(R.string.detail_offline_status_completed)
        OfflineDownloadStatus.FAILED ->
            stringResource(R.string.detail_offline_status_failed)
        OfflineDownloadStatus.CANCELLED -> ""
    }
    val pct = (task.progress * 100f).toInt().coerceIn(0, 100)
    Surface(
        color = if (isFailed) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        },
        shape = AppShapes.Medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (task.isByteProgress) {
                        if (task.totalBytes > 0L) {
                            stringResource(
                                R.string.detail_offline_mp4_progress_line,
                                statusLabel,
                                formatCacheSize(task.bytesDownloaded),
                                formatCacheSize(task.totalBytes),
                                pct
                            )
                        } else {
                            stringResource(
                                R.string.detail_offline_mp4_progress_line_unknown,
                                statusLabel,
                                formatCacheSize(task.bytesDownloaded)
                            )
                        }
                    } else {
                        stringResource(
                            R.string.detail_offline_progress_line,
                            statusLabel,
                            task.completedSegments,
                            task.totalSegments,
                            pct
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                if (!task.isByteProgress) {
                    Text(
                        text = formatCacheSize(task.bytesDownloaded),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            LinearProgressIndicator(
                progress = { task.progress },
                modifier = Modifier.fillMaxWidth(),
                gapSize = 0.dp,
                drawStopIndicator = {}
            )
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                when (task.status) {
                    OfflineDownloadStatus.DOWNLOADING -> OutlinedButton(
                        onClick = onPauseTask,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.detail_offline_pause))
                    }
                    OfflineDownloadStatus.PAUSED -> Button(
                        onClick = onResumeTask,
                        modifier = Modifier.weight(1f),
                        enabled = hasPlaybackSource || task.isByteProgress
                    ) {
                        Text(stringResource(R.string.detail_offline_resume))
                    }
                    OfflineDownloadStatus.FAILED -> Button(
                        onClick = onResumeTask,
                        modifier = Modifier.weight(1f),
                        enabled = hasPlaybackSource || task.isByteProgress
                    ) {
                        Text(stringResource(R.string.detail_offline_retry))
                    }
                    else -> {}
                }
                if (task.status == OfflineDownloadStatus.DOWNLOADING ||
                    task.status == OfflineDownloadStatus.PAUSED ||
                    task.status == OfflineDownloadStatus.FAILED
                ) {
                    TextButton(onClick = onCancelTask) {
                        Text(stringResource(R.string.detail_offline_cancel))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OfflineModePickerSection(
    selectedOption: DetailOfflineOption,
    onSelectOption: (DetailOfflineOption) -> Unit,
    durationMs: Long,
    rangeStartFraction: Float,
    rangeEndFraction: Float,
    onRangeChange: (Float, Float) -> Unit,
    abLoopState: AbLoopState,
    isPinned: Boolean,
    isPartialOffline: Boolean,
    hasPlaybackSource: Boolean,
    isProgressiveMp4: Boolean = false,
    onTogglePinWatched: () -> Unit,
    onStartDownload: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit
) {
    val haptics = rememberAppHaptics()
    val effectiveOption = if (isProgressiveMp4) DetailOfflineOption.FULL_EPISODE else selectedOption
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OfflineModeOptionCard(
            title = stringResource(
                when {
                    isProgressiveMp4 -> R.string.detail_offline_mp4_mode_full
                    isPartialOffline -> R.string.detail_offline_mode_complete_full
                    else -> R.string.detail_offline_mode_full
                }
            ),
            description = stringResource(
                if (isProgressiveMp4) R.string.detail_offline_mp4_mode_full_desc
                else R.string.detail_offline_mode_full_desc
            ),
            selected = effectiveOption == DetailOfflineOption.FULL_EPISODE,
            onClick = {
                haptics.tick()
                onSelectOption(DetailOfflineOption.FULL_EPISODE)
            }
        )
        if (!isProgressiveMp4) {
            OfflineModeOptionCard(
                title = stringResource(R.string.detail_offline_mode_pin_watched),
                description = stringResource(R.string.detail_offline_mode_pin_watched_desc),
                selected = effectiveOption == DetailOfflineOption.PIN_WATCHED,
                onClick = {
                    haptics.tick()
                    onSelectOption(DetailOfflineOption.PIN_WATCHED)
                }
            )
            OfflineModeOptionCard(
                title = stringResource(R.string.detail_offline_mode_range),
                description = stringResource(R.string.detail_offline_mode_range_desc),
                selected = effectiveOption == DetailOfflineOption.TIME_RANGE,
                enabled = durationMs > 0L,
                onClick = {
                    if (durationMs > 0L) {
                        haptics.tick()
                        onSelectOption(DetailOfflineOption.TIME_RANGE)
                    }
                }
            )
        }

        if (!isProgressiveMp4 && effectiveOption == DetailOfflineOption.TIME_RANGE && durationMs > 0L) {
            val startMs = (rangeStartFraction * durationMs).toLong().coerceIn(0L, durationMs)
            val endMs = (rangeEndFraction * durationMs).toLong().coerceIn(startMs, durationMs)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        R.string.detail_offline_range_label,
                        formatDuration(startMs),
                        formatDuration(endMs)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
                // material3 1.5.0 自定义 track 的 RangeSlider 仅保留 state 重载，桥接受控区间
                val rangeSliderState = rememberRangeSliderState(
                    rangeStartFraction,
                    rangeEndFraction,
                    0,
                    0f..1f
                )
                rangeSliderState.startValue = rangeStartFraction
                rangeSliderState.endValue = rangeEndFraction
                RangeSlider(
                    state = rangeSliderState,
                    onValueChange = { range ->
                        val nextStart = range.start.coerceIn(0f, 1f)
                        val nextEnd = range.endInclusive.coerceIn(nextStart, 1f)
                        onRangeChange(nextStart, nextEnd)
                    },
                    track = { state ->
                        SliderDefaults.Track(
                            rangeSliderState = state,
                            drawStopIndicator = {},
                            thumbTrackGapSize = 0.dp
                        )
                    }
                )
                if (abLoopState.pointAMs != null && abLoopState.pointBMs != null) {
                    val a = abLoopState.pointAMs.coerceIn(0L, durationMs)
                    val b = abLoopState.pointBMs.coerceIn(0L, durationMs)
                    val low = minOf(a, b)
                    val high = maxOf(a, b)
                    if (high > low) {
                        TextButton(
                            onClick = {
                                haptics.tick()
                                onRangeChange(
                                    (low.toFloat() / durationMs).coerceIn(0f, 1f),
                                    (high.toFloat() / durationMs).coerceIn(0f, 1f)
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(
                                stringResource(
                                    R.string.detail_offline_range_use_ab,
                                    formatDuration(low),
                                    formatDuration(high)
                                )
                            )
                        }
                    }
                }
            }
        }

        when (effectiveOption) {
            DetailOfflineOption.FULL_EPISODE -> {
                Button(
                    onClick = {
                        haptics.confirm()
                        onStartDownload(OfflineDownloadMode.FULL_EPISODE, null, null)
                    },
                    enabled = hasPlaybackSource,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            if (isPartialOffline) R.string.detail_offline_mode_complete_full
                            else R.string.detail_offline_start_download
                        )
                    )
                }
            }
            DetailOfflineOption.PIN_WATCHED -> {
                Button(
                    onClick = {
                        haptics.confirm()
                        onTogglePinWatched()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            if (isPinned) R.string.detail_offline_unpin_action
                            else R.string.detail_offline_pin_action
                        )
                    )
                }
            }
            DetailOfflineOption.TIME_RANGE -> {
                val startMs = (rangeStartFraction * durationMs).toLong().coerceIn(0L, durationMs)
                val endMs = (rangeEndFraction * durationMs).toLong().coerceIn(startMs, durationMs)
                Button(
                    onClick = {
                        haptics.confirm()
                        onStartDownload(OfflineDownloadMode.TIME_RANGE, startMs, endMs)
                    },
                    enabled = hasPlaybackSource && durationMs > 0L && endMs > startMs,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.detail_offline_start_download))
                }
            }
        }
    }
}

@Composable
private fun OfflineModeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val container = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
    Surface(
        color = container,
        shape = AppShapes.Medium,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                }
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (enabled) 1f else 0.5f
                )
            )
        }
    }
}
