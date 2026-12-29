package com.av123.video.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.DefaultVideoQuality
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeLabel
import com.av123.video.ui.icons.AppIcons

/** 播放设置分类列表项：按「播放行为 / 缓冲与网络 / 播放器界面」分组 */
internal fun LazyListScope.playbackSettingsItems(
    settings: AppSettings,
    iconBg: Color,
    iconTint: Color,
    onSetPipEnabled: (Boolean) -> Unit,
    onSetAutoPlayNext: (Boolean) -> Unit,
    onOpenDefaultQualitySheet: () -> Unit,
    onOpenSeekSensitivitySheet: () -> Unit,
    onOpenBufferSizeSheet: () -> Unit,
    onSetShowBufferHealth: (Boolean) -> Unit,
    onSetShowFullscreenNetworkSpeed: (Boolean) -> Unit,
    onOpenPlayerButtonsSheet: () -> Unit,
    onOpenSpeedOptionsSheet: () -> Unit,
    onOpenProgressAvatarSheet: () -> Unit
) {
    item {
        SettingsSection(title = stringResource(R.string.settings_section_playback_behavior)) {
            SettingsItem(
                icon = AppIcons.PictureInPictureAlt,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_pip),
                subtitle = stringResource(R.string.profile_pip_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.pipEnabled,
                        onCheckedChange = onSetPipEnabled
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.PlaylistPlay,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_auto_next),
                subtitle = stringResource(R.string.profile_auto_next_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.autoPlayNext,
                        onCheckedChange = onSetAutoPlayNext
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.VideoLibrary,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_default_quality),
                subtitle = stringResource(R.string.profile_default_quality_desc),
                trailing = {
                    ValueChevronTrailing(defaultVideoQualityLabel(settings.defaultVideoQuality))
                },
                onClick = onOpenDefaultQualitySheet
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.SettingsEthernet,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_seek_sensitivity),
                subtitle = seekGestureSensitivityDesc(settings.seekGestureSensitivity),
                trailing = {
                    ValueChevronTrailing(
                        seekGestureSensitivityLabel(settings.seekGestureSensitivity)
                    )
                },
                onClick = onOpenSeekSensitivitySheet
            )
        }
    }
    item {
        SettingsSection(title = stringResource(R.string.settings_section_playback_buffer)) {
            SettingsItem(
                icon = AppIcons.Router,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_buffer_size),
                subtitle = stringResource(
                    R.string.profile_buffer_size_summary,
                    videoBufferSizeLabel(settings.wifiBufferSize),
                    videoBufferSizeLabel(settings.cellularBufferSize),
                    videoBackBufferSizeLabel(settings.backBufferSize)
                ),
                trailing = { ItemChevron() },
                onClick = onOpenBufferSizeSheet
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Timer,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_show_buffer_health),
                subtitle = stringResource(R.string.profile_show_buffer_health_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.showBufferHealth,
                        onCheckedChange = onSetShowBufferHealth
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Wifi,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_show_fullscreen_network_speed),
                subtitle = stringResource(R.string.profile_show_fullscreen_network_speed_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.showFullscreenNetworkSpeed,
                        onCheckedChange = onSetShowFullscreenNetworkSpeed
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
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_player_buttons),
                subtitle = when (visibleButtonLabels.size) {
                    3 -> stringResource(R.string.profile_player_buttons_all)
                    0 -> stringResource(R.string.profile_player_buttons_none)
                    else -> visibleButtonLabels.joinToString(" · ")
                },
                trailing = { ItemChevron() },
                onClick = onOpenPlayerButtonsSheet
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.PlaylistPlay,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_speed_options),
                subtitle = settings.speedOptions.joinToString(" · ") {
                    "${formatPlaybackSpeed(it)}x"
                },
                trailing = { ItemChevron() },
                onClick = onOpenSpeedOptionsSheet
            )
            SettingsDivider()
            val borderLabel = formatAvatarBorderDpLabel(
                borderDp = settings.progressBarActressAvatarBorderDp,
                noneLabel = stringResource(R.string.profile_progress_avatar_border_none)
            )
            SettingsItem(
                icon = AppIcons.Person,
                iconContainerColor = iconBg,
                iconTint = iconTint,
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
                trailing = { ItemChevron() },
                onClick = onOpenProgressAvatarSheet
            )
        }
    }
}
