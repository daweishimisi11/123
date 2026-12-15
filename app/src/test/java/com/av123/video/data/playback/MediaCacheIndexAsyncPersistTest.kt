package com.av123.video.data.playback

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

class MediaCacheIndexAsyncPersistTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingDispatcher(
        private val delegate: CoroutineDispatcher
    ) : CoroutineDispatcher() {
        val threads: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val dispatchCount = AtomicInteger(0)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatchCount.incrementAndGet()
            delegate.dispatch(context, Runnable {
                threads += Thread.currentThread().name
                block.run()
            })
        }
    }

    private fun awaitUntil(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10L)
        }
        assertTrue("等待异步落盘超时", condition())
    }

    @Test
    fun `saveEpisodeProgress persists on dedicated writer thread and coalesces updates`() {
        val indexFile = File(tempFolder.root, "async-progress-index.json")
        val callerThread = Thread.currentThread().name
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "media-index-writer-test").apply { isDaemon = true }
        }
        val dispatcher = RecordingDispatcher(executor.asCoroutineDispatcher())
        try {
            val store = MediaCacheIndexStore(
                indexFile = indexFile,
                persistDispatcher = dispatcher,
                progressPersistDebounceMs = 150L
            )
            store.record(
                cacheKey = "v1#0:/seg0.ts",
                meta = MediaCacheVideoMeta(videoId = "v1", title = "异步进度"),
                nowMs = 1_000L
            )
            assertTrue("新影片首个 key 仍需立即落盘", indexFile.exists())
            val beforeProgress = indexFile.readText()

            store.saveEpisodeProgress("v1", 0, 10_000L, 100_000L, nowMs = 2_000L)
            store.saveEpisodeProgress("v1", 0, 20_000L, 100_000L, nowMs = 3_000L)
            store.saveEpisodeProgress("v1", 0, 30_000L, 100_000L, nowMs = 4_000L)
            store.saveEpisodeProgress("v1", 0, 40_000L, 100_000L, nowMs = 5_000L)

            assertEquals("调用线程不应同步写盘", beforeProgress, indexFile.readText())

            awaitUntil {
                val current = indexFile.readText()
                current != beforeProgress && current.contains("40000")
            }

            val reloaded = MediaCacheIndexStore(indexFile)
            assertEquals(40_000L, reloaded.getEpisodeProgress("v1")[0]?.positionMs)
            assertEquals(100_000L, reloaded.getEpisodeProgress("v1")[0]?.durationMs)

            assertTrue("应在注入的 writer dispatcher 上执行", dispatcher.threads.isNotEmpty())
            assertTrue(
                "实际线程=${dispatcher.threads}",
                dispatcher.threads.all { it.startsWith("media-index-writer-test") }
            )
            assertFalse(dispatcher.threads.any { it.startsWith(callerThread) })
            assertTrue(
                "连续进度更新应合并为单次防抖落盘，实际 dispatch=${dispatcher.dispatchCount.get()}",
                dispatcher.dispatchCount.get() <= 3
            )
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `flushIfDirty synchronously persists latest progress for reload`() {
        val indexFile = File(tempFolder.root, "flush-progress-index.json")
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "media-index-writer-flush-test").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val store = MediaCacheIndexStore(
                indexFile = indexFile,
                persistDispatcher = dispatcher,
                progressPersistDebounceMs = 5_000L
            )
            store.record(
                cacheKey = "v1#0:/seg0.ts",
                meta = MediaCacheVideoMeta(videoId = "v1", title = "刷新进度"),
                nowMs = 1_000L
            )
            store.saveEpisodeProgress("v1", 0, 25_000L, 100_000L, nowMs = 2_000L)
            store.flushIfDirty()

            val reloaded = MediaCacheIndexStore(indexFile)
            assertEquals(25_000L, reloaded.getEpisodeProgress("v1")[0]?.positionMs)
        } finally {
            executor.shutdownNow()
        }
    }
}
