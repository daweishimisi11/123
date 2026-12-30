package com.av123.video.ui.screens.detail

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 暂停立即落盘：已有历史行时无需等 5s 门槛，位置同步写入并可被下一页读回 */
@RunWith(AndroidJUnit4::class)
class ProgressPersistOnPauseTest {

    private class FakeDataSource(override val siteId: String, private val video: Video) : VideoDataSource {
        override suspend fun fetchHomeFeed(): HomeFeed =
            HomeFeed(emptyList(), emptyList(), emptyList(), listOf(video), emptyMap(), siteId = siteId)
        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = CategoryPage(listOf(video))
        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = CategoryPage(listOf(video))
        override suspend fun fetchVideoDetail(reference: Video): VideoDetail = VideoDetail(video)
        override suspend fun search(keyword: String, page: Int): CategoryPage = CategoryPage(emptyList())
        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

    private lateinit var context: Context
    private var database: VideoHubDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(TEST_DB)
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun persistProgressNowWritesPositionForExistingHistory() = runBlocking {
        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val scope = CoroutineScope(Dispatchers.IO)
        val video = Video(id = "pause-1", title = "t", category = "")
        val historyRepository = HistoryRepository(db.historyDao(), db.watchDailyDao(), scope)
        // 预置历史行：模拟用户已看满门槛后再次进入
        historyRepository.addRecord(video)
        val videoRepository = VideoRepository(
            FakeDataSource(video.siteId, video),
            scope,
            ErrorReporter(),
            PageCacheStore(db.pageCacheDao())
        )
        val viewModel = DetailViewModel(
            videoRepository = videoRepository,
            historyRepository = historyRepository,
            favoriteRepository = FavoriteRepository(db.favoriteDao(), db.favoriteGroupDao()),
            videoId = video.id,
            appContext = context,
            siteId = video.siteId
        )

        // init 的详情加载在 viewModelScope 异步执行；_video 未就绪时立即落盘会因 video 为空被跳过，
        // 慢设备上会产生「写入 0」的竞态，先等待详情加载完成再上报进度
        withTimeout(10_000L) { viewModel.video.filterNotNull().first() }

        viewModel.savePlaybackProgress(0, 10_000L, 100_000L)
        viewModel.persistProgressNow(blocking = true)

        assertEquals(10_000L, historyRepository.getSavedProgress(video.id).positionMs)
    }

    private companion object {
        const val TEST_DB = "progress-persist-pause-test.db"
    }
}
