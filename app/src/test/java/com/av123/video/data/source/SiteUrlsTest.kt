package com.av123.video.data.source

import org.junit.Assert.assertEquals
import org.junit.Test

class SiteUrlsTest {

    @Test
    fun `pathAndQuery keeps path and query for valid urls`() {
        assertEquals("/cn/v/snos-461?page=2", SiteUrls.pathAndQuery("https://123av.com/cn/v/snos-461?page=2"))
        assertEquals("/video/abc", SiteUrls.pathAndQuery("https://ltxjav.com/video/abc"))
    }

    @Test
    fun `pathAndQuery returns empty for malformed urls instead of throwing`() {
        assertEquals("", SiteUrls.pathAndQuery("https://123av.com/cn/v/a b"))
        assertEquals("", SiteUrls.pathAndQuery("http://[invalid"))
    }
}
