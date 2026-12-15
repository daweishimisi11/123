package com.av123.video.ui.screens.favorites

import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.playback.MediaStorageKeys

internal fun favoriteStorageKey(record: FavoriteRecord): String =
    MediaStorageKeys.storageKey(record.video.siteId, record.video.id)

/** 可见项是否已全部选中；隐藏（被搜索过滤）的已选项不影响全选态 */
internal fun allVisibleFavoritesSelected(
    visibleKeys: Collection<String>,
    selectedIds: Set<String>
): Boolean = visibleKeys.isNotEmpty() && visibleKeys.all { it in selectedIds }

/** 切换“全选当前可见”：只增删可见键，保留被搜索过滤隐藏的已选项 */
internal fun toggleSelectAllVisible(
    visibleKeys: Collection<String>,
    selectedIds: Set<String>
): Set<String> {
    val keys = visibleKeys.toSet()
    if (keys.isEmpty()) return selectedIds
    return if (keys.all { it in selectedIds }) selectedIds - keys else selectedIds + keys
}

/** 当前筛选范围内所有已选记录（含被搜索隐藏的项），供删除后撤销完整恢复 */
internal fun selectedFavoriteRecordsInScope(
    scopedRecords: List<FavoriteRecord>,
    selectedIds: Set<String>
): List<FavoriteRecord> = scopedRecords.filter { favoriteStorageKey(it) in selectedIds }
