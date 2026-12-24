package com.av123.video.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.LauncherIconStyle

/** 外观与交互分类列表项（纯机械拆分自 SettingsCategoryScreen） */
internal fun LazyListScope.appearanceSettingsItems(
    settings: AppSettings,
    dynamicColorSupported: Boolean,
    launcherIconStyle: LauncherIconStyle,
    iconBg: Color,
    iconTint: Color,
    onSelectVideoLayout: (VideoLayout) -> Unit,
    onOpenDarkModeSheet: () -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetFloatingNavBar: (Boolean) -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onOpenLauncherIconSheet: () -> Unit
) {
    item {
        VideoLayoutPickerCard(
            current = settings.videoLayout,
            onSelect = onSelectVideoLayout
        )
    }
    item {
        SettingsSection(title = stringResource(R.string.settings_group_global)) {
            SettingsItem(
                icon = AppIcons.DarkMode,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_dark_mode),
                trailing = {
                    ValueChevronTrailing(darkModeLabel(settings.darkMode))
                },
                onClick = onOpenDarkModeSheet
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Palette,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_dynamic_color),
                subtitle = if (dynamicColorSupported) {
                    stringResource(R.string.profile_dynamic_color_desc)
                } else {
                    stringResource(R.string.profile_dynamic_color_unsupported)
                },
                trailing = {
                    HapticSwitch(
                        checked = settings.dynamicColor && dynamicColorSupported,
                        enabled = dynamicColorSupported,
                        onCheckedChange = onSetDynamicColor
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.ViewAgenda,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_floating_nav),
                subtitle = stringResource(R.string.profile_floating_nav_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.floatingNavBar,
                        onCheckedChange = onSetFloatingNavBar
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.PhoneAndroid,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_haptics_title),
                subtitle = stringResource(R.string.profile_haptics_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.hapticsEnabled,
                        forceFeedback = true,
                        onCheckedChange = onSetHapticsEnabled
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.ImageOutline,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.profile_launcher_icon),
                trailing = {
                    ValueChevronTrailing(stringResource(launcherIconStyle.labelRes))
                },
                onClick = onOpenLauncherIconSheet
            )
        }
    }
}
