package com.av123.video.ui.components.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.R
import com.av123.video.data.prefs.AVAILABLE_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.DEFAULT_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.data.prefs.togglePlaybackSpeedOption
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import kotlin.math.abs

private enum class PlayerSettingsPage { MAIN, BUFFER, BUTTONS, SPEEDS }

/** 全屏设置：右侧滑出面板，倍速 / 选集 / 清晰度均由底栏对应浮动选项卡控制 */
@Composable
internal fun SettingsSheet(
    uiConfig: PlayerUiConfig,
    uiCallbacks: PlayerUiCallbacks,
    onShowStats: () -> Unit,
    onDismiss: () -> Unit
) {
    var currentPage by remember { mutableStateOf(PlayerSettingsPage.MAIN) }

    BackHandler(enabled = currentPage != PlayerSettingsPage.MAIN) {
        currentPage = PlayerSettingsPage.MAIN
    }

    Column(
        modifier = Modifier
            .width(280.dp)
            .fillMaxHeight()
            .background(Color(0xFF171214))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        when (currentPage) {
            PlayerSettingsPage.MAIN -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.player_settings_title),
                        color = Color.White,
                        fontSize = AppTypeScale.BodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = stringResource(R.string.common_close),
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.profile_auto_next),
                    checked = uiConfig.autoPlayNext,
                    onCheckedChange = uiCallbacks.onAutoPlayNextChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.profile_flip_to_exit),
                    checked = uiConfig.flipToExitEnabled,
                    onCheckedChange = uiCallbacks.onFlipToExitChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_settings_buffer_health),
                    checked = uiConfig.showBufferHealth,
                    onCheckedChange = uiCallbacks.onShowBufferHealthChange
                )
                SettingsSheetDivider()
                val enabledCount = listOf(
                    uiConfig.showSpeedButton,
                    uiConfig.showEpisodeButton,
                    uiConfig.showTrackButton
                ).count { it }
                SettingsSheetRow(
                    label = stringResource(R.string.player_settings_buttons),
                    value = when (enabledCount) {
                        3 -> stringResource(R.string.profile_player_buttons_all)
                        0 -> stringResource(R.string.profile_player_buttons_none)
                        else -> "$enabledCount/3"
                    },
                    onClick = { currentPage = PlayerSettingsPage.BUTTONS }
                )
                SettingsSheetDivider()
                SettingsSheetRow(
                    label = stringResource(R.string.profile_speed_options),
                    value = stringResource(
                        R.string.player_settings_speed_options_count,
                        uiConfig.speedOptions.size
                    ),
                    onClick = { currentPage = PlayerSettingsPage.SPEEDS }
                )
                SettingsSheetDivider()
                SettingsSheetRow(
                    label = stringResource(R.string.player_settings_buffer_size),
                    value = stringResource(
                        R.string.player_settings_buffer_compact_summary,
                        uiConfig.wifiBufferSize.maxSeconds,
                        uiConfig.cellularBufferSize.maxSeconds,
                        backBufferShortLabel(uiConfig.backBufferSize)
                    ),
                    onClick = { currentPage = PlayerSettingsPage.BUFFER }
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_settings_pin_cache),
                    checked = uiConfig.isCachePinned,
                    onCheckedChange = { uiCallbacks.onTogglePinCache() }
                )
                SettingsSheetDivider()
                SettingsSheetRow(
                    label = stringResource(R.string.player_menu_stats),
                    onClick = onShowStats
                )
            }

            PlayerSettingsPage.BUFFER -> {
                SettingsSheetSubHeader(
                    title = stringResource(R.string.player_settings_buffer_size),
                    onBack = { currentPage = PlayerSettingsPage.MAIN },
                    onDismiss = onDismiss
                )
                Spacer(modifier = Modifier.height(10.dp))
                SettingsSheetBufferGroup(
                    icon = AppIcons.Wifi,
                    title = stringResource(R.string.profile_buffer_network_wifi),
                    selected = uiConfig.wifiBufferSize,
                    onSelect = uiCallbacks.onWifiBufferSizeChange
                )
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetDivider()
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetBufferGroup(
                    icon = AppIcons.SignalCellularAlt,
                    title = stringResource(R.string.profile_buffer_network_cellular),
                    selected = uiConfig.cellularBufferSize,
                    onSelect = uiCallbacks.onCellularBufferSizeChange
                )
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetDivider()
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetBackBufferGroup(
                    selected = uiConfig.backBufferSize,
                    onSelect = uiCallbacks.onBackBufferSizeChange
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.player_settings_buffer_auto_note),
                    color = Color.White.copy(alpha = 0.48f),
                    fontSize = AppTypeScale.Caption,
                    lineHeight = 16.sp
                )
            }

            PlayerSettingsPage.BUTTONS -> {
                SettingsSheetSubHeader(
                    title = stringResource(R.string.profile_player_buttons),
                    onBack = { currentPage = PlayerSettingsPage.MAIN },
                    onDismiss = onDismiss
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_button_speed),
                    checked = uiConfig.showSpeedButton,
                    onCheckedChange = uiCallbacks.onShowSpeedButtonChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_button_episode),
                    checked = uiConfig.showEpisodeButton,
                    onCheckedChange = uiCallbacks.onShowEpisodeButtonChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_button_track),
                    checked = uiConfig.showTrackButton,
                    onCheckedChange = uiCallbacks.onShowTrackButtonChange
                )
            }

            PlayerSettingsPage.SPEEDS -> {
                SettingsSheetSubHeader(
                    title = stringResource(R.string.profile_speed_options),
                    onBack = { currentPage = PlayerSettingsPage.MAIN },
                    onDismiss = onDismiss
                )
                Spacer(modifier = Modifier.height(10.dp))
                AVAILABLE_PLAYBACK_SPEEDS.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        row.forEach { speed ->
                            val isSelected = uiConfig.speedOptions.any {
                                abs(it - speed) < 0.001f
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(AppShapes.Small)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary
                                        else Color.White.copy(alpha = 0.08f)
                                    )
                                    .clickable {
                                        uiCallbacks.onSpeedOptionsChange(
                                            togglePlaybackSpeedOption(uiConfig.speedOptions, speed)
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${formatPlaybackSpeed(speed)}x",
                                    color = if (isSelected) Color.White
                                    else Color.White.copy(alpha = 0.78f),
                                    fontSize = AppTypeScale.Label,
                                    fontWeight = if (isSelected) FontWeight.SemiBold
                                    else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.player_settings_speed_min_hint),
                        color = Color.White.copy(alpha = 0.48f),
                        fontSize = AppTypeScale.Caption
                    )
                    if (uiConfig.speedOptions != DEFAULT_PLAYBACK_SPEEDS) {
                        Text(
                            text = stringResource(R.string.player_settings_reset_default),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = AppTypeScale.Caption,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(AppShapes.Small)
                                .clickable {
                                    uiCallbacks.onSpeedOptionsChange(DEFAULT_PLAYBACK_SPEEDS)
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSheetSubHeader(
    title: String,
    onBack: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = AppIcons.ArrowBack,
                contentDescription = stringResource(R.string.common_back),
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = AppTypeScale.BodyLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.common_close),
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsSheetBufferGroup(
    icon: ImageVector,
    title: String,
    selected: VideoBufferSize,
    onSelect: (VideoBufferSize) -> Unit
) {
    SettingsSheetOptionGroup(
        icon = icon,
        title = title,
        options = VideoBufferSize.entries,
        selected = selected,
        labelOf = { bufferShortLabel(it) },
        tierOf = { bufferTierLabel(it) },
        descOf = { bufferDescLabel(it) },
        onSelect = onSelect
    )
}

@Composable
private fun SettingsSheetBackBufferGroup(
    selected: VideoBackBufferSize,
    onSelect: (VideoBackBufferSize) -> Unit
) {
    SettingsSheetOptionGroup(
        icon = AppIcons.Replay,
        title = stringResource(R.string.profile_back_buffer_title),
        options = VideoBackBufferSize.entries,
        selected = selected,
        labelOf = { backBufferShortLabel(it) },
        tierOf = { backBufferTierLabel(it) },
        descOf = { backBufferDescLabel(it) },
        onSelect = onSelect
    )
}

@Composable
private fun <T> SettingsSheetOptionGroup(
    icon: ImageVector,
    title: String,
    options: List<T>,
    selected: T,
    labelOf: @Composable (T) -> String,
    tierOf: @Composable (T) -> String,
    descOf: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = AppTypeScale.Body,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = tierOf(selected),
            color = MaterialTheme.colorScheme.primary,
            fontSize = AppTypeScale.Caption,
            fontWeight = FontWeight.SemiBold
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    val rows = options.chunked(if (options.size <= 4) 4 else 3)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { rowOptions ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowOptions.forEach { option ->
                    val isSelected = option == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(AppShapes.Small)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .clickable { onSelect(option) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = labelOf(option),
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.78f),
                            fontSize = AppTypeScale.Caption,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = descOf(selected),
        color = Color.White.copy(alpha = 0.52f),
        fontSize = AppTypeScale.Caption,
        lineHeight = 16.sp
    )
}

@Composable
private fun backBufferShortLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s)
}

@Composable
private fun backBufferTierLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off_tier)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s_tier)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s_tier)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s_tier)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s_tier)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s_tier)
}

@Composable
private fun backBufferDescLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off_desc)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s_desc)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s_desc)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s_desc)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s_desc)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s_desc)
}

@Composable
private fun bufferShortLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra)
}

@Composable
private fun bufferTierLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small_tier)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard_tier)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large_tier)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra_tier)
}

@Composable
private fun bufferDescLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small_desc)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard_desc)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large_desc)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra_desc)
}

@Composable
private fun SettingsSheetSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = AppTypeScale.Body,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.scale(0.8f)
        )
    }
}

@Composable
private fun SettingsSheetRow(label: String, value: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = AppTypeScale.Body,
            modifier = Modifier.weight(1f)
        )
        if (value != null) {
            Text(
                text = value,
                color = Color.White.copy(alpha = 0.5f),
                fontSize = AppTypeScale.Label
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.4f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SettingsSheetDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.06f))
    )
}
