package com.av123.video.ui.screens.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.net.AppError
import com.av123.video.data.repository.CategoryPageState
import com.av123.video.data.repository.VideoRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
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

    private val selectedCategory = MutableStateFlow<CategoryFilter>(CategoryFilter.All)
    private val _isPullRefreshing = MutableStateFlow(false)
    private val _refreshFinishTick = MutableStateFlow(0L)
    val refreshFinishTick: StateFlow<Long> = _refreshFinishTick

    init {
        viewModelScope.launch {
            var lastSite = repository.activeSiteId.value
            repository.activeSiteId.collect { site ->
                if (site != lastSite) {
                    lastSite = site
                    selectedCategory.value = CategoryFilter.All
                }
            }
        }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        repository.activeSiteId,
        repository.feed,
        repository.isRefreshing,
        repository.error,
        selectedCategory,
        repository.categoryPages
    ) { values ->
        val siteId = values[0] as String
        val feed = values[1] as HomeFeed?
        val refreshing = values[2] as Boolean
        val error = values[3] as AppError?
        val category = values[4] as CategoryFilter
        @Suppress("UNCHECKED_CAST")
        val categoryPages = values[5] as Map<String, CategoryPageState>
        val filters = feed.toCategoryFilters()
        val effectiveCategory = if (category in filters) category else CategoryFilter.All
        HomeUiState(
            activeSiteId = siteId,
            isLoading = refreshing && feed == null,
            error = error,
            categories = filters,
            selectedCategory = effectiveCategory,
            feed = feed,
            categoryPages = categoryPages
        )
    }.combine(_isPullRefreshing) { state, pulling ->
        state.copy(isRefreshing = pulling)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState(
            activeSiteId = repository.activeSiteId.value,
            isLoading = repository.feed.value == null,
            categories = repository.feed.value.toCategoryFilters(),
            feed = repository.feed.value,
            categoryPages = repository.categoryPages.value
        )
    )

    fun selectCategory(category: CategoryFilter) {
        if (selectedCategory.value == category) return
        selectedCategory.value = category
        val siteId = repository.activeSiteId.value
        category.categoryKey?.let { repository.ensureCategoryLoaded(it, siteId) }
    }

    /** 跳转到当前分类的指定页 */
    fun selectPage(page: Int) {
        val category = selectedCategory.value.categoryKey ?: return
        val siteId = repository.activeSiteId.value
        val state = repository.categoryPages.value[category]
        val total = state?.pagination?.totalPages ?: return
        if (page in 1..total && page != state.page) {
            repository.loadCategoryPage(category, page, siteId)
        }
    }

    fun refresh() {
        if (_isPullRefreshing.value) return
        val siteId = repository.activeSiteId.value
        val category = selectedCategory.value.categoryKey
        val pageState = category?.let { repository.categoryPages.value[it] }
        val loadCategoryPage = category != null && pageState != null &&
            (pageState.videos.isNotEmpty() ||
                pageState.pagination != null ||
                pageState.error != null)
        if (!loadCategoryPage && repository.isRefreshing.value) return

        viewModelScope.launch {
            _isPullRefreshing.value = true
            val start = System.currentTimeMillis()
            try {
                if (loadCategoryPage) {
                    repository.loadCategoryPage(category, pageState!!.page, siteId).join()
                } else {
                    repository.refresh(force = true, siteId = siteId)?.join()
                }
            } finally {
                val elapsed = System.currentTimeMillis() - start
                if (elapsed < MIN_REFRESH_INDICATOR_MS) {
                    delay(MIN_REFRESH_INDICATOR_MS - elapsed)
                }
                _isPullRefreshing.value = false
                _refreshFinishTick.value++
            }
        }
    }

    private companion object {
        const val MIN_REFRESH_INDICATOR_MS = 600L
    }
}
