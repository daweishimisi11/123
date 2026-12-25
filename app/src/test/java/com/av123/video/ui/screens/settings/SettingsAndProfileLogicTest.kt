package com.av123.video.ui.screens.settings

import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.BottomBarConfig
import com.av123.video.data.prefs.BottomBarMiddleItem
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.navigation.FLOATING_BOTTOM_BAR_3_TAB_MAX_WIDTH
import com.av123.video.ui.navigation.FLOATING_BOTTOM_BAR_4_TAB_MAX_WIDTH
import com.av123.video.ui.navigation.TopLevelDestination
import com.av123.video.ui.navigation.resolveBottomBarDestinations
import com.av123.video.ui.navigation.resolveFloatingBarMaxWidth
import com.av123.video.ui.screens.favorites.FavoritesDestination
import com.av123.video.ui.screens.favorites.FavoritesFilter
import com.av123.video.ui.screens.favorites.parseFavoritesRouteFilter
import com.av123.video.ui.screens.profile.FavoritesShelfMode
import com.av123.video.ui.screens.profile.resolveFavoritesShelfMode
import com.av123.video.ui.screens.profile.resolveHeroMetricNumberSizeSp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsAndProfileLogicTest {

    private val strings = SettingsSummaryStrings(
        layoutGrid = "双列",
        layoutList = "单列",
        floatingNav = "悬浮底栏",
        dockedNav = "贴底底栏",
        navCount = { "${it} 栏" },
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
    fun `all SettingsCategory entries are globally scoped`() {
        SettingsCategory.entries.forEach { category ->
            assertEquals(SettingsScope.GLOBAL, category.scope)
        }
    }

    @Test
    fun `buildAppearanceSummary reflects layout, dark mode, bar style, and tab count`() {
        val gridFloating = AppSettings(
            videoLayout = VideoLayout.GRID,
            floatingNavBar = true,
            bottomBarConfig = BottomBarConfig(tabCount = 3)
        )
        assertEquals(
            "双列 · 跟随系统 · 悬浮底栏 · 3 栏",
            buildAppearanceSummary(gridFloating, "跟随系统", strings)
        )
        val listDocked = AppSettings(
            videoLayout = VideoLayout.LIST,
            floatingNavBar = false,
            bottomBarConfig = BottomBarConfig(tabCount = 4)
        )
        assertEquals(
            "单列 · 深色 · 贴底底栏 · 4 栏",
            buildAppearanceSummary(listDocked, "深色", strings)
        )
    }

    @Test
    fun `resolveBottomBarDestinations and floating width follow 3 and 4 tab rules`() {
        val threeHistory = BottomBarConfig(
            tabCount = 3,
            primaryMiddle = BottomBarMiddleItem.HISTORY
        )
        assertEquals(
            listOf(
                TopLevelDestination.HOME,
                TopLevelDestination.HISTORY,
                TopLevelDestination.PROFILE
            ),
            resolveBottomBarDestinations(threeHistory)
        )

        val fourFavFollowed = BottomBarConfig(
            tabCount = 4,
            primaryMiddle = BottomBarMiddleItem.FAVORITES,
            secondaryMiddle = BottomBarMiddleItem.FOLLOWED
        )
        assertEquals(
            listOf(
                TopLevelDestination.HOME,
                TopLevelDestination.FAVORITES,
                TopLevelDestination.FOLLOWED,
                TopLevelDestination.PROFILE
            ),
            resolveBottomBarDestinations(fourFavFollowed)
        )

        assertEquals(FLOATING_BOTTOM_BAR_3_TAB_MAX_WIDTH, resolveFloatingBarMaxWidth(3))
        assertEquals(FLOATING_BOTTOM_BAR_4_TAB_MAX_WIDTH, resolveFloatingBarMaxWidth(4))
        assertTrue(resolveFloatingBarMaxWidth(3) < resolveFloatingBarMaxWidth(4))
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
    fun `resolveFavoritesShelfMode handles 0, all only, 1 group with or without ungrouped, and multiple groups`() {
        assertEquals(FavoritesShelfMode.EMPTY, resolveFavoritesShelfMode(0, 0, 0))
        assertEquals(FavoritesShelfMode.ALL_ONLY, resolveFavoritesShelfMode(5, 0, 5))
        assertEquals(FavoritesShelfMode.PAIR, resolveFavoritesShelfMode(3, 1, 2))
        assertEquals(FavoritesShelfMode.CAROUSEL, resolveFavoritesShelfMode(3, 1, 0))
        assertEquals(FavoritesShelfMode.CAROUSEL, resolveFavoritesShelfMode(0, 1, 0))
        assertEquals(FavoritesShelfMode.CAROUSEL, resolveFavoritesShelfMode(10, 2, 0))
        assertEquals(FavoritesShelfMode.CAROUSEL, resolveFavoritesShelfMode(10, 2, 3))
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
    fun `resolveHeroMetricNumberSizeSp adapts uniformly by max digit count`() {
        assertEquals(20, resolveHeroMetricNumberSizeSp(0, 7, 42, 126))
        assertEquals(20, resolveHeroMetricNumberSizeSp(999, 12, 0, 5))
        assertEquals(18, resolveHeroMetricNumberSizeSp(1000, 12, 8, 99))
        assertEquals(18, resolveHeroMetricNumberSizeSp(42, 18, 9999, 7))
        assertEquals(15, resolveHeroMetricNumberSizeSp(10000, 18, 126, 7))
    }

    @Test
    fun `maskTpdbToken handles blank, short, and long tokens`() {
        assertEquals("", maskTpdbToken("   "))
        assertEquals("•••••", maskTpdbToken("12345"))
        assertEquals("••••••••", maskTpdbToken("12345678"))
        assertEquals("abcd••••wxyz", maskTpdbToken("abcd123456wxyz"))
    }
}
