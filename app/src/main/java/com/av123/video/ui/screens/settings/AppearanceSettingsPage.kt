package com.av123.video.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.LauncherIconManager
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.launch

/** 外观与交互：列表布局（自首页迁入）+ 深色模式 + 动态取色 + 悬浮底栏 + 触感反馈 + 桌面图标 */
@Composable
internal fun AppearanceSettingsContent(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()
    val settings by container.appSettingsState.collectAsStateWithLifecycle()
    val prefs = settings.settings

    var showDarkModeSheet by remember { mutableStateOf(false) }
    var showLauncherIconSheet by remember { mutableStateOf(false) }
    var launcherIconStyle by remember { mutableStateOf(LauncherIconManager.current(context)) }
    val resumeTick = rememberResumeTick()
    LaunchedEffect(resumeTick) {
        launcherIconStyle = LauncherIconManager.current(context)
    }

    val dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    SettingsPageColumn(modifier = modifier) {
        SettingsSection {
            VideoLayoutSettingBlock(
                current = prefs.videoLayout,
                onSelect = { layout ->
                    scope.launch { container.settingsStore.setVideoLayout(layout) }
                }
            )
            SettingsDivider()
            val darkIconColors = settingsItemIconColors()
            SettingsItem(
                icon = AppIcons.DarkMode,
                iconContainerColor = darkIconColors.first,
                iconTint = darkIconColors.second,
                title = stringResource(R.string.profile_dark_mode),
                subtitle = darkModeDesc(prefs.darkMode),
                trailing = { SettingsValueTrailing(darkModeLabel(prefs.darkMode)) },
                onClick = {
                    haptics.tick()
                    showDarkModeSheet = true
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Palette,
                iconContainerColor = darkIconColors.first,
                iconTint = darkIconColors.second,
                title = stringResource(R.string.profile_dynamic_color),
                subtitle = stringResource(
                    if (dynamicColorSupported) R.string.profile_dynamic_color_desc
                    else R.string.profile_dynamic_color_unsupported
                ),
                trailing = {
                    HapticSwitch(
                        checked = prefs.dynamicColor,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsStore.setDynamicColor(enabled) }
                        },
                        enabled = dynamicColorSupported
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.ViewAgendaOutlined,
                iconContainerColor = darkIconColors.first,
                iconTint = darkIconColors.second,
                title = stringResource(R.string.profile_floating_nav),
                subtitle = stringResource(R.string.profile_floating_nav_desc),
                trailing = {
                    HapticSwitch(
                        checked = prefs.floatingNavBar,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsStore.setFloatingNavBar(enabled) }
                        }
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.Stars,
                iconContainerColor = darkIconColors.first,
                iconTint = darkIconColors.second,
                title = stringResource(R.string.profile_haptics_title),
                subtitle = stringResource(R.string.profile_haptics_desc),
                trailing = {
                    HapticSwitch(
                        checked = prefs.hapticsEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsStore.setHapticsEnabled(enabled) }
                        },
                        forceFeedback = true
                    )
                }
            )
            SettingsDivider()
            SettingsItem(
                icon = AppIcons.ImageOutline,
                iconContainerColor = darkIconColors.first,
                iconTint = darkIconColors.second,
                title = stringResource(R.string.profile_launcher_icon),
                trailing = { SettingsValueTrailing(stringResource(launcherIconStyle.labelRes)) },
                onClick = {
                    haptics.tick()
                    showLauncherIconSheet = true
                }
            )
        }
    }

    if (showDarkModeSheet) {
        DarkModeSheet(
            current = prefs.darkMode,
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

/** 列表布局选择：上方图标+说明，下方整宽两段式 SegmentedButton，当前模式一目了然 */
@Composable
private fun VideoLayoutSettingBlock(
    current: VideoLayout,
    onSelect: (VideoLayout) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val iconColors = settingsItemIconColors()
    val options = listOf(
        Triple(VideoLayout.GRID, AppIcons.GridView, stringResource(R.string.profile_video_layout_grid)),
        Triple(VideoLayout.LIST, AppIcons.ViewAgendaOutlined, stringResource(R.string.profile_video_layout_list))
    )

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
                    .background(iconColors.first),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.GridView,
                    contentDescription = null,
                    tint = iconColors.second,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.profile_video_layout),
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.profile_video_layout_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (layout, icon, label) ->
                SegmentedButton(
                    selected = current == layout,
                    onClick = {
                        if (current != layout) {
                            haptics.tick()
                            onSelect(layout)
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = options.size
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
