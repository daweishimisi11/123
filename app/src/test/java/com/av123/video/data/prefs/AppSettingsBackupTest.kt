package com.av123.video.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AppSettingsBackupTest {

    @Test
    fun `toBackup and toAppSettings round-trip all non-secret settings and exclude token`() {
        val original = AppSettings(
            dynamicColor = true,
            floatingNavBar = true,
            bottomBarConfig = BottomBarConfig(
                tabCount = 4,
                primaryMiddle = BottomBarMiddleItem.FAVORITES,
                secondaryMiddle = BottomBarMiddleItem.FOLLOWED
            ),
            hapticsEnabled = false,
            darkMode = DarkMode.DARK,
            pipEnabled = false,
            autoPlayNext = false,
            flipToExitEnabled = true,
            videoLayout = VideoLayout.LIST,
            appLockEnabled = true,
            appLockTimeout = AppLockTimeout.FIVE_MINUTES,
            secureScreenEnabled = false,
            seekGestureSensitivity = SeekGestureSensitivity.FAST,
            showBufferHealth = true,
            showNetworkSpeed = false,
            showFullscreenNetworkSpeed = true,
            wifiBufferSize = VideoBufferSize.ULTRA,
            cellularBufferSize = VideoBufferSize.STANDARD,
            backBufferSize = VideoBackBufferSize.ONE_TWENTY_SECONDS,
            showSpeedButton = false,
            showEpisodeButton = false,
            showTrackButton = false,
            speedOptions = listOf(0.75f, 1.5f, 2.5f),
            progressBarActressAvatarEnabled = false,
            progressBarActressAvatarSizeDp = 30,
            progressBarActressAvatarDragZoomEnabled = false,
            progressBarActressAvatarBorderDp = 1.5f,
            mediaCacheLimitBytes = 2L * BYTES_PER_GB,
            imageCacheLimitMb = 512,
            pageCacheMaxEntries = 500,
            wifiOnlyOfflineDownload = false,
            memoryOnlySegmentCache = true,
            activeSiteId = "ltxjav",
            tpdbEnrichmentEnabled = true,
            tpdbApiToken = "super-secret-token",
            followedViewSitePreferences = mapOf("all" to FollowedSitePreference.PREFER_LTX)
        )

        val backup = original.toBackup()
        val restored = backup.toAppSettings(existingToken = "local-token")

        assertEquals(original.copy(tpdbApiToken = "local-token"), restored)
        assertFalse(backup.toString().contains("super-secret-token"))
    }

    @Test
    fun `toAppSettings clamps out-of-range numbers and falls back unknown enums`() {
        val backup = AppSettingsBackup(
            darkMode = "UNKNOWN_MODE",
            videoLayout = "INVALID",
            appLockTimeout = "NEVER",
            seekGestureSensitivity = "EXTREME",
            wifiBufferSize = "HUGE",
            cellularBufferSize = "TINY",
            backBufferSize = "INFINITE",
            progressBarActressAvatarSizeDp = 999,
            progressBarActressAvatarBorderDp = Float.NaN,
            mediaCacheLimitBytes = 1L,
            imageCacheLimitMb = 99_999,
            pageCacheMaxEntries = 0,
            activeSiteId = "   "
        )

        val restored = backup.toAppSettings()

        assertEquals(DarkMode.SYSTEM, restored.darkMode)
        assertEquals(VideoLayout.GRID, restored.videoLayout)
        assertEquals(AppLockTimeout.THIRTY_SECONDS, restored.appLockTimeout)
        assertEquals(SeekGestureSensitivity.STANDARD, restored.seekGestureSensitivity)
        assertEquals(VideoBufferSize.DEFAULT_WIFI, restored.wifiBufferSize)
        assertEquals(VideoBufferSize.DEFAULT_CELLULAR, restored.cellularBufferSize)
        assertEquals(VideoBackBufferSize.DEFAULT, restored.backBufferSize)
        assertEquals(MAX_PROGRESS_BAR_ACTRESS_AVATAR_DP, restored.progressBarActressAvatarSizeDp)
        assertEquals(DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP, restored.progressBarActressAvatarBorderDp, 0.001f)
        assertEquals(MIN_MEDIA_CACHE_BYTES, restored.mediaCacheLimitBytes)
        assertEquals(MAX_IMAGE_CACHE_MB, restored.imageCacheLimitMb)
        assertEquals(MIN_PAGE_CACHE_ENTRIES, restored.pageCacheMaxEntries)
        assertEquals("123av", restored.activeSiteId)
    }
}
