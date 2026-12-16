package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.repository.VideoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R2 切集进度回归：
 * - 切集前必须先同步上报旧集当前帧（仍绑定旧集下标/旧代次）；
 * - 缓存命中/未命中都不能丢旧集进度或覆盖新集位置；
 * - 旧播放器 onDispose 晚到的进度回调必须因代次过期被拒绝。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailEpisodeSwitchProgressTest {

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

    private val video = Video(
        id = "r2-switch-1",
        title = "t",
        category = "",
        episodes = listOf(Episode("1"), Episode("2"), Episode("3"))
    )

    private val createdViewModels = mutableListOf<DetailViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.clearForTest() }
        createdViewModels.clear()
        Dispatchers.resetMain()
    }

    private fun newViewModel(
        repo: VideoRepository,
        sink: RecordingSink
    ): DetailViewModel = createDetailViewModel(video, sink = sink, videoRepository = repo).also {
        createdViewModels += it
    }

    private fun repositoryFor(video: Video): VideoRepository = VideoRepository(
        FakeVideoDataSource(video.siteId, video),
        CoroutineScope(Dispatchers.Default),
        ErrorReporter(),
        PageCacheStore(FakePageCacheDao())
    )

    @Test
    fun `cache hit switch reports old episode progress before switching and keeps positions`() {
        val repo = repositoryFor(video)
        val cachedEp1 = PlaybackSource("https://cdn.example/r2-ep1.m3u8")
        repo.savePlayback(video.id, 1, cachedEp1, video.siteId)
        val sink = RecordingSink()
        val vm = newViewModel(repo, sink)
        assertEquals(0, vm.playbackEpoch.value)

        assertTrue(vm.savePlaybackProgress(0, 10_000L, 100_000L, epoch = 0))

        var reportSawOldSelection = false
        vm.selectEpisode(1) {
            // 同步上报发生时尚未切换选集/代次，进度按旧集写入
            reportSawOldSelection =
                vm.selectedEpisodeIndex.value == 0 && vm.playbackEpoch.value == 0
            assertTrue(vm.savePlaybackProgress(0, 42_000L, 100_000L, epoch = 0))
        }

        assertTrue("切集前必须先同步上报旧集进度", reportSawOldSelection)
        assertEquals(1, vm.selectedEpisodeIndex.value)
        assertEquals(1, vm.playbackEpoch.value)
        assertEquals(cachedEp1.url, vm.playback.value?.url)
        assertEquals("新集未看过应从头开始", 0L, vm.resumePositionMs.value)
        assertTrue(
            "新集不应收到旧集的进度写入",
            sink.episodeWrites.none { it.episodeIndex == 1 }
        )

        vm.selectEpisode(0)
        assertEquals("切回旧集应恢复切集前上报的位置", 42_000L, vm.resumePositionMs.value)
        assertEquals(
            42_000L,
            sink.episodeWrites.last { it.episodeIndex == 0 }.positionMs
        )
    }

    @Test
    fun `cache miss switch still persists old episode progress before clearing playback`() {
        val repo = repositoryFor(video)
        val sink = RecordingSink()
        val vm = newViewModel(repo, sink)

        assertTrue(vm.savePlaybackProgress(0, 10_000L, 100_000L, epoch = 0))
        vm.selectEpisode(1) {
            assertTrue(vm.savePlaybackProgress(0, 55_000L, 100_000L, epoch = 0))
        }

        assertEquals(1, vm.selectedEpisodeIndex.value)
        assertEquals(1, vm.playbackEpoch.value)
        assertNull(vm.playback.value)
        assertEquals(0L, vm.resumePositionMs.value)
        assertEquals(
            55_000L,
            sink.episodeWrites.last { it.episodeIndex == 0 }.positionMs
        )

        vm.selectEpisode(0)
        assertEquals(55_000L, vm.resumePositionMs.value)
    }

    @Test
    fun `rapid consecutive switches keep each episode progress and reject stale epochs`() {
        val repo = repositoryFor(video)
        repo.savePlayback(video.id, 1, PlaybackSource("https://cdn.example/r2-ep1.m3u8"), video.siteId)
        repo.savePlayback(video.id, 2, PlaybackSource("https://cdn.example/r2-ep2.m3u8"), video.siteId)
        val sink = RecordingSink()
        val vm = newViewModel(repo, sink)

        assertTrue(vm.savePlaybackProgress(0, 1_000L, 100_000L, epoch = 0))
        vm.selectEpisode(1) {
            assertTrue(vm.savePlaybackProgress(0, 11_000L, 100_000L, epoch = 0))
        }
        vm.selectEpisode(2) {
            assertTrue(vm.savePlaybackProgress(1, 22_000L, 100_000L, epoch = 1))
        }

        assertEquals(2, vm.selectedEpisodeIndex.value)
        assertEquals(2, vm.playbackEpoch.value)
        assertEquals(0L, vm.resumePositionMs.value)

        // 旧集 onDispose 晚到：代次过期一律拒绝
        assertFalse(vm.savePlaybackProgress(0, 99_000L, 100_000L, epoch = 0))
        assertFalse(vm.savePlaybackProgress(1, 88_000L, 100_000L, epoch = 1))
        assertTrue(vm.savePlaybackProgress(2, 33_000L, 100_000L, epoch = 2))
        assertEquals(33_000L, vm.resumePositionMs.value)
        assertTrue(sink.episodeWrites.none { it.positionMs == 99_000L || it.positionMs == 88_000L })

        vm.selectEpisode(1)
        assertEquals(22_000L, vm.resumePositionMs.value)
        vm.selectEpisode(0)
        assertEquals(11_000L, vm.resumePositionMs.value)
    }

    @Test
    fun `late old instance progress does not overwrite new episode position or write wrong episode`() {
        val repo = repositoryFor(video)
        repo.savePlayback(video.id, 1, PlaybackSource("https://cdn.example/r2-ep1.m3u8"), video.siteId)
        val sink = RecordingSink(hasHistoryEntry = true)
        val vm = newViewModel(repo, sink)

        assertTrue(vm.savePlaybackProgress(0, 10_000L, 100_000L, epoch = 0))
        vm.selectEpisode(1) {
            assertTrue(vm.savePlaybackProgress(0, 40_000L, 100_000L, epoch = 0))
        }
        // 新集开始上报
        assertTrue(vm.savePlaybackProgress(1, 5_000L, 100_000L, epoch = 1))
        assertEquals(5_000L, vm.resumePositionMs.value)

        val writesBefore = sink.episodeWrites.size
        // 旧集播放器 onDispose 晚到，仍带旧代次/旧下标
        assertFalse(vm.savePlaybackProgress(0, 90_000L, 100_000L, epoch = 0))
        // 即使代次匹配也不允许写入非当前选集下标，避免用新集代次写旧集
        assertFalse(vm.savePlaybackProgress(0, 91_000L, 100_000L, epoch = 1))
        assertEquals(5_000L, vm.resumePositionMs.value)
        assertEquals(writesBefore, sink.episodeWrites.size)

        // 落盘后历史与分片进度仍是新集位置
        vm.persistProgressNow(blocking = true)
        assertEquals(1, sink.episodeWrites.last().episodeIndex)
        assertEquals(5_000L, sink.episodeWrites.last().positionMs)
        assertTrue(sink.historyWrites.isNotEmpty())
        assertEquals(5_000L to 100_000L, sink.historyWrites.last())
    }

    @Test
    fun `state machine reports old episode before advancing epoch and switching`() {
        val machine = EpisodeSwitchStateMachine(initialEpisodeIndex = 0, initialEpoch = 0)
        var observedIndex = -1
        var observedEpoch = -1
        var committed = false
        val switched = machine.switchEpisode(
            targetEpisodeIndex = 1,
            episodeCount = 3,
            reportCurrentProgress = {
                observedIndex = machine.currentEpisodeIndex
                observedEpoch = machine.currentEpoch
                assertFalse("上报时尚未推进代次", machine.acceptsProgress(1))
            },
            onEpisodeChanged = { committed = true }
        )

        assertTrue(switched)
        assertEquals(0, observedIndex)
        assertEquals(0, observedEpoch)
        assertTrue(committed)
        assertEquals(1, machine.currentEpisodeIndex)
        assertEquals(1, machine.currentEpoch)
        assertTrue(machine.acceptsProgress(1))
        assertFalse(machine.acceptsProgress(0))
        assertTrue(machine.acceptsProgress(null))

        var reportedAgain = false
        assertFalse(machine.switchEpisode(1, 3, { reportedAgain = true }, {}))
        assertFalse(machine.switchEpisode(3, 3, { reportedAgain = true }, {}))
        assertFalse(reportedAgain)
    }
}
