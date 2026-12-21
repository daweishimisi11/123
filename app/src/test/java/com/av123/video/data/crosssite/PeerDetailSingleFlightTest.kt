package com.av123.video.data.crosssite

import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.repository.DetailRepository
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.VersionDedupTestFixtures.InMemoryPageCacheDao
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** 对端详情统一单飞协调器：并发版本解析/简介补全只发一轮请求、只写一次提示、只写回一次 */
class PeerDetailSingleFlightTest {

    private class FakePeerVideoHintDao : PeerVideoHintDao {
        val store = linkedMapOf<Pair<String, String>, PeerVideoHintEntity>()
        var upsertCount = 0
            private set

        override suspend fun get(normalizedCode: String, peerSiteId: String): PeerVideoHintEntity? =
            store[normalizedCode to peerSiteId]

        override suspend fun getByPeerVideoId(peerSiteId: String, peerVideoId: String): PeerVideoHintEntity? =
            store.values.firstOrNull { it.peerSiteId == peerSiteId && it.peerVideoId == peerVideoId }

        override suspend fun getBatch(codes: List<String>, peerSiteId: String): List<PeerVideoHintEntity> =
            codes.mapNotNull { store[it to peerSiteId] }

        override suspend fun upsert(entity: PeerVideoHintEntity) {
            upsertCount += 1
            store[entity.normalizedCode to entity.peerSiteId] = entity
        }

