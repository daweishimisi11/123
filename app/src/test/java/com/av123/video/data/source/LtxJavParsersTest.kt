package com.av123.video.data.source

import kotlinx.coroutines.runBlocking
import com.av123.video.data.net.HttpBinaryResponse
import com.av123.video.data.net.HttpResponse
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class LtxJavParsersTest {

    private val baseUrl = "https://ltxjav.com/"

    private fun readFixture(name: String): String =
        checkNotNull(
            this::class.java.classLoader?.getResource("fixtures/ltxjav/$name")?.readText()
        ) { "Missing fixture: fixtures/ltxjav/$name" }

    @Test
    fun parseHomeFeed_skipsNewVideosAndUncensored_keepsRestored_extractsLazySrcAndChips() {
        val html = readFixture("home.html")
        val feed = LtxJavParsers.parseHomeFeed(html, baseUrl)

        assertEquals(LTXJAV_SITE_ID, feed.siteId)
        assertTrue(feed.featured.isEmpty())
        assertTrue(feed.hot.isEmpty())
        assertTrue(feed.latest.isEmpty())

        assertEquals(1, feed.extraSections.size)
        val restored = feed.extraSections[0]
        assertEquals("Jasna LTX Restored", restored.title)
        assertEquals("/videos?category=ltx-restored", restored.morePath)
        assertEquals("xv-1087", restored.videos.first().id)
        assertEquals("XV-1087-L", restored.videos.first().code)
        assertTrue(restored.videos.first().title.startsWith("XV-1087-L "))
        assertEquals("https://ltxjav.com/thumbnail/xv-1087/cover.webp", restored.videos.first().coverUrl)

        // Ensure #vidsRow (ssni-935) and #uncensoredRow (91kcm-145) are NOT present in home sections
        val allHomeIds = feed.allVideos.map { it.id }.toSet()
        assertFalse("ssni-935" in allHomeIds)
        assertFalse("91kcm-145" in allHomeIds)
        assertTrue("xv-1087" in allHomeIds)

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
        assertEquals("SSNI-935-L", page.videos[0].code)
        assertTrue(page.videos[0].title.startsWith("SSNI-935-L "))
        assertEquals("https://ltxjav.com/embed/ssni-935", page.videos[0].embedUrl)
        assertEquals(305, page.totalCount)
        assertNotNull(page.pagination)
        assertEquals(1, page.pagination?.currentPage)
        assertEquals(10, page.pagination?.totalPages)

        assertTrue(page.filters.none { it.key == "duration" })
        assertTrue(page.filters.none { it.key == "category" })
        assertTrue(page.filters.none { it.key == "cat" })
        val tagFilter = page.filters.first { it.key == "tag" }
        assertEquals("类别", tagFilter.label)
        assertEquals("全部类别", tagFilter.options.first().label)
        assertEquals("big-tits", tagFilter.selectedValue)
        assertEquals(1, tagFilter.maxSelections)
        assertEquals(listOf("studio", "tag", "sort"), page.filters.map { it.key })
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

        val jaSearchJson = """
            {
              "idols": [],
              "videos": [
                {
                  "slug": "avsa-334",
                  "title": "「LTX AVSA-334」つるてかサテンを身に纏い男を狂わす長身プリ尻痴女",
                  "thumbnail": "/thumbnail/avsa-334/cover.webp",
                  "dur": "2:00:00",
                  "views_label": "100 views",
                  "ago": "1 day ago"
                }
              ]
            }
        """.trimIndent()
        val jaPage = LtxJavParsers.parseSearchListJson(jaSearchJson, baseUrl)
        assertNull(jaPage.pagination)
        assertEquals("AVSA-334-L", jaPage.videos.single().code)
        assertEquals("LTX Restored", jaPage.videos.single().category)
        assertTrue(jaPage.videos.single().title.startsWith("AVSA-334-L "))
    }

    @Test
    fun search_routesJapaneseToJaEndpoint_withoutFallbackForNonJapanese() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val emptyJson = """{"idols":[],"videos":[]}"""
        val jaVideoJson = """
            {
              "idols": [],
              "videos": [
                {
                  "slug": "avsa-334",
                  "title": "「LTX AVSA-334」テストタイトル",
                  "thumbnail": "/thumbnail/avsa-334/cover.webp"
                }
              ]
            }
        """.trimIndent()
        val enVideoJson = """
            {
              "idols": [],
              "videos": [
                {
                  "slug": "rctd-647",
                  "title": "[LTX RCTD-647] English Title",
                  "thumbnail": "/thumbnail/rctd-647/cover.webp"
                }
              ]
            }
        """.trimIndent()
        val cfg = JsoupSiteConfig(
            id = LTXJAV_SITE_ID,
            displayName = "LtxJav",
            parserKind = "ltxjav",
            baseUrl = baseUrl,
            localePath = ""
        )
        val ds = LtxJavVideoDataSource(
            configProvider = { cfg },
            httpGet = { url, _ ->
                requestedUrls += url
                when {
                    url.contains("/ja/search/list?q=") -> jaVideoJson
                    url.contains("/search/list?q=asami") -> enVideoJson
                    else -> emptyJson
                }
            }
        )

        // 日文/通用汉字词：直走 /ja/search/list，仅 1 次请求
        val jaResult = ds.search("巨乳", 1)
        assertEquals(1, requestedUrls.size)
        assertTrue(requestedUrls.single().startsWith("https://ltxjav.com/ja/search/list?q="))
        assertEquals("AVSA-334-L", jaResult.videos.single().code)

        // 英文词命中：仅走 /search/list，1 次请求
        requestedUrls.clear()
        val enResult = ds.search("asami", 1)
        assertEquals(1, requestedUrls.size)
        assertTrue(requestedUrls.single().startsWith("https://ltxjav.com/search/list?q=asami"))
        assertEquals("RCTD-647-L", enResult.videos.single().code)

        // 非日文词在英文索引为空：不再兜底请求 /ja/search/list
        requestedUrls.clear()
        val emptyResult = ds.search("unknown-token", 1)
        assertEquals(1, requestedUrls.size)
        assertTrue(requestedUrls.single().startsWith("https://ltxjav.com/search/list?q=unknown-token"))
        assertTrue(emptyResult.videos.isEmpty())

        // searchIdols 保持原路径不变，不接入 /ja 路由
        requestedUrls.clear()
        ds.searchIdols("水端あさみ")
        assertEquals(1, requestedUrls.size)
        assertTrue(requestedUrls.single().startsWith("https://ltxjav.com/search/list?q="))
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
        assertEquals("Yua Mikami", detailPage.actressProfile?.name)
        assertEquals("三上悠亜", detailPage.actressProfile?.japaneseName)
        assertEquals("Yua Mikami (三上悠亜)", detailPage.actressProfile?.displayName())
        assertEquals("55", detailPage.actressProfile?.videos)
        assertEquals("18.3K", detailPage.actressProfile?.views)
        assertEquals("", detailPage.actressProfile?.followers)
        assertEquals(
            "Height: 159 cm · Cup Size: G · Measurements: B85-W57-H88 · Blood Type: A · Birthplace: Aichi",
            detailPage.actressProfile?.meta
        )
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
        assertEquals("SNOS-461-L", video.code)
        assertTrue(video.title.startsWith("SNOS-461-L "))
        assertEquals("https://ltxjav.com/embed/snos-461", video.embedUrl)
        assertEquals("https://media6.ltxjav.com/poster/snos-461/cover.jpg", video.coverUrl)
        assertEquals(2026, video.year)
        assertTrue(video.infoRows.any { it.label == "日期" && it.value == "2026-11-06" })
        assertTrue(video.infoRows.any { it.label == "片商" && it.value == "S1 NO.1 STYLE" })
        assertTrue(video.infoRows.none { it.label == "修复引擎" || it.value.equals("Jasna LTX", ignoreCase = true) })
        assertTrue("表头均为两字: ${video.infoRows.map { it.label }}", video.infoRows.all { it.label.length == 2 })
        assertTrue(video.infoRows.any { row ->
            row.label == "演员" && row.chips.any {
                it.path == "/idol/kanna-seto" &&
                    it.avatarUrl == "https://ltxjav.com/avatars/kanna-seto.webp"
            }
        })
        assertTrue(video.infoRows.any { row ->
            row.label == "类别" && row.chips.any { it.path == "/videos?tag=big-tits" }
        })
        assertTrue(video.infoRows.none { it.label == "标签" })

        val related = LtxJavParsers.parseRelatedVideosFromDetailHtml(detailHtml, baseUrl)
        assertEquals("sone-638", related.single().id)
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
        val requestedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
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

        val firstPage = ds.fetchByPath("/videos", "视频", 1, mapOf("studio" to "moodyz"))
        assertEquals("moodyz", firstPage.filters.first { it.key == "studio" }.selectedValue)

        val secondPage = ds.fetchByPath("/videos", "视频", 1, emptyMap())
        assertEquals("", secondPage.filters.first { it.key == "studio" }.selectedValue)

        requestedUrls.clear()
        val idolPage2 = ds.fetchByPath("/idol/yua-mikami", "Yua Mikami", 2)
        assertTrue(requestedUrls.any { it.endsWith("/idol/yua-mikami?page=2") })
        assertEquals(2, idolPage2.videos.size)
        assertTrue(idolPage2.videos.any { it.id == "page2-tek-071" })
    }

    @Test
    fun parseEmbedPlayInfo_readsTokenDescriptor_andParsePlayUrlResolvesRelativeUrl() {
        val html = readFixture("embed-player.html")
        val info = LtxJavParsers.parseEmbedPlayInfo(html)
        assertNotNull(info)
        assertEquals("snos-461", info!!.slug)
        assertEquals("tqh591.bd91b46dc835a098.S-YRUEDtK5K5WXjLu5WhOz", info.nonce)

        val playlistUrl = LtxJavParsers.parsePlayUrlResponse(
            """{"u":"/p/QgEHPA0jHtkKmXsDvIZBMi9X_Dc5DzwQ8MnVWNyEETr5kSe-9gmKmZXCOu344weh"}""",
            baseUrl
        )
        assertEquals(
            "https://ltxjav.com/p/QgEHPA0jHtkKmXsDvIZBMi9X_Dc5DzwQ8MnVWNyEETr5kSe-9gmKmZXCOu344weh",
            playlistUrl
        )
        assertNull(LtxJavParsers.parsePlayUrlResponse("{}", baseUrl))
        assertNull(LtxJavParsers.parsePlayUrlResponse("not-json", baseUrl))
    }

    @Test
    fun resolveDirectPlayback_exchangesPlayNonceForTokenPlaylist_andCarriesCookie() = runBlocking {
        val embedHtml = readFixture("embed-player.html")
        var postUrl = ""
        var postBody = ""
        var postHeaders: Map<String, String> = emptyMap()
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
            httpGet = { _, _ -> embedHtml },
            httpPostJson = { url, body, headers ->
                postUrl = url
                postBody = body
                postHeaders = headers
                HttpResponse(
                    code = 200,
                    body = """{"u":"/p/QgEHPA0jHtkKmXsDvIZBMi9X_Dc5DzwQ8MnVWNyEETr5kSe-9gmKmZXCOu344weh"}""",
                    headers = mapOf("Set-Cookie" to "lxp=abc123; Path=/p; Max-Age=86400; HttpOnly"),
                    setCookies = listOf("lxp=abc123; Path=/p; Max-Age=86400; HttpOnly")
                )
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
        assertEquals(
            "https://ltxjav.com/p/QgEHPA0jHtkKmXsDvIZBMi9X_Dc5DzwQ8MnVWNyEETr5kSe-9gmKmZXCOu344weh",
            source!!.url
        )
        assertEquals("lxp=abc123", source.headers["Cookie"])
        assertEquals("https://ltxjav.com/embed/snos-461", source.headers["Referer"])
        assertEquals("https://ltxjav.com", source.headers["Origin"])
        assertEquals("CustomAgent/1.0", source.headers["User-Agent"])

        assertEquals("https://ltxjav.com/p/t/snos-461", postUrl)
        assertEquals("""{"n":"tqh591.bd91b46dc835a098.S-YRUEDtK5K5WXjLu5WhOz"}""", postBody)
        assertEquals("https://ltxjav.com/embed/snos-461", postHeaders["Referer"])
        assertEquals("https://ltxjav.com", postHeaders["Origin"])
        assertEquals("application/json; charset=utf-8", postHeaders["Content-Type"])
    }

    @Test
    fun resolveDirectPlayback_returnsNullWhenTokenEndpointReturnsEmptyObject() = runBlocking {
        val embedHtml = readFixture("embed-player.html")
        val ds = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, version = 2, baseUrl = baseUrl) },
            httpGet = { _, _ -> embedHtml },
            httpPostJson = { _, _, _ -> HttpResponse(code = 200, body = "{}") }
        )
        val video = com.av123.video.data.model.Video(
            id = "snos-461",
            title = "SNOS-461",
            category = "",
            sourcePageUrl = "https://ltxjav.com/video/snos-461",
            embedUrl = "https://ltxjav.com/embed/snos-461",
            siteId = LTXJAV_SITE_ID
        )
        assertNull(ds.resolveDirectPlayback(video, 0))
    }

    @Test
    fun dataSource_fetchHomeFeed_usesLtxRestoredListOrder_andFallsBackToHtml() = runBlocking {
        val homeHtml = readFixture("home.html")
        val videosJson = readFixture("videos-list.json")
        val requested = Collections.synchronizedList(mutableListOf<String>())

        val dsFromJson = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, version = 3, baseUrl = baseUrl) },
            httpGet = { url, _ ->
                requested += url
                when {
                    url.contains("/videos/list?category=ltx-restored&sort=newest&page=1") -> videosJson
                    else -> homeHtml
                }
            }
        )
        val feedJson = dsFromJson.fetchHomeFeed()
        assertTrue(requested.any { it.contains("/videos/list?category=ltx-restored&sort=newest&page=1") })
        assertEquals(1, feedJson.extraSections.size)
        assertEquals(listOf("ssni-935", "fc2-ppv-2744998"), feedJson.extraSections.single().videos.map { it.id })
        assertEquals(listOf("SSNI-935-L", "FC2-PPV-2744998-L"), feedJson.extraSections.single().videos.map { it.code })

        // JSON 失败时回退到 /videos?category=ltx-restored HTML
        val categoryHtml = readFixture("category-videos.html")
        val fallbackRequested = Collections.synchronizedList(mutableListOf<String>())
        val dsFallbackHtml = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, version = 3, baseUrl = baseUrl) },
            httpGet = { url, _ ->
                fallbackRequested += url
                when {
                    url.contains("/videos/list") -> error("json failed")
                    url.contains("/videos?category=ltx-restored") -> categoryHtml
                    else -> homeHtml
                }
            }
        )
        val feedFallback = dsFallbackHtml.fetchHomeFeed()
        assertTrue(fallbackRequested.any { it.endsWith("/videos?category=ltx-restored") })
        assertEquals(1, feedFallback.extraSections.size)
        assertTrue(feedFallback.extraSections.single().videos.isNotEmpty())
    }

    @Test
    fun dataSource_fetchVideoAndIdolDetail_mergesJapaneseNamesFromJaLocale_andKeepsNonRestoredWithoutL() = runBlocking {
        val detailHtml = readFixture("video-detail.html")
        val jaVideoHtml = detailHtml.replace("\n            Kanna Seto", "\n            瀬戸環奈")
        val idolHtmlNoAlias = readFixture("idol-detail.html")
            .replace("Also known as: 三上悠亜", "")
        val jaIdolHtml = readFixture("idol-detail.html")
            .replace("Yua Mikami</h1>", "三上悠亜</h1>")

        val ds = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, version = 3, baseUrl = baseUrl) },
            httpGet = { url, _ ->
                when {
                    url.endsWith("/ja/video/snos-461") -> jaVideoHtml
                    url.endsWith("/video/snos-461") -> detailHtml
                    url.endsWith("/video/snis-488") -> detailHtml
                        .replace("[LTX SNOS-461]", "[SNIS-488]")
                        .replace("SNOS-461", "SNIS-488")
                    url.endsWith("/ja/idol/yua-mikami") -> jaIdolHtml
                    url.endsWith("/idol/yua-mikami") -> idolHtmlNoAlias
                    else -> ""
                }
            }
        )

        val videoDetail = ds.fetchVideoDetail(
            com.av123.video.data.model.Video(
                id = "snos-461",
                title = "",
                category = "",
                detailPath = "/video/snos-461",
                siteId = LTXJAV_SITE_ID
            )
        )
        val actressChip = videoDetail.video!!.infoRows.first { it.label == "演员" }.chips.single()
        assertEquals("Kanna Seto", actressChip.text)
        assertEquals("瀬戸環奈", actressChip.japaneseName)
        assertEquals("Kanna Seto (瀬戸環奈)", actressChip.displayText())

        val nonRestoredDetail = ds.fetchVideoDetail(
            com.av123.video.data.model.Video(
                id = "snis-488",
                title = "",
                category = "",
                detailPath = "/video/snis-488",
                siteId = LTXJAV_SITE_ID
            )
        )
        assertEquals("SNIS-488", nonRestoredDetail.video?.code)
        assertFalse(nonRestoredDetail.video?.title.orEmpty().contains("-L"))

        val idolPage = ds.fetchByPath("/idol/yua-mikami", "Yua Mikami", 1)
        assertEquals("三上悠亜", idolPage.actressProfile?.japaneseName)
        assertEquals("Yua Mikami (三上悠亜)", idolPage.actressProfile?.displayName())
    }

    @Test
    fun parseVideoDetail_mergesCrewRowCollabActressesWithAvatarsAndJapaneseNames() {
        val enHtml = """
            <div class="watch">
              <div class="deck-main">
                <iframe id="vidFrame" src="/embed/abc-123"></iframe>
                <h1 class="text-lg font-bold">[LTX abc-123] Co-starring Special</h1>
                <div class="idol-row">
                  <a href="/idol/kanna-seto">
                    <span class="relative block overflow-hidden">
                      <span>K</span>
                      <img src="/avatars/kanna-seto.webp" alt="Kanna Seto">
                    </span>
                    <div><div class="text-sm font-bold">Kanna Seto</div></div>
                  </a>
                </div>
                <div class="crew-row" aria-label="Collab with">
                  <span class="text-on-surface-faint text-[12px] font-semibold">Collab with:</span>
                  <a href="/idol/nana-aida" class="crew-chip">
                    <span class="relative block overflow-hidden bg-surface-alt crew-avatar">
                      <span class="absolute inset-0">N</span>
                      <img src="/avatars/nana-aida.webp" alt="Nana Aida" class="absolute inset-0">
                    </span>
                    <span class="crew-name">Nana Aida</span>
                  </a>
                  <a href="/idol/yua-mikami" class="crew-chip">
                    <span class="relative block overflow-hidden bg-surface-alt crew-avatar">
                      <span class="absolute inset-0">Y</span>
                      <img src="data:image/svg+xml,%3Csvg/%3E" alt="Yua Mikami">
                    </span>
                    <span class="crew-name">Yua Mikami</span>
                  </a>
                </div>
              </div>
            </div>
        """.trimIndent()
        val jaHtml = enHtml
            .replace(">Kanna Seto<", ">瀬戸環奈<")
            .replace(">Nana Aida<", ">相田なな<")
            .replace(">Yua Mikami<", ">三上悠亜<")

        val video = LtxJavParsers.parseVideoDetail(
            html = enHtml,
            baseUrl = baseUrl,
            videoId = "abc-123",
            jaHtml = jaHtml
        )
        assertNotNull(video)
        video!!
        assertEquals("ABC-123-L", video.code)
        assertEquals("ABC-123-L Co-starring Special", video.title)
        assertEquals("LTX Restored", video.category)

        val actressRow = video.infoRows.single { it.label == "演员" }
        assertEquals(3, actressRow.chips.size)

        assertEquals("Kanna Seto", actressRow.chips[0].text)
        assertEquals("/idol/kanna-seto", actressRow.chips[0].path)
        assertEquals("瀬戸環奈", actressRow.chips[0].japaneseName)
        assertEquals("https://ltxjav.com/avatars/kanna-seto.webp", actressRow.chips[0].avatarUrl)

        assertEquals("Nana Aida", actressRow.chips[1].text)
        assertEquals("/idol/nana-aida", actressRow.chips[1].path)
        assertEquals("相田なな", actressRow.chips[1].japaneseName)
        assertEquals("https://ltxjav.com/avatars/nana-aida.webp", actressRow.chips[1].avatarUrl)

        assertEquals("Yua Mikami", actressRow.chips[2].text)
        assertEquals("/idol/yua-mikami", actressRow.chips[2].path)
        assertEquals("三上悠亜", actressRow.chips[2].japaneseName)
        assertEquals("", actressRow.chips[2].avatarUrl)
    }

    @Test
    fun parseHomeFeed_topIdolsExtractsAvatarsAndFiltersPlaceholders() {
        val html = """
            <html><body>
              <div id="topIdolsRow">
                <a class="idol-card" href="/idol/yua-mikami">
                  <img src="/avatars/yua-mikami.webp" alt="Yua Mikami">
                  <div class="p-2.5"><span class="font-bold">Yua Mikami</span></div>
                </a>
                <a class="idol-card" href="/idol/placeholder">
                  <img src="data:image/svg+xml,%3Csvg/%3E" alt="Placeholder">
                  <div class="p-2.5"><span class="font-bold">Placeholder</span></div>
                </a>
              </div>
            </body></html>
        """.trimIndent()
        val feed = LtxJavParsers.parseHomeFeed(html, baseUrl)
        val topIdols = feed.navGroups.firstOrNull { it.title == "Top Idols" }?.channels.orEmpty()
        assertEquals(2, topIdols.size)
        assertEquals("https://ltxjav.com/avatars/yua-mikami.webp", topIdols[0].avatarUrl)
        assertEquals("", topIdols[1].avatarUrl)
    }

    @Test
    fun extractLtxAliasJapaneseName_handlesMixedParentheticalAlias() {
        assertEquals("三上悠亜", extractLtxAliasJapaneseName("Yua Mikami (三上悠亜)"))
        assertEquals("瀬戸環奈", extractLtxAliasJapaneseName("瀬戸環奈"))
        assertEquals("", extractLtxAliasJapaneseName("Yua Mikami"))
    }

    @Test
    fun parseIdolDetailHtml_normalizesMeasurementsDropsCountryJapanAndParsesDebutDate() {
        val html = """
            <div>
              <h1 class="idol-name">Remu Suzumori</h1>
              <div class="mt-4">
                <div class="flex">
                  <div><strong>142</strong> videos</div>
                  <div><strong>98.4K</strong> views</div>
                </div>
                <div class="prop-row">
                  <div class="prop-group">
                    <span class="text-on-surface-faint">Country:</span>
                    <a href="/idols?country=japan">Japan</a>
                  </div>
                </div>
                <div class="idol-info-detail">
                  <div class="prop-row">
                    <div class="prop-group">
                      <span class="text-on-surface-faint">Height:</span>
                      <a href="/idols?height=average">Average Height</a>
                      <span class="text-on-surface-faint">160 cm</span>
                    </div>
                    <div class="prop-group">
                      <span class="text-on-surface-faint">Measurements:</span>
                      <span>B87 · W58 · H85</span>
                    </div>
                    <div class="prop-group">
                      <span class="text-on-surface-faint">Debut:</span>
                      <span>Apr 2019</span>
                    </div>
                  </div>
                </div>
              </div>
            </div>
        """.trimIndent()

        val page = LtxJavParsers.parseIdolDetailHtml(
            html = html,
            baseUrl = baseUrl,
            page = 1,
            requestPathAndQuery = "/idol/remu-suzumori"
        )
        val profile = page.actressProfile
        assertNotNull(profile)
        profile!!
        assertEquals("2019-04", profile.debut)
        assertEquals("", profile.followers)
        assertEquals("Height: 160 cm · Measurements: B87-W58-H85", profile.meta)
        val tokens = profile.meta.split('·', '・', '•').map { it.trim() }.filter { it.isNotBlank() }
        assertEquals(listOf("Height: 160 cm", "Measurements: B87-W58-H85"), tokens)

        // 无具体 cm 数值时回退保留定性身高文本
        val qualitativeOnlyHtml = html.replace(
            """<span class="text-on-surface-faint">160 cm</span>""",
            ""
        )
        val qualitativePage = LtxJavParsers.parseIdolDetailHtml(
            html = qualitativeOnlyHtml,
            baseUrl = baseUrl,
            page = 1,
            requestPathAndQuery = "/idol/remu-suzumori"
        )
        assertEquals(
            "Height: Average Height · Measurements: B87-W58-H85",
            qualitativePage.actressProfile?.meta
        )

        assertEquals("2020-01", LtxJavParsers.formatIdolDebutDate("Jan 2020"))
        assertEquals("2021-09", LtxJavParsers.formatIdolDebutDate("Sep 2021"))
        assertEquals("2018-12", LtxJavParsers.formatIdolDebutDate("Dec 2018"))
    }

    @Test
    fun parseEmbedPlayInfo_andResolveDirectPlayback_decryptsEncryptedBinaryPayload() = runBlocking {
        val slug = "sone-870"
        val nonce = "tqlrtd.c79c3964ec7e7d2f.hWzm5aVMsLhHjHDaf-b62-"
        val embedHtml = """
            <html><body>
              <script>
                const play = {"s":"$slug","n":"$nonce","b":1};
              </script>
            </body></html>
        """.trimIndent()

        val playInfo = LtxJavParsers.parseEmbedPlayInfo(embedHtml)
        assertNotNull(playInfo)
        assertEquals(slug, playInfo!!.slug)
        assertEquals(nonce, playInfo.nonce)
        assertTrue(playInfo.binaryEncrypted)

        val plaintextJson = """{"m":"#EXTM3U\n#EXT-X-ENDLIST\n","u":"/p/testToken123456"}"""
        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest("$nonce|$slug".toByteArray(Charsets.UTF_8))
        val iv = ByteArray(12) { it.toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val encrypted = iv + cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))

        assertEquals(plaintextJson, LtxJavParsers.decryptPlayPayload(encrypted, slug, nonce))
        assertNull(LtxJavParsers.decryptPlayPayload(encrypted, slug, "wrong-nonce"))

        var postUrl = ""
        var postBody = ""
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
            httpGet = { _, _ -> embedHtml },
            httpPostJsonBytes = { url, body, _ ->
                postUrl = url
                postBody = body
                HttpBinaryResponse(
                    code = 200,
                    body = encrypted,
                    contentType = "application/octet-stream",
                    setCookies = listOf("lxp=enc_cookie_value; Path=/p; Max-Age=86400; HttpOnly")
                )
            }
        )

        val video = com.av123.video.data.model.Video(
            id = slug,
            title = "SONE-870",
            category = "",
            sourcePageUrl = "https://ltxjav.com/video/$slug",
            embedUrl = "https://ltxjav.com/embed/$slug",
            siteId = LTXJAV_SITE_ID
        )

        val source = ds.resolveDirectPlayback(video, 0)
        assertNotNull(source)
        assertEquals("https://ltxjav.com/p/t/$slug?b=1", postUrl)
        assertEquals("""{"n":"$nonce","b":1}""", postBody)
        assertEquals("https://ltxjav.com/p/testToken123456", source!!.url)
        assertEquals("lxp=enc_cookie_value", source.headers["Cookie"])
    }

    @Test
    fun normalizeDetailInfoRows_mapsLtxTagToCategoryAndMerges_keepsOtherSitesUnchanged() {
        val legacyLtx = com.av123.video.data.model.Video(
            id = "abc-123",
            title = "ABC-123",
            category = "LTX Restored",
            siteId = LTXJAV_SITE_ID,
            infoRows = listOf(
                com.av123.video.data.model.VideoInfoRow(
                    label = "类别",
                    value = "Big Tits",
                    chips = listOf(com.av123.video.data.model.InfoChip("Big Tits", "/videos?tag=big-tits"))
                ),
                com.av123.video.data.model.VideoInfoRow(
                    label = "标签",
                    value = "Big Tits, Doggystyle",
                    chips = listOf(
                        com.av123.video.data.model.InfoChip("Big Tits", "/videos?tag=big-tits"),
                        com.av123.video.data.model.InfoChip("Doggystyle", "/videos?tag=doggystyle")
                    )
                )
            )
        )
        val normalizedLtx = VideoCodeNormalizer.normalizeVideoPresentation(legacyLtx)
        val ltxCatRows = normalizedLtx.infoRows.filter { it.label == "类别" }
        assertEquals(1, ltxCatRows.size)
        assertTrue(normalizedLtx.infoRows.none { it.label == "标签" })
        assertEquals(listOf("Big Tits", "Doggystyle"), ltxCatRows.single().chips.map { it.text })
        assertEquals("Big Tits, Doggystyle", ltxCatRows.single().value)

        val video123 = com.av123.video.data.model.Video(
            id = "def-456",
            title = "DEF-456",
            category = "有码",
            siteId = com.av123.video.data.model.DEFAULT_SITE_ID,
            infoRows = listOf(
                com.av123.video.data.model.VideoInfoRow(label = "标签", value = "TagA"),
                com.av123.video.data.model.VideoInfoRow(label = "类别", value = "Drama")
            )
        )
        val normalized123 = VideoCodeNormalizer.normalizeVideoPresentation(video123)
        assertEquals(listOf("标签", "类别"), normalized123.infoRows.map { it.label })

        val videoGuru = com.av123.video.data.model.Video(
            id = "guru-1",
            title = "Guru Video",
            category = "Teen",
            siteId = GURU_SITE_ID,
            infoRows = listOf(
                com.av123.video.data.model.VideoInfoRow(label = "标签", value = "TagB"),
                com.av123.video.data.model.VideoInfoRow(label = "类别", value = "Teen")
            )
        )
        val normalizedGuru = VideoCodeNormalizer.normalizeVideoPresentation(videoGuru)
        assertEquals(listOf("标签", "类别"), normalizedGuru.infoRows.map { it.label })
    }
}
