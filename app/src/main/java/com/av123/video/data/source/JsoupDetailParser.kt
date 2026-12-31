package com.av123.video.data.source

import com.av123.video.data.model.Episode
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private val DETAIL_YEAR_REGEX = Regex("""(?:19|20)\d{2}""")

/**
 * 同一份详情 [Document] 的纯解析入口（与网络请求分离，便于单元测试）：
 * 详情主体 + 文档内静态可见的相关推荐一次性产出，避免重复解析/重复抓页。
 */
internal fun JsoupVideoDataSource.parseDetailWithRelated(
    doc: Document,
    reference: Video,
    resolvedUrl: String,
    jaDoc: Document? = null
): VideoDetail = VideoDetail(
    video = parseDetailDocument(doc, reference, resolvedUrl, jaDoc),
    relatedStatic = selectRelatedCards(doc)
)

/**
 * 详情页文档解析（与网络请求分离，便于单元测试）。
 * [resolvedUrl] 为实际请求的绝对地址，写入 Video.sourcePageUrl。
 */
internal fun JsoupVideoDataSource.parseDetailDocument(
    doc: Document,
    reference: Video,
    resolvedUrl: String,
    jaDoc: Document? = null
): Video? {
    val title = doc.selectFirst(config.detailTitleSelector)?.text()?.trim().orEmpty()

    // 播放配置：优先从 [x-data*=player] 属性提取，未命中时再回退整页 HTML
    val player = parsePlayerData(doc)
    // 封面以 .player 容器的 background-image 为准（与网页播放区显示一致），
    // 剧集 url 的 poster 参数与 og:image 仅作兜底（实测 poster 可能指向其他影片）
    val cover = parsePlayerBackground(doc)
        .ifBlank { player.poster }
        .ifBlank { doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty() }

    // 统计元信息：.watch__metaitem（“32 分钟 15 秒前” / “0次观看”）
    var viewsText: String? = null
    var publishedAgo: String? = null
    doc.select(config.detailMetaItem).forEach { item ->
        val t = item.text().trim()
        when {
            t.contains("观看") || t.contains("views", ignoreCase = true) -> viewsText = t
            t.contains("前") || t.contains("ago", ignoreCase = true) -> publishedAgo = t
        }
    }

    val actressJapaneseNames = jaDoc?.let(::parseDetailActressJapaneseNames).orEmpty()
    val resolvedPath = SiteUrls.pathAndQuery(resolvedUrl).ifBlank { reference.detailPath }
    val isJaMain = resolvedPath.startsWith("/ja/", ignoreCase = true)
    val isEnMain = resolvedPath.startsWith("/en/", ignoreCase = true)
    val jaTitle = jaDoc?.selectFirst(config.detailTitleSelector)?.text()?.trim().orEmpty()
        .ifBlank { if (isJaMain) title else "" }
    val enTitle = if (isEnMain) title else ""

    // 详情键值对：dt 字段名 -> dd 字段值，按网页文档顺序保留；
    // chips 取 dd 内所有带 href 的同站链接（类型/演员/片商/系列/类别/标签 等胶囊按钮），
    // 保留跳转路径供点击进入对应视频流；代码/日期等纯文本行 chips 为空
    val rows = doc.select(config.detailInfoRow).mapNotNull { row ->
        val label = row.selectFirst(config.detailInfoLabel)?.text()?.trim().orEmpty()
        val dd = row.selectFirst(config.detailInfoValue) ?: return@mapNotNull null
        val chips = dd.select("a[href]").mapNotNull { a ->
            val name = a.text().trim()
            val path = toSitePath(a.attr("href"))
            if (name.isBlank() || path.isBlank() || extractVideoSlugFromPath(path) != null) {
                null
            } else {
                val actressSlug = extractActressSlugFromPath(path)?.lowercase()
                val jaName = actressSlug?.let(actressJapaneseNames::get).orEmpty()
                InfoChip(name, path, jaName)
            }
        }
        VideoInfoRow(
            label = normalizeDetailInfoRowLabel(label),
            value = dd.text().trim(),
            chips = chips
        )
    }
    fun rowValue(keywords: List<String>): String? =
        rows.firstOrNull { r -> keywords.any { r.label.contains(it, ignoreCase = true) } }?.value

    val code = rowValue(listOf("代码", "代碼", "code")).orEmpty()
        .ifBlank { player.code }
    val type = rowValue(listOf("类型", "類型", "type")).orEmpty()
    val dateText = rowValue(listOf("发布日期", "發布日期", "上映", "日期", "date")).orEmpty()
    val year = DETAIL_YEAR_REGEX.find(dateText)?.value?.toIntOrNull() ?: 0
    // 影片简介：只认 .watch__desc-text 正文区块（部分影片没有该区块）。
    // 严禁回退到 meta[name=description] / og:description——那些是 SEO 样板文案
    // （站点名、宣传语等），并非影片简介，填进去只会显示错误内容。
    // 没有简介区块时留空，UI 会自动隐藏“简介”板块。
    val synopsis = doc.selectFirst(config.detailDescSelector)?.text()?.trim().orEmpty()
        .ifBlank {
            config.detailSynopsisSelector.takeIf { it.isNotBlank() }
                ?.let { doc.selectFirst(it)?.text()?.trim() }
                .orEmpty()
        }

    val alternateVersions = parseAlternateVersions(doc, resolvedUrl, reference.id)
    // 播放页地址统一绝对化：真实站点可能返回 `//123av.com/e/2` 或 `/e/3`，
    // 交给 PlaybackResolver 前必须是带 https scheme 的完整地址，否则会被白名单拒绝。
    val episodeBaseUrl = SiteUrls.origin(resolvedUrl).ifBlank { resolvedUrl }
    val resolvedEpisodes = player.episodes.map { episode ->
        episode.copy(url = SiteUrls.resolve(episodeBaseUrl, episode.url))
    }

    if (title.isBlank() && rows.isEmpty() && resolvedEpisodes.isEmpty()) return null
    return VideoCodeNormalizer.normalizeVideoPresentation(
        Video(
            id = reference.id,
            title = title.ifBlank { reference.title.ifBlank { reference.id } },
            category = type.ifBlank { reference.category },
            coverUrl = cover,
            sourcePageUrl = resolvedUrl,
            // 首集 iframe 播放页地址：真实 m3u8 由该页 JS 发起请求，交给 WebView 拦截
            embedUrl = resolvedEpisodes.firstOrNull()?.url.orEmpty(),
            // 全部选集（集名 + 各集 iframe 播放页），供详情页选集切换；首集与 embedUrl 相同
            episodes = resolvedEpisodes.map { Episode(it.name, it.url) },
            detailPath = reference.detailPath,
            code = code,
            year = year,
            synopsis = synopsis,
            infoRows = rows,
            alternateVersions = alternateVersions,
            episodeCount = resolvedEpisodes.size.coerceAtLeast(1),
            durationText = reference.durationText,
            views = JsoupVideoDataSource.parseViews(viewsText),
            viewsText = viewsText?.trim().orEmpty(),
            publishedAgo = publishedAgo?.trim().orEmpty(),
            updatedAt = JsoupVideoDataSource.parsePublishedAgo(publishedAgo) ?: reference.updatedAt,
            siteId = config.id,
            englishTitle = enTitle,
            japaneseTitle = jaTitle
        )
    )
}

