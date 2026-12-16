package com.av123.video.ui.screens.followed

import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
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

    @Test
    fun `follow current resolves to active site and follows site switches`() = runBlocking {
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
            val vm = FollowedViewModel(
                followedActressRepository = repo,
                siteRegistry = registry,
                preferredSiteId = DEFAULT_SITE_ID,
                coverResolver = null,
                injectedScope = scope,
                activeSiteIdFlow = activeSite
            )
            val stored = vm.actresses.value.firstOrNull() ?: repo.actresses.value.first()
            assertEquals(
                DEFAULT_SITE_ID to "/cn/actresses/miku",
                vm.preferredSiteAndPath(stored)
            )
            activeSite.value = LTXJAV_SITE_ID
            assertEquals(
                LTXJAV_SITE_ID to "/idol/miku",
                vm.preferredSiteAndPath(stored)
            )
        } finally {
            scope.cancel()
        }
    }
}
