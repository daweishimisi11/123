package com.av123.video.ui.screens.channels

import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.tpdb.TpdbClient
import com.av123.video.ui.screens.detail.FakePageCacheDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelTpdbSearchTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        Dispatchers.resetMain()
    }

    @Test
    fun `慢响应旧搜索晚到时不覆盖新搜索候选与选中项`() {
        val oldArrived = CountDownLatch(1)
        val releaseOld = CountDownLatch(1)
        val newArrived = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("q=Alpha") -> {
                        oldArrived.countDown()
                        releaseOld.await(5, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(200)
                            .setBody(performerJson("old-1", "Old Candidate"))
                    }
                    path.contains("q=Beta") -> {
                        newArrived.countDown()
                        MockResponse().setResponseCode(200)
                            .setBody(performerJson("new-1", "New Candidate"))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val viewModel = createViewModel()
        try {
            viewModel.searchTpdbByQuery("Alpha")
            assertTrue("旧搜索请求应已发出", oldArrived.await(5, TimeUnit.SECONDS))

            viewModel.searchTpdbByQuery("Beta")
            assertTrue("新搜索请求应已发出", newArrived.await(5, TimeUnit.SECONDS))
            awaitCondition {
                val state = viewModel.tpdbSheetState.value
                !state.isLoading && state.candidates.map { it.id } == listOf("new-1")
            }

            releaseOld.countDown()
            Thread.sleep(500)

            val state = viewModel.tpdbSheetState.value
            assertFalse("新搜索完成后不应停留在加载态", state.isLoading)
            assertEquals("旧搜索响应不得覆盖新搜索候选", listOf("new-1"), state.candidates.map { it.id })
            assertEquals("new-1", state.selectedCandidateId)
            assertNull(state.errorMessage)
        } finally {
            releaseOld.countDown()
        }
    }

    @Test
    fun `旧搜索晚到失败不得覆盖新搜索成功状态`() {
        val oldArrived = CountDownLatch(1)
        val releaseOld = CountDownLatch(1)
        val newArrived = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("q=Alpha") -> {
                        oldArrived.countDown()
                        releaseOld.await(5, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(401).setBody("Unauthorized")
                    }
                    path.contains("q=Beta") -> {
                        newArrived.countDown()
                        MockResponse().setResponseCode(200)
                            .setBody(performerJson("new-1", "New Candidate"))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val viewModel = createViewModel()
        try {
            viewModel.searchTpdbByQuery("Alpha")
            assertTrue("旧搜索请求应已发出", oldArrived.await(5, TimeUnit.SECONDS))

            viewModel.searchTpdbByQuery("Beta")
            assertTrue("新搜索请求应已发出", newArrived.await(5, TimeUnit.SECONDS))
            awaitCondition {
                val state = viewModel.tpdbSheetState.value
                !state.isLoading && state.candidates.map { it.id } == listOf("new-1")
            }

            releaseOld.countDown()
            Thread.sleep(500)

            val state = viewModel.tpdbSheetState.value
            assertFalse("旧失败不得把新搜索改回加载态", state.isLoading)
            assertNull("旧搜索失败不得写入错误信息", state.errorMessage)
            assertEquals(listOf("new-1"), state.candidates.map { it.id })
            assertEquals("new-1", state.selectedCandidateId)
        } finally {
            releaseOld.countDown()
        }
    }

    @Test
    fun `编号反查旧响应晚到时不覆盖新搜索候选`() {
        val lookupArrived = CountDownLatch(1)
        val releaseLookup = CountDownLatch(1)
        val queryArrived = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("q=SSIS-001") -> {
                        lookupArrived.countDown()
                        releaseLookup.await(5, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(200)
                            .setBody(
                                """{"data":[{"performers":[{"id":"lookup-1","name":"Lookup Candidate","face":"https://cdn.example/lookup.jpg"}]}]}"""
                            )
                    }
                    path.contains("q=Beta") -> {
                        queryArrived.countDown()
                        MockResponse().setResponseCode(200)
                            .setBody(performerJson("new-1", "New Candidate"))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val viewModel = createViewModel()
        try {
            viewModel.lookupTpdbByCode("SSIS-001")
            assertTrue("编号反查请求应已发出", lookupArrived.await(5, TimeUnit.SECONDS))

            viewModel.searchTpdbByQuery("Beta")
            assertTrue("新搜索请求应已发出", queryArrived.await(5, TimeUnit.SECONDS))
            awaitCondition {
                val state = viewModel.tpdbSheetState.value
                !state.isLoading && state.candidates.map { it.id } == listOf("new-1")
            }

            releaseLookup.countDown()
            Thread.sleep(500)

            val state = viewModel.tpdbSheetState.value
            assertFalse(state.isLoading)
            assertEquals("编号反查旧响应不得覆盖新搜索候选", listOf("new-1"), state.candidates.map { it.id })
            assertEquals("new-1", state.selectedCandidateId)
            assertNull(state.errorMessage)
        } finally {
            releaseLookup.countDown()
        }
    }

    @Test
    fun `打开匹配面板重置状态并取消在途搜索`() {
        val oldArrived = CountDownLatch(1)
        val releaseOld = CountDownLatch(1)
        val defaultArrived = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("q=Old") -> {
                        oldArrived.countDown()
                        releaseOld.await(5, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(200)
                            .setBody(performerJson("old-1", "Old Candidate"))
                    }
                    path.contains("Alpha") -> {
                        defaultArrived.countDown()
                        MockResponse().setResponseCode(200)
                            .setBody(performerJson("default-1", "Default Candidate"))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val profile = ActressProfile(name = "Alpha Star", siteId = SITE_ID)
        val viewModel = createViewModel(profile = profile)
        val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val collector = stateScope.launch { viewModel.state.collect { } }
        try {
            awaitCondition { viewModel.state.value.actressProfile != null }

            viewModel.searchTpdbByQuery("Old")
            assertTrue("旧搜索请求应已发出", oldArrived.await(5, TimeUnit.SECONDS))

            viewModel.openTpdbMatchSheet()
            assertTrue("打开面板后的默认搜索应已发出", defaultArrived.await(5, TimeUnit.SECONDS))
            awaitCondition {
                val state = viewModel.tpdbSheetState.value
                !state.isLoading && state.candidates.map { it.id } == listOf("default-1")
            }

            releaseOld.countDown()
            Thread.sleep(500)

            val state = viewModel.tpdbSheetState.value
            assertEquals("Alpha Star", state.query)
            assertFalse(state.isLoading)
            assertEquals(listOf("default-1"), state.candidates.map { it.id })
            assertEquals("default-1", state.selectedCandidateId)
            assertNull(state.errorMessage)
        } finally {
            releaseOld.countDown()
            collector.cancel()
            stateScope.cancel()
        }
    }

    private fun createViewModel(profile: ActressProfile? = null): ChannelViewModel {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val dataSource = if (profile != null) {
            ProfileVideoDataSource(SITE_ID, profile)
        } else {
            com.av123.video.ui.screens.detail.FakeVideoDataSource(
                SITE_ID,
                Video(id = "v1", title = "t", category = "")
            )
        }
        val repository = VideoRepository(
            dataSource = dataSource,
            scope = scope,
            errorReporter = ErrorReporter(),
            pageCacheStore = PageCacheStore(FakePageCacheDao())
        )
        return ChannelViewModel(
            repository = repository,
            siteId = SITE_ID,
            path = "/cn/actresses/test",
            label = "Test",
            tpdbClient = TpdbClient(baseUrl = server.url("/").toString()),
            tokenProvider = { "tok" }
        )
    }

    private fun awaitCondition(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("等待条件超时", condition())
    }

    private fun performerJson(id: String, name: String): String =
        """{"data":[{"id":"$id","slug":"${id}","name":"$name","face":"https://cdn.example/$id.jpg"}]}"""

    private class ProfileVideoDataSource(
        override val siteId: String,
        private val profile: ActressProfile
    ) : VideoDataSource {
        override suspend fun fetchHomeFeed(): HomeFeed =
            HomeFeed(emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(), siteId = siteId)

        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(emptyList(), siteId = siteId)

        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = CategoryPage(
            videos = emptyList(),
            actressProfile = profile,
            siteId = siteId
        )

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail = VideoDetail(null)
        override suspend fun search(keyword: String, page: Int): CategoryPage =
            CategoryPage(emptyList(), siteId = siteId)

        override suspend fun parseRelatedFromRenderedHtml(
            html: String,
            baseUrlHint: String
        ): List<Video> = emptyList()
    }

    private companion object {
        const val SITE_ID = "123av"
    }
}
