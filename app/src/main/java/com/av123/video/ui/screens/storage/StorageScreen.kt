package com.av123.video.ui.screens.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassIconButton
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.CacheLimitParseResult
import com.av123.video.data.prefs.IMAGE_CACHE_LIMIT_PRESETS_MB
import com.av123.video.data.prefs.MAX_IMAGE_CACHE_MB
import com.av123.video.data.prefs.MAX_MEDIA_CACHE_GB
import com.av123.video.data.prefs.MAX_PAGE_CACHE_ENTRIES
import com.av123.video.data.prefs.MEDIA_CACHE_LIMIT_PRESETS_BYTES
import com.av123.video.data.prefs.MIN_IMAGE_CACHE_MB
import com.av123.video.data.prefs.MIN_MEDIA_CACHE_GB
import com.av123.video.data.prefs.MIN_PAGE_CACHE_ENTRIES
import com.av123.video.data.prefs.PAGE_CACHE_LIMIT_PRESETS
import com.av123.video.data.prefs.formatImageCacheLimitMb
import com.av123.video.data.prefs.formatMediaCacheInputGb
import com.av123.video.data.prefs.formatMediaCacheLimitGb
import com.av123.video.data.prefs.imageMbToBytes
import com.av123.video.data.prefs.parseImageCacheLimitMbInput
import com.av123.video.data.prefs.parseMediaCacheLimitGbInput
import com.av123.video.data.prefs.parsePageCacheEntriesInput
import com.av123.video.data.repository.CacheBreakdown
import com.av123.video.data.repository.CacheKind
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.RollingNumberText
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.settings.HapticSwitch
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class CacheLimitCategory { MEDIA, MP4_RANGE, IMAGE, PAGE }

private const val SIZE_SLOT_TOKEN = "\u0001"

