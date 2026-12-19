package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.FilterSearchField
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分类/栏目列表职责拆分后的行为测试：
 * 首屏成功落盘、翻页不覆盖缓存、失败保留旧内容、筛选页不落盘、冷启动水合。
 */
class CategoryRepositoryTest {

    private class FakePageCacheDao : PageCacheDao {
        val entries = mutableMapOf<String, PageCacheEntity>()
        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun getAllForHydration(): List<PageCacheEntity> =
            entries.values.filterNot { it.cacheKey.startsWith(PageCacheStore.DET_KEY_PREFIX) }
        override suspend fun detailKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun allKeysBeyond(keep: Int): List<String> =
            entries.values
                .sortedByDescending { it.cachedAt }
                .drop(keep)
                .map { it.cacheKey }
        override suspend fun deleteByKeysChunk(cacheKeys: List<String>) {
            cacheKeys.forEach { entries.remove(it) }
        }
        override suspend fun totalBytes(): Long =
            entries.values.sumOf { it.payloadJson.length.toLong() }
        override suspend fun stats(): List<PageCacheStatRow> =
            entries.values.map { PageCacheStatRow(it.cacheKey, it.payloadJson.length.toLong()) }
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

    private class FakeSite(
        var categoryPage: CategoryPage = CategoryPage(emptyList()),
        var channelPage: CategoryPage = CategoryPage(emptyList()),
        var channelPageProvider: (suspend (path: String, page: Int, params: Map<String, String>) -> CategoryPage)? = null
    ) : VideoSite {
        var failCategory = false

        override suspend fun fetchHomeFeed(): HomeFeed = throw RuntimeException("no feed in test")

        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage {
            if (failCategory) throw IOException("boom")
            return categoryPage
        }

        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = channelPageProvider?.invoke(path, page, params) ?: channelPage

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
            throw NotImplementedError()

        override suspend fun search(keyword: String, page: Int): CategoryPage =
            throw NotImplementedError()

        override suspend fun parseRelatedFromRenderedHtml(
            html: String,
            baseUrlHint: String
        ): List<Video> = throw NotImplementedError()
    }

    private val dao = FakePageCacheDao()
    private val store = PageCacheStore(dao)
    private val site = FakeSite()
    private val repository = CategoryRepository(
        dataSource = site,
        scope = CoroutineScope(Dispatchers.Unconfined),
        errorReporter = ErrorReporter(),
        pageCacheStore = store
    )

    @Test
    fun loadCategoryPage_firstPagePersistsButPagingDoesNotOverwriteCache() = runBlocking {
        site.categoryPage = CategoryPage(
            videos = listOf(Video(id = "v1", title = "第一页", category = "热门"))
        )
        repository.loadCategoryPage("热门", page = 1).join()

        val first = repository.categoryPages.value.getValue("热门")
        assertEquals(listOf("v1"), first.videos.map { it.id })
        assertEquals(1, first.page)
        assertFalse(first.isLoading)
        val cached = store.getList(PageCacheStore.categoryKey("热门"))
        assertNotNull("第一页应落盘", cached)
        assertEquals(listOf("v1"), cached!!.first.page.videos.map { it.id })

        site.categoryPage = CategoryPage(
            videos = listOf(Video(id = "v2", title = "第二页", category = "热门"))
        )
        repository.loadCategoryPage("热门", page = 2).join()

        val second = repository.categoryPages.value.getValue("热门")
        assertEquals(listOf("v2"), second.videos.map { it.id })
        assertEquals(2, second.page)
        assertEquals(
            "翻页结果不应覆盖冷启动缓存",
            listOf("v1"),
            store.getList(PageCacheStore.categoryKey("热门"))!!.first.page.videos.map { it.id }
        )
    }

    @Test
    fun loadCategoryPage_failureKeepsExistingVideosAndExposesError() = runBlocking {
        site.categoryPage = CategoryPage(
            videos = listOf(Video(id = "v1", title = "已有内容", category = "热门"))
        )
        repository.loadCategoryPage("热门", page = 1).join()

        site.failCategory = true
        repository.loadCategoryPage("热门", page = 2).join()

        val failed = repository.categoryPages.value.getValue("热门")
        assertEquals("失败不清空已有列表", listOf("v1"), failed.videos.map { it.id })
        assertNotNull(failed.error)
        assertFalse(failed.isLoading)
    }

