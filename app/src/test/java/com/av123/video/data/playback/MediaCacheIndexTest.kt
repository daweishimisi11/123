package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaCacheIndexTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `index store groups segments by video, prunes evicted keys, and supports per-video removal`() {
        val indexFile = File(tempFolder.root, "exo-media-index.json")
        val store = MediaCacheIndexStore(indexFile)

        store.record(
            cacheKey = "v1#0:/seg0.css",
            meta = MediaCacheVideoMeta(
                videoId = "v1",
                episodeIndex = 0,
                title = "视频一",
                code = "ABC-001",
                coverUrl = "https://example.com/1.jpg"
            ),
            nowMs = 1000L
        )
        store.record(
            cacheKey = "v1#0:/seg1.css",
            meta = MediaCacheVideoMeta(videoId = "v1", episodeIndex = 0, title = "视频一"),
            nowMs = 1500L
        )
        store.record(
            cacheKey = "v2#0:/seg0.css",
            meta = MediaCacheVideoMeta(
                videoId = "v2",
                episodeIndex = 0,
                title = "视频二",
                code = "XYZ-002"
            ),
            nowMs = 2000L
        )

        // 重新实例化验证持久化与汇总（包含未归类的历史分片）
        val reloaded = MediaCacheIndexStore(indexFile)
        val liveStats = mapOf(
            "v1#0:/seg0.css" to (100_000L to 1),
            "v1#0:/seg1.css" to (200_000L to 1),
            "v2#0:/seg0.css" to (500_000L to 2),
            "legacy-unmapped-key" to (50_000L to 1)
        )
        val summary = reloaded.summarize(liveStats)
        assertEquals(3, summary.size)
        // 按占用字节从大到小排序，未归类历史分片固定排最后
        assertEquals("v2", summary[0].videoId)
        assertEquals(500_000L, summary[0].bytes)
        assertEquals(2, summary[0].segmentCount)
        assertEquals("v1", summary[1].videoId)
        assertEquals(300_000L, summary[1].bytes)
        assertEquals(2, summary[1].segmentCount)
        assertFalse(summary[2].isKnownVideo)
        assertEquals(50_000L, summary[2].bytes)

        // 验证 keysForVideo & removeVideo
        assertEquals(
            listOf("v1#0:/seg0.css", "v1#0:/seg1.css"),
            reloaded.keysForVideo("v1", liveStats.keys)
        )
        assertEquals(
            listOf("legacy-unmapped-key"),
            reloaded.keysForVideo("", liveStats.keys)
        )

        reloaded.removeVideo("v1")
        assertTrue(reloaded.keysForVideo("v1", liveStats.keys).isEmpty())

        // 当 v2 也被 SimpleCache LRU 淘汰后，summarize 应自动剪除过期映射
        val afterEvict = reloaded.summarize(mapOf("legacy-unmapped-key" to (50_000L to 1)))
        assertEquals(1, afterEvict.size)
        assertFalse(afterEvict[0].isKnownVideo)
    }
}
