package com.av123.video.data.repository

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.prefs.DEFAULT_PAGE_CACHE_ENTRIES
import com.av123.video.data.prefs.clampPageCacheMaxEntries
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.ui.util.AppLog
import kotlinx.serialization.Serializable

/** 页面缓存构成：首页 / 列表页 / 详情页各自的条数与字节数 */
data class PageCacheStats(
    val feedBytes: Long,
    val feedCount: Int,
    val listBytes: Long,
    val listCount: Int,
    val detailBytes: Long,
    val detailCount: Int
) {
    val totalBytes: Long get() = feedBytes + listBytes + detailBytes
    val listLikeBytes: Long get() = feedBytes + listBytes
    val listLikeCount: Int get() = feedCount + listCount
}

/** 页面缓存解析版本号：解析结构调整时递增，旧版本缓存读取时自动失效重拉 */
internal const val CURRENT_PAGE_CACHE_PARSER_VERSION = 1

/** 首页缓存信封：在不改 Room 表结构的前提下携带解析版本号 */
@Serializable
internal data class CachedFeedEnvelope(
    val parserVersion: Int = 0,
    val feed: HomeFeed
)

/** 列表页缓存载荷：label 为分栏栏目的显示名（分类页为 null） */
@Serializable
internal data class CachedListPage(
    val label: String? = null,
    val page: CategoryPage,
    val parserVersion: Int = 0
)

/** 详情页缓存载荷：合并后的完整影片 + 静态相关推荐（详情页 SWR 缓存） */
@Serializable
internal data class CachedDetail(
    val video: Video,
    val related: List<Video> = emptyList(),
    val parserVersion: Int = 0
)

/**
 * 首页/列表页磁盘缓存（Room）。冷启动先读缓存即时渲染，再走网络静默刷新；
 * 只缓存第一页（筛选/翻页结果不缓存，避免冷启动落在某次临时筛选条件上）。
 */
class PageCacheStore(private val dao: PageCacheDao) {

    @Volatile
    var maxEntries: Int = DEFAULT_PAGE_CACHE_ENTRIES
        private set

    fun setMaxEntries(limit: Int) {
        maxEntries = clampPageCacheMaxEntries(limit)
    }

    /** 全部缓存条目（诊断/兼容用途） */
    suspend fun getAll(): List<PageCacheEntity> = dao.getAll()

    /** 冷启动水合：只取首页/列表页，避免把详情缓存整包读进内存；自动跳过旧解析版本缓存 */
    suspend fun getForHydration(): List<PageCacheEntity> =
        dao.getAllForHydration().mapNotNull { entity ->
            if (!isFeedKey(entity.cacheKey)) {
                decodeList(entity.payloadJson) ?: return@mapNotNull null
                entity
            } else {
                val normalizedFeed = decodeFeed(entity.payloadJson) ?: return@mapNotNull null
                entity.copy(
                    payloadJson = AppJson.encodeToString(
                        CachedFeedEnvelope.serializer(),
                        CachedFeedEnvelope(
                            parserVersion = CURRENT_PAGE_CACHE_PARSER_VERSION,
                            feed = normalizedFeed
                        )
                    )
                )
            }
        }

    /** 详情缓存按最近使用保留上限，淘汰更早的条目 */
    suspend fun pruneDetailCache(maxEntries: Int = DETAIL_CACHE_MAX_ENTRIES) {
        if (maxEntries <= 0) return
        runCatchingCancellable {
            val staleKeys = dao.detailKeysBeyond(maxEntries)
            if (staleKeys.isNotEmpty()) dao.deleteByKeys(staleKeys)
        }.onFailure { logWriteFailure("pruneDetailCache", it) }
    }

    /** 页面缓存（首页/列表/详情 JSON）按最近写入时间保留 [limit] 条，淘汰超限旧记录 */
    suspend fun pruneToLimit(limit: Int = maxEntries): Int {
        if (limit <= 0) return 0
        return runCatchingCancellable {
            val staleKeys = dao.allKeysBeyond(limit)
            if (staleKeys.isNotEmpty()) dao.deleteByKeys(staleKeys)
            staleKeys.size
        }.onFailure { logWriteFailure("pruneToLimit", it) }.getOrDefault(0)
    }

    /** 缓存载荷占用字节数（用于设置页展示） */
    suspend fun totalBytes(): Long = dao.totalBytes()

    /** 按首页/列表/详情分组的条数与字节数（存储空间页展示构成） */
    suspend fun stats(): PageCacheStats {
        val rows = dao.stats()
        var feedBytes = 0L
        var feedCount = 0
        var listBytes = 0L
        var listCount = 0
        var detailBytes = 0L
        var detailCount = 0
        rows.forEach { row ->
            when {
                isFeedKey(row.cacheKey) -> {
                    feedBytes += row.bytes
                    feedCount++
                }
                isDetailKey(row.cacheKey) -> {
                    detailBytes += row.bytes
                    detailCount++
                }
                else -> {
                    listBytes += row.bytes
                    listCount++
                }
            }
        }
        return PageCacheStats(
            feedBytes = feedBytes,
            feedCount = feedCount,
            listBytes = listBytes,
            listCount = listCount,
            detailBytes = detailBytes,
            detailCount = detailCount
        )
    }

