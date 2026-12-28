package com.av123.video.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import com.av123.video.data.workspace.DEFAULT_WORKSPACE_ID
import com.av123.video.data.workspace.workspaceBackupFileName
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** 数据与备份（当前空间专属）：导出数据、导入数据，文件名使用 workspace 前缀 */
@Composable
internal fun DataBackupSettingsContent(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()

    var showImportConfirm by remember { mutableStateOf(false) }
    val iconColors = settingsItemIconColors()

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

    SettingsPageColumn(modifier = modifier) {
        SettingsSection {
            SettingsItem(
                icon = AppIcons.FileUpload,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_export_data),
                subtitle = stringResource(R.string.profile_export_data_desc),
                trailing = { SettingsChevron() },
                onClick = {
                    exportLauncher.launch(workspaceBackupFileName(DEFAULT_WORKSPACE_ID, LocalDate.now()))
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.FileDownload,
                iconContainerColor = iconColors.first,
                iconTint = iconColors.second,
                title = stringResource(R.string.profile_import_data),
                subtitle = stringResource(R.string.profile_import_data_desc),
                trailing = { SettingsChevron() },
                onClick = { showImportConfirm = true }
            )
        }
        Text(
            text = stringResource(R.string.profile_backup_scope_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }

    if (showImportConfirm) {
        ImportConfirmDialog(
            onConfirm = {
                showImportConfirm = false
                importLauncher.launch(arrayOf("application/json"))
            },
            onDismiss = { showImportConfirm = false }
        )
    }
}
