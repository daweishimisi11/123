package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import kotlinx.coroutines.launch

/** 高级与接口设置子页（当前空间专属）：TPDB 补全开关与 Token 配置 */
@Composable
fun AdvancedSettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val resources = LocalResources.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var showTpdbTokenDialog by remember { mutableStateOf(false) }

    SettingsPageScaffold(
        title = stringResource(R.string.settings_category_advanced),
        onBack = onBack,
        snackbarHostState = snackbarHostState
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = settingsPageContentPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                SettingsSection(title = stringResource(R.string.settings_section_interface)) {
                    SettingsItem(
                        icon = AppIcons.Public,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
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
                        onClick = { showTpdbTokenDialog = true }
                    )
                }
            }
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
