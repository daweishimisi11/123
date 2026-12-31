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
internal fun OfflineActiveTaskSection(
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
