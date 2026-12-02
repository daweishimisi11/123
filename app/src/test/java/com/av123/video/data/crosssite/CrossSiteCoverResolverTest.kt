package com.av123.video.data.crosssite

import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossSiteCoverResolverTest {

    private class FakeCoverMappingDao : CoverMappingDao {
        val store = linkedMapOf<String, CoverMappingEntity>()

        override suspend fun get(normalizedCode: String): CoverMappingEntity? = store[normalizedCode]

        override suspend fun getBatch(codes: List<String>): List<CoverMappingEntity> =
            codes.mapNotNull { store[it] }

        override suspend fun upsert(entity: CoverMappingEntity) {
            store[entity.normalizedCode] = entity
        }

        override suspend fun deleteExpired(nowMs: Long) {
            store.entries.removeIf { it.value.expiresAt in 1 until nowMs }
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    private fun testRegistry(baseUrl123av: String = "https://123av.example"): SiteRegistry {
        val bundle = SiteConfigBundle(
            schemaVersion = 2,
            version = 1,
            sites = listOf(
                JsoupSiteConfig(
                    id = DEFAULT_SITE_ID,
                    displayName = "123av",
                    baseUrl = baseUrl123av,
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
        return SiteRegistry(bundleProvider = { bundle })
    }

    @Test
    fun `resolves cover dynamically from configured 123av baseUrl and caches positive mapping`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val requestedUrls = mutableListOf<String>()
            val nowMs = 1_000_000L

            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(baseUrl123av = "https://mirror123.example"),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    requestedUrls += url
                    HttpResponse(
                        code = 200,
                        body = """
                            <html>
                              <head><meta property="og:image" content="https://img.123.example/snos-461.jpg" /></head>
                              <body><h1>SNOS-461</h1></body>
                            </html>
                        """.trimIndent(),
                        headers = emptyMap()
                    )
                },
                clockMs = { nowMs }
            )

            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461 Test",
                category = "Restored",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltxVideo)
            assertEquals(listOf("https://mirror123.example/cn/v/snos-461"), requestedUrls)
            assertEquals("https://img.123.example/snos-461.jpg", resolved.coverUrl)
            assertEquals("https://ltx.example/thumb.jpg", resolved.fallbackCoverUrl)
            assertTrue(resolved.isCoverResolvedFromPeer)

            val cached = dao.get("SNOS-461")
            assertNotNull(cached)
            assertFalse(cached!!.isNegativeHit)
            assertEquals("https://img.123.example/snos-461.jpg", cached.coverUrl123av)

            // Second call uses Room positive cache without HTTP probe
            val second = resolver.resolveCover(ltxVideo)
            assertEquals(1, requestedUrls.size)
            assertEquals("https://img.123.example/snos-461.jpg", second.coverUrl)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stores 12h negative cache on 404 and skips probing until expired`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val requestedUrls = mutableListOf<String>()
            var nowMs = 5_000_000L

            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    requestedUrls += url
                    HttpResponse(code = 404, body = "Not Found", headers = emptyMap())
                },
                clockMs = { nowMs }
            )

            val ltxVideo = Video(
                id = "fc2-ppv-4025269",
                code = "FC2-PPV-4025269",
                title = "FC2 Sample",
                category = "Uncensored",
                coverUrl = "https://ltx.example/fc2.jpg",
                siteId = LTXJAV_SITE_ID
            )

            val first = resolver.resolveCover(ltxVideo)
            assertEquals("https://ltx.example/fc2.jpg", first.coverUrl)
            assertFalse(first.isCoverResolvedFromPeer)
            val firstProbeCount = requestedUrls.size
            assertTrue(firstProbeCount >= 1)

            val neg = dao.get("FC2-PPV-4025269")
            assertNotNull(neg)
            assertTrue(neg!!.isNegativeHit)
            assertEquals(nowMs + 12L * 60 * 60 * 1000, neg.expiresAt)

            // Within 12h -> zero extra HTTP calls
            nowMs += 60_000L
            resolver.resolveCover(ltxVideo)
            assertEquals(firstProbeCount, requestedUrls.size)

            // Past 12h -> probes again
            nowMs += 12L * 60 * 60 * 1000
            resolver.resolveCover(ltxVideo)
            assertTrue(requestedUrls.size > firstProbeCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `transient 5xx error does not write negative cache`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = {
                    HttpResponse(code = 503, body = "Service Unavailable", headers = emptyMap())
                }
            )

            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            val result = resolver.resolveCover(ltxVideo)
            assertEquals("https://ltx.example/thumb.jpg", result.coverUrl)
            assertNull(dao.get("SNOS-461"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `search fallback resolves cover when direct detail url misses and allowSearchFallback is true`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val requestedUrls = mutableListOf<String>()

            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    requestedUrls += url
                    when {
                        url.contains("/cn/v/") -> HttpResponse(code = 404, body = "", headers = emptyMap())
                        url.contains("/cn/search") -> HttpResponse(
                            code = 200,
                            body = """
                                <html><body>
                                  <div class="card">
                                    <a class="card__cover" href="/cn/v/snos-461-uncensored-leak">
                                      <img class="card__img" src="https://img.123.example/snos-leak.jpg" />
                                    </a>
                                    <div class="card__title"><a href="/cn/v/snos-461-uncensored-leak">SNOS-461</a></div>
                                  </div>
                                </body></html>
                            """.trimIndent(),
                            headers = emptyMap()
                        )
                        else -> HttpResponse(code = 404, body = "", headers = emptyMap())
                    }
                }
            )

            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            val result = resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            assertTrue(requestedUrls.any { it.contains("/cn/search?q=snos-461") })
            assertEquals("https://img.123.example/snos-leak.jpg", result.coverUrl)
            assertTrue(result.isCoverResolvedFromPeer)
            assertEquals("snos-461-uncensored-leak", dao.get("SNOS-461")?.canonicalSlug)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ignores non-ltxjav videos`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            var called = false
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = {
                    called = true
                    error("should not probe")
                }
            )
            val avVideo = Video(
                id = "snos-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://123.example/cover.jpg",
                siteId = DEFAULT_SITE_ID
            )
            assertEquals(avVideo, resolver.resolveCover(avVideo))
            assertFalse(called)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `resolves relative cover url from 123av detail page against configured baseUrl`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(baseUrl123av = "https://mirror123.example/"),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = {
                    HttpResponse(
                        code = 200,
                        body = """
                            <html>
                              <head><meta property="og:image" content="/posters/snos-461.jpg" /></head>
                              <body><h1>SNOS-461</h1></body>
                            </html>
                        """.trimIndent(),
                        headers = emptyMap()
                    )
                }
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )
            val resolved = resolver.resolveCover(ltxVideo)
            assertEquals("https://mirror123.example/posters/snos-461.jpg", resolved.coverUrl)
            assertTrue(resolved.isCoverResolvedFromPeer)
        } finally {
            scope.cancel()
        }
    }
}
