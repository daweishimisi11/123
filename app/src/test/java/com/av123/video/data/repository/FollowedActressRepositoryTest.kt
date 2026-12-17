package com.av123.video.data.repository

import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressFeedDao
import com.av123.video.data.db.FollowedActressFeedEntity
import com.av123.video.data.db.FollowedActressGroupDao
import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedActressRepositoryTest {

    private class FakeFollowedActressDao : FollowedActressDao {
        private val state = MutableStateFlow<List<FollowedActressEntity>>(emptyList())
        var upsertCount = 0
            private set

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
            upsertCount++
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

    private class FakeFollowedActressGroupDao : FollowedActressGroupDao {
        private var nextId = 1L
        private val groupsState = MutableStateFlow<List<FollowedActressGroupEntity>>(emptyList())
        private val itemsState = MutableStateFlow<List<FollowedActressGroupItemEntity>>(emptyList())

        override fun observeGroups(): Flow<List<FollowedActressGroupEntity>> =
            groupsState.map { list -> list.sortedByOrder() }
        override fun observeItems(): Flow<List<FollowedActressGroupItemEntity>> = itemsState
        override suspend fun getAll(): List<FollowedActressGroupEntity> =
            groupsState.value.sortedByOrder()
        private fun List<FollowedActressGroupEntity>.sortedByOrder() =
            sortedWith(
                compareBy<FollowedActressGroupEntity> { it.sortOrder }
                    .thenByDescending { it.createdAt }
                    .thenBy { it.groupId }
            )
        override suspend fun nextSortOrder(): Int =
            (groupsState.value.maxOfOrNull { it.sortOrder } ?: -1) + 1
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
        override suspend fun clearItems() { itemsState.value = emptyList() }
        override suspend fun clearGroups() { groupsState.value = emptyList() }
    }

    private class FakeFollowedActressFeedDao : FollowedActressFeedDao {
        private val state = MutableStateFlow<List<FollowedActressFeedEntity>>(emptyList())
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
            state.value = state.value.filterNot { it.actressPath == actressPath }
        }
        override suspend fun clear() { state.value = emptyList() }
    }

    private class FakeActressMappingDao : ActressMappingDao {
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

    private class FakeActressOverrideDao : ActressOverrideDao {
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

    @Test
    fun `group name truncates to thirty characters on create and rename`() = runBlocking {
        val repo = FollowedActressRepository(
            dao = FakeFollowedActressDao(),
            groupDao = FakeFollowedActressGroupDao()
        )
        val overlong = "x".repeat(MAX_FOLLOW_GROUP_NAME_LENGTH + 1)

        val created = repo.createGroup(overlong) as FollowGroupEditResult.Success
        assertEquals(MAX_FOLLOW_GROUP_NAME_LENGTH, created.group.name.length)
        assertEquals("x".repeat(MAX_FOLLOW_GROUP_NAME_LENGTH), created.group.name)

        val renamed = repo.renameGroup(created.group.id, overlong + "y") as FollowGroupEditResult.Success
        assertEquals(MAX_FOLLOW_GROUP_NAME_LENGTH, renamed.group.name.length)
        assertEquals("x".repeat(MAX_FOLLOW_GROUP_NAME_LENGTH), renamed.group.name)

        // 截断后的同名再建会被判定为重名
        assertTrue(repo.createGroup(overlong) is FollowGroupEditResult.DuplicateName)
    }

    @Test
    fun `unfollow removes actress and restore re-follows cleanly`() = runBlocking {
        val repo = FollowedActressRepository(FakeFollowedActressDao())
        val actress = FollowedActress(path = "/actress/1", name = "测试演员")

        repo.follow(actress)
        assertTrue(repo.isFollowed(actress.path).first())

        repo.unfollow(actress.path)
        assertFalse(repo.isFollowed(actress.path).first())
        assertTrue(repo.actresses.first().isEmpty())

        repo.follow(actress)
        assertTrue(repo.isFollowed(actress.path).first())
    }

    @Test
    fun `follow and groups preserve 123av avatar, evict LTX avatar, and assign memberships`() = runBlocking {
        val evicted = mutableListOf<String>()
        val repo = FollowedActressRepository(
            dao = FakeFollowedActressDao(),
            groupDao = FakeFollowedActressGroupDao(),
            feedDao = FakeFollowedActressFeedDao(),
            ltxBaseUrlProvider = { "https://ltxjav.example" },
            onEvictLtxAvatar = { evicted += it }
        )

        val g1 = (repo.createGroup("常看") as FollowGroupEditResult.Success).group
        assertTrue(repo.createGroup("常看") is FollowGroupEditResult.DuplicateName)

        // Follow first from LTX with LTX avatar
        val ltxActress = FollowedActress(
            path = "/idol/kanna-seto",
            name = "Kanna Seto",
            avatarUrl = "https://ltxjav.example/avatars/kanna-seto.webp",
            primarySiteId = LTXJAV_SITE_ID,
            japaneseName = "瀬戸環奈"
        )
        repo.followWithGroups(ltxActress, setOf(g1.id))
        assertEquals(setOf(g1.id), repo.groupIdsForActress("/idol/kanna-seto", "瀬戸環奈"))

        // Upgrade via 123av avatar -> replaces LTX avatar and evicts old URL
        repo.upgradeAvatarTo123(
            path = "/cn/actresses/kanna-seto",
            japaneseName = "瀬戸環奈",
            avatarUrl123 = "https://img.123av.example/actresses/kanna-seto.jpg"
        )
        assertEquals(listOf("https://ltxjav.example/avatars/kanna-seto.webp"), evicted)
        assertEquals(
            "https://img.123av.example/actresses/kanna-seto.jpg",
            repo.actresses.first().single().avatarUrl
        )

        // Following again from LTX with LTX avatar will NOT overwrite 123av avatar
        repo.follow(ltxActress.copy(avatarUrl = "https://ltxjav.example/avatars/kanna-seto.webp"))
        assertEquals(
            "https://img.123av.example/actresses/kanna-seto.jpg",
            repo.actresses.first().single().avatarUrl
        )

        // Persist and read feed cache
        val sampleVideo = Video(id = "v1", title = "V1", category = "", detailPath = "/cn/v/v1", siteId = DEFAULT_SITE_ID)
        repo.saveFeed("/idol/kanna-seto", DEFAULT_SITE_ID, listOf(sampleVideo))
        val cachedFeeds = repo.feeds.first()
        assertEquals(1, cachedFeeds.size)
        assertEquals("v1", cachedFeeds.single().videos.single().id)

        // Delete group keeps actress followed
        repo.deleteGroup(g1.id)
        assertTrue(repo.isFollowed("/idol/kanna-seto", "瀬戸環奈").first())
        assertTrue(repo.groupIdsForActress("/idol/kanna-seto", "瀬戸環奈").isEmpty())
    }

    @Test
    fun `english-only followed actress syncs across sites, links paths, backfills jaName, and rejects ja conflicts`() = runBlocking {
        val repo = FollowedActressRepository(FakeFollowedActressDao())

        // 1. Follow on 123av without Japanese name (inverted word order)
        repo.follow(
            FollowedActress(
                path = "/cn/actresses/nanatsumori-riri",
                name = "Nanatsumori Riri",
                primarySiteId = DEFAULT_SITE_ID,
                japaneseName = ""
            )
        )
        assertTrue(repo.isFollowed("/idol/riri-nanatsumori", "", "Riri Nanatsumori").first())

        // 2. linkSitePath binds LTX path and backfills Japanese name
        repo.linkSitePath(
            path = "/cn/actresses/nanatsumori-riri",
            japaneseName = "",
            targetSiteId = LTXJAV_SITE_ID,
            targetPath = "/idol/riri-nanatsumori",
            targetJapaneseName = "七ツ森りり",
            name = "Nanatsumori Riri"
        )
        val synced = repo.actresses.first().single()
        assertEquals("七ツ森りり", synced.japaneseName)
        assertEquals("/idol/riri-nanatsumori", synced.pathForSite(LTXJAV_SITE_ID))

        // 3. Conflicting Japanese name must NOT match even with similar English
        assertFalse(repo.isFollowed("/idol/riri-other", "別名りり", "Riri Nanatsumori").first())

        // 4. Unfollow from peer site removes unified record
        repo.unfollow("/idol/riri-nanatsumori", "", "Riri Nanatsumori")
        assertTrue(repo.actresses.first().isEmpty())
    }

    @Test
    fun `unread update flag persists and clears cleanly without resetting lastUpdatedAt or touching feed`() = runBlocking {
        val repo = FollowedActressRepository(
            dao = FakeFollowedActressDao(),
            feedDao = FakeFollowedActressFeedDao()
        )
        val actress = FollowedActress(path = "/cn/actresses/a1", name = "A1")
        repo.follow(actress)
        repo.saveFeed(actress.path, DEFAULT_SITE_ID, listOf(Video(id = "v1", title = "V1", category = "")))

        assertEquals(1, repo.getFeed(actress.path, DEFAULT_SITE_ID)?.videos?.size)
        val initial = repo.actresses.first().single()
        assertFalse(initial.hasUnreadUpdate)
        assertEquals(0L, initial.lastUpdatedAt)

        val firstUpdateTs = initial.followedAt + 10_000L
        repo.markUnreadUpdate(actress.path, hasUpdate = true, updatedAtMs = firstUpdateTs)
        val afterFirstMark = repo.actresses.first().single()
        assertTrue(afterFirstMark.hasUnreadUpdate)
        assertEquals(firstUpdateTs, afterFirstMark.lastUpdatedAt)

        // 即使已有未读标记，后续再次发现更新仍会推进 lastUpdatedAt
        val secondUpdateTs = firstUpdateTs + 5_000L
        repo.markUnreadUpdate(actress.path, hasUpdate = true, updatedAtMs = secondUpdateTs)
        val afterSecondMark = repo.actresses.first().single()
        assertTrue(afterSecondMark.hasUnreadUpdate)
        assertEquals(secondUpdateTs, afterSecondMark.lastUpdatedAt)

        // 点击进入详情仅消除小红点，不回退 lastUpdatedAt
        repo.clearUnreadUpdate(actress.path)
        val afterClear = repo.actresses.first().single()
        assertFalse(afterClear.hasUnreadUpdate)
        assertEquals(secondUpdateTs, afterClear.lastUpdatedAt)
    }

    @Test
    fun `groups are reorderable by full order and new groups append last`() = runBlocking {
        val repo = FollowedActressRepository(
            dao = FakeFollowedActressDao(),
            groupDao = FakeFollowedActressGroupDao()
        )
        val a = (repo.createGroup("A") as FollowGroupEditResult.Success).group
        val b = (repo.createGroup("B") as FollowGroupEditResult.Success).group
        val c = (repo.createGroup("C") as FollowGroupEditResult.Success).group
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

        val d = (repo.createGroup("D") as FollowGroupEditResult.Success).group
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
    fun `upgradeAvatarTo123 preserves and upgrades alias-bearing japaneseDisplayName`() = runBlocking {
        val repo = FollowedActressRepository(
            dao = FakeFollowedActressDao(),
            ltxBaseUrlProvider = { "https://ltxjav.example" }
        )
        // 1. 初始已关注仅含主名，无别名括号
        repo.follow(
            FollowedActress(
                path = "/idol/kana-morisawa",
                name = "Kana Morisawa",
                avatarUrl = "https://ltxjav.example/avatars/kana.webp",
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "森沢カナ"
            )
        )

        // 2. 从 123 补全头像并传入带括号别名展示名 -> 升级为全角括号展示名，且不丢失括号
        repo.upgradeAvatarTo123(
            path = "/idol/kana-morisawa",
            japaneseName = "森沢カナ(飯岡カナコ)",
            avatarUrl123 = "https://img.123av.example/actresses/kana.jpg",
            name = "Kana Morisawa"
        )
        assertEquals("森沢カナ（飯岡カナコ）", repo.actresses.first().single().japaneseName)

        // 3. 后续仅传入主名时不会把已有带括号的展示名覆盖回退
        repo.upgradeAvatarTo123(
            path = "/idol/kana-morisawa",
            japaneseName = "森沢カナ",
            avatarUrl123 = "https://img.123av.example/actresses/kana-2.jpg",
            name = "Kana Morisawa"
        )
        assertEquals("森沢カナ（飯岡カナコ）", repo.actresses.first().single().japaneseName)
    }

    @Test
    fun `toModel does not backfill retired primary path and normalizes aliases`() {
        val retiredPrimary = FollowedActressEntity(
            path = "/cn/actresses/a1",
            name = "A1",
            avatarUrl = "",
            meta = "",
            followedAt = 1L,
            primarySiteId = DEFAULT_SITE_ID,
            japaneseName = "",
            sitePathsJson = "{}",
            siteAliasPathsJson = "{}",
            retiredPathsJson = """["/cn/actresses/a1"]"""
        ).toModel()
        assertTrue(retiredPrimary.pathsForSite(DEFAULT_SITE_ID).isEmpty())
        assertTrue(retiredPrimary.allLivePaths().isEmpty())
        assertFalse(retiredPrimary.matches("/cn/actresses/a1"))

        val model = FollowedActressEntity(
            path = "/cn/actresses/a1",
            name = "A1",
            avatarUrl = "",
            meta = "",
            followedAt = 1L,
            primarySiteId = DEFAULT_SITE_ID,
            japaneseName = "",
            sitePathsJson = """{"ltxjav":"/idol/a?page=2"}""",
            siteAliasPathsJson = """{"ltxjav":["/idol/a/","/idol/a?x=1","/idol/old"],"123av":["/cn/actresses/a1/"]}""",
            retiredPathsJson = """["/idol/old/","/idol/old",""]"""
        ).toModel()
        assertEquals(mapOf(LTXJAV_SITE_ID to "/idol/a"), model.sitePaths)
        assertEquals(listOf("/idol/a"), model.siteAliasPaths[LTXJAV_SITE_ID])
        assertEquals(listOf("/cn/actresses/a1"), model.siteAliasPaths[DEFAULT_SITE_ID])
        assertEquals(setOf("/idol/old"), model.retiredPaths)
        assertTrue(model.matches("/idol/a?x=1"))
        assertFalse(model.matches("/idol/old"))
    }

    @Test
    fun `same-site multi paths pathsForSite allLivePaths and linkSitePath append alias`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val repo = FollowedActressRepository(dao)
        repo.follow(
            FollowedActress(
                path = "/idol/a",
                name = "A",
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "あ"
            )
        )
        val afterFollow = dao.upsertCount
        repo.linkSitePath(
            path = "/idol/a",
            japaneseName = "あ",
            targetSiteId = LTXJAV_SITE_ID,
            targetPath = "/idol/b?page=2"
        )
        val model = repo.actresses.first().single()
        assertEquals("/idol/a", model.pathForSite(LTXJAV_SITE_ID))
        assertEquals(listOf("/idol/a", "/idol/b"), model.pathsForSite(LTXJAV_SITE_ID))
        assertEquals(setOf("/idol/a", "/idol/b"), model.allLivePaths())
        assertEquals(afterFollow + 1, dao.upsertCount)

        repo.linkSitePath(
            path = "/idol/a",
            japaneseName = "あ",
            targetSiteId = LTXJAV_SITE_ID,
            targetPath = "/idol/b/"
        )
        assertEquals(afterFollow + 1, dao.upsertCount)
    }

    @Test
    fun `re-follow wakes retired path while keeping primary key stable`() = runBlocking {
        val dao = FakeFollowedActressDao()
        dao.upsert(
            FollowedActressEntity(
                path = "/idol/a",
                name = "A",
                avatarUrl = "",
                meta = "",
                followedAt = 1L,
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "あ",
                sitePathsJson = """{"ltxjav":"/idol/a"}""",
                siteAliasPathsJson = """{"ltxjav":["/idol/a","/idol/b"]}""",
                retiredPathsJson = """["/idol/b"]"""
            )
        )
        val repo = FollowedActressRepository(dao)
        assertFalse(repo.isFollowed("/idol/b", "あ").first())

        repo.follow(
            FollowedActress(
                path = "/idol/b",
                name = "A",
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "あ"
            )
        )
        assertNull(dao.get("/idol/b"))
        val model = dao.get("/idol/a")!!.toModel()
        assertFalse("/idol/b" in model.retiredPaths)
        assertTrue(model.matches("/idol/b"))
        assertEquals(listOf("/idol/a", "/idol/b"), model.pathsForSite(LTXJAV_SITE_ID))
        assertTrue(repo.isFollowed("/idol/b", "あ").first())
    }

    @Test
    fun `pruneDeadSitePath removes alias retires path preserves groups and is idempotent`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val groupDao = FakeFollowedActressGroupDao()
        val feedDao = FakeFollowedActressFeedDao()
        val repo = FollowedActressRepository(dao, groupDao, feedDao)
        dao.upsert(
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
        groupDao.upsertItems(listOf(FollowedActressGroupItemEntity(1L, "/idol/a", 1L)))
        feedDao.upsert(FollowedActressFeedEntity("/idol/a", LTXJAV_SITE_ID, "[]", 1L))
        val baseUpserts = dao.upsertCount

        assertTrue(repo.pruneDeadSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/b?page=2"))
        val model = dao.get("/idol/a")!!.toModel()
        assertEquals(listOf("/idol/a"), model.pathsForSite(LTXJAV_SITE_ID))
        assertTrue("/idol/b" in model.retiredPaths)
        assertEquals(baseUpserts + 1, dao.upsertCount)
        assertEquals(1, groupDao.getAllItems().size)
        assertEquals(1, feedDao.getByActress("/idol/a").size)

        assertFalse(repo.pruneDeadSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/b"))
        assertEquals(baseUpserts + 1, dao.upsertCount)

        // 唯一路径 404：保留原记录与原 sitePaths，不删除不置空、不写墓碑
        assertFalse(repo.pruneDeadSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/a"))
        val preserved = dao.get("/idol/a")!!.toModel()
        assertEquals("/idol/a", preserved.sitePaths[LTXJAV_SITE_ID])
        assertFalse("/idol/a" in preserved.retiredPaths)
        assertEquals(baseUpserts + 1, dao.upsertCount)
    }

    @Test
    fun `pruneDeadSitePath promotes remaining path when primary dies and syncs mapping and override`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val mappingDao = FakeActressMappingDao()
        val overrideDao = FakeActressOverrideDao()
        val repo = FollowedActressRepository(
            dao = dao,
            actressMappingDao = mappingDao,
            actressOverrideDao = overrideDao
        )
        dao.upsert(
            FollowedActressEntity(
                path = "/idol/a",
                name = "A",
                avatarUrl = "",
                meta = "",
                followedAt = 1L,
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "あ",
                sitePathsJson = """{"ltxjav":"/idol/a"}""",
                siteAliasPathsJson = """{"ltxjav":["/idol/a","/idol/c"]}"""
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

        assertTrue(repo.pruneDeadSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/a"))
        val model = dao.get("/idol/a")!!.toModel()
        assertEquals("/idol/c", model.sitePaths[LTXJAV_SITE_ID])
        assertEquals(listOf("/idol/c"), model.pathsForSite(LTXJAV_SITE_ID))
        assertTrue("/idol/a" in model.retiredPaths)
        assertEquals("/idol/c", mappingDao.store.values.single().siteLtxPath)
        assertEquals("/idol/c", overrideDao.store.values.single().siteLtxPath)
    }

    @Test
    fun `convergeRedirectedSitePath retires requested path and converges to final path`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val mappingDao = FakeActressMappingDao()
        val overrideDao = FakeActressOverrideDao()
        val repo = FollowedActressRepository(
            dao = dao,
            actressMappingDao = mappingDao,
            actressOverrideDao = overrideDao
        )
        dao.upsert(
            FollowedActressEntity(
                path = "/idol/a",
                name = "A",
                avatarUrl = "",
                meta = "",
                followedAt = 1L,
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "あ",
                sitePathsJson = """{"ltxjav":"/idol/a"}""",
                siteAliasPathsJson = """{"ltxjav":["/idol/a"]}"""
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

        assertTrue(repo.convergeRedirectedSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/a?page=2", "/idol/b/"))
        val model = dao.get("/idol/a")!!.toModel()
        assertEquals("/idol/b", model.sitePaths[LTXJAV_SITE_ID])
        assertEquals(listOf("/idol/b"), model.pathsForSite(LTXJAV_SITE_ID))
        assertTrue("/idol/a" in model.retiredPaths)
        assertFalse(model.matches("/idol/a"))
        assertTrue(model.matches("/idol/b"))
        assertEquals("/idol/b", mappingDao.store.values.single().siteLtxPath)
        assertEquals("/idol/b", overrideDao.store.values.single().siteLtxPath)

        val upserts = dao.upsertCount
        assertFalse(repo.convergeRedirectedSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/a", "/idol/b"))
        assertEquals(upserts, dao.upsertCount)
    }

    @Test
    fun `promotePreferredSitePath promotes alias and syncs mapping and override`() = runBlocking {
        val dao = FakeFollowedActressDao()
        val mappingDao = FakeActressMappingDao()
        val overrideDao = FakeActressOverrideDao()
        val repo = FollowedActressRepository(
            dao = dao,
            actressMappingDao = mappingDao,
            actressOverrideDao = overrideDao
        )
        dao.upsert(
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

        assertTrue(repo.promotePreferredSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/b"))
        val model = dao.get("/idol/a")!!.toModel()
        assertEquals("/idol/b", model.sitePaths[LTXJAV_SITE_ID])
        assertEquals(listOf("/idol/b", "/idol/a"), model.pathsForSite(LTXJAV_SITE_ID))
        assertEquals("/idol/b", mappingDao.store.values.single().siteLtxPath)
        assertEquals("/idol/b", overrideDao.store.values.single().siteLtxPath)

        val upserts = dao.upsertCount
        assertFalse(repo.promotePreferredSitePath("/idol/a", LTXJAV_SITE_ID, "/idol/b"))
        assertEquals(upserts, dao.upsertCount)
    }
}
