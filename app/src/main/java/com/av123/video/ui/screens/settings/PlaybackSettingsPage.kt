package com.av123.video.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeLabel
import com.av123.video.ui.icons.AppIcons
import kotlinx.coroutines.launch

/** 播放设置：覆盖 9 项既有播放偏好（画中画/连播/灵敏度/缓冲/健康度/网速/按钮/倍速/进度条头像） */
@Composable
internal fun PlaybackSettingsContent(modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings

    var showSeekSensitivitySheet by remember { mutableStateOf(false) }
    var showBufferSizeSheet by remember { mutableStateOf(false) }
    var showPlayerButtonsSheet by remember { mutableStateOf(false) }
    var showSpeedOptionsSheet by remember { mutableStateOf(false) }
    var showProgressAvatarSheet by remember { mutableStateOf(false) }

    val iconColors = settingsItemIconColors()
    val speedText = settings.speedOptions.joinToString(" · ") { "${formatPlaybackSpeed(it)}x" }
    val borderLabel = formatAvatarBorderDpLabel(
        borderDp = settings.progressBarActressAvatarBorderDp,
        noneLabel = stringResource(R.string.profile_progress_avatar_border_none)
    )
    val visibleButtonLabels = buildList {
        if (settings.showSpeedButton) add(stringResource(R.string.player_speed_title))
        if (settings.showEpisodeButton) add(stringResource(R.string.player_episodes))
        if (settings.showTrackButton) add(stringResource(R.string.player_track_title))
    }
    val playerButtonsSubtitle = when (
        playerButtonsSummaryMode(
            showSpeed = settings.showSpeedButton,
            showEpisode = settings.showEpisodeButton,
            showTrack = settings.showTrackButton
        )
    ) {
        PlayerButtonsSummaryMode.ALL -> stringResource(R.string.profile_player_buttons_all)
        PlayerButtonsSummaryMode.NONE -> stringResource(R.string.profile_player_buttons_none)
        PlayerButtonsSummaryMode.PARTIAL -> visibleButtonLabels.joinToString(" · ")
    }

    SettingsPageColumn(modifier = modifier) {
        SettingsSection {
            SettingsItem(
                icon = AppIcons.PictureInPictureAlt,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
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
                icon = AppIcons.Replay,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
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
                icon = AppIcons.Forward10,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_seek_sensitivity),
                subtitle = seekGestureSensitivityDesc(settings.seekGestureSensitivity),
                trailing = {
                    SettingsValueTrailing(seekGestureSensitivityLabel(settings.seekGestureSensitivity))
                },
                onClick = { showSeekSensitivitySheet = true }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.CloudDone,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_buffer_size),
                subtitle = stringResource(
                    R.string.profile_buffer_size_summary,
                    videoBufferSizeLabel(settings.wifiBufferSize),
                    videoBufferSizeLabel(settings.cellularBufferSize),
                    videoBackBufferSizeLabel(settings.backBufferSize)
                ),
                trailing = { SettingsValueTrailing() },
                onClick = { showBufferSizeSheet = true }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Timer,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_show_buffer_health),
                subtitle = stringResource(R.string.profile_show_buffer_health_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.showBufferHealth,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsStore.setShowBufferHealth(enabled) }
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.SignalCellularAlt,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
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
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.ViewAgendaOutlined,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_player_buttons),
                subtitle = playerButtonsSubtitle,
                trailing = { SettingsValueTrailing() },
                onClick = { showPlayerButtonsSheet = true }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.PlaylistPlay,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_speed_options),
                subtitle = speedText,
                trailing = { SettingsValueTrailing() },
                onClick = { showSpeedOptionsSheet = true }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Person,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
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
                    else -> stringResource(
                        R.string.profile_progress_avatar_summary_on,
                        settings.progressBarActressAvatarSizeDp,
                        borderLabel
                    )
                },
                trailing = { SettingsValueTrailing() },
                onClick = { showProgressAvatarSheet = true }
            )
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
            onAvatarSizeDpChange = { dp ->
                scope.launch { container.settingsStore.setProgressBarActressAvatarSizeDp(dp) }
            },
            onDragZoomEnabledChange = { enabled ->
                scope.launch { container.settingsStore.setProgressBarActressAvatarDragZoomEnabled(enabled) }
            },
            onAvatarBorderDpChange = { dp ->
                scope.launch { container.settingsStore.setProgressBarActressAvatarBorderDp(dp) }
            },
            onDismiss = { showProgressAvatarSheet = false }
        )
    }
}
