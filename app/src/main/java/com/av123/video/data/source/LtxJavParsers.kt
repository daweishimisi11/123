package com.av123.video.data.source

import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.Episode
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterOption
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.HomeSection
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.NavChannel
import com.av123.video.data.model.NavChannelGroup
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.isUsableAvatarUrl
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val LTXJAV_SITE_ID = "ltxjav"
internal const val LTX_VIDEOS_PAGE_SIZE = 32
internal const val LTX_IDOLS_PAGE_SIZE = 32
private val VIEWS_SUFFIX_REGEX = Regex("""\s*views?$""", RegexOption.IGNORE_CASE)
private val LEADING_NUMBER_REGEX = Regex("""[\d,]+""")

/**
 * LTX 嵌入页里的 `play = {"s": slug, "n": nonce, "b": 1}` 描述：
 * 页面不内联播放地址，而是携带一次性 [nonce] POST `/p/t/{slug}`（若 [binaryEncrypted] 为 true，
 * 则带 `?b=1` 与 `"b": 1` 并用 AES-256-GCM 解密二进制响应）换取播放列表地址。
 */
internal data class LtxEmbedPlayInfo(
    val slug: String,
    val nonce: String,
    val binaryEncrypted: Boolean = false
)

/** 是否为 LTX 新版无后缀令牌播放列表地址（`https://ltxjav.com/p/{token}`） */
internal fun isLtxTokenPlaylistUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
    val path = uri.path.orEmpty()
    return (host == "ltxjav.com" || host.endsWith(".ltxjav.com")) && path.startsWith("/p/")
}

internal object LtxJavParsers {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val titleCodeRegex = Regex("""^[\[\u300C](?:LTX\s+)?([^\]\u300D]+)[\]\u300D]""", RegexOption.IGNORE_CASE)
    private val ltxRestoredTitlePrefixRegex = Regex("""^[\[\u300C]LTX\s+[^\]\u300D]+[\]\u300D]""", RegexOption.IGNORE_CASE)
    private val embedPlayInfoRegex = Regex("""\bplay\s*=\s*(\{[^{}]*\})""")
    private val jsStudiosRegex = Regex("""(?:const|let|var)\s+studios\s*=\s*(\[[\s\S]*?\])\s*;""")
    private val jsTagsRegex = Regex("""(?:const|let|var)\s+tags\s*=\s*(\[[\s\S]*?\])\s*;""")
    private val jaAliasPrefixRegex = Regex("""^(?:also\s+known\s+as|別名|别名|aka)\s*[:：]\s*""", RegexOption.IGNORE_CASE)
    private val internalDotSeparatorRegex = Regex("""\s*[·・•]\s*""")
    private val heightCmValueRegex = Regex("""\b(\d{2,3}(?:\.\d+)?)\s*cm\b""", RegexOption.IGNORE_CASE)
    private val debutMonthYearRegex = Regex("""^([A-Za-z]{3,9})\.?\s*,?\s*(\d{4})$""")
    private val debutMonthDayYearRegex = Regex("""^([A-Za-z]{3,9})\.?\s+(\d{1,2})\s*,\s*(\d{4})$""")
    private val debutDayMonthYearRegex = Regex("""^(\d{1,2})\s+([A-Za-z]{3,9})\.?\s*,?\s*(\d{4})$""")
    private val debutNumericYmRegex = Regex("""^(\d{4})[-/](\d{1,2})$""")
    private val monthNameToNumber = mapOf(
        "jan" to "01", "january" to "01",
        "feb" to "02", "february" to "02",
        "mar" to "03", "march" to "03",
        "apr" to "04", "april" to "04",
        "may" to "05",
        "jun" to "06", "june" to "06",
        "jul" to "07", "july" to "07",
        "aug" to "08", "august" to "08",
        "sep" to "09", "sept" to "09", "september" to "09",
        "oct" to "10", "october" to "10",
        "nov" to "11", "november" to "11",
        "dec" to "12", "december" to "12"
    )

    fun parseTopChipMap(html: String): Map<String, String> {
        val doc = Jsoup.parse(html)
        val result = linkedMapOf<String, String>()
        doc.select("#topChipsRow a[href]").forEach { link ->
            val label = link.text().trim()
            val path = normalizeRelativePath(link.attr("href"))
            if (label.isNotBlank() && path.isNotBlank()) {
                result[label] = path
            }
        }
        return result
    }

