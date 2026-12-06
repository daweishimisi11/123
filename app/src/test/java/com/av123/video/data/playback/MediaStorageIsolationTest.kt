package com.av123.video.data.playback

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaStorageIsolationTest {

    @Test
    fun storageKey_keepsLegacy123avBareAndNamespacesPeerSites() {
        assertEquals("snos-461", MediaStorageKeys.storageKey(DEFAULT_SITE_ID, "snos-461"))
        assertEquals("ltxjav:snos-461", MediaStorageKeys.storageKey(LTXJAV_SITE_ID, "snos-461"))
        assertEquals("ltxjav:snos-461", MediaStorageKeys.storageKey(LTXJAV_SITE_ID, "ltxjav:snos-461"))

        assertEquals(DEFAULT_SITE_ID to "snos-461", MediaStorageKeys.parseStorageKey("snos-461"))
        assertEquals(LTXJAV_SITE_ID to "snos-461", MediaStorageKeys.parseStorageKey("ltxjav:snos-461"))
    }
}
