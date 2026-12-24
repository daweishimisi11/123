package com.av123.video.ui.screens.profile

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.repository.BackupImportResult
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.lock.AppLockToggleAction
import com.av123.video.ui.lock.authenticateAppLock
import com.av123.video.ui.lock.canAuthenticateAppLock
import com.av123.video.ui.lock.resolveAppLockToggleAction
import com.av123.video.ui.screens.about.AboutSheet
import com.av123.video.ui.screens.settings.AboutDisclaimerDialog
import com.av123.video.ui.screens.settings.AboutSettingsSection
import com.av123.video.ui.screens.settings.AdvancedSettingsSection
import com.av123.video.ui.screens.settings.AppearanceSettingsSection
import com.av123.video.ui.screens.settings.AppLockTimeoutSheet
import com.av123.video.ui.screens.settings.BackupSettingsSection
import com.av123.video.ui.screens.settings.ContentDataSettingsSection
import com.av123.video.ui.screens.settings.DarkModeSheet
import com.av123.video.ui.screens.settings.ImportConfirmDialog
import com.av123.video.ui.screens.settings.LauncherIconSheet
import com.av123.video.ui.screens.settings.LockUnavailableDialog
import com.av123.video.ui.screens.settings.PlaybackSettingsSection
import com.av123.video.ui.screens.settings.PlayerButtonsSheet
import com.av123.video.ui.screens.settings.ProfileSettingsSectionActions
import com.av123.video.ui.screens.settings.ProfileSettingsSectionState
import com.av123.video.ui.screens.settings.ProgressBarAvatarSheet
import com.av123.video.ui.screens.settings.SecuritySettingsSection
import com.av123.video.ui.screens.settings.SeekSensitivitySheet
import com.av123.video.ui.screens.settings.SpeedOptionsSheet
import com.av123.video.ui.screens.settings.TpdbTokenDialog
import com.av123.video.ui.screens.settings.VideoBufferSizeSheet
import com.av123.video.ui.util.LauncherIconManager
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.appVersionName
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onOpenFavorites: () -> Unit,
    onOpenFollowed: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenStorage: () -> Unit,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings
    val historyCount by container.historyRepository.recordCount
        .collectAsStateWithLifecycle(initialValue = 0)
    val favoriteCount by container.favoriteRepository.favoriteCount
        .collectAsStateWithLifecycle(initialValue = 0)
    val followedCount by container.followedActressRepository.actressCount
        .collectAsStateWithLifecycle(initialValue = 0)
    // 今日观看墙钟时长：统计入口副标题实时刷新（Room Flow）
    val todayWatchMs by container.historyRepository.observeDayPlayMs()
        .collectAsStateWithLifecycle(initialValue = 0L)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val floatingNavBar = settings.floatingNavBar
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var showDarkModeSheet by remember { mutableStateOf(false) }
    var showLauncherIconSheet by remember { mutableStateOf(false) }
    var launcherIconStyle by remember { mutableStateOf(LauncherIconManager.current(context)) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showAboutSheet by remember { mutableStateOf(false) }
    var showLockUnavailableDialog by remember { mutableStateOf(false) }
    var showLockTimeoutSheet by remember { mutableStateOf(false) }
    var showSeekSensitivitySheet by remember { mutableStateOf(false) }
    var showBufferSizeSheet by remember { mutableStateOf(false) }
    var showPlayerButtonsSheet by remember { mutableStateOf(false) }
    var showSpeedOptionsSheet by remember { mutableStateOf(false) }
    var showProgressAvatarSheet by remember { mutableStateOf(false) }
    var showImportConfirm by remember { mutableStateOf(false) }
    var showTpdbTokenDialog by remember { mutableStateOf(false) }
    var cacheSizeBytes by remember { mutableStateOf<Long?>(null) }
    var offlineStats by remember { mutableStateOf(0 to 0L) }
    val offlineTasks by container.offlineDownloadManager.tasks.collectAsStateWithLifecycle()
    val offlineRevision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()
    val activeDownloadCount = remember(offlineTasks) {
        offlineTasks.values.count {
            it.status == OfflineDownloadStatus.DOWNLOADING ||
                it.status == OfflineDownloadStatus.PAUSED ||
                it.status == OfflineDownloadStatus.FAILED
        }
    }
    // 从存储空间页清完缓存退回时，副标题的体积要跟着更新
    val resumeTick = rememberResumeTick()

    LaunchedEffect(resumeTick, offlineRevision) {
        launcherIconStyle = LauncherIconManager.current(context)
        // 首次加载立即执行；下载进度/批量清理触发的连续刷新合并防抖 300ms
        if (cacheSizeBytes != null) {
            kotlinx.coroutines.delay(300L)
        }
        cacheSizeBytes = runCatching { container.cacheManager.sizeBytes() }.getOrNull()
        offlineStats = runCatching {
            val items = container.cacheManager.mediaVideos()
                .filter { it.isPinned || it.offlineBytes > 0L }
            items.size to items.sumOf { it.bytes }
        }.getOrDefault(0 to 0L)
    }
    val cacheSummary = cacheSizeBytes?.let { formatCacheSize(it) }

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

    val dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val versionName = remember(context) { context.appVersionName() }

    val sectionState = ProfileSettingsSectionState(
        settings = settings,
        favoriteCount = favoriteCount,
        followedCount = followedCount,
        todayWatchMs = todayWatchMs,
        activeDownloadCount = activeDownloadCount,
        offlineStats = offlineStats,
        cacheSummary = cacheSummary,
        dynamicColorSupported = dynamicColorSupported,
        launcherIconStyle = launcherIconStyle,
        versionName = versionName
    )
    val sectionActions = ProfileSettingsSectionActions(
        onOpenFavorites = onOpenFavorites,
        onOpenFollowed = onOpenFollowed,
        onOpenDownloads = onOpenDownloads,
        onOpenStats = onOpenStats,
        onOpenDiagnostics = onOpenDiagnostics,
        onOpenStorage = onOpenStorage,
        onExport = { exportLauncher.launch("123-backup-${LocalDate.now()}.json") },
        onImportClick = { showImportConfirm = true },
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
                    // 取消/失败：开关保持原状态（不乐观更新）
                    onError = { _, _ -> }
                )
            }
        },
        onShowLockTimeoutSheet = { showLockTimeoutSheet = true },
        onSecureScreenChange = { enabled ->
            scope.launch { container.settingsStore.setSecureScreenEnabled(enabled) }
        },
        onFlipToExitChange = { enabled ->
            scope.launch { container.settingsStore.setFlipToExitEnabled(enabled) }
        },
        onDynamicColorChange = { enabled ->
            scope.launch { container.settingsStore.setDynamicColor(enabled) }
        },
        onFloatingNavChange = { enabled ->
            scope.launch { container.settingsStore.setFloatingNavBar(enabled) }
        },
        onHapticsChange = { enabled ->
            scope.launch { container.settingsStore.setHapticsEnabled(enabled) }
        },
        onShowDarkModeSheet = { showDarkModeSheet = true },
        onShowLauncherIconSheet = { showLauncherIconSheet = true },
        onPipChange = { enabled ->
            scope.launch { container.settingsStore.setPipEnabled(enabled) }
        },
        onAutoPlayNextChange = { enabled ->
            scope.launch { container.settingsStore.setAutoPlayNext(enabled) }
        },
        onShowSeekSensitivitySheet = { showSeekSensitivitySheet = true },
        onShowBufferSizeSheet = { showBufferSizeSheet = true },
        onShowBufferHealthChange = { enabled ->
            scope.launch { container.settingsStore.setShowBufferHealth(enabled) }
        },
        onShowFullscreenNetworkSpeedChange = { enabled ->
            scope.launch { container.settingsStore.setShowFullscreenNetworkSpeed(enabled) }
        },
        onShowPlayerButtonsSheet = { showPlayerButtonsSheet = true },
        onShowSpeedOptionsSheet = { showSpeedOptionsSheet = true },
        onShowProgressAvatarSheet = { showProgressAvatarSheet = true },
        onTpdbEnrichmentChange = { enabled ->
            scope.launch {
                container.settingsStore.setTpdbEnrichmentEnabled(enabled)
                if (enabled && settings.tpdbApiToken.isBlank()) {
                    snackbarHostState.showAppSnackbar(
                        message = resources.getString(R.string.profile_tpdb_enabled_need_token),
                        tone = SnackbarTone.Neutral
                    )
                }
            }
        },
        onShowTpdbTokenDialog = { showTpdbTokenDialog = true },
        onShowAboutDialog = { showAboutDialog = true },
        onShowAboutSheet = { showAboutSheet = true }
    )

    Scaffold(
        snackbarHost = {
            AppSnackbarHost(
                snackbarHostState,
                modifier = Modifier.padding(
                    bottom = LocalBottomBarInset.current + if (floatingNavBar) navBarBottom else 0.dp
                )
            )
        },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.profile_title),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        val listState = rememberLazyListState()
        // 重复点击底部 Tab：回到顶部
        ScrollToTopOnTickEffect(
            scrollToTopTick = scrollToTopTick,
            onScrollToTop = { listState.scrollToItem(0) }
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                top = 8.dp,
                bottom = 32.dp + LocalBottomBarInset.current
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // —— 用户信息头部卡片 ——
            item {
                ProfileHeader(
                    historyCount = historyCount,
                    favoriteCount = favoriteCount,
                    followedCount = followedCount,
                    onOpenHistory = onOpenHistory,
                    onOpenFavorites = onOpenFavorites,
                    onOpenFollowed = onOpenFollowed,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            // —— 内容与数据 ——
            item {
                ContentDataSettingsSection(state = sectionState, actions = sectionActions)
            }

            // —— 数据与备份 ——
            item {
                BackupSettingsSection(state = sectionState, actions = sectionActions)
            }

            // —— 隐私与安全 ——
            item {
                SecuritySettingsSection(state = sectionState, actions = sectionActions)
            }

            // —— 外观 ——
            item {
                AppearanceSettingsSection(state = sectionState, actions = sectionActions)
            }

            // —— 播放 ——
            item {
                PlaybackSettingsSection(state = sectionState, actions = sectionActions)
            }

            // —— 网络与高级 ——
            item {
                AdvancedSettingsSection(state = sectionState, actions = sectionActions)
            }

            // —— 关于 ——
            item {
                AboutSettingsSection(state = sectionState, actions = sectionActions)
            }
        }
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

    if (showImportConfirm) {
        ImportConfirmDialog(
            onDismiss = { showImportConfirm = false },
            onConfirm = {
                showImportConfirm = false
                importLauncher.launch(arrayOf("application/json"))
            }
        )
    }

    if (showAboutSheet) {
        AboutSheet(onDismiss = { showAboutSheet = false })
    }

    if (showAboutDialog) {
        AboutDisclaimerDialog(onDismiss = { showAboutDialog = false })
    }

    // 设备没有任何锁屏/生物凭据时开启应用锁：弹说明并保持关闭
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
