package com.av123.video.ui.screens.storage

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.CacheBudgetPreset
import com.av123.video.data.repository.CacheBreakdown
import com.av123.video.data.repository.CacheKind
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.launch

/**
 * 存储空间总览：环形占用 + 行内勾选 + 自动缓存上限调节。
 * 勾选只由复选框切换（点行文字进只读明细），默认全选；
 * 清理按钮按选中项求和。手动离线与锁定视频独立统计，不占自动缓存上限。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(onBack: () -> Unit, onOpenKind: (CacheKind) -> Unit) {
    val container = LocalAppContainer.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val resumeTick = rememberResumeTick()
    val appSettingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val appSettings = appSettingsState.settings

    var breakdown by remember { mutableStateOf<CacheBreakdown?>(null) }
    var selected by remember { mutableStateOf<Set<CacheKind>>(emptySet()) }
    var selectionReady by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    var showBudgetSheet by remember { mutableStateOf(false) }

    LaunchedEffect(resumeTick, appSettings.cacheBudgetPreset) {
        val current = runCatching { container.cacheManager.breakdown() }.getOrNull()
        breakdown = current
        if (current != null) {
            val eligible = eligibleKinds(current)
            // 首次进入默认全选；之后刷新只剔除已清空/不可清理的项，保留用户的手动选择
            selected = if (selectionReady) selected.intersect(eligible) else eligible
            selectionReady = true
        }
    }

    val eligible = breakdown?.let(::eligibleKinds) ?: emptySet()
    val allSelected = eligible.isNotEmpty() && selected.containsAll(eligible)
    val chosen = selected.filter { it in eligible }
    val chosenBytes = breakdown?.let { current -> chosen.sumOf { current.bytesOf(it) } } ?: 0L

    fun toggle(kind: CacheKind) {
        if (kind !in eligible) return
        selected = if (kind in selected) selected - kind else selected + kind
    }

    fun clearChosen() {
        val before = breakdown ?: return
        val target = chosen.toSet()
        if (target.isEmpty() || clearing) return
        clearing = true
        showConfirm = false
        scope.launch {
            val result = runCatching { container.cacheManager.clear(target) }.getOrNull()
            val after = runCatching { container.cacheManager.breakdown() }.getOrNull()
            breakdown = after
            selected = selected - target
            if (after != null) selected = selected.intersect(eligibleKinds(after))
            clearing = false
            val freed = (before.totalBytes - (after?.totalBytes ?: before.totalBytes))
                .coerceAtLeast(0L)
            val (text, tone) = when {
                result == null ->
                    resources.getString(R.string.storage_clear_failed) to SnackbarTone.Error
                !result.mediaCacheCleared -> resources.getString(
                    R.string.storage_cleared_media_busy,
                    formatCacheSize(freed)
                ) to SnackbarTone.Neutral
                else -> resources.getString(
                    R.string.storage_cleared,
                    formatCacheSize(freed)
                ) to SnackbarTone.Success
            }
            snackbarHostState.showAppSnackbar(message = text, tone = tone)
        }
    }

    val haptics = rememberAppHaptics()
    Scaffold(
        snackbarHost = {
            AppSnackbarHost(
                snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.storage_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        }
                    ) {
                        Icon(
                            AppIcons.ArrowBack,
                            contentDescription = stringResource(R.string.storage_back)
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                StorageSummaryCard(
                    breakdown = breakdown,
                    budgetBytes = appSettings.cacheBudgetPreset.bytes,
                    onKindClick = onOpenKind
                )
            }

            item { StorageSectionTitle() }
            item {
                StorageListCard {
                    CacheKind.entries.forEachIndexed { index, kind ->
                        if (index > 0) StorageDivider()
                        StorageKindRow(
                            kind = kind,
                            breakdown = breakdown,
                            checked = kind in selected,
                            enabled = kind in eligible,
                            onToggle = { toggle(kind) },
                            onClick = { onOpenKind(kind) }
                        )
                    }
                }
            }
            item {
                StorageBudgetCard(
                    budgetPreset = appSettings.cacheBudgetPreset,
                    wifiOnlyOffline = appSettings.wifiOnlyOfflineDownload,
                    onOpenBudgetPicker = {
                        haptics.tick()
                        showBudgetSheet = true
                    },
                    onWifiOnlyChange = { enabled ->
                        scope.launch { container.settingsStore.setWifiOnlyOfflineDownload(enabled) }
                    }
                )
            }
            item {
                Text(
                    text = stringResource(R.string.storage_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
            item {
                Button(
                    onClick = {
                        haptics.confirm()
                        showConfirm = true
                    },
                    enabled = chosen.isNotEmpty() && !clearing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text(
                        text = when {
                            clearing -> stringResource(R.string.storage_clearing)
                            chosen.isEmpty() -> stringResource(R.string.storage_clear_nothing)
                            allSelected -> stringResource(
                                R.string.storage_clear_all,
                                formatCacheSize(chosenBytes)
                            )
                            else -> stringResource(
                                R.string.storage_clear_selected,
                                formatCacheSize(chosenBytes)
                            )
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showConfirm) {
        val current = breakdown
        if (current != null && chosen.isNotEmpty()) {
            // 标题在组合期取好：joinToString 的 lambda 不是组合上下文
            val titles = CacheKind.entries.associateWith { it.title() }
            val detail = chosen.joinToString(" · ") { kind ->
                "${titles.getValue(kind)} ${formatCacheSize(current.bytesOf(kind))}"
            }
            AlertDialog(
                onDismissRequest = { showConfirm = false },
                title = {
                    Text(
                        if (allSelected) {
                            stringResource(R.string.storage_confirm_all_title)
                        } else {
                            stringResource(R.string.storage_confirm_selected_title)
                        }
                    )
                },
                text = {
                    Text(
                        stringResource(
                            R.string.storage_confirm_selected_body,
                            detail,
                            formatCacheSize(chosenBytes)
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            haptics.confirm()
                            clearChosen()
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text(stringResource(R.string.storage_confirm_clear))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showConfirm = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    }

    if (showBudgetSheet) {
        CacheBudgetPickerSheet(
            current = appSettings.cacheBudgetPreset,
            onSelect = { preset ->
                showBudgetSheet = false
                scope.launch {
                    container.settingsStore.setCacheBudgetPreset(preset)
                    val applied = container.cacheManager.applyDefaultBudget(preset.bytes)
                    breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
                    val label = formatCacheSize(preset.bytes)
                    val (msg, tone) = if (applied.deferred) {
                        resources.getString(R.string.storage_budget_deferred, label) to SnackbarTone.Neutral
                    } else {
                        resources.getString(R.string.storage_budget_applied, label) to SnackbarTone.Success
                    }
                    snackbarHostState.showAppSnackbar(message = msg, tone = tone)
                }
            },
            onDismiss = { showBudgetSheet = false }
        )
    }
}

private fun eligibleKinds(breakdown: CacheBreakdown): Set<CacheKind> =
    CacheKind.entries.filter { breakdown.bytesOf(it) > 0 && breakdown.clearableOf(it) }.toSet()

@Composable
private fun StorageSummaryCard(
    breakdown: CacheBreakdown?,
    budgetBytes: Long,
    onKindClick: (CacheKind) -> Unit
) {
    StorageCard {
        val total = breakdown?.totalBytes ?: 0L
        CacheDonut(
            breakdown = breakdown,
            onKindClick = onKindClick,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(184.dp)
        )

        Spacer(Modifier.height(10.dp))
        val used = formatCacheSize(total)
        val limitBytes = budgetBytes.coerceAtLeast(1L)
        val limitLabel = formatCacheSize(limitBytes)
        val percent = (total * 100L / limitBytes).toInt()
        Text(
            text = stringResource(R.string.storage_used_of_limit, used, limitLabel, percent),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )

        if (breakdown != null) {
            val fraction by animateFloatAsState(
                targetValue = (total.toFloat() / limitBytes).coerceIn(0f, 1f),
                animationSpec = tween(400),
                label = "cacheUsage"
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        val caption = when {
            breakdown == null -> stringResource(R.string.storage_dash)
            breakdown.totalBytes == 0L -> stringResource(R.string.storage_empty_caption)
            breakdown.mediaBytes == 0L -> stringResource(R.string.storage_media_cleared)
            else -> stringResource(
                R.string.storage_media_share_count,
                percentText(breakdown.mediaBytes, breakdown.totalBytes),
                breakdown.mediaCount
            )
        }
        Text(
            text = caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        if (breakdown != null && breakdown.offlineBytes > 0L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.storage_offline_separate_note,
                    formatCacheSize(breakdown.offlineBytes)
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun StorageBudgetCard(
    budgetPreset: CacheBudgetPreset,
    wifiOnlyOffline: Boolean,
    onOpenBudgetPicker: () -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit
) {
    StorageListCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenBudgetPicker)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.storage_budget_title),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.storage_budget_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = formatCacheSize(budgetPreset.bytes),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp)
            )
        }
        StorageDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.storage_offline_wifi_only),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.storage_offline_wifi_only_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = wifiOnlyOffline,
                onCheckedChange = onWifiOnlyChange
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CacheBudgetPickerSheet(
    current: CacheBudgetPreset,
    onSelect: (CacheBudgetPreset) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = stringResource(R.string.storage_budget_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.storage_budget_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            CacheBudgetPreset.entries.forEach { preset ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.Medium)
                        .clickable { onSelect(preset) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = preset == current,
                        onClick = { onSelect(preset) }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatCacheSize(preset.bytes),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (preset == current) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageSectionTitle() {
    Text(
        text = stringResource(R.string.storage_section_kinds),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 6.dp)
    )
}

@Composable
private fun StorageKindRow(
    kind: CacheKind,
    breakdown: CacheBreakdown?,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit
) {
    val bytes = breakdown?.bytesOf(kind) ?: 0L
    val clearable = breakdown?.clearableOf(kind) ?: true
    // 行首图标统一用主题主色：分类色只留给圆环，避免第四类看起来掉队
    val color = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CacheCheckbox(checked = checked, enabled = enabled, onToggle = onToggle)
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = kind.icon(),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = kind.title(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (bytes > 0L) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = kind.subtitle(breakdown),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = breakdown?.let { formatCacheSize(it.bytesOf(kind)) }
                    ?: stringResource(R.string.storage_dash),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (clearable) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            if (!clearable) {
                Text(
                    text = stringResource(R.string.storage_media_busy),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(20.dp)
        )
    }
}