/** 从 `/ja/v/...` 详情页提取 `演员 slug -> 全角规范化日文名` 映射（仅保留含日文字符的名称） */
private fun JsoupVideoDataSource.parseDetailActressJapaneseNames(
    jaDoc: Document
): Map<String, String> =
    buildMap {
        jaDoc.select(config.detailInfoRow).forEach { row ->
            val dd = row.selectFirst(config.detailInfoValue) ?: return@forEach
            dd.select("a[href]").forEach { a ->
                val path = toSitePath(a.attr("href"))
                val slug = extractActressSlugFromPath(path)?.lowercase() ?: return@forEach
                val normalized = normalizeJapaneseKana(a.text())
                if (normalized.isNotBlank() && hasJapaneseScript(normalized)) {
                    put(slug, normalized)
                }
            }
        }
    }

/**
 * 从文档中选取相关推荐卡片，静态详情文档与 WebView 渲染后回传 HTML 共用同一口径。
 *
 * 优先取详情页服务端直出的“相关视频”侧栏 [JsoupSiteConfig.sideVideoSelector]
 * （aside.watch-side 内 a.vside，实测每页 12 条、与 JS/推荐 API 无关，最可靠）；
 * 没有侧栏时再回退到非 `<template>` 原型、且封面链接非空的 .card 卡片
 * （兼容 WebView 渲染后回传的卡片片段及旧结构）。
 */
