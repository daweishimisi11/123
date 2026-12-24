package com.av123.video.ui.screens.settings

/**
 * 设置总览页动态摘要：展示真实当前值而非泛泛说明。
 * 全部为纯函数，便于单测覆盖各组合分支。
 */
internal object SettingsSummary {
    fun appearance(layoutLabel: String, darkModeLabel: String): String =
        "$layoutLabel · $darkModeLabel"

    fun playback(pipEnabled: Boolean, autoPlayNext: Boolean): String =
        "${toggle("画中画", pipEnabled)} · ${toggle("自动连播", autoPlayNext)}"

    fun privacy(appLockEnabled: Boolean, secureScreenEnabled: Boolean): String =
        "${toggle("应用锁", appLockEnabled)} · ${toggle("防截屏", secureScreenEnabled)}"

    fun dataBackup(): String = "导出与导入本地备份"

    fun advanced(tpdbEnabled: Boolean, hasToken: Boolean): String = when {
        !tpdbEnabled -> "TPDB 补全未启用"
        hasToken -> "TPDB 已启用 · Token 已配置"
        else -> "TPDB 已启用 · 未配置 Token"
    }

    fun about(versionName: String): String = "v$versionName · 免责声明"

    private fun toggle(label: String, enabled: Boolean): String =
        "$label${if (enabled) "已开启" else "已关闭"}"
}
