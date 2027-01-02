package com.av123.video.ui.screens.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.prefs.DEFAULT_MP4_MULTI_THREAD_COUNT
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.RollingNumberText
import com.av123.video.ui.components.player.AbLoopState
import com.av123.video.ui.components.rememberThrottledValue
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.storage.SegmentCoverageBar
import com.av123.video.ui.screens.storage.extractCleanCacheTitle
import com.av123.video.ui.screens.storage.formatCompactCacheCode
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics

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
    abLoopState: AbLoopState = AbLoopState(),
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
    onMp4MultiThreadCountChange: (Int) -> Unit = {},
    episodeRows: List<OfflineEpisodeRowState> = emptyList(),
    onStartEpisodesDownload: (List<Int>) -> Unit = {},
    onPauseEpisodeTask: (Int) -> Unit = {},
    onResumeEpisodeTask: (Int) -> Unit = {},
    onCancelEpisodeTask: (Int) -> Unit = {},
    onDeleteSpecificEpisodeCache: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = rememberAppHaptics()
    val networkBadge = remember(context) { readSheetNetworkBadge(context) }

    val episodeOptions = video.episodes
    val showQualitySelector = isProgressiveMp4 && episodeOptions.size > 1
    val showMultiEpisodePicker = !isProgressiveMp4 && episodeOptions.size > 1 && episodeRows.isNotEmpty()

    val uiState = remember(coverage, isPinned, offlineTask) {
        resolveDetailOfflineUiState(coverage, isPinned, offlineTask)
    }
    var pendingDeleteEpisodeIndex by remember { mutableStateOf<Int?>(null) }
    var showOptionMenu by remember { mutableStateOf(false) }

    // 多选集默认预选当前正在播放且可下载的选集
    var selectedEpisodesForDownload by remember(video.id, showMultiEpisodePicker) {
        val initial = if (showMultiEpisodePicker) {
            episodeRows
                .firstOrNull { it.index == selectedEpisodeIndex && it.isSelectableForDownload }
                ?.index
                ?.let { setOf(it) }
                ?: emptySet()
        } else {
            emptySet()
        }
        mutableStateOf(initial)
    }
    val validSelectableIndices = remember(episodeRows) {
        episodeRows.filter { it.isSelectableForDownload }.map { it.index }.toSet()
    }
    val effectiveSelectedEpisodes = selectedEpisodesForDownload intersect validSelectableIndices

    val durationMs = coverage.totalDurationMs.coerceAtLeast(0L)
    val currentOptionLabel = episodeOptions.getOrNull(selectedEpisodeIndex)?.name
        ?.takeIf { it.isNotBlank() }
        ?: video.qualityBadge.ifBlank { stringResource(R.string.detail_offline_mp4_mode_full) }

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
            // 1. 精简单行顶栏：左侧清晰度选择（仅 MP4 多清晰度），右侧仅图标网络符号 +「管理全部 >」
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showQualitySelector) {
                    Box {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = CircleShape,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    haptics.tick()
                                    showOptionMenu = true
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.detail_offline_quality_prefix),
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
                                Icon(
                                    imageVector = AppIcons.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        AppDropdownMenu(
                            expanded = showOptionMenu,
                            onDismissRequest = { showOptionMenu = false },
                            shape = AppShapes.Large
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

                Spacer(Modifier.weight(1f))

                NetworkStatusChip(badge = networkBadge)

                TextButton(
                    onClick = {
                        haptics.tick()
                        onDismiss()
                        onOpenDownloads()
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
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

            // 2. 视频预览行：圆角封面（右下角时长）+ 标题 + 状态/元信息（唯一状态展示处）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(coverWidth)
                        .aspectRatio(coverAspect)
                        .clip(AppShapes.Compact)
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
                                .clip(AppShapes.Badge)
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

                    val metaSummary = if (showMultiEpisodePicker) {
                        val fallbackText = when {
                            video.publishedAgo.isNotBlank() -> video.publishedAgo
                            video.year > 0 -> video.year.toString()
                            else -> "共 ${episodeOptions.size} 集"
                        }
                        PreviewMetaSummary(fallbackText, MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        buildPreviewMetaText(
                            video = video,
                            uiState = uiState,
                            coverage = coverage,
                            offlineTask = offlineTask,
                            hasPlaybackSource = hasPlaybackSource,
                            isProgressiveMp4 = isProgressiveMp4
                        )
                    }
                    val metaStyle = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum"
                    )
                    if (metaSummary.rollingSuffix != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = metaSummary.text,
                                style = metaStyle,
                                color = metaSummary.color,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            RollingNumberText(
                                text = metaSummary.rollingSuffix,
                                style = metaStyle,
                                color = metaSummary.color,
                                maxLines = 1
                            )
                        }
                    } else if (metaSummary.text.isNotBlank()) {
                        Text(
                            text = metaSummary.text,
                            style = metaStyle,
                            color = metaSummary.color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 单集 HLS 本地分片覆盖条
            if (!isProgressiveMp4 && !showMultiEpisodePicker && coverage.totalSegments > 0) {
                SegmentCoverageBar(slots = coverage.slots)
            }

            HorizontalDivider(
                thickness = 0.7.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )

            // 3. 操作区：多选集复选列表 / 单集状态与整集下载（日本视频已移除时间段与锁定已看行）
            when {
                showMultiEpisodePicker -> {
                    MultiEpisodeOfflineSection(
                        episodes = episodeRows,
                        selectedIndices = effectiveSelectedEpisodes,
                        onToggleEpisode = { idx ->
                            selectedEpisodesForDownload = if (idx in selectedEpisodesForDownload) {
                                selectedEpisodesForDownload - idx
                            } else {
                                selectedEpisodesForDownload + idx
                            }
                        },
                        onToggleSelectAll = {
                            selectedEpisodesForDownload = if (
                                validSelectableIndices.isNotEmpty() &&
                                effectiveSelectedEpisodes.size == validSelectableIndices.size
                            ) {
                                emptySet()
                            } else {
                                validSelectableIndices
                            }
                        },
                        onPauseEpisode = onPauseEpisodeTask,
                        onResumeEpisode = onResumeEpisodeTask,
                        onCancelEpisode = onCancelEpisodeTask,
                        onDeleteEpisode = { idx -> pendingDeleteEpisodeIndex = idx }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.detail_offline_meta_hls_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                haptics.confirm()
                                val sorted = effectiveSelectedEpisodes.sorted()
                                if (sorted.isNotEmpty()) {
                                    onStartEpisodesDownload(sorted)
                                    selectedEpisodesForDownload = emptySet()
                                }
                            },
                            enabled = effectiveSelectedEpisodes.isNotEmpty(),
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
                                text = if (effectiveSelectedEpisodes.isNotEmpty()) {
                                    stringResource(
                                        R.string.detail_offline_action_download_count,
                                        effectiveSelectedEpisodes.size
                                    )
                                } else {
                                    stringResource(R.string.detail_offline_action_cache)
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }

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
                                pendingDeleteEpisodeIndex = selectedEpisodeIndex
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
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (isProgressiveMp4) {
                            Mp4MultiThreadOptionPanel(
                                enabled = mp4MultiThreadEnabled,
                                threadCount = mp4MultiThreadCount,
                                onEnabledChange = onMp4MultiThreadEnabledChange,
                                onThreadCountChange = onMp4MultiThreadCountChange
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = when {
                                    isProgressiveMp4 -> stringResource(R.string.detail_offline_meta_mp4_hint)
                                    isPartial -> stringResource(R.string.detail_offline_partial_notice)
                                    else -> stringResource(R.string.detail_offline_meta_hls_hint)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            if (!isProgressiveMp4 && isPartial && coverage.cachedSegments > 0) {
                                IconButton(
                                    onClick = {
                                        haptics.confirm()
                                        pendingDeleteEpisodeIndex = selectedEpisodeIndex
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
                                        if (isPartial) R.string.detail_offline_action_complete
                                        else R.string.detail_offline_action_cache
                                    ),
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val deleteTargetIdx = pendingDeleteEpisodeIndex
    if (deleteTargetIdx != null) {
        val targetRow = episodeRows.firstOrNull { it.index == deleteTargetIdx }
        val targetCoverage = targetRow?.coverage ?: coverage
        val targetTask = targetRow?.task ?: offlineTask
        val sizeText = if (isProgressiveMp4) {
            formatCacheSize(
                targetTask?.let { it.totalBytes.coerceAtLeast(it.bytesDownloaded) }
                    ?: targetCoverage.cachedBytes
            )
        } else if (targetCoverage.cachedBytes > 0L) {
            formatCacheSize(targetCoverage.cachedBytes)
        } else {
            "${targetCoverage.cachedSegments} 分片"
        }
        AppAlertDialog(
            onDismissRequest = { pendingDeleteEpisodeIndex = null },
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
                        pendingDeleteEpisodeIndex = null
                        if (showMultiEpisodePicker) {
                            onDeleteSpecificEpisodeCache(deleteTargetIdx)
                        } else {
                            onDismiss()
                            onDeleteEpisodeCache()
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.storage_confirm_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteEpisodeIndex = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

private data class PreviewMetaSummary(
    val text: String,
    val color: Color,
    val rollingSuffix: String? = null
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
            val rawPct = task?.let { (it.progress * 100f).toInt().coerceIn(0, 100) } ?: 0
            val throttledPct = rememberThrottledValue(
                value = rawPct,
                minIntervalMs = 120L,
                immediateWhen = { it == 0 || it == 100 }
            )
            val threadSuffix = if (isProgressiveMp4 && (task?.threadCount ?: 1) > 1) {
                " · " + stringResource(R.string.detail_offline_mp4_thread_badge, task!!.threadCount)
            } else {
                ""
            }
            PreviewMetaSummary(
                text = "$label$threadSuffix · ",
                color = if (uiState == DetailOfflineUiState.FAILED) error else primary,
                rollingSuffix = "$throttledPct%"
            )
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
