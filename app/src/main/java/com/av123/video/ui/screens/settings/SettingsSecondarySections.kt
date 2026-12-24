package com.av123.video.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.data.prefs.AppSettings
import com.av123.video.ui.icons.AppIcons

/** 隐私与安全 / 数据与备份 / 高级与接口 / 关于 分类列表项（均归属全局） */
internal fun LazyListScope.securitySettingsItems(
    settings: AppSettings,
    iconBg: Color,
    iconTint: Color,
    onToggleAppLock: (Boolean) -> Unit,
    onOpenLockTimeoutSheet: () -> Unit,
    onSetSecureScreenEnabled: (Boolean) -> Unit,
    onSetFlipToExitEnabled: (Boolean) -> Unit
) {
    item {
        SettingsSection(title = stringResource(R.string.settings_section_app_lock)) {
            SettingsItem(
                icon = AppIcons.Lock,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_app_lock),
                subtitle = stringResource(R.string.profile_app_lock_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.appLockEnabled,
                        onCheckedChange = onToggleAppLock
                    )
                }
            )
            if (settings.appLockEnabled) {
                SettingsDivider()
                SettingsItem(
                    icon = AppIcons.Timer,
                    iconContainerColor = iconBg,
                    iconTint = iconTint,
                    title = stringResource(R.string.profile_app_lock_relock),
                    subtitle = appLockTimeoutLabel(settings.appLockTimeout),
                    trailing = { ItemChevron() },
                    onClick = onOpenLockTimeoutSheet
                )
            }
        }
    }
    item {
        SettingsSection(title = stringResource(R.string.settings_section_screen_guard)) {
            SettingsItem(
                icon = AppIcons.VisibilityOff,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_secure_screen),
                subtitle = stringResource(R.string.profile_secure_screen_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.secureScreenEnabled,
                        onCheckedChange = onSetSecureScreenEnabled
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.PhoneAndroid,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_flip_to_exit),
                subtitle = stringResource(R.string.profile_flip_to_exit_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.flipToExitEnabled,
                        onCheckedChange = onSetFlipToExitEnabled
                    )
                }
            )
        }
    }
}

internal fun LazyListScope.backupSettingsItems(
    iconBg: Color,
    iconTint: Color,
    onExportData: () -> Unit,
    onImportData: () -> Unit
) {
    item {
        SettingsSection(title = stringResource(R.string.settings_section_backup)) {
            SettingsItem(
                icon = AppIcons.FileUpload,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_export_data),
                subtitle = stringResource(R.string.settings_export_all_spaces_desc),
                trailing = { ItemChevron() },
                onClick = onExportData
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.FileDownload,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_import_data),
                subtitle = stringResource(R.string.settings_import_all_spaces_desc),
                trailing = { ItemChevron() },
                onClick = onImportData
            )
        }
    }
}

internal fun LazyListScope.advancedSettingsItems(
    settings: AppSettings,
    iconBg: Color,
    iconTint: Color,
    onToggleTpdbEnrichment: (Boolean) -> Unit,
    onOpenTpdbTokenDialog: () -> Unit
) {
    item {
        SettingsSection(title = stringResource(R.string.settings_section_interface)) {
            SettingsItem(
                icon = AppIcons.Public,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_tpdb_enrichment),
                subtitle = stringResource(R.string.settings_tpdb_global_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.tpdbEnrichmentEnabled,
                        onCheckedChange = onToggleTpdbEnrichment
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Lock,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_tpdb_token),
                subtitle = if (settings.tpdbApiToken.isBlank()) {
                    stringResource(R.string.profile_tpdb_token_empty)
                } else {
                    maskTpdbToken(settings.tpdbApiToken)
                },
                trailing = { ItemChevron() },
                onClick = onOpenTpdbTokenDialog
            )
        }
    }
}

internal fun LazyListScope.aboutSettingsItems(
    versionName: String,
    iconBg: Color,
    neutralTint: Color,
    onOpenDisclaimer: () -> Unit,
    onOpenAboutSheet: () -> Unit
) {
    item {
        SettingsSection(title = stringResource(R.string.settings_section_about)) {
            SettingsItem(
                icon = AppIcons.DescriptionOutline,
                iconContainerColor = iconBg,
                iconTint = neutralTint,
                title = stringResource(R.string.about_disclaimer),
                trailing = { ItemChevron() },
                onClick = onOpenDisclaimer
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Info,
                iconContainerColor = iconBg,
                iconTint = neutralTint,
                title = stringResource(R.string.profile_about_version),
                trailing = {
                    Text(
                        text = "v$versionName",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                onClick = onOpenAboutSheet
            )
        }
    }
}
