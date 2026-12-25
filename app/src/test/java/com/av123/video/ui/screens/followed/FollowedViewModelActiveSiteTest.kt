package com.av123.video.ui.screens.followed

import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressFeedDao
import com.av123.video.data.db.FollowedActressFeedEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.prefs.FollowedSitePreference
import com.av123.video.data.repository.FollowedActress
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class FollowedViewModelActiveSiteTest {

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
        override suspend fun clear() {
            state.value = emptyList()
        }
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
        override suspend fun clear() {
            state.value = emptyList()
        }
    }

    @Test
    fun `default preference resolves to ltx and only manual switch selects 123`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = FollowedActressRepository(dao = InMemoryActressDao())
            val actress = FollowedActress(
                path = "/cn/actresses/miku",
                name = "Miku",
                primarySiteId = DEFAULT_SITE_ID,
                japaneseName = "三久",
                sitePaths = mapOf(
                    DEFAULT_SITE_ID to "/cn/actresses/miku",
                    LTXJAV_SITE_ID to "/idol/miku"
                )
            )
            repo.follow(actress)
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
                ): CategoryPage = CategoryPage(videos = emptyList(), siteId = DEFAULT_SITE_ID)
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
            val activeSite = MutableStateFlow(DEFAULT_SITE_ID)
            val sitePrefs = MutableStateFlow<Map<String, FollowedSitePreference>>(emptyMap())
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = registry,
                preferredSiteId = DEFAULT_SITE_ID,
                coverResolver = null,
                injectedScope = scope,
                sitePreferencesFlow = sitePrefs,
                onSaveSitePreference = { k, v -> sitePrefs.value = sitePrefs.value + (k to v) },
                activeSiteIdFlow = activeSite
            )
            val stored = vm.actresses.value.firstOrNull() ?: repo.actresses.value.first()
            assertEquals(FollowedSitePreference.PREFER_LTX, vm.sitePreferenceFor(FollowedFilter.All))
            // 默认优先 LTX：即使全局激活站点为 123，二级列表也显示 LTX
            assertEquals(
                LTXJAV_SITE_ID to "/idol/miku",
                vm.preferredSiteAndPath(stored)
            )
            assertEquals(
                LTXJAV_SITE_ID to "/idol/miku",
                vm.preferredSiteAndPath(stored, FollowedFilter.All)
            )
            activeSite.value = LTXJAV_SITE_ID
            assertEquals(
                LTXJAV_SITE_ID to "/idol/miku",
                vm.preferredSiteAndPath(stored)
            )
            // 只有手动切换到 123 才会使用 123，且不再随全局站点变化
            vm.setSitePreference(FollowedFilter.All, FollowedSitePreference.PREFER_123)
            assertEquals(FollowedSitePreference.PREFER_123, vm.sitePreferenceFor(FollowedFilter.All))
            assertEquals(
                DEFAULT_SITE_ID to "/cn/actresses/miku",
                vm.preferredSiteAndPath(stored, FollowedFilter.All)
            )
            activeSite.value = LTXJAV_SITE_ID
            assertEquals(
                DEFAULT_SITE_ID to "/cn/actresses/miku",
                vm.preferredSiteAndPath(stored, FollowedFilter.All)
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `default loads ltx feed and switching active site does not leave ltx until manual preference change`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = FollowedActressRepository(
                dao = InMemoryActressDao(),
                feedDao = InMemoryFeedDao()
            )
            val actress = FollowedActress(
                path = "/cn/actresses/miku",
                name = "Miku",
                primarySiteId = DEFAULT_SITE_ID,
                japaneseName = "三久",
                sitePaths = mapOf(
                    DEFAULT_SITE_ID to "/cn/actresses/miku",
                    LTXJAV_SITE_ID to "/idol/miku"
                )
            )
            repo.follow(actress)

            val fetchCounts = linkedMapOf<String, Int>()
            fun fakeSite(siteId: String) = object : VideoSite {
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
                    fetchCounts[siteId] = (fetchCounts[siteId] ?: 0) + 1
                    return CategoryPage(
                        videos = listOf(Video(id = "$siteId-video", title = siteId, category = "", siteId = siteId)),
                        siteId = siteId
                    )
                }
            }
            val site123 = fakeSite(DEFAULT_SITE_ID)
            val siteLtx = fakeSite(LTXJAV_SITE_ID)
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltx.example")
                        )
                    )
                },
                customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) siteLtx else site123 }
            )
            val activeSite = MutableStateFlow(DEFAULT_SITE_ID)
            val sitePrefs = MutableStateFlow<Map<String, FollowedSitePreference>>(emptyMap())
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = registry,
                preferredSiteId = DEFAULT_SITE_ID,
                coverResolver = null,
                injectedScope = scope,
                sitePreferencesFlow = sitePrefs,
                onSaveSitePreference = { k, v -> sitePrefs.value = sitePrefs.value + (k to v) },
                activeSiteIdFlow = activeSite
            )

            // 默认优先 LTX：即使全局激活站点是 123，也先加载 LTX 作品
            assertEquals("ltxjav-video", vm.feeds.value.getValue(actress.path).videos.single().id)
            assertEquals(1, fetchCounts[LTXJAV_SITE_ID])
            assertEquals(null, fetchCounts[DEFAULT_SITE_ID])

            // 全局站点切换不改变默认 LTX 偏好，也不重复请求
            activeSite.value = LTXJAV_SITE_ID
            assertEquals("ltxjav-video", vm.feeds.value.getValue(actress.path).videos.single().id)
            activeSite.value = DEFAULT_SITE_ID
            assertEquals("ltxjav-video", vm.feeds.value.getValue(actress.path).videos.single().id)
            assertEquals(1, fetchCounts[LTXJAV_SITE_ID])
            assertEquals(null, fetchCounts[DEFAULT_SITE_ID])

            // 手动切到「跟随当前站」后才跟随全局站点切换
            vm.setSitePreference(FollowedFilter.All, FollowedSitePreference.FOLLOW_CURRENT)
            assertEquals("123av-video", vm.feeds.value.getValue(actress.path).videos.single().id)
            assertEquals(1, fetchCounts[DEFAULT_SITE_ID])
            activeSite.value = LTXJAV_SITE_ID
            assertEquals("ltxjav-video", vm.feeds.value.getValue(actress.path).videos.single().id)
            assertEquals(1, fetchCounts[LTXJAV_SITE_ID])
            activeSite.value = DEFAULT_SITE_ID
            assertEquals("123av-video", vm.feeds.value.getValue(actress.path).videos.single().id)
            assertEquals(1, fetchCounts[DEFAULT_SITE_ID])

            // 若当前视图显式偏好 123，再切换全局站点也不应切到 LTX
            vm.setSitePreference(FollowedFilter.All, FollowedSitePreference.PREFER_123)
            activeSite.value = LTXJAV_SITE_ID
            assertEquals("123av-video", vm.feeds.value.getValue(actress.path).videos.single().id)
            assertEquals(1, fetchCounts[LTXJAV_SITE_ID])
        } finally {
            scope.cancel()
        }
    }
}
