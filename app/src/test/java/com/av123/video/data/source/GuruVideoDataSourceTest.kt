package com.av123.video.data.source

import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class GuruVideoDataSourceTest {

    private val baseConfig = SiteConfigLoader.fallbackGuru.copy(enabled = true)

    private fun readFixture(name: String): String {
        val fromApp = File("../docs/designs/guru/guru-fixtures/$name")
        val file = if (fromApp.isFile) fromApp else File("docs/designs/guru/guru-fixtures/$name")
        assertTrue("缺少样本文件: ${file.absolutePath}", file.isFile)
        return file.readText()
    }

    @Test
    fun resolveDirectPlayback_passesKtAcctokenSameOriginHeadersAndNeverUsesEmbed() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val source = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, _ ->
                requestedUrls += url
                HttpResponse(
                    code = 200,
                    body = readFixture("video-detail.html"),
                    finalUrl = url,
                    setCookies = listOf(
                        "PHPSESSID=sess123; Path=/; HttpOnly",
                        "kt_acctoken=tok_valid_1; Max-Age=86400; Path=/; Secure",
                        "kt_acctoken=; Max-Age=0; Path=/"
                    )
                )
            }
        )
        val video = Video(
            id = "video-a",
            title = "Sample",
            category = "",
            sourcePageUrl = "https://www.guru.porn/videos/video-a/",
            detailPath = "/videos/video-a/",
            episodes = listOf(
                Episode(name = "1080p", url = "stale"),
                Episode(name = "720p", url = "stale"),
                Episode(name = "480p", url = "stale")
            ),
            siteId = GURU_SITE_ID
        )

        val defaultPlayback = source.resolveDirectPlayback(video, episodeIndex = 1)
        assertNotNull(defaultPlayback)
        assertEquals("https://www.guru.porn/videos/video-a/", requestedUrls.single())
        assertTrue(defaultPlayback!!.url.contains("/get_file/0/FILE_TOKEN_REDACTED.mp4/?v-acctoken=ACCTOKEN_REDACTED"))
        assertFalse(defaultPlayback.url.contains("/embed/"))
        assertEquals("kt_acctoken=tok_valid_1", defaultPlayback.headers["Cookie"])
        assertEquals("https://www.guru.porn/", defaultPlayback.headers["Referer"])
        assertEquals("https://www.guru.porn", defaultPlayback.headers["Origin"])

        val hdPlayback = source.resolveDirectPlayback(video, episodeIndex = 0)
        assertNotNull(hdPlayback)
        assertTrue(hdPlayback!!.url.contains("/get_file/"))
    }

    @Test
    fun resolveDirectPlayback_throwsWrongIpAndReturnsNullOn404() = runBlocking {
        val wrongIpSource = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, _ -> HttpResponse(code = 403, body = "Wrong IP", finalUrl = url) }
        )
        val ref = Video(
            id = "video-a",
            title = "Sample",
            category = "",
            sourcePageUrl = "https://www.guru.porn/videos/video-a/",
            siteId = GURU_SITE_ID
        )
        try {
            wrongIpSource.resolveDirectPlayback(ref)
            fail("预期抛出 GuruWrongIpException")
        } catch (expected: GuruWrongIpException) {
            assertTrue(expected.message.orEmpty().contains("Wrong IP"))
        }

        val soft404Source = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, _ -> HttpResponse(code = 200, body = readFixture("404-soft.html"), finalUrl = url) }
        )
        assertNull(soft404Source.resolveDirectPlayback(ref))
        assertNull(soft404Source.fetchVideoDetail(ref).video)

        val plain403Source = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, _ -> HttpResponse(code = 403, body = "Forbidden", finalUrl = url) }
        )
        assertNull(plain403Source.resolveDirectPlayback(ref))
    }

    @Test
    fun searchAndBrokenRoutes_enforcePrettyPathAndBlockWithoutNetwork() = runBlocking {
        val calls = mutableListOf<String>()
        val source = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, _ ->
                calls += url
                val body = when {
                    url.contains("/search/keyword/2/") -> readFixture("search-page2.html")
                    url.contains("/categories/") -> readFixture("category-list.html")
                    url.contains("/tags/") -> readFixture("tags-list.html")
                    url.contains("/models/") -> readFixture("models-list.html")
                    url.contains("/sites/") -> readFixture("sites-list.html")
                    url.contains("/search_suggestion.php") -> readFixture("search-suggestion.json")
                    url.contains("/get_related_videos.php") -> readFixture("api-related-videos.html")
                    else -> readFixture("home.html")
                }
                HttpResponse(code = 200, body = body, finalUrl = url)
            }
        )

        val searchPage2 = source.search("keyword", page = 2)
        assertEquals("https://www.guru.porn/search/keyword/2/", calls.last())
        assertEquals(2, searchPage2.pagination?.currentPage)
        assertEquals(27, searchPage2.pagination?.totalPages)

        // 坏路由与失效时间筛选直接短路，不发 HTTP 请求
        val countBefore = calls.size
        assertTrue(source.fetchByPath("/models/top-rated/", "Top Rated", 1).entries.isEmpty())
        assertTrue(source.fetchByPath("/sites/top-rated/", "Top Rated", 1).entries.isEmpty())
        assertTrue(source.fetchByPath("/sites/most-popular/", "Popular", 1).entries.isEmpty())
        assertTrue(source.fetchByPath("/latest-updates/3-months/", "3 Months", 1).videos.isEmpty())
        assertEquals(countBefore, calls.size)

        // 分类索引忽略伪分页参数
        val catPage = source.fetchByPath("/categories/", "Categories", page = 4)
        assertEquals("https://www.guru.porn/categories/", calls.last())
        assertNull(catPage.pagination)
        assertTrue(catPage.isIndex)

        // 标签、创作者、站点、联想、相关推荐扩展接口
        val tags = source.fetchTagsIndex()
        assertEquals(4, tags.entries.size)
        val models = source.fetchModelsIndex(page = 1, genderId = "0", section = "A", sort = "top-rated")
        assertFalse(calls.last().contains("top-rated"))
        assertTrue(calls.last().contains("gender_id=0"))
        assertTrue(calls.last().contains("section=A"))
        assertEquals(4, models.entries.size)
        val sites = source.fetchSitesIndex(page = 1, sort = "most-popular")
        assertFalse(calls.last().contains("most-popular"))
        assertEquals(3, sites.entries.size)
        val suggestions = source.fetchSearchSuggestionsRaw("ana")
        assertTrue(calls.last().contains("lang=en"))
        assertEquals(8, suggestions?.suggestions?.size)
        val genericSuggestions = source.fetchSearchSuggestions("ana")
        assertEquals(8, genericSuggestions.size)
        assertEquals("/sites/channel-a/", genericSuggestions.first { it.group == "channels" }.path)
        assertEquals("/networks/network-a/", genericSuggestions.first { it.group == "networks" }.path)
        val related = source.fetchRelatedVideos(videoId = "93823841", offset = 15, selfVideoSlug = "video-b")
        assertEquals(listOf("video-a"), related.map { it.id })
        val relatedBatch = source.fetchRelatedVideosBatch(
            remoteVideoId = "93823841",
            offset = 15,
            count = 15,
            selfVideoId = "video-b"
        )
        assertEquals(listOf("video-a"), relatedBatch.map { it.id })
    }

    @Test
    fun fetchHomeAndDetail_returnMappedDataWithEnglishLanguageHeader() = runBlocking {
        var capturedLang = ""
        val source = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, headers ->
                capturedLang = headers["Accept-Language"].orEmpty()
                val body = if (url.contains("/videos/")) {
                    readFixture("video-detail.html") +
                        "\n<script type=\"application/ld+json\">${readFixture("video-jsonld.json")}</script>"
                } else {
                    readFixture("home.html")
                }
                HttpResponse(code = 200, body = body, finalUrl = url)
            }
        )

        val home = source.fetchHomeFeed()
        assertTrue(capturedLang.startsWith("en"))
        assertEquals(3, home.hot.size)
        assertEquals(3, home.latest.size)

        val detail = source.fetchVideoDetail(
            Video(
                id = "video-demo",
                title = "",
                category = "",
                sourcePageUrl = "https://www.guru.porn/videos/video-demo/",
                siteId = GURU_SITE_ID
            )
        )
        assertNotNull(detail.video)
        assertEquals("", detail.video!!.synopsis)
        assertEquals(2024, detail.video!!.year)
        assertEquals(2, detail.relatedStatic.size)
        assertNotNull(detail.relatedPagination)
        assertEquals("93823841", detail.relatedPagination!!.remoteVideoId)
        assertEquals(15, detail.relatedPagination!!.offset)
        assertEquals(15, detail.relatedPagination!!.count)
    }

    @Test
    fun fetchByPath_appliesSortRouteParamOnVideoLists() = runBlocking {
        val calls = mutableListOf<String>()
        val source = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, _ ->
                calls += url
                HttpResponse(code = 200, body = readFixture("category-detail.html"), finalUrl = url)
            }
        )
        source.fetchByPath(
            path = "/categories/category-a/",
            label = "Category A",
            page = 2,
            params = mapOf("sort" to "/categories/category-a/most-popular/")
        )
        assertEquals(listOf("https://www.guru.porn/categories/category-a/most-popular/2/"), calls)
    }

    @Test
    fun fetchByPath_composesNetworkSiteAndModelCategoryWithSortAndPage() = runBlocking {
        val calls = mutableListOf<String>()
        val source = GuruVideoDataSource(
            configProvider = { baseConfig },
            httpExecute = { url, _ ->
                calls += url
                HttpResponse(code = 200, body = readFixture("channel-detail.html"), finalUrl = url)
            }
        )
        source.fetchByPath(
            path = "/sites/studio-b/",
            label = "Studio B",
            page = 2,
            params = mapOf(
                "network_site" to "/sites/studio-a/",
                "sort" to "/sites/studio-b/most-popular/"
            )
        )
        source.fetchByPath(
            path = "/sites/studio-b/",
            label = "Studio B",
            page = 1,
            params = mapOf(
                "network_site" to "/networks/net-a/",
                "sort" to "/sites/studio-b/top-rated/"
            )
        )
        source.fetchByPath(
            path = "/models/model-a/",
            label = "Model A",
            page = 2,
            params = mapOf(
                "category" to "/models/model-a/4k/",
                "sort" to "/models/model-a/most-popular/"
            )
        )
        assertEquals(
            listOf(
                "https://www.guru.porn/sites/studio-a/most-popular/2/",
                "https://www.guru.porn/networks/net-a/top-rated/",
                "https://www.guru.porn/models/model-a/4k/most-popular/2/"
            ),
            calls
        )
    }
}
