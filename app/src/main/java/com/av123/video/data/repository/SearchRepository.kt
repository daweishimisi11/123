package com.av123.video.data.repository

import androidx.compose.runtime.Immutable
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 搜索页状态：站点、关键词、结果、分页、总数、加载与错误 */
@Immutable
data class SearchState(
    val keyword: String = "",
    val videos: List<Video> = emptyList(),
    val pagination: Pagination? = null,
    val page: Int = 1,
    val totalCount: Int? = null,
    val isLoading: Boolean = false,
    /** 最近一次搜索错误（归一化类型）；无结果时整屏展示，翻页失败由全局 Snackbar 提示 */
    val error: AppError? = null,
    val siteId: String = DEFAULT_SITE_ID
)

/** 搜索职责：多站点搜索状态与请求生命周期管理，VideoRepository 只做兼容转发 */
class SearchRepository(
    private val siteProvider: (siteId: String) -> VideoSite,
    private val scope: CoroutineScope,
    private val errorReporter: ErrorReporter,
    private val coverResolver: CrossSiteCoverResolver? = null,
    initialSiteId: String = DEFAULT_SITE_ID
) {
    constructor(
        dataSource: VideoSite,
        scope: CoroutineScope,
        errorReporter: ErrorReporter
    ) : this(
        siteProvider = { dataSource },
        scope = scope,
        errorReporter = errorReporter,
        coverResolver = null,
        initialSiteId = dataSource.siteId
    )

    private val _state = MutableStateFlow(SearchState(siteId = initialSiteId.ifBlank { DEFAULT_SITE_ID }))
    val state: StateFlow<SearchState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var coverJob: Job? = null
    private var inFlightSignature: Triple<String, String, Int>? = null

    fun switchSite(siteId: String, autoSearch: Boolean = true) {
        val targetSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val current = _state.value
        if (current.siteId == targetSite) return
        searchJob?.cancel()
        coverJob?.cancel()
        inFlightSignature = null
        if (current.keyword.isBlank() || !autoSearch) {
            _state.update { SearchState(siteId = targetSite) }
        } else {
            search(keyword = current.keyword, page = 1, siteId = targetSite)
        }
    }

    fun search(
        keyword: String,
        page: Int = 1,
        siteId: String = _state.value.siteId
    ) {
        val kw = keyword.trim()
        if (kw.isBlank()) return
        val targetSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val current = _state.value
        val isNewQuery = kw != current.keyword || targetSite != current.siteId
        val targetPage = if (isNewQuery) 1 else page.coerceAtLeast(1)
        val signature = Triple(targetSite, kw, targetPage)

        if (searchJob?.isActive == true) {
            if (inFlightSignature == signature) return
            searchJob?.cancel()
        }
        inFlightSignature = signature
        coverJob?.cancel()

        searchJob = scope.launch {
            _state.update {
                it.copy(
                    siteId = targetSite,
                    keyword = kw,
                    page = targetPage,
                    videos = if (isNewQuery) emptyList() else it.videos,
                    pagination = if (isNewQuery) null else it.pagination,
                    totalCount = if (isNewQuery) null else it.totalCount,
                    isLoading = true,
                    error = null
                )
            }
            runCatchingCancellable { siteProvider(targetSite).search(kw, targetPage) }
                .onSuccess { result ->
                    val preVideos = coverResolver?.let { resolver ->
                        runCatchingCancellable { resolver.applyCachedCovers(result.videos) }.getOrNull()
                    } ?: result.videos
                    _state.update {
                        it.copy(
                            siteId = targetSite,
                            videos = preVideos,
                            pagination = result.pagination,
                            totalCount = result.totalCount,
                            page = targetPage,
                            isLoading = false
                        )
                    }
                    scheduleCoverEnrichmentIfNeeded(targetSite, kw, targetPage, preVideos)
                }
                .onFailure { throwable ->
                    val error = AppError.from(throwable)
                    DiagnosticsMetrics.recordLoadFailure(error, siteId = targetSite)
                    var hadContent = false
                    _state.update {
                        hadContent = it.videos.isNotEmpty()
                        it.copy(isLoading = false, error = error)
                    }
                    if (hadContent) errorReporter.report(error)
                }
        }
    }

    private fun scheduleCoverEnrichmentIfNeeded(
        siteId: String,
        keyword: String,
        page: Int,
        videos: List<Video>
    ) {
        val resolver = coverResolver ?: return
        if (videos.isEmpty()) return
        coverJob = scope.launch {
            if (siteId == DEFAULT_SITE_ID) {
                resolver.cacheKnown123AvCovers(videos)
            }
            resolver.resolveCoverBatchProgressive(
                videos = videos,
                maxCount = 24,
                allowSearchFallback = true
            ) { partial ->
                _state.update { current ->
                    if (current.siteId == siteId && current.keyword == keyword && current.page == page) {
                        current.copy(videos = partial)
                    } else {
                        current
                    }
                }
            }
        }
    }

    suspend fun fetchSearchSuggestions(
        query: String,
        siteId: String = _state.value.siteId
    ): List<com.av123.video.data.source.SearchSuggestion> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val targetSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        return runCatchingCancellable {
            siteProvider(targetSite).fetchSearchSuggestions(clean)
        }.getOrDefault(emptyList())
    }

    fun clear() {
        searchJob?.cancel()
        coverJob?.cancel()
        inFlightSignature = null
        _state.update { SearchState(siteId = it.siteId) }
    }

    /** 搜索结果中的条目，供详情页先用列表数据即时渲染 */
    fun cachedVideo(videoId: String, siteId: String? = null): Video? =
        _state.value.videos.firstOrNull {
            it.id == videoId && (siteId.isNullOrBlank() || it.siteId == siteId)
        }
}
