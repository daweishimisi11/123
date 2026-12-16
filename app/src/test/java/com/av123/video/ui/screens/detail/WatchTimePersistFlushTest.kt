package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Video
import com.av123.video.data.repository.watchDayKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * R21a 回归：切后台/低内存走 persistProgressNow / persistProgressNowSuspend 时，
 * 未满 30s 阈值的观看时长必须立即刷盘，且重复调用 / onCleared 不重复累计。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchTimePersistFlushTest {

    private val video = Video(id = "watch-flush-1", title = "t", category = "")
    private val day = watchDayKey()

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

    private fun awaitPlayMs(dao: FakeWatchDailyDao, expected: Long, timeoutMs: Long = 3_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (dao.playMsOf(day) == expected) return
            Thread.sleep(10L)
        }
        assertEquals(expected, dao.playMsOf(day))
    }

    private fun invokeOnCleared(vm: DetailViewModel) {
        val onCleared = DetailViewModel::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        onCleared.invoke(vm)
    }

    @Test
    fun `persistProgressNow flushes sub-threshold watch time to database`() {
        val watchDailyDao = FakeWatchDailyDao()
        val vm = createDetailViewModel(video, watchDailyDao = watchDailyDao).also { createdViewModels += it }

        vm.onPlayingElapsed(5_000L)
        Thread.sleep(200L)
        assertEquals("未满 30s 阈值不应落库", 0L, watchDailyDao.playMsOf(day))

        vm.savePlaybackProgress(0, 12_000L, 100_000L)
        vm.persistProgressNow()

        awaitPlayMs(watchDailyDao, 5_000L)
    }

    @Test
    fun `repeated persistProgressNow and onCleared do not double count`() {
        val watchDailyDao = FakeWatchDailyDao()
        val vm = createDetailViewModel(video, watchDailyDao = watchDailyDao).also { createdViewModels += it }

        vm.onPlayingElapsed(5_000L)
        vm.savePlaybackProgress(0, 12_000L, 100_000L)
        vm.persistProgressNow()
        awaitPlayMs(watchDailyDao, 5_000L)

        vm.persistProgressNow()
        invokeOnCleared(vm)
        Thread.sleep(300L)

        assertEquals("重复刷盘不得重复累计", 5_000L, watchDailyDao.playMsOf(day))
    }

    @Test
    fun `persistProgressNow flushes watch time without latest playback progress`() {
        val watchDailyDao = FakeWatchDailyDao()
        val vm = createDetailViewModel(video, watchDailyDao = watchDailyDao).also { createdViewModels += it }

        vm.onPlayingElapsed(4_000L)
        vm.persistProgressNow()

        awaitPlayMs(watchDailyDao, 4_000L)
    }

    @Test
    fun `persistProgressNowSuspend flushes sub-threshold watch time`() {
        val watchDailyDao = FakeWatchDailyDao()
        val vm = createDetailViewModel(video, watchDailyDao = watchDailyDao).also { createdViewModels += it }

        vm.onPlayingElapsed(7_000L)
        vm.savePlaybackProgress(0, 12_000L, 100_000L)
        runBlocking { vm.persistProgressNowSuspend() }

        awaitPlayMs(watchDailyDao, 7_000L)
    }

    @Test
    fun `persistProgressNowSuspend flushes watch time without latest playback progress`() {
        val watchDailyDao = FakeWatchDailyDao()
        val vm = createDetailViewModel(video, watchDailyDao = watchDailyDao).also { createdViewModels += it }

        vm.onPlayingElapsed(6_000L)
        runBlocking { vm.persistProgressNowSuspend() }

        awaitPlayMs(watchDailyDao, 6_000L)
    }
}
