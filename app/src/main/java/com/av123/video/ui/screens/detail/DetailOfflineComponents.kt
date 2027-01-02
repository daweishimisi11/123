package com.av123.video.ui.screens.detail

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.R
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.prefs.MP4_DOWNLOAD_THREAD_OPTIONS
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.RollingNumberText
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.components.rememberThrottledValue
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics

internal enum class SheetNetworkBadge {
    WIFI,
    CELLULAR,
    OFFLINE
}

internal fun readSheetNetworkBadge(context: Context): SheetNetworkBadge {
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

/** 极简网络状态图标徽标（仅保留符号与无障碍描述，节省顶行水平空间） */
@Composable
internal fun NetworkStatusChip(badge: SheetNetworkBadge) {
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
        shape = CircleShape,
        modifier = Modifier.size(30.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private fun splitDetailByteProgress(downloaded: Long, total: Long): Pair<String, String> {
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

/**
 * 活动下载任务进度与操作区：
 * - 不再重复渲染顶部封面旁已展示的「正在下载 · X线程 · Y%」文本，
 *   只保留完整的文件大小/分片进度信息，避免窄屏截断。
 */
@Composable
internal fun OfflineActiveTaskSection(
    task: OfflineDownloadTask,
    hasPlaybackSource: Boolean,
    onPauseTask: () -> Unit,
    onResumeTask: () -> Unit,
    onCancelTask: () -> Unit
) {
    val isFailed = task.status == OfflineDownloadStatus.FAILED
    val systemMotionEnabled = rememberSystemMotionEnabled()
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
    val animatedProgress by animateFloatAsState(
        targetValue = task.progress.coerceIn(0f, 1f),
        animationSpec = if (systemMotionEnabled) Motion.NumberSpring else snap(),
        label = "detailActiveOfflineProgress"
    )
    val accentColor = when (task.status) {
        OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        OfflineDownloadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                val metaStyle = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum"
                )
                val metaColor = MaterialTheme.colorScheme.onSurfaceVariant
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when {
                        task.isByteProgress && task.totalBytes > 0L -> {
                            val (rollingValue, staticSuffix) = splitDetailByteProgress(
                                throttledBytesDownloaded,
                                task.totalBytes
                            )
                            RollingNumberText(
                                text = rollingValue,
                                style = metaStyle,
                                fontWeight = FontWeight.Medium,
                                color = metaColor,
                                maxLines = 1
                            )
                            Text(
                                text = staticSuffix,
                                style = metaStyle,
                                fontWeight = FontWeight.Medium,
                                color = metaColor,
                                maxLines = 1
                            )
                        }
                        task.isByteProgress -> {
                            RollingNumberText(
                                text = formatCacheSize(throttledBytesDownloaded),
                                style = metaStyle,
                                fontWeight = FontWeight.Medium,
                                color = metaColor,
                                maxLines = 1
                            )
                        }
                        else -> {
                            RollingNumberText(
                                text = throttledCompletedSegments.toString(),
                                style = metaStyle,
                                fontWeight = FontWeight.Medium,
                                color = metaColor,
                                maxLines = 1
                            )
                            Text(
                                text = "/${task.totalSegments} 分片 · ",
                                style = metaStyle,
                                fontWeight = FontWeight.Medium,
                                color = metaColor,
                                maxLines = 1
                            )
                            RollingNumberText(
                                text = formatCacheSize(throttledBytesDownloaded),
                                style = metaStyle,
                                fontWeight = FontWeight.Medium,
                                color = metaColor,
                                maxLines = 1
                            )
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = { animatedProgress.coerceIn(0f, 1f) },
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

/** 单条剧集在多选集离线列表中的快照数据 */
internal data class OfflineEpisodeRowState(
    val index: Int,
    val label: String,
    val coverage: EpisodeCoverageInfo,
    val task: OfflineDownloadTask?,
    val isPinned: Boolean
) {
    val uiState: DetailOfflineUiState
        get() = resolveDetailOfflineUiState(coverage, isPinned, task)

    val isActiveTask: Boolean
        get() = uiState == DetailOfflineUiState.DOWNLOADING ||
            uiState == DetailOfflineUiState.PAUSED ||
            uiState == DetailOfflineUiState.FAILED

    val isCompleted: Boolean
        get() = uiState == DetailOfflineUiState.COMPLETED_FULL

    val isSelectableForDownload: Boolean
        get() = !isActiveTask && !isCompleted
}

/**
 * HLS 多选集复选列表：
 * - 完整列出所有选集；进行中/已暂停/失败选集直接内嵌进度条与快捷操作按钮；
 * - 已完成选集显示「已离线 · 体积」与删除入口；
 * - 其余选集提供复选框支持批量勾选下载，顶部提供「全选 / 取消全选」。
 */
@Composable
internal fun MultiEpisodeOfflineSection(
    episodes: List<OfflineEpisodeRowState>,
    selectedIndices: Set<Int>,
    onToggleEpisode: (Int) -> Unit,
    onToggleSelectAll: () -> Unit,
    onPauseEpisode: (Int) -> Unit,
    onResumeEpisode: (Int) -> Unit,
    onCancelEpisode: (Int) -> Unit,
    onDeleteEpisode: (Int) -> Unit
) {
    val haptics = rememberAppHaptics()
    val downloadableIndices = episodes.filter { it.isSelectableForDownload }.map { it.index }.toSet()
    val allSelected = downloadableIndices.isNotEmpty() && selectedIndices.containsAll(downloadableIndices)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.detail_offline_episodes_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (downloadableIndices.isNotEmpty()) {
                TextButton(
                    onClick = {
                        haptics.tick()
                        onToggleSelectAll()
                    },
                    modifier = Modifier.height(30.dp)
                ) {
                    Text(
                        text = stringResource(
                            if (allSelected) R.string.downloads_deselect_all
                            else R.string.downloads_select_all
                        ),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            episodes.forEach { row ->
                when {
                    row.isActiveTask && row.task != null -> {
                        val task = row.task
                        val isFailed = task.status == OfflineDownloadStatus.FAILED
                        val pct = (task.progress * 100f).toInt().coerceIn(0, 100)
                        val throttledCompletedSegments = rememberThrottledValue(
                            value = task.completedSegments,
                            minIntervalMs = 120L,
                            immediateWhen = { it == 0 || (task.totalSegments > 0 && it >= task.totalSegments) }
                        )
                        val throttledPct = rememberThrottledValue(
                            value = pct,
                            minIntervalMs = 120L,
                            immediateWhen = { it == 0 || it == 100 }
                        )
                        val accentColor = when (task.status) {
                            OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                            OfflineDownloadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f),
                            shape = AppShapes.Medium,
                            border = BorderStroke(
                                width = 0.7.dp,
                                color = accentColor.copy(alpha = 0.25f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                                            text = if (isFailed) {
                                                "${row.label} · ${stringResource(R.string.detail_offline_status_failed)}"
                                            } else {
                                                row.label
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isFailed) accentColor else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        val rowMetaStyle = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.5.sp,
                                            fontFeatureSettings = "tnum"
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            RollingNumberText(
                                                text = throttledCompletedSegments.toString(),
                                                style = rowMetaStyle,
                                                color = accentColor,
                                                maxLines = 1
                                            )
                                            Text(
                                                text = "/${task.totalSegments} · ",
                                                style = rowMetaStyle,
                                                color = accentColor,
                                                maxLines = 1
                                            )
                                            RollingNumberText(
                                                text = "$throttledPct%",
                                                style = rowMetaStyle,
                                                color = accentColor,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    val systemMotionEnabled = rememberSystemMotionEnabled()
                                    val animatedProgress by animateFloatAsState(
                                        targetValue = task.progress.coerceIn(0f, 1f),
                                        animationSpec = if (systemMotionEnabled) Motion.NumberSpring else snap(),
                                        label = "detailOfflineTaskProgress"
                                    )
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
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    when (task.status) {
                                        OfflineDownloadStatus.DOWNLOADING -> FilledTonalIconButton(
                                            onClick = {
                                                haptics.tick()
                                                onPauseEpisode(row.index)
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.Pause,
                                                contentDescription = stringResource(R.string.detail_offline_pause),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        OfflineDownloadStatus.PAUSED -> FilledTonalIconButton(
                                            onClick = {
                                                haptics.tick()
                                                onResumeEpisode(row.index)
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.PlayArrow,
                                                contentDescription = stringResource(R.string.detail_offline_resume),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        OfflineDownloadStatus.FAILED -> FilledTonalIconButton(
                                            onClick = {
                                                haptics.tick()
                                                onResumeEpisode(row.index)
                                            },
                                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                                            ),
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.Refresh,
                                                contentDescription = stringResource(R.string.detail_offline_action_retry),
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        else -> {}
                                    }
                                    IconButton(
                                        onClick = {
                                            haptics.tick()
                                            onCancelEpisode(row.index)
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Close,
                                            contentDescription = stringResource(R.string.detail_offline_cancel),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    row.isCompleted -> {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
                            shape = AppShapes.Medium,
                            border = BorderStroke(
                                width = 0.7.dp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.CloudDone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = row.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (row.coverage.cachedBytes > 0L) {
                                        stringResource(
                                            R.string.detail_offline_meta_completed_size,
                                            formatCacheSize(row.coverage.cachedBytes)
                                        )
                                    } else {
                                        stringResource(R.string.detail_offline_meta_completed)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1
                                )
                                IconButton(
                                    onClick = {
                                        haptics.confirm()
                                        onDeleteEpisode(row.index)
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Delete,
                                        contentDescription = stringResource(R.string.detail_offline_action_delete),
                                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        val isChecked = row.index in selectedIndices
                        val cachedHint = if (row.coverage.totalSegments > 0 && row.coverage.coveragePercent > 0) {
                            "${row.coverage.coveragePercent}%"
                        } else {
                            ""
                        }
                        Surface(
                            color = if (isChecked) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                            },
                            shape = AppShapes.Medium,
                            border = BorderStroke(
                                width = 0.7.dp,
                                color = if (isChecked) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppShapes.Medium)
                                .toggleable(
                                    value = isChecked,
                                    role = Role.Checkbox,
                                    onValueChange = {
                                        haptics.tick()
                                        onToggleEpisode(row.index)
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = null,
                                    modifier = Modifier.size(24.dp)
                                )
                                Text(
                                    text = row.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (isChecked) FontWeight.SemiBold else FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (cachedHint.isNotBlank()) {
                                    Text(
                                        text = "已缓冲 $cachedHint",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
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

@Composable
internal fun Mp4MultiThreadOptionPanel(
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
internal fun ModePillChip(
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
