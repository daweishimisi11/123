package com.av123.video.data.repository

import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlaybackCacheWarmupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class TrackingFile(path: String) : File(path) {
        var isFileCalls = 0
        var lengthCalls = 0

        override fun isFile(): Boolean {
            isFileCalls++
            return super.isFile()
        }

        override fun length(): Long {
            lengthCalls++
            return super.length()
        }
    }

    private suspend fun awaitFileContent(file: File, timeoutMs: Long = 3_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (file.isFile && file.length() > 0L) return
            delay(10L)
        }
        assertTrue("等待持久化文件写入超时", file.isFile && file.length() > 0L)
    }

    @Test
    fun `async load skips disk on construct and get until warmUp completes`() = runBlocking {
        val file = tempFolder.newFile("playback-source-cache.json")
        val url = "https://media8.ltxjav.com/videos/warm/playlist.m3u8"
        val writer = PlaybackCache(persistFile = file)
        writer.put("warm-1", 0, PlaybackSource(url), LTXJAV_SITE_ID)
        awaitFileContent(file)

        val tracking = TrackingFile(file.path)
        val cache = PlaybackCache(persistFile = tracking, loadSynchronously = false)

        assertEquals("构造期不应读盘", 0, tracking.isFileCalls)
        assertEquals("构造期不应读盘", 0, tracking.lengthCalls)
        assertNull("warmUp 完成前 get 应返回 null", cache.get("warm-1", 0, LTXJAV_SITE_ID))
        assertEquals("首次 get 不应读盘", 0, tracking.isFileCalls)
        assertEquals("首次 get 不应读盘", 0, tracking.lengthCalls)

        withContext(Dispatchers.IO) { cache.warmUp() }

        assertTrue("warmUp 应读取持久化文件", tracking.isFileCalls > 0)
        assertEquals(url, cache.get("warm-1", 0, LTXJAV_SITE_ID)?.url)
    }
}
