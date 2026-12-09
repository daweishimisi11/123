package com.av123.video.data.repository

import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SiteFeedAndCategoryIsolationTest {

    private class FakePageCacheDao : PageCacheDao {
        private val entries = mutableMapOf<String, PageCacheEntity>()
        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun getAllForHydration(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun detailKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun allKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun deleteByKeysChunk(cacheKeys: List<String>) {}
        override suspend fun totalBytes(): Long = 0L
        override suspend fun stats(): List<PageCacheStatRow> = emptyList()
        override suspend fun get(cacheKey: String): PageCacheEntity? = entries[cacheKey]
        override suspend fun upsert(entity: PageCacheEntity) {
            entries[entity.cacheKey] = entity
        }
        override suspend fun delete(cacheKey: String) {
            entries.remove(cacheKey)
        }
        override suspend fun clear() {
            entries.clear()
        }
    }

    private class FakeVideoSite(override val siteId: String) : VideoSite {
        var feedFetchCount = 0

        override suspend fun fetchHomeFeed(): HomeFeed {
            feedFetchCount++
            return HomeFeed(
                categories = listOf("全部", "热门"),
                featured = emptyList(),
                hot = listOf(
                    Video(
                        id = "${siteId}_v1",
                        title = "Video $siteId",
                        category = "热门",
                        siteId = siteId
                    )
                ),
                latest = emptyList(),
                byCategory = emptyMap(),
                siteId = siteId
            )
        }

        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(
                videos = listOf(
                    Video(
                        id = "${siteId}_cat_$page",
                        title = "$category $page",
                        category = category,
                        siteId = siteId
                    )
                ),
                siteId = siteId
            )

        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = CategoryPage(videos = emptyList(), siteId = siteId)

        override suspend fun search(keyword: String, page: Int): CategoryPage =
            CategoryPage(videos = emptyList(), siteId = siteId)

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
            VideoDetail(video = reference)

        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
            emptyList()
    }

    @Test
    fun `siteFeedStates and categoryPagesBySite remain isolated across site switches`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val site123 = FakeVideoSite(DEFAULT_SITE_ID)
            val siteLtx = FakeVideoSite(LTXJAV_SITE_ID)
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, displayName = "123av", shortBadge = "123av"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, displayName = "LtxJav", shortBadge = "LTX")
                        )
                    )
                },
                customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) siteLtx else site123 }
            )
            val repo = VideoRepository(
                siteRegistry = registry,
                scope = scope,
                errorReporter = ErrorReporter(),
                pageCacheStore = PageCacheStore(FakePageCacheDao()),
                initialSiteId = DEFAULT_SITE_ID
            )

            // 初始仅加载默认站点 123av，LTX 不应被提前预拉取
            assertEquals(1, site123.feedFetchCount)
            assertEquals(0, siteLtx.feedFetchCount)
            assertNotNull(repo.siteFeedStates.value[DEFAULT_SITE_ID]?.feed)
            assertNull(repo.siteFeedStates.value[LTXJAV_SITE_ID])

            // 加载 123av 分类页
            repo.loadCategoryPage("热门", 1, DEFAULT_SITE_ID).join()
            assertEquals(
                "${DEFAULT_SITE_ID}_cat_1",
                repo.categoryPagesBySite.value[DEFAULT_SITE_ID]?.get("热门")?.videos?.firstOrNull()?.id
            )

            // 切换到 LTX：按需拉取 LTX，同时 123av 状态保持不变
            repo.switchActiveSite(LTXJAV_SITE_ID)
            assertEquals(1, siteLtx.feedFetchCount)
            assertEquals(
                "${DEFAULT_SITE_ID}_v1",
                repo.siteFeedStates.value[DEFAULT_SITE_ID]?.feed?.hot?.firstOrNull()?.id
            )
            assertEquals(
                "${LTXJAV_SITE_ID}_v1",
                repo.siteFeedStates.value[LTXJAV_SITE_ID]?.feed?.hot?.firstOrNull()?.id
            )

            repo.loadCategoryPage("热门", 2, LTXJAV_SITE_ID).join()
            assertEquals(
                "${DEFAULT_SITE_ID}_cat_1",
                repo.categoryPagesBySite.value[DEFAULT_SITE_ID]?.get("热门")?.videos?.firstOrNull()?.id
            )
            assertEquals(
                "${LTXJAV_SITE_ID}_cat_2",
                repo.categoryPagesBySite.value[LTXJAV_SITE_ID]?.get("热门")?.videos?.firstOrNull()?.id
            )
        } finally {
            scope.cancel()
        }
    }
}
