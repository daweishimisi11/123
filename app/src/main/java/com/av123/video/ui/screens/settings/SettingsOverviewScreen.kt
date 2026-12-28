package com.av123.video.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.appVersionName
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 设置总览页：按「全局通用 / 当前空间 / 其他」三组收纳 6 个二级分类。
 * 每个分类展示真实当前值的动态摘要，点击进入横向滑入的分类子页（支持预测性返回）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsOverviewScreen(
    onBack: () -> Unit,
    onOpenCategory: (SettingsCategory) -> Unit
) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()

    val appSettingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = appSettingsState.settings
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val versionName = remember(context) { context.appVersionName() }

    val dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val onLabel = stringResource(R.string.settings_state_on)
    val offLabel = stringResource(R.string.settings_state_off)
    val layoutLabel = stringResource(
        if (settings.videoLayout == com.av123.video.data.prefs.VideoLayout.LIST) {
            R.string.profile_video_layout_list
        } else {
            R.string.profile_video_layout_grid
        }
    )
    val navLabel = stringResource(
        if (settings.floatingNavBar) R.string.profile_floating_nav else R.string.profile_docked_nav
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        }
                    ) {
                        Icon(
                            imageVector = AppIcons.ArrowBack,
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
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = navBarBottom + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            SettingsScopeGroup.entries.forEach { scopeGroup ->
                val categories = settingsCategoriesInScope(scopeGroup)
                item(key = "settings_group_${scopeGroup.name}") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 4.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(scopeGroup.titleRes),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = scheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            scopeGroup.hintRes?.let { hintRes ->
                                Text(
                                    text = stringResource(hintRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppShapes.ExtraLarge),
                            shape = AppShapes.ExtraLarge,
                            color = appCardContainerColor(),
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            border = BorderStroke(
                                1.dp,
                                scheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        ) {
                            Column {
                                categories.forEachIndexed { index, category ->
                                    val summary = when (category) {
                                        SettingsCategory.APPEARANCE -> {
                                            val parts = mutableListOf(layoutLabel, darkModeLabel(settings.darkMode))
                                            parts.add(navLabel)
                                            if (dynamicColorSupported && settings.dynamicColor) {
                                                parts.add(stringResource(R.string.profile_dynamic_color))
                                            }
                                            parts.joinToString(" · ")
                                        }
                                        SettingsCategory.PLAYBACK -> stringResource(
                                            R.string.settings_summary_playback,
                                            if (settings.pipEnabled) onLabel else offLabel,
                                            settings.speedOptions.size
                                        )
                                        SettingsCategory.PRIVACY -> stringResource(
                                            R.string.settings_summary_privacy,
                                            if (settings.appLockEnabled) onLabel else offLabel,
                                            if (settings.secureScreenEnabled) onLabel else offLabel
                                        )
                                        SettingsCategory.DATA_BACKUP ->
                                            stringResource(R.string.settings_summary_backup)
                                        SettingsCategory.ADVANCED -> stringResource(
                                            R.string.settings_summary_tpdb,
                                            if (settings.tpdbEnrichmentEnabled) onLabel else offLabel,
                                            stringResource(
                                                if (settings.tpdbApiToken.isBlank()) {
                                                    R.string.settings_tpdb_token_unset
                                                } else {
                                                    R.string.settings_tpdb_token_set
                                                }
                                            )
                                        )
                                        SettingsCategory.ABOUT -> "v$versionName"
                                    }
                                    SettingsItem(
                                        icon = category.icon,
                                        iconContainerColor = scheme.primary.copy(alpha = 0.10f),
                                        iconTint = scheme.primary,
                                        title = stringResource(category.titleRes),
                                        subtitle = summary,
                                        trailing = { SettingsChevron() },
                                        onClick = {
                                            haptics.tick()
                                            onOpenCategory(category)
                                        }
                                    )
                                    if (index != categories.lastIndex) {
                                        SettingsDivider()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
