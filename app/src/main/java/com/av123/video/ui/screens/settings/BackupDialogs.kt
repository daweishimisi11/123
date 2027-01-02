package com.av123.video.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.repository.BackupCounts
import com.av123.video.data.repository.BackupSelection
import com.av123.video.data.repository.formatBackupSize
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AsyncActionButton
import com.av123.video.ui.components.AsyncActionState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class BackupSummaryMode {
    EXPORT,
    IMPORT
}

internal enum class BackupSelectionMode {
    EXPORT,
    IMPORT
}

internal data class BackupSummaryRow(
    val label: String,
    val value: String,
    val muted: Boolean = false
)

internal data class BackupSummaryLabels(
    val fileSize: String,
    val history: String,
    val favorites: String,
    val favoriteGroups: String,
    val followedActresses: String,
    val followedGroups: String,
    val searchKeywords: String,
    val watchDays: String,
    val actressOverrides: String,
    val manualMappings: String,
    val localAvatars: String,
    val settings: String,
    val secrets: String,
    val included: String,
    val excluded: String,
    val skipped: String,
    val formatIncludedWithCount: (Int) -> String,
    val formatItems: (Int) -> String,
    val formatPeople: (Int) -> String,
    val formatDays: (Int) -> String,
    val formatImages: (Int) -> String,
    val formatGroups: (Int) -> String,
    val formatGroupsWithItems: (Int, Int) -> String
)

internal fun buildBackupSummaryRows(
    counts: BackupCounts,
    fileSizeBytes: Long,
    labels: BackupSummaryLabels,
    selection: BackupSelection? = null
): List<BackupSummaryRow> {
    fun formatGroupValue(groupCount: Int, itemCount: Int): String =
        if (itemCount > 0) labels.formatGroupsWithItems(groupCount, itemCount)
        else labels.formatGroups(groupCount)

    fun dataRow(label: String, selected: Boolean, value: String): BackupSummaryRow =
        if (selected) BackupSummaryRow(label, value)
        else BackupSummaryRow(label, labels.skipped, muted = true)

    val settingsRow = when {
        selection != null && !selection.appSettings ->
            BackupSummaryRow(labels.settings, labels.skipped, muted = true)
        counts.includesSettings && counts.settingsFieldCount > 0 ->
            BackupSummaryRow(labels.settings, labels.formatIncludedWithCount(counts.settingsFieldCount))
        counts.includesSettings ->
            BackupSummaryRow(labels.settings, labels.included)
        else ->
            BackupSummaryRow(labels.settings, labels.excluded, muted = true)
    }

    val secretsRow = when {
        selection != null && !selection.secrets ->
            BackupSummaryRow(labels.secrets, labels.skipped, muted = true)
        counts.includesSecrets ->
            BackupSummaryRow(labels.secrets, labels.included)
        else ->
            BackupSummaryRow(labels.secrets, labels.excluded, muted = true)
    }

    return listOf(
        BackupSummaryRow(labels.fileSize, formatBackupSize(fileSizeBytes)),
        dataRow(labels.history, selection?.history ?: true, labels.formatItems(counts.history)),
        dataRow(labels.favorites, selection?.favorites ?: true, labels.formatItems(counts.favorites)),
        dataRow(
            labels.favoriteGroups,
            selection?.favorites ?: true,
            formatGroupValue(counts.favoriteGroups, counts.favoriteGroupItems)
        ),
        dataRow(
            labels.followedActresses,
            selection?.followedActresses ?: true,
            labels.formatPeople(counts.followedActresses)
        ),
        dataRow(
            labels.followedGroups,
            selection?.followedActresses ?: true,
            formatGroupValue(counts.followedActressGroups, counts.followedActressGroupItems)
        ),
        dataRow(
            labels.searchKeywords,
            selection?.searchKeywords ?: true,
            labels.formatItems(counts.searchKeywords)
        ),
        dataRow(
            labels.watchDays,
            selection?.watchDaily ?: true,
            labels.formatDays(counts.watchDays)
        ),
        dataRow(
            labels.actressOverrides,
            selection?.actressOverrides ?: true,
            labels.formatItems(counts.actressOverrides)
        ),
        dataRow(
            labels.manualMappings,
            selection?.manualActressMappings ?: true,
            labels.formatItems(counts.manualActressMappings)
        ),
        dataRow(
            labels.localAvatars,
            selection?.effectiveLocalAvatars ?: true,
            labels.formatImages(counts.localAvatars)
        ),
        settingsRow,
        secretsRow
    )
}

