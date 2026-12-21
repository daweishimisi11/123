package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.AppJson
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressFeedDao
import com.av123.video.data.db.FollowedActressFeedEntity
import com.av123.video.data.db.FollowedActressGroupDao
import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedActressMergeServiceTest {

    private class FakeFollowedActressDao : FollowedActressDao {
        val store = linkedMapOf<String, FollowedActressEntity>()
        private val state = MutableStateFlow<List<FollowedActressEntity>>(emptyList())
        var upsertCount = 0
            private set
        var deleteCount = 0
            private set

        private fun publish() {
            state.value = store.values.toList()
        }
        override fun observeAll(): Flow<List<FollowedActressEntity>> = state
        override fun observeByPath(path: String): Flow<FollowedActressEntity?> =
            state.map { list -> list.firstOrNull { it.path == path } }
        override fun observeByJapaneseName(japaneseName: String): Flow<FollowedActressEntity?> =
            state.map { list -> list.firstOrNull { it.japaneseName == japaneseName && it.japaneseName.isNotBlank() } }
        override suspend fun get(path: String): FollowedActressEntity? = store[path]
        override suspend fun getByJapaneseName(japaneseName: String): FollowedActressEntity? =
            store.values.firstOrNull { it.japaneseName == japaneseName && it.japaneseName.isNotBlank() }
        override suspend fun getAll(): List<FollowedActressEntity> = store.values.toList()
        override suspend fun upsert(entity: FollowedActressEntity) {
            upsertCount++
            store[entity.path] = entity
            publish()
        }
        override suspend fun upsertAll(entities: List<FollowedActressEntity>) {
            entities.forEach { store[it.path] = it }
            publish()
        }
        override suspend fun updateUnreadFlag(path: String, hasUnreadUpdate: Boolean) {
            store[path]?.let {
                store[path] = it.copy(hasUnreadUpdate = hasUnreadUpdate)
                publish()
            }
        }
        override suspend fun delete(path: String) {
            deleteCount++
            store.remove(path)
            publish()
        }
        override suspend fun clear() {
            store.clear()
            publish()
        }
    }

    private class FakeGroupDao : FollowedActressGroupDao {
        val groups = linkedMapOf<Long, FollowedActressGroupEntity>()
        val items = mutableListOf<FollowedActressGroupItemEntity>()
        override fun observeGroups(): Flow<List<FollowedActressGroupEntity>> = MutableStateFlow(groups.values.toList())
        override fun observeItems(): Flow<List<FollowedActressGroupItemEntity>> = MutableStateFlow(items.toList())
        override suspend fun getAll(): List<FollowedActressGroupEntity> = groups.values.toList()
        override suspend fun nextSortOrder(): Int = (groups.values.maxOfOrNull { it.sortOrder } ?: -1) + 1
        override suspend fun getAllItems(): List<FollowedActressGroupItemEntity> = items.toList()
        override suspend fun count(): Int = groups.size
        override suspend fun findByName(name: String): FollowedActressGroupEntity? = groups.values.firstOrNull { it.name == name }
        override suspend fun get(groupId: Long): FollowedActressGroupEntity? = groups[groupId]
        override suspend fun insert(entity: FollowedActressGroupEntity): Long {
            val id = if (entity.groupId > 0) entity.groupId else (groups.keys.maxOrNull() ?: 0L) + 1
            groups[id] = entity.copy(groupId = id)
            return id
        }
        override suspend fun rename(groupId: Long, name: String) {
            groups[groupId]?.let { groups[groupId] = it.copy(name = name) }
        }
        override suspend fun setSortOrder(groupId: Long, sortOrder: Int) {
            groups[groupId]?.let { groups[groupId] = it.copy(sortOrder = sortOrder) }
        }
        override suspend fun delete(groupId: Long) {
            groups.remove(groupId)
            items.removeAll { it.groupId == groupId }
        }
        override suspend fun upsertItems(items: List<FollowedActressGroupItemEntity>) {
            val keys = items.map { it.groupId to it.actressPath }.toSet()
            this.items.removeAll { (it.groupId to it.actressPath) in keys }
            this.items.addAll(items)
        }
        override suspend fun removeItemsChunk(groupId: Long, actressPaths: Collection<String>) {
            items.removeAll { it.groupId == groupId && it.actressPath in actressPaths }
        }
        override suspend fun deleteItemsForActress(actressPath: String) {
            items.removeAll { it.actressPath == actressPath }
        }
        override suspend fun clearItems() { items.clear() }
        override suspend fun clearGroups() { groups.clear() }
    }

    private class FakeFeedDao : FollowedActressFeedDao {
        val store = linkedMapOf<Pair<String, String>, FollowedActressFeedEntity>()
        override fun observeAll(): Flow<List<FollowedActressFeedEntity>> = MutableStateFlow(store.values.toList())
        override suspend fun getByActress(actressPath: String): List<FollowedActressFeedEntity> =
            store.values.filter { it.actressPath == actressPath }
        override suspend fun getByActressAndSite(actressPath: String, siteId: String): FollowedActressFeedEntity? =
            store[actressPath to siteId]
        override suspend fun upsert(entity: FollowedActressFeedEntity) {
            store[entity.actressPath to entity.siteId] = entity
        }
        override suspend fun deleteByActress(actressPath: String) {
            store.keys.removeAll { it.first == actressPath }
        }
        override suspend fun clear() { store.clear() }
    }

    private class FakeMappingDao : ActressMappingDao {
        val store = linkedMapOf<String, ActressMappingEntity>()
        override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = store[matchKey]
        override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? =
            store.values.firstOrNull { it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank() }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? =
            store.values.firstOrNull { it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank() }
        override suspend fun findBySitePath(path: String): ActressMappingEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override fun observeAll(): Flow<List<ActressMappingEntity>> = MutableStateFlow(store.values.toList())
        override suspend fun getAll(): List<ActressMappingEntity> = store.values.toList()
        override suspend fun getManualBindings(): List<ActressMappingEntity> = store.values.filter { it.isManualBinding }
        override suspend fun upsert(entity: ActressMappingEntity) { store[entity.matchKey] = entity }
        override suspend fun upsertAll(entities: List<ActressMappingEntity>) { entities.forEach { store[it.matchKey] = it } }
        override suspend fun deleteByMatchKey(matchKey: String) { store.remove(matchKey) }
        override suspend fun clear() { store.clear() }
    }

    private class FakeOverrideDao : ActressOverrideDao {
        val store = linkedMapOf<String, ActressOverrideEntity>()
        override fun observeAll(): Flow<List<ActressOverrideEntity>> = MutableStateFlow(store.values.toList())
        override suspend fun getAll(): List<ActressOverrideEntity> = store.values.toList()
        override suspend fun getByKey(overrideKey: String): ActressOverrideEntity? = store[overrideKey]
        override suspend fun findBySitePath(path: String): ActressOverrideEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String): List<ActressOverrideEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findByJapaneseName(normalizedJapaneseName: String): ActressOverrideEntity? =
            store.values.firstOrNull { it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank() }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressOverrideEntity? =
            store.values.firstOrNull { it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank() }
        override suspend fun upsert(entity: ActressOverrideEntity) { store[entity.overrideKey] = entity }
        override suspend fun upsertAll(entities: List<ActressOverrideEntity>) { entities.forEach { store[it.overrideKey] = it } }
        override suspend fun clearCustomAvatar(overrideKey: String, updatedAt: Long) {
            store[overrideKey]?.let { store[overrideKey] = it.copy(customAvatarUrl = "", updatedAt = updatedAt) }
        }
        override suspend fun clearTpdbFields(overrideKey: String, updatedAt: Long) {
            store[overrideKey]?.let {
                store[overrideKey] = it.copy(
                    tpdbPerformerId = "", tpdbName = "", tpdbJapaneseName = "", tpdbAvatarUrl = "",
                    forceUseTpdbAvatar = false, tpdbAge = "", tpdbHeight = "", tpdbMeasurements = "",
                    tpdbCup = "", tpdbDebut = "", tpdbAliasesJson = "", tpdbBio = "", updatedAt = updatedAt
                )
            }
        }
        override suspend fun deleteByKey(overrideKey: String) { store.remove(overrideKey) }
        override suspend fun clear() { store.clear() }
    }

    private val videosSerializer = ListSerializer(Video.serializer())

    private fun feedJson(videos: List<Video>): String =
        AppJson.encodeToString(videosSerializer, videos)

    private fun video(id: String): Video =
        Video(id = id, title = id, category = "", detailPath = "/v/$id")

    @Test
    fun `mergeFollowedActresses merges fields groups feeds overrides mappings and is idempotent`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val followedDao = FakeFollowedActressDao()
            val groupDao = FakeGroupDao()
            val feedDao = FakeFeedDao()
            val mappingDao = FakeMappingDao()
            val overrideDao = FakeOverrideDao()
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
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )
            val overrideRepo = ActressOverrideRepository(
                overrideDao = overrideDao,
                followedActressDao = followedDao,
                crossSiteActressResolver = resolver,
                ltxBaseUrlProvider = { "https://ltxjav.example" },
                clockMs = { 9000L }
            )

            followedDao.upsert(
                FollowedActressEntity(
                    path = "/cn/actresses/a",
                    name = "Primary",
                    avatarUrl = "https://ltxjav.example/a.jpg",
                    meta = "metaP",
                    followedAt = 200L,
                    primarySiteId = DEFAULT_SITE_ID,
                    japaneseName = "日文",
                    sitePathsJson = """{"123av":"/cn/actresses/a","ltxjav":"/idol/a"}""",
                    hasUnreadUpdate = false,
                    siteAliasPathsJson = """{"123av":["/cn/actresses/a"],"ltxjav":["/idol/a"]}""",
                    retiredPathsJson = """["/idol/a2"]"""
                )
            )
            followedDao.upsert(
                FollowedActressEntity(
                    path = "/idol/a2",
                    name = "Dup",
                    avatarUrl = "https://img.123av.example/a.jpg",
                    meta = "",
                    followedAt = 100L,
                    primarySiteId = LTXJAV_SITE_ID,
                    japaneseName = "日文（别名）",
                    sitePathsJson = """{"ltxjav":"/idol/a2"}""",
                    hasUnreadUpdate = true,
                    siteAliasPathsJson = """{"ltxjav":["/idol/a2"]}""",
                    retiredPathsJson = """["/idol/old"]"""
                )
            )
            groupDao.upsertItems(
                listOf(
                    FollowedActressGroupItemEntity(1L, "/cn/actresses/a", 1L),
                    FollowedActressGroupItemEntity(1L, "/idol/a2", 1L),
                    FollowedActressGroupItemEntity(2L, "/idol/a2", 2L)
                )
            )
            val v1 = video("v1")
            val v2 = video("v2")
            val v3 = video("v3")
            feedDao.upsert(FollowedActressFeedEntity("/cn/actresses/a", DEFAULT_SITE_ID, feedJson(listOf(v1)), 10L))
            feedDao.upsert(FollowedActressFeedEntity("/idol/a2", DEFAULT_SITE_ID, feedJson(listOf(v1, v3)), 20L))
            feedDao.upsert(FollowedActressFeedEntity("/idol/a2", LTXJAV_SITE_ID, feedJson(listOf(v2)), 30L))
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "ja:日文",
                    site123avPath = "/cn/actresses/a",
                    siteLtxPath = "/idol/a",
                    normalizedJapaneseName = "日文",
                    customAvatarUrl = "https://custom.example/a.jpg",
                    updatedAt = 10L
                )
            )
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "path:/idol/a2",
                    siteLtxPath = "/idol/a2",
                    tpdbName = "TPDB",
                    updatedAt = 20L
                )
            )
            mappingDao.upsert(
                ActressMappingEntity(
                    matchKey = "manual:dup",
                    site123avPath = "/cn/actresses/a",
                    siteLtxPath = "/idol/a2",
                    displayName = "Dup",
                    avatarUrl = "",
                    isNegativeHit = false,
                    expiresAt = 1L,
                    updatedAt = 1L,
                    isManualBinding = true
                )
            )
            mappingDao.upsert(
                ActressMappingEntity(
                    matchKey = "ja:old",
                    site123avPath = "/cn/actresses/a",
                    siteLtxPath = "/idol/old",
                    displayName = "Old",
                    avatarUrl = "",
                    isNegativeHit = false,
                    expiresAt = 1L,
                    updatedAt = 1L
                )
            )

            val service = FollowedActressMergeService(
                followedDao = followedDao,
                groupDao = groupDao,
                feedDao = feedDao,
                mappingDao = mappingDao,
                overrideDao = overrideDao,
                overrideRepository = overrideRepo,
                ltxBaseUrlProvider = { "https://ltxjav.example" },
                clockMs = { 9000L }
            )

            assertTrue(service.mergeFollowedActresses("/cn/actresses/a", "/idol/a2"))
            assertNull(followedDao.get("/idol/a2"))
            val primary = followedDao.get("/cn/actresses/a")
            assertNotNull(primary)
            assertEquals("/cn/actresses/a", primary?.path)
            assertEquals(100L, primary?.followedAt)
            assertTrue(primary?.hasUnreadUpdate == true)
            assertEquals("日文（别名）", primary?.japaneseName)
            assertEquals("https://img.123av.example/a.jpg", primary?.avatarUrl)
            assertEquals("metaP", primary?.meta)

            val model = primary!!.toModel()
            assertEquals("/cn/actresses/a", model.sitePaths[DEFAULT_SITE_ID])
            assertEquals("/idol/a", model.sitePaths[LTXJAV_SITE_ID])
            assertEquals(listOf("/idol/a", "/idol/a2"), model.pathsForSite(LTXJAV_SITE_ID))
            assertFalse("/idol/a2" in model.retiredPaths)
            assertTrue("/idol/old" in model.retiredPaths)

            val primaryGroupIds = groupDao.getAllItems().filter { it.actressPath == "/cn/actresses/a" }
                .map { it.groupId }.toSet()
            assertEquals(setOf(1L, 2L), primaryGroupIds)
            assertTrue(groupDao.getAllItems().none { it.actressPath == "/idol/a2" })

            val primaryFeed123 = feedDao.getByActressAndSite("/cn/actresses/a", DEFAULT_SITE_ID)
            assertEquals(listOf("v1", "v3"), primaryFeed123?.let { decodeIds(it.videosJson) })
            val primaryFeedLtx = feedDao.getByActressAndSite("/cn/actresses/a", LTXJAV_SITE_ID)
            assertEquals(listOf("v2"), primaryFeedLtx?.let { decodeIds(it.videosJson) })
            assertTrue(feedDao.getByActress("/idol/a2").isEmpty())

            assertEquals(1, overrideDao.store.size)
            val mergedOverride = overrideDao.store.values.single()
            assertEquals("/cn/actresses/a", mergedOverride.site123avPath)
            assertEquals("/idol/a", mergedOverride.siteLtxPath)
            assertEquals("https://custom.example/a.jpg", mergedOverride.customAvatarUrl)
            assertEquals("TPDB", mergedOverride.tpdbName)

            assertEquals(1, mappingDao.store.size)
            val mapping = mappingDao.store["manual:dup"]
            assertNotNull(mapping)
            assertEquals("/cn/actresses/a", mapping?.site123avPath)
            assertEquals("/idol/a", mapping?.siteLtxPath)
            assertTrue(mapping?.isManualBinding == true)
            assertNull(mappingDao.store["ja:old"])

            val upsertsAfterMerge = followedDao.upsertCount
            val deletesAfterMerge = followedDao.deleteCount
            assertFalse(service.mergeFollowedActresses("/cn/actresses/a", "/idol/a2"))
            assertEquals(upsertsAfterMerge, followedDao.upsertCount)
            assertEquals(deletesAfterMerge, followedDao.deleteCount)
            assertEquals(1, overrideDao.store.size)
            assertEquals(2, groupDao.getAllItems().size)
        } finally {
            scope.cancel()
        }
    }

    private fun decodeIds(json: String): List<String> =
        AppJson.decodeFromString(videosSerializer, json).map { it.id }

    @Test
    fun `removeAliasPath removes non-primary alias without retiring and promotes when primary removed`() = runBlocking {
        val followedDao = FakeFollowedActressDao()
        val mappingDao = FakeMappingDao()
        val overrideDao = FakeOverrideDao()
        followedDao.upsert(
            FollowedActressEntity(
                path = "/idol/a",
                name = "A",
                avatarUrl = "",
                meta = "",
                followedAt = 1L,
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "あ",
                sitePathsJson = """{"ltxjav":"/idol/a"}""",
                siteAliasPathsJson = """{"ltxjav":["/idol/a","/idol/b","/idol/c"]}"""
            )
        )
        mappingDao.upsert(
            ActressMappingEntity(
                matchKey = "ja:あ",
                site123avPath = "/cn/actresses/a",
                siteLtxPath = "/idol/a",
                displayName = "A",
                avatarUrl = "",
                isNegativeHit = false,
                expiresAt = Long.MAX_VALUE,
                updatedAt = 1L
            )
        )
        overrideDao.upsert(
            ActressOverrideEntity(
                overrideKey = "ja:あ",
                site123avPath = "/cn/actresses/a",
                siteLtxPath = "/idol/a",
                updatedAt = 1L
            )
        )
        val service = FollowedActressMergeService(
            followedDao = followedDao,
            mappingDao = mappingDao,
            overrideDao = overrideDao
        )

        assertTrue(service.removeAliasPath("/idol/a", LTXJAV_SITE_ID, "/idol/b?page=2"))
        var model = followedDao.get("/idol/a")!!.toModel()
        assertEquals(listOf("/idol/a", "/idol/c"), model.pathsForSite(LTXJAV_SITE_ID))
        assertEquals("/idol/a", model.sitePaths[LTXJAV_SITE_ID])
        assertTrue(model.retiredPaths.isEmpty())

        assertFalse(service.removeAliasPath("/idol/a", LTXJAV_SITE_ID, "/idol/zzz"))
        assertFalse(service.removeAliasPath("/idol/a", LTXJAV_SITE_ID, "/idol/b"))

        // 移除当前首选且存在剩余存活路径时晋升剩余路径并同步映射/覆盖，且不写墓碑
        assertTrue(service.removeAliasPath("/idol/a", LTXJAV_SITE_ID, "/idol/a"))
        model = followedDao.get("/idol/a")!!.toModel()
        assertEquals("/idol/c", model.sitePaths[LTXJAV_SITE_ID])
        assertEquals(listOf("/idol/c"), model.pathsForSite(LTXJAV_SITE_ID))
        assertTrue(model.retiredPaths.isEmpty())
        assertEquals("/idol/c", mappingDao.store.values.single().siteLtxPath)
        assertEquals("/idol/c", overrideDao.store.values.single().siteLtxPath)

        // 同站仅剩最后一条时不允许移除
        assertFalse(service.removeAliasPath("/idol/a", LTXJAV_SITE_ID, "/idol/c"))
        assertEquals(listOf("/idol/c"), followedDao.get("/idol/a")!!.toModel().pathsForSite(LTXJAV_SITE_ID))
    }

    @Test
    fun `applyFeedSelfHeal delegates to repository self-heal methods`() = runBlocking {
        val followedDao = FakeFollowedActressDao()
        followedDao.upsert(
            FollowedActressEntity(
                path = "/idol/a",
                name = "A",
                avatarUrl = "",
                meta = "",
                followedAt = 1L,
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "あ",
                sitePathsJson = """{"ltxjav":"/idol/a"}""",
                siteAliasPathsJson = """{"ltxjav":["/idol/a","/idol/b"]}"""
            )
        )
        val repository = FollowedActressRepository(followedDao)
        val service = FollowedActressMergeService(
            followedDao = followedDao,
            followedRepository = repository
        )
        service.applyFeedSelfHeal(
            actressPath = "/idol/a",
            deadPathsBySite = mapOf(LTXJAV_SITE_ID to listOf("/idol/b"))
        )
        val model = followedDao.get("/idol/a")!!.toModel()
        assertEquals(listOf("/idol/a"), model.pathsForSite(LTXJAV_SITE_ID))
        assertTrue("/idol/b" in model.retiredPaths)
    }
}
