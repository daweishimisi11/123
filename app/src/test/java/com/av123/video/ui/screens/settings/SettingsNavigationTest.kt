package com.av123.video.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsNavigationTest {

    @Test
    fun categoryIds_areStableAndParseable() {
        assertEquals(
            listOf("appearance", "playback", "privacy", "data_backup", "advanced", "about"),
            SettingsCategory.entries.map { it.id }
        )
        assertEquals(SettingsCategory.APPEARANCE, parseSettingsCategory("appearance"))
        assertEquals(SettingsCategory.DATA_BACKUP, parseSettingsCategory(" data_backup "))
        assertNull(parseSettingsCategory(null))
        assertNull(parseSettingsCategory(""))
        assertNull(parseSettingsCategory("unknown"))
    }

    @Test
    fun categories_groupedByScope_inDisplayOrder() {
        val groups = settingsCategoriesByGroup()
        assertEquals(
            listOf(SettingsGroup.GLOBAL, SettingsGroup.WORKSPACE, SettingsGroup.OTHER),
            groups.map { it.first }
        )
        assertEquals(
            listOf(
                SettingsCategory.APPEARANCE,
                SettingsCategory.PLAYBACK,
                SettingsCategory.PRIVACY
            ),
            groups[0].second
        )
        assertEquals(
            listOf(SettingsCategory.DATA_BACKUP, SettingsCategory.ADVANCED),
            groups[1].second
        )
        assertEquals(listOf(SettingsCategory.ABOUT), groups[2].second)
    }

    @Test
    fun categoryRoute_matchesNavArgumentId() {
        SettingsCategory.entries.forEach { category ->
            assertEquals("settings/${category.id}", settingsCategoryRoute(category))
        }
    }
}