    fun parseHomeFeed(
        html: String,
        baseUrl: String,
        restoredVideosOverride: List<Video> = emptyList()
    ): HomeFeed {
        val doc = Jsoup.parse(html, baseUrl)
        val chipLinks = doc.select("#topChipsRow a[href]")
        val categories = buildList {
            add("全部")
            chipLinks.mapNotNull { it.text().trim().takeIf(String::isNotBlank) }
                .distinct()
                .forEach(::add)
        }

        // LTX 首页仅保留 Jasna LTX Restored 区块（优先使用 /videos/list?category=ltx-restored&sort=newest&page=1 原序），移除 Uncensored 与 New Videos
        val restoredVideos = restoredVideosOverride.ifEmpty {
            doc.select("#restoredRow a.vid-card")
                .mapNotNull { parseVideoCard(it, baseUrl) }
        }

        val extraSections = buildList {
            if (restoredVideos.isNotEmpty()) {
                add(
                    HomeSection(
                        title = "Jasna LTX Restored",
                        videos = restoredVideos,
                        morePath = "/videos?category=ltx-restored",
                        siteId = LTXJAV_SITE_ID
                    )
                )
            }
        }

        val quickChannels = listOf(
            NavChannel(name = "全部视频", path = "/videos"),
            NavChannel(name = "Jasna LTX Restored", path = "/videos?category=ltx-restored"),
            NavChannel(name = "Uncensored", path = "/videos?category=uncensored"),
            NavChannel(name = "全部女优", path = "/idols")
        )

        val studioChannels = doc.select("#studiosRow a.hx-studio").mapNotNull { el ->
            val name = el.selectFirst(".hx-studio-name")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: el.text().trim()
            val count = el.selectFirst(".hx-studio-n")?.text()?.trim().orEmpty()
            val path = normalizeRelativePath(el.attr("href"))
            if (name.isBlank() || path.isBlank()) null
            else {
                val display = if (count.isNotBlank()) "$name ($count)" else name
                NavChannel(name = display, path = path)
            }
        }

        val idolChannels = doc.select("#topIdolsRow a.idol-card").mapNotNull { el ->
            val name = el.selectFirst("div.p-2\\.5 span.font-bold, div.p-2\\.5 span.truncate")
                ?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: el.selectFirst("img")?.attr("alt")?.trim().orEmpty()
            val path = normalizeRelativePath(el.attr("href"))
            if (name.isBlank() || path.isBlank()) null
            else {
                val avatarUrl = extractLtxActressAvatarUrl(el, baseUrl)
                NavChannel(name = name, path = path, avatarUrl = avatarUrl)
            }
        }

        val navGroups = buildList {
            add(NavChannelGroup(title = null, channels = quickChannels))
            if (studioChannels.isNotEmpty()) {
                add(NavChannelGroup(title = "Top Studios", channels = studioChannels))
            }
            if (idolChannels.isNotEmpty()) {
                add(NavChannelGroup(title = "Top Idols", channels = idolChannels))
            }
        }

        return HomeFeed(
            categories = categories,
            featured = emptyList(),
            hot = emptyList(),
            latest = emptyList(),
            byCategory = emptyMap(),
            navGroups = navGroups,
            hotMorePath = "",
            latestMorePath = "",
            siteId = LTXJAV_SITE_ID,
            extraSections = extraSections
        )
    }

    fun parseVideosListJson(
        jsonText: String,
        baseUrl: String,
        page: Int,
        requestPathAndQuery: String,
        baseFilters: List<FilterGroup> = defaultVideoFilters()
    ): CategoryPage {
        val response = json.decodeFromString(LtxJavVideosListResponse.serializer(), jsonText)
        val videos = response.items.mapNotNull { mapVideoDto(it, baseUrl) }
        val total = response.total.asIntOrNull()
        val computedTotalPages = response.totalPages
            ?: total?.let { if (it <= 0) 1 else (it + LTX_VIDEOS_PAGE_SIZE - 1) / LTX_VIDEOS_PAGE_SIZE }
        val totalPages = (computedTotalPages ?: if (videos.size >= LTX_VIDEOS_PAGE_SIZE) page + 1 else page)
            .coerceAtLeast(1)
        val pagination = if (videos.isEmpty() && total == 0) null
        else if (totalPages <= 1 && page <= 1) null
        else Pagination(currentPage = page.coerceAtLeast(1), totalPages = totalPages.coerceAtLeast(page))

        val params = parseQueryParams(requestPathAndQuery)
        val filters = applySelectedFilters(baseFilters, params)

        return CategoryPage(
            videos = videos,
            pagination = pagination,
            totalCount = total,
            totalCountText = total?.let { "$it 个视频" },
            filters = filters,
            siteId = LTXJAV_SITE_ID
        )
    }

