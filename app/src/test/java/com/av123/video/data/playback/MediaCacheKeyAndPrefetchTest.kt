package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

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
}
