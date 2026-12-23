package com.av123.video.ui.screens.profile

import com.av123.video.ui.icons.AppIcons

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.ui.screens.about.AboutSheet
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.prefs.DarkMode
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.data.repository.BackupImportResult
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeLabel
import com.av123.video.ui.lock.AppLockToggleAction
import com.av123.video.ui.lock.authenticateAppLock
import com.av123.video.ui.lock.canAuthenticateAppLock
import com.av123.video.ui.lock.resolveAppLockToggleAction
import com.av123.video.ui.util.LauncherIconManager
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.appVersionName
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.formatWatchDurationMs
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import androidx.fragment.app.FragmentActivity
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
                SettingsSection(
                    title = stringResource(R.string.profile_group_data),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    SettingsItem(
                        icon = AppIcons.Favorite,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_my_favorites),
                        subtitle = stringResource(
                            R.string.profile_my_favorites_subtitle, favoriteCount
                        ),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = onOpenFavorites
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Stars,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_my_followed),
                        subtitle = stringResource(
                            R.string.profile_my_followed_subtitle, followedCount
                        ),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = onOpenFollowed
                    )
                    SettingsDivider()
                    val (offlineCount, offlineBytes) = offlineStats
                    val downloadsSubtitle = when {
                        activeDownloadCount > 0 && offlineCount > 0 -> stringResource(
                            R.string.profile_downloads_subtitle_both,
                            activeDownloadCount,
                            offlineCount,
                            formatCacheSize(offlineBytes)
                        )
                        activeDownloadCount > 0 -> stringResource(
                            R.string.profile_downloads_subtitle_active,
                            activeDownloadCount
                        )
                        offlineCount > 0 -> stringResource(
                            R.string.profile_downloads_subtitle_offline,
                            offlineCount,
                            formatCacheSize(offlineBytes)
                        )
                        else -> stringResource(R.string.profile_downloads_subtitle_empty)
                    }
                    SettingsItem(
                        icon = AppIcons.FileDownload,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_downloads_title),
                        subtitle = downloadsSubtitle,
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = onOpenDownloads
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.QueryStats,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_watch_stats),
                        subtitle = stringResource(
                            R.string.profile_watch_stats_subtitle,
                            formatWatchDurationMs(todayWatchMs)
                        ),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = onOpenStats
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Cloud,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_data_source),
                        subtitle = stringResource(R.string.profile_data_source_value),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = onOpenDiagnostics
                    )
                }
            }

            // —— 数据与备份 ——
            item {
                SettingsSection(
                    title = stringResource(R.string.profile_group_data_management),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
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
                        onClick = {
                            exportLauncher.launch("123-backup-${LocalDate.now()}.json")
                        }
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
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.CleaningServices,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.storage_title),
                        subtitle = if (cacheSummary != null) {
                            stringResource(R.string.profile_cache_size, cacheSummary)
                        } else {
                            stringResource(R.string.profile_cache_computing)
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = onOpenStorage
                    )
                }
            }

            // —— 隐私与安全 ——
            item {
                SettingsSection(
                    title = stringResource(R.string.profile_group_security),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    SettingsItem(
                        icon = AppIcons.Lock,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_app_lock),
                        subtitle = stringResource(R.string.profile_app_lock_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.appLockEnabled,
                                onCheckedChange = { enabled ->
                                    val activity =
                                        context.findActivity() as? FragmentActivity
                                    val canAuth =
                                        activity != null && canAuthenticateAppLock(activity)
                                    when (resolveAppLockToggleAction(enabled, canAuth)) {
                                        AppLockToggleAction.SHOW_UNAVAILABLE ->
                                            showLockUnavailableDialog = true

                                        AppLockToggleAction.DISABLE_DIRECT -> scope.launch {
                                            container.settingsStore.setAppLockEnabled(false)
                                        }

                                        AppLockToggleAction.REQUIRE_AUTH -> authenticateAppLock(
                                            activity = activity!!,
                                            title = resources.getString(
                                                R.string.app_lock_prompt_title
                                            ),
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
                                }
                            )
                        }
                    )
                    if (settings.appLockEnabled) {
                        SettingsDivider()
                        SettingsItem(
                            icon = AppIcons.Timer,
                            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                            title = stringResource(R.string.profile_app_lock_relock),
                            subtitle = appLockTimeoutLabel(settings.appLockTimeout),
                            trailing = {
                                Icon(
                                    AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = { showLockTimeoutSheet = true }
                        )
                    }
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.VisibilityOff,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_secure_screen),
                        subtitle = stringResource(R.string.profile_secure_screen_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.secureScreenEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setSecureScreenEnabled(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.PhoneAndroid,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_flip_to_exit),
                        subtitle = stringResource(R.string.profile_flip_to_exit_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.flipToExitEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setFlipToExitEnabled(enabled)
                                    }
                                }
                            )
                        }
                    )
                }
            }

            // —— 外观 ——
            item {
                SettingsSection(
                    title = stringResource(R.string.profile_group_appearance),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    SettingsItem(
                        icon = AppIcons.Palette,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_dynamic_color),
                        subtitle = if (dynamicColorSupported) {
                            stringResource(R.string.profile_dynamic_color_desc)
                        } else {
                            stringResource(R.string.profile_dynamic_color_unsupported)
                        },
                        trailing = {
                            HapticSwitch(
                                checked = settings.dynamicColor && dynamicColorSupported,
                                enabled = dynamicColorSupported,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setDynamicColor(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.ViewAgenda,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_floating_nav),
                        subtitle = stringResource(R.string.profile_floating_nav_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.floatingNavBar,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setFloatingNavBar(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.PhoneAndroid,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_haptics_title),
                        subtitle = stringResource(R.string.profile_haptics_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.hapticsEnabled,
                                forceFeedback = true,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setHapticsEnabled(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.DarkMode,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_dark_mode),
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = darkModeLabel(settings.darkMode),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        onClick = { showDarkModeSheet = true }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.ImageOutline,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_launcher_icon),
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(launcherIconStyle.labelRes),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        onClick = { showLauncherIconSheet = true }
                    )
                }
            }

            // —— 播放 ——
            item {
                SettingsSection(
                    title = stringResource(R.string.profile_group_playback),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    SettingsItem(
                        icon = AppIcons.PictureInPictureAlt,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_pip),
                        subtitle = stringResource(R.string.profile_pip_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.pipEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setPipEnabled(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.PlaylistPlay,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_auto_next),
                        subtitle = stringResource(R.string.profile_auto_next_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.autoPlayNext,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setAutoPlayNext(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.SettingsEthernet,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_seek_sensitivity),
                        subtitle = seekGestureSensitivityDesc(settings.seekGestureSensitivity),
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = seekGestureSensitivityLabel(settings.seekGestureSensitivity),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        onClick = { showSeekSensitivitySheet = true }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Router,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_buffer_size),
                        subtitle = stringResource(
                            R.string.profile_buffer_size_summary,
                            videoBufferSizeLabel(settings.wifiBufferSize),
                            videoBufferSizeLabel(settings.cellularBufferSize),
                            videoBackBufferSizeLabel(settings.backBufferSize)
                        ),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showBufferSizeSheet = true }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Timer,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_show_buffer_health),
                        subtitle = stringResource(R.string.profile_show_buffer_health_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.showBufferHealth,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setShowBufferHealth(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Wifi,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_show_fullscreen_network_speed),
                        subtitle = stringResource(R.string.profile_show_fullscreen_network_speed_desc),
                        trailing = {
                            HapticSwitch(
                                checked = settings.showFullscreenNetworkSpeed,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        container.settingsStore.setShowFullscreenNetworkSpeed(enabled)
                                    }
                                }
                            )
                        }
                    )
                    SettingsDivider()
                    val visibleButtonLabels = buildList {
                        if (settings.showSpeedButton) add(stringResource(R.string.player_speed_title))
                        if (settings.showEpisodeButton) add(stringResource(R.string.player_episodes))
                        if (settings.showTrackButton) add(stringResource(R.string.player_track_title))
                    }
                    SettingsItem(
                        icon = AppIcons.ViewAgendaOutlined,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.profile_player_buttons),
                        subtitle = when (visibleButtonLabels.size) {
                            3 -> stringResource(R.string.profile_player_buttons_all)
                            0 -> stringResource(R.string.profile_player_buttons_none)
                            else -> visibleButtonLabels.joinToString(" · ")
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showPlayerButtonsSheet = true }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.PlaylistPlay,
                        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.profile_speed_options),
                        subtitle = settings.speedOptions.joinToString(" · ") {
                            "${formatPlaybackSpeed(it)}x"
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showSpeedOptionsSheet = true }
                    )
                    SettingsDivider()
                    val borderLabel = formatAvatarBorderDpLabel(
                        borderDp = settings.progressBarActressAvatarBorderDp,
                        noneLabel = stringResource(R.string.profile_progress_avatar_border_none)
                    )
                    SettingsItem(
                        icon = AppIcons.Person,
                        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.profile_progress_avatar_title),
                        subtitle = when {
                            !settings.progressBarActressAvatarEnabled ->
                                stringResource(R.string.profile_progress_avatar_summary_off)
                            settings.progressBarActressAvatarDragZoomEnabled ->
                                stringResource(
                                    R.string.profile_progress_avatar_summary_on_zoom,
                                    settings.progressBarActressAvatarSizeDp,
                                    borderLabel
                                )
                            else ->
                                stringResource(
                                    R.string.profile_progress_avatar_summary_on,
                                    settings.progressBarActressAvatarSizeDp,
                                    borderLabel
                                )
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showProgressAvatarSheet = true }
                    )
                }
            }

            // —— 网络与高级 ——
            item {
                SettingsSection(
                    title = stringResource(R.string.profile_group_network_advanced),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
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
                                                message = resources.getString(R.string.profile_tpdb_enabled_need_token),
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

            // —— 关于 ——
            item {
                SettingsSection(
                    title = stringResource(R.string.profile_group_about),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    // 免责声明在前，版本在后
                    SettingsItem(
                        icon = AppIcons.DescriptionOutline,
                        iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        title = stringResource(R.string.about_disclaimer),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showAboutDialog = true }
                    )
                    SettingsItem(
                        icon = AppIcons.Info,
                        iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        title = stringResource(R.string.profile_about_version),
                        trailing = {
                            Text(
                                text = "v$versionName",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = { showAboutSheet = true }
                    )
                }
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
        AppAlertDialog(
            onDismissRequest = { showImportConfirm = false },
            title = { Text(stringResource(R.string.profile_import_confirm_title)) },
            text = { Text(stringResource(R.string.profile_import_confirm_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showImportConfirm = false
                        importLauncher.launch(arrayOf("application/json"))
                    }
                ) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showAboutSheet) {
        AboutSheet(onDismiss = { showAboutSheet = false })
    }

    if (showAboutDialog) {
        AppAlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = { Text(stringResource(R.string.about_disclaimer)) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(
                        R.string.about_disclaimer_scope_title to
                            R.string.about_disclaimer_scope_body,
                        R.string.about_disclaimer_content_title to
                            R.string.about_disclaimer_content_body,
                        R.string.about_disclaimer_data_title to
                            R.string.about_disclaimer_data_body,
                        R.string.about_disclaimer_liability_title to
                            R.string.about_disclaimer_liability_body
                    ).forEach { (titleRes, bodyRes) ->
                        Text(
                            text = stringResource(titleRes),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(bodyRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text(stringResource(R.string.profile_about_dialog_got_it))
                }
            }
        )
    }

    // 设备没有任何锁屏/生物凭据时开启应用锁：弹说明并保持关闭
    if (showLockUnavailableDialog) {
        AppAlertDialog(
            onDismissRequest = { showLockUnavailableDialog = false },
            title = { Text(stringResource(R.string.app_lock_no_credential)) },
            text = {
                Text(
                    text = stringResource(R.string.app_lock_no_credential_msg),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = { showLockUnavailableDialog = false }) {
                    Text(stringResource(R.string.app_lock_no_credential_got_it))
                }
            }
        )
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

internal fun maskTpdbToken(token: String): String {
    val trimmed = token.trim()
    if (trimmed.isBlank()) return ""
    if (trimmed.length <= 8) return "•".repeat(trimmed.length)
    return "${trimmed.take(4)}••••${trimmed.takeLast(4)}"
}

@Composable
private fun TpdbTokenDialog(
    initialToken: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(initialToken) { mutableStateOf(initialToken) }
    var visible by remember { mutableStateOf(false) }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_tpdb_token)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.profile_tpdb_token_dialog_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.profile_tpdb_token_placeholder)) },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        androidx.compose.material3.IconButton(onClick = { visible = !visible }) {
                            Icon(
                                imageVector = if (visible) AppIcons.VisibilityOff else AppIcons.VisibilityOutline,
                                contentDescription = null
                            )
                        }
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            Row {
                if (draft.isNotBlank()) {
                    TextButton(onClick = { onSave("") }) {
                        Text(stringResource(R.string.common_clear))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        }
    )
}

/**
 * 设置开关统一带一次轻反馈：开关属于会改变行为的操作。
 *
 * [forceFeedback] 只给「触感反馈」开关自身用：关闭的那一刻仍要给出一次确认，
 * 开启的那一刻设置还没生效也要有反馈。其余开关必须走 `tick()` 尊重全局开关，
 * 否则用户关掉触感后，改任何设置都还在震。
 */
@Composable
private fun HapticSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
    forceFeedback: Boolean = false
) {
    val haptics = rememberAppHaptics()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { callback ->
            { value ->
                if (forceFeedback) haptics.tickForced() else haptics.tick()
                callback(value)
            }
        },
        enabled = enabled
    )
}