    @Test
    fun loadChannelPage_onlyCachesUnfilteredFirstPage() = runBlocking {
        site.channelPage = CategoryPage(
            videos = listOf(Video(id = "c1", title = "栏目", category = "热门"))
        )

        repository.loadChannelPage(
            path = "/cn/hot",
            label = "热门",
            page = 1,
            queryParams = mapOf("type" to "censored")
        ).join()
        assertFalse(
            "筛选结果不应落盘",
            dao.entries.containsKey(PageCacheStore.channelKey("/cn/hot"))
        )

        repository.loadChannelPage("/cn/hot", "热门", page = 1).join()
        val cached = store.getList(PageCacheStore.channelKey("/cn/hot"))
        assertNotNull("无筛选第一页应落盘", cached)
        assertEquals(listOf("c1"), cached!!.first.page.videos.map { it.id })
    }

    @Test
    fun hydrate_restoresCategoryAndChannelFirstPages() = runBlocking {
        store.putList(
            PageCacheStore.categoryKey("热门"),
            label = null,
            page = CategoryPage(
                videos = listOf(Video(id = "v1", title = "分类缓存", category = "热门"))
            )
        )
        store.putList(
            PageCacheStore.channelKey("/cn/hot"),
            label = "热门",
            page = CategoryPage(
                videos = listOf(Video(id = "c1", title = "栏目缓存", category = "热门"))
            )
        )

        repository.hydrate(store.getForHydration())

        val category = repository.categoryPages.value.getValue("热门")
        val channel = repository.channelPages.value.getValue("/cn/hot")
        assertEquals(listOf("v1"), category.videos.map { it.id })
        assertEquals(listOf("c1"), channel.videos.map { it.id })
        assertEquals(1, category.page)
        assertEquals(1, channel.page)
        assertTrue("应标记缓存时间用于过期刷新", category.diskCachedAt > 0L)
        assertTrue(channel.diskCachedAt > 0L)
    }

    @Test
    fun loadChannelPage_emptyLastPageFallsBackToLastNonEmptyPage() = runBlocking {
        site.channelPageProvider = { _, page, _ ->
            when {
                page <= 4 -> CategoryPage(
                    videos = listOf(Video(id = "v-$page", title = "第${page}页", category = "演员")),
                    pagination = Pagination(currentPage = page, totalPages = 5)
                )
                else -> CategoryPage(
                    videos = emptyList(),
                    pagination = Pagination(currentPage = 5, totalPages = 5)
                )
            }
        }

        repository.loadChannelPage("/cn/actresses/aiko", "Aiko", page = 5).join()

        val state = repository.channelPages.value.getValue("/cn/actresses/aiko")
        assertEquals(listOf("v-4"), state.videos.map { it.id })
        assertEquals(4, state.page)
        assertEquals(4, state.pagination?.currentPage)
        assertEquals(4, state.pagination?.totalPages)
    }

    @Test
    fun loadChannelPage_404OrCappedFarLastPageBinaryFindsLastNonEmptyPage() = runBlocking {
        site.channelPageProvider = { _, page, _ ->
            when {
                page <= 6 -> CategoryPage(
                    videos = listOf(Video(id = "g-$page", title = "第${page}页", category = "标签")),
                    pagination = Pagination(currentPage = page, totalPages = 10)
                )
                page == 10 -> throw HttpStatusException(404)
                else -> CategoryPage(videos = emptyList())
            }
        }

        repository.loadChannelPage("/cn/genres/11", "标签", page = 10).join()

        val state = repository.channelPages.value.getValue("/cn/genres/11")
        assertEquals(listOf("g-6"), state.videos.map { it.id })
        assertEquals(6, state.page)
        assertEquals(6, state.pagination?.totalPages)
    }

