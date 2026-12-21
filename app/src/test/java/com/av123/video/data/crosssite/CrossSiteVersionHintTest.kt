package com.av123.video.data.crosssite

import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CrossSiteVersionHintTest {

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
        private val detailHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) },
        private val mainOnlyHandler: (suspend (Video) -> VideoDetail)? = null,
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = config.id)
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
            return detailHandler(reference)
        }

        override suspend fun fetchVideoDetailMainOnly(reference: Video): VideoDetail {
            fetchVideoDetailMainOnlyCalls += 1
            return mainOnlyHandler?.invoke(reference) ?: detailHandler(reference)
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

    private fun ltxVideo(): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461 LTX",
        category = "",
        detailPath = "/video/snos-461",
        synopsis = "Synopsis already present",
        siteId = LTXJAV_SITE_ID
    )

    private fun avVideo(): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461",
        category = "",
        detailPath = "/cn/v/snos-461",
        siteId = DEFAULT_SITE_ID
    )

    private fun hintEntity(
        normalizedCode: String = "SNOS-461",
        peerSiteId: String = DEFAULT_SITE_ID,
        status: String = PEER_HINT_STATUS_HIT,
        hasDetailFields: Boolean = true,
        peerVideoId: String = "snos-461",
        peerDetailPath: String = "/cn/v/snos-461",
        peerCode: String = "SNOS-461",
        alternateVersionsJson: String = "",
        sourceSiteId: String = "",
        sourceVideoId: String = "",
        sourceDetailPath: String = "",
        expiresAt: Long = Long.MAX_VALUE,
        updatedAt: Long = 1L
    ) = PeerVideoHintEntity(
        normalizedCode = normalizedCode,
        peerSiteId = peerSiteId,
        status = status,
        hasDetailFields = hasDetailFields,
        peerVideoId = peerVideoId,
        peerDetailPath = peerDetailPath,
        peerCode = peerCode,
        alternateVersionsJson = alternateVersionsJson,
        sourceSiteId = sourceSiteId,
        sourceVideoId = sourceVideoId,
        sourceDetailPath = sourceDetailPath,
        expiresAt = expiresAt,
        updatedAt = updatedAt
    )

    private fun hintLookup(dao: FakePeerVideoHintDao): suspend (String, String) -> PeerVideoHint? =
        { code, peerSiteId -> dao.get(code, peerSiteId)?.toModel() }

    private fun peerVideoIdLookup(dao: FakePeerVideoHintDao): suspend (String, String) -> PeerVideoHint? =
        { peerSiteId, peerVideoId -> dao.getByPeerVideoId(peerSiteId, peerVideoId)?.toModel() }

    @Test
    fun `forward hint hit yields primary label and alternate extras with zero network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakePeerVideoHintDao()
            val extraJson =
                """[{"videoId":"snos-461-uncensored-leak","label":"无码流出","path":"/cn/v/snos-461-uncensored-leak","siteId":"123av"}]"""
            dao.upsert(
                hintEntity(
                    alternateVersionsJson = extraJson,
                    sourceSiteId = LTXJAV_SITE_ID,
                    sourceVideoId = "snos-461",
                    sourceDetailPath = "/video/snos-461"
                )
            )
            val avSite = FakeVideoSite(avConfig)
            val ltxSite = FakeVideoSite(ltxConfig)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(dao),
                lookupHintByPeerVideoId = peerVideoIdLookup(dao)
            )
            resolver.clearVersionProbeCacheForTest()

            val links = resolver.resolveVersions(ltxVideo())
            assertEquals(2, links.size)
            assertEquals(
                VideoVersionLink(
                    videoId = "snos-461",
                    label = "123有码",
                    path = "/cn/v/snos-461",
                    siteId = DEFAULT_SITE_ID
                ),
                links.first()
            )
            assertTrue(
                links.any {
                    it.videoId == "snos-461-uncensored-leak" &&
                        it.label == "123无码" &&
                        it.siteId == DEFAULT_SITE_ID
                }
            )
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `forward miss hint returns empty with zero network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakePeerVideoHintDao()
            dao.upsert(hintEntity(status = PEER_HINT_STATUS_MISS, hasDetailFields = false, peerVideoId = "", peerDetailPath = ""))
            val avSite = FakeVideoSite(avConfig)
            val ltxSite = FakeVideoSite(ltxConfig)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(dao),
                lookupHintByPeerVideoId = peerVideoIdLookup(dao)
            )
            resolver.clearVersionProbeCacheForTest()

            assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `forward partial hint yields only primary link with zero network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakePeerVideoHintDao()
            val extraJson =
                """[{"videoId":"snos-461-uncensored-leak","label":"无码流出","path":"/cn/v/snos-461-uncensored-leak","siteId":"123av"}]"""
            dao.upsert(
                hintEntity(
                    hasDetailFields = false,
                    peerVideoId = "snos-461-uncensored-leak",
                    peerDetailPath = "/cn/v/snos-461-uncensored-leak",
                    alternateVersionsJson = extraJson
                )
            )
            val avSite = FakeVideoSite(avConfig)
            val ltxSite = FakeVideoSite(ltxConfig)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(dao),
                lookupHintByPeerVideoId = peerVideoIdLookup(dao)
            )
            resolver.clearVersionProbeCacheForTest()

            val links = resolver.resolveVersions(ltxVideo())
            assertEquals(1, links.size)
            assertEquals("snos-461-uncensored-leak", links.single().videoId)
            assertEquals("123无码", links.single().label)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reverse reuses source fields only when sourceSiteId is LTX and sourceVideoId nonblank`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakePeerVideoHintDao()
            dao.upsert(
                hintEntity(
                    sourceSiteId = LTXJAV_SITE_ID,
                    sourceVideoId = "snos-461",
                    sourceDetailPath = "/video/snos-461"
                )
            )
            val avSite = FakeVideoSite(avConfig)
            val ltxSite = FakeVideoSite(ltxConfig)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(dao),
                lookupHintByPeerVideoId = peerVideoIdLookup(dao)
            )
            resolver.clearVersionProbeCacheForTest()

            val links = resolver.resolveVersions(avVideo())
            assertEquals(
                listOf(
                    VideoVersionLink(
                        videoId = "snos-461",
                        label = "LTX",
                        path = "/video/snos-461",
                        siteId = LTXJAV_SITE_ID
                    )
                ),
                links
            )
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, ltxSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, ltxSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reverse ignores source fields when sourceSiteId is not LTX and uses LTX side hint instead`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakePeerVideoHintDao()
            // 123 侧提示的 sourceSiteId 仍为 123：不得据此构造 LTX 链接
            dao.upsert(
                hintEntity(
                    peerSiteId = DEFAULT_SITE_ID,
                    sourceSiteId = DEFAULT_SITE_ID,
                    sourceVideoId = "snos-461",
                    sourceDetailPath = "/cn/v/snos-461"
                )
            )
            dao.upsert(
                hintEntity(
                    peerSiteId = LTXJAV_SITE_ID,
                    peerVideoId = "ltx-other",
                    peerDetailPath = "/video/ltx-other",
                    peerCode = "SNOS-461"
                )
            )
            val avSite = FakeVideoSite(avConfig)
            val ltxSite = FakeVideoSite(ltxConfig)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(dao),
                lookupHintByPeerVideoId = peerVideoIdLookup(dao)
            )
            resolver.clearVersionProbeCacheForTest()

            val links = resolver.resolveVersions(avVideo())
            assertEquals(
                listOf(
                    VideoVersionLink(
                        videoId = "ltx-other",
                        label = "LTX",
                        path = "/video/ltx-other",
                        siteId = LTXJAV_SITE_ID
                    )
                ),
                links
            )
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, ltxSite.fetchVideoDetailMainOnlyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reverse resolves by peerVideoId hint and LTX side miss hint with zero network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakePeerVideoHintDao()
            dao.upsert(
                hintEntity(
                    normalizedCode = "OTHER-CODE",
                    peerSiteId = DEFAULT_SITE_ID,
                    peerVideoId = "snos-461",
                    sourceSiteId = LTXJAV_SITE_ID,
                    sourceVideoId = "ltx-source-id",
                    sourceDetailPath = "/video/ltx-source-id"
                )
            )
            val avSite = FakeVideoSite(avConfig)
            val ltxSite = FakeVideoSite(ltxConfig)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(dao),
                lookupHintByPeerVideoId = peerVideoIdLookup(dao)
            )
            resolver.clearVersionProbeCacheForTest()

            val byPeerId = resolver.resolveVersions(avVideo())
            assertEquals("ltx-source-id", byPeerId.single().videoId)
            assertEquals(LTXJAV_SITE_ID, byPeerId.single().siteId)

            // 仅剩 LTX 侧 miss 提示：返回空且零网络
            val missDao = FakePeerVideoHintDao()
            missDao.upsert(
                hintEntity(
                    normalizedCode = "SNOS-461",
                    peerSiteId = LTXJAV_SITE_ID,
                    status = PEER_HINT_STATUS_MISS,
                    hasDetailFields = false,
                    peerVideoId = "",
                    peerDetailPath = ""
                )
            )
            val missResolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(missDao),
                lookupHintByPeerVideoId = peerVideoIdLookup(missDao)
            )
            missResolver.clearVersionProbeCacheForTest()
            assertTrue(missResolver.resolveVersions(avVideo()).isEmpty())
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, ltxSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, ltxSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `missing hint falls back to mainOnly requests paced by rate limiter`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { VideoDetail(null, emptyList()) },
                searchHandler = { _, page ->
                    CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = DEFAULT_SITE_ID)
                }
            )
            val ltxSite = FakeVideoSite(ltxConfig)
            val limiter = CrossSiteRateLimiter(
                maxConcurrency = 2,
                minIntervalMs = 100L,
                clockMs = { 0L },
                scope = scope
            )
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = limiter
            )
            resolver.clearVersionProbeCacheForTest()

            val startedAt = System.currentTimeMillis()
            val links = resolver.resolveVersions(
                Video(
                    id = "abc-123",
                    code = "XYZ-999",
                    title = "ABC-123 LTX",
                    category = "",
                    detailPath = "/video/abc-123",
                    synopsis = "present",
                    siteId = LTXJAV_SITE_ID
                )
            )
            val elapsed = System.currentTimeMillis() - startedAt

            assertTrue(links.isEmpty())
            // 两个候选 + 搜索：全部只走 fetchVideoDetailMainOnly / search，绝不调用 fetchVideoDetail
            assertEquals(2, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(1, avSite.searchCalls)
            // 3 个实际 HTTP 请求，相邻间隔 >= 100ms（至少两次 100ms 等待）
            assertTrue("相邻请求应经 pace 限速，实际耗时=${elapsed}ms", elapsed >= 150L)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `coordinator transient failure returns empty without writing ttl cache or miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val avSite = FakeVideoSite(
                config = avConfig,
                mainOnlyHandler = { throw IOException("temporary failure") },
                searchHandler = { _, page ->
                    CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = DEFAULT_SITE_ID)
                }
            )
            val ltxSite = FakeVideoSite(ltxConfig)
            val siteRegistry = registry(avSite, ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { siteRegistry.siteFor(it) },
                siteRegistry = siteRegistry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { 10_000L }
            )
            val resolver = CrossSiteVersionResolver(
                siteRegistry = siteRegistry,
                rateLimiter = limiter,
                clockMs = { 10_000L },
                lookupHintByCode = hintLookup(hintDao),
                lookupHintByPeerVideoId = peerVideoIdLookup(hintDao),
                peerDetailCoordinator = coordinator
            )
            resolver.clearVersionProbeCacheForTest()

            assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
            val firstMainCalls = avSite.fetchVideoDetailMainOnlyCalls
            val firstSearchCalls = avSite.searchCalls
            assertTrue(firstMainCalls >= 1)
            assertTrue(hintDao.store.isEmpty())

            assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
            assertTrue("瞬时失败不得写 TTL 缓存，第二次应重新探测", avSite.fetchVideoDetailMainOnlyCalls > firstMainCalls)
            assertTrue(avSite.searchCalls > firstSearchCalls)
            assertTrue(hintDao.store.isEmpty())
            assertNotNull(resolver)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reverse ignores source fields when sourceVideoId is blank`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakePeerVideoHintDao()
            dao.upsert(
                hintEntity(
                    peerSiteId = DEFAULT_SITE_ID,
                    sourceSiteId = LTXJAV_SITE_ID,
                    sourceVideoId = "",
                    sourceDetailPath = "/video/snos-461"
                )
            )
            // 仅剩 LTX 侧 miss 提示：确保不会因空 sourceVideoId 构造 LTX 链接，也不会回退网络
            dao.upsert(
                hintEntity(
                    normalizedCode = "SNOS-461",
                    peerSiteId = LTXJAV_SITE_ID,
                    status = PEER_HINT_STATUS_MISS,
                    hasDetailFields = false,
                    peerVideoId = "",
                    peerDetailPath = ""
                )
            )
            val avSite = FakeVideoSite(avConfig)
            val ltxSite = FakeVideoSite(ltxConfig)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry(avSite, ltxSite),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                lookupHintByCode = hintLookup(dao),
                lookupHintByPeerVideoId = peerVideoIdLookup(dao)
            )
            resolver.clearVersionProbeCacheForTest()

            val links = resolver.resolveVersions(avVideo())
            assertTrue("sourceVideoId 为空时不得生成 LTX 链接", links.isEmpty())
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, ltxSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, ltxSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }
}
