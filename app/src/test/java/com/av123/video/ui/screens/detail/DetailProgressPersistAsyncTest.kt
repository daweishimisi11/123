package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class DetailProgressPersistAsyncTest {

    private data class EpisodeWrite(
        val videoKey: String,
        val episodeIndex: Int,
        val positionMs: Long,
        val durationMs: Long
    )

    private class RecordingSink : PlaybackProgressSink {
        val episodeWrites = mutableListOf<EpisodeWrite>()
        val historyWrites = mutableListOf<Pair<Long, Long>>()
        val episodeThreads = mutableListOf<String>()
        val historyThreads = mutableListOf<String>()

        override fun saveEpisodeProgress(
            videoKey: String,
            episodeIndex: Int,
            positionMs: Long,
            durationMs: Long
        ) {
            episodeThreads += Thread.currentThread().name
            episodeWrites += EpisodeWrite(videoKey, episodeIndex, positionMs, durationMs)
        }

        override suspend fun hasHistoryEntry(videoId: String, siteId: String): Boolean = true

        override suspend fun updateHistory(
            video: Video,
            positionMs: Long,
            durationMs: Long,
            episodeIndex: Int
        ) {
            historyThreads += Thread.currentThread().name
            historyWrites += positionMs to durationMs
        }
    }

    private val video = Video(id = "persist-async-1", title = "t", category = "")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `persistProgressNowSuspend writes on io dispatcher before returning`() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "detail-persist-io-test").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val sink = RecordingSink()
            val vm = createDetailViewModel(video, sink = sink, ioDispatcher = dispatcher)
            try {
                vm.savePlaybackProgress(0, 12_000L, 100_000L)
                sink.episodeWrites.clear()
                sink.historyWrites.clear()
                sink.episodeThreads.clear()
                sink.historyThreads.clear()

                vm.persistProgressNowSuspend()

                assertEquals(listOf(12_000L to 100_000L), sink.historyWrites)
                assertTrue("分片进度应在返回前写入", sink.episodeWrites.isNotEmpty())
                assertEquals(12_000L, sink.episodeWrites.last().positionMs)
                assertTrue(sink.episodeThreads.isNotEmpty())
                assertTrue(sink.historyThreads.isNotEmpty())
                assertTrue(
                    "分片进度应落在注入的 IO 线程，实际=${sink.episodeThreads}",
                    sink.episodeThreads.all { it.startsWith("detail-persist-io-test") }
                )
                assertTrue(
                    "历史进度应落在注入的 IO 线程，实际=${sink.historyThreads}",
                    sink.historyThreads.all { it.startsWith("detail-persist-io-test") }
                )
                assertNotEquals(Thread.currentThread().name, sink.historyThreads.last())
            } finally {
                vm.clearForTest()
            }
        } finally {
            dispatcher.close()
        }
    }
}