    /** 清空首页/列表/详情缓存 */
    suspend fun clearAll() {
        runCatchingCancellable { dao.clear() }
            .onFailure { logWriteFailure("clearAll", it) }
    }

    suspend fun getFeed(siteId: String = DEFAULT_SITE_ID): HomeFeed? =
        (dao.get(feedKey(siteId)) ?: if (normalizeSite(siteId) == DEFAULT_SITE_ID) dao.get(FEED_KEY) else null)
            ?.let { entity -> decodeFeed(entity.payloadJson) }

    internal fun decodeFeed(json: String): HomeFeed? =
        runCatching { AppJson.decodeFromString(CachedFeedEnvelope.serializer(), json) }
            .getOrNull()
            ?.takeIf { it.parserVersion == CURRENT_PAGE_CACHE_PARSER_VERSION }
            ?.feed
            ?.let(::normalizeHomeFeed)

    suspend fun putFeed(feed: HomeFeed) {
        runCatchingCancellable {
            dao.upsert(
                PageCacheEntity(
                    cacheKey = feedKey(feed.siteId),
                    payloadJson = AppJson.encodeToString(
                        CachedFeedEnvelope.serializer(),
                        CachedFeedEnvelope(
                            parserVersion = CURRENT_PAGE_CACHE_PARSER_VERSION,
                            feed = feed
                        )
                    ),
                    cachedAt = System.currentTimeMillis()
                )
            )
            pruneToLimit()
        }.onFailure { logWriteFailure("putFeed", it) }
    }

    internal suspend fun getList(cacheKey: String): Pair<CachedListPage, Long>? =
        dao.get(cacheKey)?.let { entity ->
            decodeList(entity.payloadJson)?.let { it to entity.cachedAt }
        }

    /** 反序列化列表页缓存载荷（损坏或解析版本过期返回 null，调用方按无缓存处理） */
    internal fun decodeList(json: String): CachedListPage? =
        runCatching { AppJson.decodeFromString(CachedListPage.serializer(), json) }
            .getOrNull()
            ?.takeIf { it.parserVersion == CURRENT_PAGE_CACHE_PARSER_VERSION }
            ?.let { cached ->
                val normalizedVideos = cached.page.videos.map(VideoCodeNormalizer::normalizeVideoPresentation)
                if (normalizedVideos == cached.page.videos) cached
                else cached.copy(page = cached.page.copy(videos = normalizedVideos))
            }

    suspend fun putList(cacheKey: String, label: String?, page: CategoryPage) {
        // 完全空页不写缓存：无映射的分类（如首页"精选"）会返回空 CategoryPage，
        // 落盘后冷启动会把它误恢复成真实栏目状态（空列表+无分页，UI 不会再回退到 feed）。
        // 同时清掉可能存在的同 key 旧缓存，防止缓存永久停留在空态。
        val isEffectivelyEmpty = page.videos.isEmpty() &&
            page.entries.isEmpty() &&
            page.pagination == null &&
            page.filters.isEmpty() &&
            page.searchField == null &&
            page.actressProfile == null
        if (isEffectivelyEmpty) {
            runCatchingCancellable { dao.delete(cacheKey) }
                .onFailure { logWriteFailure("putList-empty-delete", it) }
            return
        }
        runCatchingCancellable {
            dao.upsert(
                PageCacheEntity(
                    cacheKey = cacheKey,
                    payloadJson = AppJson.encodeToString(
                        CachedListPage.serializer(),
                        CachedListPage(
                            label = label,
                            page = page,
                            parserVersion = CURRENT_PAGE_CACHE_PARSER_VERSION
                        )
                    ),
                    cachedAt = System.currentTimeMillis()
                )
            )
            pruneToLimit()
        }.onFailure { logWriteFailure("putList", it) }
    }

    // —— 详情页缓存 ——

    /**
     * 读详情页缓存（损坏返回 null，调用方按无缓存走网络）。
     * 返回载荷与落盘时间，供调用方判断是否过期需后台刷新。
     */
    internal suspend fun getDetail(videoId: String, siteId: String = DEFAULT_SITE_ID): Pair<CachedDetail, Long>? {
        val entity = dao.get(detailKey(videoId, siteId))
            ?: if (normalizeSite(siteId) == DEFAULT_SITE_ID) dao.get("$DET_KEY_PREFIX$videoId") else null
        return entity?.let { row ->
            runCatching {
                AppJson.decodeFromString(CachedDetail.serializer(), row.payloadJson)
            }.getOrNull()
                ?.takeIf { it.parserVersion == CURRENT_PAGE_CACHE_PARSER_VERSION }
                ?.let { detail ->
                    val normalized = detail.copy(
                        video = VideoCodeNormalizer.normalizeVideoPresentation(detail.video),
                        related = detail.related.map(VideoCodeNormalizer::normalizeVideoPresentation)
                    )
                    normalized to row.cachedAt
                }
        }
    }

