package com.av123.video.data.playback

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaStorageIsolationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun storageKey_keepsLegacy123avBareAndNamespacesPeerSites() {
        assertEquals("snos-461", MediaStorageKeys.storageKey(DEFAULT_SITE_ID, "snos-461"))
        assertEquals("ltxjav:snos-461", MediaStorageKeys.storageKey(LTXJAV_SITE_ID, "snos-461"))
        assertEquals("ltxjav:snos-461", MediaStorageKeys.storageKey(LTXJAV_SITE_ID, "ltxjav:snos-461"))

        assertEquals(DEFAULT_SITE_ID to "snos-461", MediaStorageKeys.parseStorageKey("snos-461"))
        assertEquals(LTXJAV_SITE_ID to "snos-461", MediaStorageKeys.parseStorageKey("ltxjav:snos-461"))
    }

    @Test
    fun `index kind separates manual downloads from cache summaries`() {
        val store = MediaCacheIndexStore(File(tempFolder.root, "isolation-index.json"))
        store.record(
            cacheKey = "cache#0:/s0.ts",
            meta = MediaCacheVideoMeta(videoId = "cache", episodeIndex = 0, title = "普通缓存"),
            nowMs = 1_000L
        )
        store.record(
            cacheKey = "download#0:/s0.ts",
            meta = MediaCacheVideoMeta(videoId = "download", episodeIndex = 0, title = "手动下载"),
            nowMs = 1_100L
        )
        store.markAsManualDownload("download", setOf(0))

        val live = mapOf(
            "cache#0:/s0.ts" to (100L to 1),
            "download#0:/s0.ts" to (200L to 1)
        )
        val cacheItems = store.summarize(live, emptyMap(), KIND_CACHE)
        assertEquals(listOf("cache"), cacheItems.map { it.videoId })
        assertTrue(cacheItems.none { it.isManualDownload })

        val downloadItems = store.summarize(emptyMap(), live, KIND_DOWNLOAD)
        assertEquals(listOf("download"), downloadItems.map { it.videoId })
        assertTrue(downloadItems.all { it.isManualDownload })
        assertEquals(200L, downloadItems[0].bytes)
    }

    @Test
    fun `clearAutoOnly retains download index and its offline key mapping`() {
        val store = MediaCacheIndexStore(File(tempFolder.root, "clear-auto-index.json"))
        store.record(
            cacheKey = "cache#0:/s0.ts",
            meta = MediaCacheVideoMeta(videoId = "cache", episodeIndex = 0, title = "普通缓存"),
            nowMs = 2_000L
        )
        store.record(
            cacheKey = "download#0:/s0.ts",
            meta = MediaCacheVideoMeta(videoId = "download", episodeIndex = 0, title = "手动下载"),
            nowMs = 2_100L
        )
        store.markAsManualDownload("download", setOf(0))

        store.clearAutoOnly(
            remainingOfflineKeys = setOf("download#0:/s0.ts"),
            protectedVideoIds = store.downloadVideoIds()
        )

        assertEquals(KIND_DOWNLOAD, store.kindOf("download"))
        assertEquals(
            listOf("download#0:/s0.ts"),
            store.keysForVideo("download", setOf("download#0:/s0.ts"))
        )
        assertTrue(store.keysForVideo("cache", setOf("cache#0:/s0.ts")).isEmpty())
    }
    @Test
    fun `manual download entry keeps its cover alive for other deletions`() {
        val store = MediaCacheIndexStore(File(tempFolder.root, "cover-download-index.json"))
        store.record(
            cacheKey = "download#0:/s0.ts",
            meta = MediaCacheVideoMeta(
                videoId = "download",
                episodeIndex = 0,
                title = "手动下载",
                coverUrl = "https://img.example/download.jpg"
            ),
            nowMs = 1_000L
        )
        store.markAsManualDownload("download", setOf(0))

        assertTrue(
            store.isCoverStillPinned(
                coverUrl = "https://img.example/download.jpg",
                excludeVideoId = "other-video"
            )
        )
    }

}
