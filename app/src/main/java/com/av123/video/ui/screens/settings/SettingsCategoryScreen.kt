package com.av123.video.ui.screens.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.data.repository.BackupImportResult
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeLabel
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 设置二级分类详情页：
 * 全量承载 6 大分类共 25 项设置（含从首页迁入的列表布局可视化切换器）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsCategoryScreen(
    category: SettingsCategory,
    onBack: () -> Unit,
    workspaceName: String = stringResource(R.string.workspace_default_name)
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

    val resumeTick = rememberResumeTick()
    LaunchedEffect(resumeTick) {
        launcherIconStyle = LauncherIconManager.current(context)
    }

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

    Scaffold(
        snackbarHost = {
            AppSnackbarHost(
                snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(titleRes)) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        }
                    ) {
                        Icon(
                            AppIcons.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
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
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            when (category) {
                SettingsCategory.APPEARANCE -> {
                    item {
                        VideoLayoutPickerCard(
                            current = settings.videoLayout,
                            onSelect = { next ->
                                if (next != settings.videoLayout) {
                                    haptics.tick()
                                    scope.launch { container.settingsStore.setVideoLayout(next) }
                                }
                            }
                        )
                    }
                    item {
                        SettingsSection(title = stringResource(R.string.settings_group_global)) {
                            SettingsItem(
                                icon = AppIcons.DarkMode,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_dark_mode),
                                trailing = {
                                    ValueChevronTrailing(darkModeLabel(settings.darkMode))
                                },
                                onClick = { showDarkModeSheet = true }
                            )
                            SettingsDivider()
                            SettingsItem(
                                icon = AppIcons.Palette,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                icon = AppIcons.ImageOutline,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_launcher_icon),
                                trailing = {
                                    ValueChevronTrailing(stringResource(launcherIconStyle.labelRes))
                                },
                                onClick = { showLauncherIconSheet = true }
                            )
                        }
                    }
                }

                SettingsCategory.PLAYBACK -> {
                    item {
                        SettingsSection(title = stringResource(R.string.settings_cat_playback)) {
                            SettingsItem(
                                icon = AppIcons.PictureInPictureAlt,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_seek_sensitivity),
                                subtitle = seekGestureSensitivityDesc(settings.seekGestureSensitivity),
                                trailing = {
                                    ValueChevronTrailing(
                                        seekGestureSensitivityLabel(settings.seekGestureSensitivity)
                                    )
                                },
                                onClick = { showSeekSensitivitySheet = true }
                            )
                            SettingsDivider()
                            SettingsItem(
                                icon = AppIcons.Router,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_buffer_size),
                                subtitle = stringResource(
                                    R.string.profile_buffer_size_summary,
                                    videoBufferSizeLabel(settings.wifiBufferSize),
                                    videoBufferSizeLabel(settings.cellularBufferSize),
                                    videoBackBufferSizeLabel(settings.backBufferSize)
                                ),
                                trailing = { ItemChevron() },
                                onClick = { showBufferSizeSheet = true }
                            )
                            SettingsDivider()
                            SettingsItem(
                                icon = AppIcons.Timer,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_player_buttons),
                                subtitle = when (visibleButtonLabels.size) {
                                    3 -> stringResource(R.string.profile_player_buttons_all)
                                    0 -> stringResource(R.string.profile_player_buttons_none)
                                    else -> visibleButtonLabels.joinToString(" · ")
                                },
                                trailing = { ItemChevron() },
                                onClick = { showPlayerButtonsSheet = true }
                            )
                            SettingsDivider()
                            SettingsItem(
                                icon = AppIcons.PlaylistPlay,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_speed_options),
                                subtitle = settings.speedOptions.joinToString(" · ") {
                                    "${formatPlaybackSpeed(it)}x"
                                },
                                trailing = { ItemChevron() },
                                onClick = { showSpeedOptionsSheet = true }
                            )
                            SettingsDivider()
                            val borderLabel = formatAvatarBorderDpLabel(
                                borderDp = settings.progressBarActressAvatarBorderDp,
                                noneLabel = stringResource(R.string.profile_progress_avatar_border_none)
                            )
                            SettingsItem(
                                icon = AppIcons.Person,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                trailing = { ItemChevron() },
                                onClick = { showProgressAvatarSheet = true }
                            )
                        }
                    }
                }

                SettingsCategory.SECURITY -> {
                    item {
                        SettingsSection(title = stringResource(R.string.settings_cat_security)) {
                            SettingsItem(
                                icon = AppIcons.Lock,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                    iconContainerColor = iconBg,
                                    iconTint = iconTint,
                                    title = stringResource(R.string.profile_app_lock_relock),
                                    subtitle = appLockTimeoutLabel(settings.appLockTimeout),
                                    trailing = { ItemChevron() },
                                    onClick = { showLockTimeoutSheet = true }
                                )
                            }
                            SettingsDivider()
                            SettingsItem(
                                icon = AppIcons.VisibilityOff,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                }

                SettingsCategory.BACKUP -> {
                    item {
                        SettingsSection(
                            title = stringResource(R.string.settings_group_workspace, workspaceName)
                        ) {
                            SettingsItem(
                                icon = AppIcons.FileUpload,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_export_data),
                                subtitle = stringResource(R.string.profile_export_data_desc),
                                trailing = { ItemChevron() },
                                onClick = {
                                    exportLauncher.launch("123-backup-${LocalDate.now()}.json")
                                }
                            )
                            SettingsDivider()
                            SettingsItem(
                                icon = AppIcons.FileDownload,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_import_data),
                                subtitle = stringResource(R.string.profile_import_data_desc),
                                trailing = { ItemChevron() },
                                onClick = { showImportConfirm = true }
                            )
                        }
                    }
                }

                SettingsCategory.ADVANCED -> {
                    item {
                        SettingsSection(
                            title = stringResource(R.string.settings_group_workspace, workspaceName)
                        ) {
                            SettingsItem(
                                icon = AppIcons.Public,
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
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
                                                        message = resources.getString(
                                                            R.string.profile_tpdb_enabled_need_token
                                                        ),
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
                                iconContainerColor = iconBg,
                                iconTint = iconTint,
                                title = stringResource(R.string.profile_tpdb_token),
                                subtitle = if (settings.tpdbApiToken.isBlank()) {
                                    stringResource(R.string.profile_tpdb_token_empty)
                                } else {
                                    maskTpdbToken(settings.tpdbApiToken)
                                },
                                trailing = { ItemChevron() },
                                onClick = { showTpdbTokenDialog = true }
                            )
                        }
                    }
                }

                SettingsCategory.ABOUT -> {
                    item {
                        SettingsSection(title = stringResource(R.string.settings_cat_about)) {
                            SettingsItem(
                                icon = AppIcons.DescriptionOutline,
                                iconContainerColor = iconBg,
                                iconTint = neutralTint,
                                title = stringResource(R.string.about_disclaimer),
                                trailing = { ItemChevron() },
                                onClick = { showAboutDialog = true }
                            )
                            SettingsDivider()
                            SettingsItem(
                                icon = AppIcons.Info,
                                iconContainerColor = iconBg,
                                iconTint = neutralTint,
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
        BackupImportConfirmDialog(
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
private fun ItemChevron() {
    Icon(
        AppIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ValueChevronTrailing(value: String) {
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
