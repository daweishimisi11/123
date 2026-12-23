package com.av123.video.ui.screens.favorites

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.data.repository.FavoriteGroupItem
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.GroupEditResult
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

/** 收藏页筛选条件：全部 / 未分组 / 指定收藏夹 */
@Immutable
sealed interface FavoritesFilter {
    data object All : FavoritesFilter
    data object Ungrouped : FavoritesFilter
    data class Group(val groupId: Long) : FavoritesFilter
}

/** 收藏页聚合状态：收藏记录 + 收藏夹 + 每个视频所属的收藏夹 id 集合 */
@Immutable
data class FavoritesUiState(
    val records: List<FavoriteRecord> = emptyList(),
    val groups: List<FavoriteGroup> = emptyList(),
    val memberships: Map<String, Set<Long>> = emptyMap(),
    /** 每个收藏夹最近一次加入的时间，总览卡片用它显示「3 天前」 */
    val groupLastAdded: Map<Long, Long> = emptyMap(),
    /** 原始成员关系（含 addedAt），撤销删除时用来还原收藏夹归属 */
    val groupItems: List<FavoriteGroupItem> = emptyList(),
    /** 首次数据库快照是否已到达，避免恢复子页时把初始空列表误判为收藏夹已删除 */
    val loaded: Boolean = false
) {
    /** 收藏夹最近添加时间；空收藏夹回退到创建时间 */
    fun lastAddedAt(groupId: Long): Long? = groupLastAdded[groupId]

    /** 全部收藏的最近收藏时间 */
    val totalLastFavoritedAt: Long?
        get() = records.firstOrNull()?.favoritedAt
    /** 未分组收藏数（不属于任何收藏夹） */
    val ungroupedCount: Int
        get() = records.count {
            val key = MediaStorageKeys.storageKey(it.video.siteId, it.video.id)
            key !in memberships || memberships[key]?.isEmpty() == true
        }

    /** 指定收藏夹内的收藏数 */
    fun groupCount(groupId: Long): Int =
        records.count {
            val key = MediaStorageKeys.storageKey(it.video.siteId, it.video.id)
            memberships[key]?.contains(groupId) == true
        }

    /**
     * 指定收藏夹的预览记录（总览卡片封面用）：按收藏时间倒序取前 [limit] 条，
     * 记录本身已按时间倒序，直接过滤切片即可
     */
    fun groupPreview(groupId: Long, limit: Int = 4): List<FavoriteRecord> =
        records.filter {
            val key = MediaStorageKeys.storageKey(it.video.siteId, it.video.id)
            memberships[key]?.contains(groupId) == true
        }.take(limit)

    /** 未分组的预览记录（总览卡片封面用）：按收藏时间倒序取前 [limit] 条 */
    fun ungroupedPreview(limit: Int = 8): List<FavoriteRecord> =
        filtered(FavoritesFilter.Ungrouped).take(limit)

    /** 按筛选条件过滤后的收藏（保持收藏时间倒序） */
    fun filtered(filter: FavoritesFilter): List<FavoriteRecord> = when (filter) {
        FavoritesFilter.All -> records
        FavoritesFilter.Ungrouped ->
            records.filter {
                val key = MediaStorageKeys.storageKey(it.video.siteId, it.video.id)
                memberships[key].isNullOrEmpty()
            }
        is FavoritesFilter.Group ->
            records.filter {
                val key = MediaStorageKeys.storageKey(it.video.siteId, it.video.id)
                memberships[key]?.contains(filter.groupId) == true
            }
    }
}

class FavoritesViewModel(
    private val favoriteRepository: FavoriteRepository,
    private val coverResolver: CrossSiteCoverResolver? = null
) : ViewModel() {

    val uiState: StateFlow<FavoritesUiState> = combine(
        favoriteRepository.favorites,
        favoriteRepository.groups,
        favoriteRepository.groupItems,
        coverResolver?.mappingRevision ?: flowOf(0L)
    ) { rawRecords, groups, items, _ ->
        val records = coverResolver?.let { resolver ->
            runCatchingCancellable {
                val upgraded = resolver.applyCachedCovers(rawRecords.map { it.video })
                rawRecords.mapIndexed { idx, record ->
                    val nextVideo = upgraded.getOrElse(idx) { record.video }
                    if (nextVideo == record.video) record else record.copy(video = nextVideo)
                }
            }.getOrNull()
        } ?: rawRecords
        val memberships = items
            .groupBy { MediaStorageKeys.storageKey(it.siteId, it.videoId) }
            .mapValues { (_, groupItems) -> groupItems.map { it.groupId }.toSet() }
        val groupLastAdded = items
            .groupBy { it.groupId }
            .mapValues { (_, groupItems) -> groupItems.maxOf { it.addedAt } }
        FavoritesUiState(
            records = records,
            groups = groups,
            memberships = memberships,
            groupLastAdded = groupLastAdded,
            groupItems = items,
            loaded = true
        )
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FavoritesUiState()
    )

    /** 批量取消收藏（[storageKeys] 为 `MediaCache.storageKey`） */
    fun delete(storageKeys: Collection<String>) {
        if (storageKeys.isEmpty()) return
        viewModelScope.launch {
            favoriteRepository.deleteKeys(storageKeys.map(MediaStorageKeys::parseStorageKey))
        }
    }

    /** 撤销删除：恢复记录 + 删除时被级联清掉的收藏夹归属 */
    fun restore(
        records: List<FavoriteRecord>,
        groupItems: List<FavoriteGroupItem> = emptyList()
    ) {
        viewModelScope.launch { favoriteRepository.restore(records, groupItems) }
    }

    fun clear() {
        viewModelScope.launch { favoriteRepository.clear() }
    }

    /** 新建收藏夹（挂起：弹窗需根据结果决定关闭还是提示重名） */
    suspend fun createGroupAndWait(name: String): GroupEditResult =
        favoriteRepository.createGroup(name)

    /** 重命名收藏夹（挂起版本，理由同 [createGroupAndWait]） */
    suspend fun renameGroupAndWait(groupId: Long, name: String): GroupEditResult =
        favoriteRepository.renameGroup(groupId, name)

    fun deleteGroup(groupId: Long) {
        viewModelScope.launch { favoriteRepository.deleteGroup(groupId) }
    }

    fun reorderGroups(orderedGroupIds: List<Long>) {
        viewModelScope.launch {
            favoriteRepository.reorderGroups(orderedGroupIds)
        }
    }

    /** 把选中视频加入某收藏夹（单选选择器确认后调用） */
    fun addToGroup(groupId: Long, storageKeys: Collection<String>) {
        if (storageKeys.isEmpty()) return
        viewModelScope.launch {
            favoriteRepository.setGroupMembershipKeys(
                groupId = groupId,
                keys = storageKeys.map(MediaStorageKeys::parseStorageKey),
                member = true
            )
        }
    }

    /** 从某收藏夹移出（加入收藏夹 Snackbar 的撤销路径） */
    fun removeFromGroup(groupId: Long, storageKeys: Collection<String>) {
        if (storageKeys.isEmpty()) return
        viewModelScope.launch {
            favoriteRepository.setGroupMembershipKeys(
                groupId = groupId,
                keys = storageKeys.map(MediaStorageKeys::parseStorageKey),
                member = false
            )
        }
    }
}
