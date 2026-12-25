package com.av123.video.ui.screens.favorites

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.FavoriteDao
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupDao
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.model.Video
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.GroupEditResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class InMemoryFavoriteDao : FavoriteDao {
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
            state.value = entities
        }
        override suspend fun getAll(): List<FavoriteEntity> = state.value
        override suspend fun clear() {
            state.value = emptyList()
        }
    }

    private class InMemoryFavoriteGroupDao : FavoriteGroupDao {
        private var nextId = 1L
        private val groupsState = MutableStateFlow<List<FavoriteGroupEntity>>(emptyList())
        private val itemsState = MutableStateFlow<List<FavoriteGroupItemEntity>>(emptyList())

        private fun List<FavoriteGroupEntity>.sortedByOrder() =
            sortedWith(
                compareBy<FavoriteGroupEntity> { it.sortOrder }
                    .thenByDescending { it.createdAt }
                    .thenBy { it.groupId }
            )

        override fun observeGroups(): Flow<List<FavoriteGroupEntity>> =
            groupsState.map { it.sortedByOrder() }
        override fun observeItems(): Flow<List<FavoriteGroupItemEntity>> = itemsState
        override suspend fun getAll(): List<FavoriteGroupEntity> = groupsState.value.sortedByOrder()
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
    fun `reorderGroups delegates full order to repository`() = runBlocking {
        val repo = FavoriteRepository(InMemoryFavoriteDao(), InMemoryFavoriteGroupDao())
        val a = (repo.createGroup("A") as GroupEditResult.Success).group
        val b = (repo.createGroup("B") as GroupEditResult.Success).group
        val c = (repo.createGroup("C") as GroupEditResult.Success).group
        val vm = FavoritesViewModel(favoriteRepository = repo)

        vm.reorderGroups(listOf(c.id, a.id, b.id))
        assertEquals(listOf("C", "A", "B"), repo.groups.first().map { it.name })
        assertEquals(listOf("C", "A", "B"), vm.uiState.first { it.loaded }.groups.map { it.name })
    }

    @Test
    fun `group records and previews order by addedAt desc instead of favoritedAt`() = runBlocking {
        val favDao = InMemoryFavoriteDao()
        val groupDao = InMemoryFavoriteGroupDao()
        val repo = FavoriteRepository(favDao, groupDao)
        val group = (repo.createGroup("精选") as GroupEditResult.Success).group

        // vNew 收藏时间更新，但更早加入该收藏夹；vOld 收藏时间更早，但最近才加入该收藏夹
        val vOld = Video(id = "old", title = "旧视频", category = "")
        val vNew = Video(id = "new", title = "新视频", category = "")
        favDao.upsertAll(
            listOf(
                FavoriteEntity("123av", "new", AppJson.encodeToString(Video.serializer(), vNew), favoritedAt = 200L),
                FavoriteEntity("123av", "old", AppJson.encodeToString(Video.serializer(), vOld), favoritedAt = 100L)
            )
        )
        groupDao.upsertItems(
            listOf(
                FavoriteGroupItemEntity(group.id, "123av", "new", addedAt = 1000L),
                FavoriteGroupItemEntity(group.id, "123av", "old", addedAt = 2000L)
            )
        )

        val vm = FavoritesViewModel(favoriteRepository = repo)
        val state = vm.uiState.first { it.loaded && it.records.size == 2 }
        assertEquals(listOf("new", "old"), state.filtered(FavoritesFilter.All).map { it.video.id })
        assertEquals(listOf("old", "new"), state.filtered(FavoritesFilter.Group(group.id)).map { it.video.id })
        assertEquals(listOf("old", "new"), state.groupPreview(group.id).map { it.video.id })

        val sortedInGroup = sortFavorites(
            state.filtered(FavoritesFilter.Group(group.id)),
            FavoritesSort.RECENT
        ) { record -> state.recentTimestampInGroup(group.id, record) }
        assertEquals(listOf("old", "new"), sortedInGroup.map { it.video.id })
    }

    @Test
    fun `tri-state group helpers resolve partial membership and compute diff`() {
        val memberships = mapOf(
            "123av:a" to setOf(1L, 2L),
            "123av:b" to setOf(1L)
        )
        val initial = resolveGroupTriStates(
            groupIds = listOf(1L, 2L, 3L),
            selectedKeys = setOf("123av:a", "123av:b"),
            memberships = memberships
        )
        assertEquals(GroupMembershipTriState.ALL, initial[1L])
        assertEquals(GroupMembershipTriState.PARTIAL, initial[2L])
        assertEquals(GroupMembershipTriState.NONE, initial[3L])

        // 保留 PARTIAL(2L)，把 1L 移出、把 3L 加入
        assertEquals(GroupMembershipTriState.NONE, toggleGroupTriState(GroupMembershipTriState.ALL))
        assertEquals(GroupMembershipTriState.ALL, toggleGroupTriState(GroupMembershipTriState.PARTIAL))
        assertEquals(GroupMembershipTriState.ALL, toggleGroupTriState(GroupMembershipTriState.NONE))

        val target = mapOf(
            1L to GroupMembershipTriState.NONE,
            2L to GroupMembershipTriState.PARTIAL,
            3L to GroupMembershipTriState.ALL
        )
        val diff = computeGroupMembershipDiff(initial, target)
        assertEquals(setOf(3L), diff.toAddGroupIds)
        assertEquals(setOf(1L), diff.toRemoveGroupIds)
    }

    @Test
    fun `shouldPopOnBackFromFavorites returns directly to caller on direct content entry`() {
        // 从「我的」页直达收藏夹/全部：直接 pop 回「我的」页
        assertTrue(
            shouldPopOnBackFromFavorites(
                directContentEntry = true,
                hasBackCallback = true,
                destination = FavoritesDestination.Content(FavoritesFilter.All)
            )
        )
        assertTrue(
            shouldPopOnBackFromFavorites(
                directContentEntry = true,
                hasBackCallback = true,
                destination = FavoritesDestination.Content(FavoritesFilter.Group(7L))
            )
        )
        // 从总览进入子视图：先回到总览，不直接退出
        assertFalse(
            shouldPopOnBackFromFavorites(
                directContentEntry = false,
                hasBackCallback = true,
                destination = FavoritesDestination.Content(FavoritesFilter.Group(7L))
            )
        )
        // 在总览且有返回回调：直接退出
        assertTrue(
            shouldPopOnBackFromFavorites(
                directContentEntry = false,
                hasBackCallback = true,
                destination = FavoritesDestination.Overview
            )
        )
        // 底栏 Tab 无返回回调：不退出
        assertFalse(
            shouldPopOnBackFromFavorites(
                directContentEntry = false,
                hasBackCallback = false,
                destination = FavoritesDestination.Content(FavoritesFilter.All)
            )
        )
    }
}
