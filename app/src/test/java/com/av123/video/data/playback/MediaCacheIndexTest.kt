package com.av123.video.data.playback

import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

        // record() 采用防抖异步落盘，测试立即重建实例前需显式刷新待写脏数据
        store.flushIfDirty()

        // 重新实例化验证持久化与汇总；未归类 key 不再作为展示项
        val reloaded = MediaCacheIndexStore(indexFile)
        val liveStats = mapOf(
            "v1#0:/seg0.css" to (100_000L to 1),
            "v1#0:/seg1.css" to (200_000L to 1),
            "v2#0:/seg0.css" to (500_000L to 2),
            "legacy-unmapped-key" to (50_000L to 1)
        )
        val reconcile = reloaded.reconcileOrphanKeys(liveStats.keys, emptySet())
        assertTrue(reconcile.adoptedKeys.isEmpty())
        assertEquals(setOf("legacy-unmapped-key"), reconcile.orphanKeys)

        val summary = reloaded.summarize(liveStats)
        assertEquals(2, summary.size)
        assertEquals("v2", summary[0].videoId)
        assertEquals(500_000L, summary[0].bytes)
        assertEquals(2, summary[0].segmentCount)
        assertEquals("v1", summary[1].videoId)
        assertEquals(300_000L, summary[1].bytes)
        assertEquals(2, summary[1].segmentCount)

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

        // 当 v2 也被 SimpleCache LRU 淘汰后，summarize 应自动剪除过期映射，且不再生成未归类桶
        val afterEvict = reloaded.summarize(mapOf("legacy-unmapped-key" to (50_000L to 1)))
        assertTrue(afterEvict.isEmpty())
    }

    @Test
    fun `manifest snapshot, dual pool summarize, pin state, and clearAutoOnly work together`() {
        val indexFile = File(tempFolder.root, "exo-media-index-dual.json")
        val store = MediaCacheIndexStore(indexFile)

        store.saveManifest(
            meta = MediaCacheVideoMeta(
                videoId = "v1",
                episodeIndex = 0,
                title = "Offline Candidate",
                code = "OFF-001"
            ),
            manifest = MediaManifestSnapshot(
                episodeIndex = 0,
                mediaPlaylistUri = "https://cdn.example.com/v1/master.m3u8",
                mediaPlaylistRaw = "#EXTM3U\n#EXTINF:5.0,\nseg0.ts\n#EXTINF:5.0,\nseg1.ts\n#EXT-X-ENDLIST",
                baseUri = "https://cdn.example.com/v1/",
                segmentKeys = listOf("v1#0:/seg0.ts", "v1#0:/seg1.ts", "v1#0:/seg2.ts", "v1#0:/seg3.ts"),
                segmentDurationsMs = listOf(5_000L, 5_000L, 5_000L, 5_000L),
                totalDurationMs = 20_000L
            ),
            nowMs = 1_000L
        )
        store.saveOfflineVideo(
            Video(
                id = "v1",
                title = "Offline Candidate",
                category = "高清",
                code = "OFF-001",
                episodes = listOf(Episode(name = "正片", url = "https://site.example.com/v1"))
            ),
            pinned = true,
            nowMs = 1_100L
        )
        store.record(
            cacheKey = "v2#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v2", episodeIndex = 0, title = "Auto Only"),
            nowMs = 1_200L
        )

        val reloaded = MediaCacheIndexStore(indexFile)
        assertTrue(reloaded.isPinned("v1"))
        assertNotNull(reloaded.getOfflineVideo("v1"))
        assertNotNull(reloaded.findOfflineManifestByPlaylistUri("https://cdn.example.com/v1/master.m3u8"))

        val summary = reloaded.summarize(
            autoKeyStats = mapOf("v2#0:/seg0.ts" to (120_000L to 1)),
            offlineKeyStats = mapOf(
                "v1#0:/seg0.ts" to (50_000L to 1),
                "v1#0:/seg1.ts" to (50_000L to 1)
            )
        )
        val v1 = summary.first { it.videoId == "v1" }
        assertTrue(v1.isPinned)
        assertEquals(0L, v1.autoBytes)
        assertEquals(100_000L, v1.offlineBytes)
        assertEquals(4, v1.totalSegments)
        assertEquals(0.5f, v1.coverageFraction, 0.01f)
        assertEquals(
            listOf(
                SegmentCacheState.OFFLINE_PINNED,
                SegmentCacheState.OFFLINE_PINNED,
                SegmentCacheState.UNCACHED,
                SegmentCacheState.UNCACHED
            ),
            v1.coverageSlots
        )

        reloaded.clearAutoOnly(remainingOfflineKeys = setOf("v1#0:/seg0.ts", "v1#0:/seg1.ts"))
        assertTrue(reloaded.isPinned("v1"))
        assertNotNull(reloaded.getOfflineVideo("v1"))
        val afterClearAuto = reloaded.summarize(
            autoKeyStats = emptyMap(),
            offlineKeyStats = mapOf(
                "v1#0:/seg0.ts" to (50_000L to 1),
                "v1#0:/seg1.ts" to (50_000L to 1)
            )
        )
        assertEquals(1, afterClearAuto.size)
        assertEquals("v1", afterClearAuto[0].videoId)
    }

    @Test
    fun `buildCoverageSlots downsamples and prioritizes offline pinned segments`() {
        val keys = List(10) { "k$it" }
        val slots = buildCoverageSlots(
            segmentKeys = keys,
            autoKeys = setOf("k1", "k3"),
            offlineKeys = setOf("k0", "k8"),
            maxBuckets = 5
        )
        assertEquals(
            listOf(
                SegmentCacheState.OFFLINE_PINNED, // k0 + k1 -> offline wins
                SegmentCacheState.AUTO_CACHED,    // k2 + k3
                SegmentCacheState.UNCACHED,       // k4 + k5
                SegmentCacheState.UNCACHED,       // k6 + k7
                SegmentCacheState.OFFLINE_PINNED  // k8 + k9
            ),
            slots
        )
    }

    @Test
    fun `selectSegmentIndicesInRange returns overlapping segment indices`() {
        val durations = listOf(4_000L, 4_000L, 4_000L, 4_000L, 4_000L)
        assertEquals(
            listOf(1, 2, 3),
            selectSegmentIndicesInRange(durations, startMs = 5_000L, endMs = 14_000L)
        )
        assertEquals(
            listOf(0, 1, 2, 3, 4),
            selectSegmentIndicesInRange(durations, startMs = 0L, endMs = 20_000L)
        )
        assertEquals(emptyList<Int>(), selectSegmentIndicesInRange(emptyList(), 0L, 10_000L))
    }

    @Test
    fun `videoIdsNeedingManifestBackfill detects missing or zero-hit manifests`() {
        val indexFile = File(tempFolder.root, "exo-media-index-backfill.json")
        val store = MediaCacheIndexStore(indexFile)

        store.record(
            cacheKey = "v_no_manifest#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v_no_manifest", title = "No Manifest")
        )
        store.saveManifest(
            meta = MediaCacheVideoMeta(videoId = "v_good", title = "Good"),
            manifest = MediaManifestSnapshot(
                episodeIndex = 0,
                mediaPlaylistUri = "https://example.com/good.m3u8",
                mediaPlaylistRaw = "#EXTM3U\n#EXTINF:5.0,\nseg0.ts",
                baseUri = "https://example.com/",
                segmentKeys = listOf("v_good#0:/seg0.ts")
            )
        )
        store.record(
            cacheKey = "v_mismatch#0:/1080p_seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v_mismatch", title = "Mismatch")
        )
        store.saveManifest(
            meta = MediaCacheVideoMeta(videoId = "v_mismatch", title = "Mismatch"),
            manifest = MediaManifestSnapshot(
                episodeIndex = 0,
                mediaPlaylistUri = "https://example.com/480p.m3u8",
                mediaPlaylistRaw = "#EXTM3U\n#EXTINF:5.0,\n480p_seg0.ts",
                baseUri = "https://example.com/",
                segmentKeys = listOf("v_mismatch#0:/480p_seg0.ts")
            )
        )

        val live = setOf(
            "v_no_manifest#0:/seg0.ts",
            "v_good#0:/seg0.ts",
            "v_mismatch#0:/1080p_seg0.ts"
        )
        val candidates = store.videoIdsNeedingManifestBackfill(
            autoKeys = live,
            offlineKeys = emptySet()
        ).toSet()
        assertEquals(setOf("v_no_manifest", "v_mismatch"), candidates)
    }

    @Test
    fun `record persists new key mapping immediately and clearAll removes the index file`() {
        val indexFile = File(tempFolder.root, "exo-media-index-debounce.json")
        val store = MediaCacheIndexStore(indexFile)

        store.record(
            cacheKey = "v1#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v1", title = "Debounced")
        )
        // 影片的首个 key 决定索引条目是否存在，必须立即落盘，防止缓存文件先落地但映射丢失
        assertTrue(indexFile.exists())

        store.flushIfDirty()
        assertTrue(indexFile.exists())
        val reloaded = MediaCacheIndexStore(indexFile)
        assertEquals(
            listOf("v1#0:/seg0.ts"),
            reloaded.keysForVideo("v1", setOf("v1#0:/seg0.ts"))
        )

        store.record(
            cacheKey = "v2#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v2", title = "Pending")
        )
        store.clearAll()
        store.flushIfDirty()
        assertFalse(indexFile.exists())
    }

    @Test
    fun `summarize groups manual downloads separately and clearAutoOnly keeps their mapping`() {
        val indexFile = File(tempFolder.root, "exo-media-index-kind.json")
        val store = MediaCacheIndexStore(indexFile)
        store.record(
            cacheKey = "cached#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "cached", episodeIndex = 0, title = "普通缓存"),
            nowMs = 4_000L
        )
        store.record(
            cacheKey = "manual#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "manual", episodeIndex = 0, title = "手动下载"),
            nowMs = 4_100L
        )
        store.markAsManualDownload("manual", setOf(0))

        val live = mapOf(
            "cached#0:/seg0.ts" to (100_000L to 1),
            "manual#0:/seg0.ts" to (200_000L to 1)
        )
        val cacheSummary = store.summarize(live)
        assertEquals(listOf("cached"), cacheSummary.map { it.videoId })
        assertEquals(100_000L, cacheSummary[0].bytes)

        val downloadSummary = store.summarize(emptyMap(), live, KIND_DOWNLOAD)
        assertEquals(listOf("manual"), downloadSummary.map { it.videoId })
        assertEquals(200_000L, downloadSummary[0].bytes)
        assertTrue(downloadSummary[0].isManualDownload)

        store.clearAutoOnly(remainingOfflineKeys = setOf("manual#0:/seg0.ts"))
        assertEquals(KIND_DOWNLOAD, store.kindOf("manual"))
        assertTrue(store.keysForVideo("cached", live.keys).isEmpty())
        assertEquals(
            listOf("manual#0:/seg0.ts"),
            store.keysForVideo("manual", setOf("manual#0:/seg0.ts"))
        )
    }
    @Test
    fun `failed persist keeps dirty so later flush can retry writing index`() {
        val indexFile = File(tempFolder.root, "retry-index.json")
        // 用目录占住临时文件路径，强制首次立即落盘失败
        val blocker = File(tempFolder.root, "retry-index.json.tmp")
        assertTrue(blocker.mkdirs())
        val store = MediaCacheIndexStore(indexFile)

        store.record(
            cacheKey = "v1#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v1", episodeIndex = 0, title = "写入失败重试"),
            nowMs = 1_000L
        )
        assertFalse(indexFile.exists())

        assertTrue(blocker.delete())
        store.flushIfDirty()

        assertTrue(indexFile.exists())
        val reloaded = MediaCacheIndexStore(indexFile)
        assertEquals(listOf("v1#0:/seg0.ts"), reloaded.keysForVideo("v1", setOf("v1#0:/seg0.ts")))
    }

}
