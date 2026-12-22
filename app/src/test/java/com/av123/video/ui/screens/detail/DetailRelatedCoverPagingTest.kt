package com.av123.video.ui.screens.detail

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoSite
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** 相关推荐封面按可见页懒补全：首屏仅探测前 6 条，加载更多时增量补全且不重复请求已缓存条目。 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailRelatedCoverPagingTest {

    private class InMemoryCoverMappingDao : CoverMappingDao {
        val store = ConcurrentHashMap<String, CoverMappingEntity>()
        override suspend fun get(normalizedCode: String): CoverMappingEntity? = store[normalizedCode]
        override suspend fun getBatch(codes: List<String>): List<CoverMappingEntity> =
            codes.mapNotNull { store[it] }
        override suspend fun upsert(entity: CoverMappingEntity) {
            store[entity.normalizedCode] = entity
        }
        override suspend fun delete(normalizedCode: String) {
            store.remove(normalizedCode)
        }
        override suspend fun deleteExpired(nowMs: Long) {}
        override suspend fun clear() {
            store.clear()
        }
    }

    private class RelatedVideoDataSource(
        override val siteId: String,
        private val video: Video,
        private val related: List<Video>
    ) : VideoDataSource {
        override suspend fun fetchHomeFeed(): HomeFeed =
            HomeFeed(emptyList(), emptyList(), emptyList(), listOf(video), emptyMap(), siteId = siteId)
        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(emptyList(), siteId = siteId)
        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = CategoryPage(emptyList(), siteId = siteId)
        override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
            VideoDetail(video = video, relatedStatic = related)
        override suspend fun search(keyword: String, page: Int): CategoryPage =
            CategoryPage(emptyList(), siteId = siteId)
        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

    private val createdViewModels = mutableListOf<DetailViewModel>()
    private val scopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.clearForTest() }
        createdViewModels.clear()
        scopes.forEach { it.cancel() }
        scopes.clear()
        Dispatchers.resetMain()
    }

    private fun awaitUntil(message: String, timeoutMs: Long = 15_000L, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) {
                fail("等待超时: $message")
            }
            Thread.sleep(10)
        }
    }

    private fun awaitRelatedEnrichment(viewModel: DetailViewModel) {
        runBlocking { viewModel.awaitRelatedCoverEnrichmentForTest() }
    }

    private fun testRegistry(site: VideoSite): SiteRegistry = SiteRegistry(
        customSiteFactory = { site },
        bundleProvider = {
            SiteConfigBundle(
                schemaVersion = 2,
                version = 1,
                sites = listOf(
                    JsoupSiteConfig(
                        id = DEFAULT_SITE_ID,
                        displayName = "123av",
                        baseUrl = "https://123av.example",
                        localePath = "cn",
                        videoPathSegment = "v",
                        parserKind = "123av"
                    ),
                    JsoupSiteConfig(
                        id = LTXJAV_SITE_ID,
                        displayName = "LTX",
                        baseUrl = "https://ltx.example",
                        localePath = "",
                        videoPathSegment = "videos",
                        parserKind = "ltxjav"
                    )
                )
            )
        }
    )

    private fun relatedCode(url: String): String? =
        Regex("""rel-\d{3}""").find(url)?.value

    @Test
    fun `related covers probe visible page first then incrementally enrich on loadMore`() {
        val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val requestedUrls = CopyOnWriteArrayList<String>()
        val mainVideo = Video(
            id = "main-001",
            code = "MAIN-001",
            title = "MAIN-001",
            category = "",
            synopsis = "已有简介",
            infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-01-01")),
            siteId = LTXJAV_SITE_ID
        )
        val related = (1..14).map { number ->
            val code = "rel-%03d".format(number)
            Video(
                id = code,
                code = code.uppercase(),
                title = code,
                category = "",
                coverUrl = "https://ltx.example/$code.webp",
                siteId = LTXJAV_SITE_ID
            )
        }
        val source = RelatedVideoDataSource(LTXJAV_SITE_ID, mainVideo, related)
        val registry = testRegistry(source)
        val coverResolver = CrossSiteCoverResolver(
            siteRegistry = registry,
            coverMappingDao = InMemoryCoverMappingDao(),
            rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = resolverScope),
            httpFetcher = { url ->
                requestedUrls += url
                val relatedCode = relatedCode(url)
                val mainMatch = Regex("""main-\d{3}""").find(url)?.value
                val imageCode = relatedCode ?: mainMatch
                if (imageCode != null) {
                    HttpResponse(
                        code = 200,
                        body = """<html><head><meta property="og:image" content="https://icdn.123av.me/img/$imageCode.jpg" /></head><body><h1>${imageCode.uppercase()}</h1></body></html>""",
                        headers = emptyMap()
                    )
                } else {
                    HttpResponse(code = 404, body = "", headers = emptyMap())
                }
            }
        )
        val repository = VideoRepository(
            siteRegistry = registry,
            scope = repoScope,
            errorReporter = ErrorReporter(),
            pageCacheStore = PageCacheStore(FakePageCacheDao()),
            initialSiteId = LTXJAV_SITE_ID,
            coverResolver = coverResolver,
            crossSiteRateLimiter = CrossSiteRateLimiter(
                maxConcurrency = 2,
                minIntervalMs = 0L,
                scope = resolverScope
            )
        )
        val viewModel = createDetailViewModel(mainVideo, videoRepository = repository).also {
            createdViewModels += it
        }

        awaitUntil("首屏 6 条相关推荐封面补全") {
            viewModel.related.value.size == 6 &&
                viewModel.related.value.all { it.isCoverResolvedFromPeer }
        }
        awaitRelatedEnrichment(viewModel)
        val firstPageProbed = requestedUrls.mapNotNull(::relatedCode).toSet()
        assertEquals((1..6).map { "rel-%03d".format(it) }.toSet(), firstPageProbed)
        assertTrue(requestedUrls.none { relatedCode(it)?.let { code -> code.removePrefix("rel-").toInt() > 6 } == true })

        viewModel.loadMoreRelated()
        awaitUntil("展开第二页后新增 6 条封面补全") {
            viewModel.related.value.size == 12 &&
                viewModel.related.value.all { it.isCoverResolvedFromPeer }
        }
        awaitRelatedEnrichment(viewModel)
        assertEquals(
            (1..12).map { "rel-%03d".format(it) }.toSet(),
            requestedUrls.mapNotNull(::relatedCode).toSet()
        )
        val countsAfterSecondPage = requestedUrls.mapNotNull(::relatedCode).groupingBy { it }.eachCount()
        assertTrue("前序已缓存条目不应重复探测: $countsAfterSecondPage", countsAfterSecondPage.values.all { it == 1 })

        viewModel.loadMoreRelated()
        awaitUntil("展开剩余 2 条封面补全") {
            viewModel.related.value.size == 14 &&
                viewModel.related.value.all { it.isCoverResolvedFromPeer }
        }
        awaitRelatedEnrichment(viewModel)
        assertEquals(
            (1..14).map { "rel-%03d".format(it) }.toSet(),
            requestedUrls.mapNotNull(::relatedCode).toSet()
        )
        val countsAfterFinalPage = requestedUrls.mapNotNull(::relatedCode).groupingBy { it }.eachCount()
        assertTrue("全部可见条目每条仅探测一次: $countsAfterFinalPage", countsAfterFinalPage.values.all { it == 1 })
        assertFalse(viewModel.canLoadMoreRelated.value)
    }

    @Test
    fun `cached first page skips probing beyond visible slice`() {
        val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val requestedUrls = CopyOnWriteArrayList<String>()
        val mainVideo = Video(
            id = "main-001",
            code = "MAIN-001",
            title = "MAIN-001",
            category = "",
            synopsis = "已有简介",
            infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-01-01")),
            siteId = LTXJAV_SITE_ID
        )
        val related = (1..14).map { number ->
            val code = "rel-%03d".format(number)
            Video(
                id = code,
                code = code.uppercase(),
                title = code,
                category = "",
                coverUrl = "https://ltx.example/$code.webp",
                siteId = LTXJAV_SITE_ID
            )
        }
        val coverMappingDao = InMemoryCoverMappingDao()
        (1..6).forEach { number ->
            val slug = "rel-%03d".format(number)
            coverMappingDao.store[slug.uppercase()] = CoverMappingEntity(
                normalizedCode = slug.uppercase(),
                canonicalSlug = slug,
                coverUrl123av = "https://icdn.123av.me/img/$slug.jpg",
                isNegativeHit = false,
                expiresAt = Long.MAX_VALUE,
                updatedAt = 1L
            )
        }
        val source = RelatedVideoDataSource(LTXJAV_SITE_ID, mainVideo, related)
        val registry = testRegistry(source)
        val coverResolver = CrossSiteCoverResolver(
            siteRegistry = registry,
            coverMappingDao = coverMappingDao,
            rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = resolverScope),
            httpFetcher = { url ->
                requestedUrls += url
                val relatedCode = relatedCode(url)
                val mainMatch = Regex("""main-\d{3}""").find(url)?.value
                val imageCode = relatedCode ?: mainMatch
                if (imageCode != null) {
                    HttpResponse(
                        code = 200,
                        body = """<html><head><meta property="og:image" content="https://icdn.123av.me/img/$imageCode.jpg" /></head><body><h1>${imageCode.uppercase()}</h1></body></html>""",
                        headers = emptyMap()
                    )
                } else {
                    HttpResponse(code = 404, body = "", headers = emptyMap())
                }
            }
        )
        val repository = VideoRepository(
            siteRegistry = registry,
            scope = repoScope,
            errorReporter = ErrorReporter(),
            pageCacheStore = PageCacheStore(FakePageCacheDao()),
            initialSiteId = LTXJAV_SITE_ID,
            coverResolver = coverResolver,
            crossSiteRateLimiter = CrossSiteRateLimiter(
                maxConcurrency = 2,
                minIntervalMs = 0L,
                scope = resolverScope
            )
        )
        val viewModel = createDetailViewModel(mainVideo, videoRepository = repository).also {
            createdViewModels += it
        }

        awaitUntil("首屏 6 条命中缓存映射") {
            viewModel.related.value.size == 6 &&
                viewModel.related.value.all { it.isCoverResolvedFromPeer }
        }
        awaitRelatedEnrichment(viewModel)
        assertTrue(
            "首屏全部命中缓存时不应探测任何相关推荐条目: $requestedUrls",
            requestedUrls.mapNotNull(::relatedCode).isEmpty()
        )

        viewModel.loadMoreRelated()
        awaitUntil("展开第二页后补全第 7-12 条封面") {
            viewModel.related.value.size == 12 &&
                viewModel.related.value.all { it.isCoverResolvedFromPeer }
        }
        awaitRelatedEnrichment(viewModel)
        assertEquals(
            (7..12).map { "rel-%03d".format(it) }.toSet(),
            requestedUrls.mapNotNull(::relatedCode).toSet()
        )
        assertTrue(
            "不可见的第 13 条及以后不应被探测: $requestedUrls",
            requestedUrls.none { relatedCode(it)?.let { code -> code.removePrefix("rel-").toInt() > 12 } == true }
        )
    }
}
