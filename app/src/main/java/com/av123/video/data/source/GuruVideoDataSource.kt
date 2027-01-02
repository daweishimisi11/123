package com.av123.video.data.source

import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpClient
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.repository.PlaybackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Guru (`https://www.guru.porn/`) 只读数据源实现：
 * - 固定原站英文路由（不走 `/zh/`）
 * - 走 [HttpClient.execute] 保留状态码与全部 `Set-Cookie`（精确区分 404 分级、`403 'Wrong IP'` 与 `kt_acctoken`）
 * - `resolveDirectPlayback()` 每次现拉详情页取最新 `kt_acctoken` 与 `/get_file/...` 源，不使用 `/embed/` 兜底，也不拆解重写 302 `Location`
 * - 预留完整扩展查询方法（`/tags/`、`/models/`、`/sites/`、`/search_suggestion.php`、`/get_related_videos.php`），供 Batch 4 直接挂接 UI
 */
class GuruVideoDataSource(
    private val configProvider: () -> JsoupSiteConfig,
    private val httpExecute: suspend (url: String, headers: Map<String, String>) -> HttpResponse = { url, headers ->
        HttpClient.execute(url, headers, timeoutMs = configProvider().timeoutMs)
    }
) : VideoDataSource {

    constructor(config: JsoupSiteConfig) : this(configProvider = { config })

    private val config: JsoupSiteConfig
        get() = configProvider()

    override val siteId: String
        get() = config.id.ifBlank { GURU_SITE_ID }

    override val configVersion: String
        get() = "${siteId}@${config.version}"

    override suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int): PlaybackSource? =
        withContext(Dispatchers.IO) {
            val baseUrl = config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL }
            val detailPath = video.detailPath.ifBlank {
                video.id.takeIf { it.isNotBlank() }?.let { "/videos/$it/" }.orEmpty()
            }
            val detailUrl = video.sourcePageUrl.ifBlank {
                if (detailPath.isNotBlank()) SiteUrls.resolve(baseUrl, GuruParsers.normalizeEnglishPath(detailPath, baseUrl)) else ""
            }
            if (detailUrl.isBlank()) return@withContext null

            val response = httpExecute(detailUrl, buildPageHeaders(baseUrl))
            if (GuruParsers.isWrongIpResponse(response.code, response.body)) {
                throw GuruWrongIpException(url = detailUrl)
            }
            if (response.code !in 200..399) return@withContext null

            val parsed = GuruParsers.parseVideoDetail(
                html = response.body,
                baseUrl = baseUrl,
                reference = video,
                httpCode = response.code
            )
            if (parsed.notFoundKind != GuruNotFoundKind.NONE || parsed.qualitySources.isEmpty()) {
                return@withContext null
            }

            val selectedSource = pickQualitySource(
                sources = parsed.qualitySources,
                requestedEpisodeName = video.episodes.getOrNull(episodeIndex)?.name.orEmpty(),
                episodeIndex = episodeIndex
            ) ?: return@withContext null

            val playbackHeaders = buildPlaybackHeaders(
                baseUrl = baseUrl,
                setCookies = response.setCookies
            )
            PlaybackSource(url = selectedSource.url, headers = playbackHeaders)
        }

    override suspend fun fetchHomeFeed(): HomeFeed = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL }
        val response = httpExecute(SiteUrls.resolve(baseUrl, "/"), buildPageHeaders(baseUrl))
        if (response.code !in 200..399) {
            return@withContext HomeFeed(
                categories = emptyList(),
                featured = emptyList(),
                hot = emptyList(),
                latest = emptyList(),
                byCategory = emptyMap(),
                siteId = siteId
            )
        }
        GuruParsers.parseHomeFeed(response.body, baseUrl)
    }

    override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
        withContext(Dispatchers.IO) {
            val clean = category.trim()
            val safePage = page.coerceAtLeast(1)
            val basePath = when (clean.lowercase(Locale.ROOT)) {
                "", "all", "全部", "latest", "最新" -> "/latest-updates/"
                "popular", "full porn", "热门", "most popular" -> "/most-popular/"
                "top rated", "top-rated", "高分" -> "/top-rated/"
                else -> {
                    val slug = clean.lowercase(Locale.ROOT)
                        .replace(Regex("""[^a-z0-9]+"""), "-")
                        .trim('-')
                    if (slug.isBlank()) "/latest-updates/" else "/categories/$slug/"
                }
            }
            val pagedPath = appendPageSegment(basePath, safePage)
            fetchByPath(path = pagedPath, label = clean, page = safePage)
        }

    override suspend fun fetchByPath(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL }
        val normalized = GuruParsers.normalizeEnglishPath(path, baseUrl)
        if (GuruParsers.isBrokenRoutePath(normalized)) {
            return@withContext CategoryPage(videos = emptyList(), pagination = null, siteId = siteId)
        }
        val cleanPath = normalized.substringBefore('?')
        val safePage = page.coerceAtLeast(1)
        val mergedPath = when {
            cleanPath == "/categories/" -> "/categories/"
            cleanPath == "/tags/" -> "/tags/"
            cleanPath.startsWith("/models/") && isModelsIndexPath(cleanPath) -> {
                GuruParsers.buildModelsPath(
                    page = safePage,
                    countryId = params["country_id"] ?: SiteUrls.queryParameter(SiteUrls.resolve(baseUrl, normalized), "country_id").orEmpty(),
                    genderId = params["gender_id"] ?: SiteUrls.queryParameter(SiteUrls.resolve(baseUrl, normalized), "gender_id").orEmpty(),
                    section = params["section"] ?: SiteUrls.queryParameter(SiteUrls.resolve(baseUrl, normalized), "section").orEmpty(),
                    sort = params["sort"].orEmpty().ifBlank { extractModelSort(cleanPath) }
                )
            }
            cleanPath.startsWith("/sites/") && isSitesIndexPath(cleanPath) -> {
                GuruParsers.buildSitesPath(
                    page = safePage,
                    sort = params["sort"].orEmpty().ifBlank { extractSiteSort(cleanPath) }
                )
            }
            else -> {
                val scopePath = resolveScopePath(params, baseUrl)
                val sortRoute = (params["sort"] ?: params["sort_path"]).orEmpty().trim()
                if (scopePath != null) {
                    val baseScope = GuruParsers.stripListSortAndPage(scopePath)
                    val sortSeg = GuruParsers.extractVideoListSortSegment(sortRoute)
                    val withSort = if (sortSeg.isNotEmpty()) "$baseScope$sortSeg/" else baseScope
                    val paged = appendPageSegment(withSort, safePage)
                    val query = normalized.substringAfter('?', "")
                    if (query.isBlank()) paged else "$paged?$query"
                } else {
                    val effectiveNormalized = if (sortRoute.startsWith("/")) {
                        GuruParsers.normalizeEnglishPath(sortRoute, baseUrl)
                    } else {
                        normalized
                    }
                    val effectiveCleanPath = effectiveNormalized.substringBefore('?')
                    val targetBase = if (effectiveCleanPath.endsWith("/")) {
                        appendPageSegment(effectiveCleanPath, safePage)
                    } else {
                        effectiveCleanPath
                    }
                    val query = effectiveNormalized.substringAfter('?', "")
                    if (query.isBlank()) targetBase else "$targetBase?$query"
                }
            }
        }
        if (GuruParsers.isBrokenRoutePath(mergedPath)) {
            return@withContext CategoryPage(videos = emptyList(), pagination = null, siteId = siteId)
        }

        val url = SiteUrls.resolve(baseUrl, mergedPath)
        val response = httpExecute(url, buildPageHeaders(baseUrl))
        if (GuruParsers.detectNotFoundKind(response.code, response.body) != GuruNotFoundKind.NONE ||
            response.code !in 200..399
        ) {
            return@withContext CategoryPage(videos = emptyList(), pagination = null, siteId = siteId)
        }

        val responsePath = response.finalUrl.takeIf { it.isNotBlank() }
            ?.let { GuruParsers.normalizeEnglishPath(it, baseUrl) }
            ?: mergedPath

        return@withContext when {
            cleanPath == "/categories/" -> GuruParsers.parseCategoriesIndex(response.body, baseUrl)
            cleanPath == "/tags/" -> GuruParsers.parseTagsIndex(response.body, baseUrl)
            cleanPath.startsWith("/models/") && isModelsIndexPath(cleanPath) ->
                GuruParsers.parseModelsIndex(response.body, baseUrl, responsePath)
            cleanPath.startsWith("/sites/") && isSitesIndexPath(cleanPath) ->
                GuruParsers.parseSitesIndex(response.body, baseUrl, responsePath)
            else -> GuruParsers.parseVideoListPage(
                html = response.body,
                baseUrl = baseUrl,
                requestPath = responsePath,
                label = label,
                httpCode = response.code
            )
        }
    }

    override suspend fun fetchVideoDetail(reference: Video): VideoDetail = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL }
        val detailPath = reference.detailPath.ifBlank {
            reference.id.takeIf { it.isNotBlank() }?.let { "/videos/$it/" }.orEmpty()
        }
        val detailUrl = reference.sourcePageUrl.ifBlank {
            if (detailPath.isNotBlank()) SiteUrls.resolve(baseUrl, GuruParsers.normalizeEnglishPath(detailPath, baseUrl)) else ""
        }
        if (detailUrl.isBlank()) return@withContext VideoDetail(video = null)

        val response = httpExecute(detailUrl, buildPageHeaders(baseUrl))
        if (GuruParsers.isWrongIpResponse(response.code, response.body)) {
            throw GuruWrongIpException(url = detailUrl)
        }
        if (response.code !in 200..399) {
            return@withContext VideoDetail(video = null)
        }
        val parsed = GuruParsers.parseVideoDetail(
            html = response.body,
            baseUrl = baseUrl,
            reference = reference,
            httpCode = response.code
        )
        val relatedPagination = parsed.relatedLoadMeta?.let { meta ->
            RelatedPaginationMeta(
                remoteVideoId = meta.videoId,
                offset = meta.offset,
                count = meta.count
            )
        }
        VideoDetail(
            video = parsed.video,
            relatedStatic = parsed.relatedStatic,
            relatedPagination = relatedPagination
        )
    }

    override suspend fun search(keyword: String, page: Int): CategoryPage = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL }
        val path = GuruParsers.buildSearchPath(keyword = keyword, page = page)
        val url = SiteUrls.resolve(baseUrl, path)
        val response = httpExecute(url, buildPageHeaders(baseUrl))
        if (response.code !in 200..399) {
            return@withContext CategoryPage(videos = emptyList(), pagination = null, siteId = siteId)
        }
        GuruParsers.parseVideoListPage(
            html = response.body,
            baseUrl = baseUrl,
            requestPath = path,
            label = keyword.trim(),
            httpCode = response.code
        )
    }

    override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> {
        val baseUrl = baseUrlHint.ifBlank { config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL } }
        return GuruParsers.parseRelatedVideosFragment(html, baseUrl)
    }

    // ==================== 供 Batch 4 直接挂接的扩展接口 ====================

    suspend fun fetchCategoriesIndex(): CategoryPage =
        fetchByPath(path = "/categories/", label = "Categories", page = 1)

    suspend fun fetchTagsIndex(): CategoryPage =
        fetchByPath(path = "/tags/", label = "Tags", page = 1)

    suspend fun fetchModelsIndex(
        page: Int = 1,
        countryId: String = "",
        genderId: String = "",
        section: String = "",
        sort: String = ""
    ): CategoryPage = withContext(Dispatchers.IO) {
        val path = GuruParsers.buildModelsPath(page, countryId, genderId, section, sort)
        fetchByPath(path = path, label = "Models", page = page, params = mapOf(
            "country_id" to countryId,
            "gender_id" to genderId,
            "section" to section,
            "sort" to sort
        ).filterValues { it.isNotBlank() })
    }

    suspend fun fetchSitesIndex(page: Int = 1, sort: String = ""): CategoryPage =
        withContext(Dispatchers.IO) {
            val path = GuruParsers.buildSitesPath(page, sort)
            fetchByPath(path = path, label = "Sites", page = page, params = if (sort.isNotBlank()) mapOf("sort" to sort) else emptyMap())
        }

    override suspend fun fetchSearchSuggestions(query: String): List<SearchSuggestion> {
        val raw = fetchSearchSuggestionsRaw(query) ?: return emptyList()
        return raw.suggestions.map { item ->
            SearchSuggestion(
                value = item.value,
                group = item.content,
                count = item.quantity,
                path = item.path
            )
        }
    }

    override suspend fun fetchRelatedVideosBatch(
        remoteVideoId: String,
        offset: Int,
        count: Int,
        selfVideoId: String
    ): List<Video> = fetchRelatedVideos(
        videoId = remoteVideoId,
        offset = offset,
        count = count,
        selfVideoSlug = selfVideoId
    )

    suspend fun fetchSearchSuggestionsRaw(query: String): GuruSearchSuggestionsResponse? =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isEmpty()) return@withContext null
            val baseUrl = config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL }
            val url = GuruParsers.buildSearchSuggestionUrl(baseUrl, clean, GuruParsers.DEFAULT_LANGUAGE)
            val headers = buildPageHeaders(baseUrl) + mapOf("Accept" to "application/json")
            val response = httpExecute(url, headers)
            if (response.code !in 200..399) return@withContext null
            GuruParsers.parseSearchSuggestions(response.body)
        }

    suspend fun fetchRelatedVideos(
        videoId: String,
        offset: Int = GuruParsers.DEFAULT_RELATED_COUNT,
        count: Int = GuruParsers.DEFAULT_RELATED_COUNT,
        selfVideoSlug: String = ""
    ): List<Video> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return@withContext emptyList()
        val baseUrl = config.baseUrl.ifBlank { GuruParsers.DEFAULT_BASE_URL }
        val url = GuruParsers.buildRelatedVideosUrl(baseUrl, cleanId, count, offset)
        val response = httpExecute(url, buildPageHeaders(baseUrl))
        if (response.code !in 200..399 || response.body.isBlank()) return@withContext emptyList()
        GuruParsers.parseRelatedVideosFragment(response.body, baseUrl, selfVideoSlug)
    }

    private fun buildPageHeaders(baseUrl: String): Map<String, String> = buildMap {
        put("User-Agent", config.userAgent.ifBlank { HttpClient.defaultUserAgent })
        put("Accept-Language", "en-US,en;q=0.9")
        if (config.sendSiteReferer) {
            val origin = SiteUrls.origin(baseUrl)
            if (origin.isNotBlank()) {
                put("Referer", "$origin/")
            }
        }
    }

    private fun buildPlaybackHeaders(baseUrl: String, setCookies: List<String>): Map<String, String> = buildMap {
        put("User-Agent", config.userAgent.ifBlank { HttpClient.defaultUserAgent })
        if (config.sendSiteReferer) {
            val origin = SiteUrls.origin(baseUrl)
            if (origin.isNotBlank()) {
                put("Referer", "$origin/")
                put("Origin", origin)
            }
        }
        GuruParsers.extractKtAccTokenCookie(setCookies)?.let { token ->
            put("Cookie", "kt_acctoken=$token")
        }
    }

    private fun pickQualitySource(
        sources: List<GuruVideoQualitySource>,
        requestedEpisodeName: String,
        episodeIndex: Int
    ): GuruVideoQualitySource? {
        if (requestedEpisodeName.isNotBlank()) {
            sources.firstOrNull {
                it.displayLabel.equals(requestedEpisodeName, ignoreCase = true) ||
                    it.label.equals(requestedEpisodeName, ignoreCase = true)
            }?.let { return it }
        }
        if (episodeIndex > 0 && episodeIndex in sources.indices) {
            return sources[episodeIndex]
        }
        return GuruParsers.selectDefaultQuality(sources)
    }

    private fun appendPageSegment(cleanPath: String, page: Int): String {
        val base = if (cleanPath.endsWith("/")) cleanPath else "$cleanPath/"
        if (page <= 1) return base
        // 若末尾已含页码段（如 `/latest-updates/2/`），替换而不是重复追加
        val stripped = base.replace(Regex("""/\d+/$"""), "/")
        return "$stripped$page/"
    }

    private fun resolveScopePath(params: Map<String, String>, baseUrl: String): String? {
        val networkSite = params["network_site"]?.trim().orEmpty()
        if (networkSite.isNotBlank()) {
            val path = GuruParsers.normalizeEnglishPath(networkSite, baseUrl)
            val clean = path.substringBefore('?')
            if ((clean.startsWith("/sites/") || clean.startsWith("/networks/")) &&
                !GuruParsers.isBrokenRoutePath(path)
            ) {
                return clean
            }
        }
        val category = params["category"]?.trim().orEmpty()
        if (category.isNotBlank()) {
            val path = GuruParsers.normalizeEnglishPath(category, baseUrl)
            val clean = path.substringBefore('?')
            if (clean.startsWith("/models/") && !GuruParsers.isBrokenRoutePath(path)) {
                return clean
            }
        }
        return null
    }

    private fun isModelsIndexPath(cleanPath: String): Boolean {
        if (cleanPath == "/models/") return true
        val rest = cleanPath.removePrefix("/models/").trimEnd('/')
        if (rest.all { it.isDigit() }) return true
        val firstSeg = rest.substringBefore('/').lowercase(Locale.ROOT)
        return firstSeg in GuruParsers.ALLOWED_MODEL_SORTS
    }

    private fun extractModelSort(cleanPath: String): String {
        val seg = cleanPath.removePrefix("/models/").substringBefore('/').lowercase(Locale.ROOT)
        return seg.takeIf { it in GuruParsers.ALLOWED_MODEL_SORTS }.orEmpty()
    }

    private fun isSitesIndexPath(cleanPath: String): Boolean {
        if (cleanPath == "/sites/") return true
        val rest = cleanPath.removePrefix("/sites/").trimEnd('/')
        if (rest.all { it.isDigit() }) return true
        val firstSeg = rest.substringBefore('/').lowercase(Locale.ROOT)
        return firstSeg in GuruParsers.ALLOWED_SITE_SORTS
    }

    private fun extractSiteSort(cleanPath: String): String {
        val seg = cleanPath.removePrefix("/sites/").substringBefore('/').lowercase(Locale.ROOT)
        return seg.takeIf { it in GuruParsers.ALLOWED_SITE_SORTS }.orEmpty()
    }
}
