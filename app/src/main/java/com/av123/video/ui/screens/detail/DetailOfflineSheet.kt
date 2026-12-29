package com.av123.video.ui.screens.detail

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import com.av123.video.R
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.prefs.DEFAULT_MP4_MULTI_THREAD_COUNT
import com.av123.video.data.prefs.MP4_DOWNLOAD_THREAD_OPTIONS
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.player.AbLoopState
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.storage.SegmentCoverageBar
import com.av123.video.ui.screens.storage.extractCleanCacheTitle
import com.av123.video.ui.screens.storage.formatCompactCacheCode
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics

private enum class DetailOfflineOption {
    FULL_EPISODE,
    PIN_WATCHED,
    TIME_RANGE
}

private enum class SheetNetworkBadge {
    WIFI,
    CELLULAR,
    OFFLINE
}

private fun readSheetNetworkBadge(context: Context): SheetNetworkBadge {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return SheetNetworkBadge.OFFLINE
    val network = cm.activeNetwork ?: return SheetNetworkBadge.OFFLINE
    val caps = cm.getNetworkCapabilities(network) ?: return SheetNetworkBadge.OFFLINE
    return when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> SheetNetworkBadge.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> SheetNetworkBadge.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> SheetNetworkBadge.CELLULAR
        cm.isActiveNetworkMetered -> SheetNetworkBadge.CELLULAR
        else -> SheetNetworkBadge.WIFI
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineCacheSheet(
    video: Video,
    selectedEpisodeIndex: Int,
    coverage: EpisodeCoverageInfo,
    isPinned: Boolean,
    hasPlaybackSource: Boolean,
    offlineTask: OfflineDownloadTask?,
    abLoopState: AbLoopState,
    onDismiss: () -> Unit,
    onSelectEpisode: (Int) -> Unit = {},
    onTogglePinWatched: () -> Unit,
    onStartDownload: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    onPauseTask: () -> Unit,
    onResumeTask: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    onCancelTask: () -> Unit,
    onDeleteEpisodeCache: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    isProgressiveMp4: Boolean = false,
    mp4MultiThreadEnabled: Boolean = false,
    mp4MultiThreadCount: Int = DEFAULT_MP4_MULTI_THREAD_COUNT,
    onMp4MultiThreadEnabledChange: (Boolean) -> Unit = {},
    onMp4MultiThreadCountChange: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = rememberAppHaptics()
    val networkBadge = remember(context) { readSheetNetworkBadge(context) }
    val uiState = remember(coverage, isPinned, offlineTask) {
        resolveDetailOfflineUiState(coverage, isPinned, offlineTask)
    }
    var selectedOption by remember { mutableStateOf(DetailOfflineOption.FULL_EPISODE) }
    var showModePickerInActiveTask by remember(uiState) { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showOptionMenu by remember { mutableStateOf(false) }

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

    val episodeOptions = video.episodes
    val hasMultipleOptions = episodeOptions.size > 1
    val currentOptionLabel = episodeOptions.getOrNull(selectedEpisodeIndex)?.name
        ?.takeIf { it.isNotBlank() }
        ?: if (isProgressiveMp4) {
            video.qualityBadge.ifBlank { stringResource(R.string.detail_offline_mp4_mode_full) }
        } else if (hasMultipleOptions) {
            stringResource(R.string.history_episode_badge, selectedEpisodeIndex + 1)
        } else {
            stringResource(R.string.detail_offline_chip_full)
        }

    val durationBadgeText = remember(video.durationText, durationMs) {
        video.durationText.ifBlank {
            if (durationMs > 0L) formatDuration(durationMs) else ""
        }
    }

    val compactCode = remember(video.code, video.title, video.id, isProgressiveMp4) {
        if (isProgressiveMp4 && video.code.isBlank()) ""
        else formatCompactCacheCode(video.code, video.title, video.id)
    }
    val cleanTitle = remember(video.title, video.code) {
        extractCleanCacheTitle(video.title, video.code)
    }
    val previewHeadline = buildAnnotatedString {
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
            append(cleanTitle.ifBlank { video.id })
        }
    }

    val coverAspect = remember(video.siteId) { CoverUrlPolicy.aspectRatioForSite(video.siteId) }
    val coverWidth = if (coverAspect > 1.6f) 124.dp else 112.dp

    val isActiveTaskState = uiState == DetailOfflineUiState.DOWNLOADING ||
        uiState == DetailOfflineUiState.PAUSED ||
        uiState == DetailOfflineUiState.FAILED

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. 顶部标题行 + 保留「管理全部」入口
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
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text(
                        text = stringResource(R.string.detail_offline_manage_all),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // 2. 上下文行（参考图1）：左侧画质/选集切换，右侧极简网络徽标（仅 Wi-Fi / 数据 / 离线）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box {
                    val prefix = stringResource(
                        if (isProgressiveMp4) R.string.detail_offline_quality_prefix
                        else R.string.detail_offline_episode_prefix
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = CircleShape,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = hasMultipleOptions) {
                                haptics.tick()
                                showOptionMenu = true
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = prefix,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = currentOptionLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            if (hasMultipleOptions) {
                                Icon(
                                    imageVector = AppIcons.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    if (hasMultipleOptions) {
                        AppDropdownMenu(
                            expanded = showOptionMenu,
                            onDismissRequest = { showOptionMenu = false }
                        ) {
                            episodeOptions.forEachIndexed { idx, ep ->
                                val label = ep.name.ifBlank {
                                    stringResource(R.string.history_episode_badge, idx + 1)
                                }
                                val isSelected = idx == selectedEpisodeIndex
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = label,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    },
                                    trailingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = AppIcons.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showOptionMenu = false
                                        if (idx != selectedEpisodeIndex) {
                                            haptics.tick()
                                            onSelectEpisode(idx)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                NetworkStatusChip(badge = networkBadge)
            }

            // 3. 视频预览行（参考图1）：圆角大封面（右下角时长）+ 标题 + 精简状态/日期
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(coverWidth)
                        .aspectRatio(coverAspect)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (video.coverUrl.isNotBlank()) {
                        val model = remember(
                            video.coverUrl,
                            video.fallbackCoverUrl,
                            video.code,
                            video.id,
                            video.siteId,
                            video.isManualCover
                        ) {
                            CoverCacheManager.buildCardImageRequest(
                                context = context,
                                rawCoverUrl = video.coverUrl,
                                fallbackCoverUrl = video.fallbackCoverUrl,
                                codeOrId = video.code.ifBlank { video.id },
                                isStandard123 = CoverCacheManager.isStandard123Cover(video),
                                isManualCover = video.isManualCover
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
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    if (durationBadgeText.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(5.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.Black.copy(alpha = 0.68f))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = durationBadgeText,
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
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = if (coverAspect > 1.6f) 70.dp else 75.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = previewHeadline,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(6.dp))

                    val metaSummary = buildPreviewMetaText(
                        video = video,
                        uiState = uiState,
                        coverage = coverage,
                        offlineTask = offlineTask,
                        hasPlaybackSource = hasPlaybackSource,
                        isProgressiveMp4 = isProgressiveMp4
                    )
                    if (metaSummary.text.isNotBlank()) {
                        Text(
                            text = metaSummary.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = metaSummary.color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // HLS 本地分片覆盖条（仅存在分片清单时展示，紧凑不占视觉重心）
            if (!isProgressiveMp4 && coverage.totalSegments > 0) {
                SegmentCoverageBar(slots = coverage.slots)
            }

            HorizontalDivider(
                thickness = 0.7.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )

            // 4. 状态与操作区（紧凑、均衡，告别全屏拉伸大按钮）
            when {
                isActiveTaskState -> {
                    val task = offlineTask
                    if (task != null) {
                        OfflineActiveTaskSection(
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
                    if (isProgressiveMp4 && (uiState == DetailOfflineUiState.PAUSED || uiState == DetailOfflineUiState.FAILED)) {
                        Mp4MultiThreadOptionPanel(
                            enabled = mp4MultiThreadEnabled,
                            threadCount = mp4MultiThreadCount,
                            onEnabledChange = onMp4MultiThreadEnabledChange,
                            onThreadCountChange = onMp4MultiThreadCountChange
                        )
                    }
                    if (!isProgressiveMp4) {
                        AnimatedVisibility(
                            visible = showModePickerInActiveTask,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            OfflineModeAndActionSection(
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    haptics.tick()
                                    showModePickerInActiveTask = !showModePickerInActiveTask
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        if (showModePickerInActiveTask) R.string.detail_offline_hide_mode
                                        else R.string.detail_offline_change_mode
                                    ),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }

                uiState == DetailOfflineUiState.COMPLETED_FULL -> {
                    val sizeBytes = if (isProgressiveMp4) {
                        offlineTask?.let { it.totalBytes.coerceAtLeast(it.bytesDownloaded) }
                            ?: coverage.cachedBytes
                    } else {
                        coverage.cachedBytes
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            shape = CircleShape
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.CloudDone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (sizeBytes > 0L) {
                                        stringResource(
                                            R.string.detail_offline_meta_completed_size,
                                            formatCacheSize(sizeBytes)
                                        )
                                    } else {
                                        stringResource(R.string.detail_offline_meta_completed)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        if (!isProgressiveMp4) {
                            OutlinedButton(
                                onClick = {
                                    haptics.tick()
                                    onTogglePinWatched()
                                    onDismiss()
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.LockOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.detail_offline_action_unpin),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }

                        FilledTonalButton(
                            onClick = {
                                haptics.confirm()
                                showDeleteConfirm = true
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.detail_offline_action_delete),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }

                else -> {
                    val isPartial = uiState == DetailOfflineUiState.PARTIAL_OFFLINE
                    OfflineModeAndActionSection(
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
                        mp4MultiThreadEnabled = mp4MultiThreadEnabled,
                        mp4MultiThreadCount = mp4MultiThreadCount,
                        onMp4MultiThreadEnabledChange = onMp4MultiThreadEnabledChange,
                        onMp4MultiThreadCountChange = onMp4MultiThreadCountChange,
                        onTogglePinWatched = {
                            onTogglePinWatched()
                            onDismiss()
                        },
                        onStartDownload = onStartDownload,
                        trailingSecondaryAction = if (!isProgressiveMp4 && isPartial && coverage.cachedSegments > 0) {
                            {
                                IconButton(
                                    onClick = {
                                        haptics.confirm()
                                        showDeleteConfirm = true
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Delete,
                                        contentDescription = stringResource(R.string.detail_offline_delete_episode),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        } else null
                    )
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

private data class PreviewMetaSummary(
    val text: String,
    val color: Color
)

@Composable
private fun buildPreviewMetaText(
    video: Video,
    uiState: DetailOfflineUiState,
    coverage: EpisodeCoverageInfo,
    offlineTask: OfflineDownloadTask?,
    hasPlaybackSource: Boolean,
    isProgressiveMp4: Boolean
): PreviewMetaSummary {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error

    return when (uiState) {
        DetailOfflineUiState.COMPLETED_FULL -> {
            val sizeBytes = if (isProgressiveMp4) {
                offlineTask?.let { it.totalBytes.coerceAtLeast(it.bytesDownloaded) }
                    ?: coverage.cachedBytes
            } else {
                coverage.cachedBytes
            }
            val text = if (sizeBytes > 0L) {
                stringResource(R.string.detail_offline_meta_completed_size, formatCacheSize(sizeBytes))
            } else {
                stringResource(R.string.detail_offline_meta_completed)
            }
            PreviewMetaSummary(text, primary)
        }
        DetailOfflineUiState.DOWNLOADING,
        DetailOfflineUiState.PAUSED,
        DetailOfflineUiState.FAILED -> {
            val task = offlineTask
            val label = when (uiState) {
                DetailOfflineUiState.DOWNLOADING -> stringResource(R.string.detail_offline_status_downloading)
                DetailOfflineUiState.PAUSED -> stringResource(R.string.detail_offline_status_paused)
                else -> stringResource(R.string.detail_offline_status_failed)
            }
            val pct = task?.let { (it.progress * 100f).toInt().coerceIn(0, 100) } ?: 0
            val threadSuffix = if (isProgressiveMp4 && (task?.threadCount ?: 1) > 1) {
                " · " + stringResource(R.string.detail_offline_mp4_thread_badge, task!!.threadCount)
            } else {
                ""
            }
            val text = "$label$threadSuffix · $pct%"
            PreviewMetaSummary(text, if (uiState == DetailOfflineUiState.FAILED) error else primary)
        }
        DetailOfflineUiState.PARTIAL_OFFLINE,
        DetailOfflineUiState.NOT_STARTED -> {
            when {
                !isProgressiveMp4 && coverage.totalSegments > 0 -> {
                    val text = if (coverage.cachedBytes > 0L) {
                        stringResource(
                            R.string.detail_offline_meta_cached_hls_size,
                            coverage.coveragePercent,
                            formatCacheSize(coverage.cachedBytes)
                        )
                    } else {
                        stringResource(
                            R.string.detail_offline_meta_cached_hls,
                            coverage.coveragePercent,
                            coverage.cachedSegments,
                            coverage.totalSegments
                        )
                    }
                    PreviewMetaSummary(text, muted)
                }
                !hasPlaybackSource -> {
                    PreviewMetaSummary(stringResource(R.string.detail_offline_meta_resolving), muted)
                }
                video.publishedAgo.isNotBlank() -> PreviewMetaSummary(video.publishedAgo, muted)
                video.year > 0 -> PreviewMetaSummary(video.year.toString(), muted)
                else -> PreviewMetaSummary("", muted)
            }
        }
    }
}

@Composable
private fun NetworkStatusChip(badge: SheetNetworkBadge) {
    val (icon, label, tint) = when (badge) {
        SheetNetworkBadge.WIFI -> Triple(
            AppIcons.Wifi,
            stringResource(R.string.detail_offline_network_wifi),
            MaterialTheme.colorScheme.primary
        )
        SheetNetworkBadge.CELLULAR -> Triple(
            AppIcons.SignalCellularAlt,
            stringResource(R.string.detail_offline_network_cellular),
            MaterialTheme.colorScheme.tertiary
        )
        SheetNetworkBadge.OFFLINE -> Triple(
            AppIcons.WifiOff,
            stringResource(R.string.detail_offline_network_offline),
            MaterialTheme.colorScheme.error
        )
    }
    Surface(
        color = tint.copy(alpha = 0.12f),
        shape = CircleShape
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = tint,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun OfflineActiveTaskSection(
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
    val threadSuffix = if (task.isByteProgress && task.threadCount > 1) {
        " · " + stringResource(R.string.detail_offline_mp4_thread_badge, task.threadCount)
    } else {
        ""
    }
    val progressText = when {
        task.isByteProgress && task.totalBytes > 0L ->
            "${formatCacheSize(task.bytesDownloaded)} / ${formatCacheSize(task.totalBytes)}"
        task.isByteProgress -> formatCacheSize(task.bytesDownloaded)
        else -> "${task.completedSegments}/${task.totalSegments} · ${formatCacheSize(task.bytesDownloaded)}"
    }
    val accentColor = when (task.status) {
        OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        OfflineDownloadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$statusLabel$threadSuffix · $pct%",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor
                    )
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                LinearProgressIndicator(
                    progress = { task.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = accentColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    gapSize = 0.dp,
                    drawStopIndicator = {}
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (task.status) {
                    OfflineDownloadStatus.DOWNLOADING -> FilledTonalIconButton(
                        onClick = onPauseTask,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Pause,
                            contentDescription = stringResource(R.string.detail_offline_pause),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    OfflineDownloadStatus.PAUSED -> FilledTonalIconButton(
                        onClick = onResumeTask,
                        enabled = hasPlaybackSource || task.isByteProgress,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.PlayArrow,
                            contentDescription = stringResource(R.string.detail_offline_resume),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    OfflineDownloadStatus.FAILED -> FilledTonalIconButton(
                        onClick = onResumeTask,
                        enabled = hasPlaybackSource || task.isByteProgress,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Refresh,
                            contentDescription = stringResource(R.string.detail_offline_action_retry),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    else -> {}
                }

                IconButton(
                    onClick = onCancelTask,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = stringResource(R.string.detail_offline_cancel),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (isFailed && !task.errorMessage.isNullOrBlank()) {
            Text(
                text = task.errorMessage,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OfflineModeAndActionSection(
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
    mp4MultiThreadEnabled: Boolean = false,
    mp4MultiThreadCount: Int = DEFAULT_MP4_MULTI_THREAD_COUNT,
    onMp4MultiThreadEnabledChange: (Boolean) -> Unit = {},
    onMp4MultiThreadCountChange: (Int) -> Unit = {},
    onTogglePinWatched: () -> Unit,
    onStartDownload: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    trailingSecondaryAction: (@Composable () -> Unit)? = null
) {
    val haptics = rememberAppHaptics()
    val effectiveOption = if (isProgressiveMp4) DetailOfflineOption.FULL_EPISODE else selectedOption

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (isProgressiveMp4) {
            Mp4MultiThreadOptionPanel(
                enabled = mp4MultiThreadEnabled,
                threadCount = mp4MultiThreadCount,
                onEnabledChange = onMp4MultiThreadEnabledChange,
                onThreadCountChange = onMp4MultiThreadCountChange
            )
        }
        if (!isProgressiveMp4) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModePillChip(
                    label = stringResource(R.string.detail_offline_chip_full),
                    selected = effectiveOption == DetailOfflineOption.FULL_EPISODE,
                    onClick = {
                        haptics.tick()
                        onSelectOption(DetailOfflineOption.FULL_EPISODE)
                    },
                    modifier = Modifier.weight(1f)
                )
                ModePillChip(
                    label = stringResource(R.string.detail_offline_chip_pin),
                    selected = effectiveOption == DetailOfflineOption.PIN_WATCHED,
                    onClick = {
                        haptics.tick()
                        onSelectOption(DetailOfflineOption.PIN_WATCHED)
                    },
                    modifier = Modifier.weight(1f)
                )
                ModePillChip(
                    label = stringResource(R.string.detail_offline_chip_range),
                    selected = effectiveOption == DetailOfflineOption.TIME_RANGE,
                    enabled = durationMs > 0L,
                    onClick = {
                        if (durationMs > 0L) {
                            haptics.tick()
                            onSelectOption(DetailOfflineOption.TIME_RANGE)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        AnimatedVisibility(
            visible = !isProgressiveMp4 && effectiveOption == DetailOfflineOption.TIME_RANGE && durationMs > 0L,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            val startMs = (rangeStartFraction * durationMs).toLong().coerceIn(0L, durationMs)
            val endMs = (rangeEndFraction * durationMs).toLong().coerceIn(startMs, durationMs)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            R.string.detail_offline_range_label,
                            formatDuration(startMs),
                            formatDuration(endMs)
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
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
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(26.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.detail_offline_range_use_ab,
                                        formatDuration(low),
                                        formatDuration(high)
                                    ),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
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
            }
        }

        // 精简均衡底部操作行：左侧轻量说明 / 次要操作，右侧紧凑胶囊主按钮（不再横跨整屏）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = when {
                    isProgressiveMp4 -> stringResource(R.string.detail_offline_meta_mp4_hint)
                    isPartialOffline -> stringResource(R.string.detail_offline_partial_notice)
                    else -> stringResource(R.string.detail_offline_meta_hls_hint)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            trailingSecondaryAction?.invoke()

            when (effectiveOption) {
                DetailOfflineOption.FULL_EPISODE -> {
                    Button(
                        onClick = {
                            haptics.confirm()
                            onStartDownload(OfflineDownloadMode.FULL_EPISODE, null, null)
                        },
                        enabled = hasPlaybackSource,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.FileDownload,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (isPartialOffline) R.string.detail_offline_action_complete
                                else R.string.detail_offline_action_cache
                            ),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
                DetailOfflineOption.PIN_WATCHED -> {
                    Button(
                        onClick = {
                            haptics.confirm()
                            onTogglePinWatched()
                        },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            imageVector = if (isPinned) AppIcons.LockOpen else AppIcons.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (isPinned) R.string.detail_offline_action_unpin
                                else R.string.detail_offline_action_pin
                            ),
                            style = MaterialTheme.typography.labelLarge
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
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.FileDownload,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.detail_offline_action_cache),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Mp4MultiThreadOptionPanel(
    enabled: Boolean,
    threadCount: Int,
    onEnabledChange: (Boolean) -> Unit,
    onThreadCountChange: (Int) -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            color = if (enabled) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            },
            shape = AppShapes.Medium,
            border = BorderStroke(
                width = 0.7.dp,
                color = if (enabled) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppShapes.Medium)
                .toggleable(
                    value = enabled,
                    role = Role.Checkbox,
                    onValueChange = { next ->
                        haptics.tick()
                        onEnabledChange(next)
                    }
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Checkbox(
                    checked = enabled,
                    onCheckedChange = null
                )
                Text(
                    text = stringResource(R.string.detail_offline_mp4_multi_thread_toggle),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (enabled) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = CircleShape
                    ) {
                        Text(
                            text = stringResource(R.string.detail_offline_mp4_thread_badge, threadCount),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = enabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.detail_offline_mp4_thread_count_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MP4_DOWNLOAD_THREAD_OPTIONS.forEach { option ->
                    ModePillChip(
                        label = stringResource(R.string.detail_offline_mp4_thread_option, option),
                        selected = threadCount == option,
                        onClick = {
                            if (threadCount != option) {
                                haptics.tick()
                                onThreadCountChange(option)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePillChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val container = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        selected -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }
    val border = if (selected) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
    } else {
        BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }
    val textColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = container,
        shape = AppShapes.Medium,
        border = border,
        modifier = modifier
            .height(38.dp)
            .clip(AppShapes.Medium)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = textColor,
                maxLines = 1
            )
        }
    }
}
