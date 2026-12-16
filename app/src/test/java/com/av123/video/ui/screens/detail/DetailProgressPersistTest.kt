package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 立即持久化回归：门槛只拦新建历史行，分片进度无条件写，阻塞写在清理后仍生效 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailProgressPersistTest {

    private data class EpisodeWrite(
        val videoKey: String,
        val episodeIndex: Int,
        val positionMs: Long,
        val durationMs: Long
    )

    private class RecordingSink(
        var hasHistoryEntry: Boolean = false
    ) : PlaybackProgressSink {
        val episodeWrites = mutableListOf<EpisodeWrite>()
        val historyWrites = mutableListOf<Pair<Long, Long>>()

        override fun saveEpisodeProgress(
            videoKey: String,
            episodeIndex: Int,
            positionMs: Long,
            durationMs: Long
        ) {
            episodeWrites += EpisodeWrite(videoKey, episodeIndex, positionMs, durationMs)
        }

        override suspend fun hasHistoryEntry(videoId: String, siteId: String): Boolean =
            hasHistoryEntry

        override suspend fun updateHistory(
            video: Video,
            positionMs: Long,
            durationMs: Long,
            episodeIndex: Int
        ) {
            historyWrites += positionMs to durationMs
        }
    }

    private val video = Video(id = "persist-1", title = "t", category = "")
    private lateinit var sink: RecordingSink
    private lateinit var viewModel: DetailViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        sink = RecordingSink()
        viewModel = createDetailViewModel(video, sink = sink)
    }

    @After
    fun tearDown() {
        viewModel.clearForTest()
        Dispatchers.resetMain()
    }

    @Test
    fun `under threshold skips history but still writes episode progress`() {
        viewModel.savePlaybackProgress(0, 12_000L, 100_000L)
        sink.historyWrites.clear()

        viewModel.persistProgressNow(blocking = true)

        assertTrue("门槛未过且无历史行，不应新建历史", sink.historyWrites.isEmpty())
        assertTrue("分片进度必须无条件写入", sink.episodeWrites.isNotEmpty())
        assertEquals(12_000L, sink.episodeWrites.last().positionMs)
        assertEquals(100_000L, sink.episodeWrites.last().durationMs)
    }

    @Test
    fun `existing history row is updated regardless of threshold`() {
        sink.hasHistoryEntry = true
        viewModel.savePlaybackProgress(0, 12_000L, 100_000L)
        sink.historyWrites.clear()

        viewModel.persistProgressNow(blocking = true)

        assertEquals(listOf(12_000L to 100_000L), sink.historyWrites)
    }

    @Test
    fun `blocking write survives onCleared`() {
        sink.hasHistoryEntry = true
        viewModel.savePlaybackProgress(0, 30_000L, 100_000L)
        sink.historyWrites.clear()

        // 模拟 NavBackStackEntry 销毁：onCleared 内部必须同步完成持久化
        val onCleared = DetailViewModel::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        onCleared.invoke(viewModel)

        assertEquals(listOf(30_000L to 100_000L), sink.historyWrites)
    }
}
