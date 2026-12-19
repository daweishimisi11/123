package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.net.ErrorReporter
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    private class FakeVideoSite(
        override val siteId: String,
        private val detailHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) },
        private val pathHandler: suspend (String, String, Int) -> CategoryPage = { _, _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = siteId)
        },
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = siteId)
        }
    ) : VideoSite {
        override val configVersion: String = "$siteId@1"
        override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            throw NotImplementedError()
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
            assertEquals(listOf("番号", "发布日期"), result.infoRows.map { it.label })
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
            assertEquals(listOf("番号", "发布日期"), result.infoRows.map { it.label })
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
}
