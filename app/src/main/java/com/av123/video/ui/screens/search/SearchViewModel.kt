package com.av123.video.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.repository.SearchHistoryRepository
import com.av123.video.data.repository.SearchState
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.SearchSuggestion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SearchViewModel(
    private val repository: VideoRepository,
    private val searchHistoryRepository: SearchHistoryRepository
) : ViewModel() {

    init {
        repository.clearSearch()
        repository.switchSearchSite(repository.activeSiteId.value)
    }

    /** 搜索状态直接来自仓库：站点、关键词、结果列表、加载/错误标记 */
    val uiState: StateFlow<SearchState> = repository.searchState

    /** 全局统一搜索历史（主库单表，最近搜索在前，最多 100 条） */
    val history: StateFlow<List<String>> = searchHistoryRepository.keywords
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    private val _suggestions = MutableStateFlow<List<SearchSuggestion>>(emptyList())
    val suggestions: StateFlow<List<SearchSuggestion>> = _suggestions.asStateFlow()

    private val _suggestionsLoading = MutableStateFlow(false)
    val suggestionsLoading: StateFlow<Boolean> = _suggestionsLoading.asStateFlow()

    private var suggestionJob: Job? = null
    private var suggestionQuerySignature: String = ""

    fun switchSite(siteId: String, autoSearch: Boolean = true) {
        clearSuggestions()
        repository.switchSearchSite(siteId, autoSearch = autoSearch)
    }

    /** 输入变化时按需触发防抖搜索联想（仅支持联想的站点发起请求） */
    fun onQueryInputChanged(rawQuery: String, siteId: String = repository.searchState.value.siteId) {
        val clean = rawQuery.trim()
        val caps = repository.capabilitiesFor(siteId)
        if (!caps.supportsSearchSuggestions || clean.isEmpty()) {
            clearSuggestions()
            return
        }
        val signature = "$siteId|$clean"
        if (signature == suggestionQuerySignature &&
            (_suggestions.value.isNotEmpty() || _suggestionsLoading.value)
        ) {
            return
        }
        suggestionQuerySignature = signature
        suggestionJob?.cancel()
        suggestionJob = viewModelScope.launch {
            _suggestionsLoading.value = true
            delay(SUGGESTION_DEBOUNCE_MS)
            val result = repository.fetchSearchSuggestions(clean, siteId)
            if (suggestionQuerySignature == signature) {
                _suggestions.value = result
                _suggestionsLoading.value = false
            }
        }
    }

    fun clearSuggestions() {
        suggestionJob?.cancel()
        suggestionJob = null
        suggestionQuerySignature = ""
        _suggestions.value = emptyList()
        _suggestionsLoading.value = false
    }

    /** 提交关键词搜索 */
    fun search(keyword: String, page: Int = 1) {
        val kw = keyword.trim()
        val state = repository.searchState.value
        if (kw.isBlank() || state.isLoading) return
        clearSuggestions()
        if (kw != state.keyword) {
            viewModelScope.launch { searchHistoryRepository.add(kw) }
        }
        repository.search(kw, page, state.siteId)
    }

    /** 删除单条搜索历史（chip 尾部 X） */
    fun deleteHistory(keyword: String) {
        viewModelScope.launch { searchHistoryRepository.delete(keyword) }
    }

    /** 清空全部搜索历史（弹窗确认后调用） */
    fun clearHistory() {
        viewModelScope.launch { searchHistoryRepository.clear() }
    }

    /** 清空输入与搜索结果，回到初始引导页（点击搜索框 X 时调用） */
    fun clear() {
        clearSuggestions()
        repository.clearSearch()
    }

    private companion object {
        const val SUGGESTION_DEBOUNCE_MS = 250L
    }
}