        override suspend fun deleteExpired(nowMs: Long) {
            store.entries.removeIf { it.value.expiresAt > 0 && it.value.expiresAt < nowMs }
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    private class FakeVideoSite(
        private val config: JsoupSiteConfig,
        private val mainOnlyHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) },
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, _ ->
            CategoryPage(videos = emptyList(), totalCount = 0, siteId = config.id)
        }
    ) : VideoSite {
        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"
        var fetchVideoDetailCalls = 0
        var fetchVideoDetailMainOnlyCalls = 0
        var searchCalls = 0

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
        ): CategoryPage = CategoryPage(videos = emptyList(), siteId = config.id)

        override suspend fun search(keyword: String, page: Int): CategoryPage {
            searchCalls += 1
            return searchHandler(keyword, page)
        }

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail {
            fetchVideoDetailCalls += 1
            return VideoDetail(null, emptyList())
        }

        override suspend fun fetchVideoDetailMainOnly(reference: Video): VideoDetail {
            fetchVideoDetailMainOnlyCalls += 1
            return mainOnlyHandler(reference)
        }

        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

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

    private fun registry(avSite: VideoSite, ltxSite: VideoSite): SiteRegistry = SiteRegistry(
        bundleProvider = {
            SiteConfigBundle(schemaVersion = 2, version = 1, sites = listOf(avConfig, ltxConfig))
        },
        customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
    )

    @Test
    fun `version resolution and detail enrichment consume one shared peer outcome with one persist`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val hintDao = FakePeerVideoHintDao()
            val pageStore = PageCacheStore(InMemoryPageCacheDao())
            val mainCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { ref ->
                    mainCalls.incrementAndGet()
                    VideoDetail(
                        video = Video(
                            id = "snos-461",
                            code = "SNOS-461",
                            title = "SNOS-461",
                            category = "",
                            synopsis = "共享结果补全简介",
                            infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-05-01")),
                            detailPath = ref.detailPath,
                            siteId = DEFAULT_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                }
            )
            val ltxSite = FakeVideoSite(config = ltxConfig)
            val siteRegistry = registry(avSite, ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { siteRegistry.siteFor(it) },
                siteRegistry = siteRegistry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { 10_000L }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = siteRegistry,
                rateLimiter = limiter,
                clockMs = { 10_000L },
                lookupHintByCode = { code, peerSiteId ->
                    hintDao.get(code, peerSiteId)?.toModel()
                },
                lookupHintByPeerVideoId = { peerSiteId, peerVideoId ->
                    hintDao.getByPeerVideoId(peerSiteId, peerVideoId)?.toModel()
                },
                peerDetailCoordinator = coordinator
            )
            versionResolver.clearVersionProbeCacheForTest()
            val repo = DetailRepository(
                siteProvider = { siteRegistry.siteFor(it) },
                pageCacheStore = pageStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                versionResolver = versionResolver,
                siteRegistry = siteRegistry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { 10_000L }
            )
            val originalPersist = coordinator.onPersistProbedPeerDetail
            assertNotNull("DetailRepository 初始化应注入 persistProbedPeerDetail", originalPersist)
            val persistCalls = AtomicInteger(0)
            coordinator.onPersistProbedPeerDetail = { source, detail ->
                persistCalls.incrementAndGet()
                originalPersist!!.invoke(source, detail)
            }

            val ltx = Video(
                id = "snos-461",
                code = "SNOS-461-L",
                title = "SNOS-461-L Title",
                category = "",
                detailPath = "/video/snos-461",
                synopsis = "",
                infoRows = listOf(VideoInfoRow(label = "番号", value = "SNOS-461-L")),
                siteId = LTXJAV_SITE_ID
            )
            // 一次 enrichCrossSite 内：版本解析发起协调器探测，简介补全顺序消费同一 outcome，
            // 仅一轮主页面请求、一次写回、一次提示落盘
            val enriched = repo.enrichCrossSite(ltx)

            assertEquals(1, mainCalls.get())
            assertEquals(0, avSite.searchCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(1, persistCalls.get())
            assertEquals(1, hintDao.upsertCount)

            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(hint!!.hasDetailFields)
            assertEquals("共享结果补全简介", hint.synopsis)
            assertEquals("2024-05-01", hint.releaseDateValue)
            assertEquals(10_000L + PEER_HINT_POSITIVE_TTL_MS, hint.expiresAt)

            assertEquals("共享结果补全简介", enriched.synopsis)
            assertTrue(enriched.infoRows.any { it.label == "发布日期" && it.value == "2024-05-01" })
            assertTrue(
                enriched.alternateVersions.any {
                    it.siteId == DEFAULT_SITE_ID && it.videoId == "snos-461"
                }
            )
            assertNotNull(pageStore.getDetail("snos-461", DEFAULT_SITE_ID))

            // 再次 enrich 命中提示与版本缓存，不再触发协调器请求
            repo.enrichCrossSite(ltx)
            assertEquals(1, mainCalls.get())
            assertEquals(1, persistCalls.get())
            assertEquals(1, hintDao.upsertCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `multi candidate miss plus search fallback runs once and writes partial hint without persist`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val hintDao = FakePeerVideoHintDao()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val mainCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = {
                    val count = mainCalls.incrementAndGet()
                    if (count == 1) {
                        started.complete(Unit)
                        release.await()
                    }
                    VideoDetail(null, emptyList())
                },
                searchHandler = { _, page ->
                    CategoryPage(
                        videos = listOf(
                            Video(
                                id = "abc-123-uncensored-leaked",
                                code = "ABC-123-U",
                                title = "ABC-123",
                                category = "",
                                detailPath = "/cn/v/abc-123-uncensored-leaked",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        pagination = Pagination(page, 1),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            )
            val ltxSite = FakeVideoSite(config = ltxConfig)
            val siteRegistry = registry(avSite, ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { siteRegistry.siteFor(it) },
                siteRegistry = siteRegistry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { 20_000L }
            )
            val persistCalls = AtomicInteger(0)
            coordinator.onPersistProbedPeerDetail = { _, _ -> persistCalls.incrementAndGet() }

            val source = Video(
                id = "abc-123-uncensored-leaked",
                code = "ABC-123",
                title = "ABC-123",
                category = "",
                detailPath = "/cn/v/abc-123-uncensored-leaked",
                siteId = LTXJAV_SITE_ID
            )
            val first = async(Dispatchers.Default) {
                coordinator.fetchPeerDetail(
                    sourceVideo = source,
                    peerSiteId = DEFAULT_SITE_ID,
                    normalizedCode = "ABC-123"
                )
            }
            withTimeout(5_000L) { started.await() }
            // UNDISPATCHED 立即在当前线程进入 singleFlight 并挂到已存在的 in-flight 槽位，无需固定等待
            val second = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                coordinator.fetchPeerDetail(
                    sourceVideo = source,
                    peerSiteId = DEFAULT_SITE_ID,
                    normalizedCode = "ABC-123"
                )
            }
            release.complete(Unit)
            val outcome1 = withTimeout(5_000L) { first.await() }
            val outcome2 = withTimeout(5_000L) { second.await() }

            // 两个候选各 1 次（只跑一轮）+ 搜索 1 次
            assertEquals(2, mainCalls.get())
            assertEquals(1, avSite.searchCalls)
            assertEquals(0, persistCalls.get())
            assertEquals(1, hintDao.upsertCount)

            val hint = hintDao.get("ABC-123", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertFalse(hint.hasDetailFields)
            assertEquals("abc-123-uncensored-leaked", hint.peerVideoId)
            assertEquals("/cn/v/abc-123-uncensored-leaked", hint.peerDetailPath)
            assertEquals("ABC-123-U", hint.peerCode)
            assertEquals(LTXJAV_SITE_ID, hint.sourceSiteId)
            assertEquals("abc-123-uncensored-leaked", hint.sourceVideoId)
            assertEquals(20_000L + PEER_HINT_POSITIVE_TTL_MS, hint.expiresAt)

            val expectedLink = VideoVersionLink(
                videoId = "abc-123-uncensored-leaked",
                label = "123无码",
                path = "/cn/v/abc-123-uncensored-leaked",
                siteId = DEFAULT_SITE_ID
            )
            assertEquals(outcome1, outcome2)
            assertEquals(null, outcome1.detail)
            assertEquals(listOf(expectedLink), outcome1.versions)
            assertFalse(outcome1.transientFailure)
        } finally {
            scope.cancel()
        }
    }

    private fun coordinatorWith(
        scope: CoroutineScope,
        hintDao: FakePeerVideoHintDao,
        avSite: FakeVideoSite,
        nowMs: Long
    ): PeerDetailFetchCoordinator {
        val ltxSite = FakeVideoSite(config = ltxConfig)
        val siteRegistry = registry(avSite, ltxSite)
        val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
        return PeerDetailFetchCoordinator(
            siteProvider = { siteRegistry.siteFor(it) },
            siteRegistry = siteRegistry,
            rateLimiter = limiter,
            peerVideoHintDao = hintDao,
            clockMs = { nowMs }
        )
    }

    private fun ltxSource(): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461",
        category = "",
        detailPath = "/video/snos-461",
        siteId = LTXJAV_SITE_ID
    )

    @Test
    fun `200 empty detail page does not write miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { VideoDetail(null, emptyList()) }
            )
            val coordinator = coordinatorWith(scope, hintDao, avSite, nowMs = 30_000L)

            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = ltxSource(),
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = "SNOS-461"
            )

            assertNull(outcome.detail)
            assertTrue(outcome.transientFailure)
            assertTrue(hintDao.store.isEmpty())
            assertEquals(0, hintDao.upsertCount)
            assertEquals(1, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `definitive 404 plus search no match writes 12h miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { throw HttpStatusException(404) }
            )
            val coordinator = coordinatorWith(scope, hintDao, avSite, nowMs = 40_000L)

            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = ltxSource(),
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = "SNOS-461"
            )

            assertNull(outcome.detail)
            assertFalse(outcome.transientFailure)
            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_MISS, hint!!.status)
            assertFalse(hint.hasDetailFields)
            assertEquals(40_000L + PEER_HINT_NEGATIVE_TTL_MS, hint.expiresAt)
            assertEquals(1, hintDao.upsertCount)
            assertEquals(1, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `unrecognizable blank search page marks transient failure without writing miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { throw HttpStatusException(404) },
                searchHandler = { _, _ ->
                    CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                }
            )
            val coordinator = coordinatorWith(scope, hintDao, avSite, nowMs = 45_000L)

            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = ltxSource(),
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = "SNOS-461"
            )

            assertNull(outcome.detail)
            assertTrue(outcome.transientFailure)
            assertTrue(hintDao.store.isEmpty())
            assertEquals(0, hintDao.upsertCount)
            assertEquals(1, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `transient error does not write miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { throw IOException("temporary failure") }
            )
            val coordinator = coordinatorWith(scope, hintDao, avSite, nowMs = 50_000L)

            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = ltxSource(),
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = "SNOS-461"
            )

            assertNull(outcome.detail)
            assertTrue(outcome.transientFailure)
            assertTrue(hintDao.store.isEmpty())
            assertEquals(0, hintDao.upsertCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `search exception marks transient failure and writes no miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { throw HttpStatusException(404) },
                searchHandler = { _, _ -> throw IOException("search failed") }
            )
            val coordinator = coordinatorWith(scope, hintDao, avSite, nowMs = 60_000L)

            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = ltxSource(),
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = "SNOS-461"
            )

            assertTrue(outcome.transientFailure)
            assertTrue(hintDao.store.isEmpty())
            assertEquals(0, hintDao.upsertCount)
            assertEquals(1, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `preferred detail path 404 does not write miss or run search`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { throw HttpStatusException(404) }
            )
            val coordinator = coordinatorWith(scope, hintDao, avSite, nowMs = 70_000L)

            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = ltxSource(),
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = "SNOS-461",
                preferredDetailPath = "/cn/v/snos-461-uncensored-leak"
            )

            assertNull(outcome.detail)
            assertFalse(outcome.transientFailure)
            assertTrue(hintDao.store.isEmpty())
            assertEquals(0, hintDao.upsertCount)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }
}
