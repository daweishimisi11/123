package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MediaCacheKeyAndPrefetchTest {

    @Test
    fun `buildMediaCacheKey honors explicit key when provided`() {
        val url = "https://cdn.example.com/v1/seg0.ts?token=abc"
        assertEquals("custom-key", buildMediaCacheKey(url, explicitKey = "custom-key"))
    }

    @Test
    fun `buildMediaCacheKey keeps full url for m3u8 playlists`() {
        val url = "https://cdn.example.com/hls/index.m3u8?token=abc&expires=1700000"
        assertEquals(url, buildMediaCacheKey(url))
    }

    @Test
    fun `buildMediaCacheKey keeps full url for LTX token playlists`() {
        val playlistA = "https://ltxjav.com/p/abc123def456"
        val playlistB = "https://www.ltxjav.com/p/xyz789?v=1"
        assertEquals(playlistA, buildMediaCacheKey(playlistA, videoScope = "snos-461#0"))
        assertEquals(playlistB, buildMediaCacheKey(playlistB, videoScope = "snos-461#0"))
    }

    @Test
    fun `buildMediaCacheKey strips ephemeral auth params from media segments while keeping resource params`() {
        val withOnlyAuth = "https://cdn.example.com/hls/seg_01.ts?token=abc123&expires=1700000000&sign=deadbeef"
        assertEquals(
            "https://cdn.example.com/hls/seg_01.ts",
            buildMediaCacheKey(withOnlyAuth)
        )

        val mixedParams = "https://cdn.example.com/seg?id=42&token=xyz&part=3&X-Amz-Signature=sig123&q-sign-time=123"
        assertEquals(
            "https://cdn.example.com/seg?id=42&part=3",
            buildMediaCacheKey(mixedParams)
        )
    }

    @Test
    fun `buildMediaCacheKey ignores rotating cdn host when videoScope is provided for segments`() {
        val cdnA = "https://jd50.softtrueheart.site/oo5/XEn0ezAck/qc/OTVkOTQ2NC12MA.css"
        val cdnB = "https://jd50.colton-studio.site/oo5/XEn0ezAck/qc/OTVkOTQ2NC12MA.css"
        val m3u8A = "https://jd50.softtrueheart.site/oo5/XEn0ezAck/qc/v.m3u8"
        val m3u8B = "https://jd50.colton-studio.site/oo5/XEn0ezAck/qc/v.m3u8"

        val keyA = buildMediaCacheKey(cdnA, videoScope = "vdd-211#0")
        val keyB = buildMediaCacheKey(cdnB, videoScope = "vdd-211#0")
        assertEquals("vdd-211#0:/oo5/XEn0ezAck/qc/OTVkOTQ2NC12MA.css", keyA)
        assertEquals(keyA, keyB)

        // 不同选集不碰撞
        assertEquals(
            "vdd-211#1:/oo5/XEn0ezAck/qc/OTVkOTQ2NC12MA.css",
            buildMediaCacheKey(cdnA, videoScope = "vdd-211#1")
        )

        // 播放列表仍保留完整 URL 以便拉取最新清单
        assertEquals(m3u8A, buildMediaCacheKey(m3u8A, videoScope = "vdd-211#0"))
        assertEquals(m3u8B, buildMediaCacheKey(m3u8B, videoScope = "vdd-211#0"))
    }

    @Test
    fun `buildMediaCacheKey normalizes rotating LTX segment token paths when videoScope provided`() {
        val tokenA = "https://media7.ltxjav.com/s/ZHU40Nj3rsztBT83m0uPIO7kRSAeqP6PKnOl0ZdFkv6PRVoly3nmQvrjBnGxtBHm/segment_000.ts"
        val tokenB = "https://media6.ltxjav.com/i/BQrGnBBi52VC3KuGLT3SXm5Xk03su2suYpynKtmwuYqVq7YkprqasU2VuSX9a2OL/segment_000.ts"

        val keyA = buildMediaCacheKey(tokenA, videoScope = "snos-461#0")
        val keyB = buildMediaCacheKey(tokenB, videoScope = "snos-461#0")
        assertEquals("snos-461#0:/ltx-seg/segment_000.ts", keyA)
        assertEquals(keyA, keyB)

        // 不同分片文件名与不同选集仍区分
        assertEquals(
            "snos-461#0:/ltx-seg/segment_001.ts",
            buildMediaCacheKey(tokenA.replace("segment_000.ts", "segment_001.ts"), videoScope = "snos-461#0")
        )
        assertEquals(
            "snos-461#1:/ltx-seg/segment_000.ts",
            buildMediaCacheKey(tokenA, videoScope = "snos-461#1")
        )

        // 不同短前缀与子域也应归一化到同一缓存键
        val tokenC = "https://cdn2.ltxjav.com/seg/AbCdEfGhIjKlMnOpQrStUvWxYz012345/segment_000.ts"
        assertEquals(keyA, buildMediaCacheKey(tokenC, videoScope = "snos-461#0"))

        // 普通短路径（非长 token）不做归一化，避免误伤
        val normalPath = "https://cdn2.ltxjav.com/hls/v1/segment_000.ts"
        assertEquals("snos-461#0:/hls/v1/segment_000.ts", buildMediaCacheKey(normalPath, videoScope = "snos-461#0"))

        // 无 videoScope 时保留 token 路径，避免跨影片碰撞
        assertNotEquals(buildMediaCacheKey(tokenA), buildMediaCacheKey(tokenB))
    }

    @Test
    fun `selectPrefetchStartSegmentIndex picks segment covering startPositionMs`() {
        // 4 个分片，每片 10 秒
        val durationsUs = listOf(10_000_000L, 10_000_000L, 10_000_000L, 10_000_000L)

        assertEquals(0, selectPrefetchStartSegmentIndex(durationsUs, 0L))
        assertEquals(0, selectPrefetchStartSegmentIndex(durationsUs, 9_500L))
        assertEquals(1, selectPrefetchStartSegmentIndex(durationsUs, 10_000L))
        assertEquals(2, selectPrefetchStartSegmentIndex(durationsUs, 25_000L))
        assertEquals(3, selectPrefetchStartSegmentIndex(durationsUs, 99_000L))
        assertEquals(0, selectPrefetchStartSegmentIndex(emptyList(), 25_000L))
    }

    @Test
    fun `isPlaylistFallbackUri matches m3u8 and LTX token playlists only`() {
        assertTrue(isPlaylistFallbackUri("https://cdn.example.com/hls/playlist.m3u8?token=abc"))
        assertTrue(isPlaylistFallbackUri("https://ltxjav.com/p/AbCdEf123456"))
        assertTrue(isPlaylistFallbackUri("https://sub.ltxjav.com/p/xyz"))
        assertFalse(isPlaylistFallbackUri("https://media7.ltxjav.com/s/token/segment_000.ts"))
        assertFalse(isPlaylistFallbackUri("https://cdn.example.com/oo5/abc/seg.css"))
        assertFalse(isPlaylistFallbackUri(""))
    }

    @Test
    fun `resolveOfflineManifestFallback falls back by videoMeta for rotated playlist uri`() {
        val tempDir = Files.createTempDirectory("manifest-fallback-test").toFile()
        try {
            val store = MediaCacheIndexStore(File(tempDir, "index.json"))
            val meta = MediaCacheVideoMeta(
                videoId = "snos-461",
                episodeIndex = 0,
                title = "Sample"
            )
            val savedManifest = MediaManifestSnapshot(
                episodeIndex = 0,
                mediaPlaylistUri = "https://ltxjav.com/p/old-token",
                mediaPlaylistRaw = "#EXTM3U\n#EXTINF:10.0,\nsegment_000.ts\n",
                baseUri = "https://ltxjav.com/p/",
                segmentKeys = listOf("snos-461#0:/ltx-seg/segment_000.ts"),
                segmentDurationsMs = listOf(10_000L)
            )
            store.saveManifest(meta = meta, manifest = savedManifest)

            // 精确匹配旧 URI
            assertEquals(
                savedManifest.mediaPlaylistRaw,
                resolveOfflineManifestFallback("https://ltxjav.com/p/old-token", store, meta)?.mediaPlaylistRaw
            )
            // token 轮换后的新播放列表 URI 仍可通过 videoMeta 命中本地清单
            assertEquals(
                savedManifest.mediaPlaylistRaw,
                resolveOfflineManifestFallback("https://ltxjav.com/p/new-token", store, meta)?.mediaPlaylistRaw
            )
            // 分片请求绝不能误回退为播放列表文本
            assertNull(
                resolveOfflineManifestFallback(
                    "https://media7.ltxjav.com/s/new-token/segment_000.ts",
                    store,
                    meta
                )
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `buildMediaCacheKey strips LTX ephemeral v signature param while keeping normal params`() {
        val segA = "https://media8.ltxjav.com/videos/sone-870/segment_030.ts" +
            "?v=1798007950-hxU-3z56pwN-Nw_iKg984w0xoyXm-gBl9TWQU3nbELI"
        val segB = "https://media8.ltxjav.com/videos/sone-870/segment_030.ts" +
            "?v=1798009999-aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789_-AA"
        val segToken = "https://media7.ltxjav.com/s/ZHU40Nj3rsztBT83m0uPIO7kRSAeqP6PKnOl0ZdFkv6PRVoly3nmQvrjBnGxtBHm/segment_030.ts"

        val keyA = buildMediaCacheKey(segA, videoScope = "ltxjav:sone-870#0")
        val keyB = buildMediaCacheKey(segB, videoScope = "ltxjav:sone-870#0")
        val keyToken = buildMediaCacheKey(segToken, videoScope = "ltxjav:sone-870#0")
        assertEquals("ltxjav:sone-870#0:/ltx-seg/segment_030.ts", keyA)
        assertEquals(keyA, keyB)
        assertEquals(keyA, keyToken)

        // 普通 v 参数与其它定位参数仍应保留
        assertEquals(
            "ltxjav:sone-870#0:/ltx-seg/segment_030.ts?v=1&part=2",
            buildMediaCacheKey(
                "https://media8.ltxjav.com/videos/sone-870/segment_030.ts?v=1&part=2",
                videoScope = "ltxjav:sone-870#0"
            )
        )
        // 混合场景：仅剥离时效 v 参数，保留 part=2
        assertEquals(
            "ltxjav:sone-870#0:/ltx-seg/segment_030.ts?part=2",
            buildMediaCacheKey(
                "https://media8.ltxjav.com/videos/sone-870/segment_030.ts?v=1798007950-hxU-3z56pwN-Nw_iKg984w0xoyXm-gBl9TWQU3nbELI&part=2",
                videoScope = "ltxjav:sone-870#0"
            )
        )
        // 非 LTX 域名不剥离 v 参数
        assertEquals(
            "vid#0:/videos/seg.ts?v=1798007950-hxU-3z56pwN-Nw_iKg984w0xoyXm-gBl9TWQU3nbELI",
            buildMediaCacheKey(
                "https://cdn.example.com/videos/seg.ts?v=1798007950-hxU-3z56pwN-Nw_iKg984w0xoyXm-gBl9TWQU3nbELI",
                videoScope = "vid#0"
            )
        )
    }

    @Test
    fun `buildMediaCacheKey strips site-level extra ephemeral query params case-insensitively`() {
        val urlA = "https://www.guru.porn/get_file/0/abc.mp4/?v-acctoken=tok1&q=720p"
        val urlB = "https://www.guru.porn/get_file/0/abc.mp4/?V-AccToken=tok2&q=720p"
        val keyA = buildMediaCacheKey(
            uriString = urlA,
            videoScope = "guru:sample-slug#1",
            extraEphemeralQueryParams = setOf("v-acctoken")
        )
        val keyB = buildMediaCacheKey(
            uriString = urlB,
            videoScope = "guru:sample-slug#1",
            extraEphemeralQueryParams = setOf("v-acctoken")
        )
        assertEquals("guru:sample-slug#1:/get_file/0/abc.mp4/?q=720p", keyA)
        assertEquals(keyA, keyB)

        // 未传入站点级参数时不剥离 v-acctoken
        val keyWithoutExtra = buildMediaCacheKey(
            uriString = urlA,
            videoScope = "guru:sample-slug#1"
        )
        assertEquals("guru:sample-slug#1:/get_file/0/abc.mp4/?v-acctoken=tok1&q=720p", keyWithoutExtra)
    }

    @Test
    fun `isLocalFilePlaybackUrl recognizes file scheme urls only`() {
        assertTrue(isLocalFilePlaybackUrl("file:///data/user/0/pkg/files/offline-mp4/abc.mp4"))
        assertTrue(isLocalFilePlaybackUrl("  FILE:///sdcard/video.mp4"))
        assertFalse(isLocalFilePlaybackUrl("https://www.guru.porn/get_file/0/abc.mp4/"))
        assertFalse(isLocalFilePlaybackUrl(""))
    }
}
