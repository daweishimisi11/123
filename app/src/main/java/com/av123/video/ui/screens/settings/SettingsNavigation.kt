package com.av123.video.ui.screens.settings

/** 设置总览页的逻辑分组：全局偏好 / 当前空间 / 其他 */
enum class SettingsGroup(val id: String) {
    GLOBAL("global"),
    WORKSPACE("workspace"),
    OTHER("other")
}

/** 设置二级分类：与设置总览页入口、二级子页路由一一对应 */
enum class SettingsCategory(
    val id: String,
    val group: SettingsGroup
) {
    APPEARANCE("appearance", SettingsGroup.GLOBAL),
    PLAYBACK("playback", SettingsGroup.GLOBAL),
    PRIVACY("privacy", SettingsGroup.GLOBAL),
    DATA_BACKUP("data_backup", SettingsGroup.WORKSPACE),
    ADVANCED("advanced", SettingsGroup.WORKSPACE),
    ABOUT("about", SettingsGroup.OTHER);

    companion object {
        fun fromId(id: String?): SettingsCategory? {
            val clean = id?.trim().orEmpty()
            return entries.firstOrNull { it.id == clean }
        }
    }
}

internal fun parseSettingsCategory(id: String?): SettingsCategory? = SettingsCategory.fromId(id)

internal fun settingsCategoryRoute(category: SettingsCategory): String =
    "settings/${category.id}"

/** 按分组顺序输出分类列表（空分组自动省略） */
internal fun settingsCategoriesByGroup(): List<Pair<SettingsGroup, List<SettingsCategory>>> =
    SettingsGroup.entries
        .map { group -> group to SettingsCategory.entries.filter { it.group == group } }
        .filter { (_, categories) -> categories.isNotEmpty() }
