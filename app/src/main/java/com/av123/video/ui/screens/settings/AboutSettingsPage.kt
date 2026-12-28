package com.av123.video.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.about.AboutSheet
import com.av123.video.ui.util.appVersionName

/** 关于：免责声明 + 版本信息（点击版本信息打开既有版本与更新日志弹层） */
@Composable
internal fun AboutSettingsContent(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val versionName = remember(context) { context.appVersionName() }
    var showDisclaimerDialog by remember { mutableStateOf(false) }
    var showAboutSheet by remember { mutableStateOf(false) }
    val iconColors = settingsItemIconColors()

    SettingsPageColumn(modifier = modifier) {
        SettingsSection {
            SettingsItem(
                icon = AppIcons.Info,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.about_disclaimer),
                trailing = { SettingsChevron() },
                onClick = { showDisclaimerDialog = true }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.DeviceHub,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_about_version_info),
                trailing = { SettingsValueTrailing("v$versionName") },
                onClick = { showAboutSheet = true }
            )
        }
    }

    if (showDisclaimerDialog) {
        DisclaimerDialog(onDismiss = { showDisclaimerDialog = false })
    }

    if (showAboutSheet) {
        AboutSheet(onDismiss = { showAboutSheet = false })
    }
}