/**
 * 存储空间总览：环形占用 + 行内勾选 + 分类自动缓存上限调节。
 * 勾选只由复选框切换（点行文字进只读明细），默认不预勾选；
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
    var clearing by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    var activeLimitSheet by remember { mutableStateOf<CacheLimitCategory?>(null) }
    var activeCustomDialog by remember { mutableStateOf<CacheLimitCategory?>(null) }

    LaunchedEffect(
        resumeTick,
        appSettings.mediaCacheLimitBytes,
        appSettings.mp4RangeCacheLimitBytes,
        appSettings.imageCacheLimitMb,
        appSettings.pageCacheMaxEntries
    ) {
        val current = runCatching { container.cacheManager.breakdown() }.getOrNull()
        breakdown = current
        if (current != null) {
            val eligible = eligibleKinds(current)
            // 默认不预勾选；刷新时只剔除已清空/不可清理的项，保留用户的手动选择
            selected = selected.intersect(eligible)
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
    val pageHazeState = rememberHazeState()
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = floatingHeaderTopInset() + 8.dp,
                bottom = 28.dp + LocalBottomBarInset.current
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                StorageSummaryCard(
                    breakdown = breakdown,
                    settings = appSettings,
                    onKindClick = onOpenKind
                )
            }

            item { StorageSectionTitle(stringResource(R.string.storage_section_kinds)) }
            item {
                StorageListCard {
                    CacheKind.clearableKinds.forEachIndexed { index, kind ->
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
            // 手动下载独立入口：与分片卡片并列，但不参与勾选/一键清理
            item {
                ManualDownloadEntryCard(
                    breakdown = breakdown,
                    onClick = { onOpenKind(CacheKind.DOWNLOADS) }
                )
            }
            item { StorageSectionTitle(stringResource(R.string.storage_budget_title)) }
            item {
                StorageBudgetCard(
                    settings = appSettings,
                    onOpenCategoryLimitPicker = { category ->
                        haptics.tick()
                        activeLimitSheet = category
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
                    shape = AppShapes.Hero
                ) {
                    when {
                        clearing -> Text(
                            text = stringResource(R.string.storage_clearing),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        chosen.isEmpty() -> Text(
                            text = stringResource(R.string.storage_clear_nothing),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        else -> {
                            val template = stringResource(
                                if (allSelected) R.string.storage_clear_all
                                else R.string.storage_clear_selected,
                                SIZE_SLOT_TOKEN
                            )
                            val prefix = template.substringBefore(SIZE_SLOT_TOKEN)
                            val suffix = template.substringAfter(SIZE_SLOT_TOKEN, "")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = prefix,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                RollingNumberText(
                                    text = formatCacheSize(chosenBytes),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (suffix.isNotEmpty()) {
                                    Text(
                                        text = suffix,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            modifier = Modifier.align(Alignment.TopCenter),
            navigationIcon = {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onBack()
                    },
                    hazeState = pageHazeState
                ) {
                    Icon(
                        AppIcons.ArrowBack,
                        contentDescription = stringResource(R.string.storage_back)
                    )
                }
            },
            title = {
                FloatingHeaderTitle(text = stringResource(R.string.storage_title))
            }
        )

        AppSnackbarHost(
            snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
            hazeState = pageHazeState
        )
    }

    if (showConfirm) {
        val current = breakdown
        if (current != null && chosen.isNotEmpty()) {
            // 标题在组合期取好：joinToString 的 lambda 不是组合上下文
            val titles = CacheKind.clearableKinds.associateWith { it.title() }
            val detail = chosen.joinToString(" · ") { kind ->
                "${titles.getValue(kind)} ${formatCacheSize(current.bytesOf(kind))}"
            }
            AppAlertDialog(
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

    fun applyMediaLimitChange(limitBytes: Long) {
        scope.launch {
            container.settingsStore.setMediaCacheLimitBytes(limitBytes)
            val applied = container.cacheManager.applyMediaLimit(limitBytes)
            breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
            val label = formatMediaCacheLimitGb(applied.capBytes)
            val (msg, tone) = when {
                applied.deferred -> resources.getString(
                    R.string.storage_limit_media_deferred,
                    label
                ) to SnackbarTone.Neutral
                applied.trimmedBytes > 0L -> resources.getString(
                    R.string.storage_limit_media_applied_trimmed,
                    label,
                    formatCacheSize(applied.trimmedBytes)
                ) to SnackbarTone.Success
                else -> resources.getString(
                    R.string.storage_limit_media_applied,
                    label
                ) to SnackbarTone.Success
            }
            snackbarHostState.showAppSnackbar(message = msg, tone = tone)
        }
    }

    fun applyMp4RangeLimitChange(limitBytes: Long) {
        scope.launch {
            container.settingsStore.setMp4RangeCacheLimitBytes(limitBytes)
            val applied = container.cacheManager.applyMp4RangeLimit(limitBytes)
            breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
            val label = formatMediaCacheLimitGb(applied.capBytes)
            val (msg, tone) = when {
                applied.deferred -> resources.getString(
                    R.string.storage_limit_mp4_range_deferred,
                    label
                ) to SnackbarTone.Neutral
                applied.trimmedBytes > 0L -> resources.getString(
                    R.string.storage_limit_mp4_range_applied_trimmed,
                    label,
                    formatCacheSize(applied.trimmedBytes)
                ) to SnackbarTone.Success
                else -> resources.getString(
                    R.string.storage_limit_mp4_range_applied,
                    label
                ) to SnackbarTone.Success
            }
            snackbarHostState.showAppSnackbar(message = msg, tone = tone)
        }
    }

    fun applyImageLimitChange(limitMb: Int) {
        scope.launch {
            container.settingsStore.setImageCacheLimitMb(limitMb)
            val applied = container.cacheManager.applyImageLimit(imageMbToBytes(limitMb))
            breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
            val label = formatImageCacheLimitMb(limitMb)
            val msg = if (applied.trimmedBytes > 0L) {
                resources.getString(
                    R.string.storage_limit_image_applied_trimmed,
                    label,
                    formatCacheSize(applied.trimmedBytes)
                )
            } else {
                resources.getString(R.string.storage_limit_image_applied, label)
            }
            snackbarHostState.showAppSnackbar(message = msg, tone = SnackbarTone.Success)
        }
    }

    fun applyPageLimitChange(maxEntries: Int) {
        scope.launch {
            container.settingsStore.setPageCacheMaxEntries(maxEntries)
            val applied = container.cacheManager.applyPageLimit(maxEntries)
            breakdown = runCatching { container.cacheManager.breakdown() }.getOrNull()
            val msg = if (applied.evictedCount > 0) {
                resources.getString(
                    R.string.storage_limit_page_applied_trimmed,
                    applied.maxEntries,
                    applied.evictedCount
                )
            } else {
                resources.getString(R.string.storage_limit_page_applied, applied.maxEntries)
            }
            snackbarHostState.showAppSnackbar(message = msg, tone = SnackbarTone.Success)
        }
    }

    val sheetCategory = activeLimitSheet
    if (sheetCategory != null) {
        CacheLimitPickerSheet(
            category = sheetCategory,
            settings = appSettings,
            onSelectMedia = { bytes ->
                activeLimitSheet = null
                applyMediaLimitChange(bytes)
            },
            onSelectMp4Range = { bytes ->
                activeLimitSheet = null
                applyMp4RangeLimitChange(bytes)
            },
            onSelectImage = { mb ->
                activeLimitSheet = null
                applyImageLimitChange(mb)
            },
            onSelectPage = { entries ->
                activeLimitSheet = null
                applyPageLimitChange(entries)
            },
            onOpenCustom = {
                activeLimitSheet = null
                activeCustomDialog = sheetCategory
            },
            onDismiss = { activeLimitSheet = null }
        )
    }

    val dialogCategory = activeCustomDialog
    if (dialogCategory != null) {
        CustomCacheLimitDialog(
            category = dialogCategory,
            settings = appSettings,
            onConfirmMedia = { bytes ->
                activeCustomDialog = null
                applyMediaLimitChange(bytes)
            },
            onConfirmMp4Range = { bytes ->
                activeCustomDialog = null
                applyMp4RangeLimitChange(bytes)
            },
            onConfirmImage = { mb ->
                activeCustomDialog = null
                applyImageLimitChange(mb)
            },
            onConfirmPage = { entries ->
                activeCustomDialog = null
                applyPageLimitChange(entries)
            },
            onDismiss = { activeCustomDialog = null }
        )
    }
}

private fun eligibleKinds(breakdown: CacheBreakdown): Set<CacheKind> =
    CacheKind.clearableKinds.filter { breakdown.bytesOf(it) > 0 && breakdown.clearableOf(it) }.toSet()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageSummaryCard(
    breakdown: CacheBreakdown?,
    settings: AppSettings,
    onKindClick: (CacheKind) -> Unit
) {
    StorageCard {
        CacheDonut(
            breakdown = breakdown,
            onKindClick = onKindClick,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(184.dp)
        )

        Spacer(Modifier.height(10.dp))
        val mediaLimitLabel = formatMediaCacheLimitGb(settings.mediaCacheLimitBytes)
        val mp4RangeLimitLabel = formatMediaCacheLimitGb(settings.mp4RangeCacheLimitBytes)
        val imageLimitLabel = formatImageCacheLimitMb(settings.imageCacheLimitMb)
        val summaryLimitItems = if (breakdown != null) {
            listOf(
                stringResource(
                    R.string.storage_summary_limit_media,
                    formatCacheSize(breakdown.mediaBytes),
                    mediaLimitLabel
                ),
                stringResource(
                    R.string.storage_summary_limit_mp4_range,
                    formatCacheSize(breakdown.mp4RangeBytes),
                    mp4RangeLimitLabel
                ),
                stringResource(
                    R.string.storage_summary_limit_image,
                    formatCacheSize(breakdown.imageBytes),
                    imageLimitLabel
                ),
                stringResource(
                    R.string.storage_summary_limit_page,
                    breakdown.countOf(CacheKind.PAGE),
                    settings.pageCacheMaxEntries
                )
            )
        } else {
            listOf(
                stringResource(R.string.storage_summary_limit_media_preset, mediaLimitLabel),
                stringResource(R.string.storage_summary_limit_mp4_range_preset, mp4RangeLimitLabel),
                stringResource(R.string.storage_summary_limit_image_preset, imageLimitLabel),
                stringResource(R.string.storage_summary_limit_page_preset, settings.pageCacheMaxEntries)
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            summaryLimitItems.forEach { item ->
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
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
        if (breakdown != null && breakdown.manualDownloadBytes > 0L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "$MANUAL_DOWNLOAD_TITLE ${formatCacheSize(breakdown.manualDownloadBytes)}" +
                    "（独立存储，不占自动缓存上限，一键清理不会触碰）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
        val pinnedOfflineBytes = if (breakdown == null) {
            0L
        } else {
            (breakdown.offlineBytes - breakdown.manualDownloadBytes).coerceAtLeast(0L)
        }
        if (pinnedOfflineBytes > 0L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.storage_offline_separate_note,
                    formatCacheSize(pinnedOfflineBytes)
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
    settings: AppSettings,
    onOpenCategoryLimitPicker: (CacheLimitCategory) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit
) {
    StorageListCard {
        StorageLimitSettingRow(
            title = stringResource(R.string.storage_limit_media_title),
            subtitle = stringResource(R.string.storage_limit_media_desc),
            value = formatMediaCacheLimitGb(settings.mediaCacheLimitBytes),
            onClick = { onOpenCategoryLimitPicker(CacheLimitCategory.MEDIA) }
        )
        StorageDivider()
        StorageLimitSettingRow(
            title = stringResource(R.string.storage_limit_mp4_range_title),
            subtitle = stringResource(R.string.storage_limit_mp4_range_desc),
            value = formatMediaCacheLimitGb(settings.mp4RangeCacheLimitBytes),
            onClick = { onOpenCategoryLimitPicker(CacheLimitCategory.MP4_RANGE) }
        )
        StorageDivider()
        StorageLimitSettingRow(
            title = stringResource(R.string.storage_limit_image_title),
            subtitle = stringResource(R.string.storage_limit_image_desc),
            value = formatImageCacheLimitMb(settings.imageCacheLimitMb),
            onClick = { onOpenCategoryLimitPicker(CacheLimitCategory.IMAGE) }
        )
        StorageDivider()
        StorageLimitSettingRow(
            title = stringResource(R.string.storage_limit_page_title),
            subtitle = stringResource(R.string.storage_limit_page_desc),
            value = stringResource(R.string.storage_limit_page_value, settings.pageCacheMaxEntries),
            onClick = { onOpenCategoryLimitPicker(CacheLimitCategory.PAGE) }
        )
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
            HapticSwitch(
                checked = settings.wifiOnlyOfflineDownload,
                onCheckedChange = onWifiOnlyChange
            )
        }
    }
}

@Composable
private fun StorageLimitSettingRow(
    title: String,
    subtitle: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CacheLimitPickerSheet(
    category: CacheLimitCategory,
    settings: AppSettings,
    onSelectMedia: (Long) -> Unit,
    onSelectMp4Range: (Long) -> Unit,
    onSelectImage: (Int) -> Unit,
    onSelectPage: (Int) -> Unit,
    onOpenCustom: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val titleRes = when (category) {
        CacheLimitCategory.MEDIA -> R.string.storage_limit_media_title
        CacheLimitCategory.MP4_RANGE -> R.string.storage_limit_mp4_range_title
        CacheLimitCategory.IMAGE -> R.string.storage_limit_image_title
        CacheLimitCategory.PAGE -> R.string.storage_limit_page_title
    }
    val descRes = when (category) {
        CacheLimitCategory.MEDIA -> R.string.storage_limit_media_desc
        CacheLimitCategory.MP4_RANGE -> R.string.storage_limit_mp4_range_desc
        CacheLimitCategory.IMAGE -> R.string.storage_limit_image_desc
        CacheLimitCategory.PAGE -> R.string.storage_limit_page_desc
    }
    val matchesPreset = when (category) {
        CacheLimitCategory.MEDIA -> MEDIA_CACHE_LIMIT_PRESETS_BYTES.any {
            abs(it - settings.mediaCacheLimitBytes) <= 1024L
        }
        CacheLimitCategory.MP4_RANGE -> MEDIA_CACHE_LIMIT_PRESETS_BYTES.any {
            abs(it - settings.mp4RangeCacheLimitBytes) <= 1024L
        }
        CacheLimitCategory.IMAGE -> settings.imageCacheLimitMb in IMAGE_CACHE_LIMIT_PRESETS_MB
        CacheLimitCategory.PAGE -> settings.pageCacheMaxEntries in PAGE_CACHE_LIMIT_PRESETS
    }
    val currentLabel = when (category) {
        CacheLimitCategory.MEDIA -> formatMediaCacheLimitGb(settings.mediaCacheLimitBytes)
        CacheLimitCategory.MP4_RANGE -> formatMediaCacheLimitGb(settings.mp4RangeCacheLimitBytes)
        CacheLimitCategory.IMAGE -> formatImageCacheLimitMb(settings.imageCacheLimitMb)
        CacheLimitCategory.PAGE -> stringResource(R.string.storage_limit_page_value, settings.pageCacheMaxEntries)
    }

    AppModalBottomSheet(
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
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(descRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            when (category) {
                CacheLimitCategory.MEDIA -> {
                    MEDIA_CACHE_LIMIT_PRESETS_BYTES.forEach { presetBytes ->
                        val isSelected = abs(presetBytes - settings.mediaCacheLimitBytes) <= 1024L
                        LimitPresetRadioRow(
                            label = formatMediaCacheLimitGb(presetBytes),
                            selected = isSelected,
                            onClick = { onSelectMedia(presetBytes) }
                        )
                    }
                }
                CacheLimitCategory.MP4_RANGE -> {
                    MEDIA_CACHE_LIMIT_PRESETS_BYTES.forEach { presetBytes ->
                        val isSelected = abs(presetBytes - settings.mp4RangeCacheLimitBytes) <= 1024L
                        LimitPresetRadioRow(
                            label = formatMediaCacheLimitGb(presetBytes),
                            selected = isSelected,
                            onClick = { onSelectMp4Range(presetBytes) }
                        )
                    }
                }
                CacheLimitCategory.IMAGE -> {
                    IMAGE_CACHE_LIMIT_PRESETS_MB.forEach { presetMb ->
                        val isSelected = presetMb == settings.imageCacheLimitMb
                        LimitPresetRadioRow(
                            label = formatImageCacheLimitMb(presetMb),
                            selected = isSelected,
                            onClick = { onSelectImage(presetMb) }
                        )
                    }
                }
                CacheLimitCategory.PAGE -> {
                    PAGE_CACHE_LIMIT_PRESETS.forEach { presetEntries ->
                        val isSelected = presetEntries == settings.pageCacheMaxEntries
                        LimitPresetRadioRow(
                            label = stringResource(R.string.storage_limit_page_value, presetEntries),
                            selected = isSelected,
                            onClick = { onSelectPage(presetEntries) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.Medium)
                    .clickable(onClick = onOpenCustom)
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = !matchesPreset,
                    onClick = onOpenCustom
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (matchesPreset) {
                        stringResource(R.string.storage_limit_custom)
                    } else {
                        stringResource(R.string.storage_limit_custom_current, currentLabel)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (!matchesPreset) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun LimitPresetRadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun CustomCacheLimitDialog(
    category: CacheLimitCategory,
    settings: AppSettings,
    onConfirmMedia: (Long) -> Unit,
    onConfirmMp4Range: (Long) -> Unit,
    onConfirmImage: (Int) -> Unit,
    onConfirmPage: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val resources = LocalResources.current
    val initialText = remember(category, settings) {
        when (category) {
            CacheLimitCategory.MEDIA -> formatMediaCacheInputGb(settings.mediaCacheLimitBytes)
            CacheLimitCategory.MP4_RANGE -> formatMediaCacheInputGb(settings.mp4RangeCacheLimitBytes)
            CacheLimitCategory.IMAGE -> settings.imageCacheLimitMb.toString()
            CacheLimitCategory.PAGE -> settings.pageCacheMaxEntries.toString()
        }
    }
    var text by remember(category) { mutableStateOf(initialText) }
    var errorText by remember(category) { mutableStateOf<String?>(null) }

    val titleRes = when (category) {
        CacheLimitCategory.MEDIA -> R.string.storage_limit_custom_media_title
        CacheLimitCategory.MP4_RANGE -> R.string.storage_limit_custom_mp4_range_title
        CacheLimitCategory.IMAGE -> R.string.storage_limit_custom_image_title
        CacheLimitCategory.PAGE -> R.string.storage_limit_custom_page_title
    }
    val labelRes = when (category) {
        CacheLimitCategory.MEDIA, CacheLimitCategory.MP4_RANGE -> R.string.storage_limit_media_input_label
        CacheLimitCategory.IMAGE -> R.string.storage_limit_image_input_label
        CacheLimitCategory.PAGE -> R.string.storage_limit_page_input_label
    }
    val unitRes = when (category) {
        CacheLimitCategory.MEDIA, CacheLimitCategory.MP4_RANGE -> R.string.storage_limit_unit_gb
        CacheLimitCategory.IMAGE -> R.string.storage_limit_unit_mb
        CacheLimitCategory.PAGE -> R.string.storage_limit_unit_entries
    }
    val rangeHint = when (category) {
        CacheLimitCategory.MEDIA, CacheLimitCategory.MP4_RANGE -> stringResource(
            R.string.storage_limit_media_range_hint,
            formatMediaCacheInputGb(com.av123.video.data.prefs.MIN_MEDIA_CACHE_BYTES),
            MAX_MEDIA_CACHE_GB.toInt().toString()
        )
        CacheLimitCategory.IMAGE -> stringResource(
            R.string.storage_limit_image_range_hint,
            MIN_IMAGE_CACHE_MB,
            MAX_IMAGE_CACHE_MB
        )
        CacheLimitCategory.PAGE -> stringResource(
            R.string.storage_limit_page_range_hint,
            MIN_PAGE_CACHE_ENTRIES,
            MAX_PAGE_CACHE_ENTRIES
        )
    }

    fun submit() {
        when (category) {
            CacheLimitCategory.MEDIA, CacheLimitCategory.MP4_RANGE -> when (val res = parseMediaCacheLimitGbInput(text)) {
                is CacheLimitParseResult.Valid -> {
                    if (category == CacheLimitCategory.MP4_RANGE) {
                        onConfirmMp4Range(res.value)
                    } else {
                        onConfirmMedia(res.value)
                    }
                }
                CacheLimitParseResult.InvalidFormat ->
                    errorText = resources.getString(R.string.storage_limit_error_format)
                CacheLimitParseResult.OutOfRange ->
                    errorText = resources.getString(
                        R.string.storage_limit_error_media_range,
                        formatMediaCacheInputGb(com.av123.video.data.prefs.MIN_MEDIA_CACHE_BYTES),
                        MAX_MEDIA_CACHE_GB.toInt().toString()
                    )
            }
            CacheLimitCategory.IMAGE -> when (val res = parseImageCacheLimitMbInput(text)) {
                is CacheLimitParseResult.Valid -> onConfirmImage(res.value)
                CacheLimitParseResult.InvalidFormat ->
                    errorText = resources.getString(R.string.storage_limit_error_format)
                CacheLimitParseResult.OutOfRange ->
                    errorText = resources.getString(
                        R.string.storage_limit_error_image_range,
                        MIN_IMAGE_CACHE_MB,
                        MAX_IMAGE_CACHE_MB
                    )
            }
            CacheLimitCategory.PAGE -> when (val res = parsePageCacheEntriesInput(text)) {
                is CacheLimitParseResult.Valid -> onConfirmPage(res.value)
                CacheLimitParseResult.InvalidFormat ->
                    errorText = resources.getString(R.string.storage_limit_error_format)
                CacheLimitParseResult.OutOfRange ->
                    errorText = resources.getString(
                        R.string.storage_limit_error_page_range,
                        MIN_PAGE_CACHE_ENTRIES,
                        MAX_PAGE_CACHE_ENTRIES
                    )
            }
        }
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    errorText = null
                },
                singleLine = true,
                isError = errorText != null,
                label = { Text(stringResource(labelRes)) },
                suffix = { Text(stringResource(unitRes)) },
                supportingText = { Text(errorText ?: rangeHint) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (category == CacheLimitCategory.MEDIA || category == CacheLimitCategory.MP4_RANGE) {
                        KeyboardType.Decimal
                    } else {
                        KeyboardType.Number
                    },
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = ::submit) {
                Text(stringResource(R.string.common_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
private fun StorageSectionTitle(title: String) {
    Text(
        text = title,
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
