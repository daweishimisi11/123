package com.av123.video.data.crosssite

import com.av123.video.data.db.ActressAvatarNegativeDao
import com.av123.video.data.db.ActressAvatarNegativeEntity
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 创作者链路治理：头像负缓存持久化、按实际 HTTP 数扣减预算、按编号反查复用缓存与主页面抓取 */
class CrossSiteActressResolverGovernanceTest {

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

    private class FakeAvatarNegativeDao : ActressAvatarNegativeDao {
        val store = linkedMapOf<String, ActressAvatarNegativeEntity>()
        var deleteExpiredCalls = 0

        override suspend fun get(path: String): ActressAvatarNegativeEntity? = store[path]

        override suspend fun upsert(entity: ActressAvatarNegativeEntity) {
            store[entity.path] = entity
        }

        override suspend fun delete(path: String) {
            store.remove(path)
        }

        override suspend fun deleteExpired(nowMs: Long) {
            deleteExpiredCalls += 1
            store.entries.removeAll { it.value.expiresAt <= nowMs }
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    private class FakePeerVideoHintDao : PeerVideoHintDao {
        val store = linkedMapOf<Pair<String, String>, PeerVideoHintEntity>()

        override suspend fun get(normalizedCode: String, peerSiteId: String): PeerVideoHintEntity? =
            store[normalizedCode to peerSiteId]

        override suspend fun getByPeerVideoId(peerSiteId: String, peerVideoId: String): PeerVideoHintEntity? =
            store.values.firstOrNull { it.peerSiteId == peerSiteId && it.peerVideoId == peerVideoId }

        override suspend fun getBatch(codes: List<String>, peerSiteId: String): List<PeerVideoHintEntity> =
            codes.mapNotNull { store[it to peerSiteId] }

        override suspend fun upsert(entity: PeerVideoHintEntity) {
            store[entity.normalizedCode to entity.peerSiteId] = entity
        }

        override suspend fun deleteExpired(nowMs: Long) {
            store.entries.removeAll { it.value.expiresAt > 0 && it.value.expiresAt <= nowMs }
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    private class FakeSite(
        private val config: JsoupSiteConfig,
        private val pathHandler: suspend (String) -> CategoryPage = {
            CategoryPage(videos = emptyList(), siteId = config.id)
        },
        private val mainOnlyPathHandler: (suspend (String) -> CategoryPage)? = null,
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = config.id)
        },
        private val detailMainOnlyHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) }
    ) : VideoSite {
        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"
        var fetchByPathCalls = 0
        var fetchByPathMainOnlyCalls = 0
        var searchCalls = 0
        var fetchVideoDetailCalls = 0
        var fetchVideoDetailMainOnlyCalls = 0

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
            return pathHandler(path)
        }

        override suspend fun fetchByPathMainOnly(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage {
            fetchByPathMainOnlyCalls += 1
            return mainOnlyPathHandler?.invoke(path) ?: pathHandler(path)
        }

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
            return detailMainOnlyHandler(reference)
        }

        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

    private fun registry(avSite: VideoSite, ltxSite: VideoSite): SiteRegistry = SiteRegistry(
        bundleProvider = {
            SiteConfigBundle(schemaVersion = 2, version = 1, sites = listOf(avConfig, ltxConfig))
        },
        customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
    )

    private fun ltxMapping(): ActressMappingEntity = ActressMappingEntity(
        matchKey = "ja:三上悠亜",
        normalizedJapaneseName = "三上悠亜",
        japaneseDisplayName = "三上悠亜",
        normalizedEnglishKey = "mikami yua",
        site123avPath = "/cn/actresses/yua-mikami",
        siteLtxPath = "/idol/yua-mikami",
        displayName = "Yua Mikami",
        avatarUrl = "https://ltx.example/avatars/yua.webp",
        isNegativeHit = false,
        expiresAt = Long.MAX_VALUE,
        updatedAt = 1L
    )

