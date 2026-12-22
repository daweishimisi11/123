package com.av123.video.data.crosssite

import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.VersionDedupTestFixtures.InMemoryPageCacheDao
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** 创作者页统一加载器：缓存命中零请求、单飞、写回、空壳不缓存、预算按实际 HTTP 数扣减 */
class ActressPageLoaderTest {

    private val avConfig = JsoupSiteConfig(
        id = DEFAULT_SITE_ID,
        displayName = "123av",
        baseUrl = "https://123av.example",
        localePath = "cn",
        videoPathSegment = "v",
        parserKind = "123av"
    )

    private val ltxConfig = JsoupSiteConfig(
        id = LTXJAV_SITE_ID,
        displayName = "LTX",
        baseUrl = "https://ltx.example",
        localePath = "",
        videoPathSegment = "video",
        parserKind = "ltxjav"
    )

    private class FakeLoaderSite(
        private val config: JsoupSiteConfig,
        private val mainOnlyPathHandler: (suspend (String) -> CategoryPage)? = null,
        private val pathHandler: suspend (String) -> CategoryPage = {
            CategoryPage(videos = emptyList(), siteId = config.id)
        }
    ) : VideoSite {
        var fetchByPathCalls = 0
        var fetchByPathMainOnlyCalls = 0
        val requestedPaths = mutableListOf<String>()

        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"

        override suspend fun fetchHomeFeed(): HomeFeed = HomeFeed(
            categories = emptyList(),
            featured = emptyList(),
            hot = emptyList(),
            latest = emptyList(),
            byCategory = emptyMap(),
            siteId = config.id
        )

        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(videos = emptyList(), siteId = config.id)

        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage {
            fetchByPathCalls += 1
            requestedPaths += path
            return pathHandler(path)
        }

        override suspend fun fetchByPathMainOnly(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage {
            fetchByPathMainOnlyCalls += 1
            requestedPaths += path
            return mainOnlyPathHandler?.invoke(path) ?: pathHandler(path)
        }

        override suspend fun search(keyword: String, page: Int): CategoryPage =
            CategoryPage(videos = emptyList(), siteId = config.id)

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
            VideoDetail(video = null, relatedStatic = emptyList())

        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

    private fun profilePage(name: String, japaneseName: String = "", avatarUrl: String = ""): CategoryPage =
        CategoryPage(
            videos = emptyList(),
            actressProfile = ActressProfile(
                name = name,
                japaneseName = japaneseName,
                avatarUrl = avatarUrl,
                siteId = DEFAULT_SITE_ID
            ),
            siteId = DEFAULT_SITE_ID
        )

    @Test
    fun `cache hit within ttl returns cached page with zero http and zero budget`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        val cachedPage = profilePage("Aika", japaneseName = "AIKA", avatarUrl = "https://img.123av.example/aika.jpg")
        store.putList(PageCacheStore.channelKey("/idol/aika", LTXJAV_SITE_ID), "Aika", cachedPage)
        val site = FakeLoaderSite(ltxConfig)
        val loader = ActressPageLoader({ site }, store, CrossSiteRateLimiter(minIntervalMs = 0L))
        var budgetCalls = 0

        val result = loader.load(
            siteId = LTXJAV_SITE_ID,
            path = "/idol/aika?from=home",
            label = "Aika",
            name = "Aika",
            consumeBudget = { budgetCalls += 1; true }
        )

        assertNotNull(result)
        assertEquals("AIKA", result?.actressProfile?.japaneseName)
        assertEquals(0, site.fetchByPathCalls + site.fetchByPathMainOnlyCalls)
        assertEquals(0, budgetCalls)
    }

    @Test
    fun `expired cache triggers fetch and writes back fresh page`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        val cacheKey = PageCacheStore.channelKey("/idol/aika", LTXJAV_SITE_ID)
        store.putList(cacheKey, "Old", profilePage("Old", japaneseName = "旧"))
        val site = FakeLoaderSite(ltxConfig) { profilePage("Aika", japaneseName = "AIKA") }
        val loader = ActressPageLoader(
            siteProvider = { site },
            pageCacheStore = store,
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L),
            clockMs = { System.currentTimeMillis() + DEFAULT_CACHE_AGE_MS + 5_000L }
        )

        val result = loader.load(LTXJAV_SITE_ID, "/idol/aika", label = "Aika", name = "Aika")

