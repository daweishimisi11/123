package com.av123.video.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.prefs.TabAnimationMode
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.LauncherIconStyle

/** 外观与交互分类列表项：按「显示与外观 / 底部导航 / 交互与图标」分组 */
internal fun LazyListScope.appearanceSettingsItems(
    settings: AppSettings,
    dynamicColorSupported: Boolean,
    launcherIconStyle: LauncherIconStyle,
    iconBg: Color,
    iconTint: Color,
    onSelectVideoLayout: (VideoLayout) -> Unit,
    onSelectLiquidGlassMode: (LiquidGlassMode) -> Unit,
    onSelectTabAnimationMode: (TabAnimationMode) -> Unit,
    onOpenDarkModeSheet: () -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetFloatingNavBar: (Boolean) -> Unit,
    onOpenBottomBarConfigSheet: () -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onOpenLauncherIconSheet: () -> Unit
) {
    item {
        LiquidGlassPreviewCard(
            glassMode = settings.liquidGlassMode,
            animationMode = settings.tabAnimationMode,
            onSelectGlassMode = onSelectLiquidGlassMode,
            onSelectTabAnimationMode = onSelectTabAnimationMode
        )
    }
    item {
        VideoLayoutPickerCard(
            current = settings.videoLayout,
            onSelect = onSelectVideoLayout
        )
    }
    item {
        SettingsSection(title = stringResource(R.string.settings_section_display)) {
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
        }
    }
    item {
        val barConfig = settings.bottomBarConfig.normalize()
        val middleLabels = barConfig.middleItems.map { bottomBarMiddleLabel(it) }
        val homeLabel = stringResource(R.string.tab_home)
        val profileLabel = stringResource(R.string.tab_profile)
        val slotsSummary = (listOf(homeLabel) + middleLabels + listOf(profileLabel))
            .joinToString(" · ")
        SettingsSection(title = stringResource(R.string.settings_section_navigation)) {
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
                icon = AppIcons.SwapHoriz,
                iconContainerColor = iconBg,
                iconTint = iconTint,
                title = stringResource(R.string.settings_bottom_bar_title),
                subtitle = stringResource(
                    R.string.settings_bottom_bar_summary,
                    barConfig.tabCount,
                    slotsSummary
                ),
                trailing = {
                    ValueChevronTrailing(
                        stringResource(
                            if (barConfig.tabCount == 4) R.string.settings_bottom_bar_4_tabs
                            else R.string.settings_bottom_bar_3_tabs
                        )
                    )
                },
                onClick = onOpenBottomBarConfigSheet
            )
        }
    }
    item {
        SettingsSection(title = stringResource(R.string.settings_section_interaction)) {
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
