package com.av123.video.data.repository

import com.av123.video.data.db.FavoriteDao
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupDao
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.model.Video
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteRepositoryTest {

    private class FakeFavoriteDao : FavoriteDao {
        private val state = MutableStateFlow<List<FavoriteEntity>>(emptyList())

        override fun observeAll(): Flow<List<FavoriteEntity>> = state
        override fun observeIsFavorite(siteId: String, videoId: String): Flow<Int?> =
            state.map { list -> if (list.any { it.siteId == siteId && it.videoId == videoId }) 1 else null }
        override fun observeCount(): Flow<Int> = state.map { it.size }
        override suspend fun insertIfAbsent(entity: FavoriteEntity) {
            if (state.value.none { it.siteId == entity.siteId && it.videoId == entity.videoId }) {
                state.value = listOf(entity) + state.value
            }
        }
        override suspend fun delete(siteId: String, videoId: String) {
            state.value = state.value.filterNot { it.siteId == siteId && it.videoId == videoId }
        }
        override suspend fun deleteChunk(siteId: String, videoIds: Collection<String>) {
            state.value = state.value.filterNot { it.siteId == siteId && it.videoId in videoIds }
        }
        override suspend fun upsertAll(entities: List<FavoriteEntity>) {
            val incoming = entities.associateBy { it.siteId to it.videoId }
            state.value = entities + state.value.filterNot { (it.siteId to it.videoId) in incoming }
        }
        override suspend fun getAll(): List<FavoriteEntity> = state.value
        override suspend fun clear() {
            state.value = emptyList()
        }
    }

    private class FakeFavoriteGroupDao : FavoriteGroupDao {
        private var nextId = 1L
        private val groupsState = MutableStateFlow<List<FavoriteGroupEntity>>(emptyList())
        private val itemsState = MutableStateFlow<List<FavoriteGroupItemEntity>>(emptyList())

        override fun observeGroups(): Flow<List<FavoriteGroupEntity>> =
            groupsState.map { list -> list.sortedByOrder() }
        override fun observeItems(): Flow<List<FavoriteGroupItemEntity>> = itemsState
        override suspend fun getAll(): List<FavoriteGroupEntity> =
            groupsState.value.sortedByOrder()
        private fun List<FavoriteGroupEntity>.sortedByOrder() =
            sortedWith(
                compareBy<FavoriteGroupEntity> { it.sortOrder }
                    .thenByDescending { it.createdAt }
                    .thenBy { it.groupId }
            )
        override suspend fun nextSortOrder(): Int =
            (groupsState.value.maxOfOrNull { it.sortOrder } ?: -1) + 1
        override suspend fun getAllItems(): List<FavoriteGroupItemEntity> = itemsState.value
        override suspend fun count(): Int = groupsState.value.size
        override suspend fun findByName(name: String): FavoriteGroupEntity? =
            groupsState.value.firstOrNull { it.name == name }
        override suspend fun get(groupId: Long): FavoriteGroupEntity? =
            groupsState.value.firstOrNull { it.groupId == groupId }
        override suspend fun insert(entity: FavoriteGroupEntity): Long {
            if (findByName(entity.name) != null) return -1L
            val id = nextId++
            groupsState.value = listOf(entity.copy(groupId = id)) + groupsState.value
            return id
        }
        override suspend fun rename(groupId: Long, name: String) {
            groupsState.value = groupsState.value.map {
                if (it.groupId == groupId) it.copy(name = name) else it
            }
        }
        override suspend fun setSortOrder(groupId: Long, sortOrder: Int) {
            groupsState.value = groupsState.value.map {
                if (it.groupId == groupId) it.copy(sortOrder = sortOrder) else it
            }
        }
        override suspend fun delete(groupId: Long) {
            groupsState.value = groupsState.value.filterNot { it.groupId == groupId }
            itemsState.value = itemsState.value.filterNot { it.groupId == groupId }
        }
        override suspend fun upsertItems(items: List<FavoriteGroupItemEntity>) {
            val keys = items.map { Triple(it.groupId, it.siteId, it.videoId) }.toSet()
            itemsState.value = itemsState.value.filterNot { Triple(it.groupId, it.siteId, it.videoId) in keys } + items
        }
        override suspend fun removeItemsChunk(groupId: Long, siteId: String, videoIds: Collection<String>) {
            itemsState.value = itemsState.value.filterNot {
                it.groupId == groupId && it.siteId == siteId && it.videoId in videoIds
            }
        }
    }

    @Test
    fun `removing from one group preserves global favorite and other group memberships`() = runBlocking {
        val favoriteDao = FakeFavoriteDao()
        val groupDao = FakeFavoriteGroupDao()
        val repo = FavoriteRepository(favoriteDao, groupDao)

        val video = Video(id = "v1", title = "测试视频", category = "")
        repo.add(video)
        val groupA = (repo.createGroup("收藏夹A") as GroupEditResult.Success).group
        val groupB = (repo.createGroup("收藏夹B") as GroupEditResult.Success).group
        repo.setGroupMembership(groupA.id, listOf("v1"), member = true)
        repo.setGroupMembership(groupB.id, listOf("v1"), member = true)

        repo.setGroupMembership(groupA.id, listOf("v1"), member = false)

        assertTrue(repo.isFavorite("v1"))
        val remainingItems = repo.groupItems.first()
        assertEquals(listOf(groupB.id), remainingItems.map { it.groupId })
    }

    @Test
    fun `replaceVideoGroups switches memberships without losing favorite record`() = runBlocking {
        val favoriteDao = FakeFavoriteDao()
        val groupDao = FakeFavoriteGroupDao()
        val repo = FavoriteRepository(favoriteDao, groupDao)

        val video = Video(id = "v1", title = "测试视频", category = "")
        repo.add(video)
        val groupA = (repo.createGroup("分组A") as GroupEditResult.Success).group
        val groupB = (repo.createGroup("分组B") as GroupEditResult.Success).group
        val groupC = (repo.createGroup("分组C") as GroupEditResult.Success).group

        repo.replaceVideoGroups("v1", setOf(groupA.id, groupB.id))
        assertEquals(setOf(groupA.id, groupB.id), repo.groupItems.first().map { it.groupId }.toSet())

        repo.replaceVideoGroups("v1", setOf(groupB.id, groupC.id))
        assertTrue(repo.isFavorite("v1"))
        assertEquals(setOf(groupB.id, groupC.id), repo.groupItems.first().map { it.groupId }.toSet())

        repo.replaceVideoGroups("v1", emptySet())
        assertTrue(repo.isFavorite("v1"))
        assertTrue(repo.groupItems.first().isEmpty())
    }

    @Test
    fun `group name enforces thirty-char limit and trims before truncation on create and rename`() = runBlocking {
        val repo = FavoriteRepository(FakeFavoriteDao(), FakeFavoriteGroupDao())
        assertEquals(30, MAX_FAVORITE_GROUP_NAME_LENGTH)

        val exact30 = "a".repeat(MAX_FAVORITE_GROUP_NAME_LENGTH)
        val overlong = "  " + exact30 + "bc  "

        val created = repo.createGroup(overlong) as GroupEditResult.Success
        assertEquals(MAX_FAVORITE_GROUP_NAME_LENGTH, created.group.name.length)
        assertEquals(exact30, created.group.name)

        // 截断后同名的再次创建会被判定为重名
        assertTrue(repo.createGroup(exact30) is GroupEditResult.DuplicateName)

        val renamed = repo.renameGroup(created.group.id, "z".repeat(MAX_FAVORITE_GROUP_NAME_LENGTH + 5)) as GroupEditResult.Success
        assertEquals(MAX_FAVORITE_GROUP_NAME_LENGTH, renamed.group.name.length)
        assertEquals("z".repeat(MAX_FAVORITE_GROUP_NAME_LENGTH), renamed.group.name)
    }

    @Test
    fun `groups are reorderable by full order and new groups append last`() = runBlocking {
        val repo = FavoriteRepository(FakeFavoriteDao(), FakeFavoriteGroupDao())
        val a = (repo.createGroup("A") as GroupEditResult.Success).group
        val b = (repo.createGroup("B") as GroupEditResult.Success).group
        val c = (repo.createGroup("C") as GroupEditResult.Success).group
        assertEquals(listOf(0, 1, 2), listOf(a.sortOrder, b.sortOrder, c.sortOrder))
        assertEquals(listOf("A", "B", "C"), repo.groups.first().map { it.name })

        // 顺序未变化、缺项或包含不存在的 id 都拒绝写入
        assertFalse(repo.reorderGroups(listOf(a.id, b.id, c.id)))
        assertFalse(repo.reorderGroups(listOf(a.id, b.id)))
        assertFalse(repo.reorderGroups(listOf(a.id, b.id, 999L)))
        assertEquals(listOf("A", "B", "C"), repo.groups.first().map { it.name })

        assertTrue(repo.reorderGroups(listOf(b.id, a.id, c.id)))
        assertEquals(listOf("B", "A", "C"), repo.groups.first().map { it.name })
        assertTrue(repo.reorderGroups(listOf(c.id, b.id, a.id)))
        assertEquals(listOf("C", "B", "A"), repo.groups.first().map { it.name })
        // 位次写回连续值，不残留空洞
        assertEquals(listOf(0, 1, 2), repo.groups.first().map { it.sortOrder })

        val d = (repo.createGroup("D") as GroupEditResult.Success).group
        assertEquals(3, d.sortOrder)
        assertEquals(listOf("C", "B", "A", "D"), repo.groups.first().map { it.name })

        repo.deleteGroup(b.id)
        assertEquals(listOf("C", "A", "D"), repo.groups.first().map { it.name })
        assertTrue(repo.reorderGroups(listOf(d.id, a.id, c.id)))
        assertEquals(listOf("D", "A", "C"), repo.groups.first().map { it.name })
        // 删除与重排后位次重新连续
        assertEquals(listOf(0, 1, 2), repo.groups.first().map { it.sortOrder })
    }

    @Test
    fun `group limits are raised to 100 for favorites and followed actresses`() = runBlocking {
        assertEquals(100, MAX_FAVORITE_GROUPS)
        assertEquals(100, MAX_FOLLOW_GROUPS)
        val repo = FavoriteRepository(FakeFavoriteDao(), FakeFavoriteGroupDao())
        repeat(25) { idx ->
            assertTrue(repo.createGroup("收藏夹$idx") is GroupEditResult.Success)
        }
        assertEquals(25, repo.groups.first().size)
    }

    @Test
    fun `applyGroupMembershipChanges adds and removes across multiple groups atomically`() = runBlocking {
        val repo = FavoriteRepository(FakeFavoriteDao(), FakeFavoriteGroupDao())
        repo.add(Video(id = "v1", title = "视频1", category = ""))
        repo.add(Video(id = "v2", title = "视频2", category = ""))
        val groupA = (repo.createGroup("A") as GroupEditResult.Success).group
        val groupB = (repo.createGroup("B") as GroupEditResult.Success).group
        val groupC = (repo.createGroup("C") as GroupEditResult.Success).group

        repo.setGroupMembership(groupA.id, listOf("v1", "v2"), member = true)
        repo.setGroupMembership(groupB.id, listOf("v1"), member = true)

        repo.applyGroupMembershipChanges(
            keys = listOf("123av" to "v1", "123av" to "v2"),
            toAddGroupIds = setOf(groupB.id, groupC.id),
            toRemoveGroupIds = setOf(groupA.id)
        )

        val items = repo.groupItems.first()
        val v1Groups = items.filter { it.videoId == "v1" }.map { it.groupId }.toSet()
        val v2Groups = items.filter { it.videoId == "v2" }.map { it.groupId }.toSet()
        assertEquals(setOf(groupB.id, groupC.id), v1Groups)
        assertEquals(setOf(groupB.id, groupC.id), v2Groups)
        assertTrue(repo.isFavorite("v1"))
        assertTrue(repo.isFavorite("v2"))
    }
}