    private fun videoWithChips(id: String = "ssis-001"): Video = Video(
        id = id,
        code = "SSIS-001",
        title = "SSIS-001",
        category = "",
        detailPath = "/cn/v/$id",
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
    )

    private fun profilePage(
        name: String,
        avatarUrl: String = "",
        japaneseName: String = name,
        siteId: String = DEFAULT_SITE_ID
    ): CategoryPage = CategoryPage(
        videos = emptyList(),
        actressProfile = ActressProfile(
            name = name,
            japaneseName = japaneseName,
            avatarUrl = avatarUrl,
            siteId = siteId
        ),
        siteId = siteId
    )

    @Test
    fun `persisted negative avatar cache suppresses network after restart and is cleared on success`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var now = 1_000_000L
            val mappingDao = FakeActressMappingDao().apply { upsert(ltxMapping()) }
            val negativeDao = FakeAvatarNegativeDao()
            val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)

            val avSite = FakeSite(
                config = avConfig,
                mainOnlyPathHandler = { CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID) }
            )
            val ltxSite = FakeSite(config = ltxConfig)
            val registry1 = registry(avSite, ltxSite)
            val pageStore1 = PageCacheStore(InMemoryPageCacheDao())
            val loader1 = ActressPageLoader({ avSite }, pageStore1, limiter, clockMs = { now })
            val resolver1 = CrossSiteActressResolver(
                siteRegistry = registry1,
                actressMappingDao = mappingDao,
                rateLimiter = limiter,
                clockMs = { now },
                actressPageLoader = loader1,
                avatarNegativeDao = negativeDao,
                pageCacheStore = pageStore1
            )

            val first = resolver1.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/yua-mikami",
                actressName = "Yua Mikami",
                japaneseName = "三上悠亜"
            )
            assertEquals("https://ltx.example/avatars/yua.webp", first?.avatarUrl)
            assertEquals(1, avSite.fetchByPathMainOnlyCalls)
            val persisted = negativeDao.get("/cn/actresses/yua-mikami")
            assertNotNull(persisted)
            assertEquals(now + CrossSiteActressResolver.NEGATIVE_CACHE_TTL_MS, persisted?.expiresAt)
            // 负缓存写入路径不做全表 DELETE，过期清理交由冷启动节流清理器
            assertEquals(0, negativeDao.deleteExpiredCalls)

            // 重启：全新 resolver / loader（内存负缓存为空），持久化负缓存直接抑制网络
            val avSite2 = FakeSite(
                config = avConfig,
                mainOnlyPathHandler = { CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID) }
            )
            val limiter2 = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val loader2 = ActressPageLoader({ avSite2 }, PageCacheStore(InMemoryPageCacheDao()), limiter2, clockMs = { now })
            val resolver2 = CrossSiteActressResolver(
                siteRegistry = registry(avSite2, FakeSite(config = ltxConfig)),
                actressMappingDao = mappingDao,
                rateLimiter = limiter2,
                clockMs = { now },
                actressPageLoader = loader2,
                avatarNegativeDao = negativeDao
            )
            val second = resolver2.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/yua-mikami",
                actressName = "Yua Mikami",
                japaneseName = "三上悠亜"
            )
            assertEquals("https://ltx.example/avatars/yua.webp", second?.avatarUrl)
            assertEquals(0, avSite2.fetchByPathMainOnlyCalls + avSite2.fetchByPathCalls)

            // 过期后重新抓取成功 → 清除持久化负缓存
            now += CrossSiteActressResolver.NEGATIVE_CACHE_TTL_MS + 1
            val avSite3 = FakeSite(
                config = avConfig,
                mainOnlyPathHandler = {
                    profilePage("三上悠亜", "https://img.123av.example/yua.jpg")
                }
            )
            val limiter3 = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val loader3 = ActressPageLoader({ avSite3 }, PageCacheStore(InMemoryPageCacheDao()), limiter3, clockMs = { now })
            val resolver3 = CrossSiteActressResolver(
                siteRegistry = registry(avSite3, FakeSite(config = ltxConfig)),
                actressMappingDao = mappingDao,
                rateLimiter = limiter3,
                clockMs = { now },
                actressPageLoader = loader3,
                avatarNegativeDao = negativeDao
            )
            val third = resolver3.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/yua-mikami",
                actressName = "Yua Mikami",
                japaneseName = "三上悠亜"
            )
            assertEquals("https://img.123av.example/yua.jpg", third?.avatarUrl)
            assertEquals(1, avSite3.fetchByPathMainOnlyCalls)
            assertNull(negativeDao.get("/cn/actresses/yua-mikami"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `upgradeKnownMappingAvatar clears persisted negative avatar cache`() = runBlocking {
        val mappingDao = FakeActressMappingDao().apply { upsert(ltxMapping()) }
        val negativeDao = FakeAvatarNegativeDao().apply {
            upsert(
                ActressAvatarNegativeEntity(
                    path = "/cn/actresses/yua-mikami",
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            upsert(
                ActressAvatarNegativeEntity(
                    path = "/ja/actresses/yua-mikami",
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
        }
        val resolver = CrossSiteActressResolver(
            siteRegistry = registry(FakeSite(config = avConfig), FakeSite(config = ltxConfig)),
            actressMappingDao = mappingDao,
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L),
            avatarNegativeDao = negativeDao
        )

        resolver.upgradeKnownMappingAvatar(
            sitePath = "/cn/actresses/yua-mikami",
            japaneseName = "三上悠亜",
            avatarUrl123 = "https://img.123av.example/yua.jpg",
            name = "Yua Mikami"
        )

        assertNull(negativeDao.get("/cn/actresses/yua-mikami"))
        assertNull(negativeDao.get("/ja/actresses/yua-mikami"))
        assertEquals(
            "https://img.123av.example/yua.jpg",
            mappingDao.store["ja:三上悠亜"]?.avatarUrl
        )
    }

    @Test
    fun `exhausted probe budget still returns cached candidate detail`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pageStore = PageCacheStore(InMemoryPageCacheDao())
            pageStore.putList(
                PageCacheStore.channelKey("/ja/actresses/aika", DEFAULT_SITE_ID),
                "Aika",
                profilePage("Arisu Erika", japaneseName = "", siteId = DEFAULT_SITE_ID)
            )
            val avSite = FakeSite(config = avConfig)
            val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val loader = ActressPageLoader({ avSite }, pageStore, limiter)
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter,
                actressPageLoader = loader,
                pageCacheStore = pageStore
            )

            val match = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/aika",
                actressName = "Arisu Erika",
                japaneseName = ""
            )

            assertNotNull(match)
            assertEquals(DEFAULT_SITE_ID, match?.siteId)
            assertEquals("/cn/actresses/aika", match?.path)
            // 搜索请求恰好耗尽 12 次预算，后续同 slug 详情命中本地缓存仍应返回
            assertEquals(12, avSite.fetchByPathMainOnlyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `lookup by video code checks local detail cache before unexpired miss hint`() = runBlocking {
        val hintDao = FakePeerVideoHintDao().apply {
            upsert(
                PeerVideoHintEntity(
                    normalizedCode = "SSIS-001",
                    peerSiteId = DEFAULT_SITE_ID,
                    status = PEER_HINT_STATUS_MISS,
                    hasDetailFields = false,
                    peerVideoId = "cached-video",
                    expiresAt = 9_999_999L,
                    updatedAt = 1L
                )
            )
        }
        val pageStore = PageCacheStore(InMemoryPageCacheDao())
        pageStore.putDetail(
            videoId = "cached-video",
            video = videoWithChips(),
            related = emptyList(),
            siteId = DEFAULT_SITE_ID
        )
        val avSite = FakeSite(config = avConfig)
        val resolver = CrossSiteActressResolver(
            siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
            actressMappingDao = FakeActressMappingDao(),
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L),
            clockMs = { 2_000_000L },
            pageCacheStore = pageStore,
            peerVideoHintDao = hintDao
        )

        val chips = resolver.lookupPeerActressesByVideoCode(
            DEFAULT_SITE_ID,
            Video(id = "ssis-001", code = "SSIS-001", title = "SSIS-001", category = "", siteId = DEFAULT_SITE_ID)
        )

        assertEquals(1, chips.size)
        assertEquals("/cn/actresses/yua-mikami", chips.single().path)
        assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls + avSite.fetchVideoDetailCalls + avSite.searchCalls)
    }

    @Test
    fun `matched 123 profile with non-123 avatar does not clear persisted avatar negative cache`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val negativeDao = FakeAvatarNegativeDao().apply {
                upsert(
                    ActressAvatarNegativeEntity(
                        path = "/cn/actresses/kanna-seto",
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 1L
                    )
                )
                upsert(
                    ActressAvatarNegativeEntity(
                        path = "/ja/actresses/kanna-seto",
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 1L
                    )
                )
            }
            val avSite = FakeSite(
                config = avConfig,
                pathHandler = { path ->
                    if (path == "/ja/actresses/kanna-seto" || path == "/cn/actresses/kanna-seto") {
                        profilePage("瀬戸環奈", avatarUrl = "https://ltx.example/avatars/kanna.webp")
                    } else {
                        CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                    }
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope),
                avatarNegativeDao = negativeDao
            )

            val match = resolver.resolvePeerActress(
                sourceSiteId = LTXJAV_SITE_ID,
                sourcePath = "/idol/kanna-seto",
                actressName = "瀬戸環奈",
                japaneseName = "瀬戸環奈"
            )

            assertNotNull(match)
            assertEquals("https://ltx.example/avatars/kanna.webp", match?.avatarUrl)
            assertNotNull(negativeDao.get("/cn/actresses/kanna-seto"))
            assertNotNull(negativeDao.get("/ja/actresses/kanna-seto"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `probe budget is charged by actual http request count and stops issuing requests when exhausted`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val ltxSite = FakeSite(
                config = ltxConfig,
                searchHandler = { keyword, _ ->
                    val slug = keyword.lowercase().replace(' ', '-')
                    CategoryPage(
                        videos = emptyList(),
                        entries = listOf(1, 2, 3).map { idx ->
                            IndexEntry(
                                name = "Other $idx",
                                path = "/idol/$slug-$idx",
                                siteId = LTXJAV_SITE_ID
                            )
                        },
                        isIndex = true,
                        siteId = LTXJAV_SITE_ID
                    )
                }
            )
            val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val loader = ActressPageLoader({ ltxSite }, PageCacheStore(InMemoryPageCacheDao()), limiter)
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(FakeSite(config = avConfig), ltxSite),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter,
                actressPageLoader = loader
            )

            val result = resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/miyuki-alice",
                actressName = "Arisu Miyuki",
                japaneseName = ""
            )

            assertNull(result)
            // 预算 12：每查询搜索 1 + 候选 LTX 详情页各 2（非 /ja/idol/ 并发日文页）
            // 第 1 轮搜索 1 + 3 候选 6 = 7；第 2 轮搜索 1 + 2 候选 4 = 12，后续不再发请求
            assertEquals(2, ltxSite.searchCalls)
            assertEquals(5, ltxSite.fetchByPathCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `probe budget fallback without loader also charges actual http request count`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val ltxSite = FakeSite(
                config = ltxConfig,
                searchHandler = { keyword, _ ->
                    val slug = keyword.lowercase().replace(' ', '-')
                    CategoryPage(
                        videos = emptyList(),
                        entries = listOf(1, 2, 3).map { idx ->
                            IndexEntry(
                                name = "Other $idx",
                                path = "/idol/$slug-$idx",
                                siteId = LTXJAV_SITE_ID
                            )
                        },
                        isIndex = true,
                        siteId = LTXJAV_SITE_ID
                    )
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(FakeSite(config = avConfig), ltxSite),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )

            val result = resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = "/cn/actresses/miyuki-alice",
                actressName = "Arisu Miyuki",
                japaneseName = ""
            )

            assertNull(result)
            assertEquals(2, ltxSite.searchCalls)
            assertEquals(5, ltxSite.fetchByPathCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `lookup by video code returns chips from hint and detail cache with zero network`() = runBlocking {
        val hintDao = FakePeerVideoHintDao().apply {
            upsert(
                PeerVideoHintEntity(
                    normalizedCode = "SSIS-001",
                    peerSiteId = DEFAULT_SITE_ID,
                    status = PEER_HINT_STATUS_HIT,
                    hasDetailFields = true,
                    peerVideoId = "ssis-001",
                    peerDetailPath = "/cn/v/ssis-001",
                    expiresAt = 9_999_999L,
                    updatedAt = 1L
                )
            )
        }
        val pageStore = PageCacheStore(InMemoryPageCacheDao())
        pageStore.putDetail(
            videoId = "ssis-001",
            video = videoWithChips(),
            related = emptyList(),
            siteId = DEFAULT_SITE_ID
        )
        val avSite = FakeSite(config = avConfig)
        val resolver = CrossSiteActressResolver(
            siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
            actressMappingDao = FakeActressMappingDao(),
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L),
            clockMs = { 2_000_000L },
            pageCacheStore = pageStore,
            peerVideoHintDao = hintDao
        )

        val chips = resolver.lookupPeerActressesByVideoCode(
            DEFAULT_SITE_ID,
            Video(id = "ssis-001", code = "SSIS-001", title = "SSIS-001", category = "", siteId = DEFAULT_SITE_ID)
        )

        assertEquals(1, chips.size)
        assertEquals("/cn/actresses/yua-mikami", chips.single().path)
        assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls + avSite.fetchVideoDetailCalls + avSite.searchCalls)
    }

    @Test
    fun `lookup by video code returns chips from local detail cache without hint and zero network`() = runBlocking {
        val pageStore = PageCacheStore(InMemoryPageCacheDao())
        pageStore.putDetail(
            videoId = "ssis-001",
            video = videoWithChips(),
            related = emptyList(),
            siteId = DEFAULT_SITE_ID
        )
        val avSite = FakeSite(config = avConfig)
        val resolver = CrossSiteActressResolver(
            siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
            actressMappingDao = FakeActressMappingDao(),
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L),
            pageCacheStore = pageStore
        )

        val chips = resolver.lookupPeerActressesByVideoCode(
            DEFAULT_SITE_ID,
            Video(id = "ssis-001", code = "SSIS-001", title = "SSIS-001", category = "", siteId = DEFAULT_SITE_ID)
        )

        assertEquals(1, chips.size)
        assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls + avSite.fetchVideoDetailCalls + avSite.searchCalls)
    }

    @Test
    fun `lookup by video code miss fetches main-only detail once without dual detail request`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val avSite = FakeSite(
                config = avConfig,
                detailMainOnlyHandler = { ref ->
                    if (ref.id == "ssis-001") VideoDetail(video = videoWithChips(), relatedStatic = emptyList())
                    else VideoDetail(video = null, relatedStatic = emptyList())
                }
            )
            val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val hintDao = FakePeerVideoHintDao()
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { avSite },
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                rateLimiter = limiter,
                peerVideoHintDao = hintDao
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator
            )

            val chips = resolver.lookupPeerActressesByVideoCode(
                DEFAULT_SITE_ID,
                Video(id = "ssis-001", code = "SSIS-001", title = "SSIS-001", category = "", siteId = DEFAULT_SITE_ID)
            )

            assertEquals(1, chips.size)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `lookup by video code search fallback returns chips from main-only detail fetch`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var mainOnlyCalls = 0
            val avSite = FakeSite(
                config = avConfig,
                searchHandler = { _, _ ->
                    CategoryPage(
                        videos = listOf(
                            Video(
                                id = "ssis-001",
                                code = "SSIS-001",
                                title = "SSIS-001",
                                category = "",
                                detailPath = "/cn/v/ssis-001",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        totalCount = 1,
                        siteId = DEFAULT_SITE_ID
                    )
                },
                detailMainOnlyHandler = {
                    mainOnlyCalls += 1
                    if (mainOnlyCalls >= 2) {
                        VideoDetail(video = videoWithChips(), relatedStatic = emptyList())
                    } else {
                        VideoDetail(video = null, relatedStatic = emptyList())
                    }
                }
            )
            val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val hintDao = FakePeerVideoHintDao()
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { avSite },
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                rateLimiter = limiter,
                peerVideoHintDao = hintDao
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator
            )

            val chips = resolver.lookupPeerActressesByVideoCode(
                DEFAULT_SITE_ID,
                Video(id = "ssis-001", code = "SSIS-001", title = "SSIS-001", category = "", siteId = DEFAULT_SITE_ID)
            )

            assertEquals(1, chips.size)
            assertEquals("/cn/actresses/yua-mikami", chips.single().path)
            assertEquals(1, avSite.searchCalls)
            assertEquals(2, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `concurrent lookup by same video code fetches main-only detail once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val avSite = FakeSite(
                config = avConfig,
                detailMainOnlyHandler = {
                    started.complete(Unit)
                    release.await()
                    VideoDetail(video = videoWithChips(), relatedStatic = emptyList())
                }
            )
            val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val hintDao = FakePeerVideoHintDao()
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { avSite },
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                rateLimiter = limiter,
                peerVideoHintDao = hintDao
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator
            )
            val sourceVideo = Video(
                id = "ssis-001",
                code = "SSIS-001",
                title = "SSIS-001",
                category = "",
                siteId = DEFAULT_SITE_ID
            )

            val first = async(Dispatchers.Default) {
                resolver.lookupPeerActressesByVideoCode(DEFAULT_SITE_ID, sourceVideo)
            }
            withTimeout(3_000L) { started.await() }
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                resolver.lookupPeerActressesByVideoCode(DEFAULT_SITE_ID, sourceVideo)
            }
            release.complete(Unit)
            val results = listOf(first.await(), second.await())

            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertTrue(results.all { it.size == 1 && it.single().path == "/cn/actresses/yua-mikami" })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `fetchPeerActressProfile keeps ltx japanese name with and without loader`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            fun makeLtxSite() = FakeSite(
                config = ltxConfig,
                pathHandler = {
                    profilePage("Yua Mikami", japaneseName = "三上悠亜", siteId = LTXJAV_SITE_ID)
                },
                mainOnlyPathHandler = {
                    profilePage("Yua Mikami", japaneseName = "", siteId = LTXJAV_SITE_ID)
                }
            )

            val ltx1 = makeLtxSite()
            val limiter1 = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val loader1 = ActressPageLoader({ ltx1 }, PageCacheStore(InMemoryPageCacheDao()), limiter1)
            val resolver1 = CrossSiteActressResolver(
                siteRegistry = registry(FakeSite(config = avConfig), ltx1),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter1,
                actressPageLoader = loader1
            )
            val withLoader = resolver1.fetchPeerActressProfile(
                LTXJAV_SITE_ID,
                "/idol/yua-mikami",
                "Yua Mikami"
            )
            assertEquals("三上悠亜", withLoader?.japaneseName)
            assertEquals(1, ltx1.fetchByPathCalls)
            assertEquals(0, ltx1.fetchByPathMainOnlyCalls)

            val ltx2 = makeLtxSite()
            val limiter2 = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val resolver2 = CrossSiteActressResolver(
                siteRegistry = registry(FakeSite(config = avConfig), ltx2),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter2
            )
            val withoutLoader = resolver2.fetchPeerActressProfile(
                LTXJAV_SITE_ID,
                "/idol/yua-mikami",
                "Yua Mikami"
            )
            assertEquals("三上悠亜", withoutLoader?.japaneseName)
            assertEquals(1, ltx2.fetchByPathCalls)
            assertEquals(0, ltx2.fetchByPathMainOnlyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `search fallback partial hint is upgraded with full detail and cached for next lookup`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var mainOnlyCalls = 0
            val avSite = FakeSite(
                config = avConfig,
                searchHandler = { _, _ ->
                    CategoryPage(
                        videos = listOf(
                            Video(
                                id = "ssis-001",
                                code = "SSIS-001",
                                title = "SSIS-001",
                                category = "",
                                detailPath = "/cn/v/ssis-001",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        totalCount = 1,
                        siteId = DEFAULT_SITE_ID
                    )
                },
                detailMainOnlyHandler = {
                    mainOnlyCalls += 1
                    if (mainOnlyCalls >= 2) {
                        VideoDetail(video = videoWithChips(), relatedStatic = emptyList())
                    } else {
                        VideoDetail(video = null, relatedStatic = emptyList())
                    }
                }
            )
            val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            val hintDao = FakePeerVideoHintDao()
            val pageStore = PageCacheStore(InMemoryPageCacheDao())
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { avSite },
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                rateLimiter = limiter,
                peerVideoHintDao = hintDao
            )
            coordinator.onPersistProbedPeerDetail = { _, detail ->
                detail.video?.let { video ->
                    pageStore.putDetail(video.id, video, detail.relatedStatic, DEFAULT_SITE_ID)
                }
            }
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry(avSite, FakeSite(config = ltxConfig)),
                actressMappingDao = FakeActressMappingDao(),
                rateLimiter = limiter,
                pageCacheStore = pageStore,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator
            )
            val sourceVideo = Video(
                id = "ssis-001",
                code = "SSIS-001",
                title = "SSIS-001",
                category = "",
                siteId = DEFAULT_SITE_ID
            )

            val first = resolver.lookupPeerActressesByVideoCode(DEFAULT_SITE_ID, sourceVideo)
            assertEquals(1, first.size)
            assertEquals("/cn/actresses/yua-mikami", first.single().path)
            assertEquals(1, avSite.searchCalls)
            assertEquals(2, avSite.fetchVideoDetailMainOnlyCalls)
            val hint = hintDao.get("SSIS-001", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(hint?.hasDetailFields == true)
            assertNotNull(pageStore.getDetail("ssis-001", DEFAULT_SITE_ID))

            // 再次反查：完整提示 + 详情缓存命中，零网络
            val second = resolver.lookupPeerActressesByVideoCode(DEFAULT_SITE_ID, sourceVideo)
            assertEquals(1, second.size)
            assertEquals("/cn/actresses/yua-mikami", second.single().path)
            assertEquals(1, avSite.searchCalls)
            assertEquals(2, avSite.fetchVideoDetailMainOnlyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `bindManualPeerActress clears persisted negative avatar cache for bound 123 paths`() = runBlocking {
        val negativeDao = FakeAvatarNegativeDao().apply {
            upsert(
                ActressAvatarNegativeEntity(
                    path = "/cn/actresses/yua-mikami",
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            upsert(
                ActressAvatarNegativeEntity(
                    path = "/ja/actresses/yua-mikami",
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
        }
        val resolver = CrossSiteActressResolver(
            siteRegistry = registry(FakeSite(config = avConfig), FakeSite(config = ltxConfig)),
            actressMappingDao = FakeActressMappingDao(),
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L),
            avatarNegativeDao = negativeDao
        )

        resolver.bindManualPeerActress(
            sourceSiteId = LTXJAV_SITE_ID,
            sourcePath = "/idol/yua-mikami",
            sourceName = "Yua Mikami",
            sourceJapaneseName = "三上悠亜",
            sourceAvatarUrl = "",
            peerCandidate = CrossSiteActressMatch(
                siteId = DEFAULT_SITE_ID,
                path = "/cn/actresses/yua-mikami",
                name = "Yua Mikami",
                japaneseName = "三上悠亜"
            )
        )

        assertNull(negativeDao.get("/cn/actresses/yua-mikami"))
        assertNull(negativeDao.get("/ja/actresses/yua-mikami"))
    }
}
