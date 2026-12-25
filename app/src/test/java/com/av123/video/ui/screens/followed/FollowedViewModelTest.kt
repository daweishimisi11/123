package com.av123.video.ui.screens.followed

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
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
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.prefs.DEFAULT_FOLLOWED_SITE_PREFERENCE
import com.av123.video.data.prefs.FollowedSitePreference
import com.av123.video.data.repository.FollowGroupEditResult
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressMergeService
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FollowedViewModelTest {

    private class InMemoryActressDao : FollowedActressDao {
        private val state = MutableStateFlow<List<FollowedActressEntity>>(emptyList())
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
        override suspend fun clear() { state.value = emptyList() }
    }

    private class InMemoryGroupDao : FollowedActressGroupDao {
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
            val id = nextId++
            groupsState.value = listOf(entity.copy(groupId = id)) + groupsState.value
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
            val set = actressPaths.toSet()
            itemsState.value = itemsState.value.filterNot { it.groupId == groupId && it.actressPath in set }
        }
        override suspend fun deleteItemsForActress(actressPath: String) {
            itemsState.value = itemsState.value.filterNot { it.actressPath == actressPath }
        }
        override suspend fun clearItems() { itemsState.value = emptyList() }
        override suspend fun clearGroups() { groupsState.value = emptyList() }
    }

    private class InMemoryFeedDao : FollowedActressFeedDao {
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

    @Test
    fun `init uses cached feeds without fetching, auto-fetches only uncached, and manual refresh scopes to group`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = FollowedActressRepository(
                dao = InMemoryActressDao(),
                groupDao = InMemoryGroupDao(),
                feedDao = InMemoryFeedDao()
            )
            val group1 = (repo.createGroup("分组一") as FollowGroupEditResult.Success).group
            val a1 = FollowedActress(path = "/cn/actresses/a1", name = "演员A1")
            val a2 = FollowedActress(path = "/cn/actresses/a2", name = "演员A2")
            repo.followWithGroups(a1, setOf(group1.id))
            repo.follow(a2)
            // Seed cache only for a1; a2 has never been fetched
            repo.saveFeed(
                actressPath = a1.path,
                siteId = DEFAULT_SITE_ID,
                videos = listOf(Video(id = "cached-v1", title = "Cached V1", category = ""))
            )

            val fetchCountByPath = linkedMapOf<String, Int>()
            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(
                    path: String,
                    label: String,
                    page: Int,
                    params: Map<String, String>
                ): CategoryPage {
                    fetchCountByPath[path] = (fetchCountByPath[path] ?: 0) + 1
                    val seq = fetchCountByPath.getValue(path)
                    return CategoryPage(
                        videos = listOf(Video(id = "${path.substringAfterLast('/')}-$seq", title = "Video", category = "")),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            }
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(
                                id = DEFAULT_SITE_ID,
                                displayName = "123",
                                baseUrl = "https://123av.example",
                                localePath = "cn",
                                videoPathSegment = "v",
                                parserKind = "123av"
                            )
                        )
                    )
                },
                customSiteFactory = { site }
            )

            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = registry,
                preferredSiteId = DEFAULT_SITE_ID,
                coverResolver = null,
                injectedScope = scope
            )
            val currentActresses = vm.actresses.first { it.size == 2 }
            val currentMemberships = vm.memberships.first { it.isNotEmpty() }

            // a1 had cached feed -> 0 fetches; a2 had no cache -> fetched once automatically
            assertEquals(null, fetchCountByPath[a1.path])
            assertEquals(1, fetchCountByPath[a2.path])
            assertEquals("cached-v1", vm.feeds.value.getValue(a1.path).videos.single().id)
            assertEquals("a2-1", vm.feeds.value.getValue(a2.path).videos.single().id)

            // Scoped group refresh updates only a1 (in group1), leaving a2 untouched
            val g1Members = vm.filterActresses(
                FollowedFilter.Group(group1.id),
                list = currentActresses,
                memberMap = currentMemberships
            )
            vm.refresh(g1Members)
            assertEquals(1, fetchCountByPath[a1.path])
            assertEquals(1, fetchCountByPath[a2.path])
            assertEquals("a1-1", vm.feeds.value.getValue(a1.path).videos.single().id)
            assertFalse(vm.feeds.value.getValue(a1.path).error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `all actresses expanded defaults to collapsed and toggles both ways`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = FollowedViewModel(
                followedActressRepository = FollowedActressRepository(
                    dao = InMemoryActressDao(),
                    groupDao = InMemoryGroupDao(),
                    feedDao = InMemoryFeedDao()
                ),
                siteRegistry = SiteRegistry(bundleProvider = { SiteConfigBundle() }),
                preferredSiteId = DEFAULT_SITE_ID,
                coverResolver = null,
                injectedScope = scope
            )

            // 「全部关注」默认收起 3 行
            assertFalse(vm.allActressesExpanded.value)

            vm.setAllActressesExpanded(true)
            assertTrue(vm.allActressesExpanded.value)

            vm.setAllActressesExpanded(false)
            assertFalse(vm.allActressesExpanded.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `followed actress with LTX avatar automatically upgrades to 123av from mapping and evicts LTX`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val evicted = mutableListOf<String>()
            val mappingDao = object : ActressMappingDao {
                val map = linkedMapOf(
                    "ja:三上悠亜" to ActressMappingEntity(
                        matchKey = "ja:三上悠亜",
                        normalizedJapaneseName = "三上悠亜",
                        normalizedEnglishKey = "mikami yua",
                        site123avPath = "/cn/actresses/yua-mikami",
                        siteLtxPath = "/idol/yua-mikami",
                        displayName = "Yua Mikami",
                        avatarUrl = "https://cdn.123av.example/yua.jpg",
                        isNegativeHit = false,
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 1L
                    )
                )
                override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = map[matchKey]
                override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? =
                    map.values.firstOrNull {
                        it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank()
                    }
                override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? =
                    map.values.firstOrNull {
                        it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank()
                    }
                override suspend fun findBySitePath(path: String): ActressMappingEntity? =
                    map.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
                override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> =
                    map.values.filter { it.site123avPath == path || it.siteLtxPath == path }
                override fun observeAll(): Flow<List<ActressMappingEntity>> = MutableStateFlow(map.values.toList())
                override suspend fun getAll(): List<ActressMappingEntity> = map.values.toList()
                override suspend fun getManualBindings(): List<ActressMappingEntity> =
                    map.values.filter { it.isManualBinding }
                override suspend fun upsert(entity: ActressMappingEntity) {
                    map[entity.matchKey] = entity
                }
                override suspend fun upsertAll(entities: List<ActressMappingEntity>) {
                    entities.forEach { map[it.matchKey] = it }
                }
                override suspend fun deleteByMatchKey(matchKey: String) {
                    map.remove(matchKey)
                }
                override suspend fun clear() { map.clear() }
            }
            val repo = FollowedActressRepository(
                dao = InMemoryActressDao(),
                groupDao = InMemoryGroupDao(),
                feedDao = InMemoryFeedDao(),
                ltxBaseUrlProvider = { "https://ltx.example" },
                onEvictLtxAvatar = { evicted += it }
            )
            val followed = FollowedActress(
                path = "/idol/yua-mikami",
                name = "Yua Mikami",
                avatarUrl = "https://ltx.example/avatars/yua-mikami.webp",
                primarySiteId = LTXJAV_SITE_ID,
                japaneseName = "三上悠亜",
                sitePaths = mapOf(LTXJAV_SITE_ID to "/idol/yua-mikami")
            )
            repo.follow(followed)
            repo.saveFeed(
                actressPath = followed.path,
                siteId = LTXJAV_SITE_ID,
                videos = listOf(Video(id = "v1", title = "V1", category = "", siteId = LTXJAV_SITE_ID))
            )

            var networkCalls = 0
            val dummySite = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(
                    path: String,
                    label: String,
                    page: Int,
                    params: Map<String, String>
                ): CategoryPage {
                    networkCalls += 1
                    return CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
                }
            }
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltx.example")
                        )
                    )
                },
                customSiteFactory = { dummySite }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope),
                onEvictLtxAvatar = { evicted += it }
            )
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = registry,
                preferredSiteId = LTXJAV_SITE_ID,
                coverResolver = null,
                injectedScope = scope,
                crossSiteActressResolver = resolver
            )
            val upgraded = vm.actresses.first { list ->
                list.singleOrNull()?.avatarUrl == "https://cdn.123av.example/yua.jpg"
            }
            assertEquals("https://cdn.123av.example/yua.jpg", upgraded.single().avatarUrl)
            assertEquals(listOf("https://ltx.example/avatars/yua-mikami.webp"), evicted)
            assertEquals(0, networkCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cache-only jaName enrichment, ungrouped ASC order, per-filter site pref, and manual refresh unread dot`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val groupDao = InMemoryGroupDao()
            val feedDao = InMemoryFeedDao()
            val repo = FollowedActressRepository(dao = actressDao, groupDao = groupDao, feedDao = feedDao)

            val overrideState = MutableStateFlow(
                listOf(
                    ActressOverrideEntity(
                        overrideKey = "path:/cn/actresses/early",
                        site123avPath = "/cn/actresses/early",
                        customJapaneseName = "早川早",
                        updatedAt = 10L
                    )
                )
            )
            val overrideDao = object : ActressOverrideDao {
                override fun observeAll(): Flow<List<ActressOverrideEntity>> = overrideState
                override suspend fun getAll(): List<ActressOverrideEntity> = overrideState.value
                override suspend fun getByKey(overrideKey: String): ActressOverrideEntity? = null
                override suspend fun findBySitePath(path: String): ActressOverrideEntity? = null
                override suspend fun findAllBySitePath(path: String): List<ActressOverrideEntity> = emptyList()
                override suspend fun findByJapaneseName(normalizedJapaneseName: String): ActressOverrideEntity? = null
                override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressOverrideEntity? = null
                override suspend fun upsert(entity: ActressOverrideEntity) {}
                override suspend fun upsertAll(entities: List<ActressOverrideEntity>) {}
                override suspend fun clearCustomAvatar(overrideKey: String, updatedAt: Long) {}
                override suspend fun clearTpdbFields(overrideKey: String, updatedAt: Long) {}
                override suspend fun deleteByKey(overrideKey: String) {}
                override suspend fun clear() {}
            }
            val mappingState = MutableStateFlow(
                listOf(
                    ActressMappingEntity(
                        matchKey = "ja:佐藤新",
                        normalizedJapaneseName = "佐藤新",
                        normalizedEnglishKey = "sato shin",
                        site123avPath = "/cn/actresses/late",
                        siteLtxPath = "/idol/late",
                        displayName = "佐藤新",
                        avatarUrl = "https://123av.example/late.jpg",
                        isNegativeHit = false,
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 20L
                    )
                )
            )
            val mappingDao = object : ActressMappingDao {
                override fun observeAll(): Flow<List<ActressMappingEntity>> = mappingState
                override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = null
                override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? = null
                override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? = null
                override suspend fun findBySitePath(path: String): ActressMappingEntity? = null
                override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> = emptyList()
                override suspend fun getAll(): List<ActressMappingEntity> = mappingState.value
                override suspend fun getManualBindings(): List<ActressMappingEntity> = emptyList()
                override suspend fun upsert(entity: ActressMappingEntity) {}
                override suspend fun upsertAll(entities: List<ActressMappingEntity>) {}
                override suspend fun deleteByMatchKey(matchKey: String) {}
                override suspend fun clear() {}
            }

            actressDao.upsertAll(
                listOf(
                    FollowedActressEntity(
                        path = "/cn/actresses/early",
                        name = "Early Girl",
                        avatarUrl = "https://123av.example/early.jpg",
                        meta = "",
                        followedAt = 100L,
                        primarySiteId = DEFAULT_SITE_ID,
                        japaneseName = ""
                    ),
                    FollowedActressEntity(
                        path = "/cn/actresses/late",
                        name = "Late Girl",
                        avatarUrl = "https://123av.example/late.jpg",
                        meta = "",
                        followedAt = 200L,
                        primarySiteId = DEFAULT_SITE_ID,
                        japaneseName = ""
                    )
                )
            )
            repo.saveFeed("/cn/actresses/early", DEFAULT_SITE_ID, listOf(Video(id = "e1", code = "E-1", title = "E1", category = "")))
            repo.saveFeed("/cn/actresses/late", DEFAULT_SITE_ID, listOf(Video(id = "l1", code = "L-1", title = "L1", category = "")))
            repo.saveFeed("/cn/actresses/late", LTXJAV_SITE_ID, listOf(Video(id = "ltx-1", code = "L-1", title = "L1 LTX", category = "", siteId = LTXJAV_SITE_ID)))

            var refreshSeq = 0
            val site123 = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage {
                    refreshSeq += 1
                    return if (path.endsWith("late")) {
                        CategoryPage(
                            videos = listOf(
                                Video(id = "l-new-$refreshSeq", code = "L-NEW-$refreshSeq", title = "New", category = ""),
                                Video(id = "l1", code = "L-1", title = "L1", category = "")
                            ),
                            siteId = DEFAULT_SITE_ID
                        )
                    } else {
                        CategoryPage(
                            videos = listOf(Video(id = "e1", code = "E-1", title = "E1", category = "")),
                            siteId = DEFAULT_SITE_ID
                        )
                    }
                }
            }
            val siteLtx = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage =
                    CategoryPage(videos = emptyList(), siteId = LTXJAV_SITE_ID)
            }
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example", localePath = "cn"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltx.example")
                        )
                    )
                },
                customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) siteLtx else site123 }
            )
            val sitePrefs = MutableStateFlow<Map<String, FollowedSitePreference>>(emptyMap())

            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = registry,
                preferredSiteId = DEFAULT_SITE_ID,
                coverResolver = null,
                injectedScope = scope,
                crossSiteActressResolver = null,
                actressOverrideDao = overrideDao,
                actressMappingDao = mappingDao,
                sitePreferencesFlow = sitePrefs,
                onSaveSitePreference = { k, v -> sitePrefs.value = sitePrefs.value + (k to v) }
            )

            val enriched = vm.actresses.first { it.size == 2 }
            assertEquals("早川早", enriched.first { it.path == "/cn/actresses/early" }.japaneseName)
            assertEquals("佐藤新", enriched.first { it.path == "/cn/actresses/late" }.japaneseName)

            // 1. All and Ungrouped both sort latest activity/followedAt first
            assertEquals(
                listOf("/cn/actresses/late", "/cn/actresses/early"),
                vm.filterActresses(FollowedFilter.Ungrouped).map { it.path }
            )
            assertEquals(
                listOf("/cn/actresses/late", "/cn/actresses/early"),
                vm.filterActresses(FollowedFilter.All).map { it.path }
            )

            // 2. Per-filter site preference defaults to LTX; manual 123 switches only that filter
            val lateActress = enriched.first { it.path == "/cn/actresses/late" }
            assertEquals(LTXJAV_SITE_ID to "/idol/late", vm.preferredSiteAndPath(lateActress, FollowedFilter.Ungrouped))
            assertEquals(LTXJAV_SITE_ID to "/idol/late", vm.preferredSiteAndPath(lateActress, FollowedFilter.All))
            vm.setActiveFilter(FollowedFilter.Ungrouped)
            assertEquals("ltx-1", vm.feeds.value.getValue("/cn/actresses/late").videos.single().id)

            // 手动切换「全部关注」为 123 后，仅该视图回到 123，未分组仍保持 LTX
            vm.setSitePreference(FollowedFilter.All, FollowedSitePreference.PREFER_123)
            assertEquals(DEFAULT_SITE_ID to "/cn/actresses/late", vm.preferredSiteAndPath(lateActress, FollowedFilter.All))
            assertEquals(LTXJAV_SITE_ID to "/idol/late", vm.preferredSiteAndPath(lateActress, FollowedFilter.Ungrouped))
            assertEquals("ltx-1", vm.feeds.value.getValue("/cn/actresses/late").videos.single().id)

            // 3. Manual refresh detects new video on All filter and keeps updated actress ahead even after clearing red dot
            vm.setActiveFilter(FollowedFilter.All)
            vm.refresh(vm.actresses.value, filter = FollowedFilter.All)
            val afterRefresh = vm.actresses.first { list -> list.any { it.hasUnreadUpdate } }
            assertEquals(
                listOf("/cn/actresses/late", "/cn/actresses/early"),
                vm.filterActresses(FollowedFilter.Ungrouped, afterRefresh, emptyMap()).map { it.path }
            )
            assertEquals(true, afterRefresh.first { it.path == "/cn/actresses/late" }.hasUnreadUpdate)
            assertEquals(false, afterRefresh.first { it.path == "/cn/actresses/early" }.hasUnreadUpdate)

            // 4. Entering actress detail clears unread update while keeping permanent activity order
            vm.clearUnreadUpdate(afterRefresh.first { it.path == "/cn/actresses/late" })
            val afterClear = vm.actresses.first { list -> list.none { it.hasUnreadUpdate } }
            assertEquals(
                listOf("/cn/actresses/late", "/cn/actresses/early"),
                vm.filterActresses(FollowedFilter.Ungrouped, afterClear, emptyMap()).map { it.path }
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `filterActresses permanently keeps updated actress ahead after clearing red dot across all filters`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val groupDao = InMemoryGroupDao()
            val feedDao = InMemoryFeedDao()
            val repo = FollowedActressRepository(dao = actressDao, groupDao = groupDao, feedDao = feedDao)
            val group = (repo.createGroup("常看") as FollowGroupEditResult.Success).group

            actressDao.upsertAll(
                listOf(
                    FollowedActressEntity(
                        path = "/cn/actresses/early",
                        name = "Early",
                        avatarUrl = "",
                        meta = "",
                        followedAt = 100L
                    ),
                    FollowedActressEntity(
                        path = "/cn/actresses/late",
                        name = "Late",
                        avatarUrl = "",
                        meta = "",
                        followedAt = 200L
                    )
                )
            )
            repo.replaceActressGroups("/cn/actresses/early", setOf(group.id))
            repo.replaceActressGroups("/cn/actresses/late", setOf(group.id))
            repo.saveFeed("/cn/actresses/early", DEFAULT_SITE_ID, listOf(Video(id = "e1", title = "E1", category = "")))
            repo.saveFeed("/cn/actresses/late", DEFAULT_SITE_ID, listOf(Video(id = "l1", title = "L1", category = "")))

            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage {
                    val videos = if (path.endsWith("early")) {
                        listOf(
                            Video(id = "e2", title = "E2", category = ""),
                            Video(id = "e1", title = "E1", category = "")
                        )
                    } else {
                        listOf(Video(id = "l1", title = "L1", category = ""))
                    }
                    return CategoryPage(videos = videos, siteId = DEFAULT_SITE_ID)
                }
            }

            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = site123Registry(site),
                preferredSiteId = DEFAULT_SITE_ID,
                coverResolver = null,
                injectedScope = scope,
                crossSiteActressResolver = null
            )

            // 初始：全部与分组均按 followedAt 倒序（late 在前）
            vm.actresses.first { it.size == 2 }
            val initialMemberships = vm.memberships.first { it.size == 2 }
            assertEquals(
                listOf("/cn/actresses/late", "/cn/actresses/early"),
                vm.filterActresses(FollowedFilter.All, vm.actresses.value, initialMemberships).map { it.path }
            )
            assertEquals(
                listOf("/cn/actresses/late", "/cn/actresses/early"),
                vm.filterActresses(FollowedFilter.Group(group.id), vm.actresses.value, initialMemberships).map { it.path }
            )

            // 刷新检测到 early 有新片 -> early 提到最前且带红点
            vm.refresh(vm.actresses.value, filter = FollowedFilter.All)
            val afterRefresh = vm.actresses.first { list -> list.any { it.hasUnreadUpdate } }
            assertTrue(afterRefresh.first { it.path == "/cn/actresses/early" }.hasUnreadUpdate)
            assertEquals(
                listOf("/cn/actresses/early", "/cn/actresses/late"),
                vm.filterActresses(FollowedFilter.All, afterRefresh, initialMemberships).map { it.path }
            )
            assertEquals(
                listOf("/cn/actresses/early", "/cn/actresses/late"),
                vm.filterActresses(FollowedFilter.Group(group.id), afterRefresh, initialMemberships).map { it.path }
            )
            assertEquals(
                listOf("/cn/actresses/early", "/cn/actresses/late"),
                vm.filterActresses(FollowedFilter.Ungrouped, afterRefresh, emptyMap()).map { it.path }
            )

            // 点击进入详情消红点后：红点消失，但 early 永久保持在前（不再退回原位）
            vm.clearUnreadUpdate(afterRefresh.first { it.path == "/cn/actresses/early" })
            val afterClear = vm.actresses.first { list -> list.none { it.hasUnreadUpdate } }
            assertEquals(
                listOf("/cn/actresses/early", "/cn/actresses/late"),
                vm.filterActresses(FollowedFilter.All, afterClear, initialMemberships).map { it.path }
            )
            assertEquals(
                listOf("/cn/actresses/early", "/cn/actresses/late"),
                vm.filterActresses(FollowedFilter.Group(group.id), afterClear, initialMemberships).map { it.path }
            )
            assertEquals(
                listOf("/cn/actresses/early", "/cn/actresses/late"),
                vm.filterActresses(FollowedFilter.Ungrouped, afterClear, emptyMap()).map { it.path }
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reorderGroups delegates full order to repository`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = FollowedActressRepository(
                dao = InMemoryActressDao(),
                groupDao = InMemoryGroupDao()
            )
            val a = (repo.createGroup("A") as FollowGroupEditResult.Success).group
            val b = (repo.createGroup("B") as FollowGroupEditResult.Success).group
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = SiteRegistry(bundleProvider = { SiteConfigBundle() }),
                injectedScope = scope
            )

            vm.reorderGroups(listOf(b.id, a.id))
            assertEquals(listOf("B", "A"), repo.groups.first().map { it.name })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `newly created group defaults to ltx site preference`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = FollowedActressRepository(
                dao = InMemoryActressDao(),
                groupDao = InMemoryGroupDao()
            )
            // 模拟历史残留偏好：新建分组后应重置为默认 LTX
            val sitePrefs = MutableStateFlow<Map<String, FollowedSitePreference>>(
                mapOf("group:1" to FollowedSitePreference.PREFER_123)
            )
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = SiteRegistry(bundleProvider = { SiteConfigBundle() }),
                injectedScope = scope,
                sitePreferencesFlow = sitePrefs,
                onSaveSitePreference = { key, pref ->
                    sitePrefs.value = if (pref == DEFAULT_FOLLOWED_SITE_PREFERENCE) {
                        sitePrefs.value - key
                    } else {
                        sitePrefs.value + (key to pref)
                    }
                }
            )
            val group = (vm.createGroup("新分组") as FollowGroupEditResult.Success).group
            assertEquals(FollowedSitePreference.PREFER_LTX, vm.sitePreferenceFor(FollowedFilter.Group(group.id)))
            assertTrue(sitePrefs.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private fun site123Registry(site: VideoSite): SiteRegistry = SiteRegistry(
        bundleProvider = {
            SiteConfigBundle(
                sites = listOf(JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example"))
            )
        },
        customSiteFactory = { site }
    )

    private fun ltxRegistry(site: VideoSite): SiteRegistry = SiteRegistry(
        bundleProvider = {
            SiteConfigBundle(
                sites = listOf(JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltx.example"))
            )
        },
        customSiteFactory = { site }
    )

    @Test
    fun `single path 404 keeps record sitePaths and old cached feed`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val feedDao = InMemoryFeedDao()
            val repo = FollowedActressRepository(
                dao = actressDao,
                groupDao = InMemoryGroupDao(),
                feedDao = feedDao
            )
            val mergeService = FollowedActressMergeService(
                followedDao = actressDao,
                feedDao = feedDao,
                followedRepository = repo
            )
            val path = "/cn/actresses/solo"
            repo.follow(
                FollowedActress(
                    path = path,
                    name = "Solo",
                    primarySiteId = DEFAULT_SITE_ID,
                    sitePaths = mapOf(DEFAULT_SITE_ID to path)
                )
            )
            repo.saveFeed(path, DEFAULT_SITE_ID, listOf(Video(id = "cached-1", title = "Cached", category = "")))
            var fetchCount = 0
            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage {
                    fetchCount += 1
                    throw HttpStatusException(404, path)
                }
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = site123Registry(site),
                preferredSiteId = DEFAULT_SITE_ID,
                injectedScope = scope,
                followedActressMergeService = mergeService
            )
            val storedActress = vm.actresses.first { it.isNotEmpty() }
            assertEquals(0, fetchCount)

            vm.refresh(storedActress, filter = FollowedFilter.All)

            assertEquals(1, fetchCount)
            val stored = repo.actresses.value.single()
            assertEquals(listOf(path), stored.pathsForSite(DEFAULT_SITE_ID))
            assertTrue(stored.retiredPaths.isEmpty())
            val feed = vm.feeds.value.getValue(path)
            assertEquals("cached-1", feed.videos.single().id)
            assertFalse(feed.error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `dual path 404 prunes dead alias and merges surviving feed`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val feedDao = InMemoryFeedDao()
            val repo = FollowedActressRepository(
                dao = actressDao,
                groupDao = InMemoryGroupDao(),
                feedDao = feedDao
            )
            val mergeService = FollowedActressMergeService(
                followedDao = actressDao,
                feedDao = feedDao,
                followedRepository = repo
            )
            val primary = "/cn/actresses/a"
            val deadAlias = "/cn/actresses/a-old"
            repo.follow(
                FollowedActress(
                    path = primary,
                    name = "A",
                    primarySiteId = DEFAULT_SITE_ID,
                    sitePaths = mapOf(DEFAULT_SITE_ID to primary),
                    siteAliasPaths = mapOf(DEFAULT_SITE_ID to listOf(primary, deadAlias))
                )
            )
            val fetchCounts = linkedMapOf<String, Int>()
            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage {
                    fetchCounts[path] = (fetchCounts[path] ?: 0) + 1
                    if (path == deadAlias) throw HttpStatusException(404, path)
                    return CategoryPage(
                        videos = listOf(Video(id = "v-new", code = "NEW-001", title = "New", category = "")),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = site123Registry(site),
                preferredSiteId = DEFAULT_SITE_ID,
                injectedScope = scope,
                followedActressMergeService = mergeService
            )
            vm.actresses.first { it.isNotEmpty() }
            vm.feeds.first { it[primary]?.loading == false && it[primary]?.videos?.isNotEmpty() == true }

            val stored = repo.actresses.value.single()
            assertEquals(listOf(primary), stored.pathsForSite(DEFAULT_SITE_ID))
            assertTrue(deadAlias in stored.retiredPaths)
            assertEquals("v-new", vm.feeds.value.getValue(primary).videos.single().id)
            assertFalse(vm.feeds.value.getValue(primary).error)
            assertEquals(1, fetchCounts[primary])
            assertEquals(1, fetchCounts[deadAlias])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `redirected final path converges site path and retires old path`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val repo = FollowedActressRepository(dao = actressDao)
            val mergeService = FollowedActressMergeService(followedDao = actressDao, followedRepository = repo)
            val oldPath = "/idol/old"
            val newPath = "/idol/new"
            repo.follow(
                FollowedActress(
                    path = oldPath,
                    name = "Redirected",
                    primarySiteId = LTXJAV_SITE_ID,
                    sitePaths = mapOf(LTXJAV_SITE_ID to oldPath)
                )
            )
            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage =
                    CategoryPage(
                        videos = listOf(Video(id = "v1", code = "V-001", title = "V", category = "", siteId = LTXJAV_SITE_ID)),
                        siteId = LTXJAV_SITE_ID,
                        finalRelativePath = newPath
                    )
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = ltxRegistry(site),
                preferredSiteId = LTXJAV_SITE_ID,
                injectedScope = scope,
                followedActressMergeService = mergeService
            )
            vm.actresses.first { it.isNotEmpty() }
            vm.feeds.first { it[oldPath]?.videos?.isNotEmpty() == true }

            val stored = repo.actresses.value.single()
            assertEquals(newPath, stored.sitePaths[LTXJAV_SITE_ID])
            assertEquals(listOf(newPath), stored.pathsForSite(LTXJAV_SITE_ID))
            assertTrue(oldPath in stored.retiredPaths)
            assertEquals("v1", vm.feeds.value.getValue(oldPath).videos.single().id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `empty shell preferred path is promoted to non empty alias`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val feedDao = InMemoryFeedDao()
            val repo = FollowedActressRepository(dao = actressDao, feedDao = feedDao)
            val mergeService = FollowedActressMergeService(
                followedDao = actressDao,
                feedDao = feedDao,
                followedRepository = repo
            )
            val shellPath = "/idol/shell"
            val realPath = "/idol/real"
            repo.follow(
                FollowedActress(
                    path = shellPath,
                    name = "Shell",
                    primarySiteId = LTXJAV_SITE_ID,
                    sitePaths = mapOf(LTXJAV_SITE_ID to shellPath),
                    siteAliasPaths = mapOf(LTXJAV_SITE_ID to listOf(shellPath, realPath))
                )
            )
            val fetchCounts = linkedMapOf<String, Int>()
            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage {
                    fetchCounts[path] = (fetchCounts[path] ?: 0) + 1
                    val videos = if (path == realPath) {
                        listOf(Video(id = "v-real", code = "REAL-001", title = "Real", category = "", siteId = LTXJAV_SITE_ID))
                    } else {
                        emptyList()
                    }
                    return CategoryPage(videos = videos, siteId = LTXJAV_SITE_ID, finalRelativePath = path)
                }
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = ltxRegistry(site),
                preferredSiteId = LTXJAV_SITE_ID,
                injectedScope = scope,
                followedActressMergeService = mergeService
            )
            vm.actresses.first { it.isNotEmpty() }
            vm.feeds.first { it[shellPath]?.videos?.isNotEmpty() == true }

            val stored = repo.actresses.value.single()
            assertEquals(realPath, stored.sitePaths[LTXJAV_SITE_ID])
            assertEquals(listOf(realPath, shellPath), stored.pathsForSite(LTXJAV_SITE_ID))
            assertEquals("v-real", vm.feeds.value.getValue(shellPath).videos.single().id)
            assertEquals(1, fetchCounts[shellPath])
            assertEquals(1, fetchCounts[realPath])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `all transient errors keep aliases and do not delete paths`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val repo = FollowedActressRepository(dao = actressDao)
            val mergeService = FollowedActressMergeService(followedDao = actressDao, followedRepository = repo)
            val primary = "/cn/actresses/a"
            val alias = "/cn/actresses/a2"
            repo.follow(
                FollowedActress(
                    path = primary,
                    name = "A",
                    primarySiteId = DEFAULT_SITE_ID,
                    sitePaths = mapOf(DEFAULT_SITE_ID to primary),
                    siteAliasPaths = mapOf(DEFAULT_SITE_ID to listOf(primary, alias))
                )
            )
            val fetchCounts = linkedMapOf<String, Int>()
            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage {
                    fetchCounts[path] = (fetchCounts[path] ?: 0) + 1
                    throw IOException("timeout")
                }
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = site123Registry(site),
                preferredSiteId = DEFAULT_SITE_ID,
                injectedScope = scope,
                followedActressMergeService = mergeService
            )
            vm.actresses.first { it.isNotEmpty() }
            vm.feeds.first { it[primary]?.loading == false }

            val stored = repo.actresses.value.single()
            assertEquals(listOf(primary, alias), stored.pathsForSite(DEFAULT_SITE_ID))
            assertTrue(stored.retiredPaths.isEmpty())
            assertTrue(vm.feeds.value.getValue(primary).videos.isEmpty())
            assertTrue(vm.feeds.value.getValue(primary).error)
            assertEquals(1, fetchCounts[primary])
            assertEquals(1, fetchCounts[alias])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `onActressMerged refreshes creator even when local cache exists`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = FollowedActressRepository(
                dao = InMemoryActressDao(),
                groupDao = InMemoryGroupDao(),
                feedDao = InMemoryFeedDao()
            )
            val path = "/cn/actresses/a1"
            repo.follow(FollowedActress(path = path, name = "A1", primarySiteId = DEFAULT_SITE_ID))
            repo.saveFeed(path, DEFAULT_SITE_ID, listOf(Video(id = "cached-1", title = "Cached", category = "")))
            var fetchCount = 0
            val site = object : VideoSite {
                override suspend fun fetchHomeFeed(): HomeFeed = throw NotImplementedError()
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun search(keyword: String, page: Int): CategoryPage = throw NotImplementedError()
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = throw NotImplementedError()
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
                override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>): CategoryPage {
                    fetchCount += 1
                    return CategoryPage(
                        videos = listOf(Video(id = "v2", code = "V-002", title = "V2", category = "")),
                        siteId = DEFAULT_SITE_ID
                    )
                }
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = site123Registry(site),
                preferredSiteId = DEFAULT_SITE_ID,
                injectedScope = scope
            )
            vm.actresses.first { it.isNotEmpty() }
            assertEquals(0, fetchCount)

            vm.onActressMerged(path)

            assertEquals(1, fetchCount)
            vm.feeds.first { it[path]?.videos?.singleOrNull()?.id == "v2" }
            assertEquals("v2", vm.feeds.value.getValue(path).videos.single().id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `local cache mapping path merges into aliases when site already has another primary`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val repo = FollowedActressRepository(dao = actressDao)
            val primary = "/cn/actresses/primary"
            repo.follow(
                FollowedActress(
                    path = primary,
                    name = "Mikami",
                    primarySiteId = DEFAULT_SITE_ID,
                    japaneseName = "三上悠亜",
                    sitePaths = mapOf(DEFAULT_SITE_ID to primary)
                )
            )
            val mappingDao = object : ActressMappingDao {
                private val rows = listOf(
                    ActressMappingEntity(
                        matchKey = "ja:三上悠亜",
                        normalizedJapaneseName = "三上悠亜",
                        normalizedEnglishKey = "mikami yua",
                        site123avPath = "/cn/actresses/other",
                        siteLtxPath = "/idol/yua-mikami",
                        displayName = "Yua Mikami",
                        avatarUrl = "",
                        isNegativeHit = false,
                        expiresAt = Long.MAX_VALUE,
                        updatedAt = 1L
                    )
                )
                override fun observeAll(): Flow<List<ActressMappingEntity>> = MutableStateFlow(rows)
                override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = rows.firstOrNull { it.matchKey == matchKey }
                override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? = rows.firstOrNull { it.normalizedJapaneseName == normalizedJapaneseName }
                override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? = null
                override suspend fun findBySitePath(path: String): ActressMappingEntity? = null
                override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> = emptyList()
                override suspend fun getAll(): List<ActressMappingEntity> = rows
                override suspend fun getManualBindings(): List<ActressMappingEntity> = emptyList()
                override suspend fun upsert(entity: ActressMappingEntity) {}
                override suspend fun upsertAll(entities: List<ActressMappingEntity>) {}
                override suspend fun deleteByMatchKey(matchKey: String) {}
                override suspend fun clear() {}
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = SiteRegistry(bundleProvider = { SiteConfigBundle() }),
                preferredSiteId = DEFAULT_SITE_ID,
                injectedScope = scope,
                actressMappingDao = mappingDao
            )
            val enriched = vm.actresses.first { it.isNotEmpty() }.single()
            assertEquals(primary, enriched.sitePaths[DEFAULT_SITE_ID])
            assertTrue(enriched.siteAliasPaths[DEFAULT_SITE_ID].orEmpty().contains("/cn/actresses/other"))
            assertEquals("/idol/yua-mikami", enriched.sitePaths[LTXJAV_SITE_ID])
            assertEquals(
                listOf(primary, "/cn/actresses/other"),
                enriched.pathsForSite(DEFAULT_SITE_ID)
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `loadMore appends page 2 without overwriting Room page 1 snapshot`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val feedDao = InMemoryFeedDao()
            val repo = FollowedActressRepository(dao = actressDao, feedDao = feedDao)
            val path = "/cn/actresses/paging"
            repo.follow(
                FollowedActress(
                    path = path,
                    name = "Paging",
                    primarySiteId = DEFAULT_SITE_ID,
                    sitePaths = mapOf(DEFAULT_SITE_ID to path)
                )
            )
            val requestedPages = mutableListOf<Int>()
            val site = object : VideoSite {
                override val siteId: String = DEFAULT_SITE_ID
                override suspend fun fetchHomeFeed(): HomeFeed = error("unused")
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = error("unused")
                override suspend fun fetchByPath(
                    path: String,
                    label: String,
                    page: Int,
                    params: Map<String, String>
                ): CategoryPage {
                    requestedPages += page
                    return if (page == 1) {
                        CategoryPage(
                            videos = listOf(Video(id = "v1", title = "V1", category = label, code = "AAA-001")),
                            pagination = com.av123.video.data.model.Pagination(currentPage = 1, totalPages = 2)
                        )
                    } else {
                        CategoryPage(
                            videos = listOf(Video(id = "v2", title = "V2", category = label, code = "AAA-002")),
                            pagination = com.av123.video.data.model.Pagination(currentPage = 2, totalPages = 2)
                        )
                    }
                }
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = VideoDetail(null)
                override suspend fun search(keyword: String, page: Int): CategoryPage = CategoryPage(emptyList())
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = SiteRegistry(bundleProvider = { SiteConfigBundle() }, customSiteFactory = { site }),
                preferredSiteId = DEFAULT_SITE_ID,
                injectedScope = scope
            )
            val state1 = vm.feeds.first { it[path]?.page1FetchedLive == true }[path]!!
            assertEquals(listOf("v1"), state1.videos.map { it.id })
            assertTrue(state1.hasMore)

            vm.loadMore(vm.actresses.value.single())
            val state2 = vm.feeds.first { (it[path]?.videos?.size ?: 0) == 2 }[path]!!
            assertEquals(listOf(1, 2), requestedPages)
            assertEquals(listOf("v1", "v2"), state2.videos.map { it.id })
            assertEquals(2, state2.currentPage)
            assertFalse(state2.hasMore)

            // Room page-1 snapshot must stay at page 1 only
            val savedPage1 = repo.getFeed(path, DEFAULT_SITE_ID)!!
            assertEquals(listOf("v1"), savedPage1.videos.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `manual refresh records exact new videos and clearAllUnreadUpdates clears all unread flags`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val actressDao = InMemoryActressDao()
            val feedDao = InMemoryFeedDao()
            val repo = FollowedActressRepository(dao = actressDao, feedDao = feedDao)
            val pathA = "/cn/actresses/a"
            val pathB = "/cn/actresses/b"
            repo.follow(FollowedActress(path = pathA, name = "A", primarySiteId = DEFAULT_SITE_ID, sitePaths = mapOf(DEFAULT_SITE_ID to pathA)))
            repo.follow(FollowedActress(path = pathB, name = "B", primarySiteId = DEFAULT_SITE_ID, sitePaths = mapOf(DEFAULT_SITE_ID to pathB)))
            repo.saveFeed(pathA, DEFAULT_SITE_ID, listOf(Video(id = "a1", title = "A1", category = "A", code = "AAA-001")))
            repo.saveFeed(pathB, DEFAULT_SITE_ID, listOf(Video(id = "b1", title = "B1", category = "B", code = "BBB-001")))

            val site = object : VideoSite {
                override val siteId: String = DEFAULT_SITE_ID
                override suspend fun fetchHomeFeed(): HomeFeed = error("unused")
                override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = error("unused")
                override suspend fun fetchByPath(
                    path: String,
                    label: String,
                    page: Int,
                    params: Map<String, String>
                ): CategoryPage = when (path) {
                    pathA -> CategoryPage(
                        videos = listOf(
                            Video(id = "a2", title = "A2 New", category = "A", code = "AAA-002"),
                            Video(id = "a1", title = "A1", category = "A", code = "AAA-001")
                        )
                    )
                    else -> CategoryPage(
                        videos = listOf(Video(id = "b1", title = "B1", category = "B", code = "BBB-001"))
                    )
                }
                override suspend fun fetchVideoDetail(reference: Video): VideoDetail = VideoDetail(null)
                override suspend fun search(keyword: String, page: Int): CategoryPage = CategoryPage(emptyList())
                override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
            }
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = SiteRegistry(bundleProvider = { SiteConfigBundle() }, customSiteFactory = { site }),
                preferredSiteId = DEFAULT_SITE_ID,
                injectedScope = scope
            )
            vm.actresses.first { it.size == 2 }
            vm.refresh(vm.actresses.value, filter = FollowedFilter.All, notifyNewFound = true)
            vm.refreshNewFoundTick.first { it >= 1L }

            val afterRefresh = vm.actresses.value.associateBy { it.path }
            assertTrue(afterRefresh[pathA]!!.hasUnreadUpdate)
            assertFalse(afterRefresh[pathB]!!.hasUnreadUpdate)
            assertEquals(listOf("a2"), vm.newVideosByPath.value[pathA]?.map { it.id })

            vm.clearAllUnreadUpdates(vm.actresses.value)
            val afterClear = vm.actresses.first { list -> list.none { it.hasUnreadUpdate } }
            assertTrue(afterClear.none { it.hasUnreadUpdate })
            assertTrue(vm.newVideosByPath.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