    private fun normalizeHomeFeed(feed: HomeFeed): HomeFeed = feed.copy(
        featured = feed.featured.map(VideoCodeNormalizer::normalizeVideoPresentation),
        hot = feed.hot.map(VideoCodeNormalizer::normalizeVideoPresentation),
        latest = feed.latest.map(VideoCodeNormalizer::normalizeVideoPresentation),
        byCategory = feed.byCategory.mapValues { (_, list) ->
            list.map(VideoCodeNormalizer::normalizeVideoPresentation)
        },
        extraSections = feed.extraSections.map { section ->
            section.copy(videos = section.videos.map(VideoCodeNormalizer::normalizeVideoPresentation))
        }
    )

    /** 失效指定影片的详情页缓存（含旧版无站点前缀键） */
    suspend fun invalidateDetail(videoId: String, siteId: String = DEFAULT_SITE_ID) {
        runCatchingCancellable {
            dao.delete(detailKey(videoId, siteId))
            if (normalizeSite(siteId) == DEFAULT_SITE_ID) dao.delete("$DET_KEY_PREFIX$videoId")
        }.onFailure { logWriteFailure("invalidateDetail", it) }
    }

    /** 写详情页缓存（合并后的完整影片 + 相关推荐），覆盖同影片旧缓存 */
    suspend fun putDetail(
        videoId: String,
        video: Video,
        related: List<Video>,
        siteId: String = video.siteId
    ) {
        runCatchingCancellable {
            dao.upsert(
                PageCacheEntity(
                    cacheKey = detailKey(videoId, siteId),
                    payloadJson = AppJson.encodeToString(
                        CachedDetail.serializer(),
                        CachedDetail(
                            video = video,
                            related = related,
                            parserVersion = CURRENT_PAGE_CACHE_PARSER_VERSION
                        )
                    ),
                    cachedAt = System.currentTimeMillis()
                )
            )
            pruneToLimit()
        }.onFailure { logWriteFailure("putDetail", it) }
    }

    /** 缓存写入失败只记录日志，不向上抛出，避免磁盘满/SQLite 异常导致进程崩溃 */
    private fun logWriteFailure(operation: String, error: Throwable) {
        runCatching {
            AppLog.w(TAG, "页面缓存写入失败($operation): ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    companion object {
        private const val TAG = "PageCacheStore"

        const val FEED_KEY = "feed"
        const val CAT_KEY_PREFIX = "cat:"
        const val CH_KEY_PREFIX = "ch:"
        const val DET_KEY_PREFIX = "det:"

        /** 详情缓存保留上限；超出后按 cachedAt 淘汰最旧条目 */
        const val DETAIL_CACHE_MAX_ENTRIES = 200

        private fun normalizeSite(siteId: String): String =
            siteId.trim().ifBlank { DEFAULT_SITE_ID }

        fun feedKey(siteId: String = DEFAULT_SITE_ID): String =
            "${normalizeSite(siteId)}:$FEED_KEY"

        fun categoryKey(category: String, siteId: String = DEFAULT_SITE_ID): String =
            "${normalizeSite(siteId)}:$CAT_KEY_PREFIX$category"

        fun channelKey(path: String, siteId: String = DEFAULT_SITE_ID): String =
            "${normalizeSite(siteId)}:$CH_KEY_PREFIX$path"

        fun detailKey(videoId: String, siteId: String = DEFAULT_SITE_ID): String =
            "${normalizeSite(siteId)}:$DET_KEY_PREFIX$videoId"

        fun isFeedKey(cacheKey: String): Boolean =
            cacheKey == FEED_KEY || cacheKey.endsWith(":$FEED_KEY")

        fun isCategoryKeyForSite(cacheKey: String, siteId: String = DEFAULT_SITE_ID): Boolean {
            val norm = normalizeSite(siteId)
            return cacheKey.startsWith("$norm:$CAT_KEY_PREFIX") ||
                (norm == DEFAULT_SITE_ID && cacheKey.startsWith(CAT_KEY_PREFIX))
        }

        fun extractCategoryFromKey(cacheKey: String): String =
            cacheKey.substringAfter(":$CAT_KEY_PREFIX", cacheKey.removePrefix(CAT_KEY_PREFIX))

        fun isChannelKeyForSite(cacheKey: String, siteId: String = DEFAULT_SITE_ID): Boolean {
            val norm = normalizeSite(siteId)
            return cacheKey.startsWith("$norm:$CH_KEY_PREFIX") ||
                (norm == DEFAULT_SITE_ID && cacheKey.startsWith(CH_KEY_PREFIX))
        }

        fun extractChannelPathFromKey(cacheKey: String): String =
            cacheKey.substringAfter(":$CH_KEY_PREFIX", cacheKey.removePrefix(CH_KEY_PREFIX))

        fun isDetailKey(cacheKey: String): Boolean =
            cacheKey.startsWith(DET_KEY_PREFIX) || cacheKey.contains(":$DET_KEY_PREFIX")
    }
}
