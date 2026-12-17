package com.av123.video.ui.screens.followed

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.normalizeActressSitePath
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

/** 同站主页管理列表项：路径、首选标记与当前页高亮 */
internal data class FollowedAliasEntry(
    val path: String,
    val isPreferred: Boolean,
    val isCurrentPage: Boolean
)

/** 生成某站点全部存活主页的展示项（首选在前、其余别名在后） */
internal fun buildFollowedAliasEntries(
    actress: FollowedActress,
    siteId: String,
    currentPath: String?
): List<FollowedAliasEntry> {
    val paths = actress.pathsForSite(siteId)
    val preferred = actress.pathForSite(siteId)
    val normalizedCurrent = normalizeActressSitePath(currentPath.orEmpty())
    return paths.map { path ->
        FollowedAliasEntry(
            path = path,
            isPreferred = path == preferred,
            isCurrentPage = normalizedCurrent.isNotBlank() && path == normalizedCurrent
        )
    }
}

/** 选出存在同站多路径的站点；无多路径返回 null */
internal fun pickAliasSiteId(actress: FollowedActress): String? {
    val sites = LinkedHashSet<String>().apply {
        add(actress.primarySiteId)
        addAll(actress.sitePaths.keys)
        addAll(actress.siteAliasPaths.keys)
    }
    return sites.firstOrNull { actress.pathsForSite(it).size >= 2 }
}

/** 合并目标候选过滤：排除当前创作者，并按名称 / 日文名 / 路径忽略大小写过滤与排序 */
internal fun filterMergeTargetActresses(
    actresses: List<FollowedActress>,
    sourcePath: String,
    query: String
): List<FollowedActress> {
    val cleanSource = sourcePath.trim()
    val keyword = query.trim()
    return actresses
        .filter { it.path != cleanSource }
        .filter { actress ->
            keyword.isEmpty() ||
                actress.name.contains(keyword, ignoreCase = true) ||
                actress.japaneseName.contains(keyword, ignoreCase = true) ||
                actress.path.contains(keyword, ignoreCase = true)
        }
        .sortedWith(compareBy({ it.name.lowercase() }, { it.path }))
}

