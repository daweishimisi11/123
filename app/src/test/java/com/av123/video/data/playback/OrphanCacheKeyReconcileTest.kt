package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OrphanCacheKeyReconcileTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `first key of a video is persisted immediately without waiting for debounce`() {
        val indexFile = File(tempFolder.root, "orphan-index-immediate.json")
        val store = MediaCacheIndexStore(indexFile)
        val key = "v1#0:/seg0.css"

        store.record(
            cacheKey = key,
            meta = MediaCacheVideoMeta(videoId = "v1", title = "视频一")
        )

        // 不调用 flushIfDirty()：新映射必须已经落盘，否则缓存文件会残留为未归类分片
        val reloaded = MediaCacheIndexStore(indexFile)
        assertEquals(listOf(key), reloaded.keysForVideo("v1", setOf(key)))
    }

    @Test
    fun `orphan keys are adopted by scope or manifest and unknown keys are reported for deletion`() {
        val indexFile = File(tempFolder.root, "orphan-index-reconcile.json")
        val store = MediaCacheIndexStore(indexFile)
        val manifestKey = "v1#0:/seg0.css"
        val scopedKey = "v1#1:/seg9.css"
        val unknownKey = "legacy-unmapped-key"

        store.record(
            cacheKey = "v1#0:/seed.css",
            meta = MediaCacheVideoMeta(videoId = "v1", title = "视频一")
        )
        store.saveManifest(
            meta = MediaCacheVideoMeta(videoId = "v1", episodeIndex = 0, title = "视频一"),
            manifest = MediaManifestSnapshot(
                episodeIndex = 0,
                mediaPlaylistUri = "https://example.com/media.m3u8",
                mediaPlaylistRaw = "#EXTM3U\n#EXTINF:4,\nseg0.css\n",
                baseUri = "https://example.com/",
                segmentKeys = listOf(manifestKey),
                segmentDurationsMs = listOf(4_000L),
                totalDurationMs = 4_000L
            )
        )
        // 模拟历史数据：清单存在，但 key 映射在旧版本里丢失了
        store.removeKeyMappings(listOf(manifestKey))
        store.flushIfDirty()

        val liveKeys = setOf("v1#0:/seed.css", manifestKey, scopedKey, unknownKey)
        val result = store.reconcileOrphanKeys(liveKeys, emptySet())

        assertEquals(setOf(manifestKey, scopedKey), result.adoptedKeys)
        assertEquals(setOf(unknownKey), result.orphanKeys)
        assertEquals(listOf(manifestKey), store.keysForVideo("v1", liveKeys).filter { it == manifestKey })
        assertEquals(listOf(scopedKey), store.keysForEpisode("v1", 1, liveKeys))

        // 对账幂等：已归属的 key 不再重复处理，无法归属的 key 仍会被报告给调用方删除
        val second = store.reconcileOrphanKeys(liveKeys, emptySet())
        assertTrue(second.adoptedKeys.isEmpty())
        assertEquals(setOf(unknownKey), second.orphanKeys)
    }

    @Test
    fun `empty index never reports live keys as deletable orphans`() {
        // 索引丢失/损坏（解析失败或文件被清）时，两个池里的分片都不该被当成垃圾删掉，
        // 尤其 offline-media 里可能躺着用户手动下载的内容。
        val indexFile = File(tempFolder.root, "orphan-index-empty.json")
        val store = MediaCacheIndexStore(indexFile)

        val result = store.reconcileOrphanKeys(
            autoKeys = setOf("v1#0:/seg0.css"),
            offlineKeys = setOf("download-only-key")
        )

        assertTrue(result.adoptedKeys.isEmpty())
        assertTrue(result.orphanKeys.isEmpty())
    }

    @Test
    fun `corrupted index with a new record still never deletes pre-existing pool keys`() {
        // 索引文件损坏后，加载失败被吞并留下空 videos；此时新播放一条记录会让 videos 非空，
        // 若只靠 videos.isEmpty() 守卫，旧离线池分片会被立刻误判为孤儿物理删除。
        val indexFile = File(tempFolder.root, "orphan-index-corrupt.json")
        indexFile.writeText("{not-valid-json")
        val store = MediaCacheIndexStore(indexFile)

        store.record(
            cacheKey = "v2#0:/seg0.css",
            meta = MediaCacheVideoMeta(videoId = "v2", title = "损坏后的新视频")
        )

        val result = store.reconcileOrphanKeys(
            autoKeys = setOf("v2#0:/seg0.css"),
            offlineKeys = setOf("download-only-key")
        )

        assertTrue(result.adoptedKeys.isEmpty())
        assertTrue(result.orphanKeys.isEmpty())
    }

    @Test
    fun `summary never exposes an unattributed bucket after orphan reconciliation`() {
        val indexFile = File(tempFolder.root, "orphan-index-summary.json")
        val store = MediaCacheIndexStore(indexFile)
        store.record(
            cacheKey = "v1#0:/seg0.css",
            meta = MediaCacheVideoMeta(videoId = "v1", title = "视频一")
        )
        store.flushIfDirty()

        val liveStats = mapOf(
            "v1#0:/seg0.css" to (100_000L to 1),
            "legacy-unmapped-key" to (50_000L to 1)
        )
        store.reconcileOrphanKeys(liveStats.keys, emptySet())
        val summary = store.summarize(liveStats)

        assertEquals(1, summary.size)
        assertEquals("v1", summary[0].videoId)
        assertTrue(summary.all { it.isKnownVideo })
    }
}
