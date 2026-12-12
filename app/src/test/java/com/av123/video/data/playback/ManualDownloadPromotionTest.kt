package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 手动下载升格时机：下载进行中保持 cache（不提前保护），完成后才置 download，
 * 取消/失败时只回滚本次升格的选集。
 */
class ManualDownloadPromotionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `download stays cache until all target segments are promoted`() {
        val store = MediaCacheIndexStore(File(tempFolder.root, "promotion-index.json"))
        store.record(
            cacheKey = "v1#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v1", episodeIndex = 0, title = "升格测试"),
            nowMs = 1_000L
        )
        store.record(
            cacheKey = "v1#1:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v1", episodeIndex = 1, title = "升格测试"),
            nowMs = 1_100L
        )

        assertEquals(KIND_CACHE, store.kindOf("v1"))
        assertEquals(KIND_CACHE, store.kindOf("v1", 0))

        store.markAsManualDownload("v1", setOf(0))
        assertEquals(KIND_DOWNLOAD, store.kindOf("v1", 0))
        // 未升格的第 1 集仍按普通缓存处理
        assertEquals(KIND_CACHE, store.kindOf("v1", 1))

        store.markAsManualDownload("v1", setOf(1))
        assertEquals(KIND_DOWNLOAD, store.kindOf("v1", 0))
        assertEquals(KIND_DOWNLOAD, store.kindOf("v1", 1))
    }

    @Test
    fun `rollback restores cache kind for cancelled episode only`() {
        val store = MediaCacheIndexStore(File(tempFolder.root, "rollback-index.json"))
        store.record(
            cacheKey = "v2#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v2", episodeIndex = 0, title = "回滚测试"),
            nowMs = 2_000L
        )
        store.record(
            cacheKey = "v2#1:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v2", episodeIndex = 1, title = "回滚测试"),
            nowMs = 2_100L
        )
        store.markAsManualDownload("v2", setOf(0, 1))

        store.rollbackManualKind("v2", setOf(0))
        assertEquals(KIND_DOWNLOAD, store.kindOf("v2", 1))
        assertEquals(KIND_CACHE, store.kindOf("v2", 0))

        store.rollbackManualKind("v2", setOf(1))
        assertEquals(KIND_CACHE, store.kindOf("v2"))
        assertEquals(KIND_CACHE, store.kindOf("v2", 1))
    }

    @Test
    fun `removeKeyMappings drops only the written keys`() {
        val store = MediaCacheIndexStore(File(tempFolder.root, "remove-keys-index.json"))
        store.record(
            cacheKey = "v3#0:/seg0.ts",
            meta = MediaCacheVideoMeta(videoId = "v3", episodeIndex = 0, title = "映射回滚"),
            nowMs = 3_000L
        )
        store.record(
            cacheKey = "v3#0:/seg1.ts",
            meta = MediaCacheVideoMeta(videoId = "v3", episodeIndex = 0, title = "映射回滚"),
            nowMs = 3_100L
        )
        val live = setOf("v3#0:/seg0.ts", "v3#0:/seg1.ts")

        store.removeKeyMappings(listOf("v3#0:/seg0.ts"))

        assertEquals(listOf("v3#0:/seg1.ts"), store.keysForVideo("v3", live))
    }
}
