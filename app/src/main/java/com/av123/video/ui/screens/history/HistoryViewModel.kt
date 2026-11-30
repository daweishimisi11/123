package com.av123.video.ui.screens.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.repository.CacheManager
import com.av123.video.data.repository.HistoryRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HistoryViewModel(
    private val historyRepository: HistoryRepository,
    private val cacheManager: CacheManager? = null,
    private val onCacheChanged: () -> Unit = {}
) : ViewModel() {

    val records: StateFlow<List<WatchRecord>> = historyRepository.records
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    /** 全部日期累计观看时长；历史页汇总行 */
    val totalPlayMs: StateFlow<Long> = historyRepository.totalPlayMs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = 0L
        )

    fun clear() {
        viewModelScope.launch {
            val ids = historyRepository.getAllRecords().map { it.video.id }
            historyRepository.clear()
            ids.forEach { cacheManager?.clearUnlockedMediaVideo(it) }
            onCacheChanged()
        }
    }

    /** 删除单条记录并同步清理该影片未锁定的自动缓存 */
    fun delete(videoId: String) {
        viewModelScope.launch {
            historyRepository.delete(videoId)
            cacheManager?.clearUnlockedMediaVideo(videoId)
            onCacheChanged()
        }
    }

    /** 批量删除（多选删除）并同步清理对应影片未锁定的自动缓存 */
    fun delete(videoIds: Collection<String>) {
        if (videoIds.isEmpty()) return
        val ids = videoIds.toList()
        viewModelScope.launch {
            historyRepository.delete(ids)
            ids.forEach { cacheManager?.clearUnlockedMediaVideo(it) }
            onCacheChanged()
        }
    }
}
