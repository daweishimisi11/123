package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeLabel
import kotlinx.coroutines.launch

/** 播放设置子页：播放行为、缓冲与显示、播放器界面 */
@Composable
fun PlaybackSettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings
    val scope = rememberCoroutineScope()
    var showSeekSensitivitySheet by remember { mutableStateOf(false) }
    var showBufferSizeSheet by remember { mutableStateOf(false) }
    var showPlayerButtonsSheet by remember { mutableStateOf(false) }
    var showSpeedOptionsSheet by remember { mutableStateOf(false) }
    var showProgressAvatarSheet by remember { mutableStateOf(false) }

    SettingsPageScaffold(
        title = stringResource(R.string.settings_category_playback),
        onBack = onBack
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = settingsPageContentPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                SettingsSection(title = stringResource(R.string.settings_section_playback_behavior)) {
                    SettingsItem(
                        icon = AppIcons.PictureInPictureAlt,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_pip),
                        subtitle = stringResource(R.string.profile_pip_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.pipEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch { container.settingsStore.setPipEnabled(enabled) }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.PlaylistPlay,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_auto_next),
                        subtitle = stringResource(R.string.profile_auto_next_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.autoPlayNext,
                                onCheckedChange = { enabled ->
                                    scope.launch { container.settingsStore.setAutoPlayNext(enabled) }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.SettingsEthernet,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_seek_sensitivity),
                        subtitle = seekGestureSensitivityDesc(settings.seekGestureSensitivity),
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = seekGestureSensitivityLabel(settings.seekGestureSensitivity),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        onClick = { showSeekSensitivitySheet = true }
                    )
                }
            }

            item {
                SettingsSection(title = stringResource(R.string.settings_section_playback_buffer)) {
                    SettingsItem(
                        icon = AppIcons.Router,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_buffer_size),
                        subtitle = stringResource(
                            R.string.profile_buffer_size_summary,
                            videoBufferSizeLabel(settings.wifiBufferSize),
                            videoBufferSizeLabel(settings.cellularBufferSize),
                            videoBackBufferSizeLabel(settings.backBufferSize)
                        ),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showBufferSizeSheet = true }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Timer,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_show_buffer_health),
                        subtitle = stringResource(R.string.profile_show_buffer_health_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.showBufferHealth,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setShowBufferHealth(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Wifi,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_show_fullscreen_network_speed),
                        subtitle = stringResource(R.string.profile_show_fullscreen_network_speed_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.showFullscreenNetworkSpeed,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setShowFullscreenNetworkSpeed(enabled)
                                    }
                                }
                            )
                        }
                    )
                }
            }

            item {
                SettingsSection(title = stringResource(R.string.settings_section_playback_ui)) {
                    val visibleButtonLabels = buildList {
                        if (settings.showSpeedButton) add(stringResource(R.string.player_speed_title))
                        if (settings.showEpisodeButton) add(stringResource(R.string.player_episodes))
                        if (settings.showTrackButton) add(stringResource(R.string.player_track_title))
                    }
                    SettingsItem(
                        icon = AppIcons.ViewAgendaOutlined,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_player_buttons),
                        subtitle = when (visibleButtonLabels.size) {
                            3 -> stringResource(R.string.profile_player_buttons_all)
                            0 -> stringResource(R.string.profile_player_buttons_none)
                            else -> visibleButtonLabels.joinToString(" · ")
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showPlayerButtonsSheet = true }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.PlaylistPlay,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_speed_options),
                        subtitle = settings.speedOptions.joinToString(" · ") {
                            "${formatPlaybackSpeed(it)}x"
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showSpeedOptionsSheet = true }
                    )
                    SettingsDivider()
                    val borderLabel = formatAvatarBorderDpLabel(
                        borderDp = settings.progressBarActressAvatarBorderDp,
                        noneLabel = stringResource(R.string.profile_progress_avatar_border_none)
                    )
                    SettingsItem(
                        icon = AppIcons.Person,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_progress_avatar_title),
                        subtitle = when {
                            !settings.progressBarActressAvatarEnabled ->
                                stringResource(R.string.profile_progress_avatar_summary_off)
                            settings.progressBarActressAvatarDragZoomEnabled ->
                                stringResource(
                                    R.string.profile_progress_avatar_summary_on_zoom,
                                    settings.progressBarActressAvatarSizeDp,
                                    borderLabel
                                )
                            else ->
                                stringResource(
                                    R.string.profile_progress_avatar_summary_on,
                                    settings.progressBarActressAvatarSizeDp,
                                    borderLabel
                                )
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showProgressAvatarSheet = true }
                    )
                }
            }
        }
    }

    if (showSeekSensitivitySheet) {
        SeekSensitivitySheet(
            current = settings.seekGestureSensitivity,
            onDismiss = { showSeekSensitivitySheet = false },
            onSelect = { sensitivity ->
                scope.launch { container.settingsStore.setSeekGestureSensitivity(sensitivity) }
                showSeekSensitivitySheet = false
            }
        )
    }

    if (showBufferSizeSheet) {
        VideoBufferSizeSheet(
            wifiBufferSize = settings.wifiBufferSize,
            cellularBufferSize = settings.cellularBufferSize,
            backBufferSize = settings.backBufferSize,
            onWifiBufferSizeChange = { size ->
                scope.launch { container.settingsStore.setWifiBufferSize(size) }
            },
            onCellularBufferSizeChange = { size ->
                scope.launch { container.settingsStore.setCellularBufferSize(size) }
            },
            onBackBufferSizeChange = { size ->
                scope.launch { container.settingsStore.setBackBufferSize(size) }
            },
            onDismiss = { showBufferSizeSheet = false }
        )
    }

    if (showPlayerButtonsSheet) {
        PlayerButtonsSheet(
            showSpeedButton = settings.showSpeedButton,
            showEpisodeButton = settings.showEpisodeButton,
            showTrackButton = settings.showTrackButton,
            onShowSpeedButtonChange = { enabled ->
                scope.launch { container.settingsStore.setShowSpeedButton(enabled) }
            },
            onShowEpisodeButtonChange = { enabled ->
                scope.launch { container.settingsStore.setShowEpisodeButton(enabled) }
            },
            onShowTrackButtonChange = { enabled ->
                scope.launch { container.settingsStore.setShowTrackButton(enabled) }
            },
            onDismiss = { showPlayerButtonsSheet = false }
        )
    }

    if (showSpeedOptionsSheet) {
        SpeedOptionsSheet(
            selectedSpeeds = settings.speedOptions,
            onSpeedsChange = { speeds ->
                scope.launch { container.settingsStore.setSpeedOptions(speeds) }
            },
            onDismiss = { showSpeedOptionsSheet = false }
        )
    }

    if (showProgressAvatarSheet) {
        ProgressBarAvatarSheet(
            enabled = settings.progressBarActressAvatarEnabled,
            avatarSizeDp = settings.progressBarActressAvatarSizeDp,
            dragZoomEnabled = settings.progressBarActressAvatarDragZoomEnabled,
            avatarBorderDp = settings.progressBarActressAvatarBorderDp,
            onEnabledChange = { enabled ->
                scope.launch { container.settingsStore.setProgressBarActressAvatarEnabled(enabled) }
            },
            onAvatarSizeDpChange = { sizeDp ->
                scope.launch { container.settingsStore.setProgressBarActressAvatarSizeDp(sizeDp) }
            },
            onDragZoomEnabledChange = { enabled ->
                scope.launch {
                    container.settingsStore.setProgressBarActressAvatarDragZoomEnabled(enabled)
                }
            },
            onAvatarBorderDpChange = { borderDp ->
                scope.launch {
                    container.settingsStore.setProgressBarActressAvatarBorderDp(borderDp)
                }
            },
            onDismiss = { showProgressAvatarSheet = false }
        )
    }
}
