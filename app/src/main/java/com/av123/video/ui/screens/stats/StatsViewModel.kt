package com.av123.video.ui.screens.stats

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.repository.WatchStats
import com.av123.video.data.repository.buildCombinedWatchStats
import com.av123.video.data.repository.buildWatchStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** 统计页视图范围：全部空间合并总览 / 当前空间单库明细 */
enum class StatsScope {
    ALL,
    CURRENT
}

/** 单个空间的统计快照（总览页「各空间明细」与当前空间切换使用） */
@Immutable
data class WorkspaceStatsSummary(
    val workspaceId: String,
    val stats: WatchStats
)

/** 观看统计页 UI 状态：[overview]/[current] 未就绪前 [loading] 为 true */
@Immutable
data class StatsUiState(
    val loading: Boolean = true,
    val overview: WatchStats? = null,
    val current: WatchStats? = null,
    val perWorkspace: List<WorkspaceStatsSummary> = emptyList()
)

/**
 * 观看统计 ViewModel：进入页面时并行聚合全部已存在空间的每日时长与历史快照，
 * 同时产出「全部空间总览」与「当前空间」两份结果；刷新动作重查。
 * 页面不是常驻高频页，无需对底层表做流式联动。
 */
class StatsViewModel(
    private val activeWorkspaceId: String,
    private val workspaceSourcesProvider: () -> List<Pair<String, HistoryRepository>>
) : ViewModel() {

    private val _uiState = MutableStateFlow(StatsUiState())
    val uiState: StateFlow<StatsUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        load()
    }

    fun refresh() = load()

    private fun load() {
        _uiState.value = _uiState.value.copy(loading = true)
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val next = withContext(Dispatchers.IO) {
                val today = LocalDate.now()
                val sources = workspaceSourcesProvider()
                coroutineScope {
                    val snapshots = sources.map { (workspaceId, repository) ->
                        async { repository.getWatchStatsSnapshot(workspaceId) }
                    }.awaitAll()
                    val perWorkspace = snapshots.map { snapshot ->
                        WorkspaceStatsSummary(
                            workspaceId = snapshot.workspaceId,
                            stats = buildWatchStats(snapshot.daily, snapshot.records, today)
                        )
                    }
                    val overview = buildCombinedWatchStats(snapshots, today)
                    val current = perWorkspace
                        .firstOrNull { it.workspaceId == activeWorkspaceId }
                        ?.stats
                        ?: buildWatchStats(emptyList(), emptyList(), today)
                    StatsUiState(
                        loading = false,
                        overview = overview,
                        current = current,
                        perWorkspace = perWorkspace
                    )
                }
            }
            _uiState.value = next
        }
    }
}
