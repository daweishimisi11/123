package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeLabel
import com.av123.video.ui.util.LauncherIconStyle
import com.av123.video.ui.util.formatWatchDurationMs

internal data class ProfileSettingsSectionState(
    val settings: AppSettings,
    val favoriteCount: Int,
    val followedCount: Int,
    val todayWatchMs: Long,
    val activeDownloadCount: Int,
    val offlineStats: Pair<Int, Long>,
    val cacheSummary: String?,
    val dynamicColorSupported: Boolean,
    val launcherIconStyle: LauncherIconStyle,
    val versionName: String
)

internal class ProfileSettingsSectionActions(
    val onOpenFavorites: () -> Unit,
    val onOpenFollowed: () -> Unit,
    val onOpenDownloads: () -> Unit,
    val onOpenStats: () -> Unit,
    val onOpenDiagnostics: () -> Unit,
    val onOpenStorage: () -> Unit,
    val onExport: () -> Unit,
    val onImportClick: () -> Unit,
    val onToggleAppLock: (Boolean) -> Unit,
    val onShowLockTimeoutSheet: () -> Unit,
    val onSecureScreenChange: (Boolean) -> Unit,
    val onFlipToExitChange: (Boolean) -> Unit,
    val onDynamicColorChange: (Boolean) -> Unit,
    val onFloatingNavChange: (Boolean) -> Unit,
    val onHapticsChange: (Boolean) -> Unit,
    val onShowDarkModeSheet: () -> Unit,
    val onShowLauncherIconSheet: () -> Unit,
    val onPipChange: (Boolean) -> Unit,
    val onAutoPlayNextChange: (Boolean) -> Unit,
    val onShowSeekSensitivitySheet: () -> Unit,
    val onShowBufferSizeSheet: () -> Unit,
    val onShowBufferHealthChange: (Boolean) -> Unit,
    val onShowFullscreenNetworkSpeedChange: (Boolean) -> Unit,
    val onShowPlayerButtonsSheet: () -> Unit,
    val onShowSpeedOptionsSheet: () -> Unit,
    val onShowProgressAvatarSheet: () -> Unit,
    val onTpdbEnrichmentChange: (Boolean) -> Unit,
    val onShowTpdbTokenDialog: () -> Unit,
    val onShowAboutDialog: () -> Unit,
    val onShowAboutSheet: () -> Unit
)

@Composable
internal fun ContentDataSettingsSection(
    state: ProfileSettingsSectionState,
    actions: ProfileSettingsSectionActions
) {
    SettingsSection(
        title = stringResource(R.string.profile_group_data),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        SettingsItem(
            icon = AppIcons.Favorite,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            title = stringResource(R.string.profile_my_favorites),
            subtitle = stringResource(
                R.string.profile_my_favorites_subtitle, state.favoriteCount
            ),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onOpenFavorites
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.Stars,
            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
            title = stringResource(R.string.profile_my_followed),
            subtitle = stringResource(
                R.string.profile_my_followed_subtitle, state.followedCount
            ),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onOpenFollowed
        )
        SettingsDivider()
        val (offlineCount, offlineBytes) = state.offlineStats
        val downloadsSubtitle = when {
            state.activeDownloadCount > 0 && offlineCount > 0 -> stringResource(
                R.string.profile_downloads_subtitle_both,
                state.activeDownloadCount,
                offlineCount,
                formatCacheSize(offlineBytes)
            )
            state.activeDownloadCount > 0 -> stringResource(
                R.string.profile_downloads_subtitle_active,
                state.activeDownloadCount
            )
            offlineCount > 0 -> stringResource(
                R.string.profile_downloads_subtitle_offline,
                offlineCount,
                formatCacheSize(offlineBytes)
            )
            else -> stringResource(R.string.profile_downloads_subtitle_empty)
        }
        SettingsItem(
            icon = AppIcons.FileDownload,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_downloads_title),
            subtitle = downloadsSubtitle,
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onOpenDownloads
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.QueryStats,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            title = stringResource(R.string.profile_watch_stats),
            subtitle = stringResource(
                R.string.profile_watch_stats_subtitle,
                formatWatchDurationMs(state.todayWatchMs)
            ),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onOpenStats
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.Cloud,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_data_source),
            subtitle = stringResource(R.string.profile_data_source_value),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onOpenDiagnostics
        )
    }
}

@Composable
internal fun BackupSettingsSection(
    state: ProfileSettingsSectionState,
    actions: ProfileSettingsSectionActions
) {
    SettingsSection(
        title = stringResource(R.string.profile_group_data_management),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        SettingsItem(
            icon = AppIcons.FileUpload,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            title = stringResource(R.string.profile_export_data),
            subtitle = stringResource(R.string.profile_export_data_desc),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onExport
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.FileDownload,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_import_data),
            subtitle = stringResource(R.string.profile_import_data_desc),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onImportClick
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.CleaningServices,
            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
            title = stringResource(R.string.storage_title),
            subtitle = if (state.cacheSummary != null) {
                stringResource(R.string.profile_cache_size, state.cacheSummary)
            } else {
                stringResource(R.string.profile_cache_computing)
            },
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onOpenStorage
        )
    }
}