internal fun JsoupVideoDataSource.selectRelatedCards(doc: Document): List<Video> {
    val sideVideos = doc.select(config.sideVideoSelector).mapNotNull { parseSideVideo(it) }
    if (sideVideos.isNotEmpty()) return sideVideos
    return doc.select(config.cardSelector)
        .filter { el ->
            el.parents().none { it.tagName().equals("template", ignoreCase = true) }
        }
        .filter { el ->
            el.selectFirst(config.cardCoverLink)?.attr("href")?.isNotBlank() == true
        }
        .mapNotNull { parseCard(it, "") }
}

/**
 * 解析详情页侧栏单条“相关视频” a.vside：
 * - 封面在 .vside__thumb 的 style="background-image:url(...)" 里（可能缺省）
 * - .vside__dur 时长（可能缺省）、.vside__title 标题
 * - .vside__meta 内依次为发布时间、观看数（用关键字区分，顺序不作硬假设）
 */
private fun JsoupVideoDataSource.parseSideVideo(el: Element): Video? {
    val href = el.attr("href")
    if (href.isBlank()) return null
    val slug = href.trim('/').substringAfterLast('/')
    val thumb = el.selectFirst(config.sideVideoThumb)
    val meta = el.selectFirst(config.sideVideoMeta)
    // 注意：Jsoup 的 select 会包含调用元素自身（.vside__meta 自身也是 span），
    // 其 text() 是整段合并文本，必须先排除自身，再按关键字识别发布时间/观看数
    val metaSpans = meta?.select("span")
        ?.filterNot { it === meta }
        ?.map { it.text().trim() }
        .orEmpty()
    val publishedAgo = metaSpans.firstOrNull {
        it.contains("前") || it.contains("ago", ignoreCase = true)
    }
    val viewsText = metaSpans.firstOrNull {
        it.contains("观看") || it.contains("views", ignoreCase = true)
    }
    return buildVideo(
        slug = slug,
        rawTitle = el.selectFirst(config.sideVideoTitle)?.text()?.trim().orEmpty(),
        category = "相关视频",
        cover = parseBackgroundImageUrl(thumb),
        // thumb 上另有 data-preview 预览动态图，与列表卡 data-preview 同口径，顺手取全
        preview = thumb?.let { parseAttrUrl(it, "data-preview") }.orEmpty(),
        href = href,
        absHref = el.absUrl("href"),
        durationText = el.selectFirst(config.sideVideoDuration)?.text(),
        viewsText = viewsText,
        publishedAgo = publishedAgo
    )
}

/**
 * 解析详情页主体中的同片其他版本快捷跳转（如 有码 <-> 无码流出）：
 * - 只认详情主体区域内指向本站影片详情页（`/{locale?}/{videoPathSegment}/{slug}`）的链接，
 *   排除侧栏、推荐卡片、template、导航、页脚、分页与简介正文；
 * - 排除当前影片自身，并通过同基编号（如 `ipx-589` <-> `ipx-589-uncensored-leaked`）
 *   或明确的版本关键词（有码/无码/uncensored/censored）筛选；
 * - 网页未提供其他版本时返回空列表，UI 不渲染按钮。
 */
