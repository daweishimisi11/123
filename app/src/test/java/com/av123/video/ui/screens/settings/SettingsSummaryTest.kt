package com.av123.video.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSummaryTest {

    @Test
    fun appearance_reflectsLayoutAndDarkMode() {
        assertEquals("网格 · 跟随系统", SettingsSummary.appearance("网格", "跟随系统"))
        assertEquals("单列 · 深色", SettingsSummary.appearance("单列", "深色"))
    }

    @Test
    fun playback_reflectsBothToggles() {
        assertEquals(
            "画中画已开启 · 自动连播已开启",
            SettingsSummary.playback(pipEnabled = true, autoPlayNext = true)
        )
        assertEquals(
            "画中画已关闭 · 自动连播已开启",
            SettingsSummary.playback(pipEnabled = false, autoPlayNext = true)
        )
    }

    @Test
    fun privacy_reflectsAppLockAndSecureScreen() {
        assertEquals(
            "应用锁已开启 · 防截屏已开启",
            SettingsSummary.privacy(appLockEnabled = true, secureScreenEnabled = true)
        )
        assertEquals(
            "应用锁已关闭 · 防截屏已关闭",
            SettingsSummary.privacy(appLockEnabled = false, secureScreenEnabled = false)
        )
    }

    @Test
    fun advanced_distinguishesTokenConfiguration() {
        assertEquals(
            "TPDB 补全未启用",
            SettingsSummary.advanced(tpdbEnabled = false, hasToken = true)
        )
        assertEquals(
            "TPDB 已启用 · 未配置 Token",
            SettingsSummary.advanced(tpdbEnabled = true, hasToken = false)
        )
        assertEquals(
            "TPDB 已启用 · Token 已配置",
            SettingsSummary.advanced(tpdbEnabled = true, hasToken = true)
        )
    }

    @Test
    fun about_andBackup_showReadableSummary() {
        assertEquals("v2.2.0 · 免责声明", SettingsSummary.about("2.2.0"))
        assertEquals("导出与导入本地备份", SettingsSummary.dataBackup())
    }
}
