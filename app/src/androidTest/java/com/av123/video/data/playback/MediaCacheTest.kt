package com.av123.video.data.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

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

    @Test
    fun removeAutoOriginals_defersDeletionWhilePlaybackActiveAndCleansOnRelease(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaCache.tryClear(context)
        val auto = MediaCache.get(context)
        val store = MediaCache.getIndexStore(context)
        val videoId = "active-cleanup-video"
        val key = "$videoId#0:/s0.ts"
        store.removeVideo(videoId)
        writeKey(auto, key, byteArrayOf(1, 2, 3, 4))
        store.record(key, MediaCacheVideoMeta(videoId = videoId, episodeIndex = 0, title = "播放中清理避让"))

        MediaCache.onPlayerCreated(videoId)
        try {
            val removedNow = MediaCache.removeAutoOriginals(context, listOf(key), videoId)
            assertFalse(removedNow)
            assertTrue(auto.keys.contains(key))
            assertTrue(key in MediaCache.pendingAutoCleanupKeysForTest(videoId))
        } finally {
            MediaCache.onPlayerReleased(videoId)
        }

        // 播放器释放后 ioScope 后置清理会移除该自动池原件
        var cleared = false
        repeat(40) {
            if (!auto.keys.contains(key)) {
                cleared = true
                return@repeat
            }
            delay(50L)
        }
        assertTrue(cleared)
        assertTrue(MediaCache.pendingAutoCleanupKeysForTest(videoId).isEmpty())
        store.removeVideo(videoId)
        MediaCache.tryClear(context)
    }

    @Test
    fun dynamicAutoOrStagingDataSource_routesDownloadingVideoWritesToOfflineCache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaCache.tryClear(context)
        val auto = MediaCache.get(context)
        val offline = MediaCache.getOffline(context)
        val store = MediaCache.getIndexStore(context)
        val videoId = "routing-dl-video"
        val segUrl = "https://cdn.example.com/routing/seg0.ts"
        val expectedKey = "$videoId#0:/routing/seg0.ts"
        val payload = byteArrayOf(9, 8, 7, 6, 5, 4)

        store.removeVideo(videoId)
        runCatching { auto.removeResource(expectedKey) }
        runCatching { offline.removeResource(expectedKey) }
        MediaCache.markDiskCacheUnlocked(videoId)
        MediaCache.markManualDownloadActive(videoId, 0, token = 99L)
        try {
            val upstream = DataSource.Factory {
                object : BaseDataSource(true) {
                    private var pos = 0
                    override fun open(dataSpec: DataSpec): Long {
                        pos = 0
                        return payload.size.toLong()
                    }
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (pos >= payload.size) return C.RESULT_END_OF_INPUT
                        val n = minOf(length, payload.size - pos)
                        System.arraycopy(payload, pos, buffer, offset, n)
                        pos += n
                        return n
                    }
                    override fun getUri(): Uri = Uri.parse(segUrl)
                    override fun close() = Unit
                }
            }
            val meta = MediaCacheVideoMeta(videoId = videoId, episodeIndex = 0, title = "边播边下分流")
            val ds = MediaCache.cacheDataSourceFactory(context, upstream, meta).createDataSource()
            val spec = DataSpec.Builder().setUri(Uri.parse(segUrl)).build()
            ds.open(spec)
            val buf = ByteArray(16)
            var total = 0
            while (true) {
                val n = ds.read(buf, total, buf.size - total)
                if (n == C.RESULT_END_OF_INPUT) break
                total += n
            }
            ds.close()

            assertEquals(payload.size, total)
            assertTrue(offline.keys.contains(expectedKey))
            assertFalse(auto.keys.contains(expectedKey))
        } finally {
            MediaCache.clearManualDownloadActive(videoId, 0, token = 99L)
            runCatching { offline.removeResource(expectedKey) }
            runCatching { auto.removeResource(expectedKey) }
            store.removeVideo(videoId)
            MediaCache.tryClear(context)
        }
    }

    @Test
    fun promoteStagingToOffline_movesTargetEpisodeChunksIntoOfflineWithoutTouchingAuto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        MediaCache.tryClear(context)
        val auto = MediaCache.get(context)
        val offline = MediaCache.getOffline(context)
        val store = MediaCache.getIndexStore(context)
        val videoId = "staging-promote-video"
        val ep0Key = "$videoId#0:/seg0.ts"
        val ep1Key = "$videoId#1:/seg0.ts"
        val ep0Bytes = byteArrayOf(1, 2, 3, 4)
        val ep1Bytes = byteArrayOf(5, 6, 7, 8)

        store.removeVideo(videoId)
        runCatching { offline.removeResource(ep0Key) }
        runCatching { offline.removeResource(ep1Key) }

        MediaCache.stageOrCommitCapturedChunk(
            context,
            StagedMediaChunk(
                videoId = videoId,
                episodeIndex = 0,
                cacheKey = ep0Key,
                uriString = "https://cdn.example.com/ep0/seg0.ts",
                position = 0L,
                length = ep0Bytes.size.toLong(),
                bytes = ep0Bytes
            )
        )
        MediaCache.stageOrCommitCapturedChunk(
            context,
            StagedMediaChunk(
                videoId = videoId,
                episodeIndex = 1,
                cacheKey = ep1Key,
                uriString = "https://cdn.example.com/ep1/seg0.ts",
                position = 0L,
                length = ep1Bytes.size.toLong(),
                bytes = ep1Bytes
            )
        )

        MediaCache.promoteStagingToOffline(
            context = context,
            videoId = videoId,
            episodeIndex = 0,
            fallbackMeta = MediaCacheVideoMeta(videoId = videoId, episodeIndex = 0, title = "半缓存升格")
        )

        assertTrue(offline.keys.contains(ep0Key))
        assertFalse(auto.keys.contains(ep0Key))
        assertFalse(offline.keys.contains(ep1Key))
        assertNotNull(MediaCache.readMemoryStagedSlice(ep1Key, 0L, ep1Bytes.size.toLong()))

        runCatching { offline.removeResource(ep0Key) }
        store.removeVideo(videoId)
        MediaCache.tryClear(context)
    }

    @Test
    fun ensureOfflineCoversCached_skipsManualCoverWithoutTouchingOfflineStore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val code = "MANUAL-SKIP-001"
        val manualUrl = "https://image.example/manual-skip-001-rm.jpg"
        OfflineCoverStore.deleteCover(context, manualUrl, code)
        val dir = File(context.applicationContext.filesDir, OfflineCoverStore.DIR_NAME)
        val filesBefore = dir.listFiles()?.map { it.name }?.sorted().orEmpty()

        runBlocking {
            MediaCache.ensureOfflineCoversCached(
                context = context,
                primaryCoverUrl = manualUrl,
                fallbackCoverUrl = "https://ltx.example/manual-skip-001.webp",
                normalizedCode = code,
                siteId = DEFAULT_SITE_ID,
                isCoverResolvedFromPeer = false,
                isManualCover = true
            )
        }

        assertNull(OfflineCoverStore.existingCoverFile(context, manualUrl, code))
        assertFalse(OfflineCoverStore.hasStandard123Cover(context, code))
        val filesAfter = dir.listFiles()?.map { it.name }?.sorted().orEmpty()
        assertEquals(filesBefore, filesAfter)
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
