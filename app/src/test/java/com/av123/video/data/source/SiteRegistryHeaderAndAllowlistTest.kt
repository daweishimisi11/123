package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteRegistryHeaderAndAllowlistTest {

    private fun testBundle(): SiteConfigBundle = SiteConfigBundle(
        schemaVersion = 2,
        version = 3,
        sites = listOf(
            JsoupSiteConfig(
                schemaVersion = 2,
                id = DEFAULT_SITE_ID,
                version = 3,
                displayName = "123av",
                shortBadge = "123av",
                parserKind = "jsoup",
                sendSiteReferer = true,
                baseUrl = "https://123av.com/",
                localePath = "/cn",
                embedHosts = listOf("sadie-shop.site"),
                mediaHosts = listOf("*.true*.site", "*.realpuremind.site"),
                allowDynamicMediaHosts = true
            ),
            JsoupSiteConfig(
                schemaVersion = 2,
                id = LTXJAV_SITE_ID,
                version = 2,
                displayName = "LtxJav",
                shortBadge = "LTX",
                parserKind = "ltxjav",
                sendSiteReferer = true,
                baseUrl = "https://ltxjav.com/",
                localePath = "",
                embedHosts = emptyList(),
                mediaHosts = listOf("media*.ltxjav.com"),
                allowDynamicMediaHosts = true
            )
        )
    )

    @Test
    fun routeHeadersForUrl_injectsRefererForConfiguredSites_andSkipsWhenDisabledOrThirdParty() {
        val registry = SiteRegistry(bundleProvider = ::testBundle)

        val avPageHeaders = registry.routeHeadersForUrl("https://123av.com/cn/v/snos-461")
        assertEquals("https://123av.com/", avPageHeaders["Referer"])
        assertEquals("https://123av.com", avPageHeaders["Origin"])

        val avEmbedHeaders = registry.routeHeadersForUrl("https://sadie-shop.site/e/abc")
        assertEquals("https://123av.com/", avEmbedHeaders["Referer"])

        val avMediaHeaders = registry.routeHeadersForUrl("https://cdn.truecdn.site/hls/master.m3u8")
        assertEquals("https://123av.com/", avMediaHeaders["Referer"])

        val ltxEmbedHeaders = registry.routeHeadersForUrl("https://ltxjav.com/embed/snos-461")
        assertEquals("https://ltxjav.com/", ltxEmbedHeaders["Referer"])
        assertEquals("https://ltxjav.com", ltxEmbedHeaders["Origin"])

        val ltxMediaHeaders = registry.routeHeadersForUrl("https://media8.ltxjav.com/abc/playlist.m3u8")
        assertEquals("https://ltxjav.com/", ltxMediaHeaders["Referer"])
        assertEquals("https://ltxjav.com", ltxMediaHeaders["Origin"])

        assertTrue(registry.routeHeadersForUrl("https://example-cdn.invalid/cover.jpg").isEmpty())

        val noRefererRegistry = SiteRegistry(
            bundleProvider = {
                val base = testBundle()
                base.copy(sites = base.sites.map { it.copy(sendSiteReferer = false) })
            }
        )
        assertTrue(noRefererRegistry.routeHeadersForUrl("https://ltxjav.com/embed/snos-461").isEmpty())
    }

    @Test
    fun ltxAllowlist_permitsSameOriginEmbedAndMediaCdn_andBlocksHttpOrPrivateHosts() {
        val registry = SiteRegistry(bundleProvider = ::testBundle)
        val ltxAllowlist = registry.allowlistFor(LTXJAV_SITE_ID)

        assertTrue(ltxAllowlist.isAllowedEmbed("https://ltxjav.com/embed/snos-461"))
        assertTrue(ltxAllowlist.isAllowedConfiguredMedia("https://media8.ltxjav.com/stream/playlist.m3u8"))
        assertTrue(ltxAllowlist.isAllowedConfiguredMedia("https://media6.ltxjav.com/thumbnail/snos-461.webp"))
        assertFalse(ltxAllowlist.isAllowedEmbed("http://ltxjav.com/embed/snos-461"))
        assertFalse(
            ltxAllowlist.isAllowedMedia(
                url = "https://127.0.0.1/playlist.m3u8",
                trustedPageOrigin = "https://ltxjav.com"
            )
        )
        assertFalse(
            ltxAllowlist.isAllowedMedia(
                url = "https://10.0.0.5/playlist.m3u8",
                trustedPageOrigin = "https://ltxjav.com"
            )
        )
    }
}
