package com.av123.video.data.repository

import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterSearchField
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.source.VideoSite
import com.av123.video.data.source.matchesExactActressName
import com.av123.video.data.source.parseActressSearchQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 某个分类列表页的当前状态：已加载视频、分页信息、加载中标记与错误信息。
 * 切换 tab 后保留，回到该 tab 时停留在原页码。
 */
data class CategoryPageState(
    val videos: List<Video> = emptyList(),
    /** 索引聚合页条目（类别/演员/发行/系列）；筛选 0 结果时可能为空，需结合 [isIndex] 判断 */
    val entries: List<IndexEntry> = emptyList(),
    val pagination: Pagination? = null,
    /** 页头声明的视频总数（.pagehead__count，如 361346）；非空时标题下显示副标题 */
    val totalCount: Int? = null,
    /** 页头 .pagehead__count 原文（如“36,558位女演员”），优先于数值格式化展示 */
    val totalCountText: String? = null,
    /** 当前路径是否为索引聚合页（类别/演员/发行/系列）；为 true 时 UI 渲染条目网格 */
    val isIndex: Boolean = false,
    /** 顶部筛选维度（类型/年份，或女演员页身高/罩杯/年龄/排序）；非空时 UI 显示筛选栏 */
    val filters: List<FilterGroup> = emptyList(),
    /** 筛选表单内的文本搜索框（女演员页 q 参数）；无则 null */
    val searchField: FilterSearchField? = null,
    /** 女演员个人页头部资料（.ahero）；仅 /cn/actresses/&lt;slug&gt; 视频流页非空 */
    val actressProfile: ActressProfile? = null,
    val page: Int = 1,
    val isLoading: Boolean = false,
    /**
     * 本状态来自磁盘缓存的时间戳；0 表示本会话内已由网络加载过。
     * 冷启动先用磁盘内容即时渲染，超过 [CategoryRepository.LIST_STALE_MS]
     * 未刷新则在进入栏目时后台静默刷新。
     */
    val diskCachedAt: Long = 0L,
    /** 最近一次加载错误（归一化类型）；无内容时整屏展示，有内容时由全局 Snackbar 提示 */
    val error: AppError? = null
)

/**
 * 分类与分栏列表页职责：按分类名 / 导航路径缓存页面状态，处理首屏加载、
 * 翻页、过期静默刷新与错误归一化；VideoRepository 只做兼容转发。
 */
