package com.av123.video.data.repository

import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite

/** 07-version-dedup 单元测试共用的纯 JVM 假件 */
internal object VersionDedupTestFixtures {

    val AV_CONFIG = JsoupSiteConfig(
        id = DEFAULT_SITE_ID,
        displayName = "123av",
        baseUrl = "https://123av.example",
        localePath = "cn",
        videoPathSegment = "v",
        parserKind = "123av"
    )

    val LTX_CONFIG = JsoupSiteConfig(
        id = LTXJAV_SITE_ID,
        displayName = "LTX",
        baseUrl = "https://ltx.example",
        localePath = "",
        videoPathSegment = "video",
        parserKind = "ltxjav"
    )

    class InMemoryPageCacheDao : PageCacheDao {
        val entries = linkedMapOf<String, PageCacheEntity>()
        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun getAllForHydration(): List<PageCacheEntity> = emptyList()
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

    class FakeVideoSite(
        private val config: JsoupSiteConfig,
        private val detailHandler: suspend (Video) -> VideoDetail = { VideoDetail(null, emptyList()) },
        private val searchHandler: suspend (String, Int) -> CategoryPage = { _, page ->
            CategoryPage(videos = emptyList(), pagination = Pagination(page, 1), siteId = config.id)
        }
    ) : VideoSite {
        override val siteId: String get() = config.id
        override val configVersion: String get() = "${config.id}@1"
        override suspend fun fetchHomeFeed(): HomeFeed = HomeFeed(
            categories = emptyList(),
            featured = emptyList(),
            hot = emptyList(),
            latest = emptyList(),
            byCategory = emptyMap(),
            siteId = config.id
        )
        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(videos = emptyList(), siteId = config.id)
        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = CategoryPage(videos = emptyList(), siteId = config.id)
        override suspend fun search(keyword: String, page: Int): CategoryPage = searchHandler(keyword, page)
        override suspend fun fetchVideoDetail(reference: Video): VideoDetail = detailHandler(reference)
        override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> = emptyList()
    }

    fun registry(avSite: VideoSite, ltxSite: VideoSite): SiteRegistry = SiteRegistry(
        bundleProvider = {
            SiteConfigBundle(
                schemaVersion = 2,
                version = 1,
                sites = listOf(AV_CONFIG, LTX_CONFIG)
            )
        },
        customSiteFactory = { cfg -> if (cfg.id == LTXJAV_SITE_ID) ltxSite else avSite }
    )

    val ownUncensoredLink = VideoVersionLink(
        videoId = "snos-461-uncensored-leak",
        label = "123无码",
        path = "/cn/v/snos-461-uncensored-leak",
        siteId = DEFAULT_SITE_ID
    )

    fun avVideo(): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461",
        category = "",
        detailPath = "/cn/v/snos-461",
        alternateVersions = listOf(ownUncensoredLink),
        siteId = DEFAULT_SITE_ID
    )

    fun ltxVideo(): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461 LTX",
        category = "",
        detailPath = "/video/snos-461",
        // 非空简介可避开 LTX 简介补全的另一条独立跨站请求，让网络计数只反映版本探测
        synopsis = "Synopsis already present",
        siteId = LTXJAV_SITE_ID
    )

    fun avDetail(): VideoDetail = VideoDetail(video = avVideo(), relatedStatic = emptyList())
}
