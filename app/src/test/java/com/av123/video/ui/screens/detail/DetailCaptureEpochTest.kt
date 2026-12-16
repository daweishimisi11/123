package com.av123.video.ui.screens.detail

import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.diagnostics.DiagnosticStage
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
import kotlinx.coroutines.CompletableDeferred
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
 * R3 回归：
 * - 抓流回调必须携带 epoch，旧代次成功/失败回调一律丢弃且不写状态/缓存；
 * - 当前代次回调正常接受，异步校验期间代次变化后也不得落库；
 * - retryResolve 启动即递增 captureEpoch 并让旧回调失效，刷新完成不再二次递增。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailCaptureEpochTest {

    private val video = Video(
        id = "r3-capture-1",
        title = "t",
        category = "",
        siteId = "123av",
        embedUrl = "https://site.example/embed/1",
        sourcePageUrl = "https://site.example/v/1"
    )

    private val failureEntry = DiagnosticLogEntry(
        id = 1L,
        timestampMs = 1L,
        stage = DiagnosticStage.PLAYBACK_WEBVIEW_CAPTURE,
        summary = "旧页面解析失败",
        siteId = video.siteId,
        videoId = video.id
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

    /** 首次详情请求立即返回；之后的 refreshDetail 在 [refreshGate] 放行前挂起 */
    private class ControlledVideoDataSource(
        override val siteId: String,
        private val video: Video
    ) : VideoDataSource {
        val refreshGate = CompletableDeferred<Unit>()
        var detailCalls = 0
            private set

        override suspend fun fetchHomeFeed(): HomeFeed =
            HomeFeed(emptyList(), emptyList(), emptyList(), listOf(video), emptyMap(), siteId = siteId)

        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(listOf(video))

        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = CategoryPage(listOf(video))

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail {
            detailCalls++
            if (detailCalls > 1) refreshGate.await()
            return VideoDetail(video)
        }

        override suspend fun search(keyword: String, page: Int): CategoryPage =
            CategoryPage(emptyList())

        override suspend fun parseRelatedFromRenderedHtml(
            html: String,
            baseUrlHint: String
        ): List<Video> = emptyList()
    }

    private fun repositoryFor(
        video: Video,
        dataSource: VideoDataSource = ControlledVideoDataSource(video.siteId, video)
    ): VideoRepository = VideoRepository(
        dataSource,
        CoroutineScope(Dispatchers.Default),
        ErrorReporter(),
        PageCacheStore(FakePageCacheDao())
    )

    private fun createViewModel(
        repository: VideoRepository,
        validator: suspend (String, Map<String, String>) -> Boolean = { _, _ -> true }
    ): DetailViewModel = DetailViewModel(
        videoRepository = repository,
        historyRepository = HistoryRepository(
            FakeHistoryDao(),
            FakeWatchDailyDao(),
            CoroutineScope(Dispatchers.Default)
        ),
        favoriteRepository = FavoriteRepository(FakeFavoriteDao(), FakeFavoriteGroupDao()),
        videoId = video.id,
        onDiskCacheCommitted = {},
        siteId = video.siteId,
        playbackValidator = validator
    ).also { createdViewModels += it }

    @Test
    fun `capture epoch gate accepts only current epoch and keeps legacy null compatible`() {
        assertTrue(isCaptureEpochCurrent(currentEpoch = 2, callbackEpoch = 2))
        assertFalse(isCaptureEpochCurrent(currentEpoch = 2, callbackEpoch = 1))
        assertTrue(isCaptureEpochCurrent(currentEpoch = 2, callbackEpoch = null))
    }

    @Test
    fun `stale epoch success callback is rejected without touching playback cache or validator`() {
        val repo = repositoryFor(video)
        val validatorCalls = mutableListOf<String>()
        val vm = createViewModel(repo) { url, _ ->
            validatorCalls += url
            true
        }
        assertEquals(0, vm.captureEpoch.value)

        vm.retryResolve()
        assertEquals("retryResolve 启动即递增代次", 1, vm.captureEpoch.value)

        vm.onPlaybackCaptured(
            url = "https://cdn.example/stale-old.m3u8",
            headers = mapOf("Referer" to "https://site.example/v/1"),
            epoch = 0
        )

        assertNull("旧代次成功回调不得写入播放源", vm.playback.value)
        assertTrue("旧代次回调不应触发校验", validatorCalls.isEmpty())
        assertNull(
            "旧代次成功回调不得落库",
            repo.getCachedPlayback(video.id, 0, video.siteId)
        )
    }

    @Test
    fun `stale epoch failure callback is rejected and does not set resolve failed state`() {
        val repo = repositoryFor(video)
        val vm = createViewModel(repo)

        vm.retryResolve()
        assertEquals(1, vm.captureEpoch.value)

        vm.onResolveFailed(failureEntry, epoch = 0)

        assertFalse("旧代次失败回调不得置失败态", vm.resolveFailed.value)
        assertNull("旧代次失败回调不得写失败诊断", vm.resolveError.value)

        vm.onResolveFailed(failureEntry, epoch = 1)
        assertTrue("当前代次失败回调应被接受", vm.resolveFailed.value)
        assertEquals(failureEntry, vm.resolveError.value)
    }

    @Test
    fun `current epoch success callback is accepted and persisted`() {
        val repo = repositoryFor(video)
        val validatorCalls = mutableListOf<Pair<String, Map<String, String>>>()
        val vm = createViewModel(repo) { url, headers ->
            validatorCalls += url to headers
            true
        }
        val url = "https://cdn.example/current.m3u8"
        val headers = mapOf("Referer" to "https://site.example/v/1")

        vm.onPlaybackCaptured(url, headers, epoch = 0)

        assertEquals(url, vm.playback.value?.url)
        assertEquals(headers, vm.playback.value?.headers)
        assertEquals(listOf(url to headers), validatorCalls)
        assertEquals(
            url,
            repo.getCachedPlayback(video.id, 0, video.siteId)?.url
        )
    }

    @Test
    fun `async validation result is discarded when epoch advances before save`() {
        val repo = repositoryFor(video)
        val validationGate = CompletableDeferred<Unit>()
        val vm = createViewModel(repo) { _, _ ->
            validationGate.await()
            true
        }
        val url = "https://cdn.example/slow-validation.m3u8"

        vm.onPlaybackCaptured(url, mapOf("Referer" to "https://site.example/v/1"), epoch = 0)
        assertEquals(url, vm.playback.value?.url)

        // 校验挂起期间重试：代次前进，旧校验结果不能再落库
        vm.retryResolve()
        assertEquals(1, vm.captureEpoch.value)
        validationGate.complete(Unit)

        assertNull(
            "旧代次异步校验完成后不得落库",
            repo.getCachedPlayback(video.id, 0, video.siteId)
        )
    }

    @Test
    fun `retryResolve increments epoch before refresh completes and old callbacks stay rejected`() {
        val dataSource = ControlledVideoDataSource(video.siteId, video)
        val repo = repositoryFor(video, dataSource)
        val vm = createDetailViewModel(video, videoRepository = repo).also { createdViewModels += it }
        assertEquals(0, vm.captureEpoch.value)
        assertEquals(1, dataSource.detailCalls)

        vm.retryResolve()

        assertEquals("刷新尚未完成时就应先递增代次", 1, vm.captureEpoch.value)
        assertEquals(2, dataSource.detailCalls)

        // 刷新挂起期间旧 WebView 仍可能回调：旧代次一律丢弃
        vm.onPlaybackCaptured(
            "https://cdn.example/old-page.m3u8",
            mapOf("Referer" to "https://site.example/v/1"),
            epoch = 0
        )
        vm.onResolveFailed(failureEntry, epoch = 0)
        assertNull(vm.playback.value)
        assertFalse(vm.resolveFailed.value)
        assertNull(vm.resolveError.value)
        assertNull(repo.getCachedPlayback(video.id, 0, video.siteId))

        dataSource.refreshGate.complete(Unit)
        assertEquals("刷新完成后不得二次递增导致新 WebView 代次错位", 1, vm.captureEpoch.value)
    }
}
