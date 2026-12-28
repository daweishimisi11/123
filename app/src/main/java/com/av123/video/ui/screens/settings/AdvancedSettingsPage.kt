package com.av123.video.ui.screens.settings

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import kotlinx.coroutines.launch

/** 高级与接口（空间专属）：TPDB 补全开关 + TPDB Token */
@Composable
internal fun AdvancedSettingsContent(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState
) {
    val resources = LocalResources.current
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings

    var showTpdbTokenDialog by remember { mutableStateOf(false) }
    val iconColors = settingsItemIconColors()

    SettingsPageColumn(modifier = modifier) {
        SettingsSection {
            SettingsItem(
                icon = AppIcons.Stars,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_tpdb_enrichment),
                subtitle = stringResource(R.string.profile_tpdb_enrichment_desc),
                trailing = {
                    HapticSwitch(
                        checked = settings.tpdbEnrichmentEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                container.settingsStore.setTpdbEnrichmentEnabled(enabled)
                                if (enabled && settings.tpdbApiToken.isBlank()) {
                                    snackbarHostState.showAppSnackbar(
                                        message = resources.getString(
                                            R.string.profile_tpdb_enabled_need_token
                                        ),
                                        tone = SnackbarTone.Neutral
                                    )
                                }
                            }
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Lock,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_tpdb_token),
                subtitle = if (settings.tpdbApiToken.isBlank()) {
                    stringResource(R.string.profile_tpdb_token_empty)
                } else {
                    maskTpdbToken(settings.tpdbApiToken)
                },
                trailing = { SettingsChevron() },
                onClick = { showTpdbTokenDialog = true }
            )
        }
    }

    if (showTpdbTokenDialog) {
        TpdbTokenDialog(
            initialToken = settings.tpdbApiToken,
            onDismiss = { showTpdbTokenDialog = false },
            onSave = { newToken ->
                showTpdbTokenDialog = false
                val cleaned = newToken.trim()
                scope.launch {
                    container.settingsStore.setTpdbApiToken(cleaned)
                    snackbarHostState.showAppSnackbar(
                        message = resources.getString(
                            if (cleaned.isBlank()) R.string.profile_tpdb_token_cleared
                            else R.string.profile_tpdb_token_saved
                        ),
                        tone = SnackbarTone.Success
                    )
                }
            }
        )
    }
}
