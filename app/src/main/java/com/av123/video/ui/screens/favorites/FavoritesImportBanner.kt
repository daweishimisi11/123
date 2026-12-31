package com.av123.video.ui.screens.favorites

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.importing.FavoriteImportItem
import com.av123.video.data.importing.FavoriteImportTask
import com.av123.video.data.importing.ImportItemStatus
import com.av123.video.data.importing.ImportTaskStatus
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.CopyActionButton
import com.av123.video.ui.components.CopyButtonVariant
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.components.copyTextToClipboard
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 收藏页顶部导入进度卡片：
 * - 运行中：显示进度条、当前编号、退避提示与暂停/详情；
 * - 已暂停（含杀进程重启恢复）：显示断点进度、暂停原因与继续/详情/取消；
 * - 已完成：显示汇总统计与重试失败项/复制未找到/详情/关闭。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FavoritesImportBanner(
    task: FavoriteImportTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetryFailed: () -> Unit,
    onCopyNotFound: (List<String>) -> Unit,
    onOpenDetails: () -> Unit,
    onDismiss: () -> Unit,
    onRequestCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    val scheme = MaterialTheme.colorScheme
    val accentColor = when (task.status) {
        ImportTaskStatus.RUNNING -> if (task.backoffActive) scheme.tertiary else scheme.primary
        ImportTaskStatus.PAUSED -> scheme.tertiary
        ImportTaskStatus.COMPLETED -> if (task.failedCount > 0) scheme.error else scheme.primary
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.Large)
            .background(appCardContainerColor())
            .border(
                width = 1.dp,
                color = accentColor.copy(alpha = 0.28f),
                shape = AppShapes.Large
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = when (task.status) {
                    ImportTaskStatus.RUNNING -> AppIcons.PlaylistPlay
                    ImportTaskStatus.PAUSED -> AppIcons.Pause
                    ImportTaskStatus.COMPLETED -> if (task.failedCount > 0) AppIcons.ErrorOutline else AppIcons.Check
                },
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = when (task.status) {
                    ImportTaskStatus.RUNNING -> if (task.backoffActive) {
                        stringResource(
                            R.string.favorite_import_banner_running_backoff,
                            task.processedCount,
                            task.totalCount
                        )
                    } else {
                        stringResource(
                            R.string.favorite_import_banner_running,
                            task.groupName,
                            task.processedCount,
                            task.totalCount
                        )
                    }
                    ImportTaskStatus.PAUSED -> stringResource(
                        R.string.favorite_import_banner_paused,
                        task.processedCount,
                        task.totalCount
                    )
                    ImportTaskStatus.COMPLETED -> stringResource(
                        R.string.favorite_import_banner_completed,
                        task.groupName
                    )
                },
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        if (task.status != ImportTaskStatus.COMPLETED) {
            LinearProgressIndicator(
                progress = { task.progressFraction },
                color = accentColor,
                trackColor = accentColor.copy(alpha = 0.16f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
            )
        }

        if (task.isRunning && task.currentCode.isNotBlank()) {
            Text(
                text = stringResource(R.string.favorite_import_current_code, task.currentCode),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else if (task.isPaused && task.pauseReason.isNotBlank()) {
            Text(
                text = task.pauseReason,
                style = MaterialTheme.typography.bodySmall,
                color = accentColor
            )
        }

        Text(
            text = stringResource(
                R.string.favorite_import_summary_counts,
                task.importedCount,
                task.replacedCount,
                task.skippedCount,
                task.notFoundCount,
                task.failedCount
            ),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            when (task.status) {
                ImportTaskStatus.RUNNING -> {
                    TextButton(
                        onClick = {
                            haptics.tick()
                            onPause()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Text(stringResource(R.string.favorite_import_pause))
                    }
                    TextButton(
                        onClick = {
                            haptics.tick()
                            onRequestCancel()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Text(
                            stringResource(R.string.favorite_import_cancel),
                            color = scheme.error
                        )
                    }
                }
                ImportTaskStatus.PAUSED -> {
                    if (task.canResume) {
                        TextButton(
                            onClick = {
                                haptics.confirm()
                                onResume()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 32.dp)
                        ) {
                            Text(stringResource(R.string.favorite_import_resume))
                        }
                    }
                    if (task.canRetryFailed) {
                        TextButton(
                            onClick = {
                                haptics.confirm()
                                onRetryFailed()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 32.dp)
                        ) {
                            Text(stringResource(R.string.favorite_import_retry_failed, task.failedCount))
                        }
                    }
                    TextButton(
                        onClick = {
                            haptics.tick()
                            onRequestCancel()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Text(
                            stringResource(R.string.favorite_import_cancel),
                            color = scheme.error
                        )
                    }
                }
                ImportTaskStatus.COMPLETED -> {
                    if (task.canRetryFailed) {
                        TextButton(
                            onClick = {
                                haptics.confirm()
                                onRetryFailed()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 32.dp)
                        ) {
                            Text(stringResource(R.string.favorite_import_retry_failed, task.failedCount))
                        }
                    }
                    if (task.notFoundCount > 0) {
                        CopyActionButton(
                            label = stringResource(R.string.favorite_import_copy_not_found),
                            copiedLabel = stringResource(R.string.player_url_copied),
                            onCopy = { onCopyNotFound(task.notFoundCodes) },
                            variant = CopyButtonVariant.Text,
                            resetKey = task.notFoundCodes,
                            iconSize = 15.dp,
                            iconSpacing = 4.dp,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 32.dp)
                        )
                    }
                    TextButton(
                        onClick = {
                            haptics.tick()
                            onDismiss()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Text(stringResource(R.string.favorite_import_close))
                    }
                }
            }
            TextButton(
                onClick = {
                    haptics.tick()
                    onOpenDetails()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.heightIn(min = 32.dp)
            ) {
                Text(stringResource(R.string.favorite_import_details))
            }
        }
    }
}

/** 导入分项明细抽屉（全部 / 问题项过滤） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteImportDetailSheet(
    task: FavoriteImportTask,
    onRetryFailed: () -> Unit,
    onCopyNotFound: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = rememberAppHaptics()
    var showOnlyIssues by remember { mutableStateOf(false) }
    val filteredItems = remember(task.items, showOnlyIssues) {
        if (showOnlyIssues) {
            task.items.filter {
                it.status == ImportItemStatus.NOT_FOUND || it.status == ImportItemStatus.FAILED
            }
        } else {
            task.items
        }
    }

    AppModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.favorite_import_detail_title),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    shadow = appOverlayTextShadow()
                )
            )
            Text(
                text = stringResource(
                    R.string.favorite_import_summary_counts,
                    task.importedCount,
                    task.replacedCount,
                    task.skippedCount,
                    task.notFoundCount,
                    task.failedCount
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilterChip(
                    selected = !showOnlyIssues,
                    onClick = { showOnlyIssues = false },
                    label = { Text(stringResource(R.string.favorite_import_filter_all)) }
                )
                FilterChip(
                    selected = showOnlyIssues,
                    onClick = { showOnlyIssues = true },
                    label = { Text(stringResource(R.string.favorite_import_filter_issues)) }
                )
                Spacer(Modifier.weight(1f))
                if (task.notFoundCount > 0) {
                    CopyActionButton(
                        label = stringResource(R.string.favorite_import_copy_not_found),
                        copiedLabel = stringResource(R.string.player_url_copied),
                        onCopy = { onCopyNotFound(task.notFoundCodes) },
                        variant = CopyButtonVariant.Text,
                        resetKey = task.notFoundCodes,
                        iconSize = 15.dp,
                        iconSpacing = 4.dp,
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    )
                }
                if (task.canRetryFailed) {
                    TextButton(
                        onClick = {
                            haptics.confirm()
                            onRetryFailed()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(stringResource(R.string.favorite_import_retry_failed, task.failedCount))
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredItems, key = { it.normalizedCode }) { item ->
                    ImportDetailRow(item)
                }
            }
        }
    }
}

@Composable
private fun ImportDetailRow(item: FavoriteImportItem) {
    val scheme = MaterialTheme.colorScheme
    val (statusText, statusColor) = when (item.status) {
        ImportItemStatus.PENDING -> stringResource(R.string.favorite_import_status_pending) to scheme.onSurfaceVariant
        ImportItemStatus.IMPORTED -> stringResource(R.string.favorite_import_status_imported) to scheme.primary
        ImportItemStatus.REPLACED -> stringResource(R.string.favorite_import_status_replaced) to scheme.primary
        ImportItemStatus.SKIPPED -> stringResource(R.string.favorite_import_status_skipped) to scheme.onSurfaceVariant
        ImportItemStatus.NOT_FOUND -> stringResource(R.string.favorite_import_status_not_found) to scheme.tertiary
        ImportItemStatus.FAILED -> stringResource(R.string.favorite_import_status_failed) to scheme.error
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Small)
            .background(scheme.surfaceVariant.copy(alpha = 0.42f))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.normalizedCode,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val sub = when {
                item.errorMessage.isNotBlank() -> item.errorMessage
                item.matchedSource != null -> stringResource(sourceLabelRes(item.matchedSource))
                else -> ""
            }
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.status == ImportItemStatus.FAILED) scheme.error else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(statusColor.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = statusColor
            )
        }
    }
}

internal fun copyCodesToClipboard(context: Context, codes: List<String>) {
    copyTextToClipboard(context, codes.joinToString("\n"), "codes")
}
