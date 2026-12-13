package com.av123.video.data.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class MediaCacheTest {

    @Test
    fun tryClear_deletesCachedFilesAndDatabaseIndex() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaCache.tryClear(context)
        val cache = MediaCache.get(context)
        val span = cache.startReadWrite("test-key", 0L, 4L)
        try {
            val file = cache.startFile("test-key", 0L, 4L)
            file.writeBytes(byteArrayOf(1, 2, 3, 4))
            cache.commitFile(file, 4L)
        } finally {
            cache.releaseHoleSpan(span)
        }
        assertTrue(cache.keys.contains("test-key"))

        assertTrue(MediaCache.tryClear(context))

        val reopened = MediaCache.get(context)
        assertTrue(reopened.keys.isEmpty())
        assertEquals(0L, reopened.cacheSpace)
        MediaCache.tryClear(context)
    }

    @Test
    fun clearVideo_removesOnlyTargetVideoResources() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaCache.tryClear(context)
        val cache = MediaCache.get(context)
        val store = MediaCache.getIndexStore(context)
        val targetKey = "clear-target#0:/s0.ts"
        val keepKey = "clear-keep#0:/s0.ts"

        store.removeVideo("clear-target")
        store.removeVideo("clear-keep")
        writeKey(cache, targetKey, byteArrayOf(1, 2, 3, 4))
        writeKey(cache, keepKey, byteArrayOf(5, 6, 7, 8, 9))
        store.record(
            targetKey,
            MediaCacheVideoMeta(videoId = "clear-target", episodeIndex = 0, title = "待清理影片")
        )
        store.record(
            keepKey,
            MediaCacheVideoMeta(videoId = "clear-keep", episodeIndex = 0, title = "应保留影片")
        )

        val itemsBefore = MediaCache.listCachedVideos(context)
        assertEquals(2, itemsBefore.size)
        assertTrue(itemsBefore.any { it.videoId == "clear-target" })
        assertTrue(itemsBefore.any { it.videoId == "clear-keep" })

        assertTrue(MediaCache.clearVideo(context, "clear-target"))
        val itemsAfter = MediaCache.listCachedVideos(context)
        assertEquals(1, itemsAfter.size)
        assertEquals("clear-keep", itemsAfter[0].videoId)
        assertFalse(cache.keys.contains(targetKey))
        assertTrue(cache.keys.contains(keepKey))

        store.removeVideo("clear-target")
        store.removeVideo("clear-keep")
        MediaCache.tryClear(context)
    }

    @Test
    fun offlineVideoIsolation_separatesSameSlugBetween123avAndLtxjav() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaCache.tryClear(context)

        val avVideo = Video(id = "snos-461", title = "AV Title", category = "", siteId = "123av")
        val ltxVideo = Video(id = "snos-461", title = "LTX Title", category = "", siteId = "ltxjav")
        val avKey = MediaCache.storageKey("123av", "snos-461")
        val ltxKey = MediaCache.storageKey("ltxjav", "snos-461")

        MediaCache.saveOfflineVideo(context, avVideo, pinned = true, episodeIndex = 0)
        MediaCache.saveOfflineVideo(context, ltxVideo, pinned = true, episodeIndex = 0)

        assertEquals("AV Title", MediaCache.getOfflineVideoSnapshot(context, avKey)?.title)
        assertEquals("LTX Title", MediaCache.getOfflineVideoSnapshot(context, ltxKey)?.title)

        assertTrue(MediaCache.clearVideo(context, avKey))
        assertNull(MediaCache.getOfflineVideoSnapshot(context, avKey))
        assertNotNull(MediaCache.getOfflineVideoSnapshot(context, ltxKey))
        assertTrue(MediaCache.isVideoPinned(context, ltxKey))

        assertTrue(MediaCache.clearVideo(context, ltxKey))
        assertFalse(MediaCache.isVideoPinned(context, ltxKey))
        MediaCache.tryClear(context)
    }

    @Test
    fun clearVideoSplit_autoOnlyClearKeepsManualDownloadUntouched() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaCache.tryClear(context)
        val auto = MediaCache.get(context)
        val offline = MediaCache.getOffline(context)
        val store = MediaCache.getIndexStore(context)
        val cacheKey = "split-cache#0:/s0.ts"
        val downloadKey = "split-download#0:/s0.ts"

        store.removeVideo("split-cache")
        store.removeVideo("split-download")
        runCatching { offline.removeResource(downloadKey) }
        writeKey(auto, cacheKey, byteArrayOf(1, 2, 3, 4))
        writeKey(offline, downloadKey, byteArrayOf(5, 6, 7, 8))
        store.record(
            cacheKey,
            MediaCacheVideoMeta(videoId = "split-cache", episodeIndex = 0, title = "普通缓存")
        )
        store.record(
            downloadKey,
            MediaCacheVideoMeta(videoId = "split-download", episodeIndex = 0, title = "手动下载")
        )
        store.markAsManualDownload("split-download", setOf(0))

        assertTrue(MediaCache.clearAutoCacheForVideo(context, "split-cache"))
        assertFalse(auto.keys.contains(cacheKey))
        assertTrue(offline.keys.contains(downloadKey))
        assertEquals(KIND_DOWNLOAD, store.kindOf("split-download"))
        assertTrue(
            MediaCache.listManualDownloads(context).any { it.videoId == "split-download" }
        )

        runCatching { offline.removeResource(downloadKey) }
        store.removeVideo("split-download")
    }

    @Test
    fun deleteManualDownload_removesOfflineFilesIndexAndUnattributedOrphans() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val offline = MediaCache.getOffline(context)
        val store = MediaCache.getIndexStore(context)
        val downloadKey = "split-delete#0:/s0.ts"
        val orphanKey = "split-delete#0:/orphan.ts"

        store.removeVideo("split-delete")
        writeKey(offline, downloadKey, byteArrayOf(1, 2, 3))
        // 索引无映射但文件名带 videoKey 前缀的孤儿分片
        writeKey(offline, orphanKey, byteArrayOf(4, 5))
        store.record(
            downloadKey,
            MediaCacheVideoMeta(videoId = "split-delete", episodeIndex = 0, title = "待删除下载")
        )
        store.markAsManualDownload("split-delete", setOf(0))

        assertTrue(MediaCache.deleteManualDownload(context, "split-delete"))
        assertFalse(offline.keys.contains(downloadKey))
        assertFalse(offline.keys.contains(orphanKey))
        assertTrue(store.keysForVideo("split-delete", offline.keys).isEmpty())
        assertTrue(MediaCache.listManualDownloads(context).none { it.videoId == "split-delete" })
    }

    @Test
    fun listCachedVideos_reconcilesOrphansAndNeverShowsUnattributedBucket() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val auto = MediaCache.get(context)
        val offline = MediaCache.getOffline(context)
        val store = MediaCache.getIndexStore(context)
        val seedKey = "orphan-adopt#0:/seed.ts"
        val scopedOrphan = "orphan-adopt#0:/s0.ts"
        val unknownOrphan = "orphan-unknown-key"

        store.removeVideo("orphan-adopt")
        runCatching { auto.removeResource(seedKey) }
        runCatching { auto.removeResource(scopedOrphan) }
        runCatching { offline.removeResource(unknownOrphan) }

        store.record(
            seedKey,
            MediaCacheVideoMeta(videoId = "orphan-adopt", episodeIndex = 0, title = "待对账影片")
        )
        // 有 scope 前缀但没有映射：应被回填到已有影片
        writeKey(auto, scopedOrphan, byteArrayOf(1, 2, 3))
        // 完全无法归属：应从缓存中物理删除，不再展示为「未归类历史分片」
        writeKey(offline, unknownOrphan, byteArrayOf(4, 5))

        val summary = MediaCache.listCachedVideos(context)

        assertTrue(auto.keys.contains(scopedOrphan))
        assertFalse(offline.keys.contains(unknownOrphan))
        assertTrue(summary.any { it.videoId == "orphan-adopt" })
        assertTrue(summary.none { !it.isKnownVideo })

        runCatching { auto.removeResource(seedKey) }
        runCatching { auto.removeResource(scopedOrphan) }
        store.removeVideo("orphan-adopt")
    }

    private fun writeKey(cache: SimpleCache, key: String, bytes: ByteArray) {
        val span = cache.startReadWrite(key, 0L, bytes.size.toLong())
        try {
            val file = cache.startFile(key, 0L, bytes.size.toLong())
            file.writeBytes(bytes)
            cache.commitFile(file, bytes.size.toLong())
        } finally {
            cache.releaseHoleSpan(span)
        }
    }
}
