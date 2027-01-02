package com.av123.video.data.source

import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.Episode
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterOption
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.NavChannel
import com.av123.video.data.model.NavChannelGroup
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URLEncoder
import java.util.Locale

/**
 * Guru (`https://www.guru.porn/`) 纯 JVM 解析器：
 * - 固定使用原站英文路由（不走 `/zh/`）
 * - 严格过滤 `.ourdreamai-native` 广告卡、第三方广告域、SEO 假文案、`.k4` 伪 4K 角标、Cookie 横幅与 `.after-header__nav` 推广条
 * - 区分硬 404 / 软 404（含 14 张真视频卡）/ embed 404 / `403 'Wrong IP'`
 * - 分页当前页只读 `a.current`（忽略容器恒为 `"1"` 的 `current` 属性）
 * - 搜索分页统一自拼 `/search/{kw}/{page}/`（绕过第 1 页坏 `a.next`）
 * - 保留 `/sites/` 与 `/networks/` 独立命名空间，禁止互改路径
 * - 屏蔽坏排序路由（`/models/top-rated/`、`/sites/top-rated/`、`/sites/most-popular/`）与失效时间筛选
 */
internal object GuruParsers {

    const val DEFAULT_BASE_URL = "https://www.guru.porn/"
    const val DEFAULT_LANGUAGE = "en"
    const val DEFAULT_RELATED_COUNT = 15

    /** 已核实的第三方广告与追踪域名（解析时整体剔除） */
    val BLOCKED_AD_DOMAINS: Set<String> = setOf(
        "a.labadena.com",
        "labadena.com",
        "svc.velvetloom.net",
        "velvetloom.net",
        "static.adplsr.com",
        "adplsr.com",
        "cdn.tapioni.com",
        "tapioni.com",
        "en.elowriderst.com",
        "elowriderst.com",
        "s.smartfloralab.com",
        "smartfloralab.com",
        "track.lovescape.link",
        "lovescape.link",
        "theporndude.com"
    )

    /** 失效的 `/latest-updates/` 时间筛选路径段（实测 5 个窗口 25/25 相同） */
    val BROKEN_LATEST_TIME_FILTERS: Set<String> = setOf(
        "3-days",
        "this-week",
        "this-month",
        "3-months",
        "6-months"
    )

    val ALLOWED_SEARCH_SORTS: Set<String> = setOf(
        "latest-updates",
        "most-popular",
        "top-rated"
    )

    val ALLOWED_MODEL_SORTS: Set<String> = setOf(
        "title",
        "total-videos"
    )

    val ALLOWED_SITE_SORTS: Set<String> = setOf(
        "title-az",
        "title-za",
        "total-videos"
    )

    val BROKEN_MODEL_SORTS: Set<String> = setOf("top-rated")
    val BROKEN_SITE_SORTS: Set<String> = setOf("top-rated", "most-popular")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val fullVideoPrefixRegex = Regex("""^\s*Full\s+Video\s+""", RegexOption.IGNORE_CASE)
    private val viewsRegex = Regex("""([\d,.]+)\s*([KMB])?""", RegexOption.IGNORE_CASE)
    private val trailingPageRegex = Regex("""/(\d+)/?$""")
    private val videoSlugRegex = Regex("""/videos/([^/?#]+)""")
    private val numericIdFromPathRegex = Regex("""/(?:preview|embed)/(\d+)(?:\.mp4|/|(?=[?#]|$))""")
    private val numericIdFromImgRegex = Regex("""img\.guru\.porn/\d+/(\d+)/""", RegexOption.IGNORE_CASE)
    private val yearFromIsoDateRegex = Regex("""^(\d{4})-\d{2}-\d{2}""")
    private val validIsoDateRegex = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val zhLocalePrefixRegex = Regex("""^/zh(?=/|$)""", RegexOption.IGNORE_CASE)
    private val trailingSlashExcludedRegex = Regex("""\.[a-zA-Z0-9]{2,5}$""")
    private val integerTextRegex = Regex("""^\d+$""")
    private val statsCountRegex = Regex("""([\d,.]+\s*[KMB]?)""", RegexOption.IGNORE_CASE)
    private val whitespaceRegex = Regex("""\s+""")

    // ==================== 错误与 404 判定 ====================

    /** 判断响应是否为裸域 CDN `403 'Wrong IP'`（重刷 cookie 无效，需直接熔断提示） */
    fun isWrongIpResponse(httpCode: Int, body: String): Boolean =
        httpCode == 403 && body.trim().equals("Wrong IP", ignoreCase = true)

    /**
     * 判断响应的 404 类型：先认 HTTP 状态码，再结合 DOM/文案特征细分为硬 404 / 软 404 / embed 404。
     * 避免把软 404 页附带的 14 张真视频卡误当作有效列表或详情。
     */
    fun detectNotFoundKind(httpCode: Int, html: String): GuruNotFoundKind {
        val doc = if (html.isNotBlank()) Jsoup.parse(html) else null
        val title = doc?.title().orEmpty().trim()
        val bodyClass = doc?.body()?.className().orEmpty()
        val hasThumb404 = doc?.selectFirst("div.thumb-404") != null
        val has404PageClass = bodyClass.split(whitespaceRegex).any { it == "404_page" }
        val isEmbed404Text = title.equals("404 / Page not found", ignoreCase = true) ||
            (doc?.body()?.text().orEmpty().trim().equals("404 / Page not found", ignoreCase = true))
        val isHard404Markup = title.equals("404 Not Found", ignoreCase = true) ||
            html.contains("/404.php") && doc?.select(".thumbs.list-videos > .item")?.isEmpty() != false

        if (isEmbed404Text) return GuruNotFoundKind.EMBED_404
        if (hasThumb404 || has404PageClass) return GuruNotFoundKind.SOFT_404
        if (httpCode == 404) {
            return when {
                html.contains("404 / Page not found", ignoreCase = true) -> GuruNotFoundKind.EMBED_404
                hasThumb404 -> GuruNotFoundKind.SOFT_404
                else -> GuruNotFoundKind.HARD_404
            }
        }
        if (isHard404Markup && title.contains("404", ignoreCase = true)) {
            return GuruNotFoundKind.HARD_404
        }
        return GuruNotFoundKind.NONE
    }

    /** 判断 URL 是否命中已知广告/追踪域名 */
    fun isBlockedAdUrl(url: String): Boolean {
        val host = SiteUrls.host(url)?.lowercase(Locale.ROOT) ?: return false
        return BLOCKED_AD_DOMAINS.any { blocked ->
            host == blocked || host.endsWith(".$blocked")
        }
    }

    /** 从响应 `Set-Cookie` 列表中提取有效的 `kt_acctoken`（跳过 `Max-Age=0` 或空删除项） */
    fun extractKtAccTokenCookie(setCookies: List<String>): String? {
        var result: String? = null
        for (raw in setCookies) {
            val segments = raw.split(';')
            val nameValue = segments.firstOrNull()?.trim().orEmpty()
            val eqIdx = nameValue.indexOf('=')
            if (eqIdx <= 0) continue
            val name = nameValue.substring(0, eqIdx).trim()
            if (!name.equals("kt_acctoken", ignoreCase = true)) continue
            val value = nameValue.substring(eqIdx + 1).trim()
            val isDeleted = value.isEmpty() || segments.drop(1).any { attr ->
                val trimmed = attr.trim().lowercase(Locale.ROOT)
                trimmed == "max-age=0" || trimmed.startsWith("max-age=-")
            }
            if (!isDeleted) {
                result = value
            }
        }
        return result
    }

    // ==================== 路由与 URL 构造 ====================

