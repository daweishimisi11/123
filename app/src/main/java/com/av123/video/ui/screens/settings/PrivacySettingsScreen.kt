package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.ui.lock.AppLockToggleAction
import com.av123.video.ui.lock.authenticateAppLock
import com.av123.video.ui.lock.canAuthenticateAppLock
import com.av123.video.ui.lock.resolveAppLockToggleAction
import com.av123.video.ui.util.findActivity
import kotlinx.coroutines.launch

/** 隐私与安全设置子页：应用锁、重锁时长、防截屏、翻转退出 */
@Composable
fun PrivacySettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings
    val scope = rememberCoroutineScope()
    var showLockTimeoutSheet by remember { mutableStateOf(false) }
    var showLockUnavailableDialog by remember { mutableStateOf(false) }

    SettingsPageScaffold(
        title = stringResource(R.string.settings_category_privacy),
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
                SettingsSection(title = stringResource(R.string.settings_section_app_lock)) {
                    SettingsItem(
                        icon = AppIcons.Lock,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_app_lock),
                        subtitle = stringResource(R.string.profile_app_lock_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.appLockEnabled,
                                onCheckedChange = { enabled ->
                                    val activity = context.findActivity() as? FragmentActivity
                                    val canAuth =
                                        activity != null && canAuthenticateAppLock(activity)
                                    when (resolveAppLockToggleAction(enabled, canAuth)) {
                                        AppLockToggleAction.SHOW_UNAVAILABLE ->
                                            showLockUnavailableDialog = true

                                        AppLockToggleAction.DISABLE_DIRECT -> scope.launch {
                                            container.settingsStore.setAppLockEnabled(false)
                                        }

                                        AppLockToggleAction.REQUIRE_AUTH -> authenticateAppLock(
                                            activity = activity!!,
                                            title = resources.getString(
                                                R.string.app_lock_prompt_title
                                            ),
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
                            onClick = { showLockTimeoutSheet = true }
                        )
                    }
                }
            }

            item {
                SettingsSection(title = stringResource(R.string.settings_section_screen_guard)) {
                    SettingsItem(
                        icon = AppIcons.VisibilityOff,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_secure_screen),
                        subtitle = stringResource(R.string.profile_secure_screen_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.secureScreenEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setSecureScreenEnabled(enabled)
                                    }
                                }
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
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setFlipToExitEnabled(enabled)
                                    }
                                }
                            )
                        }
                    )
                }
            }
        }
    }

    if (showLockTimeoutSheet) {
        AppLockTimeoutSheet(
            current = settings.appLockTimeout,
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