private fun JsoupVideoDataSource.parseAlternateVersions(
    doc: Document,
    resolvedUrl: String,
    fallbackId: String
): List<VideoVersionLink> {
    val currentSlug = extractVideoSlugFromPath(toSitePath(resolvedUrl))
        ?: fallbackId.trim()
    if (currentSlug.isBlank()) return emptyList()
    val currentBaseSlug = normalizeVersionBaseSlug(currentSlug)
    val seen = linkedSetOf<String>()

    return doc.select("a[href]").mapNotNull { a ->
        if (a.isInsideNonDetailRegion()) return@mapNotNull null
        val path = toSitePath(a.attr("href"))
        val targetSlug = extractVideoSlugFromPath(path) ?: return@mapNotNull null
        if (targetSlug.equals(currentSlug, ignoreCase = true)) return@mapNotNull null

        val text = a.text().trim()
        val hintText = buildString {
            append(text).append(' ')
            append(a.attr("title")).append(' ')
            append(a.attr("aria-label")).append(' ')
            append(a.closest(config.detailInfoRow)?.selectFirst(config.detailInfoLabel)?.text().orEmpty())
        }
        val sameBase = currentBaseSlug.isNotBlank() &&
            normalizeVersionBaseSlug(targetSlug).equals(currentBaseSlug, ignoreCase = true)
        if (!sameBase && !hasVersionKeyword(hintText)) return@mapNotNull null

        val key = targetSlug.lowercase()
        if (!seen.add(key)) return@mapNotNull null
        VideoVersionLink(
            videoId = targetSlug,
            label = resolveVersionLabel(
                anchorText = text,
                targetSlug = targetSlug,
                currentSlug = currentSlug
            ),
            path = path,
            siteId = config.id
        )
    }
}

private fun Element.isInsideNonDetailRegion(): Boolean =
    hasClass("vside") ||
        hasClass("card__cover") ||
        parents().any { parent ->
            val tag = parent.tagName().lowercase()
            tag == "template" ||
                tag == "nav" ||
                tag == "header" ||
                tag == "footer" ||
                tag == "aside" ||
                parent.hasClass("watch-side") ||
                parent.hasClass("related") ||
                parent.hasClass("card") ||
                parent.hasClass("pager") ||
                parent.hasClass("watch__desc-text")
        }

internal fun JsoupVideoDataSource.extractVideoSlugFromPath(path: String): String? {
    val clean = path.substringBefore('?').substringBefore('#').trimEnd('/')
    if (clean.isBlank()) return null
    val match = videoPathSlugRegex.find(clean)
    return match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
}

private fun normalizeVersionBaseSlug(slug: String): String {
    var result = slug.trim().lowercase().trimEnd('-')
    val suffixes = listOf(
        "-uncensored-leaked",
        "-uncensored-leak",
        "-uncensored",
        "-censored",
        "-leaked",
        "-leak",
        "-chinese-subtitle",
        "-cn-sub",
        "-sub"
    )
    var changed: Boolean
    do {
        changed = false
        for (suffix in suffixes) {
            if (result.endsWith(suffix) && result.length > suffix.length) {
                result = result.removeSuffix(suffix).trimEnd('-')
                changed = true
                break
            }
        }
    } while (changed)
    return result
}

private fun hasVersionKeyword(text: String): Boolean {
    val lower = text.lowercase()
    return lower.contains("无码") ||
        lower.contains("無碼") ||
        lower.contains("有码") ||
        lower.contains("有碼") ||
        lower.contains("uncensored") ||
        lower.contains("censored") ||
        lower.contains("版本")
}

private fun resolveVersionLabel(
    anchorText: String,
    targetSlug: String,
    currentSlug: String
): String {
    val lowerRaw = anchorText.trim().lowercase()
    val lowerTarget = targetSlug.lowercase()
    return when {
        lowerRaw.contains("无码") || lowerRaw.contains("無碼") ||
            lowerRaw.contains("uncensored") ||
            lowerRaw.contains("leaked") ||
            lowerRaw.contains("leak") ||
            lowerTarget.endsWith("-uncensored-leaked") ||
            lowerTarget.endsWith("-uncensored-leak") ||
            lowerTarget.endsWith("-uncensored") ||
            lowerTarget.endsWith("-u") -> "123无码"
        lowerRaw.contains("有码") || lowerRaw.contains("有碼") ||
            (lowerRaw.contains("censored") && !lowerRaw.contains("uncensored")) -> "123有码"
        currentSlug.lowercase().contains("uncensored") &&
            !lowerTarget.contains("uncensored") -> "123有码"
        else -> "123有码"
    }
}
