package com.av123.video.ui.screens.detail

import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * R20 回归：空白 sourcePageUrl 时相关推荐加载态必须快速收尾，
 * 且 onRelatedHtml / onRelatedFinished 在完成态下保持幂等。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailRelatedLoadingTest {

    private class CountingRelatedDataSource(
        override val siteId: String,
        private val video: Video,
        private val parsed: List<Video> = emptyList()
    ) : VideoDataSource {
        val parseCalls = AtomicInteger(0)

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

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail = VideoDetail(video)

        override suspend fun search(keyword: String, page: Int): CategoryPage =
            CategoryPage(emptyList())

        override suspend fun parseRelatedFromRenderedHtml(
            html: String,
            baseUrlHint: String
        ): List<Video> {
            parseCalls.incrementAndGet()
            return parsed
        }
    }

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

    private fun awaitUntil(message: String, timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                fail("等待超时: $message")
            }
            Thread.sleep(10)
        }
    }

    private fun createViewModel(
        video: Video,
        parsed: List<Video> = emptyList()
    ): Pair<DetailViewModel, CountingRelatedDataSource> {
        val source = CountingRelatedDataSource(video.siteId, video, parsed)
        val repo = VideoRepository(
            source,
            CoroutineScope(Dispatchers.Default),
            ErrorReporter(),
            PageCacheStore(FakePageCacheDao())
        )
        val vm = createDetailViewModel(video, videoRepository = repo).also { createdViewModels += it }
        return vm to source
    }

    @Test
    fun `blank sourcePageUrl finishes related loading after detail loads`() {
        val video = Video(id = "blank-url-1", title = "t", category = "", sourcePageUrl = "")
        val (viewModel, _) = createViewModel(video)

        awaitUntil("相关推荐加载结束") {
            viewModel.video.value?.id == video.id && !viewModel.relatedLoading.value
        }

        assertFalse("空白 sourcePageUrl 无 WebView 兜底，不应永久 loading", viewModel.relatedLoading.value)
    }

    @Test
    fun `non blank sourcePageUrl keeps waiting until related finished`() {
        val video = Video(
            id = "non-blank-url-1",
            title = "t",
            category = "",
            sourcePageUrl = "https://example.com/v/non-blank-url-1"
        )
        val (viewModel, _) = createViewModel(video)

        awaitUntil("详情加载完成") {
            viewModel.video.value?.id == video.id
        }

        assertTrue("非空地址仍需等待 WebView 兜底", viewModel.relatedLoading.value)

        viewModel.onRelatedFinished()
        assertFalse(viewModel.relatedLoading.value)
        viewModel.onRelatedFinished()
        assertFalse("重复完成回调不应造成状态抖动", viewModel.relatedLoading.value)
    }

    @Test
    fun `blank html and late html after finished are ignored`() {
        val video = Video(
            id = "late-html-1",
            title = "t",
            category = "",
            sourcePageUrl = "https://example.com/v/late-html-1"
        )
        val (viewModel, source) = createViewModel(video)

        awaitUntil("详情加载完成") {
            viewModel.video.value?.id == video.id
        }

        viewModel.onRelatedHtml("")
        viewModel.onRelatedHtml(null)
        assertTrue("空白 html 应被忽略，不改变加载态", viewModel.relatedLoading.value)
        assertEquals(0, source.parseCalls.get())

        viewModel.onRelatedFinished()
        assertFalse(viewModel.relatedLoading.value)

        viewModel.onRelatedHtml("<div class=\"card\">late</div>")
        Thread.sleep(200L)

        assertEquals("完成后迟到 html 不应再触发解析", 0, source.parseCalls.get())
        assertFalse("迟到 html 不应重新进入加载态", viewModel.relatedLoading.value)
    }

    @Test
    fun `duplicate same html is parsed only once`() {
        val video = Video(
            id = "dup-html-1",
            title = "t",
            category = "",
            sourcePageUrl = "https://example.com/v/dup-html-1"
        )
        val related = Video(
            id = "related-1",
            title = "r",
            category = "",
            siteId = video.siteId
        )
        val (viewModel, source) = createViewModel(video, parsed = listOf(related))

        awaitUntil("详情加载完成") {
            viewModel.video.value?.id == video.id
        }

        val html = "<div class=\"card\">same</div>"
        viewModel.onRelatedHtml(html)
        awaitUntil("首次解析完成") { source.parseCalls.get() >= 1 }
        viewModel.onRelatedHtml(html)
        Thread.sleep(200L)

        assertEquals("重复相同 html 不应重复解析", 1, source.parseCalls.get())
        assertEquals(listOf(related.id), viewModel.related.value.map { it.id })
    }
}