@Composable
internal fun SecuritySettingsSection(
    state: ProfileSettingsSectionState,
    actions: ProfileSettingsSectionActions
) {
    val settings = state.settings
    SettingsSection(
        title = stringResource(R.string.profile_group_security),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        SettingsItem(
            icon = AppIcons.Lock,
            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
            title = stringResource(R.string.profile_app_lock),
            subtitle = stringResource(R.string.profile_app_lock_desc),
            trailing = {
                HapticSwitch(
                    checked = settings.appLockEnabled,
                    onCheckedChange = actions.onToggleAppLock
                )
            }
        )
        if (settings.appLockEnabled) {
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Timer,
                iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                title = stringResource(R.string.profile_app_lock_relock),
                subtitle = appLockTimeoutLabel(settings.appLockTimeout),
                trailing = {
                    Icon(
                        AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                onClick = actions.onShowLockTimeoutSheet
            )
        }
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.VisibilityOff,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_secure_screen),
            subtitle = stringResource(R.string.profile_secure_screen_desc),
            trailing = {
                HapticSwitch(
                    checked = settings.secureScreenEnabled,
                    onCheckedChange = actions.onSecureScreenChange
                )
            }
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.PhoneAndroid,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_flip_to_exit),
            subtitle = stringResource(R.string.profile_flip_to_exit_desc),
            trailing = {
                HapticSwitch(
                    checked = settings.flipToExitEnabled,
                    onCheckedChange = actions.onFlipToExitChange
                )
            }
        )
    }
}

@Composable
internal fun AppearanceSettingsSection(
    state: ProfileSettingsSectionState,
    actions: ProfileSettingsSectionActions
) {
    val settings = state.settings
    SettingsSection(
        title = stringResource(R.string.profile_group_appearance),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        SettingsItem(
            icon = AppIcons.Palette,
            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
            title = stringResource(R.string.profile_dynamic_color),
            subtitle = if (state.dynamicColorSupported) {
                stringResource(R.string.profile_dynamic_color_desc)
            } else {
                stringResource(R.string.profile_dynamic_color_unsupported)
            },
            trailing = {
                HapticSwitch(
                    checked = settings.dynamicColor && state.dynamicColorSupported,
                    enabled = state.dynamicColorSupported,
                    onCheckedChange = actions.onDynamicColorChange
                )
            }
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.ViewAgenda,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            title = stringResource(R.string.profile_floating_nav),
            subtitle = stringResource(R.string.profile_floating_nav_desc),
            trailing = {
                HapticSwitch(
                    checked = settings.floatingNavBar,
                    onCheckedChange = actions.onFloatingNavChange
                )
            }
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.PhoneAndroid,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_haptics_title),
            subtitle = stringResource(R.string.profile_haptics_desc),
            trailing = {
                HapticSwitch(
                    checked = settings.hapticsEnabled,
                    forceFeedback = true,
                    onCheckedChange = actions.onHapticsChange
                )
            }
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.DarkMode,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_dark_mode),
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = darkModeLabel(settings.darkMode),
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
            onClick = actions.onShowDarkModeSheet
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.ImageOutline,
            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
            title = stringResource(R.string.profile_launcher_icon),
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(state.launcherIconStyle.labelRes),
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
            onClick = actions.onShowLauncherIconSheet
        )
    }
}

@Composable
internal fun PlaybackSettingsSection(
    state: ProfileSettingsSectionState,
    actions: ProfileSettingsSectionActions
) {
    val settings = state.settings
    SettingsSection(
        title = stringResource(R.string.profile_group_playback),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        SettingsItem(
            icon = AppIcons.PictureInPictureAlt,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            title = stringResource(R.string.profile_pip),
            subtitle = stringResource(R.string.profile_pip_desc),
            trailing = {
                HapticSwitch(
                    checked = settings.pipEnabled,
                    onCheckedChange = actions.onPipChange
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
                    onCheckedChange = actions.onAutoPlayNextChange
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
            onClick = actions.onShowSeekSensitivitySheet
        )
        SettingsDivider()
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
            onClick = actions.onShowBufferSizeSheet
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
                    onCheckedChange = actions.onShowBufferHealthChange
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
                    onCheckedChange = actions.onShowFullscreenNetworkSpeedChange
                )
            }
        )
        SettingsDivider()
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
            onClick = actions.onShowPlayerButtonsSheet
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
            onClick = actions.onShowSpeedOptionsSheet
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
            onClick = actions.onShowProgressAvatarSheet
        )
    }
}

@Composable
internal fun AdvancedSettingsSection(
    state: ProfileSettingsSectionState,
    actions: ProfileSettingsSectionActions
) {
    val settings = state.settings
    SettingsSection(
        title = stringResource(R.string.profile_group_network_advanced),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        SettingsItem(
            icon = AppIcons.Public,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            title = stringResource(R.string.profile_tpdb_enrichment),
            subtitle = stringResource(R.string.profile_tpdb_enrichment_desc),
            trailing = {
                HapticSwitch(
                    checked = settings.tpdbEnrichmentEnabled,
                    onCheckedChange = actions.onTpdbEnrichmentChange
                )
            }
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.Lock,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.profile_tpdb_token),
            subtitle = if (settings.tpdbApiToken.isBlank()) {
                stringResource(R.string.profile_tpdb_token_empty)
            } else {
                maskTpdbToken(settings.tpdbApiToken)
            },
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onShowTpdbTokenDialog
        )
    }
}

@Composable
internal fun AboutSettingsSection(
    state: ProfileSettingsSectionState,
    actions: ProfileSettingsSectionActions
) {
    SettingsSection(
        title = stringResource(R.string.profile_group_about),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        // 免责声明在前，版本在后
        SettingsItem(
            icon = AppIcons.DescriptionOutline,
            iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
            title = stringResource(R.string.about_disclaimer),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onShowAboutDialog
        )
        SettingsItem(
            icon = AppIcons.Info,
            iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
            title = stringResource(R.string.profile_about_version),
            trailing = {
                Text(
                    text = "v${state.versionName}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = actions.onShowAboutSheet
        )
    }
}
