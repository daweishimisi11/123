package com.av123.video.data.source

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LtxJavParsersTest {

    private val baseUrl = "https://ltxjav.com/"

    private fun readFixture(name: String): String =
        checkNotNull(
            this::class.java.classLoader?.getResource("fixtures/ltxjav/$name")?.readText()
        ) { "Missing fixture: fixtures/ltxjav/$name" }

    @Test
    fun parseHomeFeed_skipsNewVideos_keepsRestoredAndUncensored_extractsLazySrcAndChips() {
        val html = readFixture("home.html")
        val feed = LtxJavParsers.parseHomeFeed(html, baseUrl)

        assertEquals(LTXJAV_SITE_ID, feed.siteId)
        assertTrue(feed.featured.isEmpty())
        assertTrue(feed.hot.isEmpty())
        assertTrue(feed.latest.isEmpty())

        assertEquals(2, feed.extraSections.size)
        val restored = feed.extraSections[0]
        assertEquals("Jasna LTX Restored", restored.title)
        assertEquals("/videos?category=ltx-restored", restored.morePath)
        assertEquals("xv-1087", restored.videos.first().id)
        assertEquals("https://ltxjav.com/thumbnail/xv-1087/cover.webp", restored.videos.first().coverUrl)

        val uncensored = feed.extraSections[1]
        assertEquals("Uncensored", uncensored.title)
        assertEquals("/videos?category=uncensored", uncensored.morePath)
        assertEquals("91kcm-145", uncensored.videos.first().id)
        assertEquals("https://ltxjav.com/thumbnail/91kcm-145/thumbnail.webp", uncensored.videos.first().coverUrl)

        // Ensure #vidsRow New Videos card ssni-935 is NOT present in home sections
        val allHomeIds = feed.allVideos.map { it.id }.toSet()
        assertFalse("ssni-935" in allHomeIds)
        assertTrue("xv-1087" in allHomeIds)
        assertTrue("91kcm-145" in allHomeIds)

        assertEquals("全部", feed.categories.first())
        assertTrue("Drama" in feed.categories)
        assertTrue("Big Tits" in feed.categories)

        val quick = feed.navGroups.firstOrNull { it.title == null }
        assertNotNull(quick)
        assertTrue(quick!!.channels.any { it.path == "/videos" })
        assertTrue(quick.channels.any { it.path == "/idols" })

        val studios = feed.navGroups.firstOrNull { it.title == "Top Studios" }
        assertNotNull(studios)
        assertTrue(studios!!.channels.any { it.path == "/videos?studio=moodyz" })

        val topIdols = feed.navGroups.firstOrNull { it.title == "Top Idols" }
        assertNotNull(topIdols)
        assertTrue(topIdols!!.channels.any { it.path == "/idol/arina-arata" })
    }

    @Test
    fun parseVideosListJson_calculatesPagination32PerPage_andOmitsDurationFilter() {
        val json = readFixture("videos-list.json")
        val page = LtxJavParsers.parseVideosListJson(
            jsonText = json,
            baseUrl = baseUrl,
            page = 1,
            requestPathAndQuery = "/videos?cat=drama&tag=big-tits"
        )

        assertEquals(LTXJAV_SITE_ID, page.siteId)
        assertEquals(2, page.videos.size)
        assertEquals("ssni-935", page.videos[0].id)
        assertEquals("SSNI-935", page.videos[0].code)
        assertEquals("https://ltxjav.com/embed/ssni-935", page.videos[0].embedUrl)
        assertEquals(305, page.totalCount)
        assertNotNull(page.pagination)
        assertEquals(1, page.pagination!!.currentPage)
        assertEquals(10, page.pagination!!.totalPages)

        assertTrue(page.filters.none { it.key == "duration" })
        val catFilter = page.filters.first { it.key == "cat" }
        assertEquals("drama", catFilter.selectedValue)
        val tagFilter = page.filters.first { it.key == "tag" }
        assertEquals("big-tits", tagFilter.selectedValue)
        assertEquals(1, tagFilter.maxSelections)
        assertEquals("sort", page.filters.last().key)
    }

    @Test
    fun parseSearch_strictlySetsPaginationNull_andIgnoresIdolRowInHtml() {
        val json = readFixture("search-list.json")
        val jsonPage = LtxJavParsers.parseSearchListJson(json, baseUrl)
        assertNull(jsonPage.pagination)
        assertEquals(2, jsonPage.videos.size)
        assertEquals(1, jsonPage.entries.size)
        assertEquals("三上悠亜", jsonPage.entries.first().japaneseName)

        val idolSearchHtml = readFixture("idols-search.html")
        val htmlPage = LtxJavParsers.parseSearchHtml(idolSearchHtml, baseUrl)
        assertNull(htmlPage.pagination)
        assertEquals(1, htmlPage.videos.size)
        assertEquals("tek-071", htmlPage.videos.first().id)

        val videoSearchHtml = readFixture("video-search.html")
        val singleVideoPage = LtxJavParsers.parseSearchHtml(videoSearchHtml, baseUrl)
        assertNull(singleVideoPage.pagination)
        assertEquals("snos-461", singleVideoPage.videos.single().id)
    }

    @Test
    fun parseIdolsListAndIdolDetail_extractsJapaneseAliasAndMedia() {
        val idolsJson = readFixture("idols-list.json")
        val idolsPage = LtxJavParsers.parseIdolsListJson(idolsJson, baseUrl, page = 1, "/idols?sort=trending")
        assertTrue(idolsPage.isIndex)
        assertEquals(3, idolsPage.entries.size)
        assertEquals("/idol/yua-mikami", idolsPage.entries[1].path)
        assertEquals(33, idolsPage.pagination?.totalPages)

        val idolHtml = readFixture("idol-detail.html")
        val mediaJson = readFixture("idol-media.json")
        val detailPage = LtxJavParsers.parseIdolDetailHtml(
            html = idolHtml,
            baseUrl = baseUrl,
            page = 1,
            requestPathAndQuery = "/idol/yua-mikami",
            mediaJsonText = mediaJson
        )
        assertNotNull(detailPage.actressProfile)
        assertEquals("Yua Mikami", detailPage.actressProfile!!.name)
        assertEquals("三上悠亜", detailPage.actressProfile!!.japaneseName)
        assertEquals("Yua Mikami (三上悠亜)", detailPage.actressProfile!!.displayName())
        assertEquals(2, detailPage.pagination?.totalPages)
        assertEquals("tek-071", detailPage.videos.single().id)
    }

    @Test
    fun parseVideoDetailAndEmbed_extractsMetaAndDirectM3u8() {
        val detailHtml = readFixture("video-detail.html")
        val video = LtxJavParsers.parseVideoDetail(detailHtml, baseUrl, "snos-461")
        assertNotNull(video)
        video!!
        assertEquals(LTXJAV_SITE_ID, video.siteId)
        assertEquals("SNOS-461", video.code)
        assertEquals("https://ltxjav.com/embed/snos-461", video.embedUrl)
        assertEquals("https://media6.ltxjav.com/poster/snos-461/cover.jpg", video.coverUrl)
        assertEquals(2026, video.year)
        assertTrue(video.infoRows.any { it.label == "发行日期" && it.value == "2026-11-06" })
        assertTrue(video.infoRows.any { row -> row.chips.any { it.path == "/idol/kanna-seto" } })
        assertTrue(video.infoRows.any { row -> row.chips.any { it.path == "/videos?tag=big-tits" } })

        val related = LtxJavParsers.parseRelatedVideosFromDetailHtml(detailHtml, baseUrl)
        assertEquals("sone-638", related.single().id)

        val embedHtml = readFixture("embed-player.html")
        val m3u8 = LtxJavParsers.parseEmbedM3u8Url(embedHtml)
        assertEquals("https://media8.ltxjav.com/videos/snos-461/playlist.m3u8", m3u8)
    }

    @Test
    fun parseVideoDetail_returnsNullOnSoft404OrHomepageRedirect() = runBlocking {
        val homeHtml = readFixture("home.html")
        assertNull(LtxJavParsers.parseVideoDetail(homeHtml, baseUrl, "missing-999"))
        assertNull(LtxJavParsers.parseVideoDetail("<html><body><h1>Not Found</h1></body></html>", baseUrl, "missing-999"))

        val ds = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, version = 3, baseUrl = baseUrl) },
            httpGet = { _, _ -> homeHtml }
        )
        val detail = ds.fetchVideoDetail(
            com.av123.video.data.model.Video(
                id = "missing-999",
                title = "",
                category = "",
                detailPath = "/video/missing-999",
                siteId = LTXJAV_SITE_ID
            )
        )
        assertNull(detail.video)
    }

    @Test
    fun dataSource_videosFiltersDoNotLeakAcrossCalls_andIdolPage2FallsBackToSsrPage2() = runBlocking {
        val categoryHtml = readFixture("category-videos.html")
        val idolHtml = readFixture("idol-detail.html")
        val requestedUrls = mutableListOf<String>()
        val emptyListJson = """{"html":"","has_more":false,"next_page":null,"total":0,"page":1,"count":0}"""

        val ds = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, version = 3, baseUrl = baseUrl) },
            httpGet = { url, _ ->
                requestedUrls += url
                when {
                    url.endsWith("/videos") -> categoryHtml
                    url.contains("/videos/list") -> emptyListJson
                    url.contains("/idol/media") -> error("media api unavailable")
                    url.endsWith("/idol/yua-mikami?page=2") -> idolHtml.replace("tek-071", "page2-tek-071")
                    url.contains("/idol/yua-mikami") -> idolHtml
                    else -> ""
                }
            }
        )

        val firstPage = ds.fetchByPath("/videos", "视频", 1, mapOf("cat" to "drama"))
        assertEquals("drama", firstPage.filters.first { it.key == "cat" }.selectedValue)

        val secondPage = ds.fetchByPath("/videos", "视频", 1, emptyMap())
        assertEquals("", secondPage.filters.first { it.key == "cat" }.selectedValue)

        requestedUrls.clear()
        val idolPage2 = ds.fetchByPath("/idol/yua-mikami", "Yua Mikami", 2)
        assertTrue(requestedUrls.any { it.endsWith("/idol/yua-mikami?page=2") })
        assertEquals(2, idolPage2.videos.size)
        assertTrue(idolPage2.videos.any { it.id == "page2-tek-071" })
    }

    @Test
    fun resolveDirectPlayback_attachesSiteRefererOriginAndUserAgentHeaders() = runBlocking {
        val embedHtml = readFixture("embed-player.html")
        var capturedEmbedHeaders: Map<String, String> = emptyMap()
        val ds = LtxJavVideoDataSource(
            configProvider = {
                JsoupSiteConfig(
                    id = LTXJAV_SITE_ID,
                    version = 2,
                    baseUrl = baseUrl,
                    sendSiteReferer = true,
                    userAgent = "CustomAgent/1.0"
                )
            },
            httpGet = { _, headers ->
                capturedEmbedHeaders = headers
                embedHtml
            }
        )

        val video = com.av123.video.data.model.Video(
            id = "snos-461",
            title = "SNOS-461",
            category = "",
            sourcePageUrl = "https://ltxjav.com/video/snos-461",
            embedUrl = "https://ltxjav.com/embed/snos-461",
            siteId = LTXJAV_SITE_ID
        )

        val source = ds.resolveDirectPlayback(video, 0)
        assertNotNull(source)
        assertEquals("https://media8.ltxjav.com/videos/snos-461/playlist.m3u8", source!!.url)
        assertEquals("https://ltxjav.com/embed/snos-461", source.headers["Referer"])
        assertEquals("https://ltxjav.com", source.headers["Origin"])
        assertEquals("CustomAgent/1.0", source.headers["User-Agent"])
        assertEquals("https://ltxjav.com/video/snos-461", capturedEmbedHeaders["Referer"])
        assertEquals("https://ltxjav.com", capturedEmbedHeaders["Origin"])
    }
}
