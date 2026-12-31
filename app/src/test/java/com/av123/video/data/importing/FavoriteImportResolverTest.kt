package com.av123.video.data.importing

import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.PEER_HINT_STATUS_MISS
import com.av123.video.data.crosssite.PeerVideoHint
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteImportResolverTest {

    private class FakeSite(
        private val config: JsoupSiteConfig,
        private val detailHandler: suspend (Video) -> VideoDetail = { throw HttpStatusException(404, "not found") },
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, _ ->
            CategoryPage(videos = emptyList(), totalCount = 0, siteId = config.id)
        }
    ) : VideoSite {
        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"
        var searchCalls = 0
        var detailCalls = 0
        val fetchedIds = mutableListOf<String>()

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
            searchCalls++
            return searchHandler(keyword, page)
        }

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
            fetchVideoDetailMainOnly(reference)

        override suspend fun fetchVideoDetailMainOnly(reference: Video): VideoDetail {
            detailCalls++
            fetchedIds += reference.id
            return detailHandler(reference)
        }

        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

    private val avConfig = JsoupSiteConfig(
        id = DEFAULT_SITE_ID,
        displayName = "123",
        baseUrl = "https://123.example",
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

    private fun buildRegistry(avSite: VideoSite, ltxSite: VideoSite): SiteRegistry = SiteRegistry(
        bundleProvider = {
            SiteConfigBundle(schemaVersion = 2, version = 1, sites = listOf(avConfig, ltxConfig))
        },
        customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
    )

    private fun noDelayLimiter() = CrossSiteRateLimiter(maxConcurrency = 1, minIntervalMs = 0L)

    @Test
    fun `shared 123 search runs only once when both uncensored and censored are enabled`() = runBlocking {
        val ltx = FakeSite(ltxConfig)
        val av = FakeSite(
            avConfig,
            searchHandler = { _, _ ->
                CategoryPage(
                    videos = listOf(
                        Video(id = "ssis-123", title = "SSIS-123", category = "", code = "SSIS-123", siteId = DEFAULT_SITE_ID),
                        Video(id = "ssis-123-uncensored-leaked", title = "SSIS-123-U", category = "", code = "SSIS-123", siteId = DEFAULT_SITE_ID)
                    ),
                    totalCount = 2,
                    siteId = DEFAULT_SITE_ID
                )
            },
            detailHandler = { ref ->
                VideoDetail(
                    video = Video(
                        id = ref.id,
                        title = "Detail ${ref.id}",
                        category = "",
                        code = "SSIS-123",
                        siteId = DEFAULT_SITE_ID
                    ),
                    relatedStatic = emptyList()
                )
            }
        )
        val registry = buildRegistry(av, ltx)
        val resolver = FavoriteImportResolver(
            siteProvider = registry::siteFor,
            siteRegistry = registry,
            rateLimiter = noDelayLimiter()
        )

        val result = resolver.resolve(
            normalizedCode = "SSIS-123",
            sources = listOf(
                ImportSourceOption.LTX,
                ImportSourceOption.AV123_UNCENSORED,
                ImportSourceOption.AV123_CENSORED
            )
        )

        assertTrue(result is ImportResolveResult.Found)
        val found = result as ImportResolveResult.Found
        assertEquals(ImportSourceOption.AV123_UNCENSORED, found.source)
        assertEquals("ssis-123-uncensored-leaked", found.video.id)
        assertEquals(1, av.searchCalls)
        assertEquals(listOf("ssis-123-uncensored-leaked"), av.fetchedIds)
    }

    @Test
    fun `ignores miss hint cache so previously not found codes are rechecked`() = runBlocking {
        val ltx = FakeSite(
            ltxConfig,
            detailHandler = { ref ->
                VideoDetail(
                    video = Video(id = ref.id, title = "[LTX ABC-001] Found", category = "", code = "ABC-001", siteId = LTXJAV_SITE_ID),
                    relatedStatic = emptyList()
                )
            }
        )
        val av = FakeSite(avConfig)
        val registry = buildRegistry(av, ltx)
        val expiredMiss = PeerVideoHint(
            normalizedCode = "ABC-001",
            peerSiteId = LTXJAV_SITE_ID,
            status = PEER_HINT_STATUS_MISS,
            expiresAt = Long.MAX_VALUE
        )
        val resolver = FavoriteImportResolver(
            siteProvider = registry::siteFor,
            siteRegistry = registry,
            rateLimiter = noDelayLimiter(),
            lookupHintByCode = { _, _ -> expiredMiss }
        )

        val result = resolver.resolve("ABC-001", listOf(ImportSourceOption.LTX))

        assertTrue(result is ImportResolveResult.Found)
        assertEquals(1, ltx.detailCalls)
    }

    @Test
    fun `rate limit on higher priority source does not downgrade to lower priority source`() = runBlocking {
        val ltx = FakeSite(
            ltxConfig,
            detailHandler = { throw HttpStatusException(429, "Too Many Requests") }
        )
        val av = FakeSite(
            avConfig,
            detailHandler = { ref ->
                VideoDetail(
                    video = Video(id = ref.id, title = "Fallback", category = "", code = "ABC-002", siteId = DEFAULT_SITE_ID),
                    relatedStatic = emptyList()
                )
            }
        )
        val registry = buildRegistry(av, ltx)
        val resolver = FavoriteImportResolver(
            siteProvider = registry::siteFor,
            siteRegistry = registry,
            rateLimiter = noDelayLimiter()
        )

        val result = resolver.resolve(
            "ABC-002",
            listOf(ImportSourceOption.LTX, ImportSourceOption.AV123_CENSORED)
        )

        assertTrue(result is ImportResolveResult.TransientFailure)
        assertTrue((result as ImportResolveResult.TransientFailure).isRateLimited)
        assertEquals(0, av.detailCalls)
        assertEquals(0, av.searchCalls)
    }

    @Test
    fun `fc2 code is skipped when only censored 123 is selected`() = runBlocking {
        val ltx = FakeSite(ltxConfig)
        val av = FakeSite(
            avConfig,
            detailHandler = { ref ->
                VideoDetail(
                    video = Video(id = ref.id, title = "FC2", category = "", code = "FC2-PPV-4025269", siteId = DEFAULT_SITE_ID),
                    relatedStatic = emptyList()
                )
            }
        )
        val registry = buildRegistry(av, ltx)
        val resolver = FavoriteImportResolver(
            siteProvider = registry::siteFor,
            siteRegistry = registry,
            rateLimiter = noDelayLimiter()
        )

        val result = resolver.resolve(
            "FC2-PPV-4025269",
            listOf(ImportSourceOption.AV123_CENSORED)
        )

        assertEquals(ImportResolveResult.NotFound, result)
        assertEquals(0, av.detailCalls)
        assertEquals(0, av.searchCalls)
    }
}
