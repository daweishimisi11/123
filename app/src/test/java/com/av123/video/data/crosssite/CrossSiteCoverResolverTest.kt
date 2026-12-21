package com.av123.video.data.crosssite

import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.ManualCoverDao
import com.av123.video.data.db.ManualCoverEntity
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.playback.OfflineCoverStore
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class CrossSiteCoverResolverTest {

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

    private class FakeManualCoverDao : ManualCoverDao {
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

    private fun fullDetailHtml(
        includeCover: Boolean = true,
        synopsis: String = "这是简介",
        releaseDate: String = "2024-05-01"
    ): String = buildString {
        append("<html><head>")
        if (includeCover) {
            append("""<meta property="og:image" content="https://img.123.example/snos-461.jpg" />""")
        }
        append("</head><body>")
        append("<h1>SNOS-461 Title</h1>")
        if (synopsis.isNotBlank()) {
            append("""<div class="watch__desc-text">$synopsis</div>""")
        }
        append("""<div class="watch__info-row"><dt>代码</dt><dd>SNOS-461</dd></div>""")
        if (releaseDate.isNotBlank()) {
            append("""<div class="watch__info-row"><dt>发布日期</dt><dd>$releaseDate</dd></div>""")
        }
        append("</body></html>")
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

    @Test
    fun `unifies 123av uncensored variant to standard 123av cover and shares mapping with ltxjav`() = runBlocking {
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
                    HttpResponse(
                        code = 200,
                        body = """
                            <html>
                              <head><meta property="og:image" content="https://img.123.example/ipx-589-std.jpg" /></head>
                              <body><h1>IPX-589</h1></body>
                            </html>
                        """.trimIndent(),
                        headers = emptyMap()
                    )
                }
            )

            val leaked123 = Video(
                id = "ipx-589-uncensored-leaked",
                code = "IPX-589-U",
                title = "IPX-589-U",
                category = "",
                coverUrl = "https://img.123.example/ipx-589-leak.jpg",
                siteId = DEFAULT_SITE_ID
            )
            val resolved123 = resolver.resolveCover(leaked123)
            assertEquals("https://img.123.example/ipx-589-std.jpg", resolved123.coverUrl)
            assertEquals("https://img.123.example/ipx-589-leak.jpg", resolved123.fallbackCoverUrl)
            assertEquals(listOf("https://123av.example/cn/v/ipx-589"), requestedUrls)

            // LTX version reuses cached standard 123av cover with zero extra HTTP requests
            val ltx = Video(
                id = "ipx-589",
                code = "IPX-589-L",
                title = "IPX-589-L",
                category = "LTX Restored",
                coverUrl = "https://ltx.example/ipx-589.webp",
                siteId = LTXJAV_SITE_ID
            )
            val resolvedLtx = resolver.resolveCover(ltx)
            assertEquals("https://img.123.example/ipx-589-std.jpg", resolvedLtx.coverUrl)
            assertEquals(1, requestedUrls.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `offline cover store reuses canonical 123av cover across variants and cleans redundant ltx copy`() {
        val dir = Files.createTempDirectory("offline-cover-test").toFile()
        try {
            val ltxUrl = "https://ltxjav.com/thumbnail/snos-461/cover.webp"
            val std123Url = "https://img.123.example/snos-461.jpg"
            val leak123Url = "https://img.123.example/snos-461-leak.jpg"
            val ltxBytes = byteArrayOf(1, 2, 3)
            val stdBytes = byteArrayOf(9, 8, 7, 6)

            // 1. 先存在旧版遗留的 LTX SHA-256 封面文件
            val legacyLtxFile = OfflineCoverStore.coverFileForUrl(dir, ltxUrl)
            legacyLtxFile.writeBytes(ltxBytes)
            assertEquals(legacyLtxFile, OfflineCoverStore.resolveExistingCoverFile(dir, ltxUrl))

            // 2. 先按 LTX 兜底入规范池，随后 123av 标准封面就位时升级并清理冗余 LTX 副本
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = ltxUrl,
                    codeOrId = "SNOS-461-L",
                    isStandard123Cover = false,
                    byteFetcher = { ltxBytes }
                )
            )
            assertFalse(OfflineCoverStore.hasStandard123CoverInDir(dir, "SNOS-461"))

            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = std123Url,
                    codeOrId = "SNOS-461",
                    isStandard123Cover = true,
                    fallbackCoverUrl = ltxUrl,
                    byteFetcher = { stdBytes }
                )
            )
            assertTrue(OfflineCoverStore.hasStandard123CoverInDir(dir, "SNOS-461"))
            assertFalse(legacyLtxFile.exists())

            val canonical = OfflineCoverStore.canonicalCoverFile(dir, "SNOS-461")
            assertArrayEquals(stdBytes, canonical.readBytes())

            // 3. 同主番号的 -U 与 LTX 封面不再触发下载，且直接命中同一份 123av 规范文件
            var fetchCount = 0
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = leak123Url,
                    codeOrId = "SNOS-461-U",
                    isStandard123Cover = true,
                    byteFetcher = {
                        fetchCount++
                        byteArrayOf(4, 5)
                    }
                )
            )
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = ltxUrl,
                    codeOrId = "SNOS-461-L",
                    isStandard123Cover = false,
                    byteFetcher = {
                        fetchCount++
                        ltxBytes
                    }
                )
            )
            assertEquals(0, fetchCount)
            assertEquals(canonical, OfflineCoverStore.resolveExistingCoverFile(dir, ltxUrl))
            assertEquals(canonical, OfflineCoverStore.resolveExistingCoverFile(dir, leak123Url))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `direct 404 negative cache without search does not block allowSearchFallback true`() = runBlocking {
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
                        url.contains("/cn/search") -> HttpResponse(
                            code = 200,
                            body = """
                                <html><body>
                                  <div class="card">
                                    <a class="card__cover" href="/cn/v/abc-123-uncensored-leak">
                                      <img class="card__img" src="https://img.123.example/abc-leak.jpg" />
                                    </a>
                                    <div class="card__title"><a href="/cn/v/abc-123-uncensored-leak">ABC-123</a></div>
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
                id = "abc-123",
                code = "ABC-123",
                title = "ABC-123",
                category = "",
                coverUrl = "https://ltx.example/abc.jpg",
                siteId = LTXJAV_SITE_ID
            )

            val first = resolver.resolveCover(ltxVideo, allowSearchFallback = false)
            assertEquals("https://ltx.example/abc.jpg", first.coverUrl)
            assertFalse(first.isCoverResolvedFromPeer)
            assertFalse(requestedUrls.any { it.contains("/cn/search") })

            val second = resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            assertEquals("https://img.123.example/abc-leak.jpg", second.coverUrl)
            assertEquals("https://ltx.example/abc.jpg", second.fallbackCoverUrl)
            assertTrue(second.isCoverResolvedFromPeer)
            assertTrue(requestedUrls.any { it.contains("/cn/search") })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cacheKnown123AvCovers seeds db and resolveCoverBatchProgressive emits db hit then network hit`() = runBlocking {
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
            )

            resolver.cacheKnown123AvCovers(
                listOf(
                    Video(
                        id = "abc-123",
                        code = "ABC-123",
                        title = "ABC-123",
                        category = "",
                        coverUrl = "https://img.123.example/abc-seeded.jpg",
                        siteId = DEFAULT_SITE_ID
                    )
                )
            )

            val snapshots = mutableListOf<List<Video>>()
            val finalBatch = resolver.resolveCoverBatchProgressive(
                videos = listOf(
                    Video(
                        id = "abc-123",
                        code = "ABC-123",
                        title = "ABC-123",
                        category = "",
                        coverUrl = "https://ltx.example/abc.jpg",
                        siteId = LTXJAV_SITE_ID
                    ),
                    Video(
                        id = "xyz-999",
                        code = "XYZ-999",
                        title = "XYZ-999",
                        category = "",
                        coverUrl = "https://ltx.example/xyz.jpg",
                        siteId = LTXJAV_SITE_ID
                    )
                ),
                allowSearchFallback = false,
                onProgress = { snapshots += it }
            )

            assertTrue(snapshots.size >= 2)
            assertEquals("https://img.123.example/abc-seeded.jpg", snapshots.first()[0].coverUrl)
            assertTrue(snapshots.first()[0].isCoverResolvedFromPeer)
            assertEquals("https://ltx.example/xyz.jpg", snapshots.first()[1].coverUrl)

            assertEquals("https://img.123.example/abc-seeded.jpg", finalBatch[0].coverUrl)
            assertEquals("https://img.123.example/xyz-999.jpg", finalBatch[1].coverUrl)
            assertTrue(finalBatch[1].isCoverResolvedFromPeer)
            assertFalse(requestedUrls.any { it.contains("abc-123") })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `skips network probe when video already has peer 123 cover or offline local cover and never downgrades s800`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val requestedUrls = mutableListOf<String>()
            val offlineMap = mapOf("DEF-456" to "https://icdn.123av.me/img2/s800/16/def-456/cover.jpg")

            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    requestedUrls += url
                    error("should not hit network when local cover already satisfies: $url")
                },
                local123CoverLookup = { code -> offlineMap[code] }
            )

            // 1. 已有 isCoverResolvedFromPeer = true 的 LTX 视频，即使 cover_mappings 为空也不请求云端
            val preResolvedLtx = Video(
                id = "abc-123",
                code = "ABC-123-L",
                title = "ABC-123-L",
                category = "",
                coverUrl = "https://icdn.123av.me/img2/s800/16/abc-123/cover.jpg",
                fallbackCoverUrl = "https://ltx.example/abc.webp",
                siteId = LTXJAV_SITE_ID,
                isCoverResolvedFromPeer = true
            )
            val resolved1 = resolver.resolveCover(preResolvedLtx, allowSearchFallback = true)
            assertEquals("https://icdn.123av.me/img2/s800/16/abc-123/cover.jpg", resolved1.coverUrl)
            assertEquals("https://icdn.123av.me/img2/s800/16/abc-123/cover.jpg", dao.get("ABC-123")?.coverUrl123av)

            // 2. 列表传入同图 s480 时不得把 cover_mappings 中的 s800 降级为 s480
            resolver.cacheKnown123AvCovers(
                listOf(
                    Video(
                        id = "abc-123",
                        code = "ABC-123",
                        title = "ABC-123",
                        category = "",
                        coverUrl = "https://icdn.123av.me/img2/s480/16/abc-123/cover.jpg",
                        siteId = DEFAULT_SITE_ID
                    )
                )
            )
            assertEquals("https://icdn.123av.me/img2/s800/16/abc-123/cover.jpg", dao.get("ABC-123")?.coverUrl123av)

            // 3. 命中本地 OfflineCoverStore URL 时零网络升级
            val offlineLtx = Video(
                id = "def-456",
                code = "DEF-456-L",
                title = "DEF-456-L",
                category = "",
                coverUrl = "https://ltx.example/def.webp",
                siteId = LTXJAV_SITE_ID
            )
            val resolved2 = resolver.resolveCover(offlineLtx, allowSearchFallback = true)
            assertEquals("https://icdn.123av.me/img2/s800/16/def-456/cover.jpg", resolved2.coverUrl)
            assertEquals("https://ltx.example/def.webp", resolved2.fallbackCoverUrl)
            assertTrue(resolved2.isCoverResolvedFromPeer)
            assertTrue(requestedUrls.isEmpty())
            assertTrue(resolver.mappingRevision.value >= 2L)

            // 4. cover_mappings 仅存 s480 而本地 OfflineCoverStore 已存 s800 时，resolveCover 零网络升级至 s800 并同步修订版本号
            val revBeforeUpgrade = resolver.mappingRevision.value
            dao.upsert(
                CoverMappingEntity(
                    normalizedCode = "DEF-456",
                    canonicalSlug = "def-456",
                    coverUrl123av = "https://icdn.123av.me/img2/s480/16/def-456/cover.jpg",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            val resolved3 = resolver.resolveCover(offlineLtx, allowSearchFallback = true)
            assertEquals("https://icdn.123av.me/img2/s800/16/def-456/cover.jpg", resolved3.coverUrl)
            assertEquals("https://icdn.123av.me/img2/s800/16/def-456/cover.jpg", dao.get("DEF-456")?.coverUrl123av)
            assertTrue(resolver.mappingRevision.value > revBeforeUpgrade)
            assertTrue(requestedUrls.isEmpty())
        } finally {
            scope.cancel()
        }
    }
    @Test
    fun `standard 123av slug with blank cover applies cached positive cover without network`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            dao.upsert(
                CoverMappingEntity(
                    normalizedCode = "SNOS-461",
                    canonicalSlug = "snos-461",
                    coverUrl123av = "https://img.123.example/snos-461.jpg",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 1L
                )
            )
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url -> error("cached cover must not trigger network: $url") }
            )

            val resolved = resolver.resolveCover(
                Video(
                    id = "snos-461",
                    code = "SNOS-461",
                    title = "SNOS-461",
                    category = "",
                    coverUrl = "",
                    siteId = DEFAULT_SITE_ID
                )
            )

            assertEquals("https://img.123.example/snos-461.jpg", resolved.coverUrl)
        } finally {
            scope.cancel()
        }
    }


    @Test
    fun `manual cover wins in resolveCover and applyCachedCovers without any network request`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            dao.store["SDAB-047"] = CoverMappingEntity(
                normalizedCode = "SDAB-047",
                canonicalSlug = "sdab-047",
                coverUrl123av = "https://img.123.example/sdab-047.jpg",
                isNegativeHit = false,
                expiresAt = Long.MAX_VALUE,
                updatedAt = 1L
            )
            val manualDao = FakeManualCoverDao()
            manualDao.store["SDAB-047"] = ManualCoverEntity(
                normalizedCode = "SDAB-047",
                coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                source = "hornyjav",
                updatedAt = 10L
            )
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url -> error("manual cover must not trigger network: $url") },
                manualCoverDao = manualDao
            )
            val ltxVideo = Video(
                id = "sdab-047",
                code = "SDAB-047",
                title = "SDAB-047",
                category = "",
                coverUrl = "https://img.123.example/sdab-047.jpg",
                fallbackCoverUrl = "https://ltx.example/sdab-047.webp",
                siteId = LTXJAV_SITE_ID,
                isCoverResolvedFromPeer = true
            )

            val resolved = resolver.resolveCover(ltxVideo)
            assertEquals("https://image.hornyjav.com/image/sdab-047-rm.jpg", resolved.coverUrl)
            assertEquals("https://ltx.example/sdab-047.webp", resolved.fallbackCoverUrl)
            assertTrue(resolved.isManualCover)
            assertFalse(resolved.isCoverResolvedFromPeer)

            val batch = resolver.applyCachedCovers(listOf(ltxVideo))
            assertEquals("https://image.hornyjav.com/image/sdab-047-rm.jpg", batch.single().coverUrl)
            assertTrue(batch.single().isManualCover)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `manual cover wins for standard 123av slug without probe`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val manualDao = FakeManualCoverDao()
            manualDao.store["SDAB-047"] = ManualCoverEntity(
                normalizedCode = "SDAB-047",
                coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                source = "hornyjav",
                updatedAt = 10L
            )
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = FakeCoverMappingDao(),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url -> error("manual cover must not trigger network: $url") },
                manualCoverDao = manualDao
            )
            val video = Video(
                id = "sdab-047",
                code = "SDAB-047",
                title = "SDAB-047",
                category = "",
                coverUrl = "https://img.123.example/img2/s800/16/sdab-047/cover.jpg",
                siteId = DEFAULT_SITE_ID
            )

            val resolved = resolver.resolveCover(video)
            assertEquals("https://image.hornyjav.com/image/sdab-047-rm.jpg", resolved.coverUrl)
            assertTrue(resolved.isManualCover)
            assertFalse(resolved.isCoverResolvedFromPeer)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale isManualCover is cleared when db has no manual record and default resolution continues`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url -> error("no network expected for cached mapping: $url") },
                manualCoverDao = manualDao
            )
            dao.store["SDAB-047"] = CoverMappingEntity(
                normalizedCode = "SDAB-047",
                canonicalSlug = "sdab-047",
                coverUrl123av = "https://img.123.example/img2/s800/16/sdab-047/cover.jpg",
                isNegativeHit = false,
                expiresAt = Long.MAX_VALUE,
                updatedAt = 1L
            )
            val stale = Video(
                id = "sdab-047",
                code = "SDAB-047",
                title = "SDAB-047",
                category = "",
                coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                fallbackCoverUrl = "https://ltx.example/sdab-047.webp",
                siteId = LTXJAV_SITE_ID,
                isManualCover = true
            )

            val resolved = resolver.resolveCover(stale)
            assertFalse(resolved.isManualCover)
            assertTrue(resolved.isCoverResolvedFromPeer)
            assertEquals("https://img.123.example/img2/s800/16/sdab-047/cover.jpg", resolved.coverUrl)

            val batch = resolver.applyCachedCovers(listOf(stale))
            assertFalse(batch.single().isManualCover)
            assertEquals("https://img.123.example/img2/s800/16/sdab-047/cover.jpg", batch.single().coverUrl)

            // 无映射时也复位 stale 标记并恢复旧 fallback 为默认封面
            val staleNoMapping = Video(
                id = "zzz-999",
                code = "ZZZ-999",
                title = "ZZZ-999",
                category = "",
                coverUrl = "https://image.hornyjav.com/image/zzz-999-rm.jpg",
                fallbackCoverUrl = "https://ltx.example/zzz-999.webp",
                siteId = LTXJAV_SITE_ID,
                isManualCover = true
            )
            val cleared = resolver.applyCachedCovers(listOf(staleNoMapping)).single()
            assertFalse(cleared.isManualCover)
            assertEquals("https://ltx.example/zzz-999.webp", cleared.coverUrl)
            assertEquals("", cleared.fallbackCoverUrl)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cacheKnown123AvCovers skips codes that have manual covers`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            manualDao.store["SDAB-047"] = ManualCoverEntity(
                normalizedCode = "SDAB-047",
                coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                source = "hornyjav",
                updatedAt = 10L
            )
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url -> error("no network expected: $url") },
                manualCoverDao = manualDao
            )

            resolver.cacheKnown123AvCovers(
                listOf(
                    Video(
                        id = "sdab-047",
                        code = "SDAB-047",
                        title = "SDAB-047",
                        category = "",
                        coverUrl = "https://img.123.example/img2/s800/16/sdab-047/cover.jpg",
                        siteId = DEFAULT_SITE_ID
                    )
                )
            )

            assertNull(dao.store["SDAB-047"])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `notifyManualCoverChanged increments mapping revision`() = runBlocking {
        val resolver = CrossSiteCoverResolver(
            siteRegistry = testRegistry(),
            coverMappingDao = FakeCoverMappingDao()
        )
        val before = resolver.mappingRevision.value
        resolver.notifyManualCoverChanged()
        resolver.notifyManualCoverChanged()
        assertEquals(before + 2L, resolver.mappingRevision.value)
    }

    private fun fakeHornyjavFetcher(
        validUrls: Set<String>,
        requestedUrls: MutableList<String>? = null
    ): HornyjavCoverFetcher {
        val validBytes = "VALID-HORNYJAV".toByteArray()
        return HornyjavCoverFetcher(
            fetchBytes = { url ->
                requestedUrls?.add(url)
                if (url in validUrls) validBytes else null
            },
            decodeBounds = { bytes ->
                if (bytes.contentEquals(validBytes)) 800 to 538 else null
            }
        )
    }

    @Test
    fun `auto triggers hornyjav for unmatched LTX CODE-L and saves to manual_covers`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            val hjRequested = mutableListOf<String>()
            val hjUrl = "https://image.hornyjav.com/image/abc-123-rm.jpg"
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 404, body = "", headers = emptyMap()) },
                clockMs = { 1_000L },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = fakeHornyjavFetcher(setOf(hjUrl), hjRequested)
            )
            val ltx = Video(
                id = "abc-123",
                code = "ABC-123-L",
                title = "ABC-123-L Sample Restored Video",
                category = "",
                coverUrl = "https://ltx.example/abc-123.webp",
                siteId = LTXJAV_SITE_ID
            )

            val revBefore = resolver.mappingRevision.value
            val resolved = resolver.resolveCover(ltx, allowSearchFallback = false)

            assertTrue(resolved.isManualCover)
            assertFalse(resolved.isCoverResolvedFromPeer)
            assertEquals(hjUrl, resolved.coverUrl)
            assertEquals("https://ltx.example/abc-123.webp", resolved.fallbackCoverUrl)
            assertEquals(listOf(hjUrl), hjRequested)
            assertEquals(HornyjavCoverFetcher.SOURCE_HORNYJAV_AUTO, manualDao.store["ABC-123"]?.source)
            assertNull(dao.store["ABC-123"])
            assertEquals(revBefore + 1L, resolver.mappingRevision.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `does not auto trigger hornyjav when 123 matches or hits transient error`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val ltx = Video(
                id = "abc-123",
                code = "ABC-123-L",
                title = "ABC-123-L Sample",
                category = "",
                coverUrl = "https://ltx.example/abc-123.webp",
                siteId = LTXJAV_SITE_ID
            )
            val hjRequested = mutableListOf<String>()
            val dao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()

            // 场景 1：123 正常命中，绝不请求 hornyjav
            val hitResolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = {
                    HttpResponse(
                        code = 200,
                        body = """
                            <html>
                              <head><meta property="og:image" content="https://img.123.example/img2/s800/16/abc-123/cover.jpg" /></head>
                              <body><h1>ABC-123</h1></body>
                            </html>
                        """.trimIndent(),
                        headers = emptyMap()
                    )
                },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = fakeHornyjavFetcher(emptySet(), hjRequested)
            )
            val hit = hitResolver.resolveCover(ltx)
            assertTrue(hit.isCoverResolvedFromPeer)
            assertFalse(hit.isManualCover)
            assertTrue(hjRequested.isEmpty())

            // 场景 2：123 瞬时故障（503），不触发 hornyjav，也不写入负缓存
            val dao2 = FakeCoverMappingDao()
            val manualDao2 = FakeManualCoverDao()
            val errResolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao2,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 503, body = "", headers = emptyMap()) },
                manualCoverDao = manualDao2,
                hornyjavCoverFetcher = fakeHornyjavFetcher(emptySet(), hjRequested)
            )
            val err = errResolver.resolveCover(ltx)
            assertEquals("https://ltx.example/abc-123.webp", err.coverUrl)
            assertFalse(err.isManualCover)
            assertTrue(hjRequested.isEmpty())
            assertNull(dao2.store["ABC-123"])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `skips auto hornyjav for non CODE-L uncensored LTX entries`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            val hjRequested = mutableListOf<String>()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 404, body = "", headers = emptyMap()) },
                clockMs = { 1_000L },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = fakeHornyjavFetcher(emptySet(), hjRequested)
            )
            val uncensored = Video(
                id = "91kcm-145",
                code = "91KCM-145",
                title = "91KCM-145 Sample Uncensored",
                category = "",
                coverUrl = "https://ltx.example/91kcm-145.webp",
                siteId = LTXJAV_SITE_ID
            )
            val resolved = resolver.resolveCover(uncensored, allowSearchFallback = true)
            assertFalse(resolved.isManualCover)
            assertEquals("https://ltx.example/91kcm-145.webp", resolved.coverUrl)
            assertTrue(hjRequested.isEmpty())
            assertEquals("91kcm-145#searched", dao.store["91KCM-145"]?.canonicalSlug)

            // 显式带 uncensored 类别时即使标题含 -L 也跳过
            val explicitUncensored = Video(
                id = "xyz-001",
                code = "XYZ-001-L",
                title = "XYZ-001-L Sample",
                category = "Uncensored",
                coverUrl = "https://ltx.example/xyz-001.webp",
                siteId = LTXJAV_SITE_ID
            )
            resolver.resolveCover(explicitUncensored, allowSearchFallback = false)
            assertTrue(hjRequested.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `auto hornyjav miss does not lock ltx_fallback and caches negative marker`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            val httpRequested = mutableListOf<String>()
            val hjRequested = mutableListOf<String>()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    httpRequested += url
                    HttpResponse(code = 404, body = "", headers = emptyMap())
                },
                clockMs = { 5_000L },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = fakeHornyjavFetcher(emptySet(), hjRequested)
            )
            val ltx = Video(
                id = "miss-001",
                code = "MISS-001-L",
                title = "MISS-001-L No Match",
                category = "",
                coverUrl = "https://ltx.example/miss-001.webp",
                siteId = LTXJAV_SITE_ID
            )

            // 列表首轮：123 404 + hornyjav 双候选失败 -> 不写入 ltx_fallback，记录 #hj 负缓存
            val first = resolver.resolveCover(ltx, allowSearchFallback = false)
            assertFalse(first.isManualCover)
            assertEquals("https://ltx.example/miss-001.webp", first.coverUrl)
            assertNull(manualDao.store["MISS-001"])
            assertEquals("miss-001#hj", dao.store["MISS-001"]?.canonicalSlug)
            assertEquals(2, hjRequested.size)

            // 列表次轮：命中 #hj 负缓存，不再请求 123 也不再请求 hornyjav
            httpRequested.clear()
            hjRequested.clear()
            resolver.resolveCover(ltx, allowSearchFallback = false)
            assertTrue(httpRequested.isEmpty())
            assertTrue(hjRequested.isEmpty())

            // applyCachedCovers 始终保持零网络
            resolver.applyCachedCovers(listOf(ltx))
            assertTrue(httpRequested.isEmpty())
            assertTrue(hjRequested.isEmpty())

            // 详情页（允许搜索兜底）：仍会补跑 123 搜索，但不会再请求 hornyjav
            resolver.resolveCover(ltx, allowSearchFallback = true)
            assertTrue(httpRequested.any { it.contains("search") || it.contains("keyword=") })
            assertTrue(hjRequested.isEmpty())
            assertEquals("miss-001#searched#hj", dao.store["MISS-001"]?.canonicalSlug)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `list batch runs auto hornyjav and reuses cached 123 miss without re-probing 123`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            dao.store["OLD-007"] = CoverMappingEntity(
                normalizedCode = "OLD-007",
                canonicalSlug = "old-007",
                coverUrl123av = "",
                isNegativeHit = true,
                expiresAt = 1_000L + CrossSiteCoverResolver.NEGATIVE_CACHE_TTL_MS,
                updatedAt = 1_000L
            )
            val httpRequested = mutableListOf<String>()
            val hjUrl = "https://image.hornyjav.com/image/old-007.jpg"
            val hjRequested = mutableListOf<String>()
            val emitted = mutableListOf<List<Video>>()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = dao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    httpRequested += url
                    HttpResponse(code = 404, body = "", headers = emptyMap())
                },
                clockMs = { 2_000L },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = fakeHornyjavFetcher(setOf(hjUrl), hjRequested)
            )
            val ltx = Video(
                id = "old-007",
                code = "OLD-007-L",
                title = "OLD-007-L Cached Miss",
                category = "",
                coverUrl = "https://ltx.example/old-007.webp",
                siteId = LTXJAV_SITE_ID
            )

            // applyCachedCovers 必须零网络
            resolver.applyCachedCovers(listOf(ltx))
            assertTrue(httpRequested.isEmpty())
            assertTrue(hjRequested.isEmpty())

            // resolveCoverBatchProgressive 跳过已负缓存的 123 探测，直接触发 hornyjav 并回调进度
            val result = resolver.resolveCoverBatchProgressive(
                videos = listOf(ltx),
                allowSearchFallback = false,
                onProgress = { emitted += it }
            )
            assertTrue(httpRequested.isEmpty())
            assertEquals(hjUrl, result.single().coverUrl)
            assertTrue(result.single().isManualCover)
            assertEquals(HornyjavCoverFetcher.SOURCE_HORNYJAV_AUTO, manualDao.store["OLD-007"]?.source)
            assertTrue(emitted.any { list -> list.single().coverUrl == hjUrl && list.single().isManualCover })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `direct 200 hit writes full peer hint with source fields and 30d ttl alongside cover mapping`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val nowMs = 1_000_000L
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 200, body = fullDetailHtml(), headers = emptyMap()) },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461 Test",
                category = "Restored",
                coverUrl = "https://ltx.example/thumb.jpg",
                detailPath = "/video/snos-461",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltxVideo)
            assertEquals("https://img.123.example/snos-461.jpg", resolved.coverUrl)
            val coverMapping = coverDao.get("SNOS-461")
            assertNotNull(coverMapping)
            assertFalse(coverMapping!!.isNegativeHit)

            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertTrue(hint.hasDetailFields)
            assertEquals("snos-461", hint.peerVideoId)
            assertEquals("/cn/v/snos-461", hint.peerDetailPath)
            assertEquals("SNOS-461", hint.peerCode)
            assertEquals("这是简介", hint.synopsis)
            assertEquals("发布日期", hint.releaseDateLabel)
            assertEquals("2024-05-01", hint.releaseDateValue)
            assertNotNull(hint.alternateVersionsJson)
            assertEquals(LTXJAV_SITE_ID, hint.sourceSiteId)
            assertEquals("snos-461", hint.sourceVideoId)
            assertEquals("/video/snos-461", hint.sourceDetailPath)
            assertEquals(nowMs + PEER_HINT_POSITIVE_TTL_MS, hint.expiresAt)
            assertEquals(nowMs, hint.updatedAt)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `200 without cover still writes full peer hint and uses cover negative fallback`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 200, body = fullDetailHtml(includeCover = false), headers = emptyMap()) },
                clockMs = { 2_000L },
                peerVideoHintDao = hintDao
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
            assertEquals("https://ltx.example/thumb.jpg", resolved.coverUrl)
            assertFalse(resolved.isCoverResolvedFromPeer)
            val coverMapping = coverDao.get("SNOS-461")
            assertNotNull(coverMapping)
            assertTrue(coverMapping!!.isNegativeHit)

            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertTrue(hint.hasDetailFields)
            assertEquals("这是简介", hint.synopsis)
            assertEquals("2024-05-01", hint.releaseDateValue)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `200 with unparseable document writes neither hit nor miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 200, body = "<html><body></body></html>", headers = emptyMap()) },
                clockMs = { 3_000L },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            resolver.resolveCover(ltxVideo)
            assertTrue(hintDao.store.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `search fallback hit writes partial hint and does not fetch detail page during list stage`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val requestedUrls = mutableListOf<String>()
            val nowMs = 4_000L
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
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
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                detailPath = "/video/snos-461",
                siteId = LTXJAV_SITE_ID
            )

            val result = resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            assertEquals("https://img.123.example/snos-leak.jpg", result.coverUrl)
            // 列表阶段仅直接候选 404 + 搜索，不得额外抓搜索命中的详情页
            assertEquals(2, requestedUrls.size)
            assertTrue(requestedUrls.none { it.contains("/cn/v/snos-461-uncensored-leak") })

            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertFalse(hint.hasDetailFields)
            assertEquals("snos-461-uncensored-leak", hint.peerVideoId)
            assertEquals("/cn/v/snos-461-uncensored-leak", hint.peerDetailPath)
            assertEquals(LTXJAV_SITE_ID, hint.sourceSiteId)
            assertEquals("snos-461", hint.sourceVideoId)
            assertEquals(nowMs + PEER_HINT_POSITIVE_TTL_MS, hint.expiresAt)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `search fallback hit after full hit does not downgrade hasDetailFields or full fields`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    when {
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
                        else -> HttpResponse(
                            code = 200,
                            body = fullDetailHtml(includeCover = false),
                            headers = emptyMap()
                        )
                    }
                },
                clockMs = { 5_000L },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                detailPath = "/video/snos-461",
                siteId = LTXJAV_SITE_ID
            )

            resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertTrue(hint.hasDetailFields)
            assertEquals("这是简介", hint.synopsis)
            assertEquals("发布日期", hint.releaseDateLabel)
            assertEquals("2024-05-01", hint.releaseDateValue)
            assertEquals("snos-461", hint.peerVideoId)
            assertEquals("/cn/v/snos-461", hint.peerDetailPath)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `definitive 404 plus search miss writes 12h miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val nowMs = 5_000_000L
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    if (url.contains("/cn/search")) {
                        HttpResponse(
                            code = 200,
                            body = """<html><body><div class="pagehead__count">0个视频</div></body></html>""",
                            headers = emptyMap()
                        )
                    } else {
                        HttpResponse(code = 404, body = "", headers = emptyMap())
                    }
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_MISS, hint!!.status)
            assertFalse(hint.hasDetailFields)
            assertEquals(nowMs + PEER_HINT_NEGATIVE_TTL_MS, hint.expiresAt)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `unrecognizable blank search page writes no miss hint and no cover negative cache`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val nowMs = 5_100_000L
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    if (url.contains("/cn/search")) {
                        // 空白/改版解析失败页：无法识别为正常搜索页
                        HttpResponse(code = 200, body = "<html><body></body></html>", headers = emptyMap())
                    } else {
                        HttpResponse(code = 404, body = "", headers = emptyMap())
                    }
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            assertEquals("https://ltx.example/thumb.jpg", resolved.coverUrl)
            assertFalse(resolved.isCoverResolvedFromPeer)
            assertTrue("不可识别搜索页不得写 miss 提示", hintDao.store.isEmpty())
            assertNull("不可识别搜索页不得写封面负缓存", coverDao.get("SNOS-461"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `existing miss hint skips 123 cover probe but still allows hornyjav fallback`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            val hintDao = FakePeerVideoHintDao()
            val nowMs = 5_200_000L
            hintDao.upsert(
                PeerVideoHintEntity(
                    normalizedCode = "ABC-123",
                    peerSiteId = DEFAULT_SITE_ID,
                    status = PEER_HINT_STATUS_MISS,
                    hasDetailFields = false,
                    expiresAt = nowMs + PEER_HINT_NEGATIVE_TTL_MS,
                    updatedAt = nowMs
                )
            )
            val httpRequested = mutableListOf<String>()
            val hjUrl = "https://image.hornyjav.com/image/abc-123-rm.jpg"
            val hjRequested = mutableListOf<String>()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    httpRequested += url
                    error("已有 miss 提示不应再对 123 发请求: $url")
                },
                clockMs = { nowMs },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = fakeHornyjavFetcher(setOf(hjUrl), hjRequested),
                peerVideoHintDao = hintDao
            )
            val ltx = Video(
                id = "abc-123",
                code = "ABC-123-L",
                title = "ABC-123-L Sample Restored Video",
                category = "",
                coverUrl = "https://ltx.example/abc-123.webp",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltx, allowSearchFallback = true)
            assertTrue(httpRequested.isEmpty())
            assertTrue(resolved.isManualCover)
            assertEquals(hjUrl, resolved.coverUrl)
            assertEquals(listOf(hjUrl), hjRequested)
            assertEquals(HornyjavCoverFetcher.SOURCE_HORNYJAV_AUTO, manualDao.store["ABC-123"]?.source)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `existing miss hint without hornyjav writes searched negative cover cache without 123 requests`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val nowMs = 5_300_000L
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
            val httpRequested = mutableListOf<String>()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    httpRequested += url
                    error("已有 miss 提示不应再对 123 发请求: $url")
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val ltx = Video(
                id = "snos-461",
                code = "SNOS-461-L",
                title = "SNOS-461-L Sample",
                category = "",
                coverUrl = "https://ltx.example/snos-461.webp",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltx, allowSearchFallback = true)
            assertEquals("https://ltx.example/snos-461.webp", resolved.coverUrl)
            assertFalse(resolved.isCoverResolvedFromPeer)
            assertTrue(httpRequested.isEmpty())
            val neg = coverDao.get("SNOS-461")
            assertNotNull(neg)
            assertTrue(neg!!.isNegativeHit)
            assertTrue(neg.canonicalSlug.contains("#searched"))
            assertEquals(nowMs + CrossSiteCoverResolver.NEGATIVE_CACHE_TTL_MS, neg.expiresAt)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `existing full hit hint skips 123 cover probe but still allows hornyjav fallback`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val manualDao = FakeManualCoverDao()
            val hintDao = FakePeerVideoHintDao()
            val nowMs = 5_350_000L
            hintDao.upsert(
                PeerVideoHintEntity(
                    normalizedCode = "ABC-123",
                    peerSiteId = DEFAULT_SITE_ID,
                    status = PEER_HINT_STATUS_HIT,
                    hasDetailFields = true,
                    peerVideoId = "abc-123",
                    peerDetailPath = "/cn/v/abc-123",
                    synopsis = "已有简介",
                    expiresAt = nowMs + PEER_HINT_POSITIVE_TTL_MS,
                    updatedAt = nowMs
                )
            )
            val httpRequested = mutableListOf<String>()
            val hjUrl = "https://image.hornyjav.com/image/abc-123-rm.jpg"
            val hjRequested = mutableListOf<String>()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    httpRequested += url
                    error("已有完整 hit 提示不应再对 123 发请求: $url")
                },
                clockMs = { nowMs },
                manualCoverDao = manualDao,
                hornyjavCoverFetcher = fakeHornyjavFetcher(setOf(hjUrl), hjRequested),
                peerVideoHintDao = hintDao
            )
            val ltx = Video(
                id = "abc-123",
                code = "ABC-123-L",
                title = "ABC-123-L Sample Restored Video",
                category = "",
                coverUrl = "https://ltx.example/abc-123.webp",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltx, allowSearchFallback = true)
            assertTrue(httpRequested.isEmpty())
            assertTrue(resolved.isManualCover)
            assertEquals(hjUrl, resolved.coverUrl)
            assertEquals(listOf(hjUrl), hjRequested)
            assertEquals(HornyjavCoverFetcher.SOURCE_HORNYJAV_AUTO, manualDao.store["ABC-123"]?.source)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `existing full hit hint without hornyjav writes searched negative cover cache without 123 requests`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val nowMs = 5_400_000L
            hintDao.upsert(
                PeerVideoHintEntity(
                    normalizedCode = "SNOS-461",
                    peerSiteId = DEFAULT_SITE_ID,
                    status = PEER_HINT_STATUS_HIT,
                    hasDetailFields = true,
                    peerVideoId = "snos-461",
                    peerDetailPath = "/cn/v/snos-461",
                    synopsis = "已有简介",
                    expiresAt = nowMs + PEER_HINT_POSITIVE_TTL_MS,
                    updatedAt = nowMs
                )
            )
            val httpRequested = mutableListOf<String>()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    httpRequested += url
                    error("已有完整 hit 提示不应再对 123 发请求: $url")
                },
                clockMs = { nowMs },
                peerVideoHintDao = hintDao
            )
            val ltx = Video(
                id = "snos-461",
                code = "SNOS-461-L",
                title = "SNOS-461-L Sample",
                category = "",
                coverUrl = "https://ltx.example/snos-461.webp",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltx, allowSearchFallback = true)
            assertEquals("https://ltx.example/snos-461.webp", resolved.coverUrl)
            assertFalse(resolved.isCoverResolvedFromPeer)
            assertTrue(httpRequested.isEmpty())
            val neg = coverDao.get("SNOS-461")
            assertNotNull(neg)
            assertTrue(neg!!.isNegativeHit)
            assertTrue(neg.canonicalSlug.contains("#searched"))
            assertEquals(nowMs + CrossSiteCoverResolver.NEGATIVE_CACHE_TTL_MS, neg.expiresAt)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `transient 503 writes no peer hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = FakeCoverMappingDao(),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 503, body = "", headers = emptyMap()) },
                clockMs = { 6_000L },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )
            resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            assertTrue(hintDao.store.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `manual cover wins and writes no peer hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val manualDao = FakeManualCoverDao()
            manualDao.store["SDAB-047"] = ManualCoverEntity(
                normalizedCode = "SDAB-047",
                coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                source = "hornyjav",
                updatedAt = 10L
            )
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = FakeCoverMappingDao(),
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url -> error("manual cover must not trigger network: $url") },
                manualCoverDao = manualDao,
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "sdab-047",
                code = "SDAB-047",
                title = "SDAB-047",
                category = "",
                coverUrl = "https://ltx.example/sdab-047.webp",
                siteId = LTXJAV_SITE_ID
            )
            val resolved = resolver.resolveCover(ltxVideo)
            assertTrue(resolved.isManualCover)
            assertTrue(hintDao.store.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `probeCanonical123AvCover writes hint with empty source fields and never LTX source`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 200, body = fullDetailHtml(), headers = emptyMap()) },
                clockMs = { 7_000L },
                peerVideoHintDao = hintDao
            )
            val leaked123 = Video(
                id = "ipx-589-uncensored-leaked",
                code = "IPX-589-U",
                title = "IPX-589-U",
                category = "",
                coverUrl = "https://img.123.example/ipx-589-leak.jpg",
                detailPath = "/cn/v/ipx-589-uncensored-leaked",
                siteId = DEFAULT_SITE_ID
            )

            val resolved = resolver.resolveCover(leaked123)
            assertTrue(resolved.isCoverResolvedFromPeer)
            val hint = hintDao.get("IPX-589", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertTrue(hint.hasDetailFields)
            assertEquals("ipx-589", hint.peerVideoId)
            assertEquals("/cn/v/ipx-589", hint.peerDetailPath)
            // 123 同站衍生版来源：绝不能写入 LTX 来源字段
            assertEquals("", hint.sourceSiteId)
            assertEquals("", hint.sourceVideoId)
            assertEquals("", hint.sourceDetailPath)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `allowSearchFallback false with 404 does not write miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { HttpResponse(code = 404, body = "", headers = emptyMap()) },
                clockMs = { 8_000L },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            resolver.resolveCover(ltxVideo, allowSearchFallback = false)

            assertTrue("未执行搜索兜底时不得写 miss 提示", hintDao.store.isEmpty())
            assertEquals(0, hintDao.upsertCount)
            val neg = coverDao.get("SNOS-461")
            assertNotNull(neg)
            assertTrue(neg!!.isNegativeHit)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `200 parsed without cover plus search no match keeps full hit and never writes miss hint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    if (url.contains("/cn/search")) {
                        HttpResponse(
                            code = 200,
                            body = """<html><body><div class="pagehead__count">0个视频</div></body></html>""",
                            headers = emptyMap()
                        )
                    } else {
                        HttpResponse(code = 200, body = fullDetailHtml(includeCover = false), headers = emptyMap())
                    }
                },
                clockMs = { 9_000L },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            resolver.resolveCover(ltxVideo, allowSearchFallback = true)

            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertTrue(hint.hasDetailFields)
            assertEquals("这是简介", hint.synopsis)
            assertEquals(1, hintDao.upsertCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `search card matched without cover writes partial hint and never writes miss`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coverDao = FakeCoverMappingDao()
            val hintDao = FakePeerVideoHintDao()
            val resolver = CrossSiteCoverResolver(
                siteRegistry = testRegistry(),
                coverMappingDao = coverDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                httpFetcher = { url ->
                    when {
                        url.contains("/cn/search") -> HttpResponse(
                            code = 200,
                            body = """
                                <html><body>
                                  <div class="card">
                                    <a class="card__cover" href="/cn/v/snos-461-uncensored-leak"></a>
                                    <div class="card__title"><a href="/cn/v/snos-461-uncensored-leak">SNOS-461</a></div>
                                  </div>
                                </body></html>
                            """.trimIndent(),
                            headers = emptyMap()
                        )
                        else -> HttpResponse(code = 404, body = "", headers = emptyMap())
                    }
                },
                clockMs = { 10_000L },
                peerVideoHintDao = hintDao
            )
            val ltxVideo = Video(
                id = "snos-461",
                code = "SNOS-461",
                title = "SNOS-461",
                category = "",
                coverUrl = "https://ltx.example/thumb.jpg",
                siteId = LTXJAV_SITE_ID
            )

            val resolved = resolver.resolveCover(ltxVideo, allowSearchFallback = true)
            assertEquals("https://ltx.example/thumb.jpg", resolved.coverUrl)
            assertFalse(resolved.isCoverResolvedFromPeer)

            val hint = hintDao.get("SNOS-461", DEFAULT_SITE_ID)
            assertNotNull(hint)
            assertEquals(PEER_HINT_STATUS_HIT, hint!!.status)
            assertFalse(hint.hasDetailFields)
            assertEquals("snos-461-uncensored-leak", hint.peerVideoId)
            assertEquals("/cn/v/snos-461-uncensored-leak", hint.peerDetailPath)
            val neg = coverDao.get("SNOS-461")
            assertNotNull(neg)
            assertTrue(neg!!.isNegativeHit)
        } finally {
            scope.cancel()
        }
    }
}
