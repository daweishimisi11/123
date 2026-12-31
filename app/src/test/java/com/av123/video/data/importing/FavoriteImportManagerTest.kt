package com.av123.video.data.importing

import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.FavoriteDao
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupDao
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class FavoriteImportManagerTest {

    private class MemFavoriteDao : FavoriteDao {
        private val state = MutableStateFlow<List<FavoriteEntity>>(emptyList())
        override fun observeAll(): Flow<List<FavoriteEntity>> = state
        override fun observeIsFavorite(siteId: String, videoId: String): Flow<Int?> =
            state.map { list -> if (list.any { it.siteId == siteId && it.videoId == videoId }) 1 else null }
        override fun observeCount(): Flow<Int> = state.map { it.size }
        override suspend fun insertIfAbsent(entity: FavoriteEntity) {
            if (state.value.none { it.siteId == entity.siteId && it.videoId == entity.videoId }) {
                state.value = state.value + entity
            }
        }
        override suspend fun delete(siteId: String, videoId: String) {
            state.value = state.value.filterNot { it.siteId == siteId && it.videoId == videoId }
        }
        override suspend fun deleteChunk(siteId: String, videoIds: Collection<String>) {
            state.value = state.value.filterNot { it.siteId == siteId && it.videoId in videoIds }
        }
        override suspend fun upsertAll(entities: List<FavoriteEntity>) {
            val map = entities.associateBy { it.siteId to it.videoId }
            state.value = state.value.filterNot { (it.siteId to it.videoId) in map } + entities
        }
        override suspend fun getAll(): List<FavoriteEntity> = state.value
        override suspend fun clear() { state.value = emptyList() }
    }

    private class MemGroupDao : FavoriteGroupDao {
        private var nextId = 1L
        private val groups = MutableStateFlow<List<FavoriteGroupEntity>>(emptyList())
        private val items = MutableStateFlow<List<FavoriteGroupItemEntity>>(emptyList())
        override fun observeGroups(): Flow<List<FavoriteGroupEntity>> = groups
        override fun observeItems(): Flow<List<FavoriteGroupItemEntity>> = items
        override suspend fun getAll(): List<FavoriteGroupEntity> = groups.value
        override suspend fun nextSortOrder(): Int = groups.value.size
        override suspend fun getAllItems(): List<FavoriteGroupItemEntity> = items.value
        override suspend fun count(): Int = groups.value.size
        override suspend fun findByName(name: String): FavoriteGroupEntity? = groups.value.firstOrNull { it.name == name }
        override suspend fun get(groupId: Long): FavoriteGroupEntity? = groups.value.firstOrNull { it.groupId == groupId }
        override suspend fun insert(entity: FavoriteGroupEntity): Long {
            val id = nextId++
            groups.value = groups.value + entity.copy(groupId = id)
            return id
        }
        override suspend fun rename(groupId: Long, name: String) {
            groups.value = groups.value.map { if (it.groupId == groupId) it.copy(name = name) else it }
        }
        override suspend fun setSortOrder(groupId: Long, sortOrder: Int) {
            groups.value = groups.value.map { if (it.groupId == groupId) it.copy(sortOrder = sortOrder) else it }
        }
        override suspend fun delete(groupId: Long) {
            groups.value = groups.value.filterNot { it.groupId == groupId }
            items.value = items.value.filterNot { it.groupId == groupId }
        }
        override suspend fun upsertItems(items: List<FavoriteGroupItemEntity>) {
            val keys = items.map { Triple(it.groupId, it.siteId, it.videoId) }.toSet()
            this.items.value = this.items.value.filterNot {
                Triple(it.groupId, it.siteId, it.videoId) in keys
            } + items
        }
        override suspend fun removeItemsChunk(groupId: Long, siteId: String, videoIds: Collection<String>) {
            items.value = items.value.filterNot {
                it.groupId == groupId && it.siteId == siteId && it.videoId in videoIds
            }
        }
    }

    private class ScriptedSite(
        private val config: JsoupSiteConfig,
        private val detailHandler: suspend (Video) -> VideoDetail
    ) : VideoSite {
        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"
        override suspend fun fetchHomeFeed() = HomeFeed(emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(), siteId = config.id)
        override suspend fun fetchByCategory(category: String, page: Int) = CategoryPage(emptyList(), siteId = config.id)
        override suspend fun fetchByPath(path: String, label: String, page: Int, params: Map<String, String>) = CategoryPage(emptyList(), siteId = config.id)
        override suspend fun search(keyword: String, page: Int) = CategoryPage(emptyList(), totalCount = 0, siteId = config.id)
        override suspend fun fetchVideoDetail(reference: Video) = detailHandler(reference)
        override suspend fun fetchVideoDetailMainOnly(reference: Video) = detailHandler(reference)
        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String) = emptyList<Video>()
    }

    private val avConfig = JsoupSiteConfig(
        id = DEFAULT_SITE_ID,
        displayName = "123",
        baseUrl = "https://123.example",
        localePath = "cn",
        videoPathSegment = "v",
        parserKind = "123av"
    )
    private val ltxConfig = JsoupSiteConfig(
        id = LTXJAV_SITE_ID,
        displayName = "LTX",
        baseUrl = "https://ltx.example",
        localePath = "",
        videoPathSegment = "video",
        parserKind = "ltxjav"
    )

    private fun tempStoreFile(): File = Files.createTempFile("fav_import_test", ".json").toFile().apply {
        deleteOnExit()
    }

    @Test
    fun `replaces only target group membership keeps global favorite and preserves list order`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val repo = FavoriteRepository(MemFavoriteDao(), MemGroupDao())
        val groupA = (repo.createGroup("A") as com.av123.video.data.repository.GroupEditResult.Success).group
        val groupB = (repo.createGroup("B") as com.av123.video.data.repository.GroupEditResult.Success).group

        val existingOld = Video(id = "aaa-001", title = "AAA-001 old", category = "", code = "AAA-001", siteId = DEFAULT_SITE_ID)
        repo.add(existingOld)
        repo.setGroupMembershipKeys(groupA.id, listOf(DEFAULT_SITE_ID to "aaa-001"), member = true)
        repo.setGroupMembershipKeys(groupB.id, listOf(DEFAULT_SITE_ID to "aaa-001"), member = true)

        val ltxSite = ScriptedSite(ltxConfig) { ref ->
            when (ref.id) {
                "aaa-001", "bbb-002" -> VideoDetail(
                    video = Video(id = ref.id, title = "[LTX ${ref.id.uppercase()}] title", category = "", code = ref.id.uppercase(), siteId = LTXJAV_SITE_ID),
                    relatedStatic = emptyList()
                )
                else -> throw HttpStatusException(404, "missing")
            }
        }
        val avSite = ScriptedSite(avConfig) { throw HttpStatusException(404, "missing") }
        val registry = SiteRegistry(
            bundleProvider = { SiteConfigBundle(schemaVersion = 2, version = 1, sites = listOf(avConfig, ltxConfig)) },
            customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
        )
        val resolver = FavoriteImportResolver(registry::siteFor, registry, CrossSiteRateLimiter(1, 0L))
        val manager = FavoriteImportManager(
            favoriteRepository = repo,
            resolver = resolver,
            store = FavoriteImportStore(tempStoreFile()),
            scope = scope,
            dispatcher = dispatcher,
            clockMs = { 10_000L },
            delayFn = {}
        )

        manager.startNewTask(
            groupId = groupA.id,
            groupName = groupA.name,
            codes = listOf("AAA-001", "BBB-002"),
            sources = ImportPreset.LTX_FIRST.sources
        )
        scope.advanceUntilIdle()

        val task = manager.task.value!!
        assertEquals(ImportTaskStatus.COMPLETED, task.status)
        assertEquals(1, task.replacedCount)
        assertEquals(1, task.importedCount)

        // 全局收藏保留旧 123 有码版本 + 新增两个 LTX 版本
        val allFavKeys = repo.favoriteKeys.first()
        assertTrue((DEFAULT_SITE_ID to "aaa-001") in allFavKeys)
        assertTrue((LTXJAV_SITE_ID to "aaa-001") in allFavKeys)
        assertTrue((LTXJAV_SITE_ID to "bbb-002") in allFavKeys)

        // 收藏夹 A 只剩 LTX 版且按列表顺序（AAA-001 的 addedAt 大于 BBB-002）
        val groupAItems = repo.getGroupItemsSnapshot(groupA.id).sortedByDescending { it.addedAt }
        assertEquals(
            listOf(LTXJAV_SITE_ID to "aaa-001", LTXJAV_SITE_ID to "bbb-002"),
            groupAItems.map { it.siteId to it.videoId }
        )
        // 收藏夹 B 的旧 123 版不受影响
        val groupBItems = repo.getGroupItemsSnapshot(groupB.id)
        assertEquals(listOf(DEFAULT_SITE_ID to "aaa-001"), groupBItems.map { it.siteId to it.videoId })
    }

    @Test
    fun `auto pauses on consecutive rate limit failures and restores interrupted task as paused`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val repo = FavoriteRepository(MemFavoriteDao(), MemGroupDao())
        val group = (repo.createGroup("Test") as com.av123.video.data.repository.GroupEditResult.Success).group
        val storeFile = tempStoreFile()
        val store = FavoriteImportStore(storeFile)

        var shouldFail = true
        val ltxSite = ScriptedSite(ltxConfig) { ref ->
            if (shouldFail) throw HttpStatusException(429, "rate limited")
            VideoDetail(
                video = Video(id = ref.id, title = "[LTX ${ref.id}] ok", category = "", code = ref.id.uppercase(), siteId = LTXJAV_SITE_ID),
                relatedStatic = emptyList()
            )
        }
        val avSite = ScriptedSite(avConfig) { throw HttpStatusException(404, "missing") }
        val registry = SiteRegistry(
            bundleProvider = { SiteConfigBundle(schemaVersion = 2, version = 1, sites = listOf(avConfig, ltxConfig)) },
            customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
        )
        val resolver = FavoriteImportResolver(registry::siteFor, registry, CrossSiteRateLimiter(1, 0L))
        val manager = FavoriteImportManager(
            favoriteRepository = repo,
            resolver = resolver,
            store = store,
            scope = scope,
            dispatcher = dispatcher,
            autoPauseFailureThreshold = 2,
            baseBackoffMs = 1L,
            maxBackoffMs = 2L,
            delayFn = {}
        )

        manager.startNewTask(
            groupId = group.id,
            groupName = group.name,
            codes = listOf("AAA-001", "BBB-002", "CCC-003"),
            sources = listOf(ImportSourceOption.LTX)
        )
        scope.advanceUntilIdle()

        val paused = manager.task.value!!
        assertEquals(ImportTaskStatus.PAUSED, paused.status)
        assertEquals(2, paused.failedCount)
        assertEquals(1, paused.pendingCount)
        assertEquals(FavoriteImportManager.REASON_RATE_LIMITED, paused.pauseReason)

        // 模拟杀进程重启：如果磁盘上仍是 RUNNING，新实例应自动降级为 PAUSED
        store.save(paused.copy(status = ImportTaskStatus.RUNNING))
        val restarted = FavoriteImportManager(
            favoriteRepository = repo,
            resolver = resolver,
            store = store,
            scope = scope,
            dispatcher = dispatcher,
            delayFn = {}
        )
        assertEquals(ImportTaskStatus.PAUSED, restarted.task.value!!.status)
        assertEquals(FavoriteImportManager.REASON_INTERRUPTED, restarted.task.value!!.pauseReason)

        // 网络恢复后重试失败项 + 处理剩余待办
        shouldFail = false
        restarted.retryFailed()
        scope.advanceUntilIdle()

        val finished = restarted.task.value!!
        assertEquals(ImportTaskStatus.COMPLETED, finished.status)
        assertEquals(3, finished.importedCount)
        assertEquals(0, finished.failedCount)
    }
}
