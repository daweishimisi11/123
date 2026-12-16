package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** 续播位置回归：实时写回 + 切集跟随 episodePositions，播完归零 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailResumePositionTest {

    private val video = Video(
        id = "resume-1",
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

    @Test
    fun `savePlaybackProgress updates resumePosition immediately`() {
        val vm = createDetailViewModel(video).also { createdViewModels += it }
        assertEquals(0L, vm.resumePositionMs.value)

        vm.savePlaybackProgress(episodeIndex = 1, positionMs = 5_000L, durationMs = 100_000L)

        assertEquals(5_000L, vm.resumePositionMs.value)
    }

    @Test
    fun `switchEpisode follows the last saved position of target episode`() {
        val vm = createDetailViewModel(video).also { createdViewModels += it }
        vm.savePlaybackProgress(episodeIndex = 1, positionMs = 5_000L, durationMs = 100_000L)
        vm.savePlaybackProgress(episodeIndex = 2, positionMs = 7_777L, durationMs = 100_000L)

        vm.selectEpisode(1)
        assertEquals(5_000L, vm.resumePositionMs.value)

        vm.selectEpisode(2)
        assertEquals(7_777L, vm.resumePositionMs.value)
    }

    @Test
    fun `completed playback resets persisted position to zero`() {
        assertEquals(0L, resolvePersistedPosition(100_000L, 100_000L))
        assertEquals(4_321L, resolvePersistedPosition(4_321L, 100_000L))
    }
}
