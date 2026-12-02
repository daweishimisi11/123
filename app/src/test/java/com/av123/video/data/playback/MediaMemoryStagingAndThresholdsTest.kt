package com.av123.video.data.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaMemoryStagingAndThresholdsTest {

    @Test
    fun `staging cache stores and reads full and byte-range slices without touching disk`() {
        val cache = MemoryMediaStagingCache(maxBytes = 1024L, maxEntryBytes = 512L)
        val payload = byteArrayOf(10, 20, 30, 40, 50, 60)
        val meta = MediaCacheVideoMeta(videoId = "v1", episodeIndex = 0, title = "Video 1")

        val snapshot = MediaManifestSnapshot(
            episodeIndex = 0,
            mediaPlaylistUri = "https://cdn.example.com/v1/index.m3u8",
            mediaPlaylistRaw = "#EXTM3U",
            baseUri = "https://cdn.example.com/v1/",
            segmentKeys = listOf("v1#0:/seg0.ts")
        )
        cache.putManifest(meta, snapshot)
        assertTrue(
            cache.putChunk(
                StagedMediaChunk(
                    videoId = "v1",
                    episodeIndex = 0,
                    cacheKey = "v1#0:/seg0.ts",
                    uriString = "https://cdn.example.com/v1/seg0.ts",
                    position = 0L,
                    length = -1L,
                    bytes = payload,
                    videoMeta = meta
                )
            )
        )

        val full = cache.readSlice("v1#0:/seg0.ts", 0L, -1L)
        assertNotNull(full)
        assertArrayEquals(payload, full!!.second)

        val sliced = cache.readSlice("v1#0:/seg0.ts", 2L, 3L)
        assertNotNull(sliced)
        assertArrayEquals(byteArrayOf(30, 40, 50), sliced!!.second)

        assertNotNull(cache.getManifest("v1", 0))
        assertEquals(6L, cache.currentUsedBytes())

        val drained = cache.drainVideo("v1")
        assertEquals(1, drained.manifests.size)
        assertEquals(1, drained.chunks.size)
        assertEquals(0L, cache.currentUsedBytes())
        assertNull(cache.readSlice("v1#0:/seg0.ts", 0L, -1L))
        assertFalse(cache.hasDataForVideo("v1"))
    }

    @Test
    fun `staging cache evicts oldest chunks via LRU and clearVideo isolates per video`() {
        val cache = MemoryMediaStagingCache(maxBytes = 10L, maxEntryBytes = 10L)
        cache.putChunk(
            StagedMediaChunk(
                videoId = "v1",
                episodeIndex = 0,
                cacheKey = "k1",
                uriString = "https://a/1.ts",
                position = 0L,
                length = -1L,
                bytes = ByteArray(4)
            )
        )
        cache.putChunk(
            StagedMediaChunk(
                videoId = "v2",
                episodeIndex = 0,
                cacheKey = "k2",
                uriString = "https://a/2.ts",
                position = 0L,
                length = -1L,
                bytes = ByteArray(4)
            )
        )
        // 访问 k1 使其成为最近使用，接着写入 4B 触发淘汰最早未用的 k2
        assertNotNull(cache.readSlice("k1", 0L, -1L))
        cache.putChunk(
            StagedMediaChunk(
                videoId = "v1",
                episodeIndex = 0,
                cacheKey = "k3",
                uriString = "https://a/3.ts",
                position = 0L,
                length = -1L,
                bytes = ByteArray(4)
            )
        )

        assertNotNull(cache.readSlice("k1", 0L, -1L))
        assertNull(cache.readSlice("k2", 0L, -1L))
        assertNotNull(cache.readSlice("k3", 0L, -1L))
        assertEquals(8L, cache.currentUsedBytes())

        cache.clearVideo("v1")
        assertEquals(0L, cache.currentUsedBytes())
        assertFalse(cache.hasDataForVideo("v1"))
    }

    @Test
    fun `watch threshold tracker gates history at 5s and disk cache at 60s`() {
        assertEquals(5_000L, HISTORY_RECORD_THRESHOLD_MS)
        val tracker = WatchThresholdTracker()

        assertEquals(ThresholdAdvanceResult(), tracker.onElapsed(0L))
        assertEquals(ThresholdAdvanceResult(), tracker.onElapsed(4_999L))
        assertFalse(tracker.historyCommitted)
        assertFalse(tracker.diskCacheCommitted)

        // 跨越 5 秒：仅触发一次历史入库
        assertEquals(
            ThresholdAdvanceResult(shouldCommitHistory = true, shouldCommitDiskCache = false),
            tracker.onElapsed(1L)
        )
        assertTrue(tracker.historyCommitted)
        assertFalse(tracker.diskCacheCommitted)

        // 5s ~ 59.999s 不重复触发历史，也不解锁闪存
        assertEquals(ThresholdAdvanceResult(), tracker.onElapsed(54_999L))
        assertFalse(tracker.diskCacheCommitted)

        // 跨越 60 秒：仅触发一次闪存转存
        assertEquals(
            ThresholdAdvanceResult(shouldCommitHistory = false, shouldCommitDiskCache = true),
            tracker.onElapsed(1L)
        )
        assertTrue(tracker.diskCacheCommitted)

        // 之后不再重复触发
        assertEquals(ThresholdAdvanceResult(), tracker.onElapsed(30_000L))
    }

    @Test
    fun `continue watching eligibility includes long videos after 5s and excludes completed`() {
        // 2 小时影片播放 5 秒（进度 < 1%）依然应进入「继续观看」
        assertTrue(isContinueWatchingEligible(positionMs = 5_000L, durationMs = 7_200_000L))
        assertFalse(isContinueWatchingEligible(positionMs = 0L, durationMs = 7_200_000L))
        assertFalse(isContinueWatchingEligible(positionMs = 5_000L, durationMs = 0L))
        assertFalse(isContinueWatchingEligible(positionMs = 95_000L, durationMs = 100_000L))
        assertTrue(isContinueWatchingEligible(positionMs = 94_000L, durationMs = 100_000L))
    }

    @Test
    fun `watch threshold tracker respects pre-unlocked disk cache`() {
        val tracker = WatchThresholdTracker(initialDiskCacheCommitted = true)
        assertEquals(
            ThresholdAdvanceResult(shouldCommitHistory = true, shouldCommitDiskCache = false),
            tracker.onElapsed(15_000L)
        )
        assertEquals(ThresholdAdvanceResult(), tracker.onElapsed(60_000L))
    }

    @Test
    fun `computeDefaultMemoryStagingMaxBytes clamps to heap fraction with 8MB floor and 48MB ceiling`() {
        val mb = 1024L * 1024L
        assertEquals(8L * mb, computeDefaultMemoryStagingMaxBytes(32L * mb))
        assertEquals(32L * mb, computeDefaultMemoryStagingMaxBytes(192L * mb))
        assertEquals(48L * mb, computeDefaultMemoryStagingMaxBytes(512L * mb))
        assertEquals(48L * mb, computeDefaultMemoryStagingMaxBytes(Long.MAX_VALUE))
    }

    @Test
    fun `staging cache evicts oldest manifests beyond capacity limit`() {
        val cache = MemoryMediaStagingCache(maxBytes = 1024L, maxEntryBytes = 512L, maxManifests = 2)
        fun put(id: String) {
            cache.putManifest(
                MediaCacheVideoMeta(videoId = id, episodeIndex = 0, title = id),
                MediaManifestSnapshot(
                    episodeIndex = 0,
                    mediaPlaylistUri = "https://cdn.example.com/$id/index.m3u8",
                    mediaPlaylistRaw = "#EXTM3U",
                    baseUri = "https://cdn.example.com/$id/"
                )
            )
        }
        put("v1")
        put("v2")
        // 访问 v1 使其刷新为最近使用，再写入 v3 应淘汰 v2
        assertNotNull(cache.getManifest("v1", 0))
        put("v3")
        assertEquals(2, cache.manifestCount())
        assertNotNull(cache.getManifest("v1", 0))
        assertNull(cache.getManifest("v2", 0))
        assertNotNull(cache.getManifest("v3", 0))
    }
}
