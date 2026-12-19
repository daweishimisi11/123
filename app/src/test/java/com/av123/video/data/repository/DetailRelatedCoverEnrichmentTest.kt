package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailRelatedCoverEnrichmentTest {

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

    private class InMemoryCoverMappingDao : CoverMappingDao {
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

        override suspend fun deleteExpired(nowMs: Long) {}
        override suspend fun clear() {
            store.clear()
        }
    }

    @Test
    fun `enrichRelatedCovers upgrades ltxjav related videos to 123av covers`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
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
                                baseUrl = "https://ltx.example",
                                localePath = "",
                                videoPathSegment = "videos",
                                parserKind = "ltxjav"
                            )
                        )
                    )
                }
            )
            val resolver = CrossSiteCoverResolver(
                siteRegistry = registry,
                coverMappingDao = InMemoryCoverMappingDao(),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    if (url.contains("ipzz-497")) {
                        HttpResponse(
                            code = 200,
                            body = """<html><head><meta property="og:image" content="https://icdn.123av.me/img2/s800/16/ipzz-497/cover.jpg" /></head><body><h1>IPZZ-497</h1></body></html>""",
                            headers = emptyMap()
                        )
                    } else {
                        HttpResponse(code = 404, body = "", headers = emptyMap())
                    }
                }
            )
            val dummySite = object : VideoDataSource {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
                    throw NotImplementedError()
                override suspend fun fetchByPath(
                    path: String,
                    label: String,
                    page: Int,
                    params: Map<String, String>
                ): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage =
                    throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
                    throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
                    emptyList()
            }
            val detailRepo = DetailRepository(
                siteProvider = { dummySite },
                pageCacheStore = PageCacheStore(InMemoryPageCacheDao()),
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                coverResolver = resolver
            )

            val ltxRelated = listOf(
                Video(
                    id = "ipzz-497",
                    code = "IPZZ-497",
                    title = "IPZZ-497",
                    category = "",
                    coverUrl = "https://ltx.example/ipzz-497.webp",
                    siteId = LTXJAV_SITE_ID
                )
            )
            val enriched = detailRepo.enrichRelatedCovers(ltxRelated)
            assertEquals("https://icdn.123av.me/img2/s800/16/ipzz-497/cover.jpg", enriched[0].coverUrl)
            assertEquals("https://ltx.example/ipzz-497.webp", enriched[0].fallbackCoverUrl)
            assertTrue(enriched[0].isCoverResolvedFromPeer)
        } finally {
            scope.cancel()
        }
    }
}
