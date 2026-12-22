package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.DbTransactionRunner
import com.av123.video.data.db.FavoriteDao
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupDao
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressFeedDao
import com.av123.video.data.db.FollowedActressFeedEntity
import com.av123.video.data.db.FollowedActressGroupDao
import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.db.HistoryDao
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.db.SearchKeywordDao
import com.av123.video.data.db.SearchKeywordEntity
import com.av123.video.data.db.WatchDailyDao
import com.av123.video.data.db.WatchDailyEntity
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.model.Video
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryTransactionRollbackTest {

    private interface Snapshotable {
        fun capture(): () -> Unit
    }

    /** 支持快照回滚的 Fake 事务执行器：抛异常时恢复事务开始前所有 DAO 状态 */
    private class FakeTransactionRunner(private val snapshotables: List<Snapshotable>) : DbTransactionRunner {
        var transactionCount = 0
            private set

        override suspend fun run(block: suspend () -> Unit) {
            transactionCount++
            val restores = snapshotables.map { it.capture() }
            try {
                block()
            } catch (t: Throwable) {
                restores.asReversed().forEach { it() }
                throw t
            }
        }
    }

    private class FakeFavoriteDao : FavoriteDao, Snapshotable {
        private val state = MutableStateFlow<List<FavoriteEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val saved = state.value
            return { state.value = saved }
        }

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

    private class FakeFavoriteGroupDao : FavoriteGroupDao, Snapshotable {
        var failUpsertItems = false
        private var nextId = 1L
        private val groupsState = MutableStateFlow<List<FavoriteGroupEntity>>(emptyList())
        private val itemsState = MutableStateFlow<List<FavoriteGroupItemEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val savedGroups = groupsState.value
            val savedItems = itemsState.value
            val savedNextId = nextId
            return {
                groupsState.value = savedGroups
                itemsState.value = savedItems
                nextId = savedNextId
            }
        }

        override fun observeGroups(): Flow<List<FavoriteGroupEntity>> = groupsState
        override fun observeItems(): Flow<List<FavoriteGroupItemEntity>> = itemsState
        override suspend fun getAll(): List<FavoriteGroupEntity> = groupsState.value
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
            if (failUpsertItems) throw IllegalStateException("favorite group upsertItems 故障注入")
            val keys = items.map { Triple(it.groupId, it.siteId, it.videoId) }.toSet()
            itemsState.value = itemsState.value.filterNot { Triple(it.groupId, it.siteId, it.videoId) in keys } + items
        }
        override suspend fun removeItemsChunk(groupId: Long, siteId: String, videoIds: Collection<String>) {
            itemsState.value = itemsState.value.filterNot {
                it.groupId == groupId && it.siteId == siteId && it.videoId in videoIds
            }
        }
    }

    private class FakeFollowedActressDao : FollowedActressDao, Snapshotable {
        var failUpsert = false
        private val state = MutableStateFlow<List<FollowedActressEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val saved = state.value
            return { state.value = saved }
        }

        override fun observeAll(): Flow<List<FollowedActressEntity>> = state
        override fun observeByPath(path: String): Flow<FollowedActressEntity?> =
            state.map { list -> list.firstOrNull { it.path == path } }
        override fun observeByJapaneseName(japaneseName: String): Flow<FollowedActressEntity?> =
            state.map { list -> list.firstOrNull { it.japaneseName == japaneseName && it.japaneseName.isNotBlank() } }
        override suspend fun get(path: String): FollowedActressEntity? =
            state.value.firstOrNull { it.path == path }
        override suspend fun getByJapaneseName(japaneseName: String): FollowedActressEntity? =
            state.value.firstOrNull { it.japaneseName == japaneseName && it.japaneseName.isNotBlank() }
        override suspend fun getAll(): List<FollowedActressEntity> = state.value
        override suspend fun upsert(entity: FollowedActressEntity) {
            if (failUpsert) throw IllegalStateException("followed actress upsert 故障注入")
            state.value = listOf(entity) + state.value.filterNot { it.path == entity.path }
        }
        override suspend fun upsertAll(entities: List<FollowedActressEntity>) {
            val paths = entities.map { it.path }.toSet()
            state.value = entities + state.value.filterNot { it.path in paths }
        }
        override suspend fun updateUnreadFlag(path: String, hasUnreadUpdate: Boolean) {
            state.value = state.value.map {
                if (it.path == path) it.copy(hasUnreadUpdate = hasUnreadUpdate) else it
            }
        }
        override suspend fun delete(path: String) {
            state.value = state.value.filterNot { it.path == path }
        }
        override suspend fun clear() {
            state.value = emptyList()
        }
    }

    private class FakeFollowedActressGroupDao : FollowedActressGroupDao, Snapshotable {
        var failUpsertItems = false
        private var nextId = 1L
        private val groupsState = MutableStateFlow<List<FollowedActressGroupEntity>>(emptyList())
        private val itemsState = MutableStateFlow<List<FollowedActressGroupItemEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val savedGroups = groupsState.value
            val savedItems = itemsState.value
            val savedNextId = nextId
            return {
                groupsState.value = savedGroups
                itemsState.value = savedItems
                nextId = savedNextId
            }
        }

        override fun observeGroups(): Flow<List<FollowedActressGroupEntity>> = groupsState
        override fun observeItems(): Flow<List<FollowedActressGroupItemEntity>> = itemsState
        override suspend fun getAll(): List<FollowedActressGroupEntity> = groupsState.value
        override suspend fun nextSortOrder(): Int = (groupsState.value.maxOfOrNull { it.sortOrder } ?: -1) + 1
        override suspend fun getAllItems(): List<FollowedActressGroupItemEntity> = itemsState.value
        override suspend fun count(): Int = groupsState.value.size
        override suspend fun findByName(name: String): FollowedActressGroupEntity? =
            groupsState.value.firstOrNull { it.name == name }
        override suspend fun get(groupId: Long): FollowedActressGroupEntity? =
            groupsState.value.firstOrNull { it.groupId == groupId }
        override suspend fun insert(entity: FollowedActressGroupEntity): Long {
            if (findByName(entity.name) != null) return -1L
            val id = if (entity.groupId > 0) entity.groupId else nextId++
            val saved = entity.copy(groupId = id)
            groupsState.value = listOf(saved) + groupsState.value
            return id
        }
        override suspend fun rename(groupId: Long, name: String) {
            groupsState.value = groupsState.value.map { if (it.groupId == groupId) it.copy(name = name) else it }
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
        override suspend fun upsertItems(items: List<FollowedActressGroupItemEntity>) {
            if (failUpsertItems) throw IllegalStateException("followed group upsertItems 故障注入")
            val keys = items.map { it.groupId to it.actressPath }.toSet()
            itemsState.value = itemsState.value.filterNot { (it.groupId to it.actressPath) in keys } + items
        }
        override suspend fun removeItemsChunk(groupId: Long, actressPaths: Collection<String>) {
            val removeSet = actressPaths.toSet()
            itemsState.value = itemsState.value.filterNot { it.groupId == groupId && it.actressPath in removeSet }
        }
        override suspend fun deleteItemsForActress(actressPath: String) {
            itemsState.value = itemsState.value.filterNot { it.actressPath == actressPath }
        }
        override suspend fun clearItems() {
            itemsState.value = emptyList()
        }
        override suspend fun clearGroups() {
            groupsState.value = emptyList()
        }
    }

    private class FakeFollowedActressFeedDao : FollowedActressFeedDao, Snapshotable {
        var failDeleteByActress = false
        private val state = MutableStateFlow<List<FollowedActressFeedEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val saved = state.value
            return { state.value = saved }
        }

        override fun observeAll(): Flow<List<FollowedActressFeedEntity>> = state
        override suspend fun getByActress(actressPath: String): List<FollowedActressFeedEntity> =
            state.value.filter { it.actressPath == actressPath }
        override suspend fun getByActressAndSite(actressPath: String, siteId: String): FollowedActressFeedEntity? =
            state.value.firstOrNull { it.actressPath == actressPath && it.siteId == siteId }
        override suspend fun upsert(entity: FollowedActressFeedEntity) {
            state.value = state.value.filterNot {
                it.actressPath == entity.actressPath && it.siteId == entity.siteId
            } + entity
        }
        override suspend fun deleteByActress(actressPath: String) {
            if (failDeleteByActress) throw IllegalStateException("feed deleteByActress 故障注入")
            state.value = state.value.filterNot { it.actressPath == actressPath }
        }
        override suspend fun clear() {
            state.value = emptyList()
        }
    }

    private class FakeHistoryDao : HistoryDao, Snapshotable {
        var failDeleteKeys = false
        private val rows = linkedMapOf<Pair<String, String>, HistoryEntity>()
        private val allFlow = MutableStateFlow<List<HistoryEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val saved = linkedMapOf<Pair<String, String>, HistoryEntity>().apply { putAll(rows) }
            return {
                rows.clear()
                rows.putAll(saved)
                publish()
            }
        }

        private fun publish() {
            allFlow.value = rows.values.sortedByDescending { it.watchedAt }
        }

        override fun observeAll(): Flow<List<HistoryEntity>> = allFlow
        override fun observeCount(): Flow<Int> = allFlow.map { it.size }
        override suspend fun getAll(): List<HistoryEntity> = rows.values.toList()
        override suspend fun get(siteId: String, videoId: String): HistoryEntity? = rows[siteId to videoId]
        override suspend fun upsert(entity: HistoryEntity) {
            rows[entity.siteId to entity.videoId] = entity
            publish()
        }
        override suspend fun upsertAll(entities: List<HistoryEntity>) {
            entities.forEach { rows[it.siteId to it.videoId] = it }
            publish()
        }
        override suspend fun delete(siteId: String, videoId: String) {
            rows.remove(siteId to videoId)
            publish()
        }
        override suspend fun deleteChunk(siteId: String, videoIds: Collection<String>) {
            videoIds.forEach { rows.remove(siteId to it) }
            publish()
        }
        override suspend fun deleteKeys(keys: Collection<Pair<String, String>>) {
            if (failDeleteKeys) throw IllegalStateException("history deleteKeys 故障注入")
            keys.groupBy({ it.first }, { it.second }).forEach { (siteId, ids) ->
                ids.forEach { rows.remove(siteId to it) }
            }
            publish()
        }
        override suspend fun clear() {
            rows.clear()
            publish()
        }
        override suspend fun count(): Int = rows.size
        override suspend fun oldest(limit: Int): List<HistoryEntity> =
            rows.values.sortedBy { it.watchedAt }.take(limit)
    }

    private class FakeWatchDailyDao : WatchDailyDao, Snapshotable {
        var failAddPlayTime = false
        private val rows = linkedMapOf<String, WatchDailyEntity>()
        private val dayFlow = MutableStateFlow(0L)
        private val totalFlow = MutableStateFlow(0L)

        override fun capture(): () -> Unit {
            val saved = linkedMapOf<String, WatchDailyEntity>().apply { putAll(rows) }
            return {
                rows.clear()
                rows.putAll(saved)
                publish()
            }
        }

        private fun publish() {
            totalFlow.value = rows.values.sumOf { it.playMs }
        }

        override suspend fun insertIfAbsent(entity: WatchDailyEntity) {
            if (rows.putIfAbsent(entity.day, entity) == null) publish()
        }
        override suspend fun addPlayTime(day: String, deltaMs: Long, updatedAt: Long): Int {
            if (failAddPlayTime) throw IllegalStateException("watch daily addPlayTime 故障注入")
            val current = rows[day] ?: WatchDailyEntity(day, 0L, updatedAt)
            rows[day] = current.copy(playMs = current.playMs + deltaMs, updatedAt = updatedAt)
            publish()
            return 1
        }
        override suspend fun range(start: String, end: String): List<WatchDailyEntity> =
            rows.values.filter { it.day in start..end }
        override suspend fun all(): List<WatchDailyEntity> = rows.values.toList()
        override suspend fun upsertAll(entities: List<WatchDailyEntity>) {
            entities.forEach { rows[it.day] = it }
            publish()
        }
        override fun observeDayPlayMs(day: String): Flow<Long> = dayFlow
        override fun observeTotalPlayMs(): Flow<Long> = totalFlow
    }

    private class FakeSearchKeywordDao : SearchKeywordDao, Snapshotable {
        var failUpsert = false
        private val state = MutableStateFlow<List<SearchKeywordEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val saved = state.value
            return { state.value = saved }
        }

        private fun ordered() = state.value.sortedByDescending { it.searchedAt }

        override fun observeRecent(limit: Int): Flow<List<SearchKeywordEntity>> =
            state.map { it.sortedByDescending { item -> item.searchedAt }.take(limit) }
        override suspend fun recent(limit: Int): List<SearchKeywordEntity> = ordered().take(limit)
        override suspend fun upsert(entity: SearchKeywordEntity) {
            if (failUpsert) throw IllegalStateException("search keyword upsert 故障注入")
            state.value = listOf(entity) + state.value.filterNot { it.keyword == entity.keyword }
        }
        override suspend fun getAll(): List<SearchKeywordEntity> = ordered()
        override suspend fun upsertAll(entities: List<SearchKeywordEntity>) {
            val keys = entities.map { it.keyword }.toSet()
            state.value = entities + state.value.filterNot { it.keyword in keys }
        }
        override suspend fun delete(keyword: String) {
            state.value = state.value.filterNot { it.keyword == keyword }
        }
        override suspend fun deleteIgnoreCase(keyword: String) {
            state.value = state.value.filterNot { it.keyword.equals(keyword, ignoreCase = true) }
        }
        override suspend fun clear() {
            state.value = emptyList()
        }
        override suspend fun deleteOldest(count: Int) {
            val toRemove = ordered().take(count).map { it.keyword }.toSet()
            state.value = state.value.filterNot { it.keyword in toRemove }
        }
        override suspend fun count(): Int = state.value.size
    }

    private class FakeActressOverrideDao : ActressOverrideDao, Snapshotable {
        val store = linkedMapOf<String, ActressOverrideEntity>()
        var upsertCalls = 0
        var failOnUpsertCall: Int? = null
        var failDeleteByKey = false
        private val flow = MutableStateFlow<List<ActressOverrideEntity>>(emptyList())

        override fun capture(): () -> Unit {
            val saved = linkedMapOf<String, ActressOverrideEntity>().apply { putAll(store) }
            return {
                store.clear()
                store.putAll(saved)
                flow.value = store.values.toList()
            }
        }

        override fun observeAll(): Flow<List<ActressOverrideEntity>> = flow
        override suspend fun getAll(): List<ActressOverrideEntity> = store.values.toList()
        override suspend fun getByKey(overrideKey: String): ActressOverrideEntity? = store[overrideKey]
        override suspend fun findBySitePath(path: String): ActressOverrideEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String): List<ActressOverrideEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findByJapaneseName(normalizedJapaneseName: String): ActressOverrideEntity? =
            store.values.firstOrNull {
                it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank()
            }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressOverrideEntity? =
            store.values.firstOrNull {
                it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank()
            }
        override suspend fun upsert(entity: ActressOverrideEntity) {
            upsertCalls++
            if (failOnUpsertCall == upsertCalls) throw IllegalStateException("override upsert 故障注入")
            store[entity.overrideKey] = entity
            flow.value = store.values.toList()
        }
        override suspend fun upsertAll(entities: List<ActressOverrideEntity>) {
            entities.forEach { store[it.overrideKey] = it }
            flow.value = store.values.toList()
        }
        override suspend fun clearCustomAvatar(overrideKey: String, updatedAt: Long) {
            store[overrideKey]?.let { store[overrideKey] = it.copy(customAvatarUrl = "", updatedAt = updatedAt) }
            flow.value = store.values.toList()
        }
        override suspend fun clearTpdbFields(overrideKey: String, updatedAt: Long) {
            store[overrideKey]?.let {
                store[overrideKey] = it.copy(
                    tpdbPerformerId = "", tpdbName = "", tpdbJapaneseName = "", tpdbAvatarUrl = "",
                    forceUseTpdbAvatar = false, tpdbAge = "", tpdbHeight = "", tpdbMeasurements = "",
                    tpdbCup = "", tpdbDebut = "", tpdbAliasesJson = "", tpdbBio = "", updatedAt = updatedAt
                )
            }
            flow.value = store.values.toList()
        }
        override suspend fun deleteByKey(overrideKey: String) {
            if (failDeleteByKey) throw IllegalStateException("override deleteByKey 故障注入")
            store.remove(overrideKey)
            flow.value = store.values.toList()
        }
        override suspend fun clear() {
            store.clear()
            flow.value = emptyList()
        }
    }

    private class FakeActressMappingDao : ActressMappingDao {
        val store = linkedMapOf<String, ActressMappingEntity>()
        override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = store[matchKey]
        override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? =
            store.values.firstOrNull {
                it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank()
            }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? =
            store.values.firstOrNull {
                it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank()
            }
        override suspend fun findBySitePath(path: String): ActressMappingEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override fun observeAll(): Flow<List<ActressMappingEntity>> = MutableStateFlow(store.values.toList())
        override suspend fun getAll(): List<ActressMappingEntity> = store.values.toList()
        override suspend fun getManualBindings(): List<ActressMappingEntity> = store.values.filter { it.isManualBinding }
        override suspend fun upsert(entity: ActressMappingEntity) {
            store[entity.matchKey] = entity
        }
        override suspend fun upsertAll(entities: List<ActressMappingEntity>) {
            entities.forEach { store[it.matchKey] = it }
        }
        override suspend fun deleteByMatchKey(matchKey: String) {
            store.remove(matchKey)
        }
        override suspend fun clear() {
            store.clear()
        }
    }

    private fun buildResolver(
        mappingDao: ActressMappingDao,
        scope: CoroutineScope
    ): CrossSiteActressResolver {
        val registry = SiteRegistry(
            bundleProvider = {
                SiteConfigBundle(
                    sites = listOf(
                        JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example", localePath = "cn"),
                        JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.example")
                    )
                )
            }
        )
        return CrossSiteActressResolver(
            siteRegistry = registry,
            actressMappingDao = mappingDao,
            rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
        )
    }

    private suspend fun expectFailure(block: suspend () -> Unit): Throwable {
        try {
            block()
        } catch (t: Throwable) {
            return t
        }
        throw AssertionError("预期抛出异常但未抛出")
    }

    @Test
    fun `favorite restore rolls back favorites when group items write fails`() = runBlocking {
        val favoriteDao = FakeFavoriteDao()
        val groupDao = FakeFavoriteGroupDao()
        val runner = FakeTransactionRunner(listOf(favoriteDao, groupDao))
        val repo = FavoriteRepository(favoriteDao, groupDao, transactionRunner = runner)

        val video = Video(id = "v1", title = "测试视频", category = "")
        val records = listOf(FavoriteRecord(video = video, favoritedAt = 100L))
        val groupItems = listOf(FavoriteGroupItem(groupId = 1L, videoId = "v1", addedAt = 100L))
        groupDao.failUpsertItems = true

        expectFailure { repo.restore(records, groupItems) }

        assertTrue("收藏主表写入应随事务回滚", favoriteDao.getAll().isEmpty())
        assertTrue(runner.transactionCount >= 1)

        groupDao.failUpsertItems = false
        val before = runner.transactionCount
        repo.restore(records, groupItems)
        assertEquals(1, favoriteDao.getAll().size)
        assertEquals(1, groupDao.getAllItems().size)
        assertEquals(before + 1, runner.transactionCount)
    }

    @Test
    fun `favorite replaceVideoGroups rolls back removed membership when add fails`() = runBlocking {
        val favoriteDao = FakeFavoriteDao()
        val groupDao = FakeFavoriteGroupDao()
        val runner = FakeTransactionRunner(listOf(favoriteDao, groupDao))
        val repo = FavoriteRepository(favoriteDao, groupDao, transactionRunner = runner)

        groupDao.upsertItems(
            listOf(FavoriteGroupItemEntity(groupId = 1L, siteId = DEFAULT_SITE_ID, videoId = "v1", addedAt = 1L))
        )
        groupDao.failUpsertItems = true

        expectFailure { repo.replaceVideoGroups("v1", setOf(2L)) }

        assertEquals(
            "移除的旧分组关系应随事务回滚",
            setOf(1L),
            groupDao.getAllItems().map { it.groupId }.toSet()
        )
        assertTrue(runner.transactionCount >= 1)

        groupDao.failUpsertItems = false
        repo.replaceVideoGroups("v1", setOf(2L))
        assertEquals(setOf(2L), groupDao.getAllItems().map { it.groupId }.toSet())
    }

    @Test
    fun `followed unfollow rolls back actress and group items when feed delete fails`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val groupDao = FakeFollowedActressGroupDao()
        val feedDao = FakeFollowedActressFeedDao()
        val runner = FakeTransactionRunner(listOf(dao, groupDao, feedDao))
        val repo = FollowedActressRepository(
            dao = dao,
            groupDao = groupDao,
            feedDao = feedDao,
            transactionRunner = runner
        )
        val actress = FollowedActress(path = "/actress/1", name = "测试演员")
        dao.upsert(
            FollowedActressEntity(
                path = actress.path,
                name = actress.name,
                avatarUrl = "",
                meta = "",
                followedAt = 1L
            )
        )
        groupDao.upsertItems(listOf(FollowedActressGroupItemEntity(1L, actress.path, 1L)))
        feedDao.upsert(FollowedActressFeedEntity(actress.path, DEFAULT_SITE_ID, "[]", 1L))
        feedDao.failDeleteByActress = true

        expectFailure { repo.unfollow(actress.path) }

        assertNotNull("关注主表删除应随事务回滚", dao.get(actress.path))
        assertEquals(1, groupDao.getAllItems().size)
        assertEquals(1, feedDao.getByActress(actress.path).size)
        assertTrue(runner.transactionCount >= 1)

        feedDao.failDeleteByActress = false
        repo.unfollow(actress.path)
        assertNull(dao.get(actress.path))
        assertTrue(groupDao.getAllItems().isEmpty())
        assertTrue(feedDao.getByActress(actress.path).isEmpty())
    }

    @Test
    fun `followed followWithGroups rolls back actress when group write fails`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val groupDao = FakeFollowedActressGroupDao()
        val runner = FakeTransactionRunner(listOf(dao, groupDao))
        val repo = FollowedActressRepository(
            dao = dao,
            groupDao = groupDao,
            transactionRunner = runner
        )
        val actress = FollowedActress(path = "/actress/2", name = "分组演员")
        groupDao.failUpsertItems = true

        expectFailure { repo.followWithGroups(actress, setOf(1L)) }

        assertNull("关注写入应随分组写入失败一起回滚", dao.get(actress.path))
        assertTrue(runner.transactionCount >= 1)

        groupDao.failUpsertItems = false
        repo.followWithGroups(actress, setOf(1L))
        assertNotNull(dao.get(actress.path))
        assertEquals(setOf(1L), groupDao.getAllItems().map { it.groupId }.toSet())
    }

    @Test
    fun `followed replaceActressGroups rolls back removed membership when add fails`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val groupDao = FakeFollowedActressGroupDao()
        val runner = FakeTransactionRunner(listOf(dao, groupDao))
        val repo = FollowedActressRepository(
            dao = dao,
            groupDao = groupDao,
            transactionRunner = runner
        )
        val path = "/actress/3"
        dao.upsert(FollowedActressEntity(path = path, name = "演员3", avatarUrl = "", meta = "", followedAt = 1L))
        groupDao.upsertItems(listOf(FollowedActressGroupItemEntity(1L, path, 1L)))
        groupDao.failUpsertItems = true

        expectFailure { repo.replaceActressGroups(path, setOf(2L)) }

        assertEquals(setOf(1L), groupDao.getAllItems().map { it.groupId }.toSet())
        assertTrue(runner.transactionCount >= 1)

        groupDao.failUpsertItems = false
        repo.replaceActressGroups(path, setOf(2L))
        assertEquals(setOf(2L), groupDao.getAllItems().map { it.groupId }.toSet())
    }

    @Test
    fun `history addRecord rolls back upsert when trim delete fails`() = runBlocking {
        val historyDao = FakeHistoryDao()
        val dailyDao = FakeWatchDailyDao()
        val runner = FakeTransactionRunner(listOf(historyDao, dailyDao))
        val repo = HistoryRepository(historyDao, dailyDao, CoroutineScope(SupervisorJob()), transactionRunner = runner)

        repeat(500) { index ->
            historyDao.upsert(
                HistoryEntity(
                    siteId = DEFAULT_SITE_ID,
                    videoId = "old-$index",
                    videoJson = "{}",
                    positionMs = 1L,
                    durationMs = 10L,
                    watchedAt = index.toLong() + 1L,
                    episodeIndex = 0
                )
            )
        }
        historyDao.failDeleteKeys = true
        val newVideo = Video(id = "new", title = "新视频", category = "")

        expectFailure { repo.addRecord(newVideo, positionMs = 5L, durationMs = 100L) }

        assertEquals(500, historyDao.count())
        assertNull("超出上限裁剪失败时新增历史应回滚", historyDao.get(DEFAULT_SITE_ID, "new"))
        assertTrue(runner.transactionCount >= 1)

        historyDao.failDeleteKeys = false
        repo.addRecord(newVideo, positionMs = 5L, durationMs = 100L)
        assertEquals(500, historyDao.count())
        assertNotNull(historyDao.get(DEFAULT_SITE_ID, "new"))
        assertNull(historyDao.get(DEFAULT_SITE_ID, "old-0"))
    }

    @Test
    fun `history addPlayTime rolls back inserted day when update fails`() = runBlocking {
        val historyDao = FakeHistoryDao()
        val dailyDao = FakeWatchDailyDao()
        val runner = FakeTransactionRunner(listOf(historyDao, dailyDao))
        val repo = HistoryRepository(historyDao, dailyDao, CoroutineScope(SupervisorJob()), transactionRunner = runner)
        dailyDao.failAddPlayTime = true

        expectFailure { repo.addPlayTime("2026-12-16", 1500L) }

        assertTrue("建行写入应随增量更新失败回滚", dailyDao.all().isEmpty())
        assertTrue(runner.transactionCount >= 1)

        dailyDao.failAddPlayTime = false
        repo.addPlayTime("2026-12-16", 1500L)
        assertEquals(1500L, dailyDao.all().single().playMs)
    }

    @Test
    fun `search history add rolls back deleted keyword when upsert fails`() = runBlocking {
        val searchDao = FakeSearchKeywordDao()
        val runner = FakeTransactionRunner(listOf(searchDao))
        val repo = SearchHistoryRepository(searchDao, transactionRunner = runner)
        searchDao.upsert(SearchKeywordEntity(keyword = "Kotlin", searchedAt = 10L))
        searchDao.failUpsert = true

        expectFailure { repo.add("kotlin") }

        assertEquals(listOf("Kotlin"), searchDao.getAll().map { it.keyword })
        assertTrue(runner.transactionCount >= 1)

        searchDao.failUpsert = false
        repo.add("kotlin")
        assertEquals(listOf("kotlin"), searchDao.getAll().map { it.keyword })
    }

    @Test
    fun `actress override merge rolls back merged upsert when deleting duplicates fails`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val overrideDao = FakeActressOverrideDao()
            val followedDao = FakeFollowedActressDao()
            val mappingDao = FakeActressMappingDao()
            val runner = FakeTransactionRunner(listOf(overrideDao, followedDao))
            val repo = ActressOverrideRepository(
                overrideDao = overrideDao,
                followedActressDao = followedDao,
                crossSiteActressResolver = buildResolver(mappingDao, scope),
                transactionRunner = runner
            )
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "ja:a",
                    site123avPath = "/cn/actresses/a",
                    normalizedJapaneseName = "a",
                    updatedAt = 10L
                )
            )
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "ja:b",
                    siteLtxPath = "/idol/a",
                    normalizedJapaneseName = "a",
                    updatedAt = 20L
                )
            )
            overrideDao.failDeleteByKey = true

            expectFailure { repo.mergeOverridesForBinding("/cn/actresses/a", "/idol/a") }

            assertEquals(setOf("ja:a", "ja:b"), overrideDao.store.keys)
            assertEquals(10L, overrideDao.store["ja:a"]?.updatedAt)
            assertEquals(20L, overrideDao.store["ja:b"]?.updatedAt)
            assertTrue(runner.transactionCount >= 1)

            overrideDao.failDeleteByKey = false
            val merged = repo.mergeOverridesForBinding("/cn/actresses/a", "/idol/a")
            assertNotNull(merged)
            assertEquals(1, overrideDao.store.size)
            assertEquals("/cn/actresses/a", merged?.site123avPath)
            assertEquals("/idol/a", merged?.siteLtxPath)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `actress override saveCustomAvatar rolls back earlier backfill upsert when later write fails`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val overrideDao = FakeActressOverrideDao()
            val followedDao = FakeFollowedActressDao()
            val mappingDao = FakeActressMappingDao()
            val runner = FakeTransactionRunner(listOf(overrideDao, followedDao))
            val repo = ActressOverrideRepository(
                overrideDao = overrideDao,
                followedActressDao = followedDao,
                crossSiteActressResolver = buildResolver(mappingDao, scope),
                transactionRunner = runner
            )
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "en:mikami yua",
                    normalizedEnglishKey = "mikami yua",
                    updatedAt = 1L
                )
            )
            overrideDao.upsertCalls = 0
            overrideDao.failOnUpsertCall = 2
            val base = ActressProfile(
                name = "Yua Mikami",
                avatarUrl = "https://123av.example/yua.jpg",
                siteId = DEFAULT_SITE_ID
            )

            expectFailure {
                repo.saveCustomAvatar(
                    siteId = DEFAULT_SITE_ID,
                    sitePath = "/cn/actresses/yua-mikami",
                    baseProfile = base,
                    peerMatch = null,
                    avatarUrl = "https://custom.example/yua.jpg"
                )
            }

            val original = overrideDao.store["en:mikami yua"]
            assertNotNull(original)
            assertEquals("先行的路径回填 upsert 应随事务回滚", "", original?.site123avPath)
            assertEquals("", original?.customAvatarUrl)
            assertTrue(runner.transactionCount >= 1)

            overrideDao.failOnUpsertCall = null
            followedDao.upsert(
                FollowedActressEntity(
                    path = "/cn/actresses/yua-mikami",
                    name = "Yua Mikami",
                    avatarUrl = "https://123av.example/yua.jpg",
                    meta = "",
                    followedAt = 1L
                )
            )
            val saved = repo.saveCustomAvatar(
                siteId = DEFAULT_SITE_ID,
                sitePath = "/cn/actresses/yua-mikami",
                baseProfile = base,
                peerMatch = null,
                avatarUrl = "https://custom.example/yua.jpg"
            )
            assertEquals("https://custom.example/yua.jpg", saved.avatarUrl)
            assertEquals(
                "https://custom.example/yua.jpg",
                followedDao.get("/cn/actresses/yua-mikami")?.avatarUrl
            )
        } finally {
            scope.cancel()
        }
    }
}
