package com.av123.video.data.source

import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.NavChannel
import com.av123.video.data.model.NavChannelGroup
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpClient
import com.av123.video.data.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 通用网页数据源：用 Jsoup 解析“列表页 + 详情页”形态的视频站（无官方 API）。
 *
 * 站点差异全部收敛在 [JsoupSiteConfig]：baseUrl、语言路径、CSS 选择器、
 * 区块标题关键字、分页/搜索路径。接入合法授权站点时只需改配置，解析逻辑不用动。
 *
 * 注意：Jsoup 不执行 JavaScript。若列表内容由前端 JS 动态渲染
 * （例如 `<template x-for="...">` 渲染的推荐区块），静态 HTML 中拿不到数据，
 * 这类站点需要改用 WebView 拦截接口，或直接调用其 JSON 接口。
 *
 * 播放地址通常不在详情页 HTML 里：播放器 iframe 嵌入页的 JS 才会发起真实
 * m3u8 请求，Jsoup 拿不到，由详情页的无头 WebView 加载拦截。
 */
class JsoupVideoDataSource(
    internal val config: JsoupSiteConfig = JsoupSiteConfig()
) : VideoDataSource {

    override val siteId: String get() = config.id
    override val configVersion: String get() = "${config.id}@${config.version}"

    internal val videoPathSlugRegex =
        Regex("""^(?:/[a-zA-Z]{2,5})?/${Regex.escape(config.videoPathSegment)}/([^/]+)$""")

    override suspend fun fetchHomeFeed(): HomeFeed = withContext(Dispatchers.IO) {
        val homeUrl = joinUrl(config.baseUrl, config.localePath)
        val hotRelativePath = buildHotSitePath()
        val (doc, hotDoc) = if (hotRelativePath.isNotBlank()) {
            coroutineScope {
                val homeDeferred = async { fetchDoc(homeUrl) }
                val hotDeferred = async {
                    runCatchingCancellable {
                        fetchDoc(joinUrl(config.baseUrl, hotRelativePath))
                    }.getOrNull()
                }
                homeDeferred.await() to hotDeferred.await()
            }
        } else {
            fetchDoc(homeUrl) to null
        }
        parseHomeDocument(doc, hotDoc)
    }

    private fun buildHotSitePath(): String {
        val path = config.hotPath.trim()
        if (path.isBlank()) return ""
        val locale = config.localePath.trimEnd('/')
        return if (locale.isNotBlank() && !path.startsWith("$locale/")) {
            "$locale/${path.trimStart('/')}"
        } else {
            "/" + path.trimStart('/')
        }
    }

    /** 首页文档解析（与网络请求分离，便于单元测试直接喂 HTML） */
    internal fun parseHomeDocument(doc: Document, hotDoc: Document? = null): HomeFeed {
        val featured = doc.select(config.featuredItem).mapNotNull { parseFeaturedItem(it) }

        val sections = doc.select(config.sectionSelector).map { sec ->
            val title = sec.selectFirst(config.sectionTitle)?.text()?.trim().orEmpty()
            val videos = sec.select(config.cardSelector).mapNotNull { parseCard(it, title) }
            // 区块右上角"查看全部 →"（如 <a class="section__all" href="/cn/new">），
            // 经 toSitePath 规范化为站点相对路径；外站链接/空锚点归一为空串
            val morePath = sec.selectFirst(config.sectionAll)
                ?.attr("href")
                .let { toSitePath(it.orEmpty()) }
            Section(title, videos, morePath)
        }

        val hotSection = sections.firstOrNull { it.matches(config.hotKeywords) }
        val latestSection = sections.firstOrNull { it.matches(config.latestKeywords) }

        val all = (featured + sections.flatMap { it.videos }).distinctBy { it.id }
        val hotPageVideos = hotDoc?.select(config.cardSelector)
            ?.mapNotNull { parseCard(it, "热门") }
            ?.distinctBy { it.id }
            .orEmpty()
        val hot = when {
            hotPageVideos.isNotEmpty() -> hotPageVideos.take(6)
            hotSection != null -> hotSection.videos.distinctBy { it.id }.take(6)
            else -> all.sortedByDescending { it.views }.take(6)
        }
        val hotMorePath = when {
            hotPageVideos.isNotEmpty() -> buildHotSitePath().ifBlank { hotSection?.morePath.orEmpty() }
            else -> hotSection?.morePath.orEmpty()
        }
        val latest = (latestSection?.videos?.distinctBy { it.id }
            ?: all.sortedByDescending { it.updatedAt })
            .take(8)

        return HomeFeed(
            categories = listOf("全部") + all.map { it.category }
                .filter { it.isNotBlank() }.distinct(),
            featured = featured,
            hot = hot,
            latest = latest,
            byCategory = all.groupBy { it.category },
            navGroups = parseNav(doc),
            hotMorePath = hotMorePath,
            latestMorePath = latestSection?.morePath.orEmpty(),
            siteId = config.id
        )
    }

    /**
     * 解析首页顶部导航 nav.nav（“分栏”数据来源）：
     * - 直链项（.nav__link 带真实 href，如 /cn/new、/cn/hot、/cn/recent）归入
     *   title=null 的“快捷入口”组；
     * - 下拉项（.dropdown 内有链接，如 趋势/类型/集合/业余/国内）各自成组，
     *   组名为 .nav__link 的文本，组内条目取下拉链接的文本与 href。
     * 下拉触发链接的 href 为 "#"，已跳过。
     */
    private fun parseNav(doc: Document): List<NavChannelGroup> {
        val nav = doc.selectFirst(config.navSelector) ?: return emptyList()
        val quick = mutableListOf<NavChannel>()
        val groups = mutableListOf<NavChannelGroup>()
        nav.select(config.navItem).forEach { item ->
            val link = item.selectFirst(config.navLink) ?: return@forEach
            val href = link.attr("href").trim()
            // ownText() 只取 <a> 自身文本（如“新 / 趋势”），不含下拉内的链接文字
            val title = link.ownText().trim()
            val dropdown = item.select(config.navDropdownLink).mapNotNull { a ->
                val h = a.attr("href").trim()
                val name = a.text().trim()
                if (h.isBlank() || h == "#" || name.isBlank()) null
                else NavChannel(name = name, path = h)
            }
            if (dropdown.isNotEmpty()) {
                groups.add(NavChannelGroup(title = title.ifBlank { "更多" }, channels = dropdown))
            } else if (href.isNotBlank() && href != "#") {
                quick.add(NavChannel(name = title.ifBlank { href }, path = href))
            }
        }
        return buildList {
            if (quick.isNotEmpty()) add(NavChannelGroup(title = null, channels = quick))
            addAll(groups)
        }
    }

    override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
        withContext(Dispatchers.IO) {
            val path = config.categoryPaths[category]
                ?: return@withContext CategoryPage(emptyList(), siteId = config.id)
            val url = buildListUrl(config.localePath + path, page, emptyMap())
            val (doc, finalPath) = fetchDocWithFinalUrl(url)
            parseCategoryDocument(doc, category, page).copy(finalRelativePath = finalPath)
        }

    /** 分类列表页文档解析（与网络请求分离，便于单元测试） */
    internal fun parseCategoryDocument(
        doc: Document,
        category: String,
        page: Int
    ): CategoryPage {
        val videos = doc.select(config.cardSelector).mapNotNull { parseCard(it, category) }
        return CategoryPage(videos = videos, pagination = parsePagination(doc, page), siteId = config.id)
    }

    /**
     * 分栏栏目列表页：path 已是含语言前缀的完整相对路径
     * （如 /cn/hot、/cn/all?sort=today、/cn/11），直接拼 baseUrl；
     * 分页参数按 path 是否已带查询串用 ?/& 拼接。
     *
     * 注意：部分栏目（集合下的类别/演员/制作商/系列）是“索引聚合页”，
     * 页面没有视频卡片，只有条目列表，此时返回 entries，由 UI 渲染条目，
     * 点击条目再进入其 path 的视频流。网页有四种条目结构：
     * .ggrid>a.gchip 网格条目（类别）、.slist>a.srow 排行行（系列）、
     * .agrid>.actress 演员卡（演员，带头像与视频/观看统计）、
     * .mgrid>a.mcard 制作商卡（制作商，带 logo 徽标与视频数）。
     */
    override suspend fun fetchByPath(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage =
        withContext(Dispatchers.IO) {
            val url = buildListUrl(path, page, params)
            val cleanSegment = path.substringBefore('?').trimEnd('/').substringAfterLast('/')
            val isActressIndex = cleanSegment.equals("actresses", ignoreCase = true)
            val jaActressUrl = when {
                page == 1 && extractActressSlugFromPath(path) != null ->
                    toJapaneseLocalePath(path.substringBefore('?'), config.localePath)
                        ?.let { joinUrl(config.baseUrl, it) }
                isActressIndex ->
                    toJapaneseLocaleUrl(url, config.baseUrl, config.localePath)
                else -> null
            }
            val (doc, finalPath, jaDoc) = if (jaActressUrl != null && !jaActressUrl.equals(url, ignoreCase = true)) {
                coroutineScope {
                    val mainDeferred = async { fetchDocWithFinalUrl(url) }
                    val jaDeferred = async { runCatchingCancellable { fetchDoc(jaActressUrl) }.getOrNull() }
                    val main = mainDeferred.await()
                    Triple(main.first, main.second, jaDeferred.await())
                }
            } else {
                val main = fetchDocWithFinalUrl(url)
                Triple(main.first, main.second, null)
            }
            parseChannelDocument(doc, label, page, jaDoc).copy(finalRelativePath = finalPath)
        }

    /** 仅抓主页面（不并发抓 `/ja/` 创作者页），用于仅需单页资料的头像/日文名补全 */
    override suspend fun fetchByPathMainOnly(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage =
        withContext(Dispatchers.IO) {
            val url = buildListUrl(path, page, params)
            val (doc, finalPath) = fetchDocWithFinalUrl(url)
            parseChannelDocument(doc, label, page, jaDoc = null).copy(finalRelativePath = finalPath)
        }

    /** 分栏栏目/索引聚合页文档解析（与网络请求分离，便于单元测试） */
    internal fun parseChannelDocument(
        doc: Document,
        label: String,
        page: Int,
        jaDoc: Document? = null
    ): CategoryPage {
        val entries = parseIndexEntries(doc)
            .ifEmpty { parseIndexRows(doc) }
            .ifEmpty { parseActresses(doc, jaDoc) }
            .ifEmpty { parseMakers(doc) }
        // 索引容器存在即按索引页处理：筛选 0 结果时条目为空但容器/表单仍在，
        // 不能误判成视频流页，否则筛选栏会消失、用户无法改回条件。
        // 但若页面同时含视频卡片（如演员视频流页带空的相关推荐容器），视频流优先。
        val hasIndexContainer =
            doc.selectFirst(config.indexGridSelector) != null ||
                doc.selectFirst(config.indexListSelector) != null ||
                doc.selectFirst(config.indexActressGridSelector) != null ||
                doc.selectFirst(config.indexMakerGridSelector) != null
        val isIndexPage = entries.isNotEmpty() ||
            (hasIndexContainer && doc.select(config.cardSelector).isEmpty())
        if (isIndexPage) {
            return CategoryPage(
                videos = emptyList(),
                entries = entries,
                pagination = parsePagination(doc, page),
                // 页头 .pagehead__count（如女演员页“36,558位女演员”）作标题副标题
                totalCount = parsePageheadCount(doc),
                totalCountText = parsePageheadCountText(doc),
                isIndex = true,
                // 女演员等索引页也带 form.filters（身高/罩杯/年龄/排序 + q 搜索框）
                filters = parseFilters(doc),
                searchField = parseFilterSearchField(doc),
                siteId = config.id
            )
        }
        val videos = doc.select(config.cardSelector).mapNotNull { parseCard(it, label) }
        return CategoryPage(
            videos = videos,
            pagination = parsePagination(doc, page),
            // 页头 .pagehead__count 声明的视频总数（如“361,346个视频”），作标题副标题
            totalCount = parsePageheadCount(doc),
            totalCountText = parsePageheadCountText(doc),
            // 视频流页才有筛选表单（form.filters），随视频列表一起返回
            filters = parseFilters(doc),
            // 女演员个人页（/cn/actresses/<slug>）顶部 .ahero 资料（含 /ja/ 补充的日文名）；非该页为 null
            actressProfile = parseActressProfile(doc, jaDoc),
            siteId = config.id
        )
    }

    /**
     * 构造栏目列表 URL：baseUrl + path 路径部分，查询参数按顺序合并
     * ① path 自带查询串（如 /cn/all?sort=today）② 筛选表单 [params]（同名覆盖）
     * ③ 分页 page>1 时追加；空值参数不下发（“全部”对应空串，网页也会被服务端忽略）。
     */
    private fun buildListUrl(path: String, page: Int, params: Map<String, String>): String {
        val basePath = path.substringBefore('?')
        val query = linkedMapOf<String, String>()
        // path 自带查询串（如 /cn/all?sort=today），page 始终由分页参数显式控制，先剔除；
        // 值先解码再统一编码，避免非 ASCII/空格/&/# 拼出非法 URL 或二次编码。
        path.substringAfter('?', "")
            .takeIf { it.isNotBlank() }
            ?.split('&')
            ?.forEach { pair ->
                val idx = pair.indexOf('=')
                val k = if (idx >= 0) pair.substring(0, idx) else pair
                val v = if (idx >= 0) pair.substring(idx + 1) else ""
                if (k.isNotBlank() && k != config.pageParam) {
                    query[decodeQueryComponent(k)] = decodeQueryComponent(v)
                }
            }
        params.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) query[k] = v }
        if (page > 1) query[config.pageParam] = page.toString()
        return buildString {
            append(joinUrl(config.baseUrl, basePath))
            if (query.isNotEmpty()) {
                append("?")
                append(query.entries.joinToString("&") { (k, v) ->
                    "${encodeQueryComponent(k)}=${encodeQueryComponent(v)}"
                })
            }
        }
    }

    /** 查询参数编码：筛选值/搜索词可能含中文、空格、& 等，必须转义后再拼 URL */
    private fun encodeQueryComponent(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    /** 查询参数解码：path 自带查询串已是百分号编码，先还原再统一编码，避免二次编码 */
    private fun decodeQueryComponent(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    /**
     * 详情页解析。详情链接直接使用列表卡片中 `<a class="card__cover" href="...">` 的 href：
     * 优先取列表条目保存的绝对地址（Jsoup absUrl，已处理中文/编码），
     * 其次 baseUrl + detailPath，最后才按 id 回退拼路径。
     *
     * 页面结构（watch 页）：
     * - 标题：.watch__title
     * - 播放配置：x-data="player(JSON.parse('[{'url':'...','name':'...'}]'), ...)"
     *   剧集数组给出集数与 iframe 播放页地址，url 的 poster 参数即封面海报；
     *   注意 url 是嵌入播放页而非 mp4/m3u8，ExoPlayer 不能直接播，真实流地址
     *   需由无头 WebView 加载该页拦截
     * - 统计：.watch__metaitem（发布时间 / 观看数）
     * - 详情：.watch__info-row 内 dt=字段名、dd=字段值（代码/类型/发布日期/演员/制作商/类别/标签）
     */
    override suspend fun fetchVideoDetail(reference: Video): VideoDetail = withContext(Dispatchers.IO) {
        val url = reference.sourcePageUrl.ifBlank {
            reference.detailPath.takeIf { it.isNotBlank() }?.let { joinUrl(config.baseUrl, it) }
        } ?: joinUrl(config.baseUrl, "${config.localePath}/${config.videoPathSegment}/${reference.id}")
        val jaUrl = toJapaneseLocaleUrl(url, config.baseUrl, config.localePath)
        // 网络错误直接向上抛出，由仓库归一化为 AppError（此前 runCatching 吞异常
        // 会让详情页无法区分“网络失败”与“页面无内容”，统一走仓库错误链路）；
        // 日文页为辅助信息，失败时静默降级为仅展示英文名。
        val (doc, jaDoc) = if (jaUrl != null && !jaUrl.equals(url, ignoreCase = true)) {
            coroutineScope {
                val mainDeferred = async { fetchDoc(url) }
                val jaDeferred = async { runCatchingCancellable { fetchDoc(jaUrl) }.getOrNull() }
                mainDeferred.await() to jaDeferred.await()
            }
        } else {
            fetchDoc(url) to null
        }
        parseDetailWithRelated(doc, reference, url, jaDoc)
    }

    override suspend fun fetchVideoDetailMainOnly(reference: Video): VideoDetail = withContext(Dispatchers.IO) {
        val url = reference.sourcePageUrl.ifBlank {
            reference.detailPath.takeIf { it.isNotBlank() }?.let { joinUrl(config.baseUrl, it) }
        } ?: joinUrl(config.baseUrl, "${config.localePath}/${config.videoPathSegment}/${reference.id}")
        val doc = fetchDoc(url)
        parseDetailWithRelated(doc, reference, url, jaDoc = null)
    }

    override suspend fun fetchVideoDetailLocale(reference: Video, locale: String): VideoDetail? =
        withContext(Dispatchers.IO) {
            val basePageUrl = reference.sourcePageUrl.ifBlank {
                reference.detailPath.takeIf { it.isNotBlank() }?.let { joinUrl(config.baseUrl, it) }
            } ?: joinUrl(config.baseUrl, "${config.localePath}/${config.videoPathSegment}/${reference.id}")
            val targetUrl = toLocaleUrl(basePageUrl, config.baseUrl, locale, config.localePath)
                ?: return@withContext null
            val localeDoc = runCatchingCancellable { fetchDoc(targetUrl) }.getOrNull()
                ?: return@withContext null
            parseDetailWithRelated(localeDoc, reference, targetUrl, jaDoc = null)
        }

    /**
     * 相关推荐解析（与网络请求分离，便于单元测试）：
     * WebView 渲染后回传的卡片 HTML（可能是多个 .card / a.vside 的 outerHTML 拼接片段，
     * 也可能是整页 HTML），以详情页地址为 baseUri 解析，口径见 selectRelatedCards。
     */
    internal fun parseRelatedHtml(html: String, baseUrlHint: String): List<Video> {
        if (html.isBlank()) return emptyList()
        return selectRelatedCards(Jsoup.parse(html, baseUrlHint))
    }

    /**
     * 取元素 style="background-image:url(...)" 中的图片地址：
     * 原样可能带引号/相对路径；相对地址以元素 baseUri 补全为绝对地址。
     */
    internal fun parseBackgroundImageUrl(el: Element?): String {
        val raw = extractCssBackgroundUrl(el?.attr("style"))
        if (raw.isBlank()) return ""
        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            return raw
        }
        val base = el?.baseUri().orEmpty()
        if (base.isBlank()) return raw
        return runCatching { java.net.URL(java.net.URL(base), raw).toString() }.getOrDefault(raw)
    }

    override suspend fun parseRelatedFromRenderedHtml(
        html: String,
        baseUrlHint: String
    ): List<Video> = withContext(Dispatchers.IO) {
        parseRelatedHtml(html, baseUrlHint)
    }

    /**
     * 搜索页解析，结构与分类列表页一致：
     * - URL：{baseUrl}{localePath}/search?keyword=<关键词>[&page=<页码>]
     * - 结果总数：.pagehead__count 文案（如“960个视频”），与当前页条数不同
     * - 分页：页脚 .pager 结构（与分类页同一套解析），检测不到则不显示换页组件
     */
    override suspend fun search(keyword: String, page: Int): CategoryPage =
        withContext(Dispatchers.IO) {
            val trimmed = keyword.trim()
            if (trimmed.isBlank()) return@withContext CategoryPage(emptyList(), siteId = config.id)
            // 无连字符紧凑编号（如 IPX589）改写为带连字符查询第 1 页并按标准 slug 过滤出所有版本
            val compactCode = resolveCompactCodeSearch(trimmed)
            val serverKeyword = compactCode?.first ?: trimmed
            val requestPage = if (compactCode != null) 1 else page
            val query = URLEncoder.encode(serverKeyword, "UTF-8")
            val url = buildString {
                append(joinUrl(config.baseUrl, config.localePath + config.searchPath))
                append("?").append(config.searchQueryParam).append("=").append(query)
                if (requestPage > 1) append("&").append(config.pageParam).append("=").append(requestPage)
            }
            parseSearchDocument(fetchDoc(url), requestPage, exactBaseSlug = compactCode?.second)
        }

    /** 搜索结果页文档解析（与网络请求分离，便于单元测试） */
    internal fun parseSearchDocument(
        doc: Document,
        page: Int,
        exactBaseSlug: String? = null
    ): CategoryPage {
        val parsedVideos = doc.select(config.cardSelector).mapNotNull { parseCard(it, "搜索") }
        if (!exactBaseSlug.isNullOrBlank()) {
            val filtered = parsedVideos.filter { video ->
                val idSlug = VideoCodeNormalizer.normalizeSlug(video.id)
                val codeSlug = VideoCodeNormalizer.normalizeSlug(video.code)
                idSlug == exactBaseSlug || codeSlug == exactBaseSlug
            }
            return CategoryPage(
                videos = filtered,
                pagination = null,
                totalCount = filtered.size,
                siteId = config.id
            )
        }
        return CategoryPage(
            videos = parsedVideos,
            pagination = parsePagination(doc, page),
            totalCount = parsePageheadCount(doc),
            siteId = config.id
        )
    }

    // -------- 列表解析 --------

    private fun parseFeaturedItem(el: Element): Video? {
        val link = el.selectFirst(config.featuredLink) ?: return null
        val href = link.attr("href")
        if (href.isBlank()) return null
        val slug = href.trim('/').substringAfterLast('/')
        return buildVideo(
            slug = slug,
            rawTitle = el.selectFirst(config.featuredTitle)?.text()?.trim().orEmpty(),
            category = "精选",
            cover = el.selectFirst(config.featuredImg)?.absUrl("src").orEmpty(),
            preview = "",
            href = href,
            absHref = link.absUrl("href"),
            durationText = el.selectFirst(config.featuredDuration)?.text(),
            viewsText = null,
            publishedAgo = null
        )
    }

    internal fun parseCard(el: Element, sectionTitle: String): Video? {
        // 详情链接以封面链接 <a class="card__cover" href="/cn/v/..."> 为准，标题链接兜底
        val coverLink = el.selectFirst(config.cardCoverLink)
        val titleLink = el.selectFirst(config.cardTitleLink)
        val link = coverLink ?: titleLink ?: return null
        val href = link.attr("href")
        if (href.isBlank()) return null
        val rawTitle = (titleLink?.text() ?: link.text()).trim()
        val slug = href.trim('/').substringAfterLast('/')
        val poster = el.selectFirst(config.cardPoster)
        val meta = el.selectFirst(config.cardMeta)
        return buildVideo(
            slug = slug,
            rawTitle = rawTitle,
            category = sectionTitle.ifBlank { "视频" },
            cover = el.selectFirst(config.cardImg)?.absUrl("src").orEmpty(),
            // data-preview 是 Alpine 模板字面量（首尾带反引号），且内容为隐式 mp4
            preview = poster?.let { parseAttrUrl(it, "data-preview") }.orEmpty(),
            href = href,
            absHref = link.absUrl("href"),
            durationText = el.selectFirst(config.cardDuration)?.text(),
            viewsText = el.selectFirst(config.cardViews)?.text(),
            publishedAgo = meta?.select("span")?.firstOrNull()?.text()
        )
    }

    internal fun buildVideo(
        slug: String,
        rawTitle: String,
        category: String,
        cover: String,
        preview: String,
        href: String,
        absHref: String,
        durationText: String?,
        viewsText: String?,
        publishedAgo: String?
    ): Video {
        // 列表标题常见形态：“CODE — 描述文字”，取破折号前的编号；取不到则用路径 slug
        val code = TITLE_CODE_REGEX.find(rawTitle)?.groupValues?.get(1)
        val resolvedId = slug.ifBlank { absHref.ifBlank { rawTitle.hashCode().toString() } }
        return VideoCodeNormalizer.normalizeVideoPresentation(
            Video(
                id = resolvedId,
                code = code ?: slug.uppercase(),
                title = rawTitle.ifBlank { slug },
                category = category,
                coverUrl = cover,
                previewUrl = preview,
                sourcePageUrl = absHref,
                detailPath = href,
                durationText = durationText?.trim().orEmpty(),
                views = parseViews(viewsText),
                viewsText = viewsText?.trim().orEmpty(),
                publishedAgo = publishedAgo?.trim().orEmpty(),
                updatedAt = parsePublishedAgo(publishedAgo) ?: System.currentTimeMillis(),
                siteId = config.id
            )
        )
    }

    /**
     * 取元素上的 URL 型属性并归一化：
     * 网页里 data-preview 等属性写的是 Alpine 模板字面量，属性值首尾带反引号
     * （data-preview="`https://.../preview.png`"），Jsoup 原样取出会含反引号，
     * 直接交给播放器会请求失败；先去掉首尾的反引号 / 引号 / 空白，
     * 相对地址再交 absUrl 按 baseUri 补全为绝对地址。
     */
    internal fun parseAttrUrl(el: Element, attr: String): String {
        val raw = el.attr(attr).trim().trim('`', '"', '\'')
        if (raw.isBlank()) return ""
        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            return raw
        }
        return el.absUrl(attr).trim().trim('`', '"', '\'')
    }

    /**
     * 抓取网页：HTTP 传输走统一 [com.av123.video.data.net.HttpClient]
     * （超时/重试/连接池），Jsoup 只负责把响应体解析成 DOM；
     * 传入 url 作为 baseUri，保证 DOM 内相对链接的 absUrl() 可解析为绝对地址。
     */
    private suspend fun fetchDoc(url: String): Document {
        val html = HttpClient.getString(
            url = url,
            headers = mapOf("User-Agent" to config.userAgent),
            timeoutMs = config.timeoutMs
        )
        return Jsoup.parse(html, url)
    }

    /** 主请求：透出重定向后的最终相对路径，供关注流聚合检测 301/302 收敛 */
    private suspend fun fetchDocWithFinalUrl(url: String): Pair<Document, String?> {
        val result = HttpClient.getStringWithFinalUrl(
            url = url,
            headers = mapOf("User-Agent" to config.userAgent),
            timeoutMs = config.timeoutMs
        )
        val finalPath = SiteUrls.pathAndQuery(result.finalUrl)
            .substringBefore('?')
            .takeIf { it.isNotBlank() }
        return Jsoup.parse(result.body, result.finalUrl.ifBlank { url }) to finalPath
    }

    /** baseUrl 与路径拼接，自动收拢首尾斜杠，避免出现 "site.com//cn/v/.." 双斜杠 */
    private fun joinUrl(base: String, path: String): String =
        base.trimEnd('/') + "/" + path.trimStart('/')

    /**
     * 把详情信息行胶囊的 href 规范化为站点相对路径（保留查询串），
     * 如 https://123av.com/cn/genres/11 → /cn/genres/11，供频道流直接抓取。
     * 相对路径原样返回；# / javascript: / 外站链接返回空串（不生成可点击胶囊）。
     */
    internal fun toSitePath(href: String): String {
        val raw = href.trim()
        if (raw.isBlank() || raw.startsWith("#") ||
            raw.startsWith("javascript:", ignoreCase = true)
        ) {
            return ""
        }
        if (!raw.startsWith("http://", ignoreCase = true) &&
            !raw.startsWith("https://", ignoreCase = true)
        ) {
            return raw
        }
        return runCatching {
            val siteHost = SiteUrls.host(config.baseUrl)
            if (!siteHost.isNullOrBlank() &&
                SiteUrls.host(raw).equals(siteHost, ignoreCase = true)
            ) {
                SiteUrls.pathAndQuery(raw)
            } else {
                ""
            }
        }.getOrDefault("")
    }

    /** 首页列表区块解析结果：标题、视频列表与“查看全部”相对路径 */
    private class Section(
        val title: String,
        val videos: List<Video>,
        /** 区块"查看全部"链接的相对路径，空串表示网页未提供 */
        val morePath: String = ""
    ) {
        fun matches(keywords: List<String>): Boolean =
            keywords.any { kw -> title.contains(kw, ignoreCase = true) }
    }

    companion object {
        internal val POSITIVE_INT_REGEX = Regex("""[\d,]+""")
        private val COMPACT_VIDEO_CODE_REGEX = Regex("""^([A-Za-z]{2,6})(\d{2,6})$""")
        private val TITLE_CODE_REGEX = Regex("""^([A-Za-z0-9][A-Za-z0-9\-]{1,45}?)\s*(?:[—–]|(?<=\s)-)\s*""")

        /**
         * 识别无连字符紧凑编号（如 `IPX589`、`SSIS001`，排除 `FC` 前缀），
         * 返回 `(发往站点的带连字符查询词, 用于本地过滤的标准 slug)`。
         */
        internal fun resolveCompactCodeSearch(keyword: String): Pair<String, String>? {
            val trimmed = keyword.trim()
            val match = COMPACT_VIDEO_CODE_REGEX.matchEntire(trimmed) ?: return null
            val prefix = match.groupValues[1]
            if (prefix.equals("fc", ignoreCase = true)) return null
            val digits = match.groupValues[2]
            val rewritten = "$prefix-$digits"
            val normalizedSlug = VideoCodeNormalizer.normalizeSlug(rewritten)
            if (normalizedSlug.isBlank()) return null
            return rewritten to normalizedSlug
        }
        private val VIEWS_NUM_REGEX = Regex("""[\d,.]+""")
        private val AGO_DAYS_ZH_REGEX = Regex("""(\d+)\s*天""")
        private val AGO_HOURS_ZH_REGEX = Regex("""(\d+)\s*小时""")
        private val AGO_MINS_ZH_REGEX = Regex("""(\d+)\s*分钟?""")
        private val AGO_SECS_ZH_REGEX = Regex("""(\d+)\s*秒""")
        private val AGO_DAYS_EN_REGEX = Regex("""(\d+)\s*days?""", RegexOption.IGNORE_CASE)
        private val AGO_HOURS_EN_REGEX = Regex("""(\d+)\s*hours?""", RegexOption.IGNORE_CASE)
        private val AGO_MINS_EN_REGEX =
            Regex("""(\d+)\s*(?:mins?|minutes?)""", RegexOption.IGNORE_CASE)

        /** "5.8K" -> 5800，"1.5M" -> 1500000，"1.2万" -> 12000，"1,234 次观看" -> 1234 */
        fun parseViews(text: String?): Long {
            val t = text?.trim().orEmpty()
            if (t.isBlank()) return 0L
            val num = VIEWS_NUM_REGEX.find(t)?.value?.replace(",", "")?.toDoubleOrNull()
                ?: return 0L
            return when {
                t.contains("万") -> (num * 10_000L).toLong()
                t.contains("M", ignoreCase = true) -> (num * 1_000_000L).toLong()
                t.contains("K", ignoreCase = true) || t.contains("千") -> (num * 1_000L).toLong()
                else -> num.toLong()
            }
        }

        /** 解析 "4 小时 27 分钟前" / "8 分钟前" / "2 days ago" 为时间戳；无法解析返回 null */
        fun parsePublishedAgo(text: String?): Long? {
            val t = text?.trim().orEmpty()
            if (t.isBlank()) return null
            var millis = 0L
            AGO_DAYS_ZH_REGEX.find(t)?.let {
                millis += (it.groupValues[1].toLongOrNull() ?: 0L) * 86_400_000L
            }
            AGO_HOURS_ZH_REGEX.find(t)?.let {
                millis += (it.groupValues[1].toLongOrNull() ?: 0L) * 3_600_000L
            }
            AGO_MINS_ZH_REGEX.find(t)?.let {
                millis += (it.groupValues[1].toLongOrNull() ?: 0L) * 60_000L
            }
            AGO_SECS_ZH_REGEX.find(t)?.let {
                millis += (it.groupValues[1].toLongOrNull() ?: 0L) * 1_000L
            }
            AGO_DAYS_EN_REGEX.find(t)?.let {
                millis += (it.groupValues[1].toLongOrNull() ?: 0L) * 86_400_000L
            }
            AGO_HOURS_EN_REGEX.find(t)?.let {
                millis += (it.groupValues[1].toLongOrNull() ?: 0L) * 3_600_000L
            }
            AGO_MINS_EN_REGEX.find(t)?.let {
                millis += (it.groupValues[1].toLongOrNull() ?: 0L) * 60_000L
            }
            return if (millis > 0L) System.currentTimeMillis() - millis else null
        }
    }
}
