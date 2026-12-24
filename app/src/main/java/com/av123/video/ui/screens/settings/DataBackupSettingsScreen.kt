package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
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
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.repository.BackupImportResult
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** 数据与备份设置子页（当前空间专属）：导出数据、导入数据 */
@Composable
fun DataBackupSettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var showImportConfirm by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val exported = runCatching {
                val json = container.backupRepository.exportJson()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray())
                    } ?: error("无法写入文件")
                }
            }.isSuccess
            snackbarHostState.showAppSnackbar(
                message = resources.getString(
                    if (exported) R.string.profile_export_success else R.string.profile_export_failed
                ),
                tone = if (exported) SnackbarTone.Success else SnackbarTone.Error
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText()
                    } ?: error("无法读取文件")
                }
                container.backupRepository.importJson(text)
            }.getOrElse { BackupImportResult.Failure(it.message ?: "读取失败") }
            when (result) {
                is BackupImportResult.Success -> snackbarHostState.showAppSnackbar(
                    message = resources.getString(R.string.profile_import_success),
                    tone = SnackbarTone.Success,
                    duration = SnackbarDuration.Long
                )
                is BackupImportResult.Failure -> snackbarHostState.showAppSnackbar(
                    message = resources.getString(R.string.profile_import_failed, result.message),
                    tone = SnackbarTone.Error,
                    duration = SnackbarDuration.Long
                )
            }
        }
    }

    SettingsPageScaffold(
        title = stringResource(R.string.settings_category_data_backup),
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
                SettingsSection(title = stringResource(R.string.settings_section_backup)) {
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
                        onClick = { exportLauncher.launch("123-backup-${LocalDate.now()}.json") }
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
                        onClick = { showImportConfirm = true }
                    )
                }
            }
        }
    }

    if (showImportConfirm) {
        ImportConfirmDialog(
            onDismiss = { showImportConfirm = false },
            onConfirm = {
                showImportConfirm = false
                importLauncher.launch(arrayOf("application/json"))
            }
        )
    }
}
