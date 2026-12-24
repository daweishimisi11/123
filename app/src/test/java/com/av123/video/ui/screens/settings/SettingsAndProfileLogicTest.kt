package com.av123.video.ui.screens.settings

import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.screens.favorites.FavoritesDestination
import com.av123.video.ui.screens.favorites.FavoritesFilter
import com.av123.video.ui.screens.favorites.parseFavoritesRouteFilter
import com.av123.video.ui.screens.profile.FavoritesShelfMode
import com.av123.video.ui.screens.profile.resolveFavoritesShelfMode
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsAndProfileLogicTest {

    private val strings = SettingsSummaryStrings(
        layoutGrid = "双列",
        layoutList = "单列",
        floatingNav = "悬浮底栏",
        dockedNav = "贴底底栏",
        pip = "画中画",
        autoNext = "连播",
        speedCount = { "${it} 档倍速" },
        lockOn = "应用锁已开",
        lockOff = "未开应用锁",
        secure = "防截屏",
        flipExit = "翻转退出",
        backup = "导出或导入 JSON 备份",
        tpdbOn = "TPDB 已开启",
        tpdbOnNoToken = "TPDB 已开 · 未填 Token",
        tpdbOff = "TPDB 未开启",
        about = { "v$it · 免责声明" }
    )

    @Test
    fun `SettingsCategory fromRouteKey parses known values and falls back cleanly`() {
        assertEquals(SettingsCategory.APPEARANCE, SettingsCategory.fromRouteKey("appearance"))
        assertEquals(SettingsCategory.PLAYBACK, SettingsCategory.fromRouteKey(" PLAYBACK "))
        assertEquals(SettingsCategory.SECURITY, SettingsCategory.fromRouteKey("security"))
        assertEquals(SettingsCategory.BACKUP, SettingsCategory.fromRouteKey("backup"))
        assertEquals(SettingsCategory.ADVANCED, SettingsCategory.fromRouteKey("advanced"))
        assertEquals(SettingsCategory.ABOUT, SettingsCategory.fromRouteKey("about"))
        assertEquals(SettingsCategory.APPEARANCE, SettingsCategory.fromRouteKey("unknown"))
        assertEquals(SettingsCategory.APPEARANCE, SettingsCategory.fromRouteKey(null))
    }

    @Test
    fun `SettingsCategory scopes isolate backup and advanced to workspace`() {
        assertEquals(SettingsScope.GLOBAL, SettingsCategory.APPEARANCE.scope)
        assertEquals(SettingsScope.GLOBAL, SettingsCategory.PLAYBACK.scope)
        assertEquals(SettingsScope.GLOBAL, SettingsCategory.SECURITY.scope)
        assertEquals(SettingsScope.WORKSPACE, SettingsCategory.BACKUP.scope)
        assertEquals(SettingsScope.WORKSPACE, SettingsCategory.ADVANCED.scope)
        assertEquals(SettingsScope.GLOBAL, SettingsCategory.ABOUT.scope)
    }

    @Test
    fun `buildAppearanceSummary reflects layout, dark mode, and bottom bar style`() {
        val gridFloating = AppSettings(videoLayout = VideoLayout.GRID, floatingNavBar = true)
        assertEquals(
            "双列 · 跟随系统 · 悬浮底栏",
            buildAppearanceSummary(gridFloating, "跟随系统", strings)
        )
        val listDocked = AppSettings(videoLayout = VideoLayout.LIST, floatingNavBar = false)
        assertEquals(
            "单列 · 深色 · 贴底底栏",
            buildAppearanceSummary(listDocked, "深色", strings)
        )
    }

    @Test
    fun `buildPlaybackSummary reflects toggles and speed count`() {
        val settings = AppSettings(
            pipEnabled = true,
            autoPlayNext = false,
            speedOptions = listOf(1.0f, 1.5f, 2.0f)
        )
        assertEquals("画中画 · 3 档倍速", buildPlaybackSummary(settings, strings))

        val minimal = settings.copy(pipEnabled = false, autoPlayNext = true)
        assertEquals("连播 · 3 档倍速", buildPlaybackSummary(minimal, strings))
    }

    @Test
    fun `buildSecuritySummary reflects lock, secure screen, and flip exit`() {
        val off = AppSettings(
            appLockEnabled = false,
            secureScreenEnabled = false,
            flipToExitEnabled = false
        )
        assertEquals("未开应用锁", buildSecuritySummary(off, strings))

        val allOn = AppSettings(
            appLockEnabled = true,
            secureScreenEnabled = true,
            flipToExitEnabled = true
        )
        assertEquals("应用锁已开 · 防截屏 · 翻转退出", buildSecuritySummary(allOn, strings))
    }

    @Test
    fun `buildAdvancedSummary distinguishes off, missing token, and configured token`() {
        assertEquals(
            "TPDB 未开启",
            buildAdvancedSummary(AppSettings(tpdbEnrichmentEnabled = false), strings)
        )
        assertEquals(
            "TPDB 已开 · 未填 Token",
            buildAdvancedSummary(AppSettings(tpdbEnrichmentEnabled = true, tpdbApiToken = "  "), strings)
        )
        assertEquals(
            "TPDB 已开启",
            buildAdvancedSummary(AppSettings(tpdbEnrichmentEnabled = true, tpdbApiToken = "abcdef123456"), strings)
        )
    }

    @Test
    fun `buildBackupSummary and buildAboutSummary format expected text`() {
        assertEquals("导出或导入 JSON 备份", buildBackupSummary(strings))
        assertEquals("v2.2.0 · 免责声明", buildAboutSummary("2.2.0", strings))
    }

    @Test
    fun `resolveFavoritesShelfMode handles 0, all only, 1 group, and multiple groups`() {
        assertEquals(FavoritesShelfMode.EMPTY, resolveFavoritesShelfMode(0, 0))
        assertEquals(FavoritesShelfMode.ALL_ONLY, resolveFavoritesShelfMode(5, 0))
        assertEquals(FavoritesShelfMode.PAIR, resolveFavoritesShelfMode(3, 1))
        assertEquals(FavoritesShelfMode.PAIR, resolveFavoritesShelfMode(0, 1))
        assertEquals(FavoritesShelfMode.CAROUSEL, resolveFavoritesShelfMode(10, 2))
    }

    @Test
    fun `parseFavoritesRouteFilter parses all, ungrouped, group, and falls back to overview`() {
        assertEquals(
            FavoritesDestination.Content(FavoritesFilter.All),
            parseFavoritesRouteFilter("all", null)
        )
        assertEquals(
            FavoritesDestination.Content(FavoritesFilter.Ungrouped),
            parseFavoritesRouteFilter(" UNGROUPED ", 0L)
        )
        assertEquals(
            FavoritesDestination.Content(FavoritesFilter.Group(42L)),
            parseFavoritesRouteFilter("group", 42L)
        )
        assertEquals(
            FavoritesDestination.Overview,
            parseFavoritesRouteFilter("group", 0L)
        )
        assertEquals(
            FavoritesDestination.Overview,
            parseFavoritesRouteFilter("group", null)
        )
        assertEquals(
            FavoritesDestination.Overview,
            parseFavoritesRouteFilter("invalid", 5L)
        )
    }

    @Test
    fun `maskTpdbToken handles blank, short, and long tokens`() {
        assertEquals("", maskTpdbToken("   "))
        assertEquals("•••••", maskTpdbToken("12345"))
        assertEquals("••••••••", maskTpdbToken("12345678"))
        assertEquals("abcd••••wxyz", maskTpdbToken("abcd123456wxyz"))
    }
}