    @Test
    fun loadChannelPage_newPageCancelsStaleInFlightRefresh() = runBlocking {
        val gatePage1 = CompletableDeferred<Unit>()
        site.channelPageProvider = { _, page, _ ->
            if (page == 1) gatePage1.await()
            CategoryPage(
                videos = listOf(Video(id = "p-$page", title = "第${page}页", category = "标签")),
                pagination = Pagination(currentPage = page, totalPages = 5)
            )
        }

        val staleJob = repository.loadChannelPage("/cn/genres/11", "标签", page = 1)
        val lastPageJob = repository.loadChannelPage("/cn/genres/11", "标签", page = 5)
        lastPageJob.join()
        assertTrue(staleJob.isCancelled)

        val state = repository.channelPages.value.getValue("/cn/genres/11")
        assertEquals(listOf("p-5"), state.videos.map { it.id })
        assertEquals(5, state.page)
    }

    @Test
    fun loadChannelPage_exactActressQueryStripsPrefixScansAllPagesAndClearsStaleCountText() = runBlocking {
        val observedQueries = mutableListOf<Pair<Int, String?>>()
        site.channelPageProvider = { _, page, params ->
            observedQueries += page to params["q"]
            when {
                params["q"] == null -> CategoryPage(
                    videos = emptyList(),
                    entries = listOf(IndexEntry(name = "全部演员", path = "/cn/actresses/all")),
                    isIndex = true,
                    totalCount = 36558,
                    totalCountText = "36,558位女演员",
                    searchField = FilterSearchField(key = "q", hint = "搜索 女演员…")
                )
                params["q"] == "葵" && page == 1 -> CategoryPage(
                    videos = emptyList(),
                    entries = listOf(
                        IndexEntry(name = "葵司", path = "/cn/actresses/aoi-tsukasa"),
                        IndexEntry(name = "葵伊吹", path = "/cn/actresses/aoi-ibuki")
                    ),
                    pagination = Pagination(currentPage = 1, totalPages = 3),
                    totalCount = 58,
                    totalCountText = "58位女演员",
                    isIndex = true,
                    searchField = FilterSearchField(key = "q", hint = "搜索 女演员…")
                )
                params["q"] == "葵" && page == 2 -> CategoryPage(
                    videos = emptyList(),
                    entries = listOf(
                        IndexEntry(name = "葵", path = "/cn/actresses/aoi"),
                        IndexEntry(name = "水野葵", path = "/cn/actresses/mizuno-aoi")
                    ),
                    pagination = Pagination(currentPage = 2, totalPages = 3),
                    isIndex = true
                )
                else -> CategoryPage(
                    videos = emptyList(),
                    entries = listOf(
                        IndexEntry(name = "枢木葵", path = "/cn/actresses/kururugi-aoi")
                    ),
                    pagination = Pagination(currentPage = 3, totalPages = 3),
                    isIndex = true
                )
            }
        }

        // 先加载初始演员列表（携带 "36,558位女演员" 与 searchField）
        repository.loadChannelPage("/cn/actresses", "女演员", page = 1).join()
        // 提交精准匹配 "=葵"
        repository.loadChannelPage(
            path = "/cn/actresses",
            label = "女演员",
            page = 1,
            queryParams = mapOf("q" to "=葵")
        ).join()

        val exactState = repository.channelPages.value.getValue("/cn/actresses")
        assertEquals(listOf("葵"), exactState.entries.map { it.name })
        assertEquals(listOf("/cn/actresses/aoi"), exactState.entries.map { it.path })
        assertEquals(1, exactState.totalCount)
        assertEquals(null, exactState.totalCountText)
        assertEquals(null, exactState.pagination)
        assertEquals(1, exactState.page)
        assertTrue(observedQueries.drop(1).all { it.second == "葵" })
    }

    @Test
    fun loadChannelPage_exactActressQueryWithZeroMatchesReturnsEmptyAndZeroCount() = runBlocking {
        site.channelPageProvider = { _, _, _ ->
            CategoryPage(
                videos = emptyList(),
                entries = listOf(IndexEntry(name = "葵司", path = "/cn/actresses/aoi-tsukasa")),
                pagination = Pagination(currentPage = 1, totalPages = 1),
                totalCount = 1,
                totalCountText = "1位女演员",
                isIndex = true,
                searchField = FilterSearchField(key = "q", hint = "搜索 女演员…")
            )
        }

        repository.loadChannelPage(
            path = "/cn/actresses",
            label = "女演员",
            page = 1,
            queryParams = mapOf("q" to "=葵")
        ).join()

        val state = repository.channelPages.value.getValue("/cn/actresses")
        assertTrue(state.entries.isEmpty())
        assertEquals(0, state.totalCount)
        assertEquals(null, state.totalCountText)
        assertEquals(null, state.pagination)
    }

