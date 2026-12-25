package com.av123.video.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsFollowedSitePrefsTest {

    @Test
    fun `default followed site preference is ltx`() {
        assertEquals(FollowedSitePreference.PREFER_LTX, DEFAULT_FOLLOWED_SITE_PREFERENCE)
    }

    @Test
    fun `parse keeps manual follow current and 123 but omits default ltx`() {
        val parsed = parseFollowedViewSitePreferences(
            """{"all":"PREFER_LTX","ungrouped":"PREFER_123","group:1":"FOLLOW_CURRENT","group:2":"UNKNOWN"}"""
        )
        assertEquals(
            mapOf(
                "ungrouped" to FollowedSitePreference.PREFER_123,
                "group:1" to FollowedSitePreference.FOLLOW_CURRENT
            ),
            parsed
        )
        assertTrue(parseFollowedViewSitePreferences(null).isEmpty())
        assertTrue(parseFollowedViewSitePreferences("not-json").isEmpty())
    }

    @Test
    fun `serialize omits default ltx and round-trips manual preferences`() {
        val prefs = mapOf(
            "all" to FollowedSitePreference.PREFER_LTX,
            "ungrouped" to FollowedSitePreference.PREFER_123,
            "group:1" to FollowedSitePreference.FOLLOW_CURRENT
        )
        val raw = serializeFollowedViewSitePreferences(prefs)
        assertEquals(
            mapOf(
                "ungrouped" to FollowedSitePreference.PREFER_123,
                "group:1" to FollowedSitePreference.FOLLOW_CURRENT
            ),
            parseFollowedViewSitePreferences(raw)
        )
        assertEquals("", serializeFollowedViewSitePreferences(mapOf("all" to FollowedSitePreference.PREFER_LTX)))
    }
}
