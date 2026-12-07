package com.av123.video.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsStoreSpeedOptionsTest {

    @Test
    fun `parsePlaybackSpeedOptions falls back to defaults on blank or invalid input`() {
        assertEquals(DEFAULT_PLAYBACK_SPEEDS, parsePlaybackSpeedOptions(null))
        assertEquals(DEFAULT_PLAYBACK_SPEEDS, parsePlaybackSpeedOptions(""))
        assertEquals(DEFAULT_PLAYBACK_SPEEDS, parsePlaybackSpeedOptions("foo,9.9"))
    }

    @Test
    fun `parsePlaybackSpeedOptions deduplicates, filters, and sorts ascending`() {
        assertEquals(
            listOf(0.75f, 1f, 2f),
            parsePlaybackSpeedOptions("2, 1.0, 0.75, 2.0, 99")
        )
    }

    @Test
    fun `serializePlaybackSpeedOptions outputs canonical comma-separated values`() {
        assertEquals(
            "0.5,1,1.25,2",
            serializePlaybackSpeedOptions(listOf(2f, 1f, 1.25f, 0.5f))
        )
    }

    @Test
    fun `togglePlaybackSpeedOption adds, removes, and protects last remaining speed`() {
        val added = togglePlaybackSpeedOption(listOf(1f, 2f), 0.75f)
        assertEquals(listOf(0.75f, 1f, 2f), added)

        val removed = togglePlaybackSpeedOption(added, 1f)
        assertEquals(listOf(0.75f, 2f), removed)

        val single = listOf(1.5f)
        assertEquals(single, togglePlaybackSpeedOption(single, 1.5f))
    }

    @Test
    fun `clampProgressBarActressAvatarSizeDp clamps out of range sizes to 16 to 42`() {
        assertEquals(MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP, clampProgressBarActressAvatarSizeDp(8))
        assertEquals(16, clampProgressBarActressAvatarSizeDp(16))
        assertEquals(22, clampProgressBarActressAvatarSizeDp(22))
        assertEquals(42, clampProgressBarActressAvatarSizeDp(42))
        assertEquals(MAX_PROGRESS_BAR_ACTRESS_AVATAR_DP, clampProgressBarActressAvatarSizeDp(56))
    }

    @Test
    fun `normalizeProgressBarAvatarBorderDp snaps to nearest supported border width`() {
        assertEquals(0f, normalizeProgressBarAvatarBorderDp(-1f), 0.001f)
        assertEquals(0.5f, normalizeProgressBarAvatarBorderDp(0.5f), 0.001f)
        assertEquals(1.5f, normalizeProgressBarAvatarBorderDp(1.4f), 0.001f)
        assertEquals(2f, normalizeProgressBarAvatarBorderDp(5f), 0.001f)
        assertEquals(DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP, normalizeProgressBarAvatarBorderDp(Float.NaN), 0.001f)
    }
}