/**
 * 同站已聚合主页管理面板：
 * - 展示该站全部存活主页，标记首选与当前页；
 * - 支持跳转查看指定主页、设为首选主页、移除非主别名（二次确认）；
 * - 全部浮层均通过 AppModalBottomSheet / AppAlertDialog 渲染以受应用锁保护。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowedAliasManageSheet(
    actress: FollowedActress,
    siteId: String,
    siteLabel: String,
    currentPath: String?,
    onOpenPath: (String) -> Unit,
    onPromotePreferred: suspend (FollowedActress, String, String) -> Boolean,
    onRemoveAlias: suspend (FollowedActress, String, String) -> Boolean,
    onChanged: (String) -> Unit = {},
    onFeedback: (String, SnackbarTone) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val entries = remember(actress, siteId, currentPath) {
        buildFollowedAliasEntries(actress, siteId, currentPath)
    }
    var busyPath by remember { mutableStateOf<String?>(null) }
    var pendingRemovePath by remember { mutableStateOf<String?>(null) }
    val promotedText = stringResource(R.string.actress_alias_promoted)
    val removedText = stringResource(R.string.actress_alias_removed)
    val noChangeText = stringResource(R.string.actress_alias_no_change)
    val siteTitle = siteLabel.ifBlank { siteId }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.actress_alias_manage_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "${actress.name} · $siteTitle",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                entries.forEach { entry ->
                    FollowedAliasRow(
                        entry = entry,
                        busy = busyPath == entry.path,
                        canRemove = !entry.isPreferred && entries.size >= 2,
                        onOpen = {
                            haptics.tick()
                            onDismiss()
                            onOpenPath(entry.path)
                        },
                        onPromote = {
                            if (busyPath != null) return@FollowedAliasRow
                            haptics.confirm()
                            busyPath = entry.path
                            scope.launch {
                                val changed = runCatching {
                                    onPromotePreferred(actress, siteId, entry.path)
                                }.getOrDefault(false)
                                busyPath = null
                                if (changed) {
                                    onChanged(actress.path)
                                    onFeedback(promotedText, SnackbarTone.Success)
                                } else {
                                    onFeedback(noChangeText, SnackbarTone.Neutral)
                                }
                            }
                        },
                        onRemove = {
                            if (busyPath != null) return@FollowedAliasRow
                            haptics.tick()
                            pendingRemovePath = entry.path
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.favorites_dialog_done))
            }
        }
    }

    pendingRemovePath?.let { targetPath ->
        AppAlertDialog(
            onDismissRequest = { if (busyPath == null) pendingRemovePath = null },
            title = { Text(stringResource(R.string.actress_alias_remove_confirm_title)) },
            text = { Text(stringResource(R.string.actress_alias_remove_confirm_text, targetPath)) },
            confirmButton = {
                TextButton(
                    enabled = busyPath == null,
                    onClick = {
                        pendingRemovePath = null
                        haptics.confirm()
                        busyPath = targetPath
                        scope.launch {
                            val changed = runCatching {
                                onRemoveAlias(actress, siteId, targetPath)
                            }.getOrDefault(false)
                            busyPath = null
                            if (changed) {
                                onChanged(actress.path)
                                onFeedback(removedText, SnackbarTone.Success)
                            } else {
                                onFeedback(noChangeText, SnackbarTone.Neutral)
                            }
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.actress_alias_remove),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = busyPath == null,
                    onClick = { pendingRemovePath = null }
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
private fun FollowedAliasRow(
    entry: FollowedAliasEntry,
    busy: Boolean,
    canRemove: Boolean,
    onOpen: () -> Unit,
    onPromote: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = AppShapes.Medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = entry.path,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (entry.isPreferred || entry.isCurrentPage) {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (entry.isPreferred) {
                        FollowedAliasBadge(
                            text = stringResource(R.string.actress_alias_preferred_badge),
                            highlighted = true
                        )
                    }
                    if (entry.isCurrentPage) {
                        FollowedAliasBadge(
                            text = stringResource(R.string.actress_alias_current_badge),
                            highlighted = false
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onOpen,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text(stringResource(R.string.actress_alias_open))
                }
                if (!entry.isPreferred) {
                    TextButton(
                        onClick = onPromote,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(stringResource(R.string.actress_alias_set_preferred))
                    }
                }
                if (canRemove) {
                    TextButton(
                        onClick = onRemove,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.actress_alias_remove),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowedAliasBadge(text: String, highlighted: Boolean) {
    Surface(
        shape = AppShapes.Small,
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        }
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/**
 * 合并到已有关注选择器：
 * - 展示除当前创作者外的其他已关注创作者，支持按名称 / 日文名 / 路径搜索过滤；
 * - 点选目标后通过 AppAlertDialog 二次确认，确认后把当前条目合并进目标并移除原条目；
 * - 成功后回调 onMerged(目标路径) 供宿主刷新关注流。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowedMergeTargetSheet(
    source: FollowedActress,
    candidates: List<FollowedActress>,
    onMerge: suspend (primaryPath: String, duplicatePath: String) -> Boolean,
    onMerged: (primaryPath: String) -> Unit = {},
    onFeedback: (String, SnackbarTone) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var pendingTarget by remember { mutableStateOf<FollowedActress?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val filtered = remember(candidates, source.path, query) {
        filterMergeTargetActresses(candidates, source.path, query)
    }
    val failedText = stringResource(R.string.followed_merge_failed)

    AppModalBottomSheet(
        onDismissRequest = { if (!submitting) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.followed_merge_target_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.followed_merge_source_label, source.name),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.followed_merge_search_hint)) },
                shape = AppShapes.Medium,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (filtered.isEmpty()) {
                    Text(
                        text = stringResource(R.string.followed_merge_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                } else {
                    filtered.forEach { target ->
                        FollowedMergeTargetRow(
                            target = target,
                            enabled = !submitting,
                            onClick = {
                                haptics.tick()
                                pendingTarget = target
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onDismiss,
                enabled = !submitting,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }

    pendingTarget?.let { target ->
        val successText = stringResource(R.string.followed_merge_success, target.name)
        AppAlertDialog(
            onDismissRequest = { if (!submitting) pendingTarget = null },
            title = { Text(stringResource(R.string.followed_merge_confirm_title)) },
            text = { Text(stringResource(R.string.followed_merge_confirm_text, target.name)) },
            confirmButton = {
                TextButton(
                    enabled = !submitting,
                    onClick = {
                        haptics.confirm()
                        submitting = true
                        scope.launch {
                            val merged = runCatching {
                                onMerge(target.path, source.path)
                            }.getOrDefault(false)
                            submitting = false
                            if (merged) {
                                onMerged(target.path)
                                onFeedback(successText, SnackbarTone.Success)
                                onDismiss()
                            } else {
                                pendingTarget = null
                                onFeedback(failedText, SnackbarTone.Error)
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.followed_merge_confirm_yes))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !submitting,
                    onClick = { pendingTarget = null }
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@Composable
private fun FollowedMergeTargetRow(
    target: FollowedActress,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ActressAvatar(
            url = target.avatarUrl,
            modifier = Modifier.size(40.dp),
            iconSize = 18.dp
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                text = target.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (target.japaneseName.isNotBlank()) {
                Text(
                    text = target.japaneseName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}
