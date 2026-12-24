package com.av123.video.ui.screens.settings

import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.VideoLayout

/** 设置作用域：区分全局共用偏好与当前空间（Workspace）专属配置 */
enum class SettingsScope {
    GLOBAL,
    WORKSPACE
}

/** 设置二级分类枚举，与总览页 3 个分组及二级子页路由一一对应 */
enum class SettingsCategory(
    val routeKey: String,
    val scope: SettingsScope
) {
    APPEARANCE("appearance", SettingsScope.GLOBAL),
    PLAYBACK("playback", SettingsScope.GLOBAL),
    SECURITY("security", SettingsScope.GLOBAL),
    BACKUP("backup", SettingsScope.WORKSPACE),
    ADVANCED("advanced", SettingsScope.WORKSPACE),
    ABOUT("about", SettingsScope.GLOBAL);

    companion object {
        fun fromRouteKey(raw: String?): SettingsCategory =
            entries.firstOrNull { it.routeKey.equals(raw?.trim(), ignoreCase = true) }
                ?: APPEARANCE
    }
}

/** 纯 Kotlin 摘要文案容器（隔离 Android 资源依赖，便于 JVM 单测） */
internal data class SettingsSummaryStrings(
    val layoutGrid: String,
    val layoutList: String,
    val floatingNav: String,
    val dockedNav: String,
    val pip: String,
    val autoNext: String,
    val speedCount: (Int) -> String,
    val lockOn: String,
    val lockOff: String,
    val secure: String,
    val flipExit: String,
    val backup: String,
    val tpdbOn: String,
    val tpdbOnNoToken: String,
    val tpdbOff: String,
    val about: (String) -> String
)

internal fun buildAppearanceSummary(
    settings: AppSettings,
    darkModeLabel: String,
    strings: SettingsSummaryStrings
): String = buildList {
    add(if (settings.videoLayout == VideoLayout.LIST) strings.layoutList else strings.layoutGrid)
    add(darkModeLabel)
    add(if (settings.floatingNavBar) strings.floatingNav else strings.dockedNav)
}.joinToString(" · ")

internal fun buildPlaybackSummary(
    settings: AppSettings,
    strings: SettingsSummaryStrings
): String = buildList {
    if (settings.pipEnabled) add(strings.pip)
    if (settings.autoPlayNext) add(strings.autoNext)
    add(strings.speedCount(settings.speedOptions.size))
}.joinToString(" · ")

internal fun buildSecuritySummary(
    settings: AppSettings,
    strings: SettingsSummaryStrings
): String = buildList {
    add(if (settings.appLockEnabled) strings.lockOn else strings.lockOff)
    if (settings.secureScreenEnabled) add(strings.secure)
    if (settings.flipToExitEnabled) add(strings.flipExit)
}.joinToString(" · ")

internal fun buildBackupSummary(strings: SettingsSummaryStrings): String = strings.backup

internal fun buildAdvancedSummary(
    settings: AppSettings,
    strings: SettingsSummaryStrings
): String = when {
    settings.tpdbEnrichmentEnabled && settings.tpdbApiToken.isBlank() -> strings.tpdbOnNoToken
    settings.tpdbEnrichmentEnabled -> strings.tpdbOn
    else -> strings.tpdbOff
}

internal fun buildAboutSummary(
    versionName: String,
    strings: SettingsSummaryStrings
): String = strings.about(versionName)
