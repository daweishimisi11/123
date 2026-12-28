package com.av123.video.ui.screens.settings

import androidx.compose.ui.graphics.vector.ImageVector
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons

/** 设置项作用域分组：全局共享 / 当前空间专属 / 其他 */
enum class SettingsScopeGroup(
    val titleRes: Int,
    val hintRes: Int?
) {
    GLOBAL(
        titleRes = R.string.settings_scope_global,
        hintRes = R.string.settings_scope_global_hint
    ),
    WORKSPACE(
        titleRes = R.string.settings_scope_workspace,
        hintRes = R.string.settings_scope_workspace_hint
    ),
    OTHER(
        titleRes = R.string.settings_scope_other,
        hintRes = null
    )
}

/** 设置总览的二级分类（全量覆盖原个人页全部设置项） */
enum class SettingsCategory(
    val key: String,
    val titleRes: Int,
    val icon: ImageVector,
    val scope: SettingsScopeGroup
) {
    APPEARANCE(
        key = "appearance",
        titleRes = R.string.settings_category_appearance,
        icon = AppIcons.Palette,
        scope = SettingsScopeGroup.GLOBAL
    ),
    PLAYBACK(
        key = "playback",
        titleRes = R.string.settings_category_playback,
        icon = AppIcons.PlayArrow,
        scope = SettingsScopeGroup.GLOBAL
    ),
    PRIVACY(
        key = "privacy",
        titleRes = R.string.profile_group_security,
        icon = AppIcons.Lock,
        scope = SettingsScopeGroup.GLOBAL
    ),
    DATA_BACKUP(
        key = "data_backup",
        titleRes = R.string.profile_group_data_management,
        icon = AppIcons.FileUpload,
        scope = SettingsScopeGroup.WORKSPACE
    ),
    ADVANCED(
        key = "advanced",
        titleRes = R.string.settings_category_advanced,
        icon = AppIcons.SettingsEthernet,
        scope = SettingsScopeGroup.WORKSPACE
    ),
    ABOUT(
        key = "about",
        titleRes = R.string.profile_group_about,
        icon = AppIcons.Info,
        scope = SettingsScopeGroup.OTHER
    );

    companion object {
        fun fromKey(key: String?): SettingsCategory? {
            val normalized = key?.trim().orEmpty()
            return entries.firstOrNull { it.key == normalized }
        }
    }
}

/** 按作用域分组返回二级分类（保持枚举声明顺序，保证总览页稳定排布） */
fun settingsCategoriesInScope(scope: SettingsScopeGroup): List<SettingsCategory> =
    SettingsCategory.entries.filter { it.scope == scope }

/** 播放器底栏按钮显示数量摘要模式 */
enum class PlayerButtonsSummaryMode {
    ALL,
    NONE,
    PARTIAL
}

fun playerButtonsSummaryMode(
    showSpeed: Boolean,
    showEpisode: Boolean,
    showTrack: Boolean
): PlayerButtonsSummaryMode = when (listOf(showSpeed, showEpisode, showTrack).count { it }) {
    3 -> PlayerButtonsSummaryMode.ALL
    0 -> PlayerButtonsSummaryMode.NONE
    else -> PlayerButtonsSummaryMode.PARTIAL
}
