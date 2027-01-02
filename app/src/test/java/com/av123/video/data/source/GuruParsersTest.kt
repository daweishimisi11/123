package com.av123.video.data.source

import com.av123.video.data.model.Video
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuruParsersTest {

    private val baseUrl = "https://www.guru.porn/"

    private fun fixturesDir(): File {
        val fromApp = File("../docs/designs/guru/guru-fixtures")
        if (fromApp.isDirectory) return fromApp
        val fromRoot = File("docs/designs/guru/guru-fixtures")
        if (fromRoot.isDirectory) return fromRoot
        error("找不到 Guru 脱敏样本目录: docs/designs/guru/guru-fixtures")
    }

    private fun readFixture(name: String): String {
        val file = File(fixturesDir(), name)
        assertTrue("缺少样本文件: ${file.absolutePath}", file.isFile)
        return file.readText()
    }

    @Test
    fun fixturesDirectory_containsAll26ExpectedSamples() {
        val actual = fixturesDir()
            .listFiles()
            ?.filter { it.isFile && it.name != "README.md" }
            ?.map { it.name }
            ?.toSet()
            .orEmpty()
        val expected = setOf(
            "404-embed.html",
            "404-hard.html",
            "404-soft.html",
            "api-async-block.html",
            "api-related-videos.html",
            "category-detail.html",
            "category-list.html",
            "channel-detail.html",
            "embed-player.html",
            "home.html",
            "model-category-detail.html",
            "model-detail.html",
            "models-index-filters.html",
            "models-list.html",
            "network-detail.html",
            "rss-feed.xml",
            "search-page2.html",
            "search-suggestion.json",
            "search.html",
            "sitemap-index.xml",
            "sites-index-sort.html",
            "sites-list.html",
            "tag-detail.html",
            "tags-list.html",
            "video-detail.html",
            "video-jsonld.json"
        )
        assertEquals(26, expected.size)
        assertEquals(expected, actual)
    }

    @Test
    fun parseHomeFeed_parsesBothBlocksLazyCoversViewsAndSkipsSeoAndK4() {
        val feed = GuruParsers.parseHomeFeed(readFixture("home.html"), baseUrl)

        assertEquals(GURU_SITE_ID, feed.siteId)
        assertTrue(feed.featured.isEmpty())
        assertEquals("/most-popular/", feed.hotMorePath)
        assertEquals("/latest-updates/", feed.latestMorePath)

        // 侧边导航
        val quickNav = feed.navGroups.single().channels
        assertEquals(listOf("/top-rated/", "/most-popular/", "/latest-updates/"), quickNav.map { it.path })

        // 热门区块：data-src 懒加载
        assertEquals(listOf("video-a", "video-b", "video-c"), feed.hot.map { it.id })
        assertEquals("https://img.guru.porn/93697000/93697512/medium@2x/1.jpg", feed.hot[0].coverUrl)
        assertEquals("https://cast.guru.porn/preview/93697512.mp4", feed.hot[0].previewUrl)
        assertEquals("31:11", feed.hot[0].durationText)
        assertEquals("262", feed.hot[0].viewsText)
        assertEquals(262L, feed.hot[0].views)
        assertEquals("20K", feed.hot[1].viewsText)
        assertEquals(20_000L, feed.hot[1].views)
        assertEquals("", feed.hot[0].qualityBadge)
        assertEquals("1080p", feed.hot[1].qualityBadge)
        assertEquals("1080p", feed.hot[2].qualityBadge)
        assertEquals("262 次观看", feed.hot[0].viewsDisplay)
        assertEquals("20K 次观看", feed.hot[1].viewsDisplay)
        assertEquals(13_000L, feed.hot[2].views)
        assertEquals("演员", feed.hot[1].infoRows.first().label)
        assertEquals(listOf("Model A", "Model B"), feed.hot[1].infoRows.first().chips.map { it.text })

        // 最新区块：src 直出
        assertEquals(listOf("video-d", "video-e", "video-f"), feed.latest.map { it.id })
        assertEquals("https://img.guru.porn/93823000/93823837/medium@2x/1.jpg", feed.latest[0].coverUrl)
        assertEquals("13:41", feed.latest[1].durationText)
        assertEquals("1:03:00", feed.latest[2].durationText)
        assertTrue(feed.latest.all { it.synopsis.isEmpty() && it.siteId == GURU_SITE_ID })
        // 不得混入 .seo__tags
        assertFalse(feed.allVideos.any { it.id == "keyword" })
    }

    @Test
    fun sanitizeHomeFeedNav_dropsStaleExternalAndRootEntries() {
        val dirty = com.av123.video.data.model.HomeFeed(
            categories = listOf("All", "Top Rated", "ThePornDude"),
            featured = emptyList(),
            hot = emptyList(),
            latest = emptyList(),
            byCategory = emptyMap(),
            navGroups = listOf(
                com.av123.video.data.model.NavChannelGroup(
                    title = null,
                    channels = listOf(
                        com.av123.video.data.model.NavChannel("Top Rated", "/top-rated/"),
                        com.av123.video.data.model.NavChannel("ThePornDude", "/")
                    )
                )
            ),
            siteId = GURU_SITE_ID
        )
        val clean = GuruParsers.sanitizeHomeFeedNav(dirty)
        assertEquals(listOf("All", "Top Rated"), clean.categories)
        assertEquals(listOf("/top-rated/"), clean.navGroups.single().channels.map { it.path })
    }

    @Test
    fun parseCategoriesIndex_disablesFakePagination() {
        val page = GuruParsers.parseCategoriesIndex(readFixture("category-list.html"), baseUrl)

        assertTrue(page.isIndex)
        assertEquals(GURU_SITE_ID, page.siteId)
        assertNull("分类索引为伪分页，必须禁用 pagination", page.pagination)
        assertTrue(page.entries.size >= 60)
        assertEquals("/categories/category-a/", page.entries.first().path)
        assertEquals("Category A", page.entries.first().name)
    }

    @Test
    fun parseCategoryDetail_parsesCardsSortFiltersAndLastPageFromHref() {
        val page = GuruParsers.parseVideoListPage(
            html = readFixture("category-detail.html"),
            baseUrl = baseUrl,
            requestPath = "/categories/category-a/",
            label = "Category A"
        )

        assertEquals(listOf("video-a", "video-b", "video-c"), page.videos.map { it.id })
        assertEquals("23:51", page.videos[0].durationText)
        assertEquals(16_000L, page.videos[0].views)
        assertEquals(7_500L, page.videos[2].views)
        assertNotNull(page.pagination)
        assertEquals(1, page.pagination!!.currentPage)
        assertEquals(1023, page.pagination!!.totalPages)
        assertTrue(page.filters.isNotEmpty())
        assertEquals("sort", page.filters.first().key)
        assertEquals("排序", page.filters.first().label)
        assertEquals(3, page.filters.first().options.count { it.value.isNotEmpty() })
    }

    @Test
    fun parseModelsIndex_preservesPngAndJpgAvatarsSkipsFlagsAndNoThumb() {
        val page = GuruParsers.parseModelsIndex(readFixture("models-list.html"), baseUrl)

        assertTrue(page.isIndex)
        assertEquals(4, page.entries.size)
        assertEquals("https://www.guru.porn/contents/models/20893/20893-23080.png", page.entries[0].avatarUrl)
        assertEquals("4", page.entries[0].count)
        assertEquals("https://www.guru.porn/contents/models/9870/9870.jpg", page.entries[1].avatarUrl)
        assertEquals("1", page.entries[1].count)
        assertEquals("", page.entries[2].avatarUrl)
        assertEquals("2", page.entries[2].count)
        assertEquals("", page.entries[3].avatarUrl)
        assertFalse(page.entries.any { it.avatarUrl.contains("flags/svg") })
    }

    @Test
    fun parseModelIndexFilters_dropsBrokenTopRatedSort() {
        val filters = GuruParsers.parseModelIndexFilters(readFixture("models-index-filters.html"), baseUrl)

        assertEquals(listOf("10", "130", "2270"), filters.countries.map { it.value })
        assertEquals(listOf("A", "B", "Z"), filters.sections.map { it.value })
        assertEquals(listOf("", "0", "1"), filters.genders.map { it.value })
        // 坏路由 `/models/top-rated/` 必须剔除
        assertEquals(listOf("title", "total-videos"), filters.sorts.map { it.value })
        assertFalse(filters.sorts.any { it.value == "top-rated" || it.path.contains("top-rated") })

        val indexWithFilters = GuruParsers.parseModelsIndex(
            html = readFixture("models-index-filters.html") + "\n" + readFixture("models-list.html"),
            baseUrl = baseUrl,
            requestPath = "/models/?gender_id=0&section=A"
        )
        val genderGroup = indexWithFilters.filters.first { it.key == "gender_id" }
        assertEquals("0", genderGroup.selectedValue)
        val sectionGroup = indexWithFilters.filters.first { it.key == "section" }
        assertEquals("A", sectionGroup.selectedValue)
    }

    @Test
    fun parseModelDetailAndModelCategoryDetail_extractProfileAndAllowPerModelTopRated() {
        val modelPage = GuruParsers.parseVideoListPage(
            html = readFixture("model-detail.html"),
            baseUrl = baseUrl,
            requestPath = "/models/model-a/"
        )
        val profile = modelPage.actressProfile
        assertNotNull(profile)
        assertEquals("https://www.guru.porn/contents/models/20893/20893-23080.png", profile!!.avatarUrl)
        assertEquals("United States", profile.meta)
        assertEquals("4", profile.videos)
        assertEquals("4.9K", profile.views)
        assertEquals(listOf("video-a", "video-b"), modelPage.videos.map { it.id })
        // 创作者个人页下的 /models/model-a/top-rated/ 是合法路由
        assertTrue(modelPage.filters.first().options.any { it.value == "/models/model-a/top-rated/" })

        val modelCategoryPage = GuruParsers.parseVideoListPage(
            html = readFixture("model-category-detail.html"),
            baseUrl = baseUrl,
            requestPath = "/models/model-a/category-a/"
        )
        assertNotNull(modelCategoryPage.actressProfile)
        assertEquals("Model A", modelCategoryPage.actressProfile!!.name)
        assertEquals("35", modelCategoryPage.actressProfile!!.videos)
        assertEquals("43K", modelCategoryPage.actressProfile!!.views)
        assertEquals(listOf("video-a"), modelCategoryPage.videos.map { it.id })
        assertTrue(
            modelCategoryPage.filters.first().options.any {
                it.value == "/models/model-a/category-a/top-rated/"
            }
        )
    }

    @Test
    fun parseSitesIndexAndSorts_dropsBrokenTopRatedAndMostPopular() {
        val page = GuruParsers.parseSitesIndex(
            html = readFixture("sites-index-sort.html") + "\n" + readFixture("sites-list.html"),
            baseUrl = baseUrl,
            requestPath = "/sites/"
        )
        assertTrue(page.isIndex)
        assertEquals(listOf("/sites/channel-a/", "/sites/channel-b/", "/sites/channel-c/"), page.entries.map { it.path })
        assertEquals(listOf("39", "489", "232"), page.entries.map { it.count })

        val sorts = GuruParsers.parseSitesIndexSorts(readFixture("sites-index-sort.html"), baseUrl)
        assertEquals(listOf("title-az", "title-za", "total-videos"), sorts.map { it.sortKey })
        assertFalse(sorts.any { it.sortKey == "top-rated" || it.sortKey == "most-popular" })
    }

    @Test
    fun parseChannelAndNetworkDetail_keepSeparateNamespaces() {
        val sitePage = GuruParsers.parseVideoListPage(
            html = readFixture("channel-detail.html"),
            baseUrl = baseUrl,
            requestPath = "/sites/daughter-swap/"
        )
        assertNull("厂牌页不应生成创作者 ActressProfile", sitePage.actressProfile)
        assertEquals("/sites/daughter-swap/", sitePage.finalRelativePath)
        assertEquals(10, sitePage.pagination?.totalPages)
        assertTrue(sitePage.filters.first().options.all { it.value.isEmpty() || it.value.startsWith("/sites/") })

        val networkPage = GuruParsers.parseVideoListPage(
            html = readFixture("network-detail.html"),
            baseUrl = baseUrl,
            requestPath = "/networks/brazzers-com/"
        )
        assertNull("网络页不应生成创作者 ActressProfile", networkPage.actressProfile)
        assertEquals("/networks/brazzers-com/", networkPage.finalRelativePath)
        assertEquals(285, networkPage.pagination?.totalPages)
        assertEquals(1_000L, networkPage.videos[1].views)
        assertTrue(networkPage.filters.first().options.all { it.value.isEmpty() || it.value.startsWith("/networks/") })
    }

    @Test
    fun parseSearchAndPage2_readsCurrentFromAnchorAndBuildsPrettyPaths() {
        val page1 = GuruParsers.parseVideoListPage(
            html = readFixture("search.html"),
            baseUrl = baseUrl,
            requestPath = GuruParsers.buildSearchPath("keyword", 1)
        )
        assertEquals(listOf("video-a", "video-b", "video-c"), page1.videos.map { it.id })
        assertEquals("3:28", page1.videos[2].durationText)
        assertEquals(1, page1.pagination?.currentPage)

        // search-page2.html 容器属性 current="1" 仍是坏值，必须从 a.current 读出 2
        val page2Doc = Jsoup.parse(readFixture("search-page2.html"), baseUrl)
        val pager = GuruParsers.parsePagination(page2Doc, "/search/keyword/2/")
        assertNotNull(pager)
        assertEquals(2, pager!!.currentPage)
        assertEquals(27, pager.totalPages)

        assertEquals("/search/keyword/", GuruParsers.buildSearchPath("keyword", 1))
        assertEquals("/search/keyword/2/", GuruParsers.buildSearchPath("keyword", 2))
        assertEquals("/search/lily%20star/top-rated/3/", GuruParsers.buildSearchPath("Lily Star", 3, "top-rated"))
        assertFalse(GuruParsers.buildSearchPath("keyword", 2).contains("?q="))
    }

    @Test
    fun parseTagsIndexAndTagDetail_workWithoutSortOrIndexPagination() {
        val index = GuruParsers.parseTagsIndex(readFixture("tags-list.html"), baseUrl)
        assertTrue(index.isIndex)
        assertNull(index.pagination)
        assertEquals(
            listOf("/tags/tag-01/", "/tags/tag-02/", "/tags/tag-a/", "/tags/tag-b/"),
            index.entries.map { it.path }
        )

        val detail = GuruParsers.parseVideoListPage(
            html = readFixture("tag-detail.html"),
            baseUrl = baseUrl,
            requestPath = GuruParsers.buildTagPath("tag-a", 1)
        )
        assertEquals(listOf("video-a"), detail.videos.map { it.id })
        assertEquals(1, detail.pagination?.currentPage)
        assertEquals(17, detail.pagination?.totalPages)
        assertTrue(detail.filters.isEmpty())
        assertEquals("/tags/tag-a/2/", GuruParsers.buildTagPath("tag-a", 2))
    }

    @Test
    fun parseVideoDetail_maps2160pTo1080pLeavesSynopsisEmptyAndScopesRelatedCards() {
        val jsonLdRaw = readFixture("video-jsonld.json")
        val combinedHtml = readFixture("video-detail.html") +
            "\n<script type=\"application/ld+json\">$jsonLdRaw</script>"
        val reference = Video(
            id = "video-demo",
            title = "Fallback",
            category = "",
            sourcePageUrl = "https://www.guru.porn/videos/video-demo/",
            detailPath = "/videos/video-demo/",
            siteId = GURU_SITE_ID
        )

        val result = GuruParsers.parseVideoDetail(combinedHtml, baseUrl, reference, httpCode = 200)
        assertEquals(GuruNotFoundKind.NONE, result.notFoundKind)

        val video = result.video
        assertNotNull(video)
        video!!
        assertEquals("video-demo", video.id)
        assertEquals("[Studio] - Sample Scene Title", video.title)
        assertEquals("", video.synopsis)
        assertEquals("21 hours ago", video.publishedAgo)
        assertEquals("84", video.viewsText)
        assertEquals(84L, video.views)
        assertEquals(2024, video.year)
        assertEquals("93823841", result.numericVideoId)

        // 清晰度映射：2160p -> 1080p，默认选中 720p，且不用 /embed/ 兜底
        assertEquals(listOf("2160p", "720p", "480p"), result.qualitySources.map { it.label })
        assertEquals(listOf("1080p", "720p", "480p"), result.qualitySources.map { it.displayLabel })
        assertTrue(result.qualitySources[0].isPseudo4k)
        assertTrue(result.qualitySources[1].selected)
        assertEquals(result.qualitySources[1].url, video.embedUrl)
        assertFalse(video.embedUrl.contains("/embed/"))

        // 信息行：英文标签统一为中文，日期去重合并为单行「日期」，Channel 保留 /sites/，Categories 过滤 `+`
        val dateRows = video.infoRows.filter { it.label == "日期" }
        assertEquals(1, dateRows.size)
        assertEquals("2024-05-31", dateRows.single().value)
        assertTrue(video.infoRows.none { it.label.equals("Upload date", ignoreCase = true) || it.label.equals("Posted date", ignoreCase = true) })
        val channelRow = video.infoRows.first { it.label == "片商" }
        assertEquals("/sites/channel-a/", channelRow.chips.single().path)
        val modelRow = video.infoRows.first { it.label == "演员" }
        assertEquals(4, modelRow.chips.size)
        val catRow = video.infoRows.first { it.label == "类别" }
        assertEquals(12, catRow.chips.size)
        assertFalse(catRow.chips.any { it.text == "+" })
        assertEquals("84 次观看", video.viewsDisplay)

        // 相关推荐只取 #list_videos_related_videos_items，不误中 .video-info .item
        assertEquals(listOf("video-a", "video-b"), result.relatedStatic.map { it.id })
        assertNotNull(result.relatedLoadMeta)
        assertEquals("93823841", result.relatedLoadMeta!!.videoId)
        assertEquals(15, result.relatedLoadMeta!!.count)
        assertEquals(15, result.relatedLoadMeta!!.offset)
    }

    @Test
    fun parseJsonLd_ignoresBrokenDurationPthmsAndParsesUploadDate() {
        val parsed = GuruParsers.parseJsonLd(readFixture("video-jsonld.json"))
        assertNotNull(parsed)
        assertEquals("2024-05-31", parsed!!.uploadDate)
        assertEquals("https://www.guru.porn/embed/93823841", parsed.embedUrl)
        assertEquals(74820L, parsed.views)
        assertEquals(33L, parsed.likes)
    }

    @Test
    fun parseEmbedSources_maps4kAndPreservesRedirectFlags() {
        val sources = GuruParsers.parseEmbedSources(readFixture("embed-player.html"), baseUrl)
        assertEquals(3, sources.size)
        assertEquals(listOf("4K", "720p", "480p"), sources.map { it.label })
        assertEquals(listOf("1080p", "720p", "480p"), sources.map { it.displayLabel })
        assertTrue(sources[0].isRedirect)
        assertTrue(sources[0].isPseudo4k)
        assertTrue(sources[1].isRedirect)
        assertTrue(sources[2].selected)
        assertFalse(sources[2].isRedirect)
    }

    @Test
    fun parseNotFoundVariants_classifySoftHardAndEmbed404() {
        val soft = readFixture("404-soft.html")
        assertEquals(GuruNotFoundKind.SOFT_404, GuruParsers.detectNotFoundKind(404, soft))
        assertEquals(GuruNotFoundKind.SOFT_404, GuruParsers.detectNotFoundKind(200, soft))
        val softList = GuruParsers.parseVideoListPage(soft, baseUrl, "/videos/", httpCode = 200)
        assertTrue("软 404 不得泄露附带的 14 张真视频卡", softList.videos.isEmpty())
        assertNull(GuruParsers.parseVideoDetail(soft, baseUrl, httpCode = 200).video)

        val hard = readFixture("404-hard.html")
        assertEquals(GuruNotFoundKind.HARD_404, GuruParsers.detectNotFoundKind(404, hard))
        assertNull(GuruParsers.parseVideoDetail(hard, baseUrl, httpCode = 404).video)

        val embed404 = readFixture("404-embed.html")
        assertEquals(GuruNotFoundKind.EMBED_404, GuruParsers.detectNotFoundKind(404, embed404))
        assertTrue(GuruParsers.parseEmbedSources(embed404, baseUrl).isEmpty())
    }

    @Test
    fun parseRelatedVideosAndAsyncBlock_filterAdsAndDedup() {
        val adInjected = readFixture("api-related-videos.html") + """
            <div class="item ourdreamai-native">
              <iframe src="https://a.labadena.com/native"></iframe>
            </div>
            <div class="item">
              <a href="https://svc.velvetloom.net/videos/ad-video/">Ad</a>
            </div>
            <div class="item">
              <div class="thumb-404"></div>
            </div>
        """.trimIndent()
        val related = GuruParsers.parseRelatedVideosFragment(adInjected, baseUrl, selfVideoId = "video-b")
        assertEquals(listOf("video-a"), related.map { it.id })
        assertTrue(GuruParsers.parseRelatedVideosFragment("", baseUrl).isEmpty())

        val deduped = GuruParsers.dedupRelatedVideos(
            existing = listOf(related[0]),
            incoming = listOf(related[0], related[0].copy(id = "video-c"), related[0].copy(id = "self")),
            selfVideoId = "self"
        )
        assertEquals(listOf("video-a", "video-c"), deduped.map { it.id })

        val asyncPage = GuruParsers.parseVideoListPage(
            html = readFixture("api-async-block.html"),
            baseUrl = baseUrl,
            requestPath = "/categories/category-a/"
        )
        assertEquals(listOf("video-a", "video-b"), asyncPage.videos.map { it.id })
        assertEquals(16_000L, asyncPage.videos[0].views)
        assertEquals(14_000L, asyncPage.videos[1].views)
    }

    @Test
    fun parseSearchSuggestions_mapsFourGroupsIncludingChannelsToSites() {
        val parsed = GuruParsers.parseSearchSuggestions(readFixture("search-suggestion.json"))
        assertNotNull(parsed)
        parsed!!
        assertEquals("ana", parsed.query)
        assertEquals(8, parsed.suggestions.size)
        assertEquals("/models/model-a/", parsed.pornstars.first().path)
        assertEquals("/categories/category-a/", parsed.categories.first().path)
        assertEquals("/sites/channel-a/", parsed.channels.first().path)
        assertEquals("/sites/channel-b/", parsed.channels[1].path)
        assertEquals("/networks/network-a/", parsed.networks.first().path)
    }

    @Test
    fun parseSearchSuggestions_rejectsBrokenOrUnsafeChannelDir() {
        val json = """
            {
              "query": "test",
              "suggestions": [
                {"value": "Bad Sort", "data": {"content": "channels", "dir": "top-rated", "quantity": 1}},
                {"value": "Bad Path", "data": {"content": "channels", "dir": "../admin", "quantity": 1}},
                {"value": "Dot Slug", "data": {"content": "channels", "dir": "mom.xxx", "quantity": 346}}
              ]
            }
        """.trimIndent()
        val parsed = GuruParsers.parseSearchSuggestions(json)
        assertNotNull(parsed)
        val channels = parsed!!.channels
        assertEquals(3, channels.size)
        assertNull(channels[0].path)
        assertNull(channels[1].path)
        assertEquals("/sites/mom.xxx/", channels[2].path)
    }

    @Test
    fun parseRssAndSitemapXml_extractItemsAndChildren() {
        val rss = GuruParsers.parseRssFeed(readFixture("rss-feed.xml"), baseUrl)
        assertEquals(2, rss.size)
        assertEquals("video-a", rss[0].slug)
        assertEquals("Sample Scene Title", rss[0].title)
        assertEquals("https://img.guru.porn/93823000/93823841/medium@2x/1.jpg", rss[0].coverUrl)
        assertEquals("Wed 16 Dec 2026 03:19:22 +0200", rss[0].pubDate)

        val sitemap = GuruParsers.parseSitemapIndex(readFixture("sitemap-index.xml"))
        assertEquals(5, sitemap.size)
        assertTrue(sitemap.any { it.loc.contains("type=videos") })
        assertEquals("2026-12-16", sitemap[0].lastmod)
    }

    @Test
    fun helperGuards_coverWrongIpCookiesAdDomainsBrokenRoutesAndLazyFallback() {
        assertTrue(GuruParsers.isWrongIpResponse(403, "Wrong IP"))
        assertTrue(GuruParsers.isWrongIpResponse(403, " wrong ip \n"))
        assertFalse(GuruParsers.isWrongIpResponse(403, "Forbidden"))
        assertFalse(GuruParsers.isWrongIpResponse(200, "Wrong IP"))

        val cookies = listOf(
            "PHPSESSID=abc; Path=/; HttpOnly",
            "kt_acctoken=old_token; Path=/; Domain=.guru.porn",
            "kt_acctoken=fresh_token; Max-Age=86400; Path=/; Secure",
            "kt_acctoken=; Max-Age=0; Path=/"
        )
        assertEquals("fresh_token", GuruParsers.extractKtAccTokenCookie(cookies))
        assertNull(GuruParsers.extractKtAccTokenCookie(listOf("kt_acctoken=; Max-Age=0; Path=/")))

        for (domain in GuruParsers.BLOCKED_AD_DOMAINS) {
            assertTrue("广告域未拦截: $domain", GuruParsers.isBlockedAdUrl("https://$domain/track.js"))
        }
        assertFalse(GuruParsers.isBlockedAdUrl("https://img.guru.porn/1/2/3.jpg"))

        assertEquals("/networks/brazzers-com/", GuruParsers.normalizeEnglishPath("https://www.guru.porn/zh/networks/brazzers-com"))
        assertEquals("/sites/daughter-swap/", GuruParsers.normalizeEnglishPath("/sites/daughter-swap"))
        assertTrue(GuruParsers.isBrokenRoutePath("/models/top-rated/"))
        assertTrue(GuruParsers.isBrokenRoutePath("/sites/top-rated/"))
        assertTrue(GuruParsers.isBrokenRoutePath("/sites/most-popular/"))
        assertTrue(GuruParsers.isBrokenRoutePath("/login/"))
        assertTrue(GuruParsers.isBrokenRoutePath("/upgrade/"))
        assertTrue(GuruParsers.isBrokenRoutePath("/channels/foo/"))
        for (window in GuruParsers.BROKEN_LATEST_TIME_FILTERS) {
            assertTrue(GuruParsers.isBrokenRoutePath("/latest-updates/$window/"))
        }
        assertFalse(GuruParsers.isBrokenRoutePath("/latest-updates/2/"))
        assertFalse(GuruParsers.isBrokenRoutePath("/models/holly-parker/top-rated/"))

        assertEquals(2_600_000L, GuruParsers.parseViewsCount("2.6M"))
        assertEquals(1_200_000_000L, GuruParsers.parseViewsCount("1.2B"))
        assertEquals(1_234L, GuruParsers.parseViewsCount("1,234"))

        val imgDataSrc = Jsoup.parseBodyFragment(
            """<img src="data:image/gif;base64,AAA" data-src="https://img.guru.porn/1/2/a.jpg" data-original="https://img.guru.porn/1/2/b.jpg">"""
        ).selectFirst("img")
        assertEquals("https://img.guru.porn/1/2/a.jpg", GuruParsers.extractCoverUrl(imgDataSrc, baseUrl))
        val imgDataOriginal = Jsoup.parseBodyFragment(
            """<img src="data:image/gif;base64,AAA" data-original="https://img.guru.porn/1/2/b.jpg">"""
        ).selectFirst("img")
        assertEquals("https://img.guru.porn/1/2/b.jpg", GuruParsers.extractCoverUrl(imgDataOriginal, baseUrl))
        val imgDirect = Jsoup.parseBodyFragment(
            """<img src="https://img.guru.porn/1/2/c.jpg" data-src="https://img.guru.porn/1/2/a.jpg">"""
        ).selectFirst("img")
        assertEquals("https://img.guru.porn/1/2/c.jpg", GuruParsers.extractCoverUrl(imgDirect, baseUrl))

        assertEquals(
            "https://www.guru.porn/search_suggestion.php?query=ana&lang=en",
            GuruParsers.buildSearchSuggestionUrl(baseUrl, "ana")
        )
        assertEquals(
            "https://www.guru.porn/get_related_videos.php?id=93823841&count=15&offset=30",
            GuruParsers.buildRelatedVideosUrl(baseUrl, "93823841", count = 15, offset = 30)
        )
    }

    @Test
    fun parseTagsRelatedFilter_supportsStudioNetworkSwitcherAndModelCategoriesWith4kMappedTo1080p() {
        val studioHtml = """
            <div class="headline reset_filters-btn sort_holder">
              <h1>Sample Studio</h1>
              <div class="select__label sort-btn"><div class="label">Latest</div></div>
              <ul id="list_videos_common_videos_list_sort_list">
                <li><a href="https://www.guru.porn/sites/studio-b/most-popular/">Most Viewed</a></li>
                <li><a href="https://www.guru.porn/sites/studio-b/top-rated/">Top Rated</a></li>
              </ul>
            </div>
            <div class="tags-related seo__tags">
              <div class="tag__item">
                <a class="sites__item" href="https://www.guru.porn/sites/studio-a/" title="Studio A">Studio A</a>
              </div>
              <div class="tag__item">
                <a class="sites__item" href="https://www.guru.porn/networks/net-a/" title="All Network Videos">All Network Videos</a>
              </div>
              <div class="tag__item">
                <a class="sites__item all_network" href="https://www.guru.porn/sites/studio-b/" title="Studio B">Studio B</a>
              </div>
            </div>
        """.trimIndent()
        val studioPage = GuruParsers.parseVideoListPage(
            html = studioHtml,
            baseUrl = baseUrl,
            requestPath = "/sites/studio-b/"
        )
        assertEquals("sort", studioPage.filters[0].key)
        val networkGroup = studioPage.filters.first { it.key == "network_site" }
        assertEquals("片商", networkGroup.label)
        assertEquals("/networks/net-a/", networkGroup.options.first().value)
        assertEquals("全部", networkGroup.options.first().label)
        assertEquals("/sites/studio-b/", networkGroup.selectedValue)
        assertEquals("Studio B", networkGroup.selectedLabel)
        assertTrue(networkGroup.isActive)

        val modelHtml = """
            <div class="headline reset_filters-btn sort_holder">
              <h1>Sample Creator</h1>
              <div class="select__label sort-btn"><div class="label">Latest</div></div>
              <ul id="list_videos_common_videos_list_sort_list">
                <li><a href="https://www.guru.porn/models/model-a/most-popular/">Most Viewed</a></li>
                <li><a href="https://www.guru.porn/models/model-a/top-rated/">Top Rated</a></li>
              </ul>
            </div>
            <div class="tags-related seo__tags">
              <div class="tag__item">
                <a class="sites__item" href="https://www.guru.porn/models/model-a/" title="All Videos">All Videos</a>
              </div>
              <div class="tag__item">
                <a class="sites__item" href="https://www.guru.porn/models/model-a/cat-a/" title="Cat A">Cat A</a>
              </div>
              <div class="tag__item">
                <a class="sites__item all_network" href="https://www.guru.porn/models/model-a/4k/" title="4K">4K</a>
              </div>
            </div>
        """.trimIndent()
        val modelPage = GuruParsers.parseVideoListPage(
            html = modelHtml,
            baseUrl = baseUrl,
            requestPath = "/models/model-a/4k/"
        )
        assertEquals("sort", modelPage.filters[0].key)
        val catGroup = modelPage.filters.first { it.key == "category" }
        assertEquals("类别", catGroup.label)
        assertEquals("/models/model-a/", catGroup.options.first().value)
        assertEquals("全部", catGroup.options.first().label)
        assertEquals("/models/model-a/4k/", catGroup.selectedValue)
        assertEquals("1080p", catGroup.selectedLabel)
        assertTrue(catGroup.isActive)

        assertEquals("/models/model-a/4k/", GuruParsers.stripListSortAndPage("/models/model-a/4k/most-popular/2/"))
        assertEquals("/networks/net-a/", GuruParsers.stripListSortAndPage("/networks/net-a/top-rated/"))
        assertEquals("most-popular", GuruParsers.extractVideoListSortSegment("/models/model-a/most-popular/"))
        assertEquals("", GuruParsers.extractVideoListSortSegment("/models/model-a/"))
    }
}
