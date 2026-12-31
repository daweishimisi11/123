package com.av123.video.data.repository

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.DbTransactionRunner
import com.av123.video.data.db.FavoriteDao
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupDao
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.model.Video
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class FavoriteGroup(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val sortOrder: Int = 0
)

data class FavoriteGroupItem(
    val groupId: Long,
    val videoId: String,
    val addedAt: Long,
    val siteId: String = DEFAULT_SITE_ID
) {
    val compositeKey: Pair<String, String>
        get() = siteId.ifBlank { DEFAULT_SITE_ID } to videoId
}

const val MAX_FAVORITE_GROUPS = 100
const val MAX_FAVORITE_GROUP_NAME_LENGTH = 30

sealed interface GroupEditResult {
    data class Success(val group: FavoriteGroup) : GroupEditResult
    data object DuplicateName : GroupEditResult
    data object LimitReached : GroupEditResult
}

/**
 * 收藏仓库：按 `(siteId, videoId)` 复合主键持久化，支持双站独立收藏与收藏夹管理。
 */
class FavoriteRepository(
    private val favoriteDao: FavoriteDao,
    private val groupDao: FavoriteGroupDao,
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct
) {

    val favorites: Flow<List<FavoriteRecord>> =
        favoriteDao.observeAll().map { entities -> entities.map { it.toRecord() } }

    val favoriteCount: Flow<Int> =
        favoriteDao.observeCount().distinctUntilChanged()

    /** 已收藏的 `(siteId, videoId)` 复合键集合 */
    val favoriteKeys: Flow<Set<Pair<String, String>>> =
        favoriteDao.observeAll().map { entities ->
            entities.map { it.siteId.ifBlank { DEFAULT_SITE_ID } to it.videoId }.toSet()
        }

    /** 兼容旧单站调用的 id 集合 */
    val favoriteIds: Flow<Set<String>> =
        favoriteDao.observeAll().map { entities -> entities.map { it.videoId }.toSet() }

    suspend fun isFavorite(
        videoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): Boolean = favoriteDao.observeIsFavorite(
        siteId = siteId.trim().ifBlank { DEFAULT_SITE_ID },
        videoId = videoId
    ).first() != null

    suspend fun add(video: Video) {
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val normalized = if (video.siteId == siteId) video else video.copy(siteId = siteId)
        favoriteDao.insertIfAbsent(
            FavoriteEntity(
                siteId = siteId,
                videoId = normalized.id,
                videoJson = normalized.toJson(),
                favoritedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun remove(videoId: String, siteId: String = DEFAULT_SITE_ID) {
        favoriteDao.delete(siteId.trim().ifBlank { DEFAULT_SITE_ID }, videoId)
    }

    suspend fun delete(videoIds: Collection<String>, siteId: String = DEFAULT_SITE_ID) {
        if (videoIds.isNotEmpty()) {
            favoriteDao.delete(siteId.trim().ifBlank { DEFAULT_SITE_ID }, videoIds)
        }
    }

    suspend fun deleteKeys(keys: Collection<Pair<String, String>>) {
        if (keys.isNotEmpty()) {
            favoriteDao.deleteKeys(keys.map { it.first.ifBlank { DEFAULT_SITE_ID } to it.second })
        }
    }

    suspend fun restore(
        records: List<FavoriteRecord>,
        groupItems: List<FavoriteGroupItem> = emptyList()
    ) {
        if (records.isEmpty()) return
        val favoriteEntities = records.map { record ->
            val siteId = record.video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
            val normalized = if (record.video.siteId == siteId) record.video else record.video.copy(siteId = siteId)
            FavoriteEntity(
                siteId = siteId,
                videoId = normalized.id,
                videoJson = normalized.toJson(),
                favoritedAt = record.favoritedAt
            )
        }
        val groupItemEntities = groupItems.map {
            FavoriteGroupItemEntity(
                groupId = it.groupId,
                siteId = it.siteId.ifBlank { DEFAULT_SITE_ID },
                videoId = it.videoId,
                addedAt = it.addedAt
            )
        }
        transactionRunner.run {
            favoriteDao.upsertAll(favoriteEntities)
            if (groupItemEntities.isNotEmpty()) {
                groupDao.upsertItems(groupItemEntities)
            }
        }
    }

    suspend fun clear() {
        favoriteDao.clear()
    }

    /** 读取当前空间全部收藏记录快照（用于批量导入建立本地索引） */
    suspend fun getRecordsSnapshot(): List<FavoriteRecord> =
        favoriteDao.getAll().map { it.toRecord() }

    /** 读取指定收藏夹当前全部成员关系快照 */
    suspend fun getGroupItemsSnapshot(groupId: Long): List<FavoriteGroupItem> =
        groupDao.getAllItems()
            .asSequence()
            .filter { it.groupId == groupId }
            .map {
                FavoriteGroupItem(
                    groupId = it.groupId,
                    videoId = it.videoId,
                    addedAt = it.addedAt,
                    siteId = it.siteId.ifBlank { DEFAULT_SITE_ID }
                )
            }
            .toList()

    /**
     * 批量导入专用原子入库：
     * - 确保 [newVideo] 存在于全局收藏表中（已存在则保留原收藏记录与时间）；
     * - 仅在目标 [groupId] 内移除 [removeKeys]（不删除全局收藏及其他收藏夹中的旧版本）；
     * - 写入新成员关系并指定 [addedAt] 以保持导入列表顺序。
     */
    suspend fun replaceInGroupForImport(
        groupId: Long,
        newVideo: Video,
        removeKeys: Collection<Pair<String, String>>,
        addedAt: Long
    ) {
        val siteId = newVideo.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val normalized = if (newVideo.siteId == siteId) newVideo else newVideo.copy(siteId = siteId)
        val filteredRemove = removeKeys
            .map { it.first.trim().ifBlank { DEFAULT_SITE_ID } to it.second }
            .filter { it != (siteId to normalized.id) }
            .distinct()
        transactionRunner.run {
            favoriteDao.insertIfAbsent(
                FavoriteEntity(
                    siteId = siteId,
                    videoId = normalized.id,
                    videoJson = normalized.toJson(),
                    favoritedAt = addedAt
                )
            )
            if (filteredRemove.isNotEmpty()) {
                groupDao.removeItems(groupId, filteredRemove)
            }
            groupDao.upsertItems(
                listOf(
                    FavoriteGroupItemEntity(
                        groupId = groupId,
                        siteId = siteId,
                        videoId = normalized.id,
                        addedAt = addedAt
                    )
                )
            )
        }
    }

    val groups: Flow<List<FavoriteGroup>> =
        groupDao.observeGroups().map { entities ->
            entities.map { FavoriteGroup(it.groupId, it.name, it.createdAt, it.sortOrder) }
        }

    val groupItems: Flow<List<FavoriteGroupItem>> =
        groupDao.observeItems().map { entities ->
            entities.map {
                FavoriteGroupItem(
                    groupId = it.groupId,
                    videoId = it.videoId,
                    addedAt = it.addedAt,
                    siteId = it.siteId.ifBlank { DEFAULT_SITE_ID }
                )
            }
        }

    suspend fun createGroup(rawName: String): GroupEditResult {
        val name = rawName.trim().take(MAX_FAVORITE_GROUP_NAME_LENGTH)
        if (name.isBlank()) return GroupEditResult.DuplicateName
        if (groupDao.count() >= MAX_FAVORITE_GROUPS) return GroupEditResult.LimitReached
        if (groupDao.findByName(name) != null) return GroupEditResult.DuplicateName
        val id = groupDao.insert(
            FavoriteGroupEntity(
                name = name,
                createdAt = System.currentTimeMillis(),
                sortOrder = groupDao.nextSortOrder()
            )
        )
        val entity = if (id >= 0) groupDao.get(id) else groupDao.findByName(name)
        return if (entity != null) {
            GroupEditResult.Success(
                FavoriteGroup(entity.groupId, entity.name, entity.createdAt, entity.sortOrder)
            )
        } else {
            GroupEditResult.DuplicateName
        }
    }

    suspend fun renameGroup(groupId: Long, rawName: String): GroupEditResult {
        val name = rawName.trim().take(MAX_FAVORITE_GROUP_NAME_LENGTH)
        if (name.isBlank()) return GroupEditResult.DuplicateName
        val existing = groupDao.findByName(name)
        if (existing != null && existing.groupId != groupId) {
            return GroupEditResult.DuplicateName
        }
        groupDao.rename(groupId, name)
        val entity = groupDao.get(groupId)
        return if (entity != null) {
            GroupEditResult.Success(
                FavoriteGroup(entity.groupId, entity.name, entity.createdAt, entity.sortOrder)
            )
        } else {
            GroupEditResult.DuplicateName
        }
    }

    /**
     * 按拖拽后的完整顺序写回收藏夹显示位次。
     * [orderedGroupIds] 必须与现有收藏夹集合完全一致（不重不漏），否则拒绝写入；
     * 位次统一写回 0..n-1 连续值，兼容历史重复/空洞值。顺序未变化时返回 false。
     */
    suspend fun reorderGroups(orderedGroupIds: List<Long>): Boolean {
        val existing = groupDao.getAll()
        if (orderedGroupIds.size != existing.size) return false
        if (orderedGroupIds.toSet() != existing.map { it.groupId }.toSet()) return false
        if (orderedGroupIds == existing.map { it.groupId }) return false
        groupDao.updateGroupOrder(
            groupIds = orderedGroupIds,
            sortOrders = orderedGroupIds.indices.toList()
        )
        return true
    }

    suspend fun deleteGroup(groupId: Long) {
        groupDao.delete(groupId)
    }

    suspend fun setGroupMembership(
        groupId: Long,
        videoIds: Collection<String>,
        member: Boolean,
        siteId: String = DEFAULT_SITE_ID
    ) {
        val normalizedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        setGroupMembershipKeys(
            groupId = groupId,
            keys = videoIds.map { normalizedSite to it },
            member = member
        )
    }

    suspend fun setGroupMembershipKeys(
        groupId: Long,
        keys: Collection<Pair<String, String>>,
        member: Boolean
    ) {
        if (keys.isEmpty()) return
        val normalizedKeys = keys.map { it.first.trim().ifBlank { DEFAULT_SITE_ID } to it.second }
        if (member) {
            val now = System.currentTimeMillis()
            groupDao.upsertItems(
                normalizedKeys.map { (siteId, videoId) ->
                    FavoriteGroupItemEntity(
                        groupId = groupId,
                        siteId = siteId,
                        videoId = videoId,
                        addedAt = now
                    )
                }
            )
        } else {
            groupDao.removeItems(groupId, normalizedKeys)
        }
    }

    suspend fun applyGroupMembershipChanges(
        keys: Collection<Pair<String, String>>,
        toAddGroupIds: Set<Long>,
        toRemoveGroupIds: Set<Long>
    ) {
        if (keys.isEmpty() || (toAddGroupIds.isEmpty() && toRemoveGroupIds.isEmpty())) return
        val normalizedKeys = keys.map { it.first.trim().ifBlank { DEFAULT_SITE_ID } to it.second }
        transactionRunner.run {
            toRemoveGroupIds.forEach { groupId ->
                groupDao.removeItems(groupId, normalizedKeys)
            }
            if (toAddGroupIds.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val entities = buildList {
                    toAddGroupIds.forEach { groupId ->
                        normalizedKeys.forEach { (siteId, videoId) ->
                            add(
                                FavoriteGroupItemEntity(
                                    groupId = groupId,
                                    siteId = siteId,
                                    videoId = videoId,
                                    addedAt = now
                                )
                            )
                        }
                    }
                }
                groupDao.upsertItems(entities)
            }
        }
    }

    suspend fun replaceVideoGroups(
        videoId: String,
        targetGroupIds: Set<Long>,
        siteId: String = DEFAULT_SITE_ID
    ) {
        val normalizedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        transactionRunner.run {
            val currentIds = groupDao.getAllItems()
                .asSequence()
                .filter { it.videoId == videoId && it.siteId.ifBlank { DEFAULT_SITE_ID } == normalizedSite }
                .map { it.groupId }
                .toSet()
            val toRemove = currentIds - targetGroupIds
            val toAdd = targetGroupIds - currentIds
            toRemove.forEach { groupId ->
                groupDao.removeItems(groupId, listOf(normalizedSite to videoId))
            }
            if (toAdd.isNotEmpty()) {
                val now = System.currentTimeMillis()
                groupDao.upsertItems(
                    toAdd.map { groupId ->
                        FavoriteGroupItemEntity(
                            groupId = groupId,
                            siteId = normalizedSite,
                            videoId = videoId,
                            addedAt = now
                        )
                    }
                )
            }
        }
    }
}

internal fun FavoriteEntity.toRecord(): FavoriteRecord {
    val decoded = runCatching {
        AppJson.decodeFromString(Video.serializer(), videoJson)
    }.getOrNull() ?: Video(id = videoId, title = videoId, category = "", siteId = siteId)
    val withSite = if (decoded.siteId.isBlank()) decoded.copy(siteId = siteId) else decoded
    val resolvedVideo = VideoCodeNormalizer.normalizeVideoPresentation(withSite)
    return FavoriteRecord(
        video = resolvedVideo,
        favoritedAt = favoritedAt
    )
}
