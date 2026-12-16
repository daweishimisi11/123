package com.av123.video.ui.screens.detail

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
import org.junit.Before
import org.junit.Test

/** 缓存播放源进入 READY 后视为已验证，不再被起播看门狗按“缓存地址”再次作废 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailPlaybackCacheStateTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `onPlaybackReady clears cached flag so watchdog does not rearm`() {
        val video = Video(id = "ready-1", title = "t", category = "")
        val repo = VideoRepository(
            FakeVideoDataSource(video.siteId, video),
            CoroutineScope(Dispatchers.Default),
            ErrorReporter(),
            PageCacheStore(FakePageCacheDao())
        )
        val cached = PlaybackSource("https://cdn.example/ready.m3u8", emptyMap())
        repo.savePlayback(video.id, 0, cached, video.siteId)

        val viewModel = createDetailViewModel(video, videoRepository = repo)
        try {
            assertEquals(cached.url, viewModel.playback.value?.url)

            viewModel.onPlaybackReady()

            val field = DetailViewModel::class.java
                .getDeclaredField("playbackFromCache")
                .apply { isAccessible = true }
            assertFalse("READY 后应视为已验证地址", field.getBoolean(viewModel))
        } finally {
            viewModel.clearForTest()
        }
    }
}
