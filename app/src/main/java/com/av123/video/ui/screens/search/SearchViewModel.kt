package com.av123.video.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.repository.SearchHistoryRepository
import com.av123.video.data.repository.SearchState
import com.av123.video.data.repository.VideoRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val repository: VideoRepository,
    private val searchHistoryProvider: (workspaceId: String) -> SearchHistoryRepository,
    private val activeWorkspaceIdFlow: StateFlow<String> = MutableStateFlow(""),
    private val workspaceIds: List<String> = emptyList()
) : ViewModel() {

    /** 兼容旧单仓库构造（供单元测试与既有调用方使用） */
    constructor(
        repository: VideoRepository,
        searchHistoryRepository: SearchHistoryRepository
    ) : this(
        repository = repository,
        searchHistoryProvider = { searchHistoryRepository },
        activeWorkspaceIdFlow = MutableStateFlow(""),
        workspaceIds = listOf("")
    )

    init {
        repository.clearSearch()
        repository.switchSearchSite(repository.activeSiteId.value)
    }

    private val activeSearchHistoryRepository: SearchHistoryRepository
        get() = searchHistoryProvider(activeWorkspaceIdFlow.value)

    /** 搜索状态直接来自仓库：站点、关键词、结果列表、加载/错误标记 */
    val uiState: StateFlow<SearchState> = repository.searchState

    /**
     * 按空间 ID 分桶的搜索历史（供横滑分页各页独立读取自身历史，避免切站时闪现/突变）。
     */
    val historyByWorkspace: StateFlow<Map<String, List<String>>> = run {
        val ids = workspaceIds.distinct().ifEmpty { listOf(activeWorkspaceIdFlow.value) }
        val flows = ids.map { wsId ->
            searchHistoryProvider(wsId).keywords.map { wsId to it }
        }
        val combined = if (flows.isEmpty()) {
            flowOf(emptyMap())
        } else {
            combine(flows) { entries -> entries.toMap() }
        }
        combined.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyMap()
        )
    }

    /** 当前激活空间的搜索历史（最近搜索在前，最多 20 条），随激活空间自动切换 */
    val history: StateFlow<List<String>> = activeWorkspaceIdFlow
        .flatMapLatest { workspaceId -> searchHistoryProvider(workspaceId).keywords }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    fun switchSite(siteId: String) {
        repository.switchSearchSite(siteId)
    }

    /** 提交关键词搜索 */
    fun search(keyword: String, page: Int = 1) {
        val kw = keyword.trim()
        val state = repository.searchState.value
        if (kw.isBlank() || state.isLoading) return
        if (kw != state.keyword) {
            val targetRepo = activeSearchHistoryRepository
            viewModelScope.launch { targetRepo.add(kw) }
        }
        repository.search(kw, page, state.siteId)
    }

    /** 删除单条搜索历史（chip 尾部 X） */
    fun deleteHistory(keyword: String) {
        val targetRepo = activeSearchHistoryRepository
        viewModelScope.launch { targetRepo.delete(keyword) }
    }

    /** 清空全部搜索历史（弹窗确认后调用） */
    fun clearHistory() {
        val targetRepo = activeSearchHistoryRepository
        viewModelScope.launch { targetRepo.clear() }
    }

    /** 清空输入与搜索结果，回到初始引导页（点击搜索框 X 时调用） */
    fun clear() {
        repository.clearSearch()
    }
}
