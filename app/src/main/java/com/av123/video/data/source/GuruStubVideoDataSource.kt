package com.av123.video.data.source

import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.repository.PlaybackSource

/**
 * Guru 站点只读占位实现（Batch 1 骨架阶段）：
 * - 保证 [SiteRegistry] 能安全创建与路由 `guru` 实例而不会误落入 `123av` 的 Jsoup 解析器；
 * - 正式解析与直解实现将在 Batch 2 由 `GuruVideoDataSource` 替换。
 */
internal class GuruStubVideoDataSource(
    private val configProvider: () -> JsoupSiteConfig
) : VideoSite {

    override val siteId: String
        get() = configProvider().id

    override val configVersion: String
        get() = "${configProvider().id}@${configProvider().version}-stub"

    override suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int): PlaybackSource? = null

    override suspend fun fetchHomeFeed(): HomeFeed = HomeFeed(
        categories = emptyList(),
        featured = emptyList(),
        hot = emptyList(),
        latest = emptyList(),
        byCategory = emptyMap(),
        siteId = siteId
    )

    override suspend fun fetchByCategory(category: String, page: Int): CategoryPage = CategoryPage(
        videos = emptyList(),
        siteId = siteId
    )

    override suspend fun fetchByPath(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage = CategoryPage(
        videos = emptyList(),
        siteId = siteId
    )

    override suspend fun fetchVideoDetail(reference: Video): VideoDetail =
        throw UnsupportedOperationException("Guru 数据源将在后续批次启用")

    override suspend fun search(keyword: String, page: Int): CategoryPage = CategoryPage(
        videos = emptyList(),
        siteId = siteId
    )

    override suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video> =
        emptyList()
}
