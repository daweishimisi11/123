package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.NavChannel
import com.av123.video.data.model.NavChannelGroup
import com.av123.video.data.model.Video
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedRepositoryTopIdolAvatarTest {

    private class FakePageCacheDao : PageCacheDao {
        val entries = mutableMapOf<String, PageCacheEntity>()
        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun getAllForHydration(): List<PageCacheEntity> = entries.values.toList()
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
        override suspend fun clear() { entries.clear() }
    }

    @Test
    fun `ltx Top Idols replaces LTX avatar with 123av once, evicts LTX cache, and skips future cloud fetches`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cacheStore = PageCacheStore(FakePageCacheDao())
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
            var idolDetailFetches = 0
            var avActressLookups = 0

            val ltxSite = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = HomeFeed(
                    categories = listOf("全部"),
                    featured = emptyList(),
                    hot = emptyList(),
                    latest = emptyList(),
                    byCategory = emptyMap(),
                    navGroups = listOf(
                        NavChannelGroup(
                            title = "Top Idols",
                            channels = listOf(
                                NavChannel(
                                    name = "Yua Mikami",
                                    path = "/idol/yua-mikami",
                                    avatarUrl = "https://ltx.example/avatars/yua-mikami.webp"
                                )
                            )
                        )
                    ),
                    siteId = LTXJAV_SITE_ID
                )
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
                    throw NotImplementedError()
                override suspend fun fetchByPath(
                    path: String,
                    label: String,
                    page: Int,
                    params: Map<String, String>
                ): CategoryPage {
                    idolDetailFetches += 1
                    return CategoryPage(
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
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
                    emptyList()
            }

            val avSite = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
                    throw NotImplementedError()
                override suspend fun fetchByPath(
                    path: String,
                    label: String,
                    page: Int,
                    params: Map<String, String>
                ): CategoryPage {
                    avActressLookups += 1
                    return CategoryPage(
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
                }
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
                    emptyList()
            }

            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(
                                id = DEFAULT_SITE_ID,
                                baseUrl = "https://123av.example",
                                localePath = "/cn",
                                parserKind = "jsoup"
                            ),
                            JsoupSiteConfig(
                                id = LTXJAV_SITE_ID,
                                baseUrl = "https://ltx.example",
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
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                onEvictLtxAvatar = { evictedUrls += it }
            )
            val feedRepo = FeedRepository(
                siteProvider = { registry.siteFor(it) },
                scope = scope,
                errorReporter = ErrorReporter(),
                pageCacheStore = cacheStore,
                initialSiteId = LTXJAV_SITE_ID,
                actressResolver = resolver,
                onEvictLtxAvatar = { evictedUrls += it }
            )

            // 1. First refresh fetches idol + 123av -> replaces LTX avatar, evicts LTX cache, persists feed
            feedRepo.refresh(force = true, siteId = LTXJAV_SITE_ID)?.join()
            val topIdol = feedRepo.feed.value!!.navGroups.single().channels.single()
            assertEquals("https://cdn.123av.example/yua.jpg", topIdol.avatarUrl)
            assertTrue("https://ltx.example/avatars/yua-mikami.webp" in evictedUrls)
            assertEquals(1, idolDetailFetches)
            assertEquals(1, avActressLookups)

            // 2. Subsequent home refresh with LTX HTML still returning old LTX avatar replaces it locally with 0 idol/123av network calls
            evictedUrls.clear()
            feedRepo.refresh(force = true, siteId = LTXJAV_SITE_ID)?.join()
            val secondTopIdol = feedRepo.feed.value!!.navGroups.single().channels.single()
            assertEquals("https://cdn.123av.example/yua.jpg", secondTopIdol.avatarUrl)
            assertEquals(1, idolDetailFetches)
            assertEquals(1, avActressLookups)
            assertTrue("https://ltx.example/avatars/yua-mikami.webp" in evictedUrls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ltx Top Idols without Japanese name still resolves 123av avatar via English match`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cacheStore = PageCacheStore(FakePageCacheDao())
            val mappingStore = linkedMapOf<String, ActressMappingEntity>()
            val mappingDao = object : ActressMappingDao {
                override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = mappingStore[matchKey]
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

            val ltxSite = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = HomeFeed(
                    categories = listOf("全部"),
                    featured = emptyList(),
                    hot = emptyList(),
                    latest = emptyList(),
                    byCategory = emptyMap(),
                    navGroups = listOf(
                        NavChannelGroup(
                            title = "Top Idols",
                            channels = listOf(
                                NavChannel(
                                    name = "Aika",
                                    path = "/idol/aika",
                                    avatarUrl = "https://ltx.example/avatars/aika.webp"
                                )
                            )
                        )
                    ),
                    siteId = LTXJAV_SITE_ID
                )
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage =
                    CategoryPage(
                        videos = emptyList(),
                        actressProfile = ActressProfile(
                            name = "Aika",
                            japaneseName = "",
                            avatarUrl = "https://ltx.example/avatars/aika.webp",
                            siteId = LTXJAV_SITE_ID
                        ),
                        siteId = LTXJAV_SITE_ID
                    )
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
            }

            val avSite = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage =
                    CategoryPage(
                        videos = emptyList(),
                        entries = listOf(
                            IndexEntry(
                                name = "Aika",
                                path = "/cn/actresses/aika",
                                avatarUrl = "https://cdn.123av.example/aika.jpg",
                                siteId = DEFAULT_SITE_ID
                            )
                        ),
                        isIndex = true,
                        siteId = DEFAULT_SITE_ID
                    )
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
            }

            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example", localePath = "/cn"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltx.example", parserKind = "ltxjav")
                        )
                    )
                },
                customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                onEvictLtxAvatar = { evictedUrls += it }
            )
            val feedRepo = FeedRepository(
                siteProvider = { registry.siteFor(it) },
                scope = scope,
                errorReporter = ErrorReporter(),
                pageCacheStore = cacheStore,
                initialSiteId = LTXJAV_SITE_ID,
                actressResolver = resolver,
                onEvictLtxAvatar = { evictedUrls += it }
            )

            feedRepo.refresh(force = true, siteId = LTXJAV_SITE_ID)?.join()
            val topIdol = feedRepo.feed.value!!.navGroups.single().channels.single()
            assertEquals("https://cdn.123av.example/aika.jpg", topIdol.avatarUrl)
            assertTrue("https://ltx.example/avatars/aika.webp" in evictedUrls)
            assertEquals("en:aika", mappingStore.keys.single())
        } finally {
            scope.cancel()
        }
    }
}
