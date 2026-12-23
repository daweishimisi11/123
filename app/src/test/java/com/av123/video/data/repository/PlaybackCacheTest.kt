package com.av123.video.data.repository

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `extractUrlExpiresEpochMs parses path-token and query expires timestamps`() {
        val media6Url = "https://media6.ltxjav.com/bcdn_token=HS256-abc&expires=1796810400" +
            "&token_path=%2Fvideos%2F1pon-081026-001%2F/videos/1pon-081026-001/playlist.m3u8"
        assertEquals(1796810400_000L, extractUrlExpiresEpochMs(media6Url))

        val queryUrl = "https://cdn.example.com/v/playlist.m3u8?token=xyz&expires=1800000000"
        assertEquals(1800000000_000L, extractUrlExpiresEpochMs(queryUrl))

        val millisUrl = "https://cdn.example.com/v/playlist.m3u8?expires=1800000000123"
        assertEquals(1800000000123L, extractUrlExpiresEpochMs(millisUrl))

        val media8Url = "https://media8.ltxjav.com/videos/svdvd-677/playlist.m3u8"
        assertNull(extractUrlExpiresEpochMs(media8Url))

        val url123 = "https://j2lk.cleartruevision.site/oo5/XEn0ezAckFvTgxXzG7ZKZYT9hQt3h8taW6eA6BGUg0wL2dRrxdZZ/video.m3u8"
        assertNull(extractUrlExpiresEpochMs(url123))
    }

    @Test
    fun `computePlaybackCacheExpiresAtMs differentiates static LTX, expiring LTX, and short-TTL 123`() {
        val savedAt = 1_796_800_000_000L
        val media8Url = "https://media8.ltxjav.com/videos/svdvd-677/playlist.m3u8"
        assertNull(computePlaybackCacheExpiresAtMs(media8Url, LTXJAV_SITE_ID, savedAt))

        val media6Url = "https://media6.ltxjav.com/bcdn_token=abc&expires=1796810400&token_path=%2F/playlist.m3u8"
        assertEquals(
            1_796_810_400_000L - URL_EXPIRES_SAFETY_MARGIN_MS,
            computePlaybackCacheExpiresAtMs(media6Url, LTXJAV_SITE_ID, savedAt)
        )

        val url123 = "https://j2lk.cleartruevision.site/oo5/token/video.m3u8"
        assertEquals(
            savedAt + SHORT_SITE_PLAYBACK_TTL_MS,
            computePlaybackCacheExpiresAtMs(url123, DEFAULT_SITE_ID, savedAt)
        )

        val tokenPlaylistUrl = "https://ltxjav.com/p/QgEHPA0jHtkKmXsDvIZBMi9X_Dc5DzwQ8MnVWNyEETr5kSe-9gmKmZXCOu344weh"
        assertEquals(
            savedAt + LTX_TOKEN_PLAYLIST_TTL_MS,
            computePlaybackCacheExpiresAtMs(tokenPlaylistUrl, LTXJAV_SITE_ID, savedAt)
        )
    }

    @Test
    fun `PlaybackCache persists across instances and enforces LTX expires and 123 short TTL`() = runBlocking {
        val file = tempFolder.newFile("playback-source-cache.json")
        var nowMs = 1_796_800_000_000L
        val media8Url = "https://media8.ltxjav.com/videos/svdvd-677/playlist.m3u8"
        val media6Url = "https://media6.ltxjav.com/bcdn_token=abc&expires=1796810400&token_path=%2F/playlist.m3u8"
        val url123 = "https://j2lk.cleartruevision.site/oo5/token/video.m3u8"

        val writer = PlaybackCache(persistFile = file, clockMs = { nowMs })
        writer.put("svdvd-677", 0, PlaybackSource(media8Url, mapOf("Referer" to "https://ltxjav.com/")), LTXJAV_SITE_ID)
        writer.put("1pon-081026-001", 0, PlaybackSource(media6Url), LTXJAV_SITE_ID)
        writer.put("abc-123", 0, PlaybackSource(url123), DEFAULT_SITE_ID)

        // 等待防抖落盘完成
        delay(450L)

        // 模拟冷启动后 1 小时：三者均仍有效
        nowMs += 60L * 60_000L
        val reader1h = PlaybackCache(persistFile = file, clockMs = { nowMs })
        assertEquals(media8Url, reader1h.get("svdvd-677", 0, LTXJAV_SITE_ID)?.url)
        assertEquals(media6Url, reader1h.get("1pon-081026-001", 0, LTXJAV_SITE_ID)?.url)
        assertEquals(url123, reader1h.get("abc-123", 0, DEFAULT_SITE_ID)?.url)

        // 推进到 2 小时 1 分钟后：123 短 TTL 过期；media6 接近 expires (10400s - 300s = 10100s) 仍未过期；media8 永久有效
        nowMs = 1_796_800_000_000L + 2L * 60L * 60_000L + 60_000L
        val reader2h = PlaybackCache(persistFile = file, clockMs = { nowMs })
        assertNull(reader2h.get("abc-123", 0, DEFAULT_SITE_ID))
        assertNotNull(reader2h.get("1pon-081026-001", 0, LTXJAV_SITE_ID))
        assertNotNull(reader2h.get("svdvd-677", 0, LTXJAV_SITE_ID))

        // 推进到 expires - 4 分钟（超过 5 分钟安全余量）：media6 过期，media8 仍有效
        nowMs = 1_796_810_400_000L - 4L * 60_000L
        assertNull(reader2h.get("1pon-081026-001", 0, LTXJAV_SITE_ID))
        assertEquals(media8Url, reader2h.get("svdvd-677", 0, LTXJAV_SITE_ID)?.url)

        // 手动失效 media8 后持久化清理
        reader2h.invalidate("svdvd-677", 0, LTXJAV_SITE_ID)
        delay(450L)
        val readerAfterInvalidate = PlaybackCache(persistFile = file, clockMs = { nowMs })
        assertNull(readerAfterInvalidate.get("svdvd-677", 0, LTXJAV_SITE_ID))
    }
}