    /** 规范化相对路径：固定英文（剥离 `/zh/`），保留 `/sites/` 与 `/networks/` 各自命名空间 */
    fun normalizeEnglishPath(rawPath: String, baseUrl: String = DEFAULT_BASE_URL): String {
        val trimmed = rawPath.trim()
        if (trimmed.isBlank()) return "/"
        val pathAndQuery = if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            SiteUrls.pathAndQuery(trimmed)
        } else {
            if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        }
        val queryIdx = pathAndQuery.indexOf('?')
        val pathPart = if (queryIdx >= 0) pathAndQuery.substring(0, queryIdx) else pathAndQuery
        val queryPart = if (queryIdx >= 0) pathAndQuery.substring(queryIdx) else ""
        val withoutZh = pathPart.replaceFirst(zhLocalePrefixRegex, "").ifBlank { "/" }
        val normalizedPath = when {
            withoutZh == "/" -> "/"
            withoutZh.endsWith("/") -> withoutZh
            trailingSlashExcludedRegex.containsMatchIn(withoutZh) -> withoutZh
            else -> "$withoutZh/"
        }
        return normalizedPath + queryPart
    }

    /** 检查路径是否属于已知坏路由或禁用入口 */
    fun isBrokenRoutePath(rawPath: String): Boolean {
        val clean = normalizeEnglishPath(rawPath).substringBefore('?').lowercase(Locale.ROOT)
        if (clean == "/login/" || clean == "/upgrade/") return true
        if (clean.startsWith("/models/top-rated/")) return true
        if (clean.startsWith("/sites/top-rated/") || clean.startsWith("/sites/most-popular/")) return true
        if (clean.startsWith("/channels/")) return true
        if (clean.startsWith("/latest-updates/")) {
            val seg = clean.removePrefix("/latest-updates/").substringBefore('/')
            if (seg in BROKEN_LATEST_TIME_FILTERS) return true
        }
        return false
    }

    /**
     * 构造可靠的 Guru 搜索路径：
     * - 第 1 页：`/search/{kw}/`（或 `/search/{kw}/{sort}/`）
     * - 第 2 页起：**必须**自拼美化路径 `/search/{kw}/{page}/`（或 `/search/{kw}/{sort}/{page}/`），
     *   绝不跟随第 1 页损坏的 `/search/2/?q={kw}` 分页链接。
     */
    fun buildSearchPath(keyword: String, page: Int = 1, sort: String = ""): String {
        val encoded = encodePathSegment(keyword.trim().lowercase(Locale.ROOT))
        if (encoded.isBlank()) return "/latest-updates/"
        val safePage = page.coerceAtLeast(1)
        val cleanSort = sort.trim().lowercase(Locale.ROOT)
            .takeIf { it in ALLOWED_SEARCH_SORTS }
        return buildString {
            append("/search/").append(encoded).append('/')
            if (cleanSort != null) append(cleanSort).append('/')
            if (safePage > 1) append(safePage).append('/')
        }
    }

    /** 构造创作者索引路径（拒绝坏排序 `top-rated`） */
    fun buildModelsPath(
        page: Int = 1,
        countryId: String = "",
        genderId: String = "",
        section: String = "",
        sort: String = ""
    ): String {
        val safePage = page.coerceAtLeast(1)
        val cleanSort = sort.trim().lowercase(Locale.ROOT)
            .takeIf { it in ALLOWED_MODEL_SORTS }
        val basePath = buildString {
            append("/models/")
            if (cleanSort != null) append(cleanSort).append('/')
            if (safePage > 1) append(safePage).append('/')
        }
        val params = buildList {
            countryId.trim().takeIf { it.isNotEmpty() }?.let { add("country_id=${encodeQuery(it)}") }
            genderId.trim().takeIf { it == "0" || it == "1" }?.let { add("gender_id=$it") }
            section.trim().uppercase(Locale.ROOT).takeIf { it.length == 1 && it[0] in 'A'..'Z' }
                ?.let { add("section=$it") }
        }
        return if (params.isEmpty()) basePath else "$basePath?${params.joinToString("&")}"
    }

    /** 构造站点/片商索引路径（拒绝坏排序 `top-rated` / `most-popular`） */
    fun buildSitesPath(page: Int = 1, sort: String = ""): String {
        val safePage = page.coerceAtLeast(1)
        val cleanSort = sort.trim().lowercase(Locale.ROOT)
            .takeIf { it in ALLOWED_SITE_SORTS }
        return buildString {
            append("/sites/")
            if (cleanSort != null) append(cleanSort).append('/')
            if (safePage > 1) append(safePage).append('/')
        }
    }

    /** 构造标签列表路径（标签页无排序，`/tags/{slug}/top-rated/` 为硬 404） */
    fun buildTagPath(slug: String, page: Int = 1): String {
        val cleanSlug = encodePathSegment(slug.trim())
        if (cleanSlug.isBlank()) return "/tags/"
        val safePage = page.coerceAtLeast(1)
        return if (safePage > 1) "/tags/$cleanSlug/$safePage/" else "/tags/$cleanSlug/"
    }

    /** 构造 `/get_related_videos.php` 请求地址 */
    fun buildRelatedVideosUrl(
        baseUrl: String,
        videoId: String,
        count: Int = DEFAULT_RELATED_COUNT,
        offset: Int = DEFAULT_RELATED_COUNT
    ): String = SiteUrls.resolve(
        baseUrl,
        "/get_related_videos.php?id=${encodeQuery(videoId.trim())}&count=${count.coerceAtLeast(1)}&offset=${offset.coerceAtLeast(0)}"
    )

    /** 清洗 Guru 首页缓存中的旧版外链/首页占位导航项（如升级前落盘的 ThePornDude） */
    fun sanitizeHomeFeedNav(feed: HomeFeed): HomeFeed {
        if (feed.siteId != GURU_SITE_ID) return feed
        val cleanGroups = feed.navGroups.mapNotNull { group ->
            val filtered = group.channels.filterNot { ch ->
                ch.path == "/" ||
                    ch.name.contains("theporndude", ignoreCase = true) ||
                    isBlockedAdUrl(ch.path)
            }
            if (filtered.isEmpty()) null else group.copy(channels = filtered)
        }
        val cleanCategories = feed.categories.filterNot { cat ->
            cat.contains("theporndude", ignoreCase = true)
        }
        return if (cleanGroups == feed.navGroups && cleanCategories == feed.categories) {
            feed
        } else {
            feed.copy(navGroups = cleanGroups, categories = cleanCategories)
        }
    }

    /** 构造 `/search_suggestion.php` 请求地址（固定英文） */
    fun buildSearchSuggestionUrl(
        baseUrl: String,
        query: String,
        lang: String = DEFAULT_LANGUAGE
    ): String = SiteUrls.resolve(
        baseUrl,
        "/search_suggestion.php?query=${encodeQuery(query.trim())}&lang=${encodeQuery(lang)}"
    )

    // ==================== 首页解析 ====================

    fun parseHomeFeed(html: String, baseUrl: String = DEFAULT_BASE_URL): HomeFeed {
        val doc = Jsoup.parse(html, baseUrl)

        // 仅读侧边主导航，忽略 `.after-header__nav` 推广横条
        val baseHost = SiteUrls.host(baseUrl)
        val navChannels = doc.select("nav.sidebar__nav a.nav__item[href]")
            .mapNotNull { link ->
                val href = link.attr("href").trim()
                if (href.isBlank() || isBlockedAdUrl(href)) return@mapNotNull null
                val resolvedHref = SiteUrls.resolve(baseUrl, href)
                if (isBlockedAdUrl(resolvedHref)) return@mapNotNull null
                val linkHost = SiteUrls.host(resolvedHref)
                if (baseHost != null && (linkHost == null || !linkHost.equals(baseHost, ignoreCase = true))) {
                    return@mapNotNull null
                }
                val path = normalizeEnglishPath(href, baseUrl)
                if (path == "/" || isBrokenRoutePath(path)) return@mapNotNull null
                val label = link.text().trim()
                if (label.isBlank() || label.contains("theporndude", ignoreCase = true)) return@mapNotNull null
                NavChannel(name = label, path = path)
            }
            .distinctBy { it.path }

        val navGroups = if (navChannels.isNotEmpty()) {
            listOf(NavChannelGroup(title = null, channels = navChannels))
        } else {
            emptyList()
        }

        val hotContainer = doc.selectFirst("#list_videos_videos_watched_right_now_items")
            ?: doc.selectFirst("#list_videos_videos_watched_right_now .thumbs.list-videos")
        val latestContainer = doc.selectFirst("#list_videos_most_recent_videos_items")
            ?: doc.selectFirst("#list_videos_most_recent_videos .thumbs.list-videos")

        val hotVideos = hotContainer
            ?.let { parseCardsFromContainer(it, baseUrl, category = "Full Porn") }
            .orEmpty()
            .distinctBy { it.id }

        val latestVideos = latestContainer
            ?.let { parseCardsFromContainer(it, baseUrl, category = "Latest") }
            .orEmpty()
            .distinctBy { it.id }

        val categories = buildList {
            add("All")
            navChannels.forEach { if (it.name !in this) add(it.name) }
        }

        val byCategory = buildMap {
            if (hotVideos.isNotEmpty()) put("Full Porn", hotVideos)
            if (latestVideos.isNotEmpty()) put("Latest", latestVideos)
        }

        return HomeFeed(
            categories = categories,
            featured = emptyList(),
            hot = hotVideos,
            latest = latestVideos,
            byCategory = byCategory,
            navGroups = navGroups,
            hotMorePath = "/most-popular/",
            latestMorePath = "/latest-updates/",
            siteId = GURU_SITE_ID
        )
    }

    // ==================== 通用视频列表页解析 ====================

    fun parseVideoListPage(
        html: String,
        baseUrl: String = DEFAULT_BASE_URL,
        requestPath: String = "/latest-updates/",
        label: String = "",
        httpCode: Int = 200
    ): CategoryPage {
        val notFoundKind = detectNotFoundKind(httpCode, html)
        if (notFoundKind != GuruNotFoundKind.NONE) {
            return CategoryPage(
                videos = emptyList(),
                pagination = null,
                siteId = GURU_SITE_ID
            )
        }

        val doc = Jsoup.parse(html, baseUrl)
        val container = doc.selectFirst("#custom_list_videos_videos_list_search_result_items")
            ?: doc.selectFirst("#list_videos_common_videos_list_items")
            ?: doc.selectFirst("#list_videos_most_recent_videos_items")
            ?: doc.selectFirst(".thumbs.list-videos")

        val videos = container
            ?.let { parseCardsFromContainer(it, baseUrl, category = label) }
            .orEmpty()
            .distinctBy { it.id }

        val pagination = parsePagination(doc, requestPath)
        val normalizedRequest = normalizeEnglishPath(requestPath, baseUrl)
        val actressProfile = if (normalizedRequest.startsWith("/models/")) {
            parseCardHeaderProfile(doc, baseUrl)
        } else {
            null
        }
        val sortFilters = parseVideoListSortFilters(doc, normalizedRequest, baseUrl)
        val scopeFilter = parseTagsRelatedFilter(doc, normalizedRequest, baseUrl)
        val filters = if (scopeFilter != null) sortFilters + scopeFilter else sortFilters

        return CategoryPage(
            videos = videos,
            pagination = pagination,
            filters = filters,
            actressProfile = actressProfile,
            siteId = GURU_SITE_ID,
            finalRelativePath = normalizedRequest
        )
    }

    // ==================== 索引页解析（分类 / 标签 / 创作者 / 站点） ====================

    /**
     * 解析 `/categories/` 分类索引。
     * 注意：线上 `/categories/2/..15/` 是伪分页（每页都返回相同的全部 354 项），
     * 因此此处**强制**返回 `pagination = null`。
     */
    fun parseCategoriesIndex(html: String, baseUrl: String = DEFAULT_BASE_URL): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        val container = doc.selectFirst("#custom_list_categories_categories_list_items")
            ?: doc.selectFirst(".list-categories")
        val entries = container?.select("a.item[href]").orEmpty().mapNotNull { link ->
            val href = link.attr("href").trim()
            if (href.isBlank() || isBlockedAdUrl(href)) return@mapNotNull null
            val path = normalizeEnglishPath(href, baseUrl)
            if (!path.startsWith("/categories/")) return@mapNotNull null
            val name = link.text().trim().ifBlank { link.attr("title").trim() }
            if (name.isBlank()) return@mapNotNull null
            IndexEntry(
                name = name,
                path = path,
                siteId = GURU_SITE_ID
            )
        }.distinctBy { it.path }

        return CategoryPage(
            videos = emptyList(),
            pagination = null,
            totalCount = entries.size.takeIf { it > 0 },
            entries = entries,
            isIndex = true,
            siteId = GURU_SITE_ID,
            finalRelativePath = "/categories/"
        )
    }

    /** 解析 `/tags/` 标签索引（无分页、无排序，命名空间独立于 `/categories/`） */
    fun parseTagsIndex(html: String, baseUrl: String = DEFAULT_BASE_URL): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        val entries = doc.select(".list-tags ul.item li a[href]").mapNotNull { link ->
            val href = link.attr("href").trim()
            if (href.isBlank() || isBlockedAdUrl(href)) return@mapNotNull null
            val path = normalizeEnglishPath(href, baseUrl)
            if (!path.startsWith("/tags/")) return@mapNotNull null
            val name = link.text().trim()
            if (name.isBlank()) return@mapNotNull null
            IndexEntry(
                name = name,
                path = path,
                siteId = GURU_SITE_ID
            )
        }.distinctBy { it.path }

        return CategoryPage(
            videos = emptyList(),
            pagination = null,
            totalCount = entries.size.takeIf { it > 0 },
            entries = entries,
            isIndex = true,
            siteId = GURU_SITE_ID,
            finalRelativePath = "/tags/"
        )
    }

    /** 解析 `/models/` 创作者索引（直接读 DOM 头像 `.png`/`.jpg`，`.no-thumb` 留空；剔除坏排序） */
    fun parseModelsIndex(
        html: String,
        baseUrl: String = DEFAULT_BASE_URL,
        requestPath: String = "/models/"
    ): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        val container = doc.selectFirst("#custom_list_models_models_list_items")
            ?: doc.selectFirst(".thumbs.list-models")
        val entries = container?.select("> .item").orEmpty().mapNotNull { item ->
            val link = item.selectFirst("a.item-info[href]")
                ?: item.selectFirst("a[href*=\"/models/\"]")
                ?: return@mapNotNull null
            val href = link.attr("href").trim()
            if (href.isBlank() || isBlockedAdUrl(href)) return@mapNotNull null
            val path = normalizeEnglishPath(href, baseUrl)
            if (!path.startsWith("/models/")) return@mapNotNull null
            val name = link.text().trim().ifBlank { link.attr("title").trim() }
            if (name.isBlank()) return@mapNotNull null
            val avatarUrl = extractAvatarUrl(item.selectFirst(".thumb-img-model") ?: item, baseUrl)
            val videosCount = textWithoutSvg(item.selectFirst(".duration"))
            IndexEntry(
                name = name,
                path = path,
                count = videosCount,
                videos = videosCount,
                avatarUrl = avatarUrl,
                siteId = GURU_SITE_ID
            )
        }.distinctBy { it.path }

        val parsedFilters = parseModelIndexFilters(html, baseUrl)
        val filterGroups = buildModelFilterGroups(parsedFilters, requestPath)

        return CategoryPage(
            videos = emptyList(),
            pagination = parsePagination(doc, requestPath),
            entries = entries,
            isIndex = true,
            filters = filterGroups,
            siteId = GURU_SITE_ID,
            finalRelativePath = normalizeEnglishPath(requestPath, baseUrl)
        )
    }

    /**
     * 解析 `/models/` 筛选控件（`country_id` / `section` / `gender_id` / 有效排序）。
     * 自动过滤坏排序路由 `/models/top-rated/` 以及纯前端切换按钮 `.filters_name`。
     */
    fun parseModelIndexFilters(html: String, baseUrl: String = DEFAULT_BASE_URL): GuruModelIndexFilters {
        val doc = Jsoup.parse(html, baseUrl)
        val root = doc.selectFirst(".filters-container-models") ?: return GuruModelIndexFilters()
        val countries = mutableListOf<GuruIndexFilterOption>()
        val sorts = mutableListOf<GuruIndexFilterOption>()
        val sections = mutableListOf<GuruIndexFilterOption>()
        val genders = mutableListOf<GuruIndexFilterOption>()

        root.select(".form-row").forEach { row ->
            val labelText = row.selectFirst("label")?.text()?.trim().orEmpty().lowercase(Locale.ROOT)
            row.select(".select__list a[href]").forEach { a ->
                val rawHref = a.attr("href").trim()
                if (rawHref.isBlank() || isBlockedAdUrl(rawHref)) return@forEach
                val path = normalizeEnglishPath(rawHref, baseUrl)
                val optionLabel = a.text().trim()
                if (optionLabel.isBlank()) return@forEach
                when (labelText) {
                    "country" -> {
                        val value = SiteUrls.queryParameter(SiteUrls.resolve(baseUrl, path), "country_id").orEmpty()
                        if (value.isNotBlank()) countries += GuruIndexFilterOption(value, optionLabel, path)
                    }
                    "sort" -> {
                        val sortSeg = path.removePrefix("/models/").substringBefore('/').lowercase(Locale.ROOT)
                        if (sortSeg in BROKEN_MODEL_SORTS || isBrokenRoutePath(path)) return@forEach
                        if (sortSeg in ALLOWED_MODEL_SORTS) {
                            sorts += GuruIndexFilterOption(sortSeg, optionLabel, path)
                        }
                    }
                    "letter", "alphabet" -> {
                        val value = a.attr("data-section").trim()
                            .ifBlank { SiteUrls.queryParameter(SiteUrls.resolve(baseUrl, path), "section").orEmpty() }
                            .uppercase(Locale.ROOT)
                        if (value.isNotBlank()) sections += GuruIndexFilterOption(value, optionLabel, path)
                    }
                    "gender" -> {
                        val value = SiteUrls.queryParameter(SiteUrls.resolve(baseUrl, path), "gender_id").orEmpty()
                        genders += GuruIndexFilterOption(value, optionLabel, path)
                    }
                }
            }
        }
        return GuruModelIndexFilters(
            countries = countries.distinctBy { it.value },
            sorts = sorts.distinctBy { it.value },
            sections = sections.distinctBy { it.value },
            genders = genders.distinctBy { it.value }
        )
    }

    /** 解析 `/sites/` 站点/片商索引（保留 `/sites/` 命名空间，剔除坏排序路由） */
    fun parseSitesIndex(
        html: String,
        baseUrl: String = DEFAULT_BASE_URL,
        requestPath: String = "/sites/"
    ): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        val container = doc.selectFirst("#custom_list_content_sources_sponsors_list_items")
            ?: doc.selectFirst(".thumbs.list-categories")
        val entries = container?.select("> .item").orEmpty().mapNotNull { item ->
            val link = item.selectFirst(".item-info a[href]")
                ?: item.selectFirst("a[href*=\"/sites/\"]")
                ?: return@mapNotNull null
            val href = link.attr("href").trim()
            if (href.isBlank() || isBlockedAdUrl(href)) return@mapNotNull null
            val path = normalizeEnglishPath(href, baseUrl)
            if (!path.startsWith("/sites/")) return@mapNotNull null
            val name = link.text().trim().ifBlank { link.attr("title").trim() }
            if (name.isBlank()) return@mapNotNull null
            val videosCount = textWithoutSvg(item.selectFirst(".duration"))
            IndexEntry(
                name = name,
                path = path,
                count = videosCount,
                videos = videosCount,
                avatarUrl = extractCoverUrl(item.selectFirst("img"), baseUrl),
                siteId = GURU_SITE_ID
            )
        }.distinctBy { it.path }

        val sortOptions = parseSitesIndexSorts(html, baseUrl)
        val filters = if (sortOptions.isNotEmpty()) {
            val currentSort = requestPath.substringBefore('?')
                .removePrefix("/sites/")
                .substringBefore('/')
                .lowercase(Locale.ROOT)
                .takeIf { it in ALLOWED_SITE_SORTS }
                .orEmpty()
            listOf(
                FilterGroup(
                    key = "sort",
                    label = "排序",
                    options = buildList {
                        // 原站下拉会隐藏当前已选中的排序项，这里固定补齐全部有效排序，避免切换后顶栏胶囊文案回落为首项
                        add(FilterOption(value = "", label = localizeGuruOptionLabel("Date of Update")))
                        add(FilterOption(value = "title-az", label = localizeGuruOptionLabel("Alphabetically A-Z")))
                        add(FilterOption(value = "title-za", label = localizeGuruOptionLabel("Alphabetically Z-A")))
                        add(FilterOption(value = "total-videos", label = localizeGuruOptionLabel("Many Videos")))
                        sortOptions.forEach { opt ->
                            if (none { it.value == opt.sortKey }) {
                                add(FilterOption(value = opt.sortKey, label = localizeGuruOptionLabel(opt.label)))
                            }
                        }
                    },
                    selectedValue = currentSort
                )
            )
        } else {
            emptyList()
        }

        return CategoryPage(
            videos = emptyList(),
            pagination = parsePagination(doc, requestPath),
            entries = entries,
            isIndex = true,
            filters = filters,
            siteId = GURU_SITE_ID,
            finalRelativePath = normalizeEnglishPath(requestPath, baseUrl)
        )
    }

    /** 解析 `/sites/` 排序下拉，过滤坏路由 `/sites/top-rated/` 与 `/sites/most-popular/` */
    fun parseSitesIndexSorts(html: String, baseUrl: String = DEFAULT_BASE_URL): List<GuruSiteSortOption> {
        val doc = Jsoup.parse(html, baseUrl)
        val links = doc.select("#custom_list_content_sources_sponsors_list_sort_list a[href]")
        return links.mapNotNull { a ->
            val href = a.attr("href").trim()
            if (href.isBlank() || isBlockedAdUrl(href)) return@mapNotNull null
            val path = normalizeEnglishPath(href, baseUrl)
            val sortKey = path.removePrefix("/sites/").substringBefore('/').lowercase(Locale.ROOT)
            if (sortKey in BROKEN_SITE_SORTS || isBrokenRoutePath(path)) return@mapNotNull null
            if (sortKey !in ALLOWED_SITE_SORTS) return@mapNotNull null
            val label = a.text().trim()
            if (label.isBlank()) return@mapNotNull null
            GuruSiteSortOption(sortKey = sortKey, label = label, path = path)
        }.distinctBy { it.sortKey }
    }

    // ==================== 详情页 / 清晰度 / JSON-LD / 相关推荐 ====================

    fun parseVideoDetail(
        html: String,
        baseUrl: String = DEFAULT_BASE_URL,
        reference: Video? = null,
        httpCode: Int = 200
    ): GuruDetailParseResult {
        val notFoundKind = detectNotFoundKind(httpCode, html)
        if (notFoundKind != GuruNotFoundKind.NONE) {
            return GuruDetailParseResult(video = null, notFoundKind = notFoundKind)
        }

        val doc = Jsoup.parse(html, baseUrl)
        val jsonLd = parseJsonLdFromHtml(html)
        val qualitySources = parseQualitySources(doc, baseUrl)
        val relatedLoadMeta = parseRelatedLoadMeta(doc)
        val title = sanitizeVideoTitle(
            doc.selectFirst(".video-info h1")?.text()?.trim().orEmpty()
                .ifBlank { doc.selectFirst("h1")?.text()?.trim().orEmpty() }
                .ifBlank { jsonLd?.name.orEmpty() }
                .ifBlank { reference?.title.orEmpty() }
        )

        if (title.isBlank() && qualitySources.isEmpty()) {
            return GuruDetailParseResult(video = null, notFoundKind = GuruNotFoundKind.HARD_404)
        }

        val posterUrl = extractUsableUrl(doc.selectFirst("video[poster]")?.attr("poster"), baseUrl)
            .ifBlank { reference?.coverUrl.orEmpty() }
        val sourcePageUrl = reference?.sourcePageUrl.orEmpty()
        val detailPath = reference?.detailPath.orEmpty()
            .ifBlank { if (sourcePageUrl.isNotBlank()) normalizeEnglishPath(sourcePageUrl, baseUrl) else "" }
        val slug = reference?.id.orEmpty().ifBlank { extractVideoSlug(detailPath).orEmpty() }

        val numericVideoId = relatedLoadMeta?.videoId.orEmpty()
            .ifBlank { doc.selectFirst("[data-video-id]")?.attr("data-video-id")?.trim().orEmpty() }
            .ifBlank { extractNumericVideoId(jsonLd?.embedUrl.orEmpty(), posterUrl, reference?.previewUrl.orEmpty()) }

        // 注意：只读取 `.video-info` 内部的发布时间与播放数；绝不读取 `.page_desc` 或 `meta[name=description]`
        val postedAgo = doc.select(".video-info__row")
            .firstOrNull { it.text().trim().startsWith("Posted date:", ignoreCase = true) }
            ?.let { row -> row.selectFirst("span")?.text()?.trim().orEmpty() }
            .orEmpty()
            .ifBlank { reference?.publishedAgo.orEmpty() }

        val viewsText = textWithoutSvg(
            doc.select(".video-info__stat")
                .firstOrNull { stat ->
                    !stat.hasClass("video-info__stat--clickable") &&
                        !stat.hasClass("rate-like") &&
                        !stat.hasClass("rate-dislike") &&
                        !stat.hasClass("js-open-report")
                }
        )
        val viewsLong = parseViewsCount(viewsText)
            .takeIf { it > 0L }
            ?: jsonLd?.views
            ?: reference?.views
            ?: 0L

        val infoRows = parseDetailInfoRows(doc, baseUrl, jsonLd?.uploadDate.orEmpty())
        val uploadYear = jsonLd?.uploadDate.orEmpty().let { date ->
            yearFromIsoDateRegex.find(date)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }

        val defaultSource = selectDefaultQuality(qualitySources)
        val episodes = qualitySources.map { src ->
            Episode(name = src.displayLabel, url = src.url)
        }

        val primaryCategory = infoRows
            .firstOrNull { it.label == "类别" || it.label.equals("Categories", ignoreCase = true) }
            ?.chips?.firstOrNull()?.text.orEmpty()
            .ifBlank { reference?.category.orEmpty() }

        val video = Video(
            id = slug,
            title = title,
            category = primaryCategory,
            coverUrl = posterUrl,
            sourcePageUrl = sourcePageUrl,
            // 不使用 `/embed/{id}/` 作为兜底播放地址，直接记录默认 `/get_file/...` 源
            embedUrl = defaultSource?.url.orEmpty(),
            year = uploadYear,
            // 严禁读取 `.page_desc` / `meta[name=description]` SEO 假简介
            synopsis = "",
            episodeCount = episodes.size.coerceAtLeast(1),
            episodes = episodes,
            previewUrl = reference?.previewUrl.orEmpty(),
            detailPath = detailPath,
            durationText = reference?.durationText.orEmpty(),
            views = viewsLong,
            viewsText = viewsText.ifBlank { reference?.viewsText.orEmpty() },
            publishedAgo = postedAgo,
            infoRows = infoRows,
            siteId = GURU_SITE_ID,
            englishTitle = title
        )

        val relatedContainer = doc.selectFirst("#list_videos_related_videos_items")
        val relatedStatic = relatedContainer
            ?.let { parseCardsFromContainer(it, baseUrl, category = "Related") }
            .orEmpty()
            .filterNot { slug.isNotBlank() && it.id == slug }
            .distinctBy { it.id }

        return GuruDetailParseResult(
            video = video,
            relatedStatic = relatedStatic,
            jsonLd = jsonLd,
            qualitySources = qualitySources,
            relatedLoadMeta = relatedLoadMeta,
            numericVideoId = numericVideoId,
            notFoundKind = GuruNotFoundKind.NONE
        )
    }

    /** 解析详情页 `<video> <source>` 清晰度列表，将 `2160p`/`4K` 展示标签映射为 `1080p` */
    fun parseQualitySources(doc: Document, baseUrl: String = DEFAULT_BASE_URL): List<GuruVideoQualitySource> =
        parseSourcesFromElements(doc.select("video source[src]"), baseUrl)

    /** 解析 `/embed/{id}/` 中的 `<source>` 列表（仅供测试与排查使用，业务播放不做 embed 兜底） */
    fun parseEmbedSources(html: String, baseUrl: String = DEFAULT_BASE_URL): List<GuruVideoQualitySource> {
        val kind = detectNotFoundKind(200, html)
        if (kind != GuruNotFoundKind.NONE) return emptyList()
        val doc = Jsoup.parse(html, baseUrl)
        return parseSourcesFromElements(doc.select("video source[src]"), baseUrl)
    }

    private fun parseSourcesFromElements(
        elements: List<Element>,
        baseUrl: String
    ): List<GuruVideoQualitySource> {
        return elements.mapNotNull { source ->
            val rawSrc = source.attr("src").trim()
            if (rawSrc.isBlank() || isBlockedAdUrl(rawSrc)) return@mapNotNull null
            val url = SiteUrls.resolve(baseUrl, rawSrc)
            val label = source.attr("label").trim()
            val lowerLabel = label.lowercase(Locale.ROOT)
            val isPseudo4k = lowerLabel == "2160p" || lowerLabel == "4k"
            val displayLabel = when {
                lowerLabel == "4k" -> "1080p"
                else -> SiteCapabilities.GURU.mapDisplayQuality(label)
            }.ifBlank { "default" }
            val selected = source.hasAttr("selected") &&
                !source.attr("selected").equals("false", ignoreCase = true)
            val isRedirect = source.attr("data-redirect").trim() == "1"
            GuruVideoQualitySource(
                label = label,
                displayLabel = displayLabel,
                url = url,
                selected = selected,
                isRedirect = isRedirect,
                isPseudo4k = isPseudo4k
            )
        }
    }

    /** 优先选择站点默认 `selected` 档（通常为 `720p`），其次显式 `720p`，最后回退首项 */
    fun selectDefaultQuality(sources: List<GuruVideoQualitySource>): GuruVideoQualitySource? =
        sources.firstOrNull { it.selected }
            ?: sources.firstOrNull { it.displayLabel.equals("720p", ignoreCase = true) }
            ?: sources.firstOrNull()

    /** 从详情页 HTML 的 `<script type="application/ld+json">` 中提取 `VideoObject` */
    fun parseJsonLdFromHtml(html: String): GuruJsonLd? {
        val doc = Jsoup.parse(html)
        doc.select("script[type=\"application/ld+json\"]").forEach { script ->
            val raw = script.data().ifBlank { script.html() }.trim()
            if (raw.isNotBlank()) {
                parseJsonLd(raw)?.let { return it }
            }
        }
        return null
    }

    /**
     * 解析 `VideoObject` JSON-LD：
     * - 保留合法 `uploadDate`（`YYYY-MM-DD`）与 `embedUrl`
     * - 强制忽略坏值 `duration`（线上恒为 `"PTHMS"`）
     */
    fun parseJsonLd(jsonText: String): GuruJsonLd? = runCatching {
        val root = json.parseToJsonElement(jsonText)
        val obj = when (root) {
            is JsonObject -> root
            is JsonArray -> root.firstNotNullOfOrNull { it as? JsonObject }
            else -> null
        } ?: return@runCatching null

        val type = obj["@type"]?.jsonPrimitive?.content.orEmpty()
        if (type.isNotBlank() && !type.equals("VideoObject", ignoreCase = true)) {
            return@runCatching null
        }

        val uploadDate = obj["uploadDate"]?.jsonPrimitive?.content?.trim().orEmpty()
            .takeIf { validIsoDateRegex.matches(it) }
            .orEmpty()

        var views = 0L
        var likes = 0L
        obj["interactionStatistic"]?.jsonArray?.forEach { entry ->
            val stat = entry as? JsonObject ?: return@forEach
            val interactionType = stat["interactionType"]?.jsonPrimitive?.content.orEmpty()
            val count = stat["userInteractionCount"]?.jsonPrimitive?.content?.trim()?.toLongOrNull() ?: 0L
            when {
                interactionType.contains("WatchAction", ignoreCase = true) -> views = count
                interactionType.contains("LikeAction", ignoreCase = true) -> likes = count
            }
        }

        GuruJsonLd(
            name = obj["name"]?.jsonPrimitive?.content.orEmpty().trim(),
            description = obj["description"]?.jsonPrimitive?.content.orEmpty().trim(),
            thumbnailUrl = obj["thumbnailUrl"]?.jsonPrimitive?.content.orEmpty().trim(),
            uploadDate = uploadDate,
            embedUrl = obj["embedUrl"]?.jsonPrimitive?.content.orEmpty().trim(),
            views = views,
            likes = likes
        )
    }.getOrNull()

    fun parseRelatedLoadMeta(doc: Document): GuruRelatedLoadMeta? {
        val el = doc.selectFirst("#load-related") ?: return null
        val videoId = el.attr("data-video-id").trim()
        if (videoId.isBlank()) return null
        val count = el.attr("data-count").trim().toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_RELATED_COUNT
        val offset = el.attr("data-offset").trim().toIntOrNull()?.takeIf { it >= 0 } ?: count
        return GuruRelatedLoadMeta(videoId = videoId, count = count, offset = offset)
    }

    /**
     * 解析 `/get_related_videos.php` 返回的 HTML 片段（非 JSON）：
     * 过滤 `.ourdreamai-native` 广告卡、广告域名、`.thumb-404` 及自引视频。
     */
    fun parseRelatedVideosFragment(
        html: String,
        baseUrl: String = DEFAULT_BASE_URL,
        selfVideoId: String = ""
    ): List<Video> {
        if (html.isBlank()) return emptyList()
        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val container = doc.selectFirst(".thumbs.list-videos") ?: doc.body()
        return parseCardsFromContainer(container, baseUrl, category = "Related")
            .filterNot { selfVideoId.isNotBlank() && it.id == selfVideoId }
            .distinctBy { it.id }
    }

    /** 合并并按 `id` 去重相关推荐批次 */
    fun dedupRelatedVideos(
        existing: List<Video>,
        incoming: List<Video>,
        selfVideoId: String = ""
    ): List<Video> {
        val seen = HashSet<String>()
        if (selfVideoId.isNotBlank()) seen.add(selfVideoId)
        val merged = mutableListOf<Video>()
        for (video in existing) {
            if (seen.add(video.id)) merged.add(video)
        }
        for (video in incoming) {
            if (seen.add(video.id)) merged.add(video)
        }
        return merged
    }

    // ==================== 搜索联想 JSON ====================

    fun parseSearchSuggestions(jsonText: String): GuruSearchSuggestionsResponse? = runCatching {
        val root = json.parseToJsonElement(jsonText).jsonObject
        val query = root["query"]?.jsonPrimitive?.content.orEmpty()
        val items = root["suggestions"]?.jsonArray.orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val value = obj["value"]?.jsonPrimitive?.content?.trim().orEmpty()
            val data = obj["data"] as? JsonObject ?: return@mapNotNull null
            val content = data["content"]?.jsonPrimitive?.content?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val dir = data["dir"]?.jsonPrimitive?.content?.trim().orEmpty()
            val quantity = data["quantity"]?.jsonPrimitive?.intOrNull ?: 0
            if (value.isBlank() || content.isBlank() || dir.isBlank()) return@mapNotNull null
            val safeDir = dir.takeUnless { it.contains('/') || it.contains("..") }.orEmpty()
            val routePath = when (content) {
                "pornstars" -> safeDir.takeIf { it.isNotBlank() }?.let { "/models/$it/" }
                "categories" -> safeDir.takeIf { it.isNotBlank() }?.let { "/categories/$it/" }
                "networks" -> safeDir.takeIf { it.isNotBlank() }?.let { "/networks/$it/" }
                // `/channels/{dir}/` 线上 404，但实测联想接口的 `channels` 组与 `/sites/{dir}/` 一一对应
                "channels" -> safeDir.takeIf { it.isNotBlank() }?.let { "/sites/$it/" }
                else -> null
            }?.takeUnless { isBrokenRoutePath(it) }
            GuruSearchSuggestionItem(
                value = value,
                content = content,
                dir = dir,
                quantity = quantity,
                path = routePath
            )
        }
        GuruSearchSuggestionsResponse(query = query, suggestions = items)
    }.getOrNull()

    // ==================== RSS & Sitemap XML ====================

    fun parseRssFeed(xmlText: String, baseUrl: String = DEFAULT_BASE_URL): List<GuruRssItem> {
        if (xmlText.isBlank()) return emptyList()
        val doc = Jsoup.parse(xmlText, "", Parser.xmlParser())
        return doc.select("channel > item").mapNotNull { item ->
            val title = item.selectFirst("title")?.text()?.trim().orEmpty()
            val link = item.selectFirst("link")?.text()?.trim().orEmpty()
            if (link.isBlank() || isBlockedAdUrl(link)) return@mapNotNull null
            val descHtml = item.selectFirst("description")?.text().orEmpty()
            val coverUrl = if (descHtml.isNotBlank()) {
                extractCoverUrl(Jsoup.parseBodyFragment(descHtml, baseUrl).selectFirst("img"), baseUrl)
            } else {
                ""
            }
            GuruRssItem(
                title = title,
                link = link,
                slug = extractVideoSlug(link).orEmpty(),
                coverUrl = coverUrl,
                pubDate = item.selectFirst("pubDate")?.text()?.trim().orEmpty(),
                guid = item.selectFirst("guid")?.text()?.trim().orEmpty()
            )
        }
    }

    fun parseSitemapIndex(xmlText: String): List<GuruSitemapEntry> {
        if (xmlText.isBlank()) return emptyList()
        val doc = Jsoup.parse(xmlText, "", Parser.xmlParser())
        return doc.select("sitemapindex > sitemap").mapNotNull { node ->
            val loc = node.selectFirst("loc")?.text()?.trim().orEmpty()
            if (loc.isBlank()) return@mapNotNull null
            GuruSitemapEntry(
                loc = loc,
                lastmod = node.selectFirst("lastmod")?.text()?.trim().orEmpty()
            )
        }
    }

    // ==================== 内部解析辅助 ====================

    /** 严格限定在视频列表容器内提取 `.item`，丢弃广告卡、软 404 占位及 `.k4` 角标 */
    internal fun parseCardsFromContainer(
        container: Element,
        baseUrl: String,
        category: String = ""
    ): List<Video> {
        val items = container.select("> .item")
        return items.mapNotNull { item -> parseVideoCard(item, baseUrl, category) }
    }

    private fun parseVideoCard(item: Element, baseUrl: String, category: String): Video? {
        if (item.hasClass("ourdreamai-native")) return null
        if (item.selectFirst("div.thumb-404") != null) return null

        val videoLink = item.selectFirst("a[href*=\"/videos/\"]") ?: return null
        val href = videoLink.attr("href").trim()
        if (href.isBlank() || isBlockedAdUrl(href)) return null

        // 若含 iframe 且无有效同站视频链接已由上一步排除；额外确保 href 属于视频页
        val slug = extractVideoSlug(href) ?: return null
        val detailPath = normalizeEnglishPath(href, baseUrl)
        val sourcePageUrl = SiteUrls.resolve(baseUrl, detailPath)

        val rawTitle = item.selectFirst(".item-info a.thumb_title")?.text()?.trim().orEmpty()
            .ifBlank { item.selectFirst(".item-info > a[href*=\"/videos/\"]")?.text()?.trim().orEmpty() }
            .ifBlank { videoLink.attr("title").trim() }
            .ifBlank { item.selectFirst("img[alt]")?.attr("alt")?.trim().orEmpty() }
        val title = sanitizeVideoTitle(rawTitle)

        val coverUrl = extractCoverUrl(item.selectFirst(".thumb-img img") ?: item.selectFirst("img"), baseUrl)
        val previewUrl = extractUsableUrl(item.selectFirst(".thumb-img")?.attr("data-preview"), baseUrl)
        val durationText = cleanDurationText(textWithoutSvg(item.selectFirst(".duration")))
        val viewsText = textWithoutSvg(item.selectFirst(".views"))
        val viewsLong = parseViewsCount(viewsText)

        // 保留创作者胶囊供列表/后续 TPDB 预热使用
        val modelChips = item.select(".models a.models__item[href]").mapNotNull { modelLink ->
            val modelHref = modelLink.attr("href").trim()
            if (modelHref.isBlank() || isBlockedAdUrl(modelHref)) return@mapNotNull null
            val modelName = modelLink.text().trim()
            if (modelName.isBlank()) return@mapNotNull null
            InfoChip(
                text = modelName,
                path = normalizeEnglishPath(modelHref, baseUrl)
            )
        }
        val infoRows = if (modelChips.isNotEmpty()) {
            listOf(VideoInfoRow(label = "演员", value = modelChips.joinToString(", ") { it.text }, chips = modelChips))
        } else {
            emptyList()
        }

        // 原站 `.k4` 实测为真实 1080p 档位（伪 4K），统一标注为 1080p 避免误导
        val qualityBadge = if (item.selectFirst(".k4") != null) "1080p" else ""

        return Video(
            id = slug,
            title = title,
            category = category,
            coverUrl = coverUrl,
            sourcePageUrl = sourcePageUrl,
            previewUrl = previewUrl,
            detailPath = detailPath,
            durationText = durationText,
            views = viewsLong,
            viewsText = viewsText,
            infoRows = infoRows,
            siteId = GURU_SITE_ID,
            englishTitle = title,
            qualityBadge = qualityBadge
        )
    }

    private fun parseDetailInfoRows(
        doc: Document,
        baseUrl: String,
        uploadDate: String
    ): List<VideoInfoRow> {
        val rows = mutableListOf<VideoInfoRow>()
        val hasUploadDate = uploadDate.isNotBlank()
        if (hasUploadDate) {
            rows += VideoInfoRow(label = "日期", value = uploadDate)
        }

        doc.select(".video-info .video-info__row").forEach { row ->
            val rowText = row.text().trim()
            val colonIdx = rowText.indexOf(':')
            if (colonIdx <= 0) return@forEach
            val rawLabel = rowText.substring(0, colonIdx).trim()
            if (rawLabel.equals("Posted date", ignoreCase = true)) {
                // JSON-LD uploadDate 与网页 Posted date 为同一发布时间，优先保留精确日期避免重复
                if (!hasUploadDate) {
                    val value = row.selectFirst("span")?.text()?.trim()
                        ?.ifBlank { rowText.substring(colonIdx + 1).trim() }
                        .orEmpty()
                    if (value.isNotBlank()) rows += VideoInfoRow(label = "日期", value = value)
                }
                return@forEach
            }

            val chips = row.select("a[href]").mapNotNull { link ->
                if (link.hasClass("js-show-tags")) return@mapNotNull null
                val href = link.attr("href").trim()
                if (href.isBlank() || href == "#" || isBlockedAdUrl(href)) return@mapNotNull null
                val text = link.text().trim()
                if (text.isBlank() || text == "+") return@mapNotNull null
                InfoChip(
                    text = text,
                    path = normalizeEnglishPath(href, baseUrl)
                )
            }
            if (chips.isNotEmpty()) {
                rows += VideoInfoRow(
                    label = localizeDetailRowLabel(rawLabel),
                    value = chips.joinToString(", ") { it.text },
                    chips = chips
                )
            }
        }
        return rows
    }

    internal fun localizeDetailRowLabel(rawLabel: String): String =
        normalizeDetailInfoRowLabel(rawLabel)

    internal fun localizeGuruOptionLabel(rawLabel: String): String =
        when (rawLabel.trim().lowercase(Locale.ROOT)) {
            "date of update", "latest", "latest updates", "most recent", "newest", "recent" -> "最新"
            "most viewed", "most popular", "popular", "views" -> "热门"
            "top rated", "rating" -> "高分"
            "longest", "duration" -> "最长"
            "title a-z", "alphabetically a-z", "a-z" -> "名称 A-Z"
            "title z-a", "alphabetically z-a", "z-a" -> "名称 Z-A"
            "title", "alphabetically" -> "名称"
            "total videos", "many videos", "videos", "most videos" -> "视频数"
            "female" -> "女性"
            "male" -> "男性"
            "all" -> "全部"
            else -> rawLabel.trim()
        }

    private fun parseCardHeaderProfile(doc: Document, baseUrl: String): ActressProfile? {
        val card = doc.selectFirst("div.card") ?: return null
        val name = card.selectFirst(".headline h2")?.text()?.trim()
            ?.ifBlank { card.selectFirst("h1, h2")?.text()?.trim().orEmpty() }
            .orEmpty()
        if (name.isBlank()) return null

        val avatarUrl = extractAvatarUrl(card.selectFirst(".card__avatar"), baseUrl)
        val country = card.selectFirst(".card__country a[title]")?.attr("title")?.trim().orEmpty()
        var videos = ""
        var views = ""
        card.select(".statistics .statistics__item").forEach { item ->
            val raw = item.text().trim().lowercase(Locale.ROOT)
            val count = item.selectFirst("span")?.text()?.trim().orEmpty()
                .ifBlank { statsCountRegex.find(raw)?.groupValues?.getOrNull(1).orEmpty() }
            when {
                raw.contains("video") -> videos = count
                raw.contains("view") -> views = count
            }
        }
        return ActressProfile(
            name = name,
            avatarUrl = avatarUrl,
            meta = country,
            videos = videos,
            views = views,
            siteId = GURU_SITE_ID
        )
    }

    /** 列表页支持的排序路径段（保留 `/sites/`、`/networks/`、`/models/` 与模型分类子路径） */
    val ALLOWED_VIDEO_LIST_SORTS: Set<String> = setOf(
        "most-popular",
        "top-rated"
    )

    /** 剥离列表页路径末尾的页码段与排序段，保留基础实体或 `model/category` 作用域路径 */
    internal fun stripListSortAndPage(rawPath: String): String {
        var clean = rawPath.substringBefore('?').trim()
        if (clean.isBlank()) return "/"
        if (!clean.startsWith("/")) clean = "/$clean"
        if (!clean.endsWith("/")) clean = "$clean/"
        clean = clean.replace(Regex("""/\d+/$"""), "/")
        for (sortSeg in ALLOWED_VIDEO_LIST_SORTS) {
            val suffix = "/$sortSeg/"
            if (clean.endsWith(suffix, ignoreCase = true)) {
                clean = clean.substring(0, clean.length - suffix.length + 1)
                break
            }
        }
        return clean.ifBlank { "/" }
    }

    /** 从排序选项路径中提取受支持的排序段（`most-popular` / `top-rated`），默认/最新返回空串 */
    internal fun extractVideoListSortSegment(rawSortRoute: String): String {
        val clean = rawSortRoute.substringBefore('?').trim().trimEnd('/')
        if (clean.isBlank()) return ""
        val lastSeg = clean.substringAfterLast('/').lowercase(Locale.ROOT)
        return lastSeg.takeIf { it in ALLOWED_VIDEO_LIST_SORTS }.orEmpty()
    }

    /**
     * 解析 `.tags-related.seo__tags` 单选切换栏：
     * - 片商页（`/sites/{slug}/`）与网络页（`/networks/{slug}/`）：姊妹片商与整个网络（`key = "network_site"`，保留独立命名空间）；
     * - 创作者页（`/models/{slug}/` 与 `/models/{slug}/{cat}/`）：类别单选（`key = "category"`，其中 `4K` 实测为伪 4K，统一展示为 `1080p`）。
     */
    internal fun parseTagsRelatedFilter(
        doc: Document,
        normalizedPath: String,
        baseUrl: String
    ): FilterGroup? {
        val cleanPath = normalizedPath.substringBefore('?')
        val isModelPage = cleanPath.startsWith("/models/")
        val isStudioOrNetworkPage = cleanPath.startsWith("/sites/") || cleanPath.startsWith("/networks/")
        if (!isModelPage && !isStudioOrNetworkPage) return null

        val container = doc.selectFirst(".tags-related.seo__tags")
            ?: doc.selectFirst(".tags-related")
            ?: return null

        val options = mutableListOf<FilterOption>()
        val seenPaths = HashSet<String>()
        var activePath: String? = null

        container.select("a[href]").forEach { link ->
            val href = link.attr("href").trim()
            if (href.isBlank() || isBlockedAdUrl(href)) return@forEach
            val path = normalizeEnglishPath(href, baseUrl)
            val optionCleanPath = path.substringBefore('?')
            if (isBrokenRoutePath(path)) return@forEach
            val validNamespace = if (isModelPage) {
                optionCleanPath.startsWith("/models/")
            } else {
                optionCleanPath.startsWith("/sites/") || optionCleanPath.startsWith("/networks/")
            }
            if (!validNamespace) return@forEach

            if (link.hasClass("all_network")) {
                activePath = optionCleanPath
            }
            if (!seenPaths.add(optionCleanPath)) return@forEach

            val rawLabel = link.text().trim().ifBlank { link.attr("title").trim() }
            if (rawLabel.isBlank()) return@forEach
            val displayLabel = localizeScopeOptionLabel(rawLabel, optionCleanPath, isModelPage)
            options += FilterOption(value = optionCleanPath, label = displayLabel)
        }

        if (options.size < 2) return null

        // 确保「全部」位于首位，保证 Reset 始终回到整个网络或该创作者全部作品
        val allIndex = options.indexOfFirst { it.label == "全部" }
        val orderedOptions = if (allIndex > 0) {
            listOf(options[allIndex]) + options.filterIndexed { idx, _ -> idx != allIndex }
        } else {
            options
        }

        val fallbackPath = stripListSortAndPage(cleanPath)
        val selectedValue = activePath?.takeIf { ap -> orderedOptions.any { it.value == ap } }
            ?: orderedOptions.firstOrNull { it.value == fallbackPath }?.value
            ?: orderedOptions.first().value

        return FilterGroup(
            key = if (isModelPage) "category" else "network_site",
            label = if (isModelPage) "类别" else "片商",
            options = orderedOptions,
            selectedValue = selectedValue
        )
    }

    private fun localizeScopeOptionLabel(
        rawLabel: String,
        optionPath: String,
        isModelPage: Boolean
    ): String {
        val trimmed = rawLabel.trim()
        return if (isModelPage) {
            when {
                trimmed.equals("All Videos", ignoreCase = true) -> "全部"
                trimmed.equals("4K", ignoreCase = true) ||
                    optionPath.trimEnd('/').endsWith("/4k", ignoreCase = true) -> "1080p"
                else -> trimmed
            }
        } else {
            when {
                trimmed.equals("All Network Videos", ignoreCase = true) -> "全部"
                else -> trimmed
            }
        }
    }

    private fun parseVideoListSortFilters(
        doc: Document,
        normalizedPath: String,
        baseUrl: String
    ): List<FilterGroup> {
        val sortList = doc.selectFirst("#list_videos_common_videos_list_sort_list")
            ?: doc.selectFirst("#custom_list_videos_videos_list_search_result_sort_list")
            ?: return emptyList()

        val options = mutableListOf<FilterOption>()
        sortList.select("a[href]").forEach { a ->
            val href = a.attr("href").trim()
            if (href.isBlank() || isBlockedAdUrl(href)) return@forEach
            val path = normalizeEnglishPath(href, baseUrl)
            if (isBrokenRoutePath(path)) return@forEach
            val label = localizeGuruOptionLabel(a.text().trim())
            if (label.isBlank()) return@forEach
            options += FilterOption(value = path, label = label)
        }
        if (options.isEmpty()) return emptyList()

        val currentLabel = localizeGuruOptionLabel(doc.selectFirst(".sort-btn .label")?.text()?.trim().orEmpty())
        val selected = options.firstOrNull { it.value == normalizedPath }?.value ?: ""
        val withDefault = if (selected.isEmpty() && currentLabel.isNotBlank()) {
            listOf(FilterOption(value = "", label = currentLabel)) + options
        } else {
            options
        }
        return listOf(
            FilterGroup(
                key = "sort",
                label = "排序",
                options = withDefault.distinctBy { it.value },
                selectedValue = selected
            )
        )
    }

    private fun buildModelFilterGroups(
        parsed: GuruModelIndexFilters,
        requestPath: String
    ): List<FilterGroup> = buildList {
        val abs = SiteUrls.resolve(DEFAULT_BASE_URL, requestPath)
        if (parsed.genders.isNotEmpty()) {
            val selected = SiteUrls.queryParameter(abs, "gender_id").orEmpty()
            add(
                FilterGroup(
                    key = "gender_id",
                    label = "性别",
                    options = parsed.genders.map { FilterOption(it.value, localizeGuruOptionLabel(it.label)) },
                    selectedValue = selected
                )
            )
        }
        if (parsed.sorts.isNotEmpty()) {
            val clean = requestPath.substringBefore('?').removePrefix("/models/").substringBefore('/')
            val selected = clean.takeIf { it in ALLOWED_MODEL_SORTS }.orEmpty()
            add(
                FilterGroup(
                    key = "sort",
                    label = "排序",
                    options = buildList {
                        // 原站下拉在选中 total-videos / title 时会从 ul 中移除该项，固定补齐全部有效排序保证选中标签一致
                        add(FilterOption("", localizeGuruOptionLabel("Most Viewed")))
                        add(FilterOption("title", localizeGuruOptionLabel("Alphabetically")))
                        add(FilterOption("total-videos", localizeGuruOptionLabel("Total Videos")))
                        parsed.sorts.forEach { opt ->
                            if (none { it.value == opt.value }) {
                                add(FilterOption(opt.value, localizeGuruOptionLabel(opt.label)))
                            }
                        }
                    },
                    selectedValue = selected
                )
            )
        }
        if (parsed.sections.isNotEmpty()) {
            val selected = SiteUrls.queryParameter(abs, "section").orEmpty().uppercase(Locale.ROOT)
            add(
                FilterGroup(
                    key = "section",
                    label = "字母",
                    options = listOf(FilterOption("", localizeGuruOptionLabel("All"))) +
                        parsed.sections.map { FilterOption(it.value, localizeGuruOptionLabel(it.label)) },
                    selectedValue = selected
                )
            )
        }
        if (parsed.countries.isNotEmpty()) {
            val selected = SiteUrls.queryParameter(abs, "country_id").orEmpty()
            add(
                FilterGroup(
                    key = "country_id",
                    label = "国家",
                    options = listOf(FilterOption("", localizeGuruOptionLabel("All"))) +
                        parsed.countries.map { FilterOption(it.value, localizeGuruOptionLabel(it.label)) },
                    selectedValue = selected,
                    columns = 2
                )
            )
        }
    }

    /**
     * 解析分页器：
     * - **当前页只读 `a.current`**（线上 `div.pagination[current]` 在第 2/3 页仍恒为 `"1"`）
     * - 总页数取 `li.last a` 文本或尾页路径数字与 `li.page a` 数字最大值
     */
    internal fun parsePagination(doc: Document, requestPath: String = ""): Pagination? {
        val pager = doc.selectFirst("div.pagination") ?: return null
        val currentPage = pager.selectFirst("a.current")?.text()?.trim()?.toIntOrNull()
            ?.takeIf { it >= 1 }
            ?: 1

        val candidateTotals = mutableListOf<Int>()
        candidateTotals += currentPage

        pager.select("li.last a").forEach { a ->
            extractPageNumber(a)?.let { candidateTotals += it }
        }
        pager.select("li.page a, li.jump a").forEach { a ->
            val textNum = a.text().trim().takeIf { integerTextRegex.matches(it) }?.toIntOrNull()
            if (textNum != null && textNum >= 1) {
                candidateTotals += textNum
            } else {
                extractPageNumberFromHref(a.attr("href"))?.let { candidateTotals += it }
            }
        }
        pager.selectFirst("a.next")?.let { next ->
            if (candidateTotals.maxOrNull() == currentPage) {
                candidateTotals += (currentPage + 1)
            }
            extractPageNumberFromHref(next.attr("href"))?.let { candidateTotals += it }
        }

        val totalPages = candidateTotals.maxOrNull() ?: return null
        if (totalPages <= 1 && requestPath.isBlank()) return null
        return Pagination(currentPage = currentPage, totalPages = totalPages.coerceAtLeast(currentPage))
    }

    private fun extractPageNumber(anchor: Element): Int? {
        val text = anchor.text().trim()
        if (integerTextRegex.matches(text)) {
            return text.toIntOrNull()?.takeIf { it >= 1 }
        }
        return extractPageNumberFromHref(anchor.attr("href"))
    }

    private fun extractPageNumberFromHref(href: String): Int? {
        val path = href.substringBefore('?').substringBefore('#')
        return trailingPageRegex.find(path)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it >= 1 }
    }

    /** 封面懒加载回退：`src`(非 `data:`) → `data-src` → `data-original` */
    internal fun extractCoverUrl(img: Element?, baseUrl: String): String {
        if (img == null) return ""
        return extractUsableUrl(img.attr("src"), baseUrl)
            .ifBlank { extractUsableUrl(img.attr("data-src"), baseUrl) }
            .ifBlank { extractUsableUrl(img.attr("data-original"), baseUrl) }
    }

    /**
     * 创作者头像直接读 DOM（`.png` 与 `.jpg` 并存，禁止模板拼接）：
     * - 若存在 `.no-thumb` 返回空串
     * - 排除国旗容器 (`span.country` / `.card__country`) 下的 `<img>`
     * - 回退顺序：`src`(非 `data:`) → `data-original` → `data-src`
     */
    internal fun extractAvatarUrl(container: Element?, baseUrl: String): String {
        if (container == null) return ""
        if (container.selectFirst(".no-thumb") != null) return ""
        val avatarImg = container.select("img").firstOrNull { img ->
            val parentClasses = img.parents().joinToString(" ") { it.className() }
            !parentClasses.contains("country")
        } ?: return ""
        return extractUsableUrl(avatarImg.attr("src"), baseUrl)
            .ifBlank { extractUsableUrl(avatarImg.attr("data-original"), baseUrl) }
            .ifBlank { extractUsableUrl(avatarImg.attr("data-src"), baseUrl) }
    }

    private fun extractUsableUrl(raw: String?, baseUrl: String): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("data:", ignoreCase = true)) return ""
        val resolved = SiteUrls.resolve(baseUrl, trimmed)
        if (isBlockedAdUrl(resolved)) return ""
        return resolved
    }

    private val rawHtmlTagRegex = Regex("""</?[a-zA-Z][a-zA-Z0-9]*[^>]*>""")

    /** 清理原站标题中偶发泄漏的伪/残缺 HTML 标签（如 `</v> - Replaced with <v>`） */
    internal fun sanitizeVideoTitle(raw: String): String =
        if ('<' !in raw) raw.trim()
        else raw.replace(rawHtmlTagRegex, " ").replace(whitespaceRegex, " ").trim()

    fun cleanDurationText(raw: String): String =
        raw.replace(whitespaceRegex, " ")
            .trim()
            .replaceFirst(fullVideoPrefixRegex, "")
            .trim()

    /** 兼容纯整数（`262`、`1,234`）与缩写（`20K`、`7.5K`、`2.6M`、`1.2B`） */
    fun parseViewsCount(raw: String): Long {
        val match = viewsRegex.find(raw.trim()) ?: return 0L
        val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return 0L
        val suffix = match.groupValues[2].uppercase(Locale.ROOT)
        val multiplier = when (suffix) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        return (number * multiplier).toLong().coerceAtLeast(0L)
    }

    fun extractVideoSlug(href: String): String? =
        videoSlugRegex.find(href)?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    private fun extractNumericVideoId(vararg candidates: String): String {
        for (candidate in candidates) {
            if (candidate.isBlank()) continue
            numericIdFromPathRegex.find(candidate)?.groupValues?.getOrNull(1)?.let { return it }
            numericIdFromImgRegex.find(candidate)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return ""
    }

    private fun textWithoutSvg(element: Element?): String {
        if (element == null) return ""
        val copy = element.clone()
        copy.select("svg").remove()
        return copy.text().trim().replace(whitespaceRegex, " ")
    }

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    private fun encodeQuery(raw: String): String =
        URLEncoder.encode(raw, "UTF-8")
}
