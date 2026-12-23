package com.av123.video.ui.screens.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.repository.CacheManager
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HistoryViewModel(
    private val historyRepository: HistoryRepository,
    private val cacheManager: CacheManager? = null,
    private val onCacheChanged: () -> Unit = {},
    private val coverResolver: CrossSiteCoverResolver? = null
) : ViewModel() {

    val records: StateFlow<List<WatchRecord>> = combine(
        historyRepository.records,
        coverResolver?.mappingRevision ?: flowOf(0L)
    ) { list, _ ->
        val resolver = coverResolver ?: return@combine list
        val upgraded = runCatchingCancellable {
            resolver.applyCachedCovers(list.map { it.video })
        }.getOrNull() ?: return@combine list
        list.mapIndexed { idx, record ->
            val nextVideo = upgraded.getOrElse(idx) { record.video }
            if (nextVideo == record.video) record else record.copy(video = nextVideo)
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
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
            val storageKeys = historyRepository.getAllRecords()
                .map { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }
            historyRepository.clear()
            storageKeys.forEach { cacheManager?.clearUnlockedMediaVideo(it) }
            onCacheChanged()
        }
    }

    /** 删除单条记录并同步清理该影片未锁定的自动缓存（[storageKey] 由 `MediaStorageKeys.storageKey` 生成） */
    fun delete(storageKey: String) {
        val (siteId, videoId) = MediaStorageKeys.parseStorageKey(storageKey)
        viewModelScope.launch {
            historyRepository.delete(videoId, siteId)
            cacheManager?.clearUnlockedMediaVideo(storageKey)
            onCacheChanged()
        }
    }

    /** 批量删除（多选删除）并同步清理对应影片未锁定的自动缓存 */
    fun delete(storageKeys: Collection<String>) {
        if (storageKeys.isEmpty()) return
        val keys = storageKeys.toList()
        viewModelScope.launch {
            historyRepository.deleteKeys(keys.map(MediaStorageKeys::parseStorageKey))
            keys.forEach { cacheManager?.clearUnlockedMediaVideo(it) }
            onCacheChanged()
        }
    }
}
