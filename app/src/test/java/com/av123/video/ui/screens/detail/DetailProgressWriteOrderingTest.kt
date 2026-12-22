package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * R13 进度/历史写入并发顺序回归：
 * 非阻塞、阻塞、挂起与 onCleared 路径必须共用同一条串行队列，
 * 先提交的旧位置绝不能覆盖后提交的新位置。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailProgressWriteOrderingTest {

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

        @Volatile
        var slowPositionMs: Long? = null

        @Volatile
        var slowDelayMs: Long = 300L

        @Volatile
        var throwCancellationOnPositionMs: Long? = null

        val slowStarted = CountDownLatch(1)
        val slowFinished = CountDownLatch(1)

        override fun saveEpisodeProgress(
            videoKey: String,
            episodeIndex: Int,
            positionMs: Long,
            durationMs: Long
        ) {
            val threadName = Thread.currentThread().name
            if (positionMs == slowPositionMs) {
                slowStarted.countDown()
                Thread.sleep(slowDelayMs)
                slowFinished.countDown()
            }
            synchronized(this) {
                episodeThreads += threadName
                episodeWrites += EpisodeWrite(videoKey, episodeIndex, positionMs, durationMs)
            }
        }

        override suspend fun hasHistoryEntry(videoId: String, siteId: String): Boolean = true

        override suspend fun updateHistory(
            video: Video,
            positionMs: Long,
            durationMs: Long,
            episodeIndex: Int
        ) {
            if (positionMs == throwCancellationOnPositionMs) {
                throw CancellationException("simulated cancel")
            }
            synchronized(this) {
                historyWrites += positionMs to durationMs
            }
        }
    }

    private val video = Video(id = "order-1", title = "t", category = "")
    private val oldPosition = 10_000L
    private val newPosition = 50_000L
    private val duration = 100_000L

    private lateinit var executor: java.util.concurrent.ExecutorService
    private lateinit var dispatcher: ExecutorCoroutineDispatcher
    private lateinit var sink: RecordingSink
    private lateinit var viewModel: DetailViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "detail-persist-order-test").apply { isDaemon = true }
        }
        dispatcher = executor.asCoroutineDispatcher()
        sink = RecordingSink()
        viewModel = createDetailViewModel(video, sink = sink, ioDispatcher = dispatcher)
    }

    @After
    fun tearDown() {
        viewModel.clearForTest()
        dispatcher.close()
        Dispatchers.resetMain()
    }

    private fun awaitExecutorIdle() {
        executor.submit { }.get(2, TimeUnit.SECONDS)
    }

    private fun invokeOnCleared(vm: DetailViewModel) {
        val onCleared = DetailViewModel::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        onCleared.invoke(vm)
    }

    @Test
    fun `non-blocking old write followed by blocking new write ends with new position`() {
        viewModel.savePlaybackProgress(0, oldPosition, duration)
        sink.slowPositionMs = oldPosition
        viewModel.persistProgressNow(blocking = false)
        assertTrue("旧位置非阻塞写应已进入串行队列", sink.slowStarted.await(2, TimeUnit.SECONDS))

        viewModel.savePlaybackProgress(0, newPosition, duration)
        viewModel.persistProgressNow(blocking = true)
        awaitExecutorIdle()

        assertEquals(newPosition, sink.episodeWrites.last().positionMs)
        assertEquals(newPosition to duration, sink.historyWrites.last())
    }

    @Test
    fun `blocking old write followed by non-blocking new write ends with new position`() {
        viewModel.savePlaybackProgress(0, oldPosition, duration)
        viewModel.persistProgressNow(blocking = true)

        viewModel.savePlaybackProgress(0, newPosition, duration)
        viewModel.persistProgressNow(blocking = false)
        awaitExecutorIdle()

        assertEquals(newPosition, sink.episodeWrites.last().positionMs)
        assertEquals(newPosition to duration, sink.historyWrites.last())
    }

    @Test
    fun `suspend persist waits for queued writes and ends with latest position`() {
        viewModel.savePlaybackProgress(0, oldPosition, duration)
        sink.slowPositionMs = oldPosition
        viewModel.persistProgressNow(blocking = false)
        assertTrue("旧位置非阻塞写应已进入串行队列", sink.slowStarted.await(2, TimeUnit.SECONDS))

        viewModel.savePlaybackProgress(0, newPosition, duration)
        runBlocking { viewModel.persistProgressNowSuspend() }

        assertTrue("挂起写返回前应已排空此前队列", sink.slowFinished.await(0, TimeUnit.MILLISECONDS))
        assertEquals(newPosition, sink.episodeWrites.last().positionMs)
        assertEquals(newPosition to duration, sink.historyWrites.last())
    }

    @Test
    fun `onCleared blocking write waits for queued writes and ends with latest position`() {
        viewModel.savePlaybackProgress(0, oldPosition, duration)
        sink.slowPositionMs = oldPosition
        viewModel.persistProgressNow(blocking = false)
        assertTrue("旧位置非阻塞写应已进入串行队列", sink.slowStarted.await(2, TimeUnit.SECONDS))

        viewModel.savePlaybackProgress(0, newPosition, duration)
        invokeOnCleared(viewModel)

        assertTrue(
            "onCleared 阻塞写应等待此前队列写入完成",
            sink.slowFinished.await(0, TimeUnit.MILLISECONDS)
        )
        assertEquals(newPosition, sink.episodeWrites.last().positionMs)
        assertEquals(newPosition to duration, sink.historyWrites.last())
    }

    @Test
    fun `cancellation in queued persist does not break subsequent writes`() {
        sink.throwCancellationOnPositionMs = oldPosition
        viewModel.savePlaybackProgress(0, oldPosition, duration)
        viewModel.persistProgressNow(blocking = true)

        viewModel.savePlaybackProgress(0, newPosition, duration)
        viewModel.persistProgressNow(blocking = true)
        awaitExecutorIdle()

        assertEquals(listOf(newPosition to duration), sink.historyWrites)
    }
}
