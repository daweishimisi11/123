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

/** 收藏页聚合状态：收藏记录 + 收藏夹 + 每个视频所属的收藏夹 id 集合（含一次性分组索引） */
@Immutable
data class FavoritesUiState(
    val records: List<FavoriteRecord> = emptyList(),
    val groups: List<FavoriteGroup> = emptyList(),
    val memberships: Map<String, Set<Long>> = emptyMap(),
    /** 每个收藏夹最近一次加入的时间，总览卡片用它显示「3 天前」 */
    val groupLastAdded: Map<Long, Long> = emptyMap(),
    /** 每个收藏夹内 `storageKey -> addedAt`，用于夹内按加入时间倒序 */
    val groupAddedAtByKey: Map<Long, Map<String, Long>> = emptyMap(),
    /** 预计算：每个收藏夹内的视频列表（按 addedAt 倒序，同时间按 favoritedAt 倒序） */
    val groupRecords: Map<Long, List<FavoriteRecord>> = emptyMap(),
    /** 预计算：未分组的视频列表（按 favoritedAt 倒序） */
    val ungroupedRecords: List<FavoriteRecord> = emptyList(),
    /** 原始成员关系（含 addedAt），撤销删除/批量修改时用来还原收藏夹归属 */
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
        get() = ungroupedRecords.size

    /** 指定收藏夹内的收藏数 */
    fun groupCount(groupId: Long): Int =
        groupRecords[groupId]?.size ?: 0

    /**
     * 指定收藏夹内某视频的「最近时间」：优先取加入该收藏夹时间 addedAt，
     * 缺失时回退到收藏时间 favoritedAt。
     */
    fun recentTimestampInGroup(groupId: Long, record: FavoriteRecord): Long {
        val key = MediaStorageKeys.storageKey(record.video.siteId, record.video.id)
        return groupAddedAtByKey[groupId]?.get(key) ?: record.favoritedAt
    }

    /**
     * 指定收藏夹的预览记录（总览卡片封面用）：按加入该收藏夹时间倒序取前 [limit] 条
     */
    fun groupPreview(groupId: Long, limit: Int = 4): List<FavoriteRecord> =
        groupRecords[groupId].orEmpty().take(limit)

    /** 未分组的预览记录（总览卡片封面用）：按收藏时间倒序取前 [limit] 条 */
    fun ungroupedPreview(limit: Int = 8): List<FavoriteRecord> =
        ungroupedRecords.take(limit)

    /** 按筛选条件过滤后的收藏：收藏夹内按加入时间倒序，全部/未分组按收藏时间倒序 */
    fun filtered(filter: FavoritesFilter): List<FavoriteRecord> = when (filter) {
        FavoritesFilter.All -> records
        FavoritesFilter.Ungrouped -> ungroupedRecords
        is FavoritesFilter.Group -> groupRecords[filter.groupId].orEmpty()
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
        val recordsByKey = records.associateBy {
            MediaStorageKeys.storageKey(it.video.siteId, it.video.id)
        }
        val memberships = items
            .groupBy { MediaStorageKeys.storageKey(it.siteId, it.videoId) }
            .mapValues { (_, groupItems) -> groupItems.map { it.groupId }.toSet() }
        val groupLastAdded = items
            .groupBy { it.groupId }
            .mapValues { (_, groupItems) -> groupItems.maxOf { it.addedAt } }
        val groupAddedAtByKey = items
            .groupBy { it.groupId }
            .mapValues { (_, groupItems) ->
                groupItems.associate { item ->
                    MediaStorageKeys.storageKey(item.siteId, item.videoId) to item.addedAt
                }
            }
        val groupRecords = groupAddedAtByKey.mapValues { (_, addedByKey) ->
            addedByKey.entries
                .mapNotNull { (key, addedAt) ->
                    recordsByKey[key]?.let { record -> record to addedAt }
                }
                .sortedWith(
                    compareByDescending<Pair<FavoriteRecord, Long>> { it.second }
                        .thenByDescending { it.first.favoritedAt }
                )
                .map { it.first }
        }
        val ungroupedRecords = records.filter { record ->
            val key = MediaStorageKeys.storageKey(record.video.siteId, record.video.id)
            memberships[key].isNullOrEmpty()
        }
        FavoritesUiState(
            records = records,
            groups = groups,
            memberships = memberships,
            groupLastAdded = groupLastAdded,
            groupAddedAtByKey = groupAddedAtByKey,
            groupRecords = groupRecords,
            ungroupedRecords = ungroupedRecords,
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

    /** 把选中视频加入某收藏夹 */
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

    /** 从某收藏夹移出 */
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

    /** 批量多对多更新收藏夹归属（一次事务完成增删） */
    fun applyGroupMembershipChanges(
        storageKeys: Collection<String>,
        toAddGroupIds: Set<Long>,
        toRemoveGroupIds: Set<Long>
    ) {
        if (storageKeys.isEmpty() || (toAddGroupIds.isEmpty() && toRemoveGroupIds.isEmpty())) return
        viewModelScope.launch {
            favoriteRepository.applyGroupMembershipChanges(
                keys = storageKeys.map(MediaStorageKeys::parseStorageKey),
                toAddGroupIds = toAddGroupIds,
                toRemoveGroupIds = toRemoveGroupIds
            )
        }
    }

    /** 精确还原一组视频的收藏夹成员关系（用于批量修改后撤销） */
    fun restoreGroupMemberships(
        storageKeys: Collection<String>,
        previousGroupItems: List<FavoriteGroupItem>
    ) {
        if (storageKeys.isEmpty()) return
        viewModelScope.launch {
            val allGroupIds = uiState.value.groups.map { it.id }.toSet()
            val keys = storageKeys.map(MediaStorageKeys::parseStorageKey)
            favoriteRepository.applyGroupMembershipChanges(
                keys = keys,
                toAddGroupIds = emptySet(),
                toRemoveGroupIds = allGroupIds
            )
            val byGroup = previousGroupItems.groupBy { it.groupId }
            byGroup.forEach { (groupId, items) ->
                favoriteRepository.setGroupMembershipKeys(
                    groupId = groupId,
                    keys = items.map { it.compositeKey },
                    member = true
                )
            }
        }
    }
}
