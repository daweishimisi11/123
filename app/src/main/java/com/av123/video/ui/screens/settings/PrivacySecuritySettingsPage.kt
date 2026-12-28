package com.av123.video.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.lock.AppLockToggleAction
import com.av123.video.ui.lock.authenticateAppLock
import com.av123.video.ui.lock.canAuthenticateAppLock
import com.av123.video.ui.lock.resolveAppLockToggleAction
import com.av123.video.ui.util.findActivity
import kotlinx.coroutines.launch

/** 隐私与安全：应用锁（含凭据验证流程）+ 重锁时长（仅开启时显示）+ 防截屏/防录屏 + 翻转退出 */
@Composable
internal fun PrivacySecuritySettingsContent(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val settings by container.appSettingsState.collectAsStateWithLifecycle()
    val prefs = settings.settings

    var showLockUnavailableDialog by remember { mutableStateOf(false) }
    var showLockTimeoutSheet by remember { mutableStateOf(false) }
    val iconColors = settingsItemIconColors()

    SettingsPageColumn(modifier = modifier) {
        SettingsSection {
            SettingsItem(
                icon = AppIcons.Lock,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_app_lock),
                subtitle = stringResource(R.string.profile_app_lock_desc),
                trailing = {
                    HapticSwitch(
                        checked = prefs.appLockEnabled,
                        onCheckedChange = { enabled ->
                            val activity = context.findActivity() as? FragmentActivity
                            val canAuth = activity != null && canAuthenticateAppLock(activity)
                            when (resolveAppLockToggleAction(enabled, canAuth)) {
                                AppLockToggleAction.SHOW_UNAVAILABLE ->
                                    showLockUnavailableDialog = true

                                AppLockToggleAction.DISABLE_DIRECT -> scope.launch {
                                    container.settingsStore.setAppLockEnabled(false)
                                }

                                AppLockToggleAction.REQUIRE_AUTH -> authenticateAppLock(
                                    activity = activity!!,
                                    title = resources.getString(R.string.app_lock_prompt_title),
                                    subtitle = resources.getString(
                                        if (enabled) R.string.profile_app_lock
                                        else R.string.profile_app_lock_disable_verify
                                    ),
                                    onSuccess = {
                                        scope.launch {
                                            container.settingsStore.setAppLockEnabled(enabled)
                                        }
                                    },
                                    // 取消/失败：开关保持原状态（不乐观更新）
                                    onError = { _, _ -> }
                                )
                            }
                        }
                    )
                }
            )
            if (prefs.appLockEnabled) {
                SettingsDivider()
                SettingsItem(
                    icon = AppIcons.Timer,
                    iconContainerColor = iconColors.first,
                    iconTint = iconColors.second,
                    title = stringResource(R.string.profile_app_lock_relock),
                    subtitle = appLockTimeoutLabel(prefs.appLockTimeout),
                    trailing = { SettingsChevron() },
                    onClick = { showLockTimeoutSheet = true }
                )
            }
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.VisibilityOff,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_secure_screen),
                subtitle = stringResource(R.string.profile_secure_screen_desc),
                trailing = {
                    HapticSwitch(
                        checked = prefs.secureScreenEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsStore.setSecureScreenEnabled(enabled) }
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.PhoneAndroid,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_flip_to_exit),
                subtitle = stringResource(R.string.profile_flip_to_exit_desc),
                trailing = {
                    HapticSwitch(
                        checked = prefs.flipToExitEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsStore.setFlipToExitEnabled(enabled) }
                        }
                    )
                }
            )
        }
    }

    if (showLockTimeoutSheet) {
        AppLockTimeoutSheet(
            current = prefs.appLockTimeout,
            onDismiss = { showLockTimeoutSheet = false },
            onSelect = { timeout ->
                scope.launch { container.settingsStore.setAppLockTimeout(timeout) }
                showLockTimeoutSheet = false
            }
        )
    }

    if (showLockUnavailableDialog) {
        LockUnavailableDialog(onDismiss = { showLockUnavailableDialog = false })
    }
}
