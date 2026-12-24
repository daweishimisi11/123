package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.util.appVersionName
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 设置总览页：按「全局偏好 / 当前空间 / 其他」分组展示 6 个二级分类入口，
 * 每个入口以动态摘要展示真实当前值，点击进入独立子页。
 */
@Composable
fun SettingsOverviewScreen(
    onBack: () -> Unit,
    onOpenCategory: (SettingsCategory) -> Unit
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = settingsState.settings
    val versionName = remember(context) { context.appVersionName() }
    val haptics = rememberAppHaptics()

    val layoutLabel = stringResource(
        if (settings.videoLayout == VideoLayout.LIST) R.string.settings_layout_list
        else R.string.settings_layout_grid
    )
    val summaries = mapOf(
        SettingsCategory.APPEARANCE to SettingsSummary.appearance(
            layoutLabel = layoutLabel,
            darkModeLabel = darkModeLabel(settings.darkMode)
        ),
        SettingsCategory.PLAYBACK to SettingsSummary.playback(
            pipEnabled = settings.pipEnabled,
            autoPlayNext = settings.autoPlayNext
        ),
        SettingsCategory.PRIVACY to SettingsSummary.privacy(
            appLockEnabled = settings.appLockEnabled,
            secureScreenEnabled = settings.secureScreenEnabled
        ),
        SettingsCategory.DATA_BACKUP to SettingsSummary.dataBackup(),
        SettingsCategory.ADVANCED to SettingsSummary.advanced(
            tpdbEnabled = settings.tpdbEnrichmentEnabled,
            hasToken = settings.tpdbApiToken.isNotBlank()
        ),
        SettingsCategory.ABOUT to SettingsSummary.about(versionName)
    )

    SettingsPageScaffold(
        title = stringResource(R.string.settings_title),
        onBack = onBack
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = settingsPageContentPadding(),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            settingsCategoriesByGroup().forEach { (group, categories) ->
                item(key = group.id) {
                    val groupTitle = when (group) {
                        SettingsGroup.GLOBAL -> stringResource(R.string.settings_group_global)
                        SettingsGroup.WORKSPACE -> stringResource(
                            R.string.settings_group_workspace_with_name,
                            stringResource(R.string.profile_workspace_name)
                        )
                        SettingsGroup.OTHER -> stringResource(R.string.settings_group_other)
                    }
                    SettingsSection(title = groupTitle) {
                        categories.forEachIndexed { index, category ->
                            if (index > 0) SettingsDivider()
                            val visuals = settingsCategoryVisuals(category)
                            SettingsItem(
                                icon = visuals.icon,
                                iconContainerColor = visuals.containerColor,
                                iconTint = visuals.tint,
                                title = stringResource(settingsCategoryTitleRes(category)),
                                subtitle = summaries[category].orEmpty(),
                                trailing = {
                                    Icon(
                                        imageVector = AppIcons.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                onClick = {
                                    haptics.tick()
                                    onOpenCategory(category)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class SettingsCategoryVisuals(
    val icon: ImageVector,
    val containerColor: Color,
    val tint: Color
)

@Composable
private fun settingsCategoryVisuals(category: SettingsCategory): SettingsCategoryVisuals {
    val scheme = MaterialTheme.colorScheme
    return when (category) {
        SettingsCategory.APPEARANCE -> SettingsCategoryVisuals(
            AppIcons.Palette, scheme.tertiaryContainer, scheme.onTertiaryContainer
        )
        SettingsCategory.PLAYBACK -> SettingsCategoryVisuals(
            AppIcons.PlayCircle, scheme.primaryContainer, scheme.onPrimaryContainer
        )
        SettingsCategory.PRIVACY -> SettingsCategoryVisuals(
            AppIcons.Lock, scheme.secondaryContainer, scheme.onSecondaryContainer
        )
        SettingsCategory.DATA_BACKUP -> SettingsCategoryVisuals(
            AppIcons.FileUpload, scheme.primaryContainer, scheme.onPrimaryContainer
        )
        SettingsCategory.ADVANCED -> SettingsCategoryVisuals(
            AppIcons.Public, scheme.secondaryContainer, scheme.onSecondaryContainer
        )
        SettingsCategory.ABOUT -> SettingsCategoryVisuals(
            AppIcons.Info, scheme.surfaceVariant, scheme.onSurfaceVariant
        )
    }
}

internal fun settingsCategoryTitleRes(category: SettingsCategory): Int = when (category) {
    SettingsCategory.APPEARANCE -> R.string.settings_category_appearance
    SettingsCategory.PLAYBACK -> R.string.settings_category_playback
    SettingsCategory.PRIVACY -> R.string.settings_category_privacy
    SettingsCategory.DATA_BACKUP -> R.string.settings_category_data_backup
    SettingsCategory.ADVANCED -> R.string.settings_category_advanced
    SettingsCategory.ABOUT -> R.string.settings_category_about
}
