package com.av123.video.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.repository.BackupCounts
import com.av123.video.data.repository.BackupImportResult
import com.av123.video.data.repository.BackupPreview
import com.av123.video.data.repository.BackupPreviewResult
import com.av123.video.data.repository.BackupSelection
import com.av123.video.data.repository.workspaceBackupDisplayName
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.lock.AppLockToggleAction
import com.av123.video.ui.lock.authenticateAppLock
import com.av123.video.ui.lock.canAuthenticateAppLock
import com.av123.video.ui.lock.resolveAppLockToggleAction
import com.av123.video.ui.screens.about.AboutSheet
import com.av123.video.ui.util.LauncherIconManager
import com.av123.video.ui.util.appVersionName
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import com.av123.video.ui.util.workspaceDisplayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private data class BackupSummaryUiState(
    val mode: BackupSummaryMode,
    val counts: BackupCounts,
    val fileSizeBytes: Long,
    val selection: BackupSelection,
    val notice: String? = null
)

private data class PendingImportState(
    val rawJson: String,
    val preview: BackupPreview
)

/**
 * 设置二级分类详情页：
 * 全量承载 6 大分类共 25 项设置（含从首页迁入的列表布局可视化切换器）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsCategoryScreen(
    category: SettingsCategory,
    onBack: () -> Unit
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings

    var showDarkModeSheet by remember { mutableStateOf(false) }
    var showBottomBarConfigSheet by remember { mutableStateOf(false) }
    var showLauncherIconSheet by remember { mutableStateOf(false) }
    var launcherIconStyle by remember { mutableStateOf(LauncherIconManager.current(context)) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showAboutSheet by remember { mutableStateOf(false) }
    var showLockUnavailableDialog by remember { mutableStateOf(false) }
    var showLockTimeoutSheet by remember { mutableStateOf(false) }
    var showSeekSensitivitySheet by remember { mutableStateOf(false) }
    var showDefaultQualitySheet by remember { mutableStateOf(false) }
    var showBufferSizeSheet by remember { mutableStateOf(false) }
    var showPlayerButtonsSheet by remember { mutableStateOf(false) }
    var showSpeedOptionsSheet by remember { mutableStateOf(false) }
    var showProgressAvatarSheet by remember { mutableStateOf(false) }
    var showTpdbTokenDialog by remember { mutableStateOf(false) }
    var exportPreviewCounts by remember { mutableStateOf<BackupCounts?>(null) }
    var pendingExportSelection by remember { mutableStateOf<BackupSelection?>(null) }
    var pendingImport by remember { mutableStateOf<PendingImportState?>(null) }
    var backupSummary by remember { mutableStateOf<BackupSummaryUiState?>(null) }

    val resumeTick = rememberResumeTick()
    LaunchedEffect(resumeTick) {
        launcherIconStyle = LauncherIconManager.current(context)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val selection = pendingExportSelection ?: return@rememberLauncherForActivityResult
        pendingExportSelection = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                val exported = container.backupBundleRepository.exportBackup(selection)
                val bytes = exported.json.toByteArray(Charsets.UTF_8)
                withContext(Dispatchers.IO) {
                    // 使用 "wt" 模式确保覆盖同名旧备份文件时截断尾部，避免残留旧 JSON 导致导入解析失败
                    context.contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(bytes)
                    } ?: error("无法写入文件")
                }
                exported.copy(sizeBytes = bytes.size.toLong())
            }.getOrNull()
            if (result != null) {
                backupSummary = BackupSummaryUiState(
                    mode = BackupSummaryMode.EXPORT,
                    counts = result.counts,
                    fileSizeBytes = result.sizeBytes,
                    selection = result.selection
                )
            } else {
                snackbarHostState.showAppSnackbar(
                    message = resources.getString(R.string.profile_export_failed),
                    tone = SnackbarTone.Error
                )
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val outcome = runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("无法读取文件")
                }
                text to container.backupBundleRepository.previewBackupJson(text)
            }.getOrElse {
                snackbarHostState.showAppSnackbar(
                    message = resources.getString(R.string.profile_import_failed, it.message ?: "读取失败"),
                    tone = SnackbarTone.Error,
                    duration = SnackbarDuration.Long
                )
                return@launch
            }
            val (rawText, previewResult) = outcome
            when (previewResult) {
                is BackupPreviewResult.Success -> {
                    pendingImport = PendingImportState(rawText, previewResult.preview)
                }
                is BackupPreviewResult.Failure -> snackbarHostState.showAppSnackbar(
                    message = resources.getString(R.string.profile_import_failed, previewResult.message),
                    tone = SnackbarTone.Error,
                    duration = SnackbarDuration.Long
                )
            }
        }
    }

    val dynamicColorSupported = true
    val versionName = remember(context) { context.appVersionName() }
    val colorScheme = MaterialTheme.colorScheme
    val iconBg = colorScheme.surfaceContainerHigh
    val iconTint = colorScheme.primary
    val neutralTint = colorScheme.onSurfaceVariant

    val titleRes = when (category) {
        SettingsCategory.APPEARANCE -> R.string.settings_cat_appearance
        SettingsCategory.PLAYBACK -> R.string.settings_cat_playback
        SettingsCategory.SECURITY -> R.string.settings_cat_security
        SettingsCategory.BACKUP -> R.string.settings_cat_backup
        SettingsCategory.ADVANCED -> R.string.settings_cat_advanced
        SettingsCategory.ABOUT -> R.string.settings_cat_about
    }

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
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            when (category) {
                SettingsCategory.APPEARANCE -> appearanceSettingsItems(
                    settings = settings,
                    dynamicColorSupported = dynamicColorSupported,
                    launcherIconStyle = launcherIconStyle,
                    iconBg = iconBg,
                    iconTint = iconTint,
                    onSelectVideoLayout = { next ->
                        if (next != settings.videoLayout) {
                            haptics.tick()
                            scope.launch { container.settingsStore.setVideoLayout(next) }
                        }
                    },
                    onSelectLiquidGlassMode = { next ->
                        scope.launch { container.settingsStore.setLiquidGlassMode(next) }
                    },
                    onSelectTabAnimationMode = { next ->
                        scope.launch { container.settingsStore.setTabAnimationMode(next) }
                    },
                    onOpenDarkModeSheet = { showDarkModeSheet = true },
                    onSetDynamicColor = { enabled ->
                        scope.launch { container.settingsStore.setDynamicColor(enabled) }
                    },
                    onSetFloatingNavBar = { enabled ->
                        scope.launch { container.settingsStore.setFloatingNavBar(enabled) }
                    },
                    onOpenBottomBarConfigSheet = { showBottomBarConfigSheet = true },
                    onSetHapticsEnabled = { enabled ->
                        scope.launch { container.settingsStore.setHapticsEnabled(enabled) }
                    },
                    onOpenLauncherIconSheet = { showLauncherIconSheet = true }
                )

                SettingsCategory.PLAYBACK -> playbackSettingsItems(
                    settings = settings,
                    iconBg = iconBg,
                    iconTint = iconTint,
                    onSetPipEnabled = { enabled ->
                        scope.launch { container.settingsStore.setPipEnabled(enabled) }
                    },
                    onSetAutoPlayNext = { enabled ->
                        scope.launch { container.settingsStore.setAutoPlayNext(enabled) }
                    },
                    onOpenDefaultQualitySheet = { showDefaultQualitySheet = true },
                    onOpenSeekSensitivitySheet = { showSeekSensitivitySheet = true },
                    onOpenBufferSizeSheet = { showBufferSizeSheet = true },
                    onSetShowBufferHealth = { enabled ->
                        scope.launch { container.settingsStore.setShowBufferHealth(enabled) }
                    },
                    onSetShowFullscreenNetworkSpeed = { enabled ->
                        scope.launch { container.settingsStore.setShowFullscreenNetworkSpeed(enabled) }
                    },
                    onOpenPlayerButtonsSheet = { showPlayerButtonsSheet = true },
                    onOpenSpeedOptionsSheet = { showSpeedOptionsSheet = true },
                    onOpenProgressAvatarSheet = { showProgressAvatarSheet = true }
                )

                SettingsCategory.SECURITY -> securitySettingsItems(
                    settings = settings,
                    iconBg = iconBg,
                    iconTint = iconTint,
                    onToggleAppLock = { enabled ->
                        val activity = context.findActivity() as? FragmentActivity
                        val canAuth = activity != null && canAuthenticateAppLock(activity)
                        when (resolveAppLockToggleAction(enabled, canAuth)) {
                            AppLockToggleAction.SHOW_UNAVAILABLE ->
                                showLockUnavailableDialog = true

                            AppLockToggleAction.DISABLE_DIRECT -> scope.launch {
                                container.settingsStore.setAppLockEnabled(false)
                            }

                            AppLockToggleAction.REQUIRE_AUTH -> authenticateAppLock(
                                activity = activity!!,
                                title = resources.getString(R.string.app_lock_prompt_title),
                                subtitle = resources.getString(
                                    if (enabled) R.string.profile_app_lock
                                    else R.string.profile_app_lock_disable_verify
                                ),
                                onSuccess = {
                                    scope.launch {
                                        container.settingsStore.setAppLockEnabled(enabled)
                                    }
                                },
                                onError = { _, _ -> }
                            )
                        }
                    },
                    onOpenLockTimeoutSheet = { showLockTimeoutSheet = true },
                    onSetSecureScreenEnabled = { enabled ->
                        scope.launch { container.settingsStore.setSecureScreenEnabled(enabled) }
                    },
                    onSetFlipToExitEnabled = { enabled ->
                        scope.launch { container.settingsStore.setFlipToExitEnabled(enabled) }
                    }
                )

                SettingsCategory.BACKUP -> backupSettingsItems(
                    iconBg = iconBg,
                    iconTint = iconTint,
                    onExportData = {
                        scope.launch {
                            val counts = runCatching {
                                container.backupBundleRepository.inspectLocalBackup()
                            }.getOrNull()
                            if (counts != null) {
                                exportPreviewCounts = counts
                            } else {
                                snackbarHostState.showAppSnackbar(
                                    message = resources.getString(R.string.profile_export_failed),
                                    tone = SnackbarTone.Error
                                )
                            }
                        }
                    },
                    onImportData = {
                        importLauncher.launch(arrayOf("application/json"))
                    }
                )

                SettingsCategory.ADVANCED -> advancedSettingsItems(
                    settings = settings,
                    iconBg = iconBg,
                    iconTint = iconTint,
                    onToggleTpdbEnrichment = { enabled ->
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
                    },
                    onOpenTpdbTokenDialog = { showTpdbTokenDialog = true }
                )

                SettingsCategory.ABOUT -> aboutSettingsItems(
                    versionName = versionName,
                    iconBg = iconBg,
                    neutralTint = neutralTint,
                    onOpenDisclaimer = { showAboutDialog = true },
                    onOpenAboutSheet = { showAboutSheet = true }
                )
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
                        contentDescription = stringResource(R.string.common_back)
                    )
                }
            },
            title = {
                FloatingHeaderTitle(text = stringResource(titleRes))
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

    if (showDarkModeSheet) {
        DarkModeSheet(
            current = settings.darkMode,
            onDismiss = { showDarkModeSheet = false },
            onSelect = { mode ->
                scope.launch { container.settingsStore.setDarkMode(mode) }
                showDarkModeSheet = false
            }
        )
    }

    if (showBottomBarConfigSheet) {
        BottomBarConfigSheet(
            config = settings.bottomBarConfig,
            floatingNavBar = settings.floatingNavBar,
            onConfigChange = { next ->
                scope.launch { container.settingsStore.setBottomBarConfig(next) }
            },
            onDismiss = { showBottomBarConfigSheet = false }
        )
    }

    if (showLauncherIconSheet) {
        LauncherIconSheet(
            current = launcherIconStyle,
            onDismiss = { showLauncherIconSheet = false },
            onSelect = { target ->
                showLauncherIconSheet = false
                val changed = LauncherIconManager.apply(context, target)
                if (changed) {
                    launcherIconStyle = target
                    val label = resources.getString(target.labelRes)
                    scope.launch {
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(
                                R.string.profile_launcher_icon_switched,
                                label
                            ),
                            tone = SnackbarTone.Success
                        )
                    }
                }
            }
        )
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

    if (showSeekSensitivitySheet) {
        SeekSensitivitySheet(
            current = settings.seekGestureSensitivity,
            onDismiss = { showSeekSensitivitySheet = false },
            onSelect = { sensitivity ->
                scope.launch { container.settingsStore.setSeekGestureSensitivity(sensitivity) }
                showSeekSensitivitySheet = false
            }
        )
    }

    if (showDefaultQualitySheet) {
        DefaultVideoQualitySheet(
            current = settings.defaultVideoQuality,
            onSelect = { quality ->
                scope.launch { container.settingsStore.setDefaultVideoQuality(quality) }
                showDefaultQualitySheet = false
            },
            onDismiss = { showDefaultQualitySheet = false }
        )
    }

    if (showBufferSizeSheet) {
        VideoBufferSizeSheet(
            wifiBufferSize = settings.wifiBufferSize,
            cellularBufferSize = settings.cellularBufferSize,
            backBufferSize = settings.backBufferSize,
            onWifiBufferSizeChange = { size ->
                scope.launch { container.settingsStore.setWifiBufferSize(size) }
            },
            onCellularBufferSizeChange = { size ->
                scope.launch { container.settingsStore.setCellularBufferSize(size) }
            },
            onBackBufferSizeChange = { size ->
                scope.launch { container.settingsStore.setBackBufferSize(size) }
            },
            onDismiss = { showBufferSizeSheet = false }
        )
    }

    if (showPlayerButtonsSheet) {
        PlayerButtonsSheet(
            showSpeedButton = settings.showSpeedButton,
            showEpisodeButton = settings.showEpisodeButton,
            showTrackButton = settings.showTrackButton,
            onShowSpeedButtonChange = { enabled ->
                scope.launch { container.settingsStore.setShowSpeedButton(enabled) }
            },
            onShowEpisodeButtonChange = { enabled ->
                scope.launch { container.settingsStore.setShowEpisodeButton(enabled) }
            },
            onShowTrackButtonChange = { enabled ->
                scope.launch { container.settingsStore.setShowTrackButton(enabled) }
            },
            onDismiss = { showPlayerButtonsSheet = false }
        )
    }

    if (showSpeedOptionsSheet) {
        SpeedOptionsSheet(
            selectedSpeeds = settings.speedOptions,
            onSpeedsChange = { speeds ->
                scope.launch { container.settingsStore.setSpeedOptions(speeds) }
            },
            onDismiss = { showSpeedOptionsSheet = false }
        )
    }

    if (showProgressAvatarSheet) {
        ProgressBarAvatarSheet(
            enabled = settings.progressBarActressAvatarEnabled,
            avatarSizeDp = settings.progressBarActressAvatarSizeDp,
            dragZoomEnabled = settings.progressBarActressAvatarDragZoomEnabled,
            avatarBorderDp = settings.progressBarActressAvatarBorderDp,
            onEnabledChange = { enabled ->
                scope.launch { container.settingsStore.setProgressBarActressAvatarEnabled(enabled) }
            },
            onAvatarSizeDpChange = { sizeDp ->
                scope.launch { container.settingsStore.setProgressBarActressAvatarSizeDp(sizeDp) }
            },
            onDragZoomEnabledChange = { enabled ->
                scope.launch {
                    container.settingsStore.setProgressBarActressAvatarDragZoomEnabled(enabled)
                }
            },
            onAvatarBorderDpChange = { borderDp ->
                scope.launch {
                    container.settingsStore.setProgressBarActressAvatarBorderDp(borderDp)
                }
            },
            onDismiss = { showProgressAvatarSheet = false }
        )
    }

    exportPreviewCounts?.let { counts ->
        val exportWorkspaceNames = container.backupBundleRepository.exportWorkspaceIds()
            .map { workspaceDisplayName(it) }
            .joinToString("、")
        BackupSelectionDialog(
            mode = BackupSelectionMode.EXPORT,
            counts = counts,
            bundleNote = resources.getString(
                R.string.backup_export_all_spaces_note,
                exportWorkspaceNames
            ),
            onDismiss = { exportPreviewCounts = null },
            onConfirm = { selection ->
                exportPreviewCounts = null
                pendingExportSelection = selection
                exportLauncher.launch("123-backup-${LocalDate.now()}.json")
            }
        )
    }

    pendingImport?.let { state ->
        val importNote = buildString {
            if (state.preview.isBundle) {
                val names = state.preview.spaceCounts.keys
                    .sortedBy { if (it == com.av123.video.data.source.DEFAULT_WORKSPACE_ID) 0 else 1 }
                    .map { workspaceDisplayName(it) }
                    .joinToString("、")
                append(resources.getString(R.string.backup_import_bundle_spaces, names))
            } else {
                append(resources.getString(R.string.backup_import_legacy_note))
            }
            if (state.preview.skippedWorkspaceIds.isNotEmpty()) {
                val skippedNames = state.preview.skippedWorkspaceIds
                    .map { workspaceBackupDisplayName(it) }
                    .joinToString("、")
                append('\n')
                append(resources.getString(R.string.backup_import_skipped_spaces, skippedNames))
            }
        }
        BackupSelectionDialog(
            mode = BackupSelectionMode.IMPORT,
            counts = state.preview.counts,
            fileSizeBytes = state.preview.fileSizeBytes,
            exportedAt = state.preview.exportedAt,
            bundleNote = importNote,
            onDismiss = { pendingImport = null },
            onConfirm = { selection ->
                pendingImport = null
                // 放在进程级 appScope 中执行：离开设置页不会取消导入并打断头像落盘与数据库事务的原子性
                container.appScope.launch {
                    when (val result = container.backupBundleRepository.importJson(state.rawJson, selection)) {
                        is BackupImportResult.Success -> {
                            runCatchingCancellable {
                                container.videoRepository.reapplyAllActressOverridesAfterImport()
                            }
                            val skippedNotice = if (result.skippedWorkspaceIds.isNotEmpty()) {
                                resources.getString(
                                    R.string.backup_import_skipped_spaces,
                                    result.skippedWorkspaceIds
                                        .map { workspaceBackupDisplayName(it) }
                                        .joinToString("、")
                                )
                            } else {
                                null
                            }
                            backupSummary = BackupSummaryUiState(
                                mode = BackupSummaryMode.IMPORT,
                                counts = result.counts,
                                fileSizeBytes = result.fileSizeBytes,
                                selection = result.appliedSelection,
                                notice = skippedNotice
                            )
                        }
                        is BackupImportResult.Failure -> snackbarHostState.showAppSnackbar(
                            message = resources.getString(R.string.profile_import_failed, result.message),
                            tone = SnackbarTone.Error,
                            duration = SnackbarDuration.Long
                        )
                    }
                }
            }
        )
    }

    backupSummary?.let { summary ->
        BackupSummaryDialog(
            mode = summary.mode,
            counts = summary.counts,
            fileSizeBytes = summary.fileSizeBytes,
            selection = summary.selection,
            notice = summary.notice,
            onDismiss = { backupSummary = null }
        )
    }

    if (showAboutSheet) {
        AboutSheet(onDismiss = { showAboutSheet = false })
    }

    if (showAboutDialog) {
        AboutDisclaimerDialog(onDismiss = { showAboutDialog = false })
    }

    if (showLockUnavailableDialog) {
        LockUnavailableDialog(onDismiss = { showLockUnavailableDialog = false })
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

@Composable
internal fun ItemChevron() {
    Icon(
        AppIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun ValueChevronTrailing(value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Icon(
            AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