        assertEquals("AIKA", result?.actressProfile?.japaneseName)
        assertEquals(1, site.fetchByPathCalls)
        val refreshed = store.getList(cacheKey)?.first?.page
        assertEquals("AIKA", refreshed?.actressProfile?.japaneseName)
    }

    @Test
    fun `concurrent loads for same key fetch once via single flight`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val site = FakeLoaderSite(ltxConfig) {
                started.complete(Unit)
                release.await()
                profilePage("Aika", japaneseName = "AIKA")
            }
            val loader = ActressPageLoader(
                siteProvider = { site },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )
            val chargedCounts = CopyOnWriteArrayList<Int>()

            val first = async(Dispatchers.Default) {
                loader.load(
                    LTXJAV_SITE_ID,
                    "/idol/aika",
                    label = "Aika",
                    name = "Aika",
                    consumeBudget = { count -> chargedCounts += count; true }
                )
            }
            withTimeout(3_000L) { started.await() }
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                loader.load(
                    LTXJAV_SITE_ID,
                    "/idol/aika",
                    label = "Aika",
                    name = "Aika",
                    consumeBudget = { count -> chargedCounts += count; true }
                )
            }
            release.complete(Unit)
            val results = listOf(first.await(), second.await())

            assertEquals(1, site.fetchByPathCalls)
            assertEquals(listOf("AIKA", "AIKA"), results.map { it?.actressProfile?.japaneseName })
            // 预算在进入单飞前由每个调用方独立扣减（LTX /idol 完整抓取按 2 次 HTTP 计）
            assertEquals(2, chargedCounts.size)
            assertEquals(listOf(2, 2), chargedCounts.sorted())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `single flight key includes mainOnly mode so degraded page does not satisfy full fetch`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val mainStarted = CompletableDeferred<Unit>()
            val releaseMain = CompletableDeferred<Unit>()
            val site = FakeLoaderSite(
                config = ltxConfig,
                mainOnlyPathHandler = {
                    mainStarted.complete(Unit)
                    releaseMain.await()
                    profilePage("Degraded")
                },
                pathHandler = { profilePage("Full", japaneseName = "フル") }
            )
            val loader = ActressPageLoader(
                siteProvider = { site },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )

            val mainOnly = async(Dispatchers.Default) {
                loader.load(LTXJAV_SITE_ID, "/idol/aika", label = "Aika", name = "Aika", mainOnly = true)
            }
            try {
                withTimeout(3_000L) { mainStarted.await() }
                val full = async(Dispatchers.Default) {
                    loader.load(LTXJAV_SITE_ID, "/idol/aika", label = "Aika", name = "Aika")
                }
                val fullResult = withTimeout(3_000L) { full.await() }
                releaseMain.complete(Unit)
                val mainResult = mainOnly.await()

                assertEquals("Full", fullResult?.actressProfile?.name)
                assertEquals("Degraded", mainResult?.actressProfile?.name)
                assertEquals(1, site.fetchByPathCalls)
                assertEquals(1, site.fetchByPathMainOnlyCalls)
            } finally {
                releaseMain.complete(Unit)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `empty shell page is returned but not cached`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        val cacheKey = PageCacheStore.channelKey("/idol/empty", LTXJAV_SITE_ID)
        val site = FakeLoaderSite(ltxConfig) { CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID) }
        val loader = ActressPageLoader({ site }, store, CrossSiteRateLimiter(minIntervalMs = 0L))

        val first = loader.load(LTXJAV_SITE_ID, "/idol/empty", label = "Empty", name = "Empty")
        assertNotNull(first)
        assertNull(store.getList(cacheKey))

        loader.load(LTXJAV_SITE_ID, "/idol/empty", label = "Empty", name = "Empty")
        assertEquals(2, site.fetchByPathCalls)
    }

    @Test
    fun `insufficient budget returns null without sending http`() = runBlocking {
        val site = FakeLoaderSite(avConfig) { profilePage("Aika") }
        val loader = ActressPageLoader({ site }, PageCacheStore(InMemoryPageCacheDao()), CrossSiteRateLimiter(minIntervalMs = 0L))
        val chargedCounts = mutableListOf<Int>()

        val result = loader.load(
            siteId = DEFAULT_SITE_ID,
            path = "/cn/actresses/aika",
            label = "Aika",
            name = "Aika",
            consumeBudget = { count ->
                chargedCounts += count
                false
            }
        )

        assertNull(result)
        assertEquals(listOf(2), chargedCounts)
        assertEquals(0, site.fetchByPathCalls)
    }

    @Test
    fun `http request count estimation follows locale and mainOnly rules`() {
        assertEquals(2, estimateHttpRequestCount(DEFAULT_SITE_ID, "/cn/actresses/aika", mainOnly = false))
        assertEquals(2, estimateHttpRequestCount(DEFAULT_SITE_ID, "/cn/actresses", mainOnly = false))
        assertEquals(1, estimateHttpRequestCount(DEFAULT_SITE_ID, "/ja/actresses/aika", mainOnly = false))
        assertEquals(1, estimateHttpRequestCount(DEFAULT_SITE_ID, "/ja/actresses", mainOnly = false))
        assertEquals(1, estimateHttpRequestCount(DEFAULT_SITE_ID, "/cn/actresses/aika", mainOnly = true))
        assertEquals(2, estimateHttpRequestCount(LTXJAV_SITE_ID, "/idol/aika", mainOnly = false))
        assertEquals(1, estimateHttpRequestCount(LTXJAV_SITE_ID, "/ja/idol/aika", mainOnly = false))
        assertEquals(1, estimateHttpRequestCount(LTXJAV_SITE_ID, "/idols", mainOnly = false))
        assertEquals(1, estimateHttpRequestCount(LTXJAV_SITE_ID, "/idol/aika", mainOnly = true))
    }

    @Test
    fun `budget receives actual http count per site and locale`() = runBlocking {
        val site = FakeLoaderSite(avConfig) { profilePage("Aika") }
        val loader = ActressPageLoader({ site }, PageCacheStore(InMemoryPageCacheDao()), CrossSiteRateLimiter(minIntervalMs = 0L))
        val charged = mutableListOf<Int>()

        loader.load(
            siteId = DEFAULT_SITE_ID,
            path = "/cn/actresses/aika",
            label = "Aika",
            name = "Aika",
            consumeBudget = { count -> charged += count; true }
        )
        loader.load(
            siteId = DEFAULT_SITE_ID,
            path = "/ja/actresses/yua",
            label = "Yua",
            name = "Yua",
            consumeBudget = { count -> charged += count; true }
        )

        assertEquals(listOf(2, 1), charged)
        assertEquals(2, site.fetchByPathCalls)
    }

    @Test
    fun `mainOnly load calls fetchByPathMainOnly instead of fetchByPath`() = runBlocking {
        val site = FakeLoaderSite(ltxConfig) { profilePage("Aika", japaneseName = "AIKA") }
        val loader = ActressPageLoader({ site }, PageCacheStore(InMemoryPageCacheDao()), CrossSiteRateLimiter(minIntervalMs = 0L))

        val result = loader.load(
            siteId = LTXJAV_SITE_ID,
            path = "/idol/aika",
            label = "Aika",
            name = "Aika",
            mainOnly = true
        )

        assertEquals("AIKA", result?.actressProfile?.japaneseName)
        assertEquals(1, site.fetchByPathMainOnlyCalls)
        assertEquals(0, site.fetchByPathCalls)
    }

    @Test
    fun `mainOnly degraded page for non ja path is not cached while ja page is cached`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        val site = FakeLoaderSite(avConfig) { path ->
            if (path.startsWith("/ja/")) profilePage("JA") else profilePage("CN")
        }
        val loader = ActressPageLoader({ site }, store, CrossSiteRateLimiter(minIntervalMs = 0L))

        val cn = loader.load(
            DEFAULT_SITE_ID,
            "/cn/actresses/aika",
            label = "Aika",
            name = "Aika",
            mainOnly = true
        )
        assertEquals("CN", cn?.actressProfile?.name)
        assertEquals(1, site.fetchByPathMainOnlyCalls)
        assertNull(store.getList(PageCacheStore.channelKey("/cn/actresses/aika", DEFAULT_SITE_ID)))

        val ja = loader.load(
            DEFAULT_SITE_ID,
            "/ja/actresses/aika",
            label = "Aika",
            name = "Aika",
            mainOnly = true
        )
        assertEquals("JA", ja?.actressProfile?.name)
        assertEquals(2, site.fetchByPathMainOnlyCalls)
        assertNotNull(store.getList(PageCacheStore.channelKey("/ja/actresses/aika", DEFAULT_SITE_ID)))
    }

    @Test
    fun `ja and cn actress detail pages write back to exact requested cache keys`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        val site = FakeLoaderSite(avConfig) { path ->
            if (path.startsWith("/ja/")) profilePage("JA") else profilePage("CN")
        }
        val loader = ActressPageLoader({ site }, store, CrossSiteRateLimiter(minIntervalMs = 0L))

        val ja = loader.load(DEFAULT_SITE_ID, "/ja/actresses/aika", label = "Aika", name = "Aika")
        val cn = loader.load(DEFAULT_SITE_ID, "/cn/actresses/yua", label = "Yua", name = "Yua")
        assertEquals("JA", ja?.actressProfile?.name)
        assertEquals("CN", cn?.actressProfile?.name)
        assertEquals(2, site.fetchByPathCalls)
        assertNotNull(store.getList(PageCacheStore.channelKey("/ja/actresses/aika", DEFAULT_SITE_ID)))
        assertNotNull(store.getList(PageCacheStore.channelKey("/cn/actresses/yua", DEFAULT_SITE_ID)))
    }

    @Test
    fun `requesting ja actress page reuses cached cn page with zero network and zero budget`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        val site = FakeLoaderSite(avConfig) { path ->
            if (path.startsWith("/ja/")) profilePage("JA") else profilePage("CN")
        }
        val loader = ActressPageLoader({ site }, store, CrossSiteRateLimiter(minIntervalMs = 0L))

        val cn = loader.load(DEFAULT_SITE_ID, "/cn/actresses/aika", label = "Aika", name = "Aika")
        assertEquals("CN", cn?.actressProfile?.name)
        assertEquals(1, site.fetchByPathCalls)

        var budgetCalls = 0
        val ja = loader.load(
            DEFAULT_SITE_ID,
            "/ja/actresses/aika",
            label = "Aika",
            name = "Aika",
            consumeBudget = { budgetCalls += 1; true }
        )
        assertEquals("CN", ja?.actressProfile?.name)
        assertEquals(1, site.fetchByPathCalls)
        assertEquals(0, budgetCalls)
        assertNull(store.getList(PageCacheStore.channelKey("/ja/actresses/aika", DEFAULT_SITE_ID)))
    }

    @Test
    fun `requesting cn or en actress page reuses cached ja page with zero network and zero budget`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        val site = FakeLoaderSite(avConfig) { path ->
            if (path.startsWith("/ja/")) profilePage("JA") else profilePage("OTHER")
        }
        val loader = ActressPageLoader({ site }, store, CrossSiteRateLimiter(minIntervalMs = 0L))

        val ja = loader.load(DEFAULT_SITE_ID, "/ja/actresses/aika", label = "Aika", name = "Aika")
        assertEquals("JA", ja?.actressProfile?.name)
        assertEquals(1, site.fetchByPathCalls)

        var budgetCalls = 0
        val cn = loader.load(
            DEFAULT_SITE_ID,
            "/cn/actresses/aika",
            label = "Aika",
            name = "Aika",
            consumeBudget = { budgetCalls += 1; true }
        )
        val en = loader.load(
            DEFAULT_SITE_ID,
            "/en/actresses/aika",
            label = "Aika",
            name = "Aika",
            consumeBudget = { budgetCalls += 1; true }
        )
        assertEquals("JA", cn?.actressProfile?.name)
        assertEquals("JA", en?.actressProfile?.name)
        assertEquals(1, site.fetchByPathCalls)
        assertEquals(0, budgetCalls)
        assertNull(store.getList(PageCacheStore.channelKey("/cn/actresses/aika", DEFAULT_SITE_ID)))
        assertNull(store.getList(PageCacheStore.channelKey("/en/actresses/aika", DEFAULT_SITE_ID)))
    }

    @Test
    fun `expired cross locale cache triggers refetch`() = runBlocking {
        val store = PageCacheStore(InMemoryPageCacheDao())
        var now = System.currentTimeMillis()
        val site = FakeLoaderSite(avConfig) { path ->
            if (path.startsWith("/ja/")) profilePage("JA") else profilePage("CN")
        }
        val loader = ActressPageLoader(
            siteProvider = { site },
            pageCacheStore = store,
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L),
            clockMs = { now }
        )

        val cn = loader.load(DEFAULT_SITE_ID, "/cn/actresses/aika", label = "Aika", name = "Aika")
        assertEquals("CN", cn?.actressProfile?.name)
        assertEquals(1, site.fetchByPathCalls)

        now += DEFAULT_CACHE_AGE_MS + 5_000L
        val charged = mutableListOf<Int>()
        val ja = loader.load(
            DEFAULT_SITE_ID,
            "/ja/actresses/aika",
            label = "Aika",
            name = "Aika",
            consumeBudget = { count -> charged += count; true }
        )
        assertEquals("JA", ja?.actressProfile?.name)
        assertEquals(2, site.fetchByPathCalls)
        assertEquals(listOf(1), charged)
        assertNotNull(store.getList(PageCacheStore.channelKey("/ja/actresses/aika", DEFAULT_SITE_ID)))
    }
}