class CategoryRepository(
    private val dataSource: VideoSite,
    private val scope: CoroutineScope,
    private val errorReporter: ErrorReporter,
    private val pageCacheStore: PageCacheStore
) {
    /** 各分类列表页状态（按分类名缓存，翻页/切 tab 后保留） */
    private val _categoryPages = MutableStateFlow<Map<String, CategoryPageState>>(emptyMap())
    val categoryPages: StateFlow<Map<String, CategoryPageState>> = _categoryPages.asStateFlow()

    /** 各分栏栏目列表页状态（按导航路径缓存，如 /cn/hot、/cn/11，翻页/返回后保留） */
    private val _channelPages = MutableStateFlow<Map<String, CategoryPageState>>(emptyMap())
    val channelPages: StateFlow<Map<String, CategoryPageState>> = _channelPages.asStateFlow()

    /** 在途加载任务去重：同一页请求复用；目标页码或筛选变化时取消旧任务，防止直接点末页被后台刷新吞掉 */
    private val inFlightLock = Any()
    private val inFlightCategories = ConcurrentHashMap<String, Pair<Int, Job>>()
    private val inFlightChannels =
        ConcurrentHashMap<String, Triple<Int, Map<String, String>, Job>>()

    /** 从冷启动缓存条目恢复各分类/栏目第一页到内存状态 */
    fun hydrate(entries: List<PageCacheEntity>) {
        val categories = mutableMapOf<String, CategoryPageState>()
        val channels = mutableMapOf<String, CategoryPageState>()
        entries.forEach { entity ->
            when {
                entity.cacheKey.startsWith(PageCacheStore.CAT_KEY_PREFIX) -> {
                    pageCacheStore.decodeList(entity.payloadJson)?.let { cached ->
                        val key = entity.cacheKey.removePrefix(PageCacheStore.CAT_KEY_PREFIX)
                        categories[key] = cached.toState(entity.cachedAt)
                    }
                }

                entity.cacheKey.startsWith(PageCacheStore.CH_KEY_PREFIX) -> {
                    pageCacheStore.decodeList(entity.payloadJson)?.let { cached ->
                        val key = entity.cacheKey.removePrefix(PageCacheStore.CH_KEY_PREFIX)
                        channels[key] = cached.toState(entity.cachedAt)
                    }
                }
            }
        }
        if (categories.isNotEmpty()) {
            _categoryPages.update { existing -> existing + categories }
        }
        if (channels.isNotEmpty()) {
            _channelPages.update { existing -> existing + channels }
        }
    }

    /**
     * 首次进入某分类时拉取其列表页第一页；已加载过则保留原状态
     * （停留在上次翻到的页码），不重复请求。
     * 若上次加载失败且没有可展示的视频，切回该 tab 时自动重试；
     * 状态来自冷启动磁盘缓存且已过期（[LIST_STALE_MS]）时，保留内容后台刷新第一页。
     */
    fun ensureCategoryLoaded(category: String) {
        val state = _categoryPages.value[category]
        when {
            state == null || (state.videos.isEmpty() && state.error != null) ->
                loadCategoryPage(category, page = state?.page ?: 1)

            state.diskCachedAt > 0L &&
                System.currentTimeMillis() - state.diskCachedAt > LIST_STALE_MS ->
                loadCategoryPage(category, page = 1)
        }
    }

    /**
     * 拉取某分类的指定页；加载期间保留已有视频列表，供 UI 显示顶部进度条而非整屏闪烁。
     * 返回加载任务，调用方可 join 等待完成（下拉刷新场景需要，不能靠观察 isLoading
     * 瞬时跳变判断结束——空页可能毫秒级返回，StateFlow 合并会丢掉中间状态）。
     */
    fun loadCategoryPage(category: String, page: Int): Job = synchronized(inFlightLock) {
        val current = inFlightCategories[category]
        if (current != null && current.second.isActive) {
            if (current.first == page) return@synchronized current.second
            current.second.cancel()
        }
        val job = launchCategoryPage(category, page)
        val entry = page to job
        inFlightCategories[category] = entry
        job.invokeOnCompletion { inFlightCategories.remove(category, entry) }
        job
    }

    private fun launchCategoryPage(category: String, page: Int): Job = scope.launch {
        _categoryPages.update { states ->
            states + (category to (states[category] ?: CategoryPageState())
                .copy(isLoading = true, error = null, page = page))
        }
        runCatchingCancellable { dataSource.fetchByCategory(category, page) }
            .onSuccess { result ->
                _categoryPages.update { states ->
                    // 与 loadChannelPage 保持同一套字段保留策略，
                    // 避免分类页将来出现筛选/演员资料时字段在翻页后被清空
                    val prev = states[category]
                    states + (category to CategoryPageState(
                        videos = result.videos,
                        entries = result.entries,
                        pagination = result.pagination,
                        totalCount = result.totalCount ?: prev?.totalCount,
                        totalCountText = result.totalCountText ?: prev?.totalCountText,
                        isIndex = result.isIndex || prev?.isIndex == true,
                        filters = result.filters.ifEmpty { prev?.filters.orEmpty() },
                        searchField = result.searchField ?: prev?.searchField,
                        actressProfile = result.actressProfile ?: prev?.actressProfile,
                        page = page,
                        isLoading = false
                    ))
                }
                // 仅第一页落盘：翻页结果不覆盖冷启动缓存
                if (page == 1) {
                    pageCacheStore.putList(
                        PageCacheStore.categoryKey(category),
                        label = null,
                        page = result
                    )
                }
            }
            .onFailure { e ->
                val error = AppError.from(e)
                DiagnosticsMetrics.recordLoadFailure(error.kind)
                var hadContent = false
                _categoryPages.update { states ->
                    val prev = states[category]
                    hadContent = prev?.videos?.isNotEmpty() == true
                    states + (category to (prev ?: CategoryPageState())
                        .copy(isLoading = false, error = error))
                }
                // 翻页失败但列表已有内容：错误态不可见，用全局 Snackbar 补提示
                if (hadContent) errorReporter.report(error)
            }
    }

    /**
     * 首次进入某分栏栏目时拉取其列表页第一页；已加载过则保留原状态
     * （停留在上次翻到的页码），不重复请求。加载失败且无内容时自动重试。
     * 状态来自冷启动磁盘缓存且已过期（[LIST_STALE_MS]）时，保留内容后台刷新第一页。
     */
    fun ensureChannelLoaded(path: String, label: String) {
        val state = _channelPages.value[path]
        when {
            state == null ||
                (state.videos.isEmpty() && state.entries.isEmpty() && state.error != null) ->
                loadChannelPage(path, label, page = state?.page ?: 1)

            state.diskCachedAt > 0L &&
                System.currentTimeMillis() - state.diskCachedAt > LIST_STALE_MS ->
                loadChannelPage(path, label, page = 1)
        }
    }

    /**
     * 拉取某分栏栏目的指定页；加载期间保留已有列表，供 UI 显示顶部进度条。
     * [queryParams] 为顶部筛选表单当前选中的查询参数（type/year/actress/sort 等），
     * 翻页时需带上当前筛选条件；切换筛选时调用方应把 page 重置为 1。
     * 返回加载任务，调用方可 join 等待完成（下拉刷新场景，不能靠观察 isLoading
     * 瞬时跳变判断结束——空页可能毫秒级返回，StateFlow 合并会丢掉中间状态）。
     */
    fun loadChannelPage(
        path: String,
        label: String,
        page: Int,
        queryParams: Map<String, String> = emptyMap()
    ): Job = synchronized(inFlightLock) {
        val current = inFlightChannels[path]
        if (current != null && current.third.isActive) {
            if (current.first == page && current.second == queryParams) return@synchronized current.third
            current.third.cancel()
        }
        val job = launchChannelPage(path, label, page, queryParams)
        val entry = Triple(page, queryParams, job)
        inFlightChannels[path] = entry
        job.invokeOnCompletion { inFlightChannels.remove(path, entry) }
        job
    }

    /**
     * 抓取栏目指定页；若直接跳转较大页码（常见于演员/标签页直接点最后一页）返回空列表或 404，
     * 说明站点申报的总页数高于实际非空末页，则先看服务端响应是否给出了更小 totalPages，
     * 再依次尝试前一页与有界二分回退，自动落到真实存在视频的最后一页并修正总页数。
     */
    private suspend fun fetchChannelPageWithEmptyTailFallback(
        path: String,
        label: String,
        requestedPage: Int,
        queryParams: Map<String, String>
    ): Pair<Int, com.av123.video.data.model.CategoryPage> {
        val firstResult = try {
            dataSource.fetchByPath(path, label, requestedPage, queryParams)
        } catch (e: HttpStatusException) {
            if (requestedPage > 1 && e.code == 404) null else throw e
        }
        if (firstResult != null && (requestedPage <= 1 || firstResult.isIndex || firstResult.videos.isNotEmpty())) {
            return requestedPage to firstResult
        }

        suspend fun fetchSafe(p: Int): com.av123.video.data.model.CategoryPage? = try {
            dataSource.fetchByPath(path, label, p, queryParams)
        } catch (c: CancellationException) {
            throw c
        } catch (e: HttpStatusException) {
            if (e.code == 404) null else throw e
        }

        fun normalizeAsLastPage(
            resolvedPage: Int,
            pageData: com.av123.video.data.model.CategoryPage
        ): Pair<Int, com.av123.video.data.model.CategoryPage> =
            resolvedPage to pageData.copy(
                pagination = Pagination(currentPage = resolvedPage, totalPages = resolvedPage)
            )

        // 1) 空响应本身若解析到更小的总页数，优先直接尝试该页
        val hintTotal = firstResult?.pagination?.totalPages
        if (hintTotal != null && hintTotal in 1 until requestedPage) {
            val hinted = fetchSafe(hintTotal)
            if (hinted != null && hinted.videos.isNotEmpty()) {
                return normalizeAsLastPage(hintTotal, hinted)
            }
        }

        // 2) 最常见偏差是总页数多算 1 页：先探测前一页
        val prevPage = requestedPage - 1
        val prevResult = fetchSafe(prevPage)
        if (prevResult != null && prevResult.videos.isNotEmpty()) {
            return normalizeAsLastPage(prevPage, prevResult)
        }

        // 3) 若站点大幅虚高或对深分页设限（prevPage 也为空），在 [1, prevPage - 1] 做有界二分查找最大非空页
        var low = 1
        var high = prevPage - 1
        var bestPage: Int? = null
        var bestResult: com.av123.video.data.model.CategoryPage? = null
        var probes = 0
        while (low <= high && probes < MAX_LAST_PAGE_PROBES) {
            probes++
            val mid = low + (high - low + 1) / 2
            val candidate = fetchSafe(mid)
            if (candidate != null && candidate.videos.isNotEmpty()) {
                bestPage = mid
                bestResult = candidate
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (bestPage != null && bestResult != null) {
            return normalizeAsLastPage(bestPage, bestResult)
        }

        return requestedPage to (firstResult ?: prevResult ?: com.av123.video.data.model.CategoryPage(emptyList()))
    }

    private suspend fun resolveChannelPage(
        path: String,
        label: String,
        requestedPage: Int,
        queryParams: Map<String, String>
    ): Pair<Int, com.av123.video.data.model.CategoryPage> {
        val searchKey = _channelPages.value[path]?.searchField?.key ?: DEFAULT_ACTRESS_SEARCH_KEY
        val rawQuery = queryParams[searchKey]
        val parsedQuery = rawQuery?.let(::parseActressSearchQuery)

        if (parsedQuery?.exactName != null) {
            return fetchExactMatchActresses(
                path = path,
                label = label,
                queryParams = queryParams + (searchKey to parsedQuery.serverQuery),
                exactName = parsedQuery.exactName
            )
        }

        // 若用户输入了孤立的 `=`/`＝`（剥离前缀后为空），去掉该无效查询词再交给服务端
        val sanitizedParams = if (parsedQuery != null && parsedQuery.serverQuery.isEmpty()) {
            queryParams - searchKey
        } else {
            queryParams
        }
        return fetchChannelPageWithEmptyTailFallback(path, label, requestedPage, sanitizedParams)
    }

    /**
     * 演员精准匹配（`=姓名`）：向站点提交剥离前缀后的关键词，并在需要时并发扫描后续分页，
     * 把完全同名的演员聚合成单页结果返回，避免只过滤第一页漏掉后页条目。
     */
    private suspend fun fetchExactMatchActresses(
        path: String,
        label: String,
        queryParams: Map<String, String>,
        exactName: String
    ): Pair<Int, com.av123.video.data.model.CategoryPage> {
        val firstResult = dataSource.fetchByPath(path, label, page = 1, params = queryParams)
        if (!firstResult.isIndex) {
            return 1 to firstResult
        }

        val matched = firstResult.entries
            .filter { matchesExactActressName(it.name, exactName) }
            .toMutableList()

        val totalPages = firstResult.pagination?.totalPages ?: 1
        if (totalPages > 1) {
            val scanLimit = minOf(totalPages, MAX_EXACT_MATCH_PAGES)
            for (batch in (2..scanLimit).chunked(EXACT_MATCH_CONCURRENCY)) {
                val batchResults = coroutineScope {
                    batch.map { candidatePage ->
                        async {
                            try {
                                candidatePage to dataSource.fetchByPath(
                                    path = path,
                                    label = label,
                                    page = candidatePage,
                                    params = queryParams
                                )
                            } catch (e: HttpStatusException) {
                                if (e.code == 404) candidatePage to null else throw e
                            }
                        }
                    }.awaitAll()
                }
                var hitEnd = false
                batchResults.sortedBy { it.first }.forEach { (_, pageData) ->
                    if (pageData == null || pageData.entries.isEmpty()) {
                        hitEnd = true
                    } else {
                        matched += pageData.entries.filter {
                            matchesExactActressName(it.name, exactName)
                        }
                    }
                }
                if (hitEnd) break
            }
        }

        val deduplicated = matched.distinctBy { it.path }
        return 1 to firstResult.copy(
            entries = deduplicated,
            pagination = null,
            totalCount = deduplicated.size,
            totalCountText = null
        )
    }

    private fun launchChannelPage(
        path: String,
        label: String,
        page: Int,
        queryParams: Map<String, String> = emptyMap()
    ): Job = scope.launch {
        _channelPages.update { states ->
            states + (path to (states[path] ?: CategoryPageState())
                .copy(isLoading = true, error = null, page = page))
        }
        runCatchingCancellable {
            resolveChannelPage(path, label, page, queryParams)
        }
            .onSuccess { (resolvedPage, result) ->
                _channelPages.update { states ->
                    val prev = states[path]
                    states + (path to CategoryPageState(
                        videos = result.videos,
                        entries = result.entries,
                        pagination = result.pagination,
                        // 个别页（翻页/筛选结果）未渲染 pagehead 时沿用上次总数，避免副标题闪动；
                        // 若本次明确给出了 totalCount（如精准匹配结果），不能再继承旧 totalCountText
                        totalCount = result.totalCount ?: prev?.totalCount,
                        totalCountText = when {
                            result.totalCountText != null -> result.totalCountText
                            result.totalCount != null -> null
                            else -> prev?.totalCountText
                        },
                        // 路径对应唯一页面形态，一旦识别为索引页后续翻页/筛选均保持
                        isIndex = result.isIndex || prev?.isIndex == true,
                        // 新结果有表单以新结果为准，兜底保留旧表单
                        // （极端情况下表单解析失败时筛选栏不至于闪没）
                        filters = result.filters.ifEmpty { prev?.filters.orEmpty() },
                        searchField = result.searchField ?: prev?.searchField,
                        // 翻页（如该演员第 2 页）通常不再渲染 .ahero，沿用首页资料避免头部闪没
                        actressProfile = result.actressProfile ?: prev?.actressProfile,
                        page = resolvedPage,
                        isLoading = false
                    ))
                }
                // 仅缓存无筛选参数的第一页；筛选/翻页结果不覆盖冷启动缓存
                if (resolvedPage == 1 && queryParams.isEmpty()) {
                    pageCacheStore.putList(
                        PageCacheStore.channelKey(path),
                        label = label,
                        page = result
                    )
                }
            }
            .onFailure { e ->
                val error = AppError.from(e)
                DiagnosticsMetrics.recordLoadFailure(error.kind)
                var hadContent = false
                _channelPages.update { states ->
                    val prev = states[path]
                    hadContent = prev?.let { it.videos.isNotEmpty() || it.entries.isNotEmpty() } == true
                    states + (path to (prev ?: CategoryPageState())
                        .copy(isLoading = false, error = error))
                }
                // 翻页/切换筛选失败但页面已有内容：保留筛选栏与旧列表，全局 Snackbar 轻提示，
                // 用户可直接改筛选条件或再次翻页，不会被困在错误页
                if (hadContent) errorReporter.report(error)
            }
    }

    /** 分类/栏目列表中的条目，供详情页先用列表数据即时渲染 */
    fun cachedVideo(videoId: String): Video? =
        _categoryPages.value.values.asSequence().flatMap { it.videos.asSequence() }
            .firstOrNull { it.id == videoId }
            ?: _channelPages.value.values.asSequence().flatMap { it.videos.asSequence() }
                .firstOrNull { it.id == videoId }

    companion object {
        /** 列表页第一页磁盘缓存有效期：超过后再次进入该栏目时后台刷新 */
        const val LIST_STALE_MS = 60L * 60_000L
        /** 末页为空时有界二分回退的最大探测次数 */
        private const val MAX_LAST_PAGE_PROBES = 8
        /** 精准匹配女演员时最多向前扫描的页数上限，避免高热单字耗尽请求 */
        private const val MAX_EXACT_MATCH_PAGES = 15
        /** 精准匹配跨页扫描的并发批次大小 */
        private const val EXACT_MATCH_CONCURRENCY = 4
        /** 女演员搜索框默认查询参数名 */
        private const val DEFAULT_ACTRESS_SEARCH_KEY = "q"
    }
}

/** 磁盘缓存载荷 -> 内存列表状态（标记 diskCachedAt，供过期后台刷新判断） */
private fun CachedListPage.toState(cachedAt: Long): CategoryPageState = CategoryPageState(
    videos = page.videos,
    entries = page.entries,
    pagination = page.pagination,
    totalCount = page.totalCount,
    totalCountText = page.totalCountText,
    isIndex = page.isIndex,
    filters = page.filters,
    searchField = page.searchField,
    actressProfile = page.actressProfile,
    page = 1,
    isLoading = false,
    diskCachedAt = cachedAt
)