    private class FakeCoverMappingDao : CoverMappingDao {
        val store = linkedMapOf<String, CoverMappingEntity>()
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

    private fun createCrossSiteResolver(
        scope: CoroutineScope,
        httpBodyProvider: (String) -> HttpResponse
    ): CrossSiteCoverResolver {
        val registry = SiteRegistry(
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
                            baseUrl = "https://ltxjav.example",
                            localePath = "",
                            videoPathSegment = "video",
                            parserKind = "ltxjav"
                        )
                    )
                )
            }
        )
        return CrossSiteCoverResolver(
            siteRegistry = registry,
            coverMappingDao = FakeCoverMappingDao(),
            rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
            httpFetcher = httpBodyProvider
        )
    }

    @Test
    fun loadChannelPage_withQueryParamsEnrichesLtxCoversWithoutPersistingCache() = runBlocking {
        val rateScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val resolver = createCrossSiteResolver(rateScope) { url ->
                if (url.contains("abc-123")) {
                    HttpResponse(
                        code = 200,
                        body = """
                            <html>
                              <head><meta property="og:image" content="https://img.123.example/abc-123.jpg" /></head>
                              <body><h1>ABC-123</h1></body>
                            </html>
                        """.trimIndent(),
                        headers = emptyMap()
                    )
                } else {
                    HttpResponse(code = 404, body = "", headers = emptyMap())
                }
            }
            val ltxSite = FakeSite(
                channelPage = CategoryPage(
                    videos = listOf(
                        Video(
                            id = "abc-123",
                            code = "ABC-123",
                            title = "ABC-123",
                            category = "某演员",
                            coverUrl = "https://ltx.example/abc.jpg",
                            siteId = LTXJAV_SITE_ID
                        )
                    ),
                    siteId = LTXJAV_SITE_ID
                )
            )
            val ltxRepo = CategoryRepository(
                siteProvider = { ltxSite },
                scope = CoroutineScope(Dispatchers.Unconfined),
                errorReporter = ErrorReporter(),
                pageCacheStore = store,
                coverResolver = resolver,
                initialSiteId = LTXJAV_SITE_ID
            )

            ltxRepo.loadChannelPage(
                path = "/actress/1",
                label = "某演员",
                page = 1,
                queryParams = mapOf("sort" to "popular")
            ).join()

            val state = ltxRepo.channelPages.value.getValue("/actress/1")
            assertEquals("https://img.123.example/abc-123.jpg", state.videos.single().coverUrl)
            assertEquals("https://ltx.example/abc.jpg", state.videos.single().fallbackCoverUrl)
            assertTrue(state.videos.single().isCoverResolvedFromPeer)
            assertFalse(dao.entries.containsKey(PageCacheStore.channelKey("/actress/1", LTXJAV_SITE_ID)))
        } finally {
            rateScope.cancel()
        }
    }

    @Test
    fun ensureChannelLoaded_hydratesCachedLtxPageAndEnrichesUnresolvedCovers() = runBlocking {
        val rateScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            store.putList(
                PageCacheStore.channelKey("/cn/hot", LTXJAV_SITE_ID),
                label = "热门",
                page = CategoryPage(
                    videos = listOf(
                        Video(
                            id = "xyz-999",
                            code = "XYZ-999",
                            title = "XYZ-999",
                            category = "热门",
                            coverUrl = "https://ltx.example/xyz.jpg",
                            siteId = LTXJAV_SITE_ID
                        )
                    ),
                    siteId = LTXJAV_SITE_ID
                )
            )
            val resolver = createCrossSiteResolver(rateScope) { url ->
                if (url.contains("xyz-999")) {
                    HttpResponse(
                        code = 200,
                        body = """
                            <html>
                              <head><meta property="og:image" content="https://img.123.example/xyz-999.jpg" /></head>
                              <body><h1>XYZ-999</h1></body>
                            </html>
                        """.trimIndent(),
                        headers = emptyMap()
                    )
                } else {
                    HttpResponse(code = 404, body = "", headers = emptyMap())
                }
            }
            val ltxRepo = CategoryRepository(
                siteProvider = { site },
                scope = CoroutineScope(Dispatchers.Unconfined),
                errorReporter = ErrorReporter(),
                pageCacheStore = store,
                coverResolver = resolver,
                initialSiteId = LTXJAV_SITE_ID
            )

            ltxRepo.hydrate(store.getForHydration())
            ltxRepo.ensureChannelLoaded("/cn/hot", "热门")

            val state = ltxRepo.channelPages.value.getValue("/cn/hot")
            assertEquals("https://img.123.example/xyz-999.jpg", state.videos.single().coverUrl)
            assertTrue(state.videos.single().isCoverResolvedFromPeer)
            val cached = store.getList(PageCacheStore.channelKey("/cn/hot", LTXJAV_SITE_ID))
            assertEquals("https://img.123.example/xyz-999.jpg", cached!!.first.page.videos.single().coverUrl)
        } finally {
            rateScope.cancel()
        }
    }

    @Test
    fun refreshChannelOnEntry_forcesReloadEvenWhenCacheExists_andEmptyStateTriggersEnsureLoad() = runBlocking {
        var fetchCalls = 0
        val ltxSite = FakeSite(
            channelPageProvider = { _, page, _ ->
                fetchCalls += 1
                CategoryPage(
                    videos = listOf(
                        Video(
                            id = "fresh-$fetchCalls",
                            title = "Fresh $fetchCalls",
                            category = "最新",
                            siteId = LTXJAV_SITE_ID
                        )
                    ),
                    pagination = Pagination(currentPage = page, totalPages = 1),
                    siteId = LTXJAV_SITE_ID
                )
            }
        )
        val ltxRepo = CategoryRepository(
            siteProvider = { ltxSite },
            scope = CoroutineScope(Dispatchers.Unconfined),
            errorReporter = ErrorReporter(),
            pageCacheStore = store,
            initialSiteId = LTXJAV_SITE_ID
        )

        // Pre-populate empty disk cache state -> ensureChannelLoaded should still fetch once
        store.putList(
            PageCacheStore.channelKey("/videos?sort=latest", LTXJAV_SITE_ID),
            label = "最新",
            page = CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
        )
        ltxRepo.hydrate(store.getForHydration())
        ltxRepo.ensureChannelLoaded("/videos?sort=latest", "最新")
        assertEquals(1, fetchCalls)
        assertEquals(
            "fresh-1",
            ltxRepo.channelPages.value.getValue("/videos?sort=latest").videos.single().id
        )

        // Entering Home "查看全部" calls refreshChannelOnEntry -> fetches fresh page 1 again
        ltxRepo.refreshChannelOnEntry("/videos?sort=latest", "最新", LTXJAV_SITE_ID).join()
        assertEquals(2, fetchCalls)
        assertEquals(
            "fresh-2",
            ltxRepo.channelPages.value.getValue("/videos?sort=latest").videos.single().id
        )
    }

    @Test
    fun ltxIdolsPage_autoReplacesLtxAvatarsWith123AndEvictsCacheThenReusesLocallyWithoutNetwork() = runBlocking {
        val rateScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val mappingStore = linkedMapOf<String, ActressMappingEntity>()
            val mappingDao = object : ActressMappingDao {
                override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? =
                    mappingStore[matchKey]
                override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? =
                    mappingStore.values.firstOrNull {
                        it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank()
                    }
                override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? =
                    mappingStore.values.firstOrNull {
                        it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank()
                    }
                override suspend fun findBySitePath(path: String): ActressMappingEntity? =
                    mappingStore.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
                override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> =
                    mappingStore.values.filter { it.site123avPath == path || it.siteLtxPath == path }
                override fun observeAll() = kotlinx.coroutines.flow.flowOf(mappingStore.values.toList())
                override suspend fun getAll(): List<ActressMappingEntity> = mappingStore.values.toList()
                override suspend fun getManualBindings(): List<ActressMappingEntity> =
                    mappingStore.values.filter { it.isManualBinding }
                override suspend fun upsert(entity: ActressMappingEntity) {
                    mappingStore[entity.matchKey] = entity
                }
                override suspend fun upsertAll(entities: List<ActressMappingEntity>) {
                    entities.forEach { mappingStore[it.matchKey] = it }
                }
                override suspend fun deleteByMatchKey(matchKey: String) {
                    mappingStore.remove(matchKey)
                }
                override suspend fun clear() { mappingStore.clear() }
            }
            val evictedUrls = mutableListOf<String>()
            var networkLookups = 0
            val ltxSite = FakeSite(
                channelPageProvider = { path, _, _ ->
                    when (path) {
                        "/idols" -> CategoryPage(
                            videos = emptyList(),
                            entries = listOf(
                                IndexEntry(
                                    name = "Yua Mikami",
                                    path = "/idol/yua-mikami",
                                    avatarUrl = "https://ltx.example/avatars/yua-mikami.webp",
                                    siteId = LTXJAV_SITE_ID
                                )
                            ),
                            isIndex = true,
                            siteId = LTXJAV_SITE_ID
                        )
                        "/idol/yua-mikami" -> {
                            networkLookups += 1
                            CategoryPage(
                                videos = emptyList(),
                                actressProfile = ActressProfile(
                                    name = "Yua Mikami",
                                    japaneseName = "三上悠亜",
                                    avatarUrl = "https://ltx.example/avatars/yua-mikami.webp",
                                    siteId = LTXJAV_SITE_ID
                                ),
                                siteId = LTXJAV_SITE_ID
                            )
                        }
                        else -> CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                    }
                }
            )
            val avSite = FakeSite(
                channelPageProvider = { path, _, params ->
                    networkLookups += 1
                    when {
                        path == "/ja/actresses" && params["q"] == "三上悠亜" -> CategoryPage(
                            videos = emptyList(),
                            entries = listOf(
                                IndexEntry(
                                    name = "三上悠亜",
                                    path = "/ja/actresses/yua-mikami",
                                    avatarUrl = "https://cdn.123av.example/yua.jpg",
                                    siteId = DEFAULT_SITE_ID
                                )
                            ),
                            isIndex = true,
                            siteId = DEFAULT_SITE_ID
                        )
                        else -> CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                    }
                }
            )
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(
                                id = DEFAULT_SITE_ID,
                                displayName = "123",
                                baseUrl = "https://123av.example",
                                localePath = "/cn",
                                videoPathSegment = "v",
                                parserKind = "jsoup"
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
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = rateScope),
                onEvictLtxAvatar = { evictedUrls += it }
            )
            val repo = CategoryRepository(
                siteProvider = { registry.siteFor(it) },
                scope = CoroutineScope(Dispatchers.Unconfined),
                errorReporter = ErrorReporter(),
                pageCacheStore = store,
                initialSiteId = LTXJAV_SITE_ID,
                actressResolver = resolver,
                onEvictLtxAvatar = { evictedUrls += it }
            )

            // 1. First load fetches /idol/<slug> + 123av -> replaces LTX avatar, updates cache & evicts LTX
            repo.loadChannelPage("/idols", "全部女优", page = 1, siteId = LTXJAV_SITE_ID).join()
            val firstEntry = repo.channelPages.value.getValue("/idols").entries.single()
            assertEquals("https://cdn.123av.example/yua.jpg", firstEntry.avatarUrl)
            assertEquals(
                "https://cdn.123av.example/yua.jpg",
                store.getList(PageCacheStore.channelKey("/idols", LTXJAV_SITE_ID))!!
                    .first.page.entries.single().avatarUrl
            )
            assertTrue("https://ltx.example/avatars/yua-mikami.webp" in evictedUrls)
            val lookupsAfterFirst = networkLookups
            assertTrue(lookupsAfterFirst >= 2)

            // 2. Subsequent reload applies cached 123av avatar before publishing with zero extra idol/123av requests
            evictedUrls.clear()
            repo.loadChannelPage("/idols", "全部女优", page = 1, siteId = LTXJAV_SITE_ID).join()
            assertEquals(lookupsAfterFirst, networkLookups)
            assertEquals(
                "https://cdn.123av.example/yua.jpg",
                repo.channelPages.value.getValue("/idols").entries.single().avatarUrl
            )
            assertTrue("https://ltx.example/avatars/yua-mikami.webp" in evictedUrls)
        } finally {
            rateScope.cancel()
        }
    }

    @Test
    fun upgradeChannelActressJapaneseName_updates123ProfileAndPage1Cache() = runBlocking {
        val avSite = FakeSite(
            channelPageProvider = { path, _, _ ->
                CategoryPage(
                    videos = emptyList(),
                    actressProfile = ActressProfile(
                        name = "Manami Ohtsuki",
                        japaneseName = "",
                        avatarUrl = "https://cdn.123av.example/manami.jpg",
                        siteId = DEFAULT_SITE_ID
                    ),
                    siteId = DEFAULT_SITE_ID
                )
            }
        )
        val repo = CategoryRepository(
            siteProvider = { avSite },
            scope = CoroutineScope(Dispatchers.Unconfined),
            errorReporter = ErrorReporter(),
            pageCacheStore = store,
            initialSiteId = DEFAULT_SITE_ID
        )

        repo.loadChannelPage("/cn/actresses/manami-ohtsuki", "Manami Ohtsuki", page = 1, siteId = DEFAULT_SITE_ID).join()
        assertEquals("", repo.channelPages.value.getValue("/cn/actresses/manami-ohtsuki").actressProfile?.japaneseName)

        repo.upgradeChannelActressJapaneseName(DEFAULT_SITE_ID, "/cn/actresses/manami-ohtsuki", "大槻愛美")
        assertEquals("大槻愛美", repo.channelPages.value.getValue("/cn/actresses/manami-ohtsuki").actressProfile?.japaneseName)
        assertEquals(
            "大槻愛美",
            store.getList(PageCacheStore.channelKey("/cn/actresses/manami-ohtsuki", DEFAULT_SITE_ID))!!
                .first.page.actressProfile?.japaneseName
        )
    }

    @Test
    fun loadLtxIdolsIndex_enrichesMissingVideosAndViewsFromIdolCacheOrDetail() = runBlocking {
        var idolDetailFetches = 0
        val ltxSite = FakeSite(
            channelPageProvider = { path, _, _ ->
                when (path) {
                    "/idols" -> CategoryPage(
                        videos = emptyList(),
                        entries = listOf(
                            IndexEntry(
                                name = "Yua Mikami",
                                path = "/idol/yua-mikami",
                                avatarUrl = "https://ltx.example/avatars/yua-mikami.webp",
                                siteId = LTXJAV_SITE_ID
                            )
                        ),
                        isIndex = true,
                        siteId = LTXJAV_SITE_ID
                    )
                    "/idol/yua-mikami" -> {
                        idolDetailFetches++
                        CategoryPage(
                            videos = emptyList(),
                            actressProfile = ActressProfile(
                                name = "Yua Mikami",
                                japaneseName = "三上悠亜",
                                videos = "128",
                                views = "45.6K",
                                avatarUrl = "https://ltx.example/avatars/yua-mikami.webp",
                                siteId = LTXJAV_SITE_ID
                            ),
                            siteId = LTXJAV_SITE_ID
                        )
                    }
                    else -> CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
                }
            }
        )
        val repo = CategoryRepository(
            siteProvider = { ltxSite },
            scope = CoroutineScope(Dispatchers.Unconfined),
            errorReporter = ErrorReporter(),
            pageCacheStore = store,
            initialSiteId = LTXJAV_SITE_ID
        )

        repo.loadChannelPage("/idols", "Idols", page = 1, siteId = LTXJAV_SITE_ID).join()
        val firstEntry = repo.channelPages.value.getValue("/idols").entries.single()
        assertEquals("128", firstEntry.videos)
        assertEquals("45.6K", firstEntry.views)
        assertEquals("三上悠亜", firstEntry.japaneseName)
        assertEquals(1, idolDetailFetches)

        // 再次加载 /idols 时直接复用本地已缓存的演员详情统计，不再重复请求 /idol/<slug>
        repo.loadChannelPage("/idols", "Idols", page = 1, siteId = LTXJAV_SITE_ID).join()
        val reloadedEntry = repo.channelPages.value.getValue("/idols").entries.single()
        assertEquals("128", reloadedEntry.videos)
        assertEquals("45.6K", reloadedEntry.views)
        assertEquals(1, idolDetailFetches)
    }
}
