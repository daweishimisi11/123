package com.av123.video.ui.screens.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.net.AppError
import com.av123.video.data.repository.CategoryPageState
import com.av123.video.data.repository.SiteFeedState
import com.av123.video.data.repository.VideoRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class HomeUiState(
    val activeSiteId: String = DEFAULT_SITE_ID,
    val isLoading: Boolean = false,
    /** 已有内容时的下拉刷新（指示器用）；首屏加载走整屏 LoadingState */
    val isRefreshing: Boolean = false,
    val error: AppError? = null,
    val categories: List<CategoryFilter> = listOf(CategoryFilter.All),
    val selectedCategory: CategoryFilter = CategoryFilter.All,
    val feed: HomeFeed? = null,
    val categoryPages: Map<String, CategoryPageState> = emptyMap()
) {
    /** 当前分类的列表页状态（未发起过列表页请求时为 null，UI 回退到首页分组数据） */
    val categoryPageState: CategoryPageState?
        get() = selectedCategory.categoryKey?.let { categoryPages[it] }
}

/** 站点分类名 -> 类型化筛选；“全部”作为唯一哨兵，其余均为可加载的具名分类 */
private fun HomeFeed?.toCategoryFilters(): List<CategoryFilter> =
    this?.categories?.map { CategoryFilter.fromLabel(it) }?.distinct()
        ?: listOf(CategoryFilter.All)

class HomeViewModel(
    private val repository: VideoRepository
) : ViewModel() {

    private val selectedCategoryBySite = MutableStateFlow<Map<String, CategoryFilter>>(emptyMap())
    private val pullRefreshingSites = MutableStateFlow<Set<String>>(emptySet())
    private val _refreshFinishTicksBySite = MutableStateFlow<Map<String, Long>>(emptyMap())
    val refreshFinishTicksBySite: StateFlow<Map<String, Long>> = _refreshFinishTicksBySite

    val activeSiteId: StateFlow<String> = repository.activeSiteId

    val siteUiStates: StateFlow<Map<String, HomeUiState>> = combine(
        repository.activeSiteId,
        repository.siteFeedStates,
        repository.categoryPagesBySite,
        selectedCategoryBySite,
        pullRefreshingSites
    ) { activeSite, feedStates, categoryPagesMap, selectedCategories, pullingSites ->
        val allSiteIds = linkedSetOf<String>().apply {
            add(activeSite)
            addAll(feedStates.keys)
            addAll(categoryPagesMap.keys)
            addAll(selectedCategories.keys)
            addAll(pullingSites)
        }
        allSiteIds.associateWith { siteId ->
            buildSiteUiState(
                siteId = siteId,
                feedState = feedStates[siteId],
                categoryPages = categoryPagesMap[siteId].orEmpty(),
                selectedCategory = selectedCategories[siteId] ?: CategoryFilter.All,
                isPullRefreshing = siteId in pullingSites
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = mapOf(
            repository.activeSiteId.value to buildSiteUiState(
                siteId = repository.activeSiteId.value,
                feedState = repository.siteFeedStates.value[repository.activeSiteId.value]
                    ?: SiteFeedState(
                        feed = repository.feed.value,
                        isRefreshing = repository.isRefreshing.value,
                        error = repository.error.value
                    ),
                categoryPages = repository.categoryPages.value,
                selectedCategory = CategoryFilter.All,
                isPullRefreshing = false
            )
        )
    )

    val uiState: StateFlow<HomeUiState> = combine(
        repository.activeSiteId,
        siteUiStates
    ) { activeSite, states ->
        states[activeSite] ?: HomeUiState(activeSiteId = activeSite, isLoading = true)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = siteUiStates.value[repository.activeSiteId.value]
            ?: HomeUiState(activeSiteId = repository.activeSiteId.value, isLoading = true)
    )

    val refreshFinishTick: StateFlow<Long> = combine(
        repository.activeSiteId,
        _refreshFinishTicksBySite
    ) { activeSite, ticks ->
        ticks[activeSite] ?: 0L
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = 0L
    )

    fun selectCategory(
        category: CategoryFilter,
        siteId: String = repository.activeSiteId.value
    ) {
        val current = selectedCategoryBySite.value[siteId] ?: CategoryFilter.All
        if (current == category) return
        selectedCategoryBySite.update { it + (siteId to category) }
        category.categoryKey?.let { repository.ensureCategoryLoaded(it, siteId) }
    }

    /** 跳转到指定站点当前分类的指定页 */
    fun selectPage(
        page: Int,
        siteId: String = repository.activeSiteId.value
    ) {
        val category = (selectedCategoryBySite.value[siteId] ?: CategoryFilter.All)
            .categoryKey ?: return
        val sitePages = repository.categoryPagesBySite.value[siteId].orEmpty()
        val state = sitePages[category]
        val total = state?.pagination?.totalPages ?: return
        if (page in 1..total && page != state.page) {
            repository.loadCategoryPage(category, page, siteId)
        }
    }

    fun refresh(siteId: String = repository.activeSiteId.value) {
        if (siteId in pullRefreshingSites.value) return
        val category = (selectedCategoryBySite.value[siteId] ?: CategoryFilter.All).categoryKey
        val pageState = category?.let { repository.categoryPagesBySite.value[siteId]?.get(it) }
        val loadCategoryPage = category != null && pageState != null &&
            (pageState.videos.isNotEmpty() ||
                pageState.pagination != null ||
                pageState.error != null)
        val siteFeedRefreshing = repository.siteFeedStates.value[siteId]?.isRefreshing == true
        if (!loadCategoryPage && siteFeedRefreshing) return

        viewModelScope.launch {
            pullRefreshingSites.update { it + siteId }
            val start = System.currentTimeMillis()
            try {
                if (loadCategoryPage) {
                    repository.loadCategoryPage(category, pageState.page, siteId).join()
                } else {
                    repository.refresh(force = true, siteId = siteId)?.join()
                }
            } finally {
                val elapsed = System.currentTimeMillis() - start
                if (elapsed < MIN_REFRESH_INDICATOR_MS) {
                    delay(MIN_REFRESH_INDICATOR_MS - elapsed)
                }
                pullRefreshingSites.update { it - siteId }
                _refreshFinishTicksBySite.update { ticks ->
                    ticks + (siteId to ((ticks[siteId] ?: 0L) + 1L))
                }
            }
        }
    }

    private fun buildSiteUiState(
        siteId: String,
        feedState: SiteFeedState?,
        categoryPages: Map<String, CategoryPageState>,
        selectedCategory: CategoryFilter,
        isPullRefreshing: Boolean
    ): HomeUiState {
        val feed = feedState?.feed
        val filters = feed.toCategoryFilters()
        val effectiveCategory = if (selectedCategory in filters) selectedCategory else CategoryFilter.All
        return HomeUiState(
            activeSiteId = siteId,
            isLoading = feed == null && feedState?.error == null,
            isRefreshing = isPullRefreshing,
            error = feedState?.error,
            categories = filters,
            selectedCategory = effectiveCategory,
            feed = feed,
            categoryPages = categoryPages
        )
    }

    private companion object {
        const val MIN_REFRESH_INDICATOR_MS = 600L
    }
}
