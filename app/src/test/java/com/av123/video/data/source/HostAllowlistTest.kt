package com.av123.video.data.source

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostAllowlistTest {

    private val allowlist = HostAllowlist(
        baseUrl = "https://123av.com/",
        embedHosts = listOf("sadie-shop.site"),
        mediaHosts = listOf("*.true*.site", "*.realpuremind.site", "cdn.example.com")
    )

    private val dynamicAllowlist = HostAllowlist(
        baseUrl = "https://123av.com/",
        embedHosts = listOf("sadie-shop.site"),
        mediaHosts = listOf("*.true*.site"),
        allowDynamicMediaHosts = true
    )

    @Test
    fun embed_allowsBaseAndConfiguredHostOnly() {
        assertTrue(allowlist.isAllowedEmbed("https://123av.com/cn/v/1"))
        assertTrue(allowlist.isAllowedEmbed("https://sadie-shop.site/embed/1"))
        assertFalse(allowlist.isAllowedEmbed("https://evil.example/x"))
        assertFalse(allowlist.isAllowedEmbed("http://sadie-shop.site/embed/1"))
    }

    @Test
    fun media_wildcardHandlesSubdomainAndScheme() {
        assertTrue(allowlist.isAllowedMedia("https://806l.trueboldmove.site/a.m3u8"))
        assertTrue(allowlist.isAllowedMedia("https://8vpr.realpuremind.site/a.m3u8"))
        assertTrue(allowlist.isAllowedMedia("https://CDN.EXAMPLE.COM/a.m3u8"))
        assertFalse(allowlist.isAllowedMedia("https://trueboldmove.site/a.m3u8"))
        assertFalse(allowlist.isAllowedMedia("http://cdn.example.com/a.m3u8"))
    }

    @Test
    fun navigation_allowsEmbedAndMediaButNotUnknown() {
        assertTrue(allowlist.isAllowedNavigation("https://123av.com/cn"))
        assertTrue(allowlist.isAllowedNavigation("https://806l.trueboldmove.site/a.m3u8"))
        assertFalse(allowlist.isAllowedNavigation("https://evil.example/"))
    }

    @Test
    fun emptyAllowlist_failsClosedForMedia() {
        val empty = HostAllowlist("https://123av.com", emptyList(), emptyList())

        assertTrue(empty.isAllowedEmbed("https://123av.com/cn"))
        assertFalse(empty.isAllowedMedia("https://cdn.example.com/a.m3u8"))
    }

    @Test
    fun dynamicMedia_requiresTrustedPageAndHttps() {
        assertTrue(
            dynamicAllowlist.isAllowedMedia(
                "https://new-cdn.example/video.m3u8",
                "https://sadie-shop.site"
            )
        )
        assertFalse(
            dynamicAllowlist.isAllowedMedia(
                "https://new-cdn.example/video.m3u8",
                "https://evil.example"
            )
        )
        assertFalse(dynamicAllowlist.isAllowedMedia("https://new-cdn.example/video.m3u8"))
        assertFalse(
            dynamicAllowlist.isAllowedMedia(
                "http://new-cdn.example/video.m3u8",
                "https://sadie-shop.site"
            )
        )
    }

    @Test
    fun dynamicMedia_blocksLocalAndPrivateAddresses() {
        val trusted = "https://sadie-shop.site"

        assertFalse(dynamicAllowlist.isAllowedMedia("https://localhost/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://127.0.0.1/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://192.168.1.10/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://169.254.1.1/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://[::1]/a.m3u8", trusted))
    }

    @Test
    fun dynamicMedia_blocksNonCanonicalIpv4LoopbackAndPrivateForms() {
        val trusted = "https://sadie-shop.site"

        // 非规范 IPv4：Chromium/InetAddress 会按十进制/八进制/简写解析成回环或私网地址，
        // 不能因为不符合标准四段点分十进制就当作普通域名放行。
        assertFalse(dynamicAllowlist.isAllowedMedia("https://127.1/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://2130706433/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://0x7f000001/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://0177.0.0.1/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://012.0.0.1/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://127.0.0.01/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://0x7f.0.0.1/a.m3u8", trusted))
        // 规范公网 IP 与普通域名仍正常放行
        assertTrue(dynamicAllowlist.isAllowedMedia("https://8.8.8.8/a.m3u8", trusted))
        assertTrue(dynamicAllowlist.isAllowedMedia("https://1.0.0.1/a.m3u8", trusted))
        assertTrue(dynamicAllowlist.isAllowedMedia("https://new-cdn.example/a.m3u8", trusted))
    }

    @Test
    fun dynamicMedia_blocksDnsRebindingAndReservedHosts() {
        val trusted = "https://sadie-shop.site"

        // DNS 重绑定 / 固定回环域名：不是 IP 字面量，也必须拦截
        assertFalse(dynamicAllowlist.isAllowedMedia("https://127.0.0.1.nip.io/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://foo.sslip.io/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://lvh.me/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://localtest.me/a.m3u8", trusted))
        // 保留给内部/私网使用的域名后缀
        assertFalse(dynamicAllowlist.isAllowedMedia("https://nas.internal/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://nas.lan/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://nas.home/a.m3u8", trusted))
        assertFalse(dynamicAllowlist.isAllowedMedia("https://nas.corp/a.m3u8", trusted))
        // 正常公网动态 host 仍放行，不受后缀拦截影响
        assertTrue(dynamicAllowlist.isAllowedMedia("https://new-cdn.example/a.m3u8", trusted))
    }

    @Test
    fun dynamicMedia_doesNotOpenMainFrameNavigation() {
        assertFalse(dynamicAllowlist.isAllowedNavigation("https://new-cdn.example/video.m3u8"))
        assertTrue(dynamicAllowlist.isAllowedNavigation("https://806l.trueboldmove.site/a.m3u8"))
    }
}
