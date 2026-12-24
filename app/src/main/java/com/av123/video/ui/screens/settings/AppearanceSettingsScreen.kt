package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.LauncherIconManager
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

/** 外观与交互设置子页：列表布局、深色模式、动态取色、悬浮底栏、触感反馈、桌面图标 */
@Composable
fun AppearanceSettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val dynamicColorSupported = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    var showDarkModeSheet by remember { mutableStateOf(false) }
    var showLauncherIconSheet by remember { mutableStateOf(false) }
    var launcherIconStyle by remember { mutableStateOf(LauncherIconManager.current(context)) }

    SettingsPageScaffold(
        title = stringResource(R.string.settings_category_appearance),
        onBack = onBack,
        snackbarHostState = snackbarHostState
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = settingsPageContentPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                SettingsSection(title = stringResource(R.string.settings_section_layout)) {
                    LayoutModeRow(
                        layout = settings.videoLayout,
                        onSelect = { layout ->
                            scope.launch { container.settingsStore.setVideoLayout(layout) }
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
                }
            }

            item {
                SettingsSection(title = stringResource(R.string.settings_section_interaction)) {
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
}

/** 列表布局设置项：图标 + 标题说明 + 双段等宽选择器（网格 / 单列） */
@Composable
private fun LayoutModeRow(
    layout: VideoLayout,
    onSelect: (VideoLayout) -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(AppShapes.Medium)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.GridView,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_layout_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.settings_layout_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LayoutModeOption(
                selected = layout == VideoLayout.GRID,
                icon = AppIcons.GridView,
                label = stringResource(R.string.settings_layout_grid),
                onClick = {
                    haptics.tick()
                    onSelect(VideoLayout.GRID)
                },
                modifier = Modifier.weight(1f)
            )
            LayoutModeOption(
                selected = layout == VideoLayout.LIST,
                icon = AppIcons.ViewAgendaOutlined,
                label = stringResource(R.string.settings_layout_list),
                onClick = {
                    haptics.tick()
                    onSelect(VideoLayout.LIST)
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun LayoutModeOption(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) scheme.primaryContainer else scheme.surfaceVariant.copy(alpha = 0.55f),
        animationSpec = Motion.MorphColorSpring,
        label = "layoutOptionContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        animationSpec = Motion.MorphColorSpring,
        label = "layoutOptionContent"
    )
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(AppShapes.Medium)
            .background(containerColor)
            .then(
                if (selected) {
                    Modifier.border(1.dp, scheme.primary, AppShapes.Medium)
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1
        )
    }
}