internal fun formatBackupTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault())
    return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(formatter)
}

@Composable
internal fun BackupSelectionDialog(
    mode: BackupSelectionMode,
    counts: BackupCounts,
    fileSizeBytes: Long? = null,
    exportedAt: Long = 0L,
    bundleNote: String? = null,
    confirmState: AsyncActionState = AsyncActionState.Idle,
    onDismiss: () -> Unit,
    onConfirm: (BackupSelection) -> Unit
) {
    val resources = LocalResources.current
    val initial = remember(mode, counts) {
        if (mode == BackupSelectionMode.EXPORT) {
            BackupSelection.defaultForExport(counts)
        } else {
            BackupSelection.allForImport(counts)
        }
    }
    var selection by remember(mode, counts) { mutableStateOf(initial) }

    val hasFavorites = counts.favorites > 0 || counts.favoriteGroups > 0 || counts.favoriteGroupItems > 0
    val hasFollowed = counts.followedActresses > 0 ||
        counts.followedActressGroups > 0 ||
        counts.followedActressGroupItems > 0

    val allAvailable = remember(counts) { BackupSelection.allForImport(counts) }
    val subtitle = remember(mode, fileSizeBytes, exportedAt, resources) {
        if (mode == BackupSelectionMode.EXPORT) {
            resources.getString(R.string.backup_export_select_hint)
        } else {
            val sizeText = formatBackupSize(fileSizeBytes ?: 0L)
            val timeText = formatBackupTimestamp(exportedAt)
            if (timeText.isNotBlank()) {
                resources.getString(R.string.backup_import_preview_meta_with_time, sizeText, timeText)
            } else {
                resources.getString(R.string.backup_import_preview_meta, sizeText)
            }
        }
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (mode == BackupSelectionMode.EXPORT) R.string.backup_export_select_title
                    else R.string.backup_import_select_title
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!bundleNote.isNullOrBlank()) {
                    Text(
                        text = bundleNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { selection = allAvailable },
                        enabled = allAvailable.hasAnySelected()
                    ) {
                        Text(stringResource(R.string.backup_select_all))
                    }
                    TextButton(
                        onClick = {
                            selection = BackupSelection(
                                history = false,
                                favorites = false,
                                followedActresses = false,
                                searchKeywords = false,
                                watchDaily = false,
                                actressOverrides = false,
                                localAvatars = false,
                                manualActressMappings = false,
                                appSettings = false,
                                secrets = false
                            )
                        }
                    ) {
                        Text(stringResource(R.string.backup_select_none))
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_history),
                    countText = stringResource(R.string.backup_summary_unit_items, counts.history),
                    checked = selection.history,
                    enabled = counts.history > 0,
                    onCheckedChange = { selection = selection.copy(history = it) }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_cat_favorites_and_groups),
                    countText = if (counts.favoriteGroups > 0) {
                        stringResource(
                            R.string.backup_select_count_with_groups,
                            counts.favorites,
                            counts.favoriteGroups
                        )
                    } else {
                        stringResource(R.string.backup_summary_unit_items, counts.favorites)
                    },
                    checked = selection.favorites,
                    enabled = hasFavorites,
                    onCheckedChange = { selection = selection.copy(favorites = it) }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_cat_followed_and_groups),
                    countText = if (counts.followedActressGroups > 0) {
                        stringResource(
                            R.string.backup_select_count_people_with_groups,
                            counts.followedActresses,
                            counts.followedActressGroups
                        )
                    } else {
                        stringResource(R.string.backup_summary_unit_people, counts.followedActresses)
                    },
                    checked = selection.followedActresses,
                    enabled = hasFollowed,
                    onCheckedChange = { selection = selection.copy(followedActresses = it) }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_search_keywords),
                    countText = stringResource(R.string.backup_summary_unit_items, counts.searchKeywords),
                    checked = selection.searchKeywords,
                    enabled = counts.searchKeywords > 0,
                    onCheckedChange = { selection = selection.copy(searchKeywords = it) }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_watch_days),
                    countText = stringResource(R.string.backup_summary_unit_days, counts.watchDays),
                    checked = selection.watchDaily,
                    enabled = counts.watchDays > 0,
                    onCheckedChange = { selection = selection.copy(watchDaily = it) }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_actress_overrides),
                    countText = stringResource(R.string.backup_summary_unit_items, counts.actressOverrides),
                    checked = selection.actressOverrides,
                    enabled = counts.actressOverrides > 0,
                    onCheckedChange = { checked ->
                        selection = selection.copy(
                            actressOverrides = checked,
                            localAvatars = if (checked) counts.localAvatars > 0 && selection.localAvatars else false
                        )
                    }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_local_avatars),
                    countText = stringResource(R.string.backup_summary_unit_images, counts.localAvatars),
                    checked = selection.effectiveLocalAvatars,
                    enabled = selection.actressOverrides && counts.localAvatars > 0,
                    indented = true,
                    onCheckedChange = { selection = selection.copy(localAvatars = it) }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_manual_mappings),
                    countText = stringResource(R.string.backup_summary_unit_items, counts.manualActressMappings),
                    checked = selection.manualActressMappings,
                    enabled = counts.manualActressMappings > 0,
                    onCheckedChange = { selection = selection.copy(manualActressMappings = it) }
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )

                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_settings),
                    subtitle = stringResource(R.string.backup_settings_no_secrets_hint),
                    countText = if (counts.includesSettings && counts.settingsFieldCount > 0) {
                        stringResource(R.string.backup_summary_unit_fields, counts.settingsFieldCount)
                    } else if (counts.includesSettings) {
                        stringResource(R.string.backup_summary_settings_included)
                    } else {
                        stringResource(R.string.backup_summary_settings_excluded)
                    },
                    checked = selection.appSettings,
                    enabled = counts.includesSettings,
                    onCheckedChange = { selection = selection.copy(appSettings = it) }
                )
                BackupCheckRow(
                    title = stringResource(R.string.backup_summary_secrets),
                    subtitle = when {
                        !counts.includesSecrets -> stringResource(R.string.backup_secrets_empty_hint)
                        mode == BackupSelectionMode.EXPORT -> stringResource(R.string.backup_secrets_export_warning)
                        else -> stringResource(R.string.backup_secrets_import_warning)
                    },
                    countText = if (counts.includesSecrets) {
                        stringResource(R.string.backup_summary_secrets_present)
                    } else {
                        stringResource(R.string.backup_summary_settings_excluded)
                    },
                    checked = selection.secrets,
                    enabled = counts.includesSecrets,
                    warningSubtitle = counts.includesSecrets,
                    onCheckedChange = { selection = selection.copy(secrets = it) }
                )

                if (mode == BackupSelectionMode.IMPORT) {
                    Text(
                        text = stringResource(R.string.backup_import_merge_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        },
        confirmButton = {
            val confirmLabel = stringResource(
                if (mode == BackupSelectionMode.EXPORT) R.string.backup_export_confirm_action
                else R.string.backup_import_confirm_action
            )
            AsyncActionButton(
                state = confirmState,
                idleLabel = confirmLabel,
                loadingLabel = confirmLabel,
                successLabel = stringResource(R.string.about_check_done),
                errorLabel = stringResource(R.string.common_retry),
                onClick = { onConfirm(selection) },
                enabled = selection.hasAnySelected(),
                idleIcon = null,
                height = 40.dp,
                contentPadding = ButtonDefaults.TextButtonContentPadding,
                textStyle = MaterialTheme.typography.labelLarge,
                colors = ButtonDefaults.textButtonColors(),
                elevation = null,
                errorContainerColor = MaterialTheme.colorScheme.errorContainer,
                errorContentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
private fun BackupCheckRow(
    title: String,
    countText: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    indented: Boolean = false,
    warningSubtitle: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(start = if (indented) 20.dp else 0.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
        Spacer(modifier = Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (warningSubtitle) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
        Text(
            text = countText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun BackupSummaryDialog(
    mode: BackupSummaryMode,
    counts: BackupCounts,
    fileSizeBytes: Long,
    selection: BackupSelection? = null,
    notice: String? = null,
    onDismiss: () -> Unit
) {
    val fileSizeLabel = stringResource(R.string.backup_summary_file_size)
    val historyLabel = stringResource(R.string.backup_summary_history)
    val favoritesLabel = stringResource(R.string.backup_summary_favorites)
    val favoriteGroupsLabel = stringResource(R.string.backup_summary_favorite_groups)
    val followedActressesLabel = stringResource(R.string.backup_summary_followed_actresses)
    val followedGroupsLabel = stringResource(R.string.backup_summary_followed_groups)
    val searchKeywordsLabel = stringResource(R.string.backup_summary_search_keywords)
    val watchDaysLabel = stringResource(R.string.backup_summary_watch_days)
    val actressOverridesLabel = stringResource(R.string.backup_summary_actress_overrides)
    val manualMappingsLabel = stringResource(R.string.backup_summary_manual_mappings)
    val localAvatarsLabel = stringResource(R.string.backup_summary_local_avatars)
    val settingsLabel = stringResource(R.string.backup_summary_settings)
    val secretsLabel = stringResource(R.string.backup_summary_secrets)
    val includedLabel = stringResource(R.string.backup_summary_settings_included)
    val excludedLabel = stringResource(R.string.backup_summary_settings_excluded)
    val skippedLabel = stringResource(R.string.backup_summary_skipped)
    val resources = LocalResources.current
    val rows = remember(counts, fileSizeBytes, selection, resources) {
        buildBackupSummaryRows(
            counts = counts,
            fileSizeBytes = fileSizeBytes,
            selection = selection,
            labels = BackupSummaryLabels(
                fileSize = fileSizeLabel,
                history = historyLabel,
                favorites = favoritesLabel,
                favoriteGroups = favoriteGroupsLabel,
                followedActresses = followedActressesLabel,
                followedGroups = followedGroupsLabel,
                searchKeywords = searchKeywordsLabel,
                watchDays = watchDaysLabel,
                actressOverrides = actressOverridesLabel,
                manualMappings = manualMappingsLabel,
                localAvatars = localAvatarsLabel,
                settings = settingsLabel,
                secrets = secretsLabel,
                included = includedLabel,
                excluded = excludedLabel,
                skipped = skippedLabel,
                formatIncludedWithCount = { count ->
                    resources.getString(R.string.backup_summary_settings_included_count, count)
                },
                formatItems = { resources.getString(R.string.backup_summary_unit_items, it) },
                formatPeople = { resources.getString(R.string.backup_summary_unit_people, it) },
                formatDays = { resources.getString(R.string.backup_summary_unit_days, it) },
                formatImages = { resources.getString(R.string.backup_summary_unit_images, it) },
                formatGroups = { resources.getString(R.string.backup_summary_unit_groups, it) },
                formatGroupsWithItems = { groups, items ->
                    resources.getString(R.string.backup_summary_unit_groups_with_items, groups, items)
                }
            )
        )
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (mode == BackupSummaryMode.EXPORT) R.string.profile_export_success_title
                    else R.string.profile_import_success_title
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rows.forEachIndexed { index, row ->
                    if (index == 1 || index == rows.size - 2) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = row.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = row.value,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (row.muted) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                }
                if (!notice.isNullOrBlank()) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (counts.includesSecrets) {
                    Text(
                        text = stringResource(
                            if (mode == BackupSummaryMode.EXPORT) R.string.backup_summary_export_secrets_warning
                            else R.string.backup_summary_import_secrets_note
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (mode == BackupSummaryMode.EXPORT) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.profile_about_dialog_got_it))
            }
        }
    )
}
