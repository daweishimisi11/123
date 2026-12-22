package com.av123.video.data.crosssite

import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.LtxJavVideoDataSource
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CrossSiteVersionAndActressResolverTest {

    private class FakeActressMappingDao : ActressMappingDao {
        val store = linkedMapOf<String, ActressMappingEntity>()

        override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = store[matchKey]

        override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? =
            store.values.firstOrNull {
                it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank()
            }

        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? =
            store.values.firstOrNull {
                it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank()
            }

        override suspend fun findBySitePath(path: String): ActressMappingEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }

        override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }

        override fun observeAll(): Flow<List<ActressMappingEntity>> = MutableStateFlow(store.values.toList())

        override suspend fun getAll(): List<ActressMappingEntity> = store.values.toList()

        override suspend fun getManualBindings(): List<ActressMappingEntity> =
            store.values.filter { it.isManualBinding }

        override suspend fun upsert(entity: ActressMappingEntity) {
            store[entity.matchKey] = entity
        }

        override suspend fun upsertAll(entities: List<ActressMappingEntity>) {
            entities.forEach { store[it.matchKey] = it }
        }

        override suspend fun deleteByMatchKey(matchKey: String) {
            store.remove(matchKey)
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    private class FakeVideoSite(
        private val config: JsoupSiteConfig,
        private val detailHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) },
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = config.id)
        },
        private val pathHandler: suspend (String, String, Int) -> CategoryPage = { _, _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = config.id)
        }
    ) : VideoSite {
        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"

        override suspend fun fetchHomeFeed(): HomeFeed =
            HomeFeed(
                categories = emptyList(),
                featured = emptyList(),
                hot = emptyList(),
                latest = emptyList(),
                byCategory = emptyMap(),
                siteId = config.id
            )

        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = config.id)

        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = pathHandler(path, label, page)

        override suspend fun search(keyword: String, page: Int): CategoryPage =
            searchHandler(keyword, page)

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
            detailHandler(reference)

        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

    private fun testBundle(): SiteConfigBundle = SiteConfigBundle(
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
                baseUrl = "https://ltxjav.example",
                localePath = "",
                videoPathSegment = "video",
                parserKind = "ltxjav"
            )
        )
    )

    @Test
    fun `version resolver produces semantic labels for FC2 uncensored and censored+leak cross-site links`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val bundle = testBundle()
            val registry = SiteRegistry(
                bundleProvider = { bundle },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            detailHandler = { ref ->
                                when (ref.id) {
                                    "fc2-ppv-4025269" -> VideoDetail(
                                        video = Video(
                                            id = "fc2-ppv-4025269",
                                            code = "FC2-PPV-4025269",
                                            title = "FC2 Uncensored",
                                            category = "FC2",
                                            detailPath = "/cn/v/fc2-ppv-4025269",
                                            siteId = DEFAULT_SITE_ID
                                        ),
                                        relatedStatic = emptyList()
                                    )
                                    "snos-461" -> VideoDetail(
                                        video = Video(
                                            id = "snos-461",
                                            code = "SNOS-461",
                                            title = "SNOS-461",
                                            category = "",
                                            detailPath = "/cn/v/snos-461",
                                            siteId = DEFAULT_SITE_ID,
                                            alternateVersions = listOf(
                                                VideoVersionLink(
                                                    videoId = "snos-461-uncensored-leak",
                                                    label = "无码流出",
                                                    path = "/cn/v/snos-461-uncensored-leak",
                                                    siteId = DEFAULT_SITE_ID
                                                )
                                            )
                                        ),
                                        relatedStatic = emptyList()
                                    )
                                    else -> VideoDetail(null, emptyList())
                                }
                            }
                        )
                    } else {
                        FakeVideoSite(
                            config = cfg,
                            detailHandler = { ref ->
                                if (ref.id == "snos-461") {
                                    VideoDetail(
                                        video = Video(
                                            id = "snos-461",
                                            code = "SNOS-461",
                                            title = "SNOS-461 LTX",
                                            category = "Restored",
                                            detailPath = "/video/snos-461",
                                            siteId = LTXJAV_SITE_ID
                                        ),
                                        relatedStatic = emptyList()
                                    )
                                } else {
                                    VideoDetail(null, emptyList())
                                }
                            }
                        )
                    }
                }
            )

            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )
            resolver.clearVersionProbeCacheForTest()

            val fc2Links = resolver.resolveVersions(
                Video(
                    id = "fc2-ppv-4025269",
                    code = "FC2-PPV-4025269",
                    title = "FC2 LTX",
                    category = "Uncensored",
                    detailPath = "/video/fc2-ppv-4025269",
                    siteId = LTXJAV_SITE_ID
                )
            )
            assertEquals(1, fc2Links.size)
            assertEquals(DEFAULT_SITE_ID, fc2Links[0].siteId)
            assertEquals("123无码", fc2Links[0].label)

            val avLinks = resolver.resolveVersions(
                Video(
                    id = "snos-461",
                    code = "SNOS-461",
                    title = "SNOS-461",
                    category = "",
                    detailPath = "/cn/v/snos-461",
                    siteId = DEFAULT_SITE_ID,
                    alternateVersions = listOf(
                        VideoVersionLink(
                            videoId = "snos-461-uncensored-leak",
                            label = "无码流出",
                            path = "/cn/v/snos-461-uncensored-leak",
                            siteId = DEFAULT_SITE_ID
                        )
                    )
                )
            )
            assertEquals(2, avLinks.size)
            assertTrue(avLinks.any { it.siteId == DEFAULT_SITE_ID && it.label == "123无码" })
            assertTrue(avLinks.any { it.siteId == LTXJAV_SITE_ID && it.label == "LTX" && it.videoId == "snos-461" })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `actress resolver matches cross-site by normalized Japanese kana and skips when alias absent`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            val bundle = testBundle()
            val registry = SiteRegistry(
                bundleProvider = { bundle },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            searchHandler = { query, page ->
                                if (query.contains("ﾐｳ") || query.contains("ミウ")) {
                                    CategoryPage(
                                        videos = emptyList(),
                                        pagination = Pagination(page, 1),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Suzuki Miu",
                                                path = "/cn/actresses/miu-suzuki",
                                                count = "120",
                                                siteId = DEFAULT_SITE_ID,
                                                japaneseName = "スズキミウ"
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                } else {
                                    CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                }
                            },
                            pathHandler = { _, _, page ->
                                CategoryPage(
                                    videos = emptyList(),
                                    pagination = Pagination(page, 1),
                                    entries = listOf(
                                        IndexEntry(
                                            name = "Suzuki Miu",
                                            path = "/ja/actresses/miu-suzuki",
                                            count = "120",
                                            siteId = DEFAULT_SITE_ID,
                                            japaneseName = "スズキミウ"
                                        )
                                    ),
                                    isIndex = true,
                                    actressProfile = ActressProfile(
                                        name = "Suzuki Miu",
                                        japaneseName = "スズキミウ",
                                        avatarUrl = "https://123.example/miu.jpg",
                                        siteId = DEFAULT_SITE_ID
                                    ),
                                    siteId = DEFAULT_SITE_ID
                                )
                            }
                        )
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )

            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            // Blank Japanese alias silently returns null
            val noAlias = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/unknown-girl",
                actressName = "Unknown Girl",
                japaneseName = ""
            )
            assertNull(noAlias)

            // Half-width katakana + full-width space matches full-width katakana on 123av
            val match = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/miu-suzuki",
                actressName = "Miu Suzuki",
                japaneseName = "ｽｽﾞｷ\u3000ﾐｳ"
            )
            assertNotNull(match)
            assertEquals(DEFAULT_SITE_ID, match!!.siteId)
            assertEquals("/cn/actresses/miu-suzuki", match.path)

            val stored = dao.findBySitePath("/idol/miu-suzuki")
            assertNotNull(stored)
            assertEquals("/cn/actresses/miu-suzuki", stored!!.site123avPath)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `actress resolver matches halfwidth katakana to hiragana across sites and skips negative cache on 5xx`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            val bundle = testBundle()
            var failLtxSearch = true
            val registry = SiteRegistry(
                bundleProvider = { bundle },
                customSiteFactory = { cfg ->
                    if (cfg.id == LTXJAV_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            searchHandler = { query, page ->
                                if (failLtxSearch) {
                                    throw HttpStatusException(503)
                                }
                                if (query == "大槻ひびき") {
                                    CategoryPage(
                                        videos = emptyList(),
                                        pagination = Pagination(page, 1),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Hibiki Otsuki",
                                                path = "/idol/hibiki-otsuki",
                                                count = "342",
                                                siteId = LTXJAV_SITE_ID,
                                                japaneseName = "大槻ひびき"
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = LTXJAV_SITE_ID
                                    )
                                } else {
                                    CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                                }
                            }
                        )
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )

            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            // 503 transient failure must NOT write a 12h negative cache entry
            val transient = resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/hibiki-otsuki",
                actressName = "大槻ﾋﾋﾞｷ",
                japaneseName = "大槻ﾋﾋﾞｷ"
            )
            assertNull(transient)
            assertTrue(dao.store.isEmpty())

            // Retry succeeds via katakana -> hiragana fallback query & match key folding
            failLtxSearch = false
            val matched = resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/hibiki-otsuki",
                actressName = "大槻ﾋﾋﾞｷ",
                japaneseName = "大槻ﾋﾋﾞｷ"
            )
            assertNotNull(matched)
            assertEquals(LTXJAV_SITE_ID, matched!!.siteId)
            assertEquals("/idol/hibiki-otsuki", matched.path)
            assertEquals("大槻ひびき", matched.japaneseName)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `version resolver does not fabricate LTX version on soft-404 redirect html`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val bundle = testBundle()
            val registry = SiteRegistry(
                bundleProvider = { bundle },
                customSiteFactory = { cfg ->
                    if (cfg.id == LTXJAV_SITE_ID) {
                        LtxJavVideoDataSource(
                            configProvider = { cfg },
                            httpGet = { url, _ ->
                                if (url.contains("/search/list")) {
                                    """{"idols":[],"videos":[]}"""
                                } else {
                                    "<html><body><h1>Home</h1></body></html>"
                                }
                            }
                        )
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )
            resolver.clearVersionProbeCacheForTest()
            val links = resolver.resolveVersions(
                Video(
                    id = "nonexistent-999",
                    code = "NONEXISTENT-999",
                    title = "Missing",
                    category = "",
                    detailPath = "/cn/v/nonexistent-999",
                    siteId = DEFAULT_SITE_ID
                )
            )
            assertTrue(links.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `actress resolver matches LTX to 123av via english fallback and replaces LTX avatar`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            val evictedUrls = mutableListOf<String>()
            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            pathHandler = { path, _, _ ->
                                when {
                                    path == "/ja/actresses" && false -> CategoryPage(emptyList(), siteId = DEFAULT_SITE_ID)
                                    path.startsWith("/ja/actresses/") || path.startsWith("/cn/actresses/") ->
                                        CategoryPage(
                                            videos = emptyList(),
                                            actressProfile = ActressProfile(
                                                name = "瀬戸環奈",
                                                japaneseName = "瀬戸環奈",
                                                avatarUrl = "https://img.123av.example/actresses/kanna-seto.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            ),
                                            siteId = DEFAULT_SITE_ID
                                        )
                                    else -> CategoryPage(emptyList(), siteId = DEFAULT_SITE_ID)
                                }
                            }
                        ).let { base ->
                            object : VideoSite by base {
                                override suspend fun fetchByPath(
                                    path: String,
                                    label: String,
                                    page: Int,
                                    params: Map<String, String>
                                ): CategoryPage {
                                    val q = params["q"].orEmpty()
                                    return when {
                                        path == "/cn/actresses" && q == "Kanna Seto" ->
                                            CategoryPage(
                                                videos = emptyList(),
                                                entries = listOf(
                                                    IndexEntry(
                                                        name = "濑户环奈",
                                                        path = "/cn/actresses/kanna-seto",
                                                        avatarUrl = "https://img.123av.example/actresses/kanna-seto.jpg",
                                                        siteId = DEFAULT_SITE_ID
                                                    )
                                                ),
                                                isIndex = true,
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        path == "/ja/actresses/kanna-seto" ->
                                            CategoryPage(
                                                videos = emptyList(),
                                                actressProfile = ActressProfile(
                                                    name = "瀬戸環奈",
                                                    japaneseName = "瀬戸環奈",
                                                    avatarUrl = "https://img.123av.example/actresses/kanna-seto.jpg",
                                                    siteId = DEFAULT_SITE_ID
                                                ),
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        else -> CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                    }
                                }

                                override suspend fun fetchByPathMainOnly(
                                    path: String,
                                    label: String,
                                    page: Int,
                                    params: Map<String, String>
                                ): CategoryPage = fetchByPath(path, label, page, params)
                            }
                        }
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )

            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                onEvictLtxAvatar = { evictedUrls += it }
            )

            val matched = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/kanna-seto",
                actressName = "Kanna Seto",
                japaneseName = "瀬戸環奈",
                sourceAvatarUrl = "https://ltxjav.example/avatars/kanna-seto.webp"
            )
            assertNotNull(matched)
            assertEquals(DEFAULT_SITE_ID, matched!!.siteId)
            assertEquals("/cn/actresses/kanna-seto", matched.path)
            assertEquals("https://img.123av.example/actresses/kanna-seto.jpg", matched.avatarUrl)
            assertEquals("https://img.123av.example/actresses/kanna-seto.jpg", dao.store.values.single().avatarUrl)

            // Also verify evicting old LTX avatar when mapping is later upgraded to 123av
            dao.upsert(
                ActressMappingEntity(
                    matchKey = "ja:三上悠亜",
                    normalizedJapaneseName = "三上悠亜",
                    normalizedEnglishKey = "mikami yua",
                    site123avPath = "/cn/actresses/yua-mikami",
                    siteLtxPath = "/idol/yua-mikami",
                    displayName = "三上悠亜",
                    avatarUrl = "https://ltxjav.example/avatars/yua-mikami.webp",
                    isNegativeHit = false,
                    expiresAt = 0L,
                    updatedAt = 1L
                )
            )
            resolver.upgradeKnownMappingAvatar(
                sitePath = "/cn/actresses/yua-mikami",
                japaneseName = "三上悠亜",
                avatarUrl123 = "https://img.123av.example/actresses/yua-mikami.jpg"
            )
            assertEquals(
                listOf(
                    "https://ltxjav.example/avatars/kanna-seto.webp",
                    "https://ltxjav.example/avatars/yua-mikami.webp"
                ),
                evictedUrls
            )
            assertEquals(
                "https://img.123av.example/actresses/yua-mikami.jpg",
                dao.get("三上悠亜")?.avatarUrl
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cached mapping without 123av avatar upgrades from 123av once and then serves locally without network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            val evictedUrls = mutableListOf<String>()
            var fetchCalls123 = 0

            // Pre-existing mapping that only had an LTX avatar (or blank from older DB)
            dao.upsert(
                ActressMappingEntity(
                    matchKey = "ja:三上悠亜",
                    normalizedJapaneseName = "三上悠亜",
                    normalizedEnglishKey = "mikami yua",
                    site123avPath = "/cn/actresses/yua-mikami",
                    siteLtxPath = "/idol/yua-mikami",
                    displayName = "Yua Mikami",
                    avatarUrl = "https://ltxjav.example/avatars/yua-mikami.webp",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )

            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            pathHandler = { path, _, _ ->
                                fetchCalls123 += 1
                                if (path == "/ja/actresses/yua-mikami") {
                                    CategoryPage(
                                        videos = emptyList(),
                                        actressProfile = ActressProfile(
                                            name = "三上悠亜",
                                            japaneseName = "三上悠亜",
                                            avatarUrl = "https://img.123av.example/actresses/yua-mikami.jpg",
                                            siteId = DEFAULT_SITE_ID
                                        ),
                                        siteId = DEFAULT_SITE_ID
                                    )
                                } else {
                                    CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                }
                            }
                        )
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )

            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                onEvictLtxAvatar = { evictedUrls += it }
            )

            // First call: sees existing LTX avatar + known 123 path -> fetches 123av profile, upgrades & evicts LTX
            val first = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/yua-mikami",
                actressName = "Yua Mikami",
                japaneseName = "三上悠亜",
                sourceAvatarUrl = "https://ltxjav.example/avatars/yua-mikami.webp"
            )
            assertEquals("https://img.123av.example/actresses/yua-mikami.jpg", first?.avatarUrl)
            assertEquals("https://img.123av.example/actresses/yua-mikami.jpg", dao.get("三上悠亜")?.avatarUrl)
            assertEquals(1, fetchCalls123)
            assertTrue("https://ltxjav.example/avatars/yua-mikami.webp" in evictedUrls)

            // Second call: already stored 123av avatar -> zero network requests, still evicts incoming LTX avatar
            evictedUrls.clear()
            val second = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/yua-mikami",
                actressName = "Yua Mikami",
                japaneseName = "三上悠亜",
                sourceAvatarUrl = "https://ltxjav.example/avatars/yua-mikami.webp"
            )
            assertEquals("https://img.123av.example/actresses/yua-mikami.jpg", second?.avatarUrl)
            assertEquals(1, fetchCalls123)
            assertEquals(listOf("https://ltxjav.example/avatars/yua-mikami.webp"), evictedUrls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `actress resolver matches English-only 123av ja page via romaji, word-order, single-word slug, and splits multi-aliases`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            var detailCalls123 = 0
            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        object : VideoSite by FakeVideoSite(config = cfg) {
                            override suspend fun fetchByPath(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage {
                                val q = params["q"].orEmpty()
                                return when {
                                    // 123av /cn/actresses?q= 倒序或长音变体直接带英文名与 123av 头像
                                    path == "/cn/actresses" && q == "Nanatsumori Riri" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Nanatsumori Riri",
                                                path = "/cn/actresses/nanatsumori-riri",
                                                avatarUrl = "https://img.123av.example/actresses/nanatsumori-riri.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    path == "/cn/actresses" && q == "Hibiki" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Hibiki Ohtsuki",
                                                path = "/cn/actresses/hibiki-ohtsuki",
                                                avatarUrl = "https://img.123av.example/actresses/hibiki-ohtsuki.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    path == "/ja/actresses" && q == "森沢かな" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "森沢ｶﾅ(飯岡ｶﾅｺ)",
                                                path = "/ja/actresses/kana-morisawa-kanako-iioka",
                                                avatarUrl = "https://img.123av.example/actresses/kana-morisawa.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    path == "/cn/actresses" && q == "Aoi" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(name = "Aoi", path = "/cn/actresses/aoi-1", avatarUrl = "https://img.123av.example/1.jpg", siteId = DEFAULT_SITE_ID),
                                            IndexEntry(name = "Aoi", path = "/cn/actresses/aoi-2", avatarUrl = "https://img.123av.example/2.jpg", siteId = DEFAULT_SITE_ID)
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    path.startsWith("/ja/actresses/") -> {
                                        detailCalls123 += 1
                                        when (path) {
                                            "/ja/actresses/aoi-1", "/ja/actresses/aoi-2" -> CategoryPage(
                                                videos = emptyList(),
                                                actressProfile = ActressProfile(
                                                    name = "Aoi",
                                                    avatarUrl = "https://img.123av.example/aoi.jpg",
                                                    siteId = DEFAULT_SITE_ID
                                                ),
                                                siteId = DEFAULT_SITE_ID
                                            )
                                            else -> CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                        }
                                    }
                                    else -> CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                }
                            }

                            override suspend fun fetchByPathMainOnly(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage = fetchByPath(path, label, page, params)
                        }
                    } else {
                        object : VideoSite by FakeVideoSite(config = cfg) {
                            override suspend fun search(keyword: String, page: Int): CategoryPage =
                                when (keyword) {
                                    "Manami Ohtsuki" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Manami Otsuki",
                                                path = "/idol/manami-otsuki",
                                                avatarUrl = "https://ltxjav.example/avatars/manami-otsuki.webp",
                                                siteId = LTXJAV_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = LTXJAV_SITE_ID
                                    )
                                    else -> CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                                }

                            override suspend fun fetchByPath(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage = when (path) {
                                "/idol/aika" -> CategoryPage(
                                    videos = emptyList(),
                                    actressProfile = ActressProfile(
                                        name = "Aika",
                                        avatarUrl = "https://ltxjav.example/avatars/aika.webp",
                                        siteId = LTXJAV_SITE_ID
                                    ),
                                    siteId = LTXJAV_SITE_ID
                                )
                                "/idol/manami-otsuki" -> CategoryPage(
                                    videos = emptyList(),
                                    actressProfile = ActressProfile(
                                        name = "Manami Otsuki",
                                        japaneseName = "大槻愛美",
                                        avatarUrl = "https://ltxjav.example/avatars/manami-otsuki.webp",
                                        siteId = LTXJAV_SITE_ID
                                    ),
                                    siteId = LTXJAV_SITE_ID
                                )
                                else -> CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                            }

                            override suspend fun fetchByPathMainOnly(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage = fetchByPath(path, label, page, params)
                        }
                    }
                }
            )

            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            // 1. 词序颠倒 + 无日文名：搜索列表直出 123av 头像，0 次额外 /ja 详情页请求
            val riri = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/riri-nanatsumori",
                actressName = "Riri Nanatsumori",
                japaneseName = "",
                sourceAvatarUrl = "https://ltxjav.example/avatars/riri-nanatsumori.webp"
            )
            assertEquals("/cn/actresses/nanatsumori-riri", riri?.path)
            assertEquals("https://img.123av.example/actresses/nanatsumori-riri.jpg", riri?.avatarUrl)
            assertEquals(0, detailCalls123)

            // 2. 长音折叠 (Otsuki <-> Ohtsuki) 通过稳定词元兜底命中
            val hibiki = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/hibiki-otsuki",
                actressName = "Hibiki Otsuki",
                japaneseName = ""
            )
            assertEquals("/cn/actresses/hibiki-ohtsuki", hibiki?.path)
            assertEquals("https://img.123av.example/actresses/hibiki-ohtsuki.jpg", hibiki?.avatarUrl)

            // 3. 123av 括号多别名拆分：森沢ｶﾅ(飯岡ｶﾅｺ) 命中 森沢かな
            val kana = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/kana-morisawa",
                actressName = "Kana Morisawa",
                japaneseName = "森沢かな"
            )
            assertEquals("/cn/actresses/kana-morisawa-kanako-iioka", kana?.path)

            // 4. 123av -> LTX 无日文名时通过罗马音匹配，并带回 LTX 详情里的日文原名
            val manami = resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/manami-ohtsuki",
                actressName = "Manami Ohtsuki",
                japaneseName = ""
            )
            assertEquals("/idol/manami-otsuki", manami?.path)
            assertEquals("大槻愛美", manami?.japaneseName)

            // 5. 单词艺名同 slug 兜底：Aika 从 123av /ja/actresses/aika 直连 /idol/aika
            val aika = resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/aika",
                actressName = "Aika",
                japaneseName = ""
            )
            assertEquals("/idol/aika", aika?.path)

            // 6. 单词艺名多候选且不同 slug（Aoi）：拒绝误合并
            val ambiguousAoi = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/aoi-3",
                actressName = "Aoi",
                japaneseName = ""
            )
            assertNull(ambiguousAoi)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `manual cross-site binding overrides negative cache, survives auto probe, and unbinds cleanly`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            // 先写入一条自动负缓存
            dao.upsert(
                ActressMappingEntity(
                    matchKey = "en:alias old",
                    normalizedEnglishKey = "alias old",
                    site123avPath = "/cn/actresses/old-name",
                    siteLtxPath = "",
                    displayName = "Old Name",
                    avatarUrl = "",
                    isNegativeHit = true,
                    expiresAt = System.currentTimeMillis() + 100_000L,
                    updatedAt = 1L,
                    isManualBinding = false
                )
            )
            val bundle = testBundle()
            val registry = SiteRegistry(
                bundleProvider = { bundle },
                customSiteFactory = { cfg ->
                    if (cfg.id == LTXJAV_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            detailHandler = { ref ->
                                if (ref.id == "ssis-001") {
                                    VideoDetail(
                                        video = Video(
                                            id = "ssis-001",
                                            code = "SSIS-001",
                                            title = "SSIS-001",
                                            category = "",
                                            infoRows = listOf(
                                                VideoInfoRow(
                                                    label = "女优",
                                                    value = "Completely Different Stage Name",
                                                    chips = listOf(
                                                        InfoChip(
                                                            text = "Completely Different Stage Name",
                                                            path = "/idol/new-stage-name",
                                                            avatarUrl = "https://ltxjav.example/avatars/new.webp"
                                                        )
                                                    )
                                                )
                                            ),
                                            siteId = LTXJAV_SITE_ID
                                        ),
                                        relatedStatic = emptyList()
                                    )
                                } else {
                                    VideoDetail(null, emptyList())
                                }
                            }
                        )
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            // 1. 按当前页编号反查对方站点作品详情拿到高置信创作者候选
            val codeCandidates = resolver.lookupPeerActressesByVideoCode(
                peerSiteId = LTXJAV_SITE_ID,
                video = Video(id = "ssis-001", code = "SSIS-001", title = "SSIS-001", category = "")
            )
            assertEquals(1, codeCandidates.size)
            assertEquals("/idol/new-stage-name", codeCandidates.single().path)

            // 2. 手动绑定写入永久映射，清理旧负缓存并双向直达
            val bound = resolver.bindManualPeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/old-name",
                sourceName = "Old Name",
                sourceJapaneseName = "",
                sourceAvatarUrl = "https://img.123av.example/old.jpg",
                peerCandidate = codeCandidates.single()
            )
            assertTrue(bound.isManualBinding)
            assertEquals("/idol/new-stage-name", bound.path)
            assertTrue(!resolver.hasActiveNegativeMapping("/cn/actresses/old-name", "", "Old Name"))

            // 两侧自动解析均直接命中手动绑定，不被负缓存/不同名覆盖
            val from123 = resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/old-name",
                actressName = "Old Name",
                japaneseName = ""
            )
            assertEquals("/idol/new-stage-name", from123?.path)
            assertTrue(from123?.isManualBinding == true)

            val fromLtx = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/new-stage-name",
                actressName = "Completely Different Stage Name",
                japaneseName = ""
            )
            assertEquals("/cn/actresses/old-name", fromLtx?.path)
            assertTrue(fromLtx?.isManualBinding == true)

            // 3. 解除手动绑定后映射被删除
            val unbound = resolver.unbindManualPeerActress("/cn/actresses/old-name")
            assertTrue(unbound)
            assertNull(resolver.findCachedMapping("/cn/actresses/old-name"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `actress resolver resolves arisu and alice bidirectionally via loanword fallback queries`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val bundle = testBundle()
            val registry = SiteRegistry(
                bundleProvider = { bundle },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        object : VideoSite by FakeVideoSite(config = cfg) {
                            override suspend fun fetchByPath(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage {
                                val q = params["q"].orEmpty().ifBlank {
                                    path.substringAfter("q=", "").replace("+", " ")
                                }
                                return if (path.startsWith("/cn/actresses") &&
                                    (q.equals("Miyuki Alice", ignoreCase = true) || q.equals("Alice Miyuki", ignoreCase = true))
                                ) {
                                    CategoryPage(
                                        videos = emptyList(),
                                        pagination = Pagination(page, 1),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Miyuki Alice",
                                                path = "/cn/actresses/miyuki-alice",
                                                avatarUrl = "https://img.123av.example/miyuki-alice.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                } else {
                                    CategoryPage(videos = emptyList(), isIndex = true, siteId = DEFAULT_SITE_ID)
                                }
                            }

                            override suspend fun fetchByPathMainOnly(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage = fetchByPath(path, label, page, params)
                        }
                    } else {
                        FakeVideoSite(
                            config = cfg,
                            searchHandler = { query, page ->
                                if (query.equals("Arisu Miyuki", ignoreCase = true) ||
                                    query.equals("Miyuki Arisu", ignoreCase = true)
                                ) {
                                    CategoryPage(
                                        videos = emptyList(),
                                        pagination = Pagination(page, 1),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Arisu Miyuki",
                                                path = "/idol/arisu-miyuki",
                                                avatarUrl = "https://ltxjav.example/avatars/arisu-miyuki.webp",
                                                siteId = LTXJAV_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = LTXJAV_SITE_ID
                                    )
                                } else {
                                    CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                                }
                            }
                        )
                    }
                }
            )

            // 1. 123av 演员详情页 (Miyuki Alice) -> 匹配 LTX (Arisu Miyuki)
            val dao1 = FakeActressMappingDao()
            val resolver1 = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao1,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )
            val ltxMatch = resolver1.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/miyuki-alice",
                actressName = "Miyuki Alice",
                japaneseName = "",
                sourceAvatarUrl = "https://img.123av.example/miyuki-alice.jpg"
            )
            assertEquals("/idol/arisu-miyuki", ltxMatch?.path)

            // 2. LTX 演员详情页 (Arisu Miyuki，即使带 123 未收录的日文名) -> 匹配 123av (Miyuki Alice)
            val dao2 = FakeActressMappingDao()
            val resolver2 = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao2,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )
            val avMatch = resolver2.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/arisu-miyuki",
                actressName = "Arisu Miyuki",
                japaneseName = "有栖みゆき",
                sourceAvatarUrl = "https://ltxjav.example/avatars/arisu-miyuki.webp"
            )
            assertEquals("/cn/actresses/miyuki-alice", avMatch?.path)
            assertEquals("https://img.123av.example/miyuki-alice.jpg", avMatch?.avatarUrl)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `searchPeerActressesManualOrCode handles both video codes and names and resolves missing jaName from 123av`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            val bundle = testBundle()
            val registry = SiteRegistry(
                bundleProvider = { bundle },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        object : VideoSite by FakeVideoSite(config = cfg) {
                            override suspend fun fetchVideoDetail(reference: Video): VideoDetail {
                                return if (reference.id == "ssis-001") {
                                    VideoDetail(
                                        video = Video(
                                            id = "ssis-001",
                                            code = "SSIS-001",
                                            title = "SSIS-001",
                                            category = "",
                                            infoRows = listOf(
                                                VideoInfoRow(
                                                    label = "女优",
                                                    value = "Yua Mikami",
                                                    chips = listOf(
                                                        InfoChip(
                                                            text = "Yua Mikami",
                                                            path = "/cn/actresses/yua-mikami"
                                                        )
                                                    )
                                                )
                                            ),
                                            siteId = DEFAULT_SITE_ID
                                        ),
                                        relatedStatic = emptyList()
                                    )
                                } else {
                                    VideoDetail(null, emptyList())
                                }
                            }

                            override suspend fun fetchVideoDetailMainOnly(reference: Video): VideoDetail =
                                fetchVideoDetail(reference)

                            override suspend fun fetchByPath(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage {
                                val q = params["q"].orEmpty()
                                return when {
                                    path == "/ja/actresses/yua-mikami" -> CategoryPage(
                                        videos = emptyList(),
                                        actressProfile = ActressProfile(
                                            name = "Yua Mikami",
                                            japaneseName = "三上悠亜",
                                            avatarUrl = "https://img.123av.example/yua.jpg",
                                            siteId = DEFAULT_SITE_ID
                                        ),
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    path.endsWith("/actresses") && q == "三上悠亜" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Yua Mikami",
                                                path = "/cn/actresses/yua-mikami",
                                                japaneseName = "三上悠亜",
                                                avatarUrl = "https://img.123av.example/yua.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    else -> CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                }
                            }

                            override suspend fun fetchByPathMainOnly(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage = fetchByPath(path, label, page, params)
                        }
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            // 1. Compact video code without hyphen resolves to peer video's actress chips
            val byCode = resolver.searchPeerActressesManualOrCode(DEFAULT_SITE_ID, "ssis001")
            assertEquals(1, byCode.size)
            assertEquals("/cn/actresses/yua-mikami", byCode.single().path)

            // 2. Name search works through same entry point
            val byName = resolver.searchPeerActressesManualOrCode(DEFAULT_SITE_ID, "三上悠亜")
            assertEquals(1, byName.size)
            assertEquals("/cn/actresses/yua-mikami", byName.single().path)

            // 3. LTX missing Japanese name pulls Japanese name from 123av /ja profile and writes mapping
            val resolvedJa = resolver.resolveMissingJapaneseNameFromPeer(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/yua-mikami",
                peerSiteId = DEFAULT_SITE_ID,
                peerPath = "/cn/actresses/yua-mikami",
                actressName = "Yua Mikami"
            )
            assertEquals("三上悠亜", resolvedJa)
            assertEquals("三上悠亜", dao.findBySitePath("/idol/yua-mikami")?.normalizedJapaneseName)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ltx to 123 falls back to locale index when ja index does not know the japanese name`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            val queriedPaths = mutableListOf<Pair<String, String>>()
            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        object : VideoSite by FakeVideoSite(config = cfg) {
                            override suspend fun fetchByPath(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage {
                                val q = params["q"].orEmpty()
                                queriedPaths += path to q
                                // 123 的 /ja 索引未收录该日文名，但 /cn 索引以日文名收录了该演员
                                if (path == "/ja/actresses" && q == "河北彩花") {
                                    return CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                }
                                if (path == "/cn/actresses" && q == "河北彩花") {
                                    return CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "河北彩花",
                                                path = "/cn/actresses/aada3e4955",
                                                avatarUrl = "https://img.123av.example/aada3e4955.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                }
                                return CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                            }

                            override suspend fun fetchByPathMainOnly(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage = fetchByPath(path, label, page, params)
                        }
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            val match = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/saika-kawakita",
                actressName = "Saika Kawakita",
                japaneseName = "河北彩花"
            )
            assertEquals(DEFAULT_SITE_ID, match?.siteId)
            assertEquals("/cn/actresses/aada3e4955", match?.path)
            assertTrue("/ja/actresses" to "河北彩花" in queriedPaths)
            assertTrue("/cn/actresses" to "河北彩花" in queriedPaths)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ltx to 123 tries secondary index when primary returns unrelated entries`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            val queriedPaths = mutableListOf<Pair<String, String>>()
            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        object : VideoSite by FakeVideoSite(config = cfg) {
                            override suspend fun fetchByPath(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage {
                                val q = params["q"].orEmpty()
                                queriedPaths += path to q
                                return when {
                                    path == "/ja/actresses" && q == "Kanna Seto" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "無関係な人",
                                                path = "/ja/actresses/unrelated",
                                                avatarUrl = "https://img.123av.example/unrelated.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    path == "/cn/actresses" && q == "Kanna Seto" -> CategoryPage(
                                        videos = emptyList(),
                                        entries = listOf(
                                            IndexEntry(
                                                name = "Kanna Seto",
                                                path = "/cn/actresses/kanna-seto",
                                                avatarUrl = "https://img.123av.example/kanna-seto.jpg",
                                                siteId = DEFAULT_SITE_ID
                                            )
                                        ),
                                        isIndex = true,
                                        siteId = DEFAULT_SITE_ID
                                    )
                                    else -> CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                                }
                            }

                            override suspend fun fetchByPathMainOnly(
                                path: String,
                                label: String,
                                page: Int,
                                params: Map<String, String>
                            ): CategoryPage = fetchByPath(path, label, page, params)
                        }
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            val match = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/kanna-seto",
                actressName = "Kanna Seto",
                japaneseName = "瀬戸環奈"
            )
            assertEquals("/cn/actresses/kanna-seto", match?.path)
            assertTrue("/ja/actresses" to "Kanna Seto" in queriedPaths)
            assertTrue("/cn/actresses" to "Kanna Seto" in queriedPaths)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cached mapping created from 123 side is found from ltx locale variant path`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeActressMappingDao()
            dao.upsert(
                ActressMappingEntity(
                    matchKey = "ja:三上悠亜",
                    normalizedJapaneseName = "三上悠亜",
                    japaneseDisplayName = "三上悠亜",
                    normalizedEnglishKey = "mikami yua",
                    site123avPath = "/cn/actresses/yua-mikami",
                    siteLtxPath = "/ja/idol/yua-mikami",
                    displayName = "Yua Mikami",
                    avatarUrl = "https://img.123av.example/yua-mikami.jpg",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { FakeVideoSite(config = it) }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            // 123 侧关联后写入的是 /ja/idol 路径，从 LTX 默认路径进入时仍应命中同一映射并显示跳转按钮
            val match = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/yua-mikami",
                actressName = "Yua Mikami",
                japaneseName = "三上悠亜"
            )
            assertEquals(DEFAULT_SITE_ID, match?.siteId)
            assertEquals("/cn/actresses/yua-mikami", match?.path)
            assertTrue(match?.isManualBinding == false)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `concurrent actress avatar lookups for same key fetch peer page only once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val dao = FakeActressMappingDao()
            dao.upsert(
                ActressMappingEntity(
                    matchKey = "ja:フー",
                    normalizedJapaneseName = "フー",
                    japaneseDisplayName = "フー",
                    normalizedEnglishKey = "foo",
                    site123avPath = "/cn/actresses/foo",
                    siteLtxPath = "/idol/foo",
                    displayName = "Foo",
                    avatarUrl = "",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            val fetchCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            pathHandler = { path, _, page ->
                                if (path == "/ja/actresses/foo") {
                                    fetchCalls.incrementAndGet()
                                    started.complete(Unit)
                                    release.await()
                                    CategoryPage(
                                        videos = emptyList(),
                                        pagination = Pagination(page, 1),
                                        actressProfile = ActressProfile(
                                            name = "Foo",
                                            japaneseName = "フー",
                                            avatarUrl = "https://img.123av.example/foo.jpg",
                                            siteId = DEFAULT_SITE_ID
                                        ),
                                        siteId = DEFAULT_SITE_ID
                                    )
                                } else {
                                    CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = cfg.id)
                                }
                            }
                        )
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = dao,
                rateLimiter = limiter
            )

            val first = async(Dispatchers.Default) {
                resolver.resolvePeerActress(
                    sourceSiteId = LTXJAV_SITE_ID,
                    sourcePath = "/idol/foo",
                    actressName = "Foo",
                    japaneseName = "フー"
                )
            }
            withTimeout(3_000L) { started.await() }
            val second = async(Dispatchers.Default) {
                resolver.resolvePeerActress(
                    sourceSiteId = LTXJAV_SITE_ID,
                    sourcePath = "/idol/foo",
                    actressName = "Foo",
                    japaneseName = "フー"
                )
            }
            delay(100)
            release.complete(Unit)
            val results = listOf(first.await(), second.await())

            assertEquals(1, fetchCalls.get())
            assertTrue(results.all { it?.avatarUrl == "https://img.123av.example/foo.jpg" })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `single flight probe paces every actual HTTP request`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val timestamps = mutableListOf<Long>()
            val registry = SiteRegistry(
                bundleProvider = { testBundle() },
                customSiteFactory = { cfg ->
                    if (cfg.id == DEFAULT_SITE_ID) {
                        FakeVideoSite(
                            config = cfg,
                            pathHandler = { path, _, page ->
                                timestamps += testScheduler.currentTime
                                if (path == "/ja/actresses/foo-bar") {
                                    CategoryPage(
                                        videos = emptyList(),
                                        pagination = Pagination(page, 1),
                                        actressProfile = ActressProfile(
                                            name = "Foo Bar",
                                            japaneseName = "フー バー",
                                            avatarUrl = "https://img.123av.example/foo-bar.jpg",
                                            siteId = DEFAULT_SITE_ID
                                        ),
                                        siteId = DEFAULT_SITE_ID
                                    )
                                } else {
                                    CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = cfg.id)
                                }
                            }
                        )
                    } else {
                        FakeVideoSite(config = cfg)
                    }
                }
            )
            val limiter = CrossSiteRateLimiter(
                maxConcurrency = 2,
                minIntervalMs = 350L,
                clockMs = { testScheduler.currentTime },
                scope = scope
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter
            )

            val match = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/foo-bar",
                actressName = "Foo Bar",
                japaneseName = "フー バー"
            )

            assertNotNull(match)
            assertEquals("https://img.123av.example/foo-bar.jpg", match?.avatarUrl)
            assertTrue("单飞块内应发起多次实际 HTTP 请求: $timestamps", timestamps.size >= 2)
            timestamps.zipWithNext().forEach { (previous, next) ->
                assertTrue("相邻实际请求间隔应 >= 350ms: $timestamps", next - previous >= 350L)
            }
        } finally {
            scope.cancel()
        }
    }
}
