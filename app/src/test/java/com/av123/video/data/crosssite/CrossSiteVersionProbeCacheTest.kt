package com.av123.video.data.crosssite

import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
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
import java.io.IOException

/** 07-version-dedup：探测结果的 TTL 缓存、key 方向性与失败不缓存 */
class CrossSiteVersionProbeCacheTest {

    private class FakeVideoSite(
        private val config: JsoupSiteConfig,
        private val detailHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) },
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, page ->
            CategoryPage(
                videos = emptyList(),
                pagination = Pagination(page, 1),
                siteId = config.id
            )
        }
    ) : VideoSite {
        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"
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
        ): CategoryPage =
            CategoryPage(videos = emptyList(), siteId = config.id)
        override suspend fun search(keyword: String, page: Int): CategoryPage =
            searchHandler(keyword, page)
        override suspend fun fetchVideoDetail(reference: Video): VideoDetail = detailHandler(reference)
        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
    }

    private fun registry(avSite: VideoSite, ltxSite: VideoSite): SiteRegistry = SiteRegistry(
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
                        videoPathSegment = "video",
                        parserKind = "ltxjav"
                    )
                )
            )
        },
        customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
    )

    private fun ltxVideo(): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461 LTX",
        category = "",
        detailPath = "/video/snos-461",
        siteId = LTXJAV_SITE_ID
    )

    private fun avDetail(): VideoDetail = VideoDetail(
        video = Video(
            id = "snos-461",
            code = "SNOS-461",
            title = "SNOS-461",
            category = "",
            detailPath = "/cn/v/snos-461",
            siteId = DEFAULT_SITE_ID
        ),
        relatedStatic = emptyList()
    )

    @Test
    fun `probe is cached within TTL and refreshed after expiry using injected clock`() = runBlocking {
        var detailCalls = 0
        var now = 1_000L
        val avSite = FakeVideoSite(
            config = JsoupSiteConfig(
                id = DEFAULT_SITE_ID,
                displayName = "123av",
                baseUrl = "https://123av.example",
                localePath = "cn",
                videoPathSegment = "v",
                parserKind = "123av"
            ),
            detailHandler = {
                detailCalls += 1
                avDetail()
            }
        )
        val ltxSite = FakeVideoSite(
            config = JsoupSiteConfig(
                id = LTXJAV_SITE_ID,
                displayName = "LTX",
                baseUrl = "https://ltx.example",
                localePath = "",
                videoPathSegment = "video",
                parserKind = "ltxjav"
            )
        )
        val resolver = CrossSiteVersionResolver(
            siteRegistry = registry(avSite, ltxSite),
            clockMs = { now }
        )
        resolver.clearVersionProbeCacheForTest()

        val first = resolver.resolveVersions(ltxVideo())
        assertEquals(1, detailCalls)
        assertEquals(1, first.size)
        assertEquals(DEFAULT_SITE_ID, first.single().siteId)

        val second = resolver.resolveVersions(ltxVideo())
        assertEquals(first, second)
        assertEquals(1, detailCalls)

        now += CrossSiteVersionResolver.VERSION_PROBE_TTL_MS + 1L
        resolver.resolveVersions(ltxVideo())
        assertEquals(2, detailCalls)
    }

    @Test
    fun `cache key ignores source site so same peer probe is shared across directions`() = runBlocking {
        var detailCalls = 0
        val avSite = FakeVideoSite(
            config = JsoupSiteConfig(
                id = DEFAULT_SITE_ID,
                displayName = "123av",
                baseUrl = "https://123av.example",
                localePath = "cn",
                videoPathSegment = "v",
                parserKind = "123av"
            ),
            detailHandler = {
                detailCalls += 1
                avDetail()
            }
        )
        val resolver = CrossSiteVersionResolver(siteRegistry = registry(avSite, FakeVideoSite(LTX_CONFIG)))
        resolver.clearVersionProbeCacheForTest()

        // 两次调用的 sourceVideo.siteId 相反（A→B 与 B→A），peer 与番号相同
        val fromLtx = resolver.probePeerVersions(ltxVideo(), "snos-461", DEFAULT_SITE_ID)
        val fromAv = resolver.probePeerVersions(
            Video(id = "snos-461", code = "SNOS-461", title = "SNOS-461", category = "", siteId = DEFAULT_SITE_ID),
            "snos-461",
            DEFAULT_SITE_ID
        )
        assertEquals(fromLtx, fromAv)
        assertEquals(1, detailCalls)
    }

    @Test
    fun `empty probe result is cached and does not hit network twice`() = runBlocking {
        var searchCalls = 0
        val avSite = FakeVideoSite(
            config = AV_CONFIG,
            detailHandler = { VideoDetail(null, emptyList()) },
            searchHandler = { _, page ->
                searchCalls += 1
                CategoryPage(
                    videos = emptyList(),
                    pagination = Pagination(page, 1),
                    siteId = DEFAULT_SITE_ID
                )
            }
        )
        val resolver = CrossSiteVersionResolver(siteRegistry = registry(avSite, FakeVideoSite(LTX_CONFIG)))
        resolver.clearVersionProbeCacheForTest()

        assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
        assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
        assertEquals(1, searchCalls)
    }

    @Test
    fun `transient detail failure does not cache empty probe result`() = runBlocking {
        var detailCalls = 0
        var searchCalls = 0
        val avSite = FakeVideoSite(
            config = AV_CONFIG,
            detailHandler = {
                detailCalls += 1
                throw IOException("temporary detail failure")
            },
            searchHandler = { _, page ->
                searchCalls += 1
                CategoryPage(
                    videos = emptyList(),
                    pagination = Pagination(page, 1),
                    siteId = DEFAULT_SITE_ID
                )
            }
        )
        val resolver = CrossSiteVersionResolver(siteRegistry = registry(avSite, FakeVideoSite(LTX_CONFIG)))
        resolver.clearVersionProbeCacheForTest()

        assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
        val firstDetailCalls = detailCalls
        val firstSearchCalls = searchCalls
        assertTrue(firstDetailCalls > 0)

        // 详情瞬时失败 + 搜索空结果不能当作“确认不存在”写 10 分钟空缓存
        assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
        assertTrue("第二次应重新探测详情", detailCalls > firstDetailCalls)
        assertTrue("第二次应重新探测搜索", searchCalls > firstSearchCalls)
    }

    @Test
    fun `network exception is not cached and next call retries`() = runBlocking {
        var failSearch = true
        var searchCalls = 0
        val hit = Video(
            id = "snos-461",
            code = "SNOS-461",
            title = "SNOS-461",
            category = "",
            detailPath = "/cn/v/snos-461",
            siteId = DEFAULT_SITE_ID
        )
        val avSite = FakeVideoSite(
            config = AV_CONFIG,
            detailHandler = { VideoDetail(null, emptyList()) },
            searchHandler = { _, page ->
                searchCalls += 1
                if (failSearch) throw IOException("temporary network failure")
                CategoryPage(
                    videos = listOf(hit),
                    pagination = Pagination(page, 1),
                    siteId = DEFAULT_SITE_ID
                )
            }
        )
        val resolver = CrossSiteVersionResolver(siteRegistry = registry(avSite, FakeVideoSite(LTX_CONFIG)))
        resolver.clearVersionProbeCacheForTest()

        assertTrue(resolver.resolveVersions(ltxVideo()).isEmpty())
        assertEquals(1, searchCalls)

        failSearch = false
        val retried = resolver.resolveVersions(ltxVideo())
        assertEquals(2, searchCalls)
        assertEquals(
            listOf(VideoVersionLink(videoId = "snos-461", label = "123有码", path = "/cn/v/snos-461")),
            retried
        )
    }

    /**
     * 冷启动切换版本：LTX 页探测到 123 版本后，反向缓存应让 123 页直接命中，
     * 不再依赖"对端详情缓存已存在"这一前提。
     */
    @Test
    fun `cold start switch back hits reverse seeded cache without second probe`() = runBlocking {
        var avDetailCalls = 0
        var ltxDetailCalls = 0
        val avSite = FakeVideoSite(
            config = AV_CONFIG,
            detailHandler = {
                avDetailCalls += 1
                avDetail()
            }
        )
        val ltxSite = FakeVideoSite(
            config = LTX_CONFIG,
            detailHandler = {
                ltxDetailCalls += 1
                VideoDetail(ltxVideo(), emptyList())
            }
        )
        val resolver = CrossSiteVersionResolver(siteRegistry = registry(avSite, ltxSite))
        resolver.clearVersionProbeCacheForTest()

        // 第一次：从 LTX 页探测 123 版本
        val fromLtx = resolver.resolveVersions(ltxVideo())
        assertEquals(1, avDetailCalls)
        assertEquals(DEFAULT_SITE_ID, fromLtx.single().siteId)

        // 第二次：切到 123 页（从未缓存过 123 详情），应命中反向缓存，不再请求 LTX
        val avVideo = Video(
            id = "snos-461",
            code = "SNOS-461",
            title = "SNOS-461",
            category = "",
            detailPath = "/cn/v/snos-461",
            siteId = DEFAULT_SITE_ID
        )
        val back = resolver.resolveVersions(avVideo)
        assertEquals(1, avDetailCalls)
        assertEquals(0, ltxDetailCalls)
        assertEquals(LTXJAV_SITE_ID, back.single().siteId)
    }

    @Test
    fun `resolveVersions emits fetched peer VideoDetail for cache warm-up and skips search-only hits`() = runBlocking {
        val fetchedDetails = mutableListOf<VideoDetail>()
        val avSite = FakeVideoSite(
            config = AV_CONFIG,
            detailHandler = { avDetail() }
        )
        val resolver = CrossSiteVersionResolver(
            siteRegistry = registry(avSite, FakeVideoSite(LTX_CONFIG))
        )
        resolver.clearVersionProbeCacheForTest()

        val links = resolver.resolveVersions(ltxVideo()) { detail ->
            fetchedDetails += detail
        }
        assertEquals(1, links.size)
        assertEquals(1, fetchedDetails.size)
        assertEquals("snos-461", fetchedDetails.single().video?.id)
        assertEquals(DEFAULT_SITE_ID, fetchedDetails.single().video?.siteId)

        // 搜索兜底命中的简略卡片不应触发详情缓存预热回调
        val searchOnlyDetails = mutableListOf<VideoDetail>()
        val searchOnlyAvSite = FakeVideoSite(
            config = AV_CONFIG,
            detailHandler = { VideoDetail(null, emptyList()) },
            searchHandler = { _, page ->
                CategoryPage(
                    videos = listOf(
                        Video(
                            id = "snos-461",
                            code = "SNOS-461",
                            title = "Search Card",
                            category = "",
                            detailPath = "/cn/v/snos-461",
                            siteId = DEFAULT_SITE_ID
                        )
                    ),
                    pagination = Pagination(page, 1),
                    siteId = DEFAULT_SITE_ID
                )
            }
        )
        val searchResolver = CrossSiteVersionResolver(
            siteRegistry = registry(searchOnlyAvSite, FakeVideoSite(LTX_CONFIG))
        )
        searchResolver.clearVersionProbeCacheForTest()

        val searchLinks = searchResolver.resolveVersions(ltxVideo()) { detail ->
            searchOnlyDetails += detail
        }
        assertEquals(1, searchLinks.size)
        assertTrue(searchOnlyDetails.isEmpty())
    }

    private companion object {
        val AV_CONFIG = JsoupSiteConfig(
            id = DEFAULT_SITE_ID,
            displayName = "123av",
            baseUrl = "https://123av.example",
            localePath = "cn",
            videoPathSegment = "v",
            parserKind = "123av"
        )
        val LTX_CONFIG = JsoupSiteConfig(
            id = LTXJAV_SITE_ID,
            displayName = "LTX",
            baseUrl = "https://ltx.example",
            localePath = "",
            videoPathSegment = "video",
            parserKind = "ltxjav"
        )
    }
}
