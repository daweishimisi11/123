package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.crosssite.HornyjavCoverFetcher
import com.av123.video.data.crosssite.PEER_HINT_NEGATIVE_TTL_MS
import com.av123.video.data.crosssite.PEER_HINT_POSITIVE_TTL_MS
import com.av123.video.data.crosssite.PEER_HINT_STATUS_MISS
import com.av123.video.data.crosssite.PeerDetailFetchCoordinator
import com.av123.video.data.crosssite.decodeAlternateVersions
import com.av123.video.data.crosssite.toModel
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.ManualCoverDao
import com.av123.video.data.db.ManualCoverEntity
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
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
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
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
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class DetailCrossSiteEnrichmentTest {

    private class InMemoryPageCacheDao : PageCacheDao {
        val entries = mutableMapOf<String, PageCacheEntity>()
        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun getAllForHydration(): List<PageCacheEntity> = emptyList()
        override suspend fun detailKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun allKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun deleteByKeysChunk(cacheKeys: List<String>) {}
        override suspend fun totalBytes(): Long = 0L
        override suspend fun stats(): List<PageCacheStatRow> = emptyList()
        override suspend fun get(cacheKey: String): PageCacheEntity? = entries[cacheKey]
        override suspend fun upsert(entity: PageCacheEntity) {
            entries[entity.cacheKey] = entity
        }
        override suspend fun delete(cacheKey: String) {
            entries.remove(cacheKey)
        }
        override suspend fun clear() {
            entries.clear()
        }
    }

    private class InMemoryCoverMappingDao(
        initial: List<CoverMappingEntity> = emptyList()
    ) : CoverMappingDao {
        val store = initial.associateByTo(linkedMapOf()) { it.normalizedCode }
        override suspend fun get(normalizedCode: String): CoverMappingEntity? = store[normalizedCode]
        override suspend fun getBatch(codes: List<String>): List<CoverMappingEntity> =
            codes.mapNotNull { store[it] }
        override suspend fun upsert(entity: CoverMappingEntity) {
            store[entity.normalizedCode] = entity
        }
        override suspend fun delete(normalizedCode: String) {
            store.remove(normalizedCode)
        }

        override suspend fun deleteExpired(nowMs: Long) {
            store.entries.removeIf { it.value.expiresAt in 1 until nowMs }
        }
        override suspend fun clear() {
            store.clear()
        }
    }

    private class InMemoryManualCoverDao : ManualCoverDao {
        val store = linkedMapOf<String, ManualCoverEntity>()
        override suspend fun get(normalizedCode: String): ManualCoverEntity? = store[normalizedCode]
        override suspend fun getBatch(codes: List<String>): List<ManualCoverEntity> =
            codes.mapNotNull { store[it] }
        override suspend fun upsert(entity: ManualCoverEntity) {
            store[entity.normalizedCode] = entity
        }
        override suspend fun delete(normalizedCode: String) {
            store.remove(normalizedCode)
        }
        override suspend fun clear() {
            store.clear()
        }
    }

    private class InMemoryFollowedActressDao(
        initial: List<FollowedActressEntity> = emptyList()
    ) : FollowedActressDao {
        val store = initial.associateByTo(linkedMapOf()) { it.path }
        private val flow = MutableStateFlow(store.values.toList())
        override fun observeAll(): Flow<List<FollowedActressEntity>> = flow
        override fun observeByPath(path: String): Flow<FollowedActressEntity?> =
            MutableStateFlow(store[path])
        override fun observeByJapaneseName(japaneseName: String): Flow<FollowedActressEntity?> =
            MutableStateFlow(store.values.firstOrNull { it.japaneseName == japaneseName })
        override suspend fun get(path: String): FollowedActressEntity? = store[path]
        override suspend fun getByJapaneseName(japaneseName: String): FollowedActressEntity? =
            store.values.firstOrNull { it.japaneseName == japaneseName }
        override suspend fun getAll(): List<FollowedActressEntity> = store.values.toList()
        override suspend fun upsert(entity: FollowedActressEntity) {
            store[entity.path] = entity
            flow.value = store.values.toList()
        }
        override suspend fun upsertAll(entities: List<FollowedActressEntity>) {
            entities.forEach { store[it.path] = it }
            flow.value = store.values.toList()
        }
        override suspend fun updateUnreadFlag(path: String, hasUnreadUpdate: Boolean) {
            store[path]?.let {
                store[path] = it.copy(hasUnreadUpdate = hasUnreadUpdate)
                flow.value = store.values.toList()
            }
        }
        override suspend fun delete(path: String) {
            store.remove(path)
            flow.value = store.values.toList()
        }
        override suspend fun clear() {
            store.clear()
            flow.value = emptyList()
        }
    }

    private class InMemoryActressMappingDao(
        initial: List<ActressMappingEntity> = emptyList()
    ) : ActressMappingDao {
        val store = initial.associateByTo(linkedMapOf()) { it.matchKey }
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

    private class InMemoryPeerVideoHintDao : PeerVideoHintDao {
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
        override val siteId: String,
        private val detailHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) },
        private val pathHandler: suspend (String, String, Int) -> CategoryPage = { _, _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = siteId)
        },
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = siteId)
        },
        private val mainOnlyHandler: (suspend (Video) -> VideoDetail)? = null
    ) : VideoSite {
        override val configVersion: String = "$siteId@1"
        var fetchVideoDetailCalls = 0
        var fetchVideoDetailMainOnlyCalls = 0
        var searchCalls = 0
        override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            throw NotImplementedError()
        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = pathHandler(path, label, page)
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

    private fun testRegistry(
        localePath123: String = "/cn",
        avSite: VideoSite,
        ltxSite: VideoSite
    ): SiteRegistry = SiteRegistry(
        bundleProvider = {
            SiteConfigBundle(
                schemaVersion = 2,
                version = 1,
                sites = listOf(
                    JsoupSiteConfig(
                        id = DEFAULT_SITE_ID,
                        displayName = "123av",
                        baseUrl = "https://123av.example",
                        localePath = localePath123,
                        videoPathSegment = "v",
                        parserKind = "123av"
                    ),
                    JsoupSiteConfig(
                        id = LTXJAV_SITE_ID,
                        displayName = "LTX",
                        baseUrl = "https://ltx.example",
                        localePath = "",
                        videoPathSegment = "video",
                        parserKind = "ltxjav"
                    )
                )
            )
        },
        customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
    )

    @Test
    fun `enrichCrossSite fills LTX blank synopsis from 123av cache first then current locale fetch`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cacheDao = InMemoryPageCacheDao()
            val pageCacheStore = PageCacheStore(cacheDao)
            val fetchedDetailPaths = mutableListOf<String>()

            // 1) 命中本地 123av 详情缓存：零网络直接填充
            pageCacheStore.putDetail(
                videoId = "fc2-ppv-4025269",
                video = Video(
                    id = "fc2-ppv-4025269",
                    code = "FC2-PPV-4025269",
                    title = "FC2",
                    category = "",
                    synopsis = "来自本地缓存的中文简介",
                    detailPath = "/cn/v/fc2-ppv-4025269",
                    siteId = DEFAULT_SITE_ID
                ),
                related = emptyList(),
                siteId = DEFAULT_SITE_ID
            )

            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                detailHandler = { ref ->
                    fetchedDetailPaths += ref.detailPath
                    when (ref.id) {
                        "snos-461" -> VideoDetail(
                            video = Video(
                                id = "snos-461",
                                code = "SNOS-461",
                                title = "SNOS-461",
                                category = "",
                                synopsis = "English synopsis from 123av",
                                detailPath = ref.detailPath,
                                siteId = DEFAULT_SITE_ID
                            ),
                            relatedStatic = emptyList()
                        )
                        else -> VideoDetail(null, emptyList())
                    }
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)

            val cnRegistry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val cnRepo = DetailRepository(
                siteProvider = { cnRegistry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = cnRegistry,
                crossSiteRateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            val cachedHitResult = cnRepo.enrichCrossSite(
                Video(
                    id = "fc2-ppv-4025269",
                    code = "FC2-PPV-4025269-L",
                    title = "FC2-PPV-4025269-L Title",
                    category = "LTX Restored",
                    siteId = LTXJAV_SITE_ID
                )
            )
            assertEquals("来自本地缓存的中文简介", cachedHitResult.synopsis)
            assertTrue(fetchedDetailPaths.isEmpty())

            // 2) 未命中本地缓存：按当前 123av 站点语种 (/en) 请求，并写回 LTX 详情缓存
            val enRegistry = testRegistry(localePath123 = "/en", avSite = avSite, ltxSite = ltxSite)
            val enRepo = DetailRepository(
                siteProvider = { enRegistry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = enRegistry,
                crossSiteRateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )
            val networkHitResult = enRepo.enrichCrossSite(
                Video(
                    id = "snos-461",
                    code = "SNOS-461-L",
                    title = "SNOS-461-L Title",
                    category = "LTX Restored",
                    siteId = LTXJAV_SITE_ID
                )
            )
            assertEquals("English synopsis from 123av", networkHitResult.synopsis)
            assertEquals(listOf("/en/v/snos-461"), fetchedDetailPaths)
            assertEquals(
                "English synopsis from 123av",
                pageCacheStore.getDetail("snos-461", LTXJAV_SITE_ID)?.first?.video?.synopsis
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `enrichCrossSite fills LTX blank synopsis and release date from 123av peer page`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cacheDao = InMemoryPageCacheDao()
            val pageCacheStore = PageCacheStore(cacheDao)
            val fetchedDetailPaths = mutableListOf<String>()

            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                detailHandler = { ref ->
                    fetchedDetailPaths += ref.detailPath
                    if (ref.id == "snos-461") {
                        VideoDetail(
                            video = Video(
                                id = "snos-461",
                                code = "SNOS-461",
                                title = "SNOS-461",
                                category = "",
                                synopsis = "来自 123 的简介",
                                infoRows = listOf(
                                    VideoInfoRow(label = "代码", value = "SNOS-461"),
                                    VideoInfoRow(label = "发布日期", value = "2024-05-01")
                                ),
                                detailPath = ref.detailPath,
                                siteId = DEFAULT_SITE_ID
                            ),
                            relatedStatic = emptyList()
                        )
                    } else {
                        VideoDetail(null, emptyList())
                    }
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                crossSiteRateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            // LTX 详情页只有番号，简介 / 发布日期都缺：两项都从 123 补全
            val result = repo.enrichCrossSite(
                Video(
                    id = "snos-461",
                    code = "SNOS-461-L",
                    title = "SNOS-461-L Title",
                    category = "LTX Restored",
                    durationText = "32:15",
                    infoRows = listOf(VideoInfoRow(label = "番号", value = "SNOS-461-L")),
                    siteId = LTXJAV_SITE_ID
                )
            )
            assertEquals("来自 123 的简介", result.synopsis)
            // 时长不参与跨站补全：保持 LTX 自己的角标时长
            assertEquals("32:15", result.durationText)
            // 发布日期插在番号行之后，番号行原样保留
            assertEquals(listOf("番号", "日期"), result.infoRows.map { it.label })
            assertEquals("2024-05-01", result.infoRows.last().value)
            assertEquals(listOf("/cn/v/snos-461"), fetchedDetailPaths)

            // 写回 LTX 详情缓存，下次进页无需再探测
            val cached = pageCacheStore.getDetail("snos-461", LTXJAV_SITE_ID)?.first?.video
            assertEquals("2024-05-01", cached?.infoRows?.last()?.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `enrichCrossSite keeps LTX own release date row and skips peer probe when nothing is missing`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val fetchedDetailPaths = mutableListOf<String>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                detailHandler = { ref ->
                    fetchedDetailPaths += ref.detailPath
                    VideoDetail(null, emptyList())
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                crossSiteRateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            )

            val result = repo.enrichCrossSite(
                Video(
                    id = "ipx-589",
                    code = "IPX-589-L",
                    title = "IPX-589-L Title",
                    category = "LTX Restored",
                    synopsis = "已有简介",
                    infoRows = listOf(
                        VideoInfoRow(label = "番号", value = "IPX-589-L"),
                        VideoInfoRow(label = "发布日期", value = "2024-04-11")
                    ),
                    siteId = LTXJAV_SITE_ID
                )
            )
            // 本站字段齐全：一行都不改，也不再打对端请求
            assertEquals(listOf("番号", "日期"), result.infoRows.map { it.label })
            assertTrue(fetchedDetailPaths.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `enrichActressAvatars prioritizes local caches and falls back to actress page and cross-site`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cacheDao = InMemoryPageCacheDao()
            val pageCacheStore = PageCacheStore(cacheDao)

            // 本地 1：已关注演员表
            val followedDao = InMemoryFollowedActressDao(
                listOf(
                    FollowedActressEntity(
                        path = "/cn/actresses/followed-one",
                        name = "Followed One",
                        avatarUrl = "https://cdn.example/followed.jpg",
                        meta = "",
                        followedAt = 1L,
                        japaneseName = "フォロー"
                    )
                )
            )
            // 本地 2：actress_mappings 表
            val mappingDao = InMemoryActressMappingDao(
                listOf(
                    ActressMappingEntity(
                        matchKey = "ja:まっぷ",
                        normalizedJapaneseName = "まっぷ",
                        normalizedEnglishKey = "mapped two",
                        site123avPath = "/cn/actresses/mapped-two",
                        siteLtxPath = "/idol/mapped-two",
                        displayName = "Mapped Two",
                        avatarUrl = "https://cdn.example/mapped.jpg",
                        isNegativeHit = false,
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 1L
                    )
                )
            )
            // 本地 3：page_cache 演员页缓存
            pageCacheStore.putList(
                cacheKey = PageCacheStore.channelKey("/cn/actresses/cached-three", DEFAULT_SITE_ID),
                label = "Cached Three",
                page = CategoryPage(
                    videos = emptyList(),
                    actressProfile = ActressProfile(
                        name = "Cached Three",
                        avatarUrl = "https://cdn.example/cached.jpg",
                        siteId = DEFAULT_SITE_ID
                    ),
                    siteId = DEFAULT_SITE_ID
                )
            )

            val fetchedPaths = mutableListOf<String>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                pathHandler = { path, _, page ->
                    fetchedPaths += path
                    when (path) {
                        "/cn/actresses/network-four" -> CategoryPage(
                            videos = emptyList(),
                            pagination = Pagination(page, 1),
                            actressProfile = ActressProfile(
                                name = "Network Four",
                                avatarUrl = "https://cdn.example/network4.jpg",
                                siteId = DEFAULT_SITE_ID
                            ),
                            siteId = DEFAULT_SITE_ID
                        )
                        // 123av 返回 SVG 占位（视为无头像），触发跨站 LTX 匹配
                        "/cn/actresses/cross-five" -> CategoryPage(
                            videos = emptyList(),
                            pagination = Pagination(page, 1),
                            actressProfile = ActressProfile(
                                name = "Cross Five",
                                avatarUrl = "data:image/svg+xml,%3Csvg/%3E",
                                japaneseName = "クロス五",
                                siteId = DEFAULT_SITE_ID
                            ),
                            siteId = DEFAULT_SITE_ID
                        )
                        else -> CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                    }
                }
            )
            val ltxSite = FakeVideoSite(
                siteId = LTXJAV_SITE_ID,
                searchHandler = { query, _ ->
                    if (query == "クロス五") {
                        CategoryPage(
                            videos = emptyList(),
                            entries = listOf(
                                IndexEntry(
                                    name = "Cross Five",
                                    path = "/idol/cross-five",
                                    avatarUrl = "https://ltx.example/avatars/cross-five.webp",
                                    siteId = LTXJAV_SITE_ID,
                                    japaneseName = "クロス五"
                                )
                            ),
                            siteId = LTXJAV_SITE_ID
                        )
                    } else {
                        CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                    }
                }
            )

            val rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val actressResolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = rateLimiter
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                followedActressDao = followedDao,
                actressMappingDao = mappingDao,
                actressResolver = actressResolver,
                crossSiteRateLimiter = rateLimiter
            )

            val inputVideo = Video(
                id = "test-001",
                code = "TEST-001",
                title = "TEST-001",
                category = "",
                infoRows = listOf(
                    VideoInfoRow(
                        label = "演员",
                        value = "Followed One, Mapped Two, Cached Three, Network Four, Cross Five",
                        chips = listOf(
                            InfoChip("Followed One", "/cn/actresses/followed-one"),
                            InfoChip("Mapped Two", "/cn/actresses/mapped-two"),
                            InfoChip("Cached Three", "/cn/actresses/cached-three"),
                            InfoChip("Network Four", "/cn/actresses/network-four"),
                            InfoChip("Cross Five", "/cn/actresses/cross-five")
                        )
                    )
                ),
                siteId = DEFAULT_SITE_ID
            )

            val progressUpdates = mutableListOf<Video>()
            val result = repo.enrichActressAvatars(inputVideo) { progressUpdates += it }

            // 应触发两次进度回调：先本地缓存秒出，再网络补全
            assertEquals(2, progressUpdates.size)
            val localChips = progressUpdates[0].infoRows.single().chips
            assertEquals("https://cdn.example/followed.jpg", localChips[0].avatarUrl)
            assertEquals("https://cdn.example/mapped.jpg", localChips[1].avatarUrl)
            assertEquals("https://cdn.example/cached.jpg", localChips[2].avatarUrl)
            assertEquals("", localChips[3].avatarUrl)

            // 本地命中的前三位不应触发网络请求
            assertEquals(
                setOf("/cn/actresses/network-four", "/cn/actresses/cross-five"),
                fetchedPaths.toSet()
            )

            val finalChips = result.infoRows.single().chips
            assertEquals("https://cdn.example/network4.jpg", finalChips[3].avatarUrl)
            assertEquals("https://ltx.example/avatars/cross-five.webp", finalChips[4].avatarUrl)

            // 验证详情缓存已回写
            val cachedDetail = pageCacheStore.getDetail("test-001", DEFAULT_SITE_ID)?.first?.video
            assertEquals(finalChips, cachedDetail?.infoRows?.single()?.chips)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ltx video detail uses cached 123av avatar immediately without network and resolves blank jaName via idol page`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cacheDao = InMemoryPageCacheDao()
            val pageCacheStore = PageCacheStore(cacheDao)
            val evictedUrls = mutableListOf<String>()
            val mappingDao = InMemoryActressMappingDao(
                listOf(
                    ActressMappingEntity(
                        matchKey = "en:cached one",
                        normalizedJapaneseName = "",
                        normalizedEnglishKey = "cached one",
                        site123avPath = "/cn/actresses/cached-one",
                        siteLtxPath = "/idol/cached-one",
                        displayName = "Cached One",
                        avatarUrl = "https://cdn.example/cached-123.jpg",
                        isNegativeHit = false,
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 1L
                    )
                )
            )
            val fetchedPaths = mutableListOf<String>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                pathHandler = { path, _, _ ->
                    fetchedPaths += path
                    if (path == "/ja/actresses") {
                        CategoryPage(
                            videos = emptyList(),
                            entries = listOf(
                                IndexEntry(
                                    name = "瀬戸環奈",
                                    path = "/ja/actresses/kanna-seto",
                                    avatarUrl = "https://cdn.example/kanna-123.jpg",
                                    siteId = DEFAULT_SITE_ID
                                )
                            ),
                            isIndex = true,
                            siteId = DEFAULT_SITE_ID
                        )
                    } else {
                        CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                    }
                }
            )
            val ltxSite = FakeVideoSite(
                siteId = LTXJAV_SITE_ID,
                detailHandler = {
                    VideoDetail(
                        video = Video(
                            id = "ltx-001",
                            code = "LTX-001",
                            title = "LTX-001",
                            category = "",
                            infoRows = listOf(
                                VideoInfoRow(
                                    label = "女优",
                                    value = "Cached One, Kanna Seto",
                                    chips = listOf(
                                        InfoChip(
                                            text = "Cached One",
                                            path = "/idol/cached-one",
                                            avatarUrl = "https://ltx.example/avatars/cached-one.webp"
                                        ),
                                        InfoChip(
                                            text = "Kanna Seto",
                                            path = "/idol/kanna-seto",
                                            avatarUrl = "https://ltx.example/avatars/kanna-seto.webp"
                                        )
                                    )
                                )
                            ),
                            siteId = LTXJAV_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                },
                pathHandler = { path, _, _ ->
                    fetchedPaths += path
                    if (path == "/idol/kanna-seto") {
                        CategoryPage(
                            videos = emptyList(),
                            actressProfile = ActressProfile(
                                name = "Kanna Seto",
                                japaneseName = "瀬戸環奈",
                                avatarUrl = "https://ltx.example/avatars/kanna-seto.webp",
                                siteId = LTXJAV_SITE_ID
                            ),
                            siteId = LTXJAV_SITE_ID
                        )
                    } else {
                        CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                    }
                }
            )
            val rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val actressResolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = rateLimiter,
                onEvictLtxAvatar = { evictedUrls += it }
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                followedActressDao = InMemoryFollowedActressDao(),
                actressMappingDao = mappingDao,
                actressResolver = actressResolver,
                crossSiteRateLimiter = rateLimiter,
                onEvictLtxAvatar = { evictedUrls += it }
            )

            // 1) Initial getVideo immediately swaps cached-one's LTX avatar to 123av before UI/enrichActressAvatars
            val initial = repo.getVideo("ltx-001", LTXJAV_SITE_ID) as DetailResult.Success
            val initialChips = initial.video.infoRows.single().chips
            assertEquals("https://cdn.example/cached-123.jpg", initialChips[0].avatarUrl)
            assertTrue(fetchedPaths.isEmpty())
            assertTrue("https://ltx.example/avatars/cached-one.webp" in evictedUrls)

            // 2) Background enrichment resolves kanna-seto (even with blank chip jaName) and skips cached-one
            val enriched = repo.enrichActressAvatars(initial.video)
            val finalChips = enriched.infoRows.single().chips
            assertEquals("https://cdn.example/cached-123.jpg", finalChips[0].avatarUrl)
            assertEquals("https://cdn.example/kanna-123.jpg", finalChips[1].avatarUrl)
            assertTrue("/idol/cached-one" !in fetchedPaths)
            assertTrue("/idol/kanna-seto" in fetchedPaths)
            assertTrue("https://ltx.example/avatars/kanna-seto.webp" in evictedUrls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ltx detail refresh and getVideo never revert 123av cover back to ltx cover`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cacheDao = InMemoryPageCacheDao()
            val pageCacheStore = PageCacheStore(cacheDao)
            val coverDao = InMemoryCoverMappingDao()
            val avSite = FakeVideoSite(siteId = DEFAULT_SITE_ID)
            val ltxSite = FakeVideoSite(
                siteId = LTXJAV_SITE_ID,
                detailHandler = {
                    VideoDetail(
                        video = Video(
                            id = "snos-461",
                            code = "SNOS-461-L",
                            title = "SNOS-461-L Detail",
                            category = "LTX Restored",
                            coverUrl = "https://ltx.example/snos-461.webp",
                            synopsis = "",
                            siteId = LTXJAV_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                }
            )
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = coverDao,
                rateLimiter = rateLimiter,
                httpFetcher = { error("no network probe expected") }
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = rateLimiter
            )

            // 场景 1：详情缓存中已有 123av 封面，后台静默刷新拉回 LTX 网页原图时（且列表缓存为 null），不得回退回 LTX 封面
            pageCacheStore.putDetail(
                videoId = "snos-461",
                video = Video(
                    id = "snos-461",
                    code = "SNOS-461-L",
                    title = "SNOS-461-L Cached",
                    category = "LTX Restored",
                    coverUrl = "https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg",
                    fallbackCoverUrl = "https://ltx.example/snos-461.webp",
                    isCoverResolvedFromPeer = true,
                    siteId = LTXJAV_SITE_ID
                ),
                related = emptyList(),
                siteId = LTXJAV_SITE_ID
            )

            val refreshed = repo.refreshDetail("snos-461", siteId = LTXJAV_SITE_ID) as DetailResult.Success
            assertEquals("https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg", refreshed.video.coverUrl)
            assertEquals("https://ltx.example/snos-461.webp", refreshed.video.fallbackCoverUrl)
            assertTrue(refreshed.video.isCoverResolvedFromPeer)

            // 场景 2：详情缓存存的是旧 LTX 封面（含相关推荐），但 cover_mappings 已有 123av 封面时，getVideo 零网络直接返回 123av 封面
            pageCacheStore.putDetail(
                videoId = "ipx-589",
                video = Video(
                    id = "ipx-589",
                    code = "IPX-589-L",
                    title = "IPX-589-L Old",
                    category = "LTX Restored",
                    coverUrl = "https://ltx.example/ipx-589.webp",
                    siteId = LTXJAV_SITE_ID
                ),
                related = listOf(
                    Video(
                        id = "snos-461",
                        code = "SNOS-461-L",
                        title = "SNOS-461-L Related",
                        category = "LTX Restored",
                        coverUrl = "https://ltx.example/snos-rel.webp",
                        siteId = LTXJAV_SITE_ID
                    )
                ),
                siteId = LTXJAV_SITE_ID
            )
            coverDao.upsert(
                CoverMappingEntity(
                    normalizedCode = "IPX-589",
                    canonicalSlug = "ipx-589",
                    coverUrl123av = "https://icdn.123av.me/img2/s800/16/ipx-589/cover.jpg",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            coverDao.upsert(
                CoverMappingEntity(
                    normalizedCode = "SNOS-461",
                    canonicalSlug = "snos-461",
                    coverUrl123av = "https://icdn.123av.me/img2/s480/16/snos-461/cover.jpg",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            val cachedGet = repo.getVideo("ipx-589", LTXJAV_SITE_ID) as DetailResult.Success
            assertEquals("https://icdn.123av.me/img2/s800/16/ipx-589/cover.jpg", cachedGet.video.coverUrl)
            assertEquals("https://ltx.example/ipx-589.webp", cachedGet.video.fallbackCoverUrl)
            assertTrue(cachedGet.video.isCoverResolvedFromPeer)
            assertEquals("https://icdn.123av.me/img2/s480/16/snos-461/cover.jpg", cachedGet.relatedStatic.single().coverUrl)
            assertTrue(cachedGet.relatedStatic.single().isCoverResolvedFromPeer)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `applyLocalCachedActressJapaneseNames prefers japaneseDisplayName over normalizedJapaneseName`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val mappingDao = InMemoryActressMappingDao(
                listOf(
                    ActressMappingEntity(
                        matchKey = "ja:天使もえ",
                        normalizedJapaneseName = "天使もえ",
                        japaneseDisplayName = "天使もえ（あまつかもえ）",
                        normalizedEnglishKey = "amatsuka moe",
                        site123avPath = "/cn/actresses/moe-amatsuka",
                        siteLtxPath = "/idol/moe-amatsuka",
                        displayName = "Amatsuka Moe",
                        avatarUrl = "https://cdn.example/moe.jpg",
                        isNegativeHit = false,
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 1L
                    )
                )
            )
            val ltxSite = FakeVideoSite(
                siteId = LTXJAV_SITE_ID,
                detailHandler = {
                    VideoDetail(
                        video = Video(
                            id = "ltx-display-01",
                            code = "SSIS-001",
                            title = "SSIS-001",
                            category = "",
                            infoRows = listOf(
                                VideoInfoRow(
                                    label = "女优",
                                    value = "Amatsuka Moe",
                                    chips = listOf(
                                        InfoChip(
                                            text = "Amatsuka Moe",
                                            path = "/idol/moe-amatsuka"
                                        )
                                    )
                                )
                            ),
                            siteId = LTXJAV_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                }
            )
            val registry = testRegistry(localePath123 = "/cn", avSite = FakeVideoSite(DEFAULT_SITE_ID), ltxSite = ltxSite)
            val rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val actressResolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = rateLimiter
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                actressResolver = actressResolver,
                crossSiteRateLimiter = rateLimiter
            )

            val result = repo.refreshDetail("ltx-display-01", siteId = LTXJAV_SITE_ID) as DetailResult.Success
            val chip = result.video.infoRows.single().chips.single()
            assertEquals("天使もえ（あまつかもえ）", chip.japaneseName)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mergeVideo preserves cached actress japaneseName when refreshed detail omits it`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val registry = testRegistry(
                localePath123 = "/cn",
                avSite = FakeVideoSite(DEFAULT_SITE_ID),
                ltxSite = FakeVideoSite(LTXJAV_SITE_ID)
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry
            )
            val base = Video(
                id = "ipx-100",
                title = "IPX-100",
                category = "",
                siteId = DEFAULT_SITE_ID,
                infoRows = listOf(
                    VideoInfoRow(
                        label = "女优",
                        value = "Kana Momonogi",
                        chips = listOf(
                            InfoChip(
                                text = "Kana Momonogi",
                                path = "/cn/actresses/kana-momonogi",
                                japaneseName = "桃乃木かな"
                            )
                        )
                    )
                )
            )
            val refreshed = base.copy(
                infoRows = listOf(
                    VideoInfoRow(
                        label = "女优",
                        value = "Kana Momonogi",
                        chips = listOf(
                            InfoChip(
                                text = "Kana Momonogi",
                                path = "/cn/actresses/kana-momonogi",
                                japaneseName = ""
                            )
                        )
                    )
                )
            )
            val merged = repo.mergeVideo(base, refreshed, DEFAULT_SITE_ID)
            assertEquals("桃乃木かな", merged.infoRows.single().chips.single().japaneseName)
        } finally {
            scope.cancel()
        }
    }

    private fun fullHint(
        normalizedCode: String = "SNOS-461",
        hasDetailFields: Boolean = true,
        peerVideoId: String = "snos-461",
        peerDetailPath: String = "/cn/v/snos-461",
        peerCode: String = "SNOS-461",
        synopsis: String = "提示简介",
        releaseDateLabel: String = "发布日期",
        releaseDateValue: String = "2024-05-01",
        alternateVersionsJson: String = "",
        sourceSiteId: String = LTXJAV_SITE_ID,
        sourceVideoId: String = "snos-461",
        sourceDetailPath: String = "/video/snos-461",
        expiresAt: Long = Long.MAX_VALUE
    ) = PeerVideoHintEntity(
        normalizedCode = normalizedCode,
        peerSiteId = DEFAULT_SITE_ID,
        status = "hit",
        hasDetailFields = hasDetailFields,
        peerVideoId = peerVideoId,
        peerDetailPath = peerDetailPath,
        peerCode = peerCode,
        synopsis = synopsis,
        releaseDateLabel = releaseDateLabel,
        releaseDateValue = releaseDateValue,
        alternateVersionsJson = alternateVersionsJson,
        sourceSiteId = sourceSiteId,
        sourceVideoId = sourceVideoId,
        sourceDetailPath = sourceDetailPath,
        expiresAt = expiresAt,
        updatedAt = 1L
    )

    private fun ltxBlankSynopsisVideo(
        id: String = "snos-461",
        code: String = "SNOS-461-L",
        detailPath: String = "/video/snos-461"
    ): Video = Video(
        id = id,
        code = code,
        title = "$code Title",
        category = "LTX Restored",
        detailPath = detailPath,
        infoRows = listOf(VideoInfoRow(label = "番号", value = code)),
        siteId = LTXJAV_SITE_ID
    )

    @Test
    fun `full hit hint fills synopsis release date and versions with zero 123 requests`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 100_000L
            val extraJson =
                """[{"videoId":"snos-461-uncensored-leak","label":"无码流出","path":"/cn/v/snos-461-uncensored-leak","siteId":"123av"}]"""
            hintDao.upsert(
                fullHint(
                    alternateVersionsJson = extraJson,
                    expiresAt = nowMs + PEER_HINT_POSITIVE_TTL_MS
                )
            )
            val avSite = FakeVideoSite(siteId = DEFAULT_SITE_ID)
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
                lookupHintByCode = { code, peerSiteId ->
                    hintDao.get(code, peerSiteId)?.toModel()
                },
                lookupHintByPeerVideoId = { peerSiteId, peerVideoId ->
                    hintDao.getByPeerVideoId(peerSiteId, peerVideoId)?.toModel()
                }
            )
            resolver.clearVersionProbeCacheForTest()
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                versionResolver = resolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(ltxBlankSynopsisVideo())

            assertEquals("提示简介", result.synopsis)
            assertEquals(listOf("番号", "日期"), result.infoRows.map { it.label })
            assertEquals("2024-05-01", result.infoRows.last().value)
            assertEquals(2, result.alternateVersions.size)
            assertEquals("snos-461", result.alternateVersions.first().videoId)
            assertTrue(result.alternateVersions.any { it.videoId == "snos-461-uncensored-leak" })
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
            // 完整命中只读不重写提示，也不得向 123 详情缓存写入 page_cache
            assertEquals(1, hintDao.upsertCount)
            assertNull(pageCacheStore.getDetail("snos-461", DEFAULT_SITE_ID))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `full hit hint with empty fields is authoritative and never falls back to network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 110_000L
            hintDao.upsert(
                fullHint(
                    synopsis = "",
                    releaseDateLabel = "",
                    releaseDateValue = "",
                    expiresAt = nowMs + PEER_HINT_POSITIVE_TTL_MS
                )
            )
            val avSite = FakeVideoSite(siteId = DEFAULT_SITE_ID)
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(ltxBlankSynopsisVideo())

            assertEquals("", result.synopsis)
            assertTrue(result.infoRows.none { it.label == "日期" || it.label == "发布日期" })
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `miss hint skips version and detail probes with zero requests`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 120_000L
            hintDao.upsert(
                PeerVideoHintEntity(
                    normalizedCode = "SNOS-461",
                    peerSiteId = DEFAULT_SITE_ID,
                    status = PEER_HINT_STATUS_MISS,
                    hasDetailFields = false,
                    expiresAt = nowMs + PEER_HINT_NEGATIVE_TTL_MS,
                    updatedAt = nowMs
                )
            )
            val avSite = FakeVideoSite(siteId = DEFAULT_SITE_ID)
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val resolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
                lookupHintByCode = { code, peerSiteId ->
                    hintDao.get(code, peerSiteId)?.toModel()
                },
                lookupHintByPeerVideoId = { peerSiteId, peerVideoId ->
                    hintDao.getByPeerVideoId(peerSiteId, peerVideoId)?.toModel()
                }
            )
            resolver.clearVersionProbeCacheForTest()
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                versionResolver = resolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(ltxBlankSynopsisVideo())

            assertEquals("", result.synopsis)
            assertTrue(result.alternateVersions.isEmpty())
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `partial hint fetches preferred detail path once and upgrades to full hit`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 130_000L
            hintDao.upsert(
                fullHint(
                    hasDetailFields = false,
                    peerVideoId = "snos-461-uncensored-leak",
                    peerDetailPath = "/cn/v/snos-461-uncensored-leak",
                    synopsis = "",
                    releaseDateLabel = "",
                    releaseDateValue = "",
                    expiresAt = nowMs + PEER_HINT_POSITIVE_TTL_MS
                )
            )
            val requestedPaths = mutableListOf<String>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { ref ->
                    requestedPaths += ref.detailPath
                    VideoDetail(
                        video = Video(
                            id = "snos-461-uncensored-leak",
                            code = "SNOS-461",
                            title = "SNOS-461",
                            category = "",
                            synopsis = "补全简介",
                            infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-06-01")),
                            detailPath = ref.detailPath,
                            siteId = DEFAULT_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(ltxBlankSynopsisVideo())

            assertEquals("补全简介", result.synopsis)
            assertEquals("2024-06-01", result.infoRows.last().value)
            assertEquals(listOf("/cn/v/snos-461-uncensored-leak"), requestedPaths)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.searchCalls)

            val upgraded = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(upgraded)
            assertTrue(upgraded!!.hasDetailFields)
            assertEquals("snos-461-uncensored-leak", upgraded.peerVideoId)
            assertEquals("/cn/v/snos-461-uncensored-leak", upgraded.peerDetailPath)
            assertEquals("补全简介", upgraded.synopsis)
            assertEquals("2024-06-01", upgraded.releaseDateValue)
            assertNotNull(pageCacheStore.getDetail("snos-461-uncensored-leak", DEFAULT_SITE_ID))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `local ja locale cache extracts synopsis and release date with zero network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 140_000L
            pageCacheStore.putDetail(
                videoId = "snos-461",
                video = Video(
                    id = "snos-461",
                    code = "SNOS-461",
                    title = "SNOS-461",
                    category = "",
                    synopsis = "日文缓存简介",
                    infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-07-01")),
                    detailPath = "/ja/v/snos-461",
                    siteId = DEFAULT_SITE_ID
                ),
                related = emptyList(),
                siteId = DEFAULT_SITE_ID
            )
            val avSite = FakeVideoSite(siteId = DEFAULT_SITE_ID)
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(ltxBlankSynopsisVideo())

            assertEquals("日文缓存简介", result.synopsis)
            assertEquals("2024-07-01", result.infoRows.last().value)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)

            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(hint!!.hasDetailFields)
            assertEquals("/ja/v/snos-461", hint.peerDetailPath)
            assertEquals("日文缓存简介", hint.synopsis)
            assertEquals("2024-07-01", hint.releaseDateValue)
            assertEquals(nowMs + PEER_HINT_POSITIVE_TTL_MS, hint.expiresAt)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `local cache with empty fields writes full hit and stops trying later candidates`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 150_000L
            val extra = VideoVersionLink(
                videoId = "abc-123-uncensored-leaked",
                label = "123无码",
                path = "/cn/v/abc-123-uncensored-leaked",
                siteId = DEFAULT_SITE_ID
            )
            pageCacheStore.putDetail(
                videoId = "abc-123",
                video = Video(
                    id = "abc-123",
                    code = "ABC-123",
                    title = "ABC-123",
                    category = "",
                    synopsis = "",
                    detailPath = "/cn/v/abc-123",
                    alternateVersions = listOf(extra),
                    siteId = DEFAULT_SITE_ID
                ),
                related = emptyList(),
                siteId = DEFAULT_SITE_ID
            )
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { error("local cache hit must stop before network") }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(
                ltxBlankSynopsisVideo(
                    id = "abc-123-uncensored-leaked",
                    code = "ABC-123",
                    detailPath = "/video/abc-123-uncensored-leaked"
                )
            )

            assertEquals("", result.synopsis)
            assertTrue(result.infoRows.none { it.label == "日期" || it.label == "发布日期" })
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)

            val hint = hintDao.get("ABC-123", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(hint!!.hasDetailFields)
            assertEquals("abc-123", hint.peerVideoId)
            assertEquals("/cn/v/abc-123", hint.peerDetailPath)
            assertEquals("ABC-123", hint.peerCode)
            assertEquals("", hint.synopsis)
            assertEquals("", hint.releaseDateValue)
            assertEquals(listOf(extra), decodeAlternateVersions(hint.alternateVersionsJson))
            assertEquals(LTXJAV_SITE_ID, hint.sourceSiteId)
            assertEquals("abc-123-uncensored-leaked", hint.sourceVideoId)
            assertEquals("/video/abc-123-uncensored-leaked", hint.sourceDetailPath)
            assertEquals(nowMs + PEER_HINT_POSITIVE_TTL_MS, hint.expiresAt)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deep link LTX detail fetches 123 main page once and reuses cache on second enrich`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val hintDao = InMemoryPeerVideoHintDao()
            val coverDao = InMemoryCoverMappingDao()
            val nowMs = 160_000L
            val coverHttpCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { ref ->
                    VideoDetail(
                        video = Video(
                            id = "snos-461",
                            code = "SNOS-461",
                            title = "SNOS-461",
                            category = "",
                            coverUrl = "https://img.123.example/snos-461.jpg",
                            synopsis = "深链补全简介",
                            infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-08-01")),
                            detailPath = ref.detailPath,
                            siteId = DEFAULT_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = coverDao,
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("协调器已写入封面映射，不应再发独立封面探测: $url")
                },
                clockMs = { nowMs }
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )
            val ltx = ltxBlankSynopsisVideo().copy(
                coverUrl = "https://ltx.example/snos-461.webp"
            )

            val first = repo.enrichCrossSite(ltx)
            assertEquals("深链补全简介", first.synopsis)
            assertEquals("2024-08-01", first.infoRows.last().value)
            assertEquals("https://img.123.example/snos-461.jpg", first.coverUrl)
            assertEquals("https://ltx.example/snos-461.webp", first.fallbackCoverUrl)
            assertTrue(first.isCoverResolvedFromPeer)
            val firstTotal = avSite.fetchVideoDetailMainOnlyCalls +
                avSite.fetchVideoDetailCalls +
                avSite.searchCalls +
                coverHttpCalls.get()
            assertEquals("深链首次进入详情对 123 请求总数应严格为 1（仅主页面）", 1, firstTotal)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, coverHttpCalls.get())
            val mapping = coverDao.get("SNOS-461")
            assertNotNull(mapping)
            assertTrue(!mapping!!.isNegativeHit)
            assertEquals("https://img.123.example/snos-461.jpg", mapping.coverUrl123av)

            val second = repo.enrichCrossSite(ltx)
            assertEquals("深链补全简介", second.synopsis)
            assertEquals("https://img.123.example/snos-461.jpg", second.coverUrl)
            val secondTotal = avSite.fetchVideoDetailMainOnlyCalls +
                avSite.fetchVideoDetailCalls +
                avSite.searchCalls +
                coverHttpCalls.get()
            assertEquals("第二次进入应命中提示与封面映射零请求", 1, secondTotal)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deep link LTX detail with 200 detail missing cover makes exactly one 123 request`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val hintDao = InMemoryPeerVideoHintDao()
            val coverDao = InMemoryCoverMappingDao()
            val nowMs = 165_000L
            val coverHttpCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { ref ->
                    VideoDetail(
                        video = Video(
                            id = "snos-461",
                            code = "SNOS-461",
                            title = "SNOS-461",
                            category = "",
                            coverUrl = "",
                            synopsis = "无封面简介",
                            infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-08-02")),
                            detailPath = ref.detailPath,
                            siteId = DEFAULT_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = coverDao,
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("200 详情已无封面，不应重复探测 123: $url")
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )
            val ltx = ltxBlankSynopsisVideo().copy(coverUrl = "https://ltx.example/snos-461.webp")

            val result = repo.enrichCrossSite(ltx)
            assertEquals("无封面简介", result.synopsis)
            assertEquals("https://ltx.example/snos-461.webp", result.coverUrl)
            assertTrue(!result.isCoverResolvedFromPeer)
            val total = avSite.fetchVideoDetailMainOnlyCalls +
                avSite.fetchVideoDetailCalls +
                avSite.searchCalls +
                coverHttpCalls.get()
            assertEquals("200 详情无封面时对 123 总请求应严格为 1", 1, total)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
            assertEquals(0, coverHttpCalls.get())
            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(hint!!.hasDetailFields)
            assertEquals("无封面简介", hint.synopsis)
            // 首次进入即触发 resolveCover：完整 hit 提示短路 123 候选/搜索，仅写带 #searched 的负缓存
            val firstNegative = coverDao.get("SNOS-461")
            assertNotNull(firstNegative)
            assertTrue(firstNegative!!.isNegativeHit)
            assertTrue(firstNegative.canonicalSlug.contains("#searched"))

            // 第二次进入：完整 hit 提示 + 版本探测缓存命中，不得再次对 123 发起候选/搜索/封面探测
            val second = repo.enrichCrossSite(ltx)
            assertEquals("无封面简介", second.synopsis)
            assertEquals("https://ltx.example/snos-461.webp", second.coverUrl)
            assertTrue(!second.isCoverResolvedFromPeer)
            val secondTotal = avSite.fetchVideoDetailMainOnlyCalls +
                avSite.fetchVideoDetailCalls +
                avSite.searchCalls +
                coverHttpCalls.get()
            assertEquals("第二次进入不应新增 123 请求", total, secondTotal)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
            assertEquals(0, coverHttpCalls.get())
            val negative = coverDao.get("SNOS-461")
            assertNotNull(negative)
            assertTrue(negative!!.isNegativeHit)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deep link LTX detail with 200 detail missing cover still triggers hornyjav fallback once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val coverDao = InMemoryCoverMappingDao()
            val manualDao = InMemoryManualCoverDao()
            val nowMs = 168_000L
            val coverHttpCalls = AtomicInteger(0)
            val hjRequested = mutableListOf<String>()
            val hjUrl = "https://image.hornyjav.com/image/snos-461-rm.jpg"
            val validBytes = "VALID-HORNYJAV".toByteArray()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { ref ->
                    VideoDetail(
                        video = Video(
                            id = "snos-461",
                            code = "SNOS-461",
                            title = "SNOS-461",
                            category = "",
                            coverUrl = "",
                            synopsis = "无封面简介",
                            infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-08-03")),
                            detailPath = ref.detailPath,
                            siteId = DEFAULT_SITE_ID
                        ),
                        relatedStatic = emptyList()
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = coverDao,
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("200 详情已无封面，不应重复探测 123: $url")
                },
                clockMs = { nowMs },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = HornyjavCoverFetcher(
                    fetchBytes = { url ->
                        hjRequested += url
                        if (url == hjUrl) validBytes else null
                    },
                    decodeBounds = { bytes ->
                        if (bytes.contentEquals(validBytes)) 800 to 538 else null
                    }
                ),
                peerVideoHintDao = hintDao
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )
            val ltx = ltxBlankSynopsisVideo().copy(coverUrl = "https://ltx.example/snos-461.webp")

            val first = repo.enrichCrossSite(ltx)
            assertEquals("无封面简介", first.synopsis)
            assertEquals(hjUrl, first.coverUrl)
            assertEquals(listOf(hjUrl), hjRequested)
            assertEquals(HornyjavCoverFetcher.SOURCE_HORNYJAV_AUTO, manualDao.store["SNOS-461"]?.source)
            val firstTotal = avSite.fetchVideoDetailMainOnlyCalls +
                avSite.fetchVideoDetailCalls +
                avSite.searchCalls +
                coverHttpCalls.get()
            assertEquals("深链首次进入 123 请求总数应严格为 1", 1, firstTotal)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.searchCalls)
            assertEquals(0, coverHttpCalls.get())

            val second = repo.enrichCrossSite(ltx)
            assertEquals(hjUrl, second.coverUrl)
            val secondTotal = avSite.fetchVideoDetailMainOnlyCalls +
                avSite.fetchVideoDetailCalls +
                avSite.searchCalls +
                coverHttpCalls.get()
            assertEquals("第二次进入不应新增 123 请求", firstTotal, secondTotal)
            assertEquals(listOf(hjUrl), hjRequested)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deep link LTX detail transient 500 failure runs only one 123 probe round shared by versions and detail`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 166_000L
            val coverHttpCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { throw HttpStatusException(500) }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = InMemoryCoverMappingDao(),
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("瞬时失败不应二次探测封面: $url")
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(
                ltxBlankSynopsisVideo(id = "snos-461", code = "SNOS-461", detailPath = "/video/snos-461")
            )

            assertEquals("", result.synopsis)
            assertTrue(result.alternateVersions.isEmpty())
            // 单候选：1 次主页面 + 1 次搜索，版本与简介共享同一轮，不出现 2 倍请求
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(1, avSite.searchCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, coverHttpCalls.get())
            assertTrue(hintDao.store.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deep link LTX detail 200 parse failure runs only one 123 probe round shared by versions and detail`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 167_000L
            val coverHttpCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { VideoDetail(null, emptyList()) }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = InMemoryCoverMappingDao(),
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("解析失败不应二次探测封面: $url")
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(
                ltxBlankSynopsisVideo(id = "snos-461", code = "SNOS-461", detailPath = "/video/snos-461")
            )

            assertEquals("", result.synopsis)
            assertTrue(result.alternateVersions.isEmpty())
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(1, avSite.searchCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, coverHttpCalls.get())
            assertTrue(hintDao.store.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `definitive miss hint skips cover probe on LTX detail`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val nowMs = 170_000L
            hintDao.upsert(
                PeerVideoHintEntity(
                    normalizedCode = "SNOS-461",
                    peerSiteId = DEFAULT_SITE_ID,
                    status = PEER_HINT_STATUS_MISS,
                    hasDetailFields = false,
                    expiresAt = nowMs + PEER_HINT_NEGATIVE_TTL_MS,
                    updatedAt = nowMs
                )
            )
            val coverHttpCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(siteId = DEFAULT_SITE_ID)
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = InMemoryCoverMappingDao(),
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("明确 miss 提示应跳过封面探测: $url")
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(ltxBlankSynopsisVideo())

            assertEquals("", result.synopsis)
            assertEquals(0, coverHttpCalls.get())
            assertEquals(0, avSite.fetchVideoDetailMainOnlyCalls + avSite.searchCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `missing hint with search partial hit upgrades via peerDetailPath once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val nowMs = 180_000L
            val requestedPaths = mutableListOf<String>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { ref ->
                    requestedPaths += ref.detailPath
                    if (ref.detailPath == "/cn/v/abc-123-uncensored-leak") {
                        VideoDetail(
                            video = Video(
                                id = "abc-123-uncensored-leak",
                                code = "ABC-123",
                                title = "ABC-123",
                                category = "",
                                synopsis = "升级补全简介",
                                infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-09-01")),
                                detailPath = ref.detailPath,
                                siteId = DEFAULT_SITE_ID
                            ),
                            relatedStatic = emptyList()
                        )
                    } else {
                        throw HttpStatusException(404)
                    }
                },
                searchHandler = { _, page ->
                    CategoryPage(
                        videos = listOf(
                            Video(
                                id = "abc-123-uncensored-leak",
                                code = "ABC-123-U",
                                title = "ABC-123",
                                category = "",
                                detailPath = "/cn/v/abc-123-uncensored-leak",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        pagination = Pagination(page, 1),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )
            val originalPersist = coordinator.onPersistProbedPeerDetail
            val persistCalls = AtomicInteger(0)
            coordinator.onPersistProbedPeerDetail = { source, detail ->
                persistCalls.incrementAndGet()
                originalPersist?.invoke(source, detail)
            }

            val result = repo.enrichCrossSite(
                ltxBlankSynopsisVideo(
                    id = "abc-123",
                    code = "ABC-123",
                    detailPath = "/video/abc-123"
                )
            )

            assertEquals("升级补全简介", result.synopsis)
            assertEquals("2024-09-01", result.infoRows.last().value)
            assertEquals(
                listOf("/cn/v/abc-123", "/cn/v/abc-123-uncensored-leak"),
                requestedPaths
            )
            assertEquals(1, requestedPaths.count { it == "/cn/v/abc-123-uncensored-leak" })
            assertEquals(1, avSite.searchCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(1, persistCalls.get())

            val hint = hintDao.get("ABC-123", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(hint!!.hasDetailFields)
            assertEquals("abc-123-uncensored-leak", hint.peerVideoId)
            assertEquals("/cn/v/abc-123-uncensored-leak", hint.peerDetailPath)
            assertEquals("升级补全简介", hint.synopsis)
            assertEquals("2024-09-01", hint.releaseDateValue)
            assertNotNull(pageCacheStore.getDetail("abc-123-uncensored-leak", DEFAULT_SITE_ID))
        } finally {
            scope.cancel()
        }
    }

    private fun ltxWithDetailVideo(coverUrl: String): Video = Video(
        id = "abc-123",
        code = "ABC-123",
        title = "ABC-123 Title",
        category = "LTX Restored",
        coverUrl = coverUrl,
        synopsis = "已有简介",
        detailPath = "/video/abc-123",
        infoRows = listOf(
            VideoInfoRow(label = "番号", value = "ABC-123"),
            VideoInfoRow(label = "发布日期", value = "2024-01-01")
        ),
        siteId = LTXJAV_SITE_ID
    )

    @Test
    fun `LTX search partial hit with card cover warms mapping and upgrades cover in one 123 round`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val coverDao = InMemoryCoverMappingDao()
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val nowMs = 190_000L
            val coverHttpCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { throw HttpStatusException(404) },
                searchHandler = { _, page ->
                    CategoryPage(
                        videos = listOf(
                            Video(
                                id = "abc-123-uncensored-leak",
                                code = "ABC-123-U",
                                title = "ABC-123",
                                category = "",
                                coverUrl = "/upload/abc-123.jpg",
                                detailPath = "/cn/v/abc-123-uncensored-leak",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        pagination = Pagination(page, 1),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = coverDao,
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("partial 卡片封面已预热映射，不应再发独立封面探测: $url")
                },
                clockMs = { nowMs }
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(
                ltxWithDetailVideo("https://ltx.example/abc-123.webp")
            )

            assertEquals("https://123av.example/upload/abc-123.jpg", result.coverUrl)
            assertEquals("https://ltx.example/abc-123.webp", result.fallbackCoverUrl)
            assertTrue(result.isCoverResolvedFromPeer)
            assertEquals("已有简介", result.synopsis)
            // 对 123 仅一轮：候选主页面 404 一次 + 搜索一次，封面不再额外探测
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(1, avSite.searchCalls)
            assertEquals(0, coverHttpCalls.get())

            val mapping = coverDao.get("ABC-123")
            assertNotNull(mapping)
            assertTrue(!mapping!!.isNegativeHit)
            assertEquals("https://123av.example/upload/abc-123.jpg", mapping.coverUrl123av)
            assertEquals("abc-123-uncensored-leak", mapping.canonicalSlug)
            val hint = hintDao.get("ABC-123", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(!hint!!.hasDetailFields)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `LTX search partial hit card cover survives upgrade to detail without cover`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val coverDao = InMemoryCoverMappingDao()
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val nowMs = 192_000L
            val coverHttpCalls = AtomicInteger(0)
            val requestedPaths = mutableListOf<String>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { ref ->
                    requestedPaths += ref.detailPath
                    if (ref.detailPath == "/cn/v/abc-123-uncensored-leak") {
                        VideoDetail(
                            video = Video(
                                id = "abc-123-uncensored-leak",
                                code = "ABC-123",
                                title = "ABC-123",
                                category = "",
                                coverUrl = "",
                                synopsis = "升级无封面简介",
                                infoRows = listOf(VideoInfoRow(label = "发布日期", value = "2024-09-02")),
                                detailPath = ref.detailPath,
                                siteId = DEFAULT_SITE_ID
                            ),
                            relatedStatic = emptyList()
                        )
                    } else {
                        throw HttpStatusException(404)
                    }
                },
                searchHandler = { _, page ->
                    CategoryPage(
                        videos = listOf(
                            Video(
                                id = "abc-123-uncensored-leak",
                                code = "ABC-123-U",
                                title = "ABC-123",
                                category = "",
                                coverUrl = "/upload/abc-123.jpg",
                                detailPath = "/cn/v/abc-123-uncensored-leak",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        pagination = Pagination(page, 1),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = coverDao,
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("升级后保留卡片封面应预热映射，不应再发独立封面探测: $url")
                },
                clockMs = { nowMs }
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(
                ltxBlankSynopsisVideo(
                    id = "abc-123",
                    code = "ABC-123",
                    detailPath = "/video/abc-123"
                ).copy(coverUrl = "https://ltx.example/abc-123.webp")
            )

            assertEquals("升级无封面简介", result.synopsis)
            assertEquals("2024-09-02", result.infoRows.last().value)
            assertEquals("https://123av.example/upload/abc-123.jpg", result.coverUrl)
            assertEquals("https://ltx.example/abc-123.webp", result.fallbackCoverUrl)
            assertTrue(result.isCoverResolvedFromPeer)
            assertEquals(
                listOf("/cn/v/abc-123", "/cn/v/abc-123-uncensored-leak"),
                requestedPaths
            )
            assertEquals(2, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(1, avSite.searchCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(0, coverHttpCalls.get())

            val mapping = coverDao.get("ABC-123")
            assertNotNull(mapping)
            assertTrue(!mapping!!.isNegativeHit)
            assertEquals("https://123av.example/upload/abc-123.jpg", mapping.coverUrl123av)
            assertEquals("abc-123-uncensored-leak", mapping.canonicalSlug)
            val hint = hintDao.get("ABC-123", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertTrue(hint!!.hasDetailFields)
            assertEquals("升级无封面简介", hint.synopsis)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `LTX search partial hit without card cover skips cover probe and keeps original cover`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = InMemoryPeerVideoHintDao()
            val coverDao = InMemoryCoverMappingDao()
            val pageCacheStore = PageCacheStore(InMemoryPageCacheDao())
            val nowMs = 191_000L
            val coverHttpCalls = AtomicInteger(0)
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                mainOnlyHandler = { throw HttpStatusException(404) },
                searchHandler = { _, page ->
                    CategoryPage(
                        videos = listOf(
                            Video(
                                id = "abc-123-uncensored-leak",
                                code = "ABC-123-U",
                                title = "ABC-123",
                                category = "",
                                coverUrl = "",
                                detailPath = "/cn/v/abc-123-uncensored-leak",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        pagination = Pagination(page, 1),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            )
            val ltxSite = FakeVideoSite(siteId = LTXJAV_SITE_ID)
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val coverResolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = coverDao,
                rateLimiter = limiter,
                httpFetcher = { url ->
                    coverHttpCalls.incrementAndGet()
                    error("partial 卡片无封面应跳过封面探测: $url")
                },
                clockMs = { nowMs }
            )
            val coordinator = PeerDetailFetchCoordinator(
                siteProvider = { registry.siteFor(it) },
                siteRegistry = registry,
                rateLimiter = limiter,
                peerVideoHintDao = hintDao,
                clockMs = { nowMs }
            )
            val versionResolver = CrossSiteVersionResolver(
                siteRegistry = registry,
                rateLimiter = limiter,
                clockMs = { nowMs },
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
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = pageCacheStore,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = coverResolver,
                versionResolver = versionResolver,
                siteRegistry = registry,
                crossSiteRateLimiter = limiter,
                peerVideoHintDao = hintDao,
                peerDetailCoordinator = coordinator,
                clockMs = { nowMs }
            )

            val result = repo.enrichCrossSite(
                ltxWithDetailVideo("https://ltx.example/abc-123.webp")
            )

            assertEquals("https://ltx.example/abc-123.webp", result.coverUrl)
            assertTrue(!result.isCoverResolvedFromPeer)
            assertEquals("已有简介", result.synopsis)
            assertEquals(1, avSite.fetchVideoDetailMainOnlyCalls)
            assertEquals(0, avSite.fetchVideoDetailCalls)
            assertEquals(1, avSite.searchCalls)
            assertEquals(0, coverHttpCalls.get())
            assertNull(coverDao.get("ABC-123"))
            assertTrue(
                result.alternateVersions.any {
                    it.siteId == DEFAULT_SITE_ID && it.videoId == "abc-123-uncensored-leak"
                }
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `creator page fetch single-flights concurrent requests for same chip`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ltxFetchCalls = AtomicInteger(0)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                pathHandler = { path, _, page ->
                    if (path == "/ja/actresses" || path == "/cn/actresses") {
                        CategoryPage(
                            videos = emptyList(),
                            entries = listOf(
                                IndexEntry(
                                    name = "Foo",
                                    path = "/ja/actresses/foo",
                                    avatarUrl = "https://img.123av.example/foo.jpg",
                                    siteId = DEFAULT_SITE_ID,
                                    japaneseName = "フー"
                                )
                            ),
                            pagination = Pagination(page, 1),
                            isIndex = true,
                            siteId = DEFAULT_SITE_ID
                        )
                    } else {
                        CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = DEFAULT_SITE_ID)
                    }
                }
            )
            val ltxSite = FakeVideoSite(
                siteId = LTXJAV_SITE_ID,
                pathHandler = { path, _, page ->
                    if (path == "/idol/foo") {
                        ltxFetchCalls.incrementAndGet()
                        started.complete(Unit)
                        release.await()
                        CategoryPage(
                            videos = emptyList(),
                            pagination = Pagination(page, 1),
                            actressProfile = ActressProfile(
                                name = "Foo",
                                japaneseName = "フー",
                                avatarUrl = "https://ltx.example/foo.jpg",
                                siteId = LTXJAV_SITE_ID
                            ),
                            siteId = LTXJAV_SITE_ID
                        )
                    } else {
                        CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = LTXJAV_SITE_ID)
                    }
                }
            )
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val mappingDao = InMemoryActressMappingDao()
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val actressResolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = limiter
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                actressResolver = actressResolver,
                crossSiteRateLimiter = limiter
            )
            fun videoWithChip(id: String): Video = Video(
                id = id,
                code = id.uppercase(),
                title = id,
                category = "",
                infoRows = listOf(
                    VideoInfoRow(
                        label = "演员",
                        value = "Foo",
                        chips = listOf(InfoChip("Foo", "/idol/foo"))
                    )
                ),
                siteId = LTXJAV_SITE_ID
            )

            val first = async(Dispatchers.Default) { repo.enrichActressAvatars(videoWithChip("aaa-001")) }
            withTimeout(3_000L) { started.await() }
            val second = async(Dispatchers.Default) { repo.enrichActressAvatars(videoWithChip("bbb-002")) }
            delay(100)
            release.complete(Unit)
            val results = listOf(first.await(), second.await())

            assertEquals(1, ltxFetchCalls.get())
            assertTrue(
                results.all { it.infoRows.single().chips.single().avatarUrl == "https://img.123av.example/foo.jpg" }
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `creator page fetch paces every actual HTTP request`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val timestamps = mutableListOf<Long>()
            val avSite = FakeVideoSite(
                siteId = DEFAULT_SITE_ID,
                pathHandler = { path, _, page ->
                    timestamps += testScheduler.currentTime
                    if (path == "/ja/actresses" || path == "/cn/actresses") {
                        CategoryPage(
                            videos = emptyList(),
                            entries = listOf(
                                IndexEntry(
                                    name = "Foo",
                                    path = "/ja/actresses/foo",
                                    avatarUrl = "https://img.123av.example/foo.jpg",
                                    siteId = DEFAULT_SITE_ID,
                                    japaneseName = "フー"
                                ),
                                IndexEntry(
                                    name = "Bar",
                                    path = "/ja/actresses/bar",
                                    avatarUrl = "https://img.123av.example/bar.jpg",
                                    siteId = DEFAULT_SITE_ID,
                                    japaneseName = "バー"
                                )
                            ),
                            pagination = Pagination(page, 1),
                            isIndex = true,
                            siteId = DEFAULT_SITE_ID
                        )
                    } else {
                        CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = DEFAULT_SITE_ID)
                    }
                }
            )
            val ltxSite = FakeVideoSite(
                siteId = LTXJAV_SITE_ID,
                pathHandler = { path, _, page ->
                    timestamps += testScheduler.currentTime
                    val profile = when (path) {
                        "/idol/foo" -> ActressProfile(
                            name = "Foo",
                            japaneseName = "フー",
                            avatarUrl = "https://ltx.example/foo.jpg",
                            siteId = LTXJAV_SITE_ID
                        )
                        "/idol/bar" -> ActressProfile(
                            name = "Bar",
                            japaneseName = "バー",
                            avatarUrl = "https://ltx.example/bar.jpg",
                            siteId = LTXJAV_SITE_ID
                        )
                        else -> null
                    }
                    CategoryPage(
                        videos = emptyList(),
                        pagination = Pagination(page, 1),
                        actressProfile = profile,
                        siteId = LTXJAV_SITE_ID
                    )
                }
            )
            val registry = testRegistry(localePath123 = "/cn", avSite = avSite, ltxSite = ltxSite)
            val mappingDao = InMemoryActressMappingDao()
            val limiter = CrossSiteRateLimiter(
                maxConcurrency = 2,
                minIntervalMs = 350L,
                clockMs = { testScheduler.currentTime },
                scope = scope
            )
            val actressResolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = limiter
            )
            val repo = DetailRepository(
                siteProvider = { registry.siteFor(it) },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                actressResolver = actressResolver,
                crossSiteRateLimiter = limiter
            )
            val video = Video(
                id = "pace-001",
                code = "PACE-001",
                title = "pace-001",
                category = "",
                infoRows = listOf(
                    VideoInfoRow(
                        label = "演员",
                        value = "Foo, Bar",
                        chips = listOf(
                            InfoChip("Foo", "/idol/foo"),
                            InfoChip("Bar", "/idol/bar")
                        )
                    )
                ),
                siteId = LTXJAV_SITE_ID
            )

            val result = repo.enrichActressAvatars(video)

            val avatars = result.infoRows.single().chips.map { it.avatarUrl }
            assertEquals(
                listOf("https://img.123av.example/foo.jpg", "https://img.123av.example/bar.jpg"),
                avatars
            )
            assertTrue("应发起多次实际 HTTP 请求: $timestamps", timestamps.size >= 2)
            timestamps.zipWithNext().forEach { (previous, next) ->
                assertTrue("相邻实际请求间隔应 >= 350ms: $timestamps", next - previous >= 350L)
            }
        } finally {
            scope.cancel()
        }
    }
}
