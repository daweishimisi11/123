package com.av123.video.data.source

import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.diagnostics.DiagnosticStage
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.HttpClient
import com.av123.video.data.net.HttpStringResult
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * LtxJav 数据源实现：
 * - 首页仅保留 `Jasna LTX Restored` 推荐区（并发抓 `/videos/list?category=ltx-restored&sort=newest&page=1`，HTML `/videos?category=ltx-restored` 与 `#restoredRow` 兜底）
 * - 分类/筛选列表走 JSON `/videos/list`（32 条/页）
 * - 搜索走 `/search/list?q=`（无服务端分页，强约束 `pagination = null`）
 * - 女优列表 `/idols/list`、个人页 `/idol/{slug}` + `/idol/media`（并发补全 `/ja/idol/{slug}` 日文原名）
 * - 播放地址通过 1 次轻量 `GET /embed/{slug}` 正则直出 `playlist.m3u8`
 */
class LtxJavVideoDataSource(
    private val configProvider: () -> JsoupSiteConfig,
    private val httpGet: suspend (url: String, headers: Map<String, String>) -> String = DEFAULT_HTTP_GET,
    private val httpGetWithFinalUrl: (suspend (url: String, headers: Map<String, String>) -> HttpStringResult)? = null
) : VideoDataSource {

    constructor(config: JsoupSiteConfig) : this(configProvider = { config })

    /** 未注入自定义 [httpGet] 时走生产网络并可获取重定向落地 URL；单测注入时回退 finalUrl = url */
    private val usesDefaultHttpGet: Boolean = httpGet === DEFAULT_HTTP_GET

    private suspend fun httpGetWithFinal(
        url: String,
        headers: Map<String, String>
    ): HttpStringResult {
        httpGetWithFinalUrl?.let { return it(url, headers) }
        if (usesDefaultHttpGet) return HttpClient.getStringWithFinalUrl(url, headers)
        return HttpStringResult(body = httpGet(url, headers), finalUrl = url)
    }

    private val config: JsoupSiteConfig
        get() = configProvider()

    override val siteId: String
        get() = config.id.ifBlank { LTXJAV_SITE_ID }

    override val configVersion: String
        get() = "${siteId}@${config.version}"

    private val categoryPathCache = ConcurrentHashMap<String, String>()
    private val cachedVideoFilters = AtomicReference<List<FilterGroup>?>(null)

    override suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int): PlaybackSource? =
        withContext(Dispatchers.IO) {
            val baseUrl = config.baseUrl
            val candidateEmbed = video.episodes.getOrNull(episodeIndex)?.url.orEmpty()
                .ifBlank { video.embedUrl }
                .ifBlank {
                    video.id.takeIf { it.isNotBlank() }?.let { SiteUrls.resolve(baseUrl, "/embed/$it") }.orEmpty()
                }
            if (candidateEmbed.isBlank()) return@withContext null

            val embedHeaders = buildEmbedRequestHeaders(baseUrl, video)
            val html = runCatchingCancellable {
                httpGet(candidateEmbed, embedHeaders)
            }.onFailure { throwable ->
                val error = AppError.from(throwable)
                DiagnosticLogStore.record(
                    stage = DiagnosticStage.PLAYBACK_DIRECT_RESOLVE,
                    summary = "直解嵌入页请求失败: ${error.detailMessage ?: throwable.message ?: error.kind.name}",
                    siteId = siteId,
                    videoId = video.id,
                    episodeIndex = episodeIndex,
                    requestUrl = error.requestUrl ?: candidateEmbed,
                    pageUrl = video.sourcePageUrl,
                    httpCode = error.httpCode,
                    errorCodeName = error.exceptionName.orEmpty(),
                    requestHeaders = embedHeaders,
                    responseSnippet = error.responseSnippet.orEmpty(),
                    stackTrace = error.stackTrace.orEmpty()
                )
            }.getOrNull() ?: return@withContext null

            val m3u8Url = LtxJavParsers.parseEmbedM3u8Url(html)
            if (m3u8Url == null) {
                DiagnosticLogStore.record(
                    stage = DiagnosticStage.PLAYBACK_DIRECT_RESOLVE,
                    summary = "嵌入页未解析到 m3u8 地址（将回退 WebView 抓流）",
                    siteId = siteId,
                    videoId = video.id,
                    episodeIndex = episodeIndex,
                    requestUrl = candidateEmbed,
                    pageUrl = video.sourcePageUrl,
                    requestHeaders = embedHeaders,
                    responseSnippet = html.trim().take(400)
                )
                return@withContext null
            }
            PlaybackSource(
                url = m3u8Url,
                headers = buildPlaybackHeaders(baseUrl = baseUrl, embedUrl = candidateEmbed)
            )
        }

    private fun buildEmbedRequestHeaders(baseUrl: String, video: Video): Map<String, String> = buildMap {
        if (config.sendSiteReferer) {
            val origin = SiteUrls.origin(baseUrl)
            val referer = video.sourcePageUrl.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: origin.takeIf { it.isNotBlank() }?.let { "$it/" }.orEmpty()
            if (referer.isNotBlank()) put("Referer", referer)
            if (origin.isNotBlank()) put("Origin", origin)
        }
        val ua = config.userAgent.ifBlank { HttpClient.DEFAULT_USER_AGENT }
        put("User-Agent", ua)
    }

    private fun buildPlaybackHeaders(baseUrl: String, embedUrl: String): Map<String, String> = buildMap {
        if (config.sendSiteReferer) {
            val origin = SiteUrls.origin(embedUrl).ifBlank { SiteUrls.origin(baseUrl) }
            val referer = embedUrl.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: origin.takeIf { it.isNotBlank() }?.let { "$it/" }.orEmpty()
            if (referer.isNotBlank()) put("Referer", referer)
            if (origin.isNotBlank()) put("Origin", origin)
        }
        val ua = config.userAgent.ifBlank { HttpClient.DEFAULT_USER_AGENT }
        put("User-Agent", ua)
    }

    override suspend fun fetchHomeFeed(): HomeFeed = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl
        val (html, restoredBody) = coroutineScope {
            val homeDeferred = async { httpGet(SiteUrls.resolve(baseUrl, "/"), emptyMap()) }
            val restoredDeferred = async {
                runCatchingCancellable {
                    httpGet(
                        SiteUrls.resolve(baseUrl, "/videos/list?category=ltx-restored&sort=newest&page=1"),
                        JSON_HEADERS
                    )
                }.getOrNull()
            }
            homeDeferred.await() to restoredDeferred.await()
        }
        val chipMap = LtxJavParsers.parseTopChipMap(html)
        if (chipMap.isNotEmpty()) {
            categoryPathCache.putAll(chipMap)
        }
        var restoredVideos = parseRestoredFeedResponse(restoredBody, baseUrl)
        if (restoredVideos.isEmpty()) {
            val fallbackHtml = runCatchingCancellable {
                httpGet(SiteUrls.resolve(baseUrl, "/videos?category=ltx-restored"), emptyMap())
            }.getOrNull()
            restoredVideos = parseRestoredFeedResponse(fallbackHtml, baseUrl)
        }
        LtxJavParsers.parseHomeFeed(
            html = html,
            baseUrl = baseUrl,
            restoredVideosOverride = restoredVideos
        )
    }

    private fun parseRestoredFeedResponse(body: String?, baseUrl: String): List<Video> {
        val trimmed = body?.trim().orEmpty()
        if (trimmed.isBlank()) return emptyList()
        return runCatchingCancellable {
            if (trimmed.startsWith("<")) {
                LtxJavParsers.parseVideosHtml(
                    html = trimmed,
                    baseUrl = baseUrl,
                    page = 1,
                    requestPathAndQuery = "/videos?category=ltx-restored"
                ).videos
            } else {
                LtxJavParsers.parseVideosListJson(
                    jsonText = trimmed,
                    baseUrl = baseUrl,
                    page = 1,
                    requestPathAndQuery = "/videos?category=ltx-restored"
                ).videos
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun fetchByCategory(category: String, page: Int): CategoryPage {
        val path = resolveCategoryPath(category)
        return fetchByPath(path = path, label = category, page = page, params = emptyMap())
    }

    override suspend fun fetchByPath(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage = fetchByPathInternal(path, label, page, params, includeJapaneseProfile = true)

    /** 仅抓创作者主页面（不并发抓 `/ja/idol/<slug>` 日文资料页）；其余路径等价 [fetchByPath] */
    override suspend fun fetchByPathMainOnly(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage = fetchByPathInternal(path, label, page, params, includeJapaneseProfile = false)

    private suspend fun fetchByPathInternal(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>,
        includeJapaneseProfile: Boolean
    ): CategoryPage = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl
        val relative = toRelativePathAndQuery(path)
        val pathOnly = relative.substringBefore('?').trimEnd('/').ifBlank { "/" }
        val safePage = page.coerceAtLeast(1)

        when {
            pathOnly == "/search" || pathOnly == "/search/list" -> {
                val merged = mergeParams(relative, params)
                val keyword = merged["q"].orEmpty().ifBlank { merged["keyword"].orEmpty() }
                search(keyword, safePage)
            }

            pathOnly == "/idols" || pathOnly == "/idols/list" -> {
                fetchIdolsList(baseUrl, relative, safePage, params)
            }

            isIdolDetailPath(pathOnly) -> {
                fetchIdolDetail(baseUrl, relative, safePage, params, includeJapaneseProfile)
            }

            else -> {
                fetchVideosList(baseUrl, relative, safePage, params)
            }
        }
    }

    override suspend fun fetchVideoDetail(reference: Video): VideoDetail = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl
        val slug = reference.id.trim().ifBlank {
            extractSlugFromVideoPath(reference.detailPath).orEmpty()
        }
        if (slug.isBlank()) return@withContext VideoDetail(video = null)
        val detailPath = reference.detailPath.trim()
            .takeIf { it.isNotBlank() }
            ?.let(::toRelativePathAndQuery)
            ?: "/video/$slug"
        val url = SiteUrls.resolve(baseUrl, detailPath)
        val pathOnly = detailPath.substringBefore('?')
        val jaUrl = if (!pathOnly.startsWith("/ja/", ignoreCase = true)) {
            SiteUrls.resolve(baseUrl, "/ja/video/$slug")
        } else {
            null
        }
        val (html, jaHtml) = if (jaUrl != null && !jaUrl.equals(url, ignoreCase = true)) {
            coroutineScope {
                val mainDeferred = async { httpGet(url, emptyMap()) }
                val jaDeferred = async { runCatchingCancellable { httpGet(jaUrl, emptyMap()) }.getOrNull() }
                mainDeferred.await() to jaDeferred.await()
            }
        } else {
            httpGet(url, emptyMap()) to null
        }
        val parsed = LtxJavParsers.parseVideoDetail(
            html = html,
            baseUrl = baseUrl,
            videoId = slug,
            requestPath = detailPath,
            jaHtml = jaHtml
        ) ?: return@withContext VideoDetail(video = null)
        val mergedVideo = if (parsed.coverUrl.isBlank() && reference.coverUrl.isNotBlank()) {
            parsed.copy(coverUrl = reference.coverUrl)
        } else {
            parsed
        }
        val related = LtxJavParsers.parseRelatedVideosFromDetailHtml(html, baseUrl)
        VideoDetail(video = mergedVideo, relatedStatic = related)
    }

    override suspend fun fetchVideoDetailMainOnly(reference: Video): VideoDetail = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl
        val slug = reference.id.trim().ifBlank {
            extractSlugFromVideoPath(reference.detailPath).orEmpty()
        }
        if (slug.isBlank()) return@withContext VideoDetail(video = null)
        val detailPath = reference.detailPath.trim()
            .takeIf { it.isNotBlank() }
            ?.let(::toRelativePathAndQuery)
            ?: "/video/$slug"
        val url = SiteUrls.resolve(baseUrl, detailPath)
        val html = httpGet(url, emptyMap())
        val parsed = LtxJavParsers.parseVideoDetail(
            html = html,
            baseUrl = baseUrl,
            videoId = slug,
            requestPath = detailPath,
            jaHtml = null
        ) ?: return@withContext VideoDetail(video = null)
        val mergedVideo = if (parsed.coverUrl.isBlank() && reference.coverUrl.isNotBlank()) {
            parsed.copy(coverUrl = reference.coverUrl)
        } else {
            parsed
        }
        val related = LtxJavParsers.parseRelatedVideosFromDetailHtml(html, baseUrl)
        VideoDetail(video = mergedVideo, relatedStatic = related)
    }

    override suspend fun fetchVideoDetailLocale(reference: Video, locale: String): VideoDetail? =
        withContext(Dispatchers.IO) {
            val baseUrl = config.baseUrl
            val slug = reference.id.trim().ifBlank {
                extractSlugFromVideoPath(reference.detailPath).orEmpty()
            }
            if (slug.isBlank()) return@withContext null
            val targetPath = when (locale.trim().lowercase()) {
                "ja" -> "/ja/video/$slug"
                "en" -> "/video/$slug"
                else -> return@withContext null
            }
            val targetUrl = SiteUrls.resolve(baseUrl, targetPath)
            val html = runCatchingCancellable { httpGet(targetUrl, emptyMap()) }.getOrNull()
                ?: return@withContext null
            val parsed = LtxJavParsers.parseVideoDetail(
                html = html,
                baseUrl = baseUrl,
                videoId = slug,
                requestPath = targetPath,
                jaHtml = if (locale.equals("ja", ignoreCase = true)) html else null
            ) ?: return@withContext null
            VideoDetail(video = parsed)
        }

    override suspend fun search(keyword: String, page: Int): CategoryPage = withContext(Dispatchers.IO) {
        val trimmed = keyword.trim()
        if (trimmed.isBlank()) {
            return@withContext CategoryPage(
                videos = emptyList(),
                pagination = null,
                totalCount = 0,
                totalCountText = "0 个视频",
                siteId = siteId
            )
        }
        val baseUrl = config.baseUrl
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = SiteUrls.resolve(baseUrl, "/search/list?q=$encoded")
        val body = httpGet(url, JSON_HEADERS)
        if (body.trimStart().startsWith("<")) {
            LtxJavParsers.parseSearchHtml(body, baseUrl)
        } else {
            LtxJavParsers.parseSearchListJson(body, baseUrl)
        }
    }

    /** 供跨站女优引擎按日文原名/英文名查询 `/search/list` 命中的女优 */
    suspend fun searchIdols(keyword: String): List<IndexEntry> = withContext(Dispatchers.IO) {
        val trimmed = keyword.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val baseUrl = config.baseUrl
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = SiteUrls.resolve(baseUrl, "/search/list?q=$encoded")
        val body = httpGet(url, JSON_HEADERS)
        if (body.trimStart().startsWith("<")) return@withContext emptyList()
        LtxJavParsers.parseSearchIdolsJson(body, baseUrl)
    }

    override suspend fun parseRelatedFromRenderedHtml(
        html: String,
        baseUrlHint: String
    ): List<Video> = withContext(Dispatchers.Default) {
        val base = baseUrlHint.ifBlank { config.baseUrl }
        LtxJavParsers.parseRelatedVideosFromDetailHtml(html, base)
    }

    private suspend fun fetchVideosList(
        baseUrl: String,
        relative: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage = coroutineScope {
        val mergedParams = mergeParams(relative, params)
            .filterKeys { it != "duration" && it != "ethnicity" }
            .toMutableMap()
        mergedParams["page"] = page.toString()

        val query = buildQueryString(mergedParams)
        val jsonPath = if (query.isBlank()) "/videos/list" else "/videos/list?$query"
        val jsonDeferred = async { httpGet(SiteUrls.resolve(baseUrl, jsonPath), JSON_HEADERS) }
        val filtersDeferred = if (cachedVideoFilters.get() == null) {
            async {
                runCatchingCancellable {
                    val ssrHtml = httpGet(SiteUrls.resolve(baseUrl, "/videos"), emptyMap())
                    val extracted = LtxJavParsers.extractVideoFiltersFromHtml(ssrHtml, "")
                    if (extracted.isNotEmpty()) {
                        cachedVideoFilters.compareAndSet(null, extracted)
                    }
                }
            }
        } else {
            null
        }

        val body = jsonDeferred.await()
        filtersDeferred?.await()

        val baseFilters = cachedVideoFilters.get() ?: LtxJavParsers.defaultVideoFilters()
        val requestPathAndQuery = if (query.isBlank()) "/videos" else "/videos?$query"
        if (body.trimStart().startsWith("<")) {
            LtxJavParsers.parseVideosHtml(body, baseUrl, page, requestPathAndQuery)
        } else {
            LtxJavParsers.parseVideosListJson(
                jsonText = body,
                baseUrl = baseUrl,
                page = page,
                requestPathAndQuery = requestPathAndQuery,
                baseFilters = baseFilters
            )
        }
    }

    private suspend fun fetchIdolsList(
        baseUrl: String,
        relative: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage {
        val mergedParams = mergeParams(relative, params).toMutableMap()
        if (mergedParams["sort"].isNullOrBlank()) {
            mergedParams["sort"] = "trending"
        }
        mergedParams["page"] = page.toString()
        val query = buildQueryString(mergedParams)
        val jsonPath = "/idols/list?$query"
        val requestPathAndQuery = "/idols?$query"
        val body = httpGet(SiteUrls.resolve(baseUrl, jsonPath), JSON_HEADERS)
        return if (body.trimStart().startsWith("<")) {
            LtxJavParsers.parseIdolsHtml(body, baseUrl, page, requestPathAndQuery)
        } else {
            LtxJavParsers.parseIdolsListJson(body, baseUrl, page, requestPathAndQuery)
        }
    }

    private suspend fun fetchIdolDetail(
        baseUrl: String,
        relative: String,
        page: Int,
        params: Map<String, String>,
        includeJapaneseProfile: Boolean = true
    ): CategoryPage = coroutineScope {
        val pathOnly = relative.substringBefore('?')
        val slug = extractActressSlugFromPath(pathOnly).orEmpty()
        val mergedParams = mergeParams(relative, params)
        val sort = mergedParams["sort"]?.takeIf { it.isNotBlank() } ?: "recent"
        val needMediaApi = slug.isNotBlank() && (page > 1 || mergedParams.containsKey("sort"))

        val profileDeferred = async {
            val profilePath = if (!needMediaApi && page > 1) "$pathOnly?page=$page" else pathOnly
            httpGetWithFinal(SiteUrls.resolve(baseUrl, profilePath), emptyMap())
        }
        val jaProfileDeferred = if (includeJapaneseProfile && slug.isNotBlank() && page == 1 && !pathOnly.startsWith("/ja/", ignoreCase = true)) {
            async {
                runCatchingCancellable {
                    httpGet(SiteUrls.resolve(baseUrl, "/ja/idol/$slug"), emptyMap())
                }.getOrNull()
            }
        } else {
            null
        }
        val mediaDeferred = if (needMediaApi) {
            async {
                runCatchingCancellable {
                    val encodedUser = URLEncoder.encode(slug, "UTF-8")
                    val encodedSort = URLEncoder.encode(sort, "UTF-8")
                    httpGet(
                        SiteUrls.resolve(
                            baseUrl,
                            "/idol/media?u=$encodedUser&type=videos&sort=$encodedSort&page=$page"
                        ),
                        JSON_HEADERS
                    )
                }.getOrNull()
            }
        } else {
            null
        }

        val profileResult = profileDeferred.await()
        val jaProfileHtml = jaProfileDeferred?.await()
        val mediaJson = mediaDeferred?.await()
        val mainResult = if (needMediaApi && mediaJson == null && page > 1) {
            httpGetWithFinal(SiteUrls.resolve(baseUrl, "$pathOnly?page=$page"), emptyMap())
        } else {
            profileResult
        }
        val query = buildQueryString(mergedParams)
        val reqPath = if (query.isBlank()) pathOnly else "$pathOnly?$query"
        val finalRelativePath = SiteUrls.pathAndQuery(mainResult.finalUrl)
            .substringBefore('?')
            .takeIf { it.isNotBlank() }
        LtxJavParsers.parseIdolDetailHtml(
            html = mainResult.body,
            baseUrl = baseUrl,
            page = page,
            requestPathAndQuery = reqPath,
            mediaJsonText = mediaJson,
            jaHtml = jaProfileHtml
        ).copy(finalRelativePath = finalRelativePath)
    }

    private fun resolveCategoryPath(category: String): String {
        val trimmed = category.trim()
        if (trimmed.isBlank() || trimmed == "全部" || trimmed.equals("All", ignoreCase = true)) {
            return "/videos"
        }
        categoryPathCache[trimmed]?.let { return it }
        return when (trimmed.lowercase(Locale.ROOT)) {
            "drama" -> "/videos?cat=drama"
            "amateur" -> "/videos?cat=amateur"
            "chinese av", "chinese-av" -> "/videos?cat=chinese-av"
            "jasna ltx restored", "ltx restored", "ltx-restored" -> "/videos?category=ltx-restored"
            "uncensored" -> "/videos?category=uncensored"
            else -> {
                val slug = trimmed.lowercase(Locale.ROOT)
                    .replace(Regex("""[^a-z0-9]+"""), "-")
                    .trim('-')
                if (slug.isBlank()) "/videos" else "/videos?tag=$slug"
            }
        }
    }

    private fun isIdolDetailPath(pathOnly: String): Boolean {
        val normalized = pathOnly.lowercase(Locale.ROOT)
        if (normalized == "/idols" || normalized == "/idol/media") return false
        return normalized.startsWith("/idol/") || normalized.startsWith("/ja/idol/")
    }

    private fun toRelativePathAndQuery(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return "/videos"
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            SiteUrls.pathAndQuery(trimmed)
        } else {
            if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        }
    }

    private fun mergeParams(relativePath: String, overrideParams: Map<String, String>): Map<String, String> {
        val merged = linkedMapOf<String, String>()
        merged.putAll(LtxJavParsers.parseQueryParams(relativePath))
        overrideParams.forEach { (key, value) ->
            if (value.isBlank()) merged.remove(key)
            else merged[key] = value.trim()
        }
        return merged
    }

    private fun buildQueryString(params: Map<String, String>): String =
        params.entries
            .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
            .joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }

    private fun extractSlugFromVideoPath(path: String): String? {
        val clean = path.substringBefore('?').substringBefore('#').trimEnd('/')
        val idx = clean.indexOf("/video/")
        if (idx < 0) return null
        return clean.substring(idx + "/video/".length).trim('/').takeIf { it.isNotBlank() }
    }

    private companion object {
        val JSON_HEADERS = mapOf("Accept" to "application/json")
        val DEFAULT_HTTP_GET: suspend (url: String, headers: Map<String, String>) -> String = { url, headers ->
            HttpClient.getString(url, headers)
        }
    }
}