    fun parseVideosHtml(
        html: String,
        baseUrl: String,
        page: Int,
        requestPathAndQuery: String
    ): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        val videos = doc.select("#vidsGrid a.vid-card")
            .mapNotNull { parseVideoCard(it, baseUrl) }
        val filters = extractVideoFiltersFromHtml(doc, requestPathAndQuery)
        val pagination = parseUrlPager(doc.selectFirst("#vidsPagination"), page)
        return CategoryPage(
            videos = videos,
            pagination = pagination,
            totalCount = null,
            totalCountText = null,
            filters = filters,
            siteId = LTXJAV_SITE_ID
        )
    }

    fun extractVideoFiltersFromHtml(html: String, requestPathAndQuery: String): List<FilterGroup> {
        val doc = Jsoup.parse(html)
        return extractVideoFiltersFromHtml(doc, requestPathAndQuery)
    }

    private fun extractVideoFiltersFromHtml(doc: Document, requestPathAndQuery: String): List<FilterGroup> {
        val scriptText = doc.select("script").joinToString("\n") { it.data() }
        val studioOptions = parseJsFilterArray(jsStudiosRegex, scriptText, "全部片商")
        val tagOptions = parseJsFilterArray(jsTagsRegex, scriptText, "全部标签")
        val base = defaultVideoFilters(
            extraStudios = studioOptions,
            extraTags = tagOptions
        )
        return applySelectedFilters(base, parseQueryParams(requestPathAndQuery))
    }

    fun parseSearchListJson(jsonText: String, baseUrl: String): CategoryPage {
        val response = json.decodeFromString(LtxJavSearchListResponse.serializer(), jsonText)
        val videos = response.videos.mapNotNull { mapVideoDto(it, baseUrl) }
        val idols = response.idols.mapNotNull { mapIdolDto(it, baseUrl) }
        // 强约束：/search/list 不支持服务端翻页，pagination 必须始终为 null
        return CategoryPage(
            videos = videos,
            pagination = null,
            totalCount = videos.size,
            totalCountText = "${videos.size} 个视频",
            entries = idols,
            isIndex = false,
            siteId = LTXJAV_SITE_ID
        )
    }

    fun parseSearchIdolsJson(jsonText: String, baseUrl: String): List<IndexEntry> {
        val response = json.decodeFromString(LtxJavSearchListResponse.serializer(), jsonText)
        return response.idols.mapNotNull { mapIdolDto(it, baseUrl) }
    }

    fun parseSearchHtml(html: String, baseUrl: String): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        // 严格限定 a.vid-card，避免误抓 #searchIdolRow 内的女优链接
        val videos = doc.select("#findResultsGrid a.vid-card")
            .mapNotNull { parseVideoCard(it, baseUrl) }
        val countText = doc.selectFirst("#findResultCount")?.text()?.trim()
        val parsedTotal = countText?.let { extractLeadingNumber(it) } ?: videos.size
        // 强约束：LTX 搜索接口不分页，pagination 必须为 null
        return CategoryPage(
            videos = videos,
            pagination = null,
            totalCount = parsedTotal,
            totalCountText = countText ?: "${videos.size} 个视频",
            siteId = LTXJAV_SITE_ID
        )
    }

    fun parseIdolsListJson(
        jsonText: String,
        baseUrl: String,
        page: Int,
        requestPathAndQuery: String
    ): CategoryPage {
        val response = json.decodeFromString(LtxJavIdolsListResponse.serializer(), jsonText)
        val rawList = response.items.ifEmpty { response.idols }
        val entries = rawList.mapNotNull { mapIdolDto(it, baseUrl) }
        val total = response.total.asIntOrNull()
        val computedPages = response.totalPages
            ?: total?.let { if (it <= 0) 1 else (it + LTX_IDOLS_PAGE_SIZE - 1) / LTX_IDOLS_PAGE_SIZE }
        val totalPages = (computedPages ?: if (entries.size >= LTX_IDOLS_PAGE_SIZE) page + 1 else page)
            .coerceAtLeast(1)
        val pagination = if (totalPages <= 1 && page <= 1) null
        else Pagination(currentPage = page.coerceAtLeast(1), totalPages = totalPages.coerceAtLeast(page))
        val filters = applySelectedFilters(defaultIdolFilters(), parseQueryParams(requestPathAndQuery))
        return CategoryPage(
            videos = emptyList(),
            pagination = pagination,
            totalCount = total,
            totalCountText = total?.let { "$it 位女优" },
            entries = entries,
            isIndex = true,
            filters = filters,
            siteId = LTXJAV_SITE_ID
        )
    }

    fun parseIdolsHtml(
        html: String,
        baseUrl: String,
        page: Int,
        requestPathAndQuery: String
    ): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        val entries = doc.select("#allIdolsGrid a.idol-card").mapNotNull { card ->
            val path = normalizeRelativePath(card.attr("href"))
            val slug = extractActressSlugFromPath(path) ?: return@mapNotNull null
            val name = card.selectFirst("div.p-2\\.5 span.font-bold, div.p-2\\.5 span.truncate")
                ?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: card.selectFirst("img")?.attr("alt")?.trim()
                ?: slug
            val rank = card.selectFirst("span.rank")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val img = card.selectFirst("img")
            val rawAvatar = img?.attr("src").orEmpty().ifBlank { img?.attr("data-src").orEmpty() }
            val avatarUrl = if (rawAvatar.isNotBlank()) SiteUrls.resolve(baseUrl, rawAvatar)
            else SiteUrls.resolve(baseUrl, "/avatars/$slug.webp")
            IndexEntry(
                name = name,
                path = "/idol/$slug",
                rank = rank,
                avatarUrl = avatarUrl,
                siteId = LTXJAV_SITE_ID
            )
        }
        val countText = doc.selectFirst("#resultCount")?.text()?.trim()
        val total = countText?.let(::extractLeadingNumber)
        val pagination = parseUrlPager(doc.selectFirst("#allIdolsPagination"), page)
        val filters = applySelectedFilters(defaultIdolFilters(), parseQueryParams(requestPathAndQuery))
        return CategoryPage(
            videos = emptyList(),
            pagination = pagination,
            totalCount = total,
            totalCountText = countText,
            entries = entries,
            isIndex = true,
            filters = filters,
            siteId = LTXJAV_SITE_ID
        )
    }

    fun parseIdolDetailHtml(
        html: String,
        baseUrl: String,
        page: Int,
        requestPathAndQuery: String,
        mediaJsonText: String? = null,
        jaHtml: String? = null
    ): CategoryPage {
        val doc = Jsoup.parse(html, baseUrl)
        val rawH1 = doc.selectFirst("h1.idol-name")?.text()?.trim().orEmpty()
        val rawAlias = doc.selectFirst("#aliasOf")?.text()?.trim().orEmpty()
        val slug = extractActressSlugFromPath(requestPathAndQuery).orEmpty()

        val englishName: String
        var japaneseName: String
        if (hasJapaneseScript(rawH1)) {
            japaneseName = normalizeJapaneseKana(rawH1)
            val strippedAlias = rawAlias.replace(jaAliasPrefixRegex, "").trim()
            englishName = if (strippedAlias.isNotBlank() && !hasJapaneseScript(strippedAlias)) {
                strippedAlias
            } else {
                rawH1
            }
        } else {
            englishName = rawH1.ifBlank { slug }
            val jaFromJaPage = jaHtml?.takeIf { it.isNotBlank() }
                ?.let(::extractJapaneseNameFromIdolHtml)
                .orEmpty()
            japaneseName = jaFromJaPage.ifBlank { extractLtxAliasJapaneseName(rawAlias) }
        }

        val avatarImg = doc.selectFirst("img[src*=\"/avatars/\"], img[data-src*=\"/avatars/\"]")
        val rawAvatar = avatarImg?.attr("src").orEmpty().ifBlank { avatarImg?.attr("data-src").orEmpty() }
        val avatarUrl = when {
            rawAvatar.isNotBlank() -> SiteUrls.resolve(baseUrl, rawAvatar)
            slug.isNotBlank() -> SiteUrls.resolve(baseUrl, "/avatars/$slug.webp")
            else -> ""
        }

        var videosStat = ""
        var viewsStat = ""
        var followersStat = ""
        doc.select("div.mt-4 > div.flex strong").forEach { strong ->
            val parentText = strong.parent()?.text()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val value = strong.text().trim()
            when {
                parentText.contains("video") -> videosStat = value
                parentText.contains("view") -> viewsStat = value
                parentText.contains("follow") -> followersStat = value
            }
        }

        var debutStat = ""
        val metaParts = doc.select(".prop-row .prop-group").mapNotNull { group ->
            val labelEl = group.selectFirst("span.text-on-surface-faint")
            val label = labelEl?.text()?.trim().orEmpty()
                .removeSuffix(":").trim()
            val rawValues = group.children()
                .filter { it !== labelEl }
                .mapNotNull { it.text().trim().takeIf(String::isNotBlank) }
                .joinToString(" ")
            if (label.isBlank() || rawValues.isBlank()) return@mapNotNull null

            // LTX 固定为日本地区创作者，Country: Japan 冗余不展示
            if (label.equals("Country", ignoreCase = true) &&
                (rawValues.equals("Japan", ignoreCase = true) || rawValues == "日本")
            ) {
                return@mapNotNull null
            }
            // Debut 字段单独提取至统计栏「出道」，并转为 YYYY-MM 数字格式
            if (label.equals("Debut", ignoreCase = true)) {
                if (debutStat.isBlank()) {
                    debutStat = formatIdolDebutDate(rawValues)
                }
                return@mapNotNull null
            }

            // 单条属性内的中点（如 Measurements: B87 · W58 · H85）需归一，避免后续按 '·' 拆成多张卡；
            // 身高若包含具体 cm 数值，则仅保留数值（如 "159 cm"），省略 "Average Height" 等定性前缀
            val normalizedValues = when {
                label.equals("Measurements", ignoreCase = true) ->
                    rawValues.replace(internalDotSeparatorRegex, "-")
                label.equals("Height", ignoreCase = true) ->
                    heightCmValueRegex.find(rawValues)?.let { "${it.groupValues[1]} cm" }
                        ?: rawValues.replace(internalDotSeparatorRegex, " / ")
                else ->
                    rawValues.replace(internalDotSeparatorRegex, " / ")
            }.trim()
            "$label: $normalizedValues"
        }

        val profile = if (englishName.isNotBlank() || japaneseName.isNotBlank()) {
            ActressProfile(
                name = englishName,
                avatarUrl = avatarUrl,
                meta = metaParts.joinToString(" · "),
                videos = videosStat,
                views = viewsStat,
                followers = followersStat,
                debut = debutStat,
                followersLabel = followersStat,
                japaneseName = japaneseName,
                siteId = LTXJAV_SITE_ID
            )
        } else {
            null
        }

        val params = parseQueryParams(requestPathAndQuery)
        val filters = applySelectedFilters(defaultIdolMediaFilters(), params)

        if (!mediaJsonText.isNullOrBlank()) {
            val mediaRes = json.decodeFromString(LtxJavIdolMediaResponse.serializer(), mediaJsonText)
            val videos = mediaRes.items.mapNotNull { mapVideoDto(it, baseUrl) }
            val total = mediaRes.total.asIntOrNull() ?: videosStat.replace(",", "").toIntOrNull()
            val totalPages = (mediaRes.totalPages
                ?: total?.let { if (it <= 0) 1 else (it + LTX_VIDEOS_PAGE_SIZE - 1) / LTX_VIDEOS_PAGE_SIZE }
                ?: 1).coerceAtLeast(1)
            val pagination = if (totalPages <= 1 && page <= 1) null
            else Pagination(currentPage = page.coerceAtLeast(1), totalPages = totalPages.coerceAtLeast(page))
            return CategoryPage(
                videos = videos,
                pagination = pagination,
                totalCount = total,
                totalCountText = total?.let { "$it 个视频" },
                filters = filters,
                actressProfile = profile,
                siteId = LTXJAV_SITE_ID
            )
        }

        val videos = doc.select("#idolMediaGrid a.vid-card")
            .mapNotNull { parseVideoCard(it, baseUrl) }
        val pagination = parseUrlPager(doc.selectFirst("#idolMediaPagination"), page)
        return CategoryPage(
            videos = videos,
            pagination = pagination,
            totalCount = videosStat.replace(",", "").toIntOrNull(),
            totalCountText = videosStat.takeIf { it.isNotBlank() }?.let { "$it 个视频" },
            filters = filters,
            actressProfile = profile,
            siteId = LTXJAV_SITE_ID
        )
    }

    fun parseVideoDetail(
        html: String,
        baseUrl: String,
        videoId: String,
        requestPath: String = "/video/$videoId",
        jaHtml: String? = null
    ): Video? {
        val doc = Jsoup.parse(html, baseUrl)
        val deckMain = doc.selectFirst("div.deck-main")
        val hasDetailMarker = deckMain != null ||
            doc.selectFirst("iframe#vidFrame") != null ||
            doc.selectFirst("img#vidPoster") != null ||
            doc.selectFirst(".prop-row .prop-group") != null ||
            doc.selectFirst(".idol-row") != null ||
            doc.selectFirst(".crew-row") != null
        if (!hasDetailMarker) return null

        val main = deckMain ?: doc.body()
        val title = main.selectFirst("h1")?.text()?.trim().orEmpty().ifBlank { videoId.uppercase() }

        val posterEl = main.selectFirst("img#vidPoster")
        val rawPoster = posterEl?.attr("src").orEmpty().ifBlank { posterEl?.attr("data-src").orEmpty() }
        val coverUrl = if (rawPoster.isNotBlank()) SiteUrls.resolve(baseUrl, rawPoster) else ""

        val rawIframeSrc = main.selectFirst("iframe#vidFrame")?.attr("src").orEmpty()
        val embedUrl = SiteUrls.resolve(
            baseUrl,
            rawIframeSrc.ifBlank { "/embed/$videoId" }
        )

        val statsText = main.selectFirst("div.deck-main > div.text-on-surface-faint")?.text()?.trim().orEmpty()
        val (viewsText, publishedAgo) = splitViewsAndAgo(statsText)
        val views = parseViewCount(viewsText)

        val jaActressNames = jaHtml?.takeIf { it.isNotBlank() }
            ?.let(::parseVideoDetailActressJapaneseNames)
            .orEmpty()

        val infoRows = mutableListOf<VideoInfoRow>()
        val mainActressLinks = main.select(".idol-row a[href*=\"/idol/\"]")
        val collabActressLinks = main.select(".crew-row a[href*=\"/idol/\"]")
        val seenActressKeys = LinkedHashSet<String>()
        val actressChips = (mainActressLinks + collabActressLinks).mapNotNull { link ->
            val name = extractLtxActressName(link)
            val path = normalizeRelativePath(link.attr("href"))
            if (name.isBlank() || path.isBlank()) null
            else {
                val actressSlug = extractActressSlugFromPath(path)?.lowercase(Locale.ROOT)
                val dedupKey = actressSlug ?: path.lowercase(Locale.ROOT)
                if (!seenActressKeys.add(dedupKey)) return@mapNotNull null
                val jaName = actressSlug?.let(jaActressNames::get).orEmpty()
                val avatarUrl = extractLtxActressAvatarUrl(link, baseUrl)
                InfoChip(
                    text = name,
                    path = path,
                    japaneseName = jaName,
                    avatarUrl = avatarUrl
                )
            }
        }
        if (actressChips.isNotEmpty()) {
            infoRows += VideoInfoRow(
                label = "女优",
                value = actressChips.joinToString(", ") { it.text },
                chips = actressChips
            )
        }

        var codeValue = ""
        var releaseYear = 0
        main.select(".prop-row .prop-group").forEach { group ->
            val rawLabel = group.selectFirst("span.text-on-surface-faint")?.text()?.trim().orEmpty()
                .removeSuffix(":").trim()
            if (rawLabel.isBlank()) return@forEach
            val chips = group.select("a[href]").mapNotNull { link ->
                val text = link.text().trim()
                val path = normalizeRelativePath(link.attr("href"))
                if (text.isBlank() || path.isBlank()) null else InfoChip(text = text, path = path)
            }
            val textVal = if (chips.isNotEmpty()) {
                chips.joinToString(", ") { it.text }
            } else {
                group.children()
                    .filter { !it.hasClass("text-on-surface-faint") }
                    .joinToString(" ") { it.text().trim() }
                    .trim()
            }
            if (rawLabel.equals("Code", ignoreCase = true) && textVal.isNotBlank()) {
                codeValue = textVal
            }
            if (rawLabel.equals("Released", ignoreCase = true) && releaseYear == 0) {
                releaseYear = Regex("""(?:19|20)\d{2}""").find(textVal)?.value?.toIntOrNull() ?: 0
            }
            if (textVal.isNotBlank() || chips.isNotEmpty()) {
                infoRows += VideoInfoRow(
                    label = localizePropLabel(rawLabel),
                    value = textVal,
                    chips = chips
                )
            }
        }

        val tagChips = main.select("a.pill-tag[href]").mapNotNull { link ->
            val text = link.text().trim()
            val path = normalizeRelativePath(link.attr("href"))
            if (text.isBlank() || path.isBlank()) null else InfoChip(text = text, path = path)
        }
        if (tagChips.isNotEmpty()) {
            infoRows += VideoInfoRow(
                label = "标签",
                value = tagChips.joinToString(", ") { it.text },
                chips = tagChips
            )
        }

        val cleanPath = normalizeRelativePath(requestPath).ifBlank { "/video/$videoId" }
        val isJaMain = cleanPath.startsWith("/ja/", ignoreCase = true)
        val jaTitle = jaHtml?.takeIf { it.isNotBlank() }?.let { rawJa ->
            val jaDoc = Jsoup.parse(rawJa, baseUrl)
            (jaDoc.selectFirst("div.deck-main h1") ?: jaDoc.selectFirst("h1"))
                ?.text()?.trim().orEmpty()
        }.orEmpty().ifBlank { if (isJaMain) title else "" }
        val enTitle = if (!isJaMain) title else ""
        val resolvedCode = codeValue.ifBlank { extractCodeFromTitle(title, videoId) }
        return VideoCodeNormalizer.normalizeVideoPresentation(
            Video(
                id = videoId,
                title = title,
                category = inferCategoryFromTitle(title),
                coverUrl = coverUrl,
                sourcePageUrl = SiteUrls.resolve(baseUrl, cleanPath),
                embedUrl = embedUrl,
                episodeCount = 1,
                episodes = listOf(Episode(name = "默认播放源", url = embedUrl)),
                code = resolvedCode,
                detailPath = cleanPath,
                views = views,
                viewsText = viewsText,
                publishedAgo = publishedAgo,
                year = releaseYear,
                infoRows = infoRows,
                siteId = LTXJAV_SITE_ID,
                englishTitle = enTitle,
                japaneseTitle = jaTitle
            )
        )
    }

    private fun parseVideoDetailActressJapaneseNames(jaHtml: String): Map<String, String> =
        buildMap {
            val jaDoc = Jsoup.parse(jaHtml)
            val root = jaDoc.selectFirst("div.deck-main") ?: jaDoc.body()
            root.select(".idol-row a[href*=\"/idol/\"], .crew-row a[href*=\"/idol/\"]").forEach { link ->
                val path = normalizeRelativePath(link.attr("href"))
                val slug = extractActressSlugFromPath(path)?.lowercase(Locale.ROOT) ?: return@forEach
                val rawName = extractLtxActressName(link)
                val normalized = normalizeJapaneseKana(rawName)
                if (normalized.isNotBlank() && hasJapaneseScript(normalized)) {
                    put(slug, normalized)
                }
            }
        }

    private fun extractLtxActressName(link: Element): String =
        link.selectFirst(".crew-name")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: link.selectFirst("div.text-sm.font-bold")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: link.ownText().trim().takeIf { it.isNotBlank() }
            ?: link.selectFirst("img[alt]")?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
            ?: link.text().trim()

    private fun extractLtxActressAvatarUrl(link: Element, baseUrl: String): String {
        val img = link.selectFirst("img") ?: return ""
        val raw = img.attr("src").trim().ifBlank { img.attr("data-src").trim() }
        if (!isUsableAvatarUrl(raw)) return ""
        return SiteUrls.resolve(baseUrl, raw)
    }

    private fun extractJapaneseNameFromIdolHtml(jaHtml: String): String {
        val jaDoc = Jsoup.parse(jaHtml)
        val rawJaH1 = jaDoc.selectFirst("h1.idol-name")?.text()?.trim().orEmpty()
        if (rawJaH1.isNotBlank() && hasJapaneseScript(rawJaH1)) {
            return normalizeJapaneseKana(rawJaH1)
        }
        val rawJaAlias = jaDoc.selectFirst("#aliasOf")?.text()?.trim().orEmpty()
        return extractLtxAliasJapaneseName(rawJaAlias)
    }

    fun parseRelatedVideosFromDetailHtml(html: String, baseUrl: String): List<Video> {
        val doc = Jsoup.parse(html, baseUrl)
        return doc.select("aside.deck-side a.vid-card")
            .mapNotNull { parseVideoCard(it, baseUrl) }
    }

    /** 解析嵌入页中的 `play = {...}` 取流令牌描述 */
    fun parseEmbedPlayInfo(html: String): LtxEmbedPlayInfo? {
        val rawJson = embedPlayInfoRegex.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (rawJson.isBlank()) return null
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val nonce = obj.stringOrEmpty("n")
        if (nonce.isBlank()) return null
        val binaryFlag = obj.stringOrEmpty("b").lowercase(Locale.ROOT)
        return LtxEmbedPlayInfo(
            slug = obj.stringOrEmpty("s"),
            nonce = nonce,
            binaryEncrypted = binaryFlag == "1" || binaryFlag == "true"
        )
    }

    /**
     * 解密新版 LTX `POST /p/t/{slug}?b=1` 返回的 AES-256-GCM 二进制响应：
     * - 密钥：`SHA-256("${nonce}|${slug}")`
     * - 前 12 字节为 GCM IV，其余为密文 + 128 位认证标签
     * - 解密结果为 UTF-8 JSON：`{"m": "#EXTM3U...", "u": "/p/{token}"}`
     */
    fun decryptPlayPayload(encryptedBytes: ByteArray, slug: String, nonce: String): String? {
        if (encryptedBytes.size <= 12 || slug.isBlank() || nonce.isBlank()) return null
        return runCatching {
            val keyBytes = MessageDigest.getInstance("SHA-256")
                .digest("$nonce|$slug".toByteArray(Charsets.UTF_8))
            val iv = encryptedBytes.copyOfRange(0, 12)
            val ciphertext = encryptedBytes.copyOfRange(12, encryptedBytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(128, iv)
            )
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    /** 解析 `POST /p/t/{slug}` 返回的 `{"u":"/p/..."}` 播放列表地址并补全为绝对 URL */
    fun parsePlayUrlResponse(body: String, baseUrl: String): String? {
        val trimmed = body.trim()
        if (trimmed.isBlank()) return null
        val obj = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return null
        val rawUrl = obj.stringOrEmpty("u")
        if (rawUrl.isBlank()) return null
        val resolved = SiteUrls.resolve(baseUrl, rawUrl)
        return resolved.takeIf {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        }
    }

    private fun JsonObject.stringOrEmpty(key: String): String {
        val element = this[key] ?: return ""
        return runCatching { element.jsonPrimitive.content }.getOrNull()?.trim().orEmpty()
    }

    private fun parseVideoCard(card: Element, baseUrl: String): Video? {
        val rawHref = card.attr("href").trim()
        val path = normalizeRelativePath(rawHref)
        val slug = extractVideoSlugFromPath(path) ?: return null

        val img = card.selectFirst("img")
        val rawCover = img?.attr("src").orEmpty().ifBlank { img?.attr("data-src").orEmpty() }
        val coverUrl = if (rawCover.isNotBlank()) SiteUrls.resolve(baseUrl, rawCover) else ""

        val title = card.selectFirst("div.line-clamp-2")?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: img?.attr("alt")?.trim().orEmpty()
            .ifBlank { slug.uppercase() }

        val durationText = card.selectFirst("div.aspect-video > span")?.text()?.trim().orEmpty()
        val statsText = card.selectFirst("div.text-on-surface-faint")?.text()?.trim().orEmpty()
        val (viewsText, publishedAgo) = splitViewsAndAgo(statsText)
        val views = parseViewCount(viewsText)

        return VideoCodeNormalizer.normalizeVideoPresentation(
            Video(
                id = slug,
                title = title,
                category = inferCategoryFromTitle(title),
                coverUrl = coverUrl,
                sourcePageUrl = SiteUrls.resolve(baseUrl, "/video/$slug"),
                embedUrl = SiteUrls.resolve(baseUrl, "/embed/$slug"),
                code = extractCodeFromTitle(title, slug),
                detailPath = "/video/$slug",
                durationText = durationText,
                views = views,
                viewsText = viewsText,
                publishedAgo = publishedAgo,
                siteId = LTXJAV_SITE_ID
            )
        )
    }

    private fun mapVideoDto(dto: LtxJavVideoDto, baseUrl: String): Video? {
        val slug = dto.slug.trim().ifBlank { return null }
        val title = dto.title.trim().ifBlank { slug.uppercase() }
        val rawCover = dto.thumbnail.trim().ifBlank { dto.player.trim() }
        val coverUrl = if (rawCover.isNotBlank()) SiteUrls.resolve(baseUrl, rawCover) else ""
        val rawViews = dto.viewsLabel.ifBlank { dto.views.contentOrNull.orEmpty() }
        val viewsText = normalizeViewsLabel(rawViews)
        val views = dto.views.contentOrNull?.toLongOrNull() ?: parseViewCount(viewsText)
        val code = dto.code.trim().ifBlank { extractCodeFromTitle(title, slug) }
        return VideoCodeNormalizer.normalizeVideoPresentation(
            Video(
                id = slug,
                title = title,
                category = dto.category.ifBlank { inferCategoryFromTitle(title) },
                coverUrl = coverUrl,
                sourcePageUrl = SiteUrls.resolve(baseUrl, "/video/$slug"),
                embedUrl = SiteUrls.resolve(baseUrl, "/embed/$slug"),
                code = code,
                detailPath = "/video/$slug",
                durationText = dto.dur.trim(),
                views = views,
                viewsText = viewsText,
                publishedAgo = dto.ago.trim(),
                siteId = LTXJAV_SITE_ID
            )
        )
    }

    private fun mapIdolDto(dto: LtxJavIdolDto, baseUrl: String): IndexEntry? {
        val slug = dto.userName.ifBlank { dto.slug }.trim().ifBlank { return null }
        val name = dto.name.ifBlank { dto.displayName }.ifBlank { dto.idolName }.trim().ifBlank { slug }
        val avatarRaw = dto.avatar.trim().ifBlank { "/avatars/$slug.webp" }
        val avatarUrl = SiteUrls.resolve(baseUrl, avatarRaw)
        val videosCount = dto.videos.contentOrNull ?: dto.videoCount.contentOrNull.orEmpty()
        val viewsCount = normalizeViewsLabel(dto.viewsLabel.ifBlank { dto.views.contentOrNull.orEmpty() })
        val rawAlias = dto.japaneseName.ifBlank { dto.aliasOf }.ifBlank { dto.alias }
        val jaName = if (hasJapaneseScript(rawAlias)) extractLtxAliasJapaneseName(rawAlias).ifBlank { normalizeJapaneseKana(rawAlias) } else ""
        val metaParts = buildList {
            if (videosCount.isNotBlank()) add("$videosCount 个视频")
            if (viewsCount.isNotBlank()) add("$viewsCount 次观看")
        }
        return IndexEntry(
            name = name,
            path = "/idol/$slug",
            meta = metaParts.joinToString(" · "),
            avatarUrl = avatarUrl,
            videos = videosCount,
            views = viewsCount,
            siteId = LTXJAV_SITE_ID,
            japaneseName = jaName
        )
    }

    private fun parseUrlPager(pager: Element?, currentPage: Int): Pagination? {
        if (pager == null) return null
        val maxPage = pager.select("a[data-page], button[data-page]")
            .mapNotNull { it.attr("data-page").trim().toIntOrNull() }
            .maxOrNull()
            ?: pager.select("a[href]").mapNotNull { a ->
                parseQueryParams(a.attr("href"))["page"]?.toIntOrNull()
            }.maxOrNull()
            ?: currentPage
        return if (maxPage <= 1 && currentPage <= 1) null
        else Pagination(currentPage = currentPage.coerceAtLeast(1), totalPages = maxPage.coerceAtLeast(currentPage))
    }

    private fun parseJsFilterArray(regex: Regex, scriptText: String, allLabel: String): List<FilterOption> {
        val arrayLiteral = regex.find(scriptText)?.groupValues?.getOrNull(1) ?: return emptyList()
        val parsed = runCatching {
            json.decodeFromString<List<LtxJavJsFilterOptionDto>>(arrayLiteral)
        }.getOrNull().orEmpty()
        if (parsed.isEmpty()) return emptyList()
        val opts = parsed.mapNotNull { item ->
            val v = item.resolvedValue()
            val l = item.resolvedLabel()
            if (v.isBlank()) null else FilterOption(value = v, label = l)
        }
        if (opts.isEmpty()) return emptyList()
        return listOf(FilterOption(value = "", label = allLabel)) + opts
    }

    internal fun defaultVideoFilters(
        extraStudios: List<FilterOption> = emptyList(),
        extraTags: List<FilterOption> = emptyList()
    ): List<FilterGroup> {
        val studios = extraStudios.ifEmpty {
            listOf(
                FilterOption("", "全部片商"),
                FilterOption("s1-no1-style", "S1 NO.1 STYLE"),
                FilterOption("moodyz", "MOODYZ"),
                FilterOption("idea-pocket", "Idea Pocket"),
                FilterOption("prestige", "Prestige"),
                FilterOption("madonna", "Madonna"),
                FilterOption("fc2-ppv", "FC2-PPV"),
                FilterOption("sod-create", "SOD Create")
            )
        }
        val tags = extraTags.ifEmpty {
            listOf(
                FilterOption("", "全部标签"),
                FilterOption("big-tits", "Big Tits"),
                FilterOption("creampie", "Creampie"),
                FilterOption("beautiful-girl", "Beautiful Girl"),
                FilterOption("blowjob", "Blowjob"),
                FilterOption("married-woman", "Married Woman"),
                FilterOption("cowgirl", "Cowgirl"),
                FilterOption("mature-woman", "Mature Woman"),
                FilterOption("threesome", "Threesome"),
                FilterOption("squirt", "Squirt"),
                FilterOption("office-lady", "Office Lady"),
                FilterOption("facial", "Facial")
            )
        }
        return listOf(
            FilterGroup(
                key = "category",
                label = "版本类型",
                options = listOf(
                    FilterOption("", "全部"),
                    FilterOption("ltx-restored", "Jasna LTX Restored"),
                    FilterOption("uncensored", "Uncensored")
                )
            ),
            FilterGroup(
                key = "cat",
                label = "分类",
                options = listOf(
                    FilterOption("", "全部"),
                    FilterOption("drama", "Drama"),
                    FilterOption("amateur", "Amateur"),
                    FilterOption("chinese-av", "Chinese AV")
                )
            ),
            FilterGroup(
                key = "studio",
                label = "片商",
                options = studios,
                columns = 2
            ),
            FilterGroup(
                key = "tag",
                label = "标签",
                options = tags,
                columns = 2,
                maxSelections = 1 // 最小化单选支持，预留多选扩展点
            ),
            FilterGroup(
                key = "sort",
                label = "排序",
                options = listOf(
                    FilterOption("newest", "最新"),
                    FilterOption("views", "最多观看"),
                    FilterOption("longest", "最长时长"),
                    FilterOption("oldest", "最早")
                ),
                selectedValue = "newest"
            )
        )
    }

    internal fun defaultIdolFilters(): List<FilterGroup> = listOf(
        FilterGroup(
            key = "sort",
            label = "排序",
            options = listOf(
                FilterOption("trending", "热门"),
                FilterOption("newest", "最新"),
                FilterOption("oldest", "最早")
            ),
            selectedValue = "trending"
        )
    )

    internal fun defaultIdolMediaFilters(): List<FilterGroup> = listOf(
        FilterGroup(
            key = "sort",
            label = "排序",
            options = listOf(
                FilterOption("recent", "最新"),
                FilterOption("views", "最多观看"),
                FilterOption("longest", "最长时长")
            ),
            selectedValue = "recent"
        )
    )

    private fun applySelectedFilters(
        groups: List<FilterGroup>,
        params: Map<String, String>
    ): List<FilterGroup> = groups.map { group ->
        val fromQuery = params[group.key]
        if (fromQuery == null) {
            val defaultValue = group.options.firstOrNull()?.value.orEmpty()
            if (group.selectedValue == defaultValue) group else group.copy(selectedValue = defaultValue)
        } else {
            val normalizedSelected = if (group.key == "tag" && fromQuery.contains(',')) {
                fromQuery.substringBefore(',').trim()
            } else {
                fromQuery.trim()
            }
            val updatedOptions = if (normalizedSelected.isNotBlank() &&
                group.options.none { it.value == normalizedSelected }
            ) {
                group.options + FilterOption(value = normalizedSelected, label = normalizedSelected)
            } else {
                group.options
            }
            group.copy(options = updatedOptions, selectedValue = normalizedSelected)
        }
    }

    internal fun parseQueryParams(pathOrUrl: String): Map<String, String> {
        val query = pathOrUrl.substringAfter('?', "")
        if (query.isBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        query.substringBefore('#').split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = decodeUrlPart(rawKey)
            val value = decodeUrlPart(rawVal)
            if (key.isNotBlank()) {
                result[key] = value
            }
        }
        return result
    }

    private fun decodeUrlPart(raw: String): String =
        runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)

    private fun normalizeRelativePath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            SiteUrls.pathAndQuery(trimmed)
        } else {
            if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        }
    }

    private fun extractVideoSlugFromPath(path: String): String? {
        val clean = path.substringBefore('?').substringBefore('#').trimEnd('/')
        val idx = clean.indexOf("/video/")
        if (idx < 0) return null
        val slug = clean.substring(idx + "/video/".length).trim('/')
        return slug.takeIf { it.isNotBlank() && !it.contains('/') }
    }

    internal fun extractCodeFromTitle(title: String, fallbackSlug: String): String {
        val matched = titleCodeRegex.find(title.trim())?.groupValues?.getOrNull(1)?.trim()
        if (!matched.isNullOrBlank()) return matched.uppercase(Locale.ROOT)
        return fallbackSlug.trim().uppercase(Locale.ROOT)
    }

    private fun inferCategoryFromTitle(title: String): String =
        if (ltxRestoredTitlePrefixRegex.containsMatchIn(title.trim())) "LTX Restored" else ""

    private fun splitViewsAndAgo(statsText: String): Pair<String, String> {
        val normalized = statsText.trim()
        if (normalized.isBlank()) return "" to ""
        val parts = normalized.split('·', limit = 2)
        val rawViews = parts.getOrNull(0)?.trim().orEmpty()
        val rawAgo = parts.getOrNull(1)?.trim().orEmpty()
        return normalizeViewsLabel(rawViews) to rawAgo
    }

    private fun normalizeViewsLabel(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return trimmed
            .replace(VIEWS_SUFFIX_REGEX, "")
            .trim()
    }

    private fun parseViewCount(viewsText: String): Long {
        val clean = normalizeViewsLabel(viewsText).replace(",", "").uppercase(Locale.ROOT)
        if (clean.isBlank()) return 0L
        return when {
            clean.endsWith("K") -> (clean.dropLast(1).toDoubleOrNull()?.times(1_000.0))?.toLong() ?: 0L
            clean.endsWith("M") -> (clean.dropLast(1).toDoubleOrNull()?.times(1_000_000.0))?.toLong() ?: 0L
            else -> clean.toLongOrNull() ?: 0L
        }
    }

    private fun extractLeadingNumber(text: String): Int? {
        val match = LEADING_NUMBER_REGEX.find(text) ?: return null
        return match.value.replace(",", "").toIntOrNull()
    }

    internal fun formatIdolDebutDate(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""

        debutMonthYearRegex.matchEntire(trimmed)?.let { match ->
            val month = monthNameToNumber[match.groupValues[1].lowercase(Locale.ROOT)]
            val year = match.groupValues[2]
            if (month != null) return "$year-$month"
        }
        debutMonthDayYearRegex.matchEntire(trimmed)?.let { match ->
            val month = monthNameToNumber[match.groupValues[1].lowercase(Locale.ROOT)]
            val day = match.groupValues[2].padStart(2, '0')
            val year = match.groupValues[3]
            if (month != null) return "$year-$month-$day"
        }
        debutDayMonthYearRegex.matchEntire(trimmed)?.let { match ->
            val day = match.groupValues[1].padStart(2, '0')
            val month = monthNameToNumber[match.groupValues[2].lowercase(Locale.ROOT)]
            val year = match.groupValues[3]
            if (month != null) return "$year-$month-$day"
        }
        debutNumericYmRegex.matchEntire(trimmed)?.let { match ->
            val year = match.groupValues[1]
            val month = match.groupValues[2].padStart(2, '0')
            return "$year-$month"
        }
        return trimmed
    }

    private fun localizePropLabel(rawLabel: String): String = when (rawLabel.lowercase(Locale.ROOT)) {
        "code" -> "番号"
        "released" -> "发布日期"
        "label" -> "厂牌"
        "director" -> "导演"
        "restored with" -> "修复引擎"
        "type" -> "类型"
        "studio" -> "制作商"
        else -> rawLabel
    }

    private val JsonPrimitive?.contentOrNull: String?
        get() = this?.takeIf { !it.isString || it.content.isNotBlank() }?.content?.takeIf { it != "null" }

    private fun JsonPrimitive?.asIntOrNull(): Int? =
        contentOrNull?.replace(",", "")?.trim()?.toIntOrNull()
}
