package com.av123.video.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsCategoryTest {

    @Test
    fun fromKey_mapsAllSixCategoriesAndRejectsUnknown() {
        assertEquals(6, SettingsCategory.entries.size)
        SettingsCategory.entries.forEach { category ->
            assertEquals(category, SettingsCategory.fromKey(category.key))
        }
        assertEquals(SettingsCategory.APPEARANCE, SettingsCategory.fromKey(" appearance "))
        assertNull(SettingsCategory.fromKey(null))
        assertNull(SettingsCategory.fromKey(""))
        assertNull(SettingsCategory.fromKey("unknown"))
    }

    @Test
    fun scopeGroups_partitionAllCategoriesExactlyOnce() {
        val grouped = SettingsScopeGroup.entries.flatMap { settingsCategoriesInScope(it) }
        assertEquals(SettingsCategory.entries.size, grouped.size)
        assertEquals(SettingsCategory.entries.toSet(), grouped.toSet())
        assertEquals(
            3,
            settingsCategoriesInScope(SettingsScopeGroup.GLOBAL).size
        )
        assertEquals(
            2,
            settingsCategoriesInScope(SettingsScopeGroup.WORKSPACE).size
        )
        assertEquals(
            1,
            settingsCategoriesInScope(SettingsScopeGroup.OTHER).size
        )
    }

    @Test
    fun playerButtonsSummaryMode_matchesAllEightCombinations() {
        assertEquals(PlayerButtonsSummaryMode.ALL, playerButtonsSummaryMode(true, true, true))
        assertEquals(PlayerButtonsSummaryMode.NONE, playerButtonsSummaryMode(false, false, false))
        assertEquals(PlayerButtonsSummaryMode.PARTIAL, playerButtonsSummaryMode(true, false, false))
        assertEquals(PlayerButtonsSummaryMode.PARTIAL, playerButtonsSummaryMode(false, true, false))
        assertEquals(PlayerButtonsSummaryMode.PARTIAL, playerButtonsSummaryMode(false, false, true))
        assertEquals(PlayerButtonsSummaryMode.PARTIAL, playerButtonsSummaryMode(true, true, false))
        assertEquals(PlayerButtonsSummaryMode.PARTIAL, playerButtonsSummaryMode(true, false, true))
        assertEquals(PlayerButtonsSummaryMode.PARTIAL, playerButtonsSummaryMode(false, true, true))
    }

    @Test
    fun maskTpdbToken_andFormatAvatarBorderLabel_behaveAsExpected() {
        assertEquals("", maskTpdbToken("   "))
        assertEquals("••••••••", maskTpdbToken("12345678"))
        assertEquals("abcd••••wxyz", maskTpdbToken("  abcdefghijklwxyz  "))

        assertEquals("无", formatAvatarBorderDpLabel(0f, "无"))
        assertEquals("无", formatAvatarBorderDpLabel(-1f, "无"))
        assertEquals("2dp", formatAvatarBorderDpLabel(2f, "无"))
        assertEquals("2.5dp", formatAvatarBorderDpLabel(2.5f, "无"))
    }
}
