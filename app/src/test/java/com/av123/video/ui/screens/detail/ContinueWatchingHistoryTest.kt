package com.av123.video.ui.screens.detail

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.playback.isContinueWatchingEligible
import com.av123.video.data.repository.HistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 首页「继续观看」回归：
 * - 复播后退出不能把已有时长写成 0（否则准入判断 durationMs>0 失败，记录从列表消失）；
 * - 每次进度写回都要刷新 watchedAt，保证最新播放的记录排在最前。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContinueWatchingHistoryTest {

    private val video = Video(id = "cw-1", title = "t", category = "")
    private val other = Video(id = "cw-2", title = "t2", category = "")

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

    private fun repository(dao: FakeHistoryDao): HistoryRepository =
        HistoryRepository(dao, FakeWatchDailyDao(), CoroutineScope(Dispatchers.Default))

    @Test
    fun `zero duration on progress write keeps stored duration and eligibility`() = runBlocking {
        val dao = FakeHistoryDao()
        val repo = repository(dao)

        repo.addRecord(video, positionMs = 30_000L, durationMs = 100_000L)
        // 模拟播放器尚未 READY / 退出兜底：回传 durationMs=0，但位置是已存进度
        repo.updateProgress(video, positionMs = 30_000L, durationMs = 0L)

        val row = dao.rows[DEFAULT_SITE_ID to video.id]!!
        assertEquals(30_000L, row.positionMs)
        assertEquals(100_000L, row.durationMs)
        assertTrue(isContinueWatchingEligible(row.positionMs, row.durationMs))
    }

    @Test
    fun `progress write refreshes watchedAt so latest playback sorts first`() = runBlocking {
        val dao = FakeHistoryDao()
        val repo = repository(dao)

        repo.addRecord(video, positionMs = 10_000L, durationMs = 100_000L)
        repo.addRecord(other, positionMs = 5_000L, durationMs = 100_000L)
        // 明确把视频的时间放到过去并经由仓库写回，确保初始排序「另一条」一定在最前
        val pastWatchedAt = System.currentTimeMillis() - 60_000L
        repo.restoreRecord(
            com.av123.video.data.model.WatchRecord(
                video = video,
                positionMs = 10_000L,
                durationMs = 100_000L,
                watchedAt = pastWatchedAt
            )
        )
        assertEquals(other.id, repo.getAllRecords().first().video.id)

        // 复播旧记录：只走进度写回（短于 5s 门槛，不会触发 addRecord）
        repo.updateProgress(video, positionMs = 12_000L, durationMs = 100_000L)

        val updated = dao.rows[DEFAULT_SITE_ID to video.id]!!
        assertEquals(video.id, repo.getAllRecords().first().video.id)
        assertTrue("watchedAt 必须刷新到最新", updated.watchedAt > pastWatchedAt)
        assertEquals(12_000L, updated.positionMs)
    }

    @Test
    fun `reopen then exit without progress report does not lose the record`() {
        val dao = FakeHistoryDao()
        val repo = repository(dao)
        runBlocking { repo.addRecord(video, positionMs = 30_000L, durationMs = 100_000L) }

        // 复播：VM 从历史读入进度；退出时没有任何进度回调，persist 回传 durationMs=0
        val vm = createDetailViewModel(video, historyDao = dao).also { createdViewModels += it }
        vm.persistProgressNow(blocking = true)

        val row = dao.rows[DEFAULT_SITE_ID to video.id]!!
        assertEquals(100_000L, row.durationMs)
        assertTrue(isContinueWatchingEligible(row.positionMs, row.durationMs))
    }

    @Test
    fun `persist without any progress callback leaves existing record untouched`() {
        val dao = FakeHistoryDao()
        val repo = repository(dao)
        runBlocking { repo.addRecord(video, positionMs = 30_000L, durationMs = 100_000L) }
        val before = dao.rows[DEFAULT_SITE_ID to video.id]!!

        // 播放器从未 READY：连 savePlaybackProgress 都没来过，persist 不应伪造写入
        val vm = createDetailViewModel(video, historyDao = dao).also { createdViewModels += it }
        vm.persistProgressNow(blocking = true)

        val after = dao.rows[DEFAULT_SITE_ID to video.id]!!
        assertEquals(before, after)
        assertTrue(isContinueWatchingEligible(after.positionMs, after.durationMs))
    }
}
