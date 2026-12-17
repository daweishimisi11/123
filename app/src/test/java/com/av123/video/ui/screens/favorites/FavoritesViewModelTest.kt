package com.av123.video.ui.screens.favorites

import com.av123.video.data.db.FavoriteDao
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupDao
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.GroupEditResult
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
}
