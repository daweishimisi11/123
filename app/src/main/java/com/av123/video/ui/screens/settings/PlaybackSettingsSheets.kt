package com.av123.video.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.videoBackBufferSizeDesc
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBackBufferSizeTierLabel
import com.av123.video.ui.components.videoBufferSizeDesc
import com.av123.video.ui.components.videoBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeTierLabel
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics

@Composable
internal fun seekGestureSensitivityLabel(sensitivity: SeekGestureSensitivity): String = when (sensitivity) {
    SeekGestureSensitivity.FINE -> stringResource(R.string.profile_seek_sensitivity_fine)
    SeekGestureSensitivity.STANDARD -> stringResource(R.string.profile_seek_sensitivity_standard)
    SeekGestureSensitivity.FAST -> stringResource(R.string.profile_seek_sensitivity_fast)
}

@Composable
internal fun seekGestureSensitivityDesc(sensitivity: SeekGestureSensitivity): String = when (sensitivity) {
    SeekGestureSensitivity.FINE -> stringResource(R.string.profile_seek_sensitivity_fine_desc)
    SeekGestureSensitivity.STANDARD -> stringResource(R.string.profile_seek_sensitivity_standard_desc)
    SeekGestureSensitivity.FAST -> stringResource(R.string.profile_seek_sensitivity_fast_desc)
}

/** 播放器横向滑动手势灵敏度选择底部弹窗 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeekSensitivitySheet(
    current: SeekGestureSensitivity,
    onDismiss: () -> Unit,
    onSelect: (SeekGestureSensitivity) -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Text(
            text = stringResource(R.string.profile_seek_sensitivity),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
        )
        SeekGestureSensitivity.entries.forEach { sensitivity ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(sensitivity) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = current == sensitivity,
                    onClick = { onSelect(sensitivity) }
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = seekGestureSensitivityLabel(sensitivity),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = seekGestureSensitivityDesc(sensitivity),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** 视频缓冲大小设置底部弹窗：配置 Wi-Fi / 数据流量向前预缓冲与内存回退缓冲 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoBufferSizeSheet(
    wifiBufferSize: VideoBufferSize,
    cellularBufferSize: VideoBufferSize,
    backBufferSize: VideoBackBufferSize,
    onWifiBufferSizeChange: (VideoBufferSize) -> Unit,
    onCellularBufferSizeChange: (VideoBufferSize) -> Unit,
    onBackBufferSizeChange: (VideoBackBufferSize) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = stringResource(R.string.profile_buffer_size),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.profile_buffer_size_sheet_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(18.dp))
            BufferNetworkSection(
                icon = AppIcons.Wifi,
                title = stringResource(R.string.profile_buffer_network_wifi),
                selected = wifiBufferSize,
                onSelect = onWifiBufferSizeChange
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
            Spacer(Modifier.height(16.dp))
            BufferNetworkSection(
                icon = AppIcons.SignalCellularAlt,
                title = stringResource(R.string.profile_buffer_network_cellular),
                selected = cellularBufferSize,
                onSelect = onCellularBufferSizeChange
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
            Spacer(Modifier.height(16.dp))
            BackBufferSection(
                selected = backBufferSize,
                onSelect = onBackBufferSizeChange
            )
        }
    }
}

@Composable
private fun BackBufferSection(
    selected: VideoBackBufferSize,
    onSelect: (VideoBackBufferSize) -> Unit
) {
    BufferTierSection(
        icon = AppIcons.Replay,
        title = stringResource(R.string.profile_back_buffer_title),
        options = VideoBackBufferSize.entries,
        selected = selected,
        labelOf = { videoBackBufferSizeLabel(it) },
        tierOf = { videoBackBufferSizeTierLabel(it) },
        descOf = { videoBackBufferSizeDesc(it) },
        onSelect = onSelect
    )
}

@Composable
private fun BufferNetworkSection(
    icon: ImageVector,
    title: String,
    selected: VideoBufferSize,
    onSelect: (VideoBufferSize) -> Unit
) {
    BufferTierSection(
        icon = icon,
        title = title,
        options = VideoBufferSize.entries,
        selected = selected,
        labelOf = { videoBufferSizeLabel(it) },
        tierOf = { videoBufferSizeTierLabel(it) },
        descOf = { videoBufferSizeDesc(it) },
        onSelect = onSelect
    )
}

@Composable
private fun <T> BufferTierSection(
    icon: ImageVector,
    title: String,
    options: List<T>,
    selected: T,
    labelOf: @Composable (T) -> String,
    tierOf: @Composable (T) -> String,
    descOf: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${labelOf(selected)} · ${tierOf(selected)}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(10.dp))
        val rows = options.chunked(if (options.size <= 4) 4 else 3)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowOptions ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowOptions.forEach { option ->
                        val isSelected = option == selected
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(AppShapes.Medium)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                )
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = AppShapes.Medium
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable {
                                    haptics.tick()
                                    onSelect(option)
                                }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = labelOf(option),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = tierOf(option),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = descOf(selected),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 播放器底栏控制按钮显示设置弹窗 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerButtonsSheet(
    showSpeedButton: Boolean,
    showEpisodeButton: Boolean,
    showTrackButton: Boolean,
    onShowSpeedButtonChange: (Boolean) -> Unit,
    onShowEpisodeButtonChange: (Boolean) -> Unit,
    onShowTrackButtonChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppModalBottomSheet(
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
                text = stringResource(R.string.profile_player_buttons),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.profile_player_buttons_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            PlayerButtonToggleRow(
                title = stringResource(R.string.player_button_speed),
                desc = stringResource(R.string.player_button_speed_desc),
                checked = showSpeedButton,
                onCheckedChange = onShowSpeedButtonChange
            )
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PlayerButtonToggleRow(
                title = stringResource(R.string.player_button_episode),
                desc = stringResource(R.string.player_button_episode_desc),
                checked = showEpisodeButton,
                onCheckedChange = onShowEpisodeButtonChange
            )
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PlayerButtonToggleRow(
                title = stringResource(R.string.player_button_track),
                desc = stringResource(R.string.player_button_track_desc),
                checked = showTrackButton,
                onCheckedChange = onShowTrackButtonChange
            )
        }
    }
}

@Composable
internal fun PlayerButtonToggleRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val haptics = rememberAppHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) {
                haptics.tick()
                onCheckedChange(!checked)
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = {
                haptics.tick()
                onCheckedChange(it)
            }
        )
    }
}
