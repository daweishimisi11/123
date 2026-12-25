package com.av123.video.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.av123.video.ui.components.FLOATING_HEADER_BAR_HEIGHT
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.GlassIconButton
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.appVersionName
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 设置总览页：按「通用设置 / 数据与接口 / 其他」三组呈现 6 个二级分类入口，
 * 每项副标题动态反映当前真实配置值；备份与外部接口均按全局共用展示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenCategory: (SettingsCategory) -> Unit
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings
    val versionName = remember(context) { context.appVersionName() }
    val darkModeText = darkModeLabel(settings.darkMode)
    val tabCount = settings.bottomBarConfig.normalize().tabCount

    val layoutGrid = stringResource(R.string.settings_summary_layout_grid)
    val layoutList = stringResource(R.string.settings_summary_layout_list)
    val floatingNav = stringResource(R.string.settings_summary_floating)
    val dockedNav = stringResource(R.string.settings_summary_docked)
    val navCountFmt = stringResource(R.string.settings_summary_nav_count, tabCount)
    val pip = stringResource(R.string.settings_summary_pip)
    val autoNext = stringResource(R.string.settings_summary_auto_next)
    val lockOn = stringResource(R.string.settings_summary_lock_on)
    val lockOff = stringResource(R.string.settings_summary_lock_off)
    val secure = stringResource(R.string.settings_summary_secure)
    val flipExit = stringResource(R.string.settings_summary_flip_exit)
    val backup = stringResource(R.string.settings_summary_backup)
    val tpdbOn = stringResource(R.string.settings_summary_tpdb_on)
    val tpdbOnNoToken = stringResource(R.string.settings_summary_tpdb_on_no_token)
    val tpdbOff = stringResource(R.string.settings_summary_tpdb_off)
    val speedCountFmt = stringResource(R.string.settings_summary_speed_count, settings.speedOptions.size)
    val aboutFmt = stringResource(R.string.settings_summary_about, versionName)

    val summaryStrings = remember(
        layoutGrid, layoutList, floatingNav, dockedNav, navCountFmt, pip, autoNext,
        lockOn, lockOff, secure, flipExit, backup, tpdbOn, tpdbOnNoToken,
        tpdbOff, speedCountFmt, aboutFmt
    ) {
        SettingsSummaryStrings(
            layoutGrid = layoutGrid,
            layoutList = layoutList,
            floatingNav = floatingNav,
            dockedNav = dockedNav,
            navCount = { navCountFmt },
            pip = pip,
            autoNext = autoNext,
            speedCount = { speedCountFmt },
            lockOn = lockOn,
            lockOff = lockOff,
            secure = secure,
            flipExit = flipExit,
            backup = backup,
            tpdbOn = tpdbOn,
            tpdbOnNoToken = tpdbOnNoToken,
            tpdbOff = tpdbOff,
            about = { aboutFmt }
        )
    }

    val colorScheme = MaterialTheme.colorScheme
    val iconBg = colorScheme.surfaceContainerHigh
    val iconTint = colorScheme.primary
    val neutralIconTint = colorScheme.onSurfaceVariant
    val pageHazeState = rememberHazeState()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = FLOATING_HEADER_BAR_HEIGHT + 8.dp,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item {
                SettingsSection(title = stringResource(R.string.settings_group_global)) {
                    SettingsItem(
                        icon = AppIcons.Palette,
                        iconContainerColor = iconBg,
                        iconTint = iconTint,
                        title = stringResource(R.string.settings_cat_appearance),
                        subtitle = buildAppearanceSummary(settings, darkModeText, summaryStrings),
                        trailing = { SettingsChevron() },
                        onClick = {
                            haptics.tick()
                            onOpenCategory(SettingsCategory.APPEARANCE)
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.PlayCircle,
                        iconContainerColor = iconBg,
                        iconTint = iconTint,
                        title = stringResource(R.string.settings_cat_playback),
                        subtitle = buildPlaybackSummary(settings, summaryStrings),
                        trailing = { SettingsChevron() },
                        onClick = {
                            haptics.tick()
                            onOpenCategory(SettingsCategory.PLAYBACK)
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Lock,
                        iconContainerColor = iconBg,
                        iconTint = iconTint,
                        title = stringResource(R.string.settings_cat_security),
                        subtitle = buildSecuritySummary(settings, summaryStrings),
                        trailing = { SettingsChevron() },
                        onClick = {
                            haptics.tick()
                            onOpenCategory(SettingsCategory.SECURITY)
                        }
                    )
                }
            }

            item {
                SettingsSection(title = stringResource(R.string.settings_group_data_api)) {
                    SettingsItem(
                        icon = AppIcons.FileUpload,
                        iconContainerColor = iconBg,
                        iconTint = iconTint,
                        title = stringResource(R.string.settings_cat_backup),
                        subtitle = buildBackupSummary(summaryStrings),
                        trailing = { SettingsChevron() },
                        onClick = {
                            haptics.tick()
                            onOpenCategory(SettingsCategory.BACKUP)
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Public,
                        iconContainerColor = iconBg,
                        iconTint = iconTint,
                        title = stringResource(R.string.settings_cat_advanced),
                        subtitle = buildAdvancedSummary(settings, summaryStrings),
                        trailing = { SettingsChevron() },
                        onClick = {
                            haptics.tick()
                            onOpenCategory(SettingsCategory.ADVANCED)
                        }
                    )
                }
            }

            item {
                SettingsSection(title = stringResource(R.string.settings_group_other)) {
                    SettingsItem(
                        icon = AppIcons.Info,
                        iconContainerColor = iconBg,
                        iconTint = neutralIconTint,
                        title = stringResource(R.string.settings_cat_about),
                        subtitle = buildAboutSummary(versionName, summaryStrings),
                        trailing = { SettingsChevron() },
                        onClick = {
                            haptics.tick()
                            onOpenCategory(SettingsCategory.ABOUT)
                        }
                    )
                }
            }
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            fadeStart = 0.44f,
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
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge
                )
            }
        )
    }
}

@Composable
private fun SettingsChevron() {
    Icon(
        AppIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
