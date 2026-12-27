package com.av123.video.data.crosssite

import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoSite
import com.av123.video.data.source.extractActressSlugFromPath

/** 创作者页缓存默认新鲜期：与栏目列表页缓存过期口径一致（1 小时） */
const val DEFAULT_CACHE_AGE_MS = 60L * 60L * 1000L

/** 去掉查询串并裁剪空白后的站点相对路径（缓存 key / 单飞 key / 抓取入参统一口径） */
internal fun cleanActressPagePath(path: String): String = path.substringBefore('?').trim()

/**
 * 估算一次创作者页抓取实际会发出的 HTTP 请求数（供跨站探测预算按实际请求记账）：
 * - [mainOnly] = true 时数据源只抓主页面，恒为 1；
 * - `123` 创作者详情/索引页非 `/ja/` 路径会并发抓主页面与日文对照页，记 2；`/ja/` 路径记 1；
 * - `LTX` 创作者详情 `/idol/<slug>`（非 `/ja/idol/`）会并发抓日文资料页，记 2；其余记 1。
 */
internal fun estimateHttpRequestCount(siteId: String, path: String, mainOnly: Boolean): Int {
    if (mainOnly) return 1
    val cleanPath = cleanActressPagePath(path)
    if (cleanPath.isBlank()) return 1
    val lower = cleanPath.lowercase()
    return when (siteId.trim()) {
        LTXJAV_SITE_ID -> if (lower.startsWith("/idol/") && !lower.startsWith("/ja/idol/")) 2 else 1
        DEFAULT_SITE_ID -> {
            val segment = lower.trimEnd('/').substringAfterLast('/')
            val isActressPage = extractActressSlugFromPath(cleanPath) != null || segment == "actresses"
            if (isActressPage && !lower.startsWith("/ja/")) 2 else 1
        }
        else -> 1
    }
}

/**
 * 123 创作者详情路径 `/<locale>/actresses/<slug>`（locale 可为 ja/cn/en/tw 等）
 * 用于跨语种缓存双查与按请求路径精确写回。
 */
private val ACTRESS_DETAIL_LOCALE_PATH = Regex("""^/([a-zA-Z]{2,5})/actresses/([^/?#]+)/?$""")

/**
 * 创作者页统一加载器（P2）：
 * 先读频道页缓存（含 123 `/ja/` 与 `/cn/` 跨语种双查；TTL 内且页面有意义直接返回，零 HTTP）→
 * 调用方独立扣减预算 → 单飞（key 含 mainOnly 模式）→ 块内二次检查缓存 →
 * [CrossSiteRateLimiter.pace] 抓取 → 仅有意义页面写回 `page_cache`（mainOnly 降级页不写回）。
 *
 * 约定：外层仅用 [CrossSiteRateLimiter.singleFlight]（不占许可），内部仅一次 [CrossSiteRateLimiter.pace]，
 * 严禁在调用方已持有 `pace` 许可时再调用 [load]（避免嵌套许可死锁）。
 */
class ActressPageLoader(
    private val siteProvider: (String) -> VideoSite,
    private val pageCacheStore: PageCacheStore,
    private val rateLimiter: CrossSiteRateLimiter,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun load(
        siteId: String,
        path: String,
        label: String = "",
        name: String = "",
        maxCacheAgeMs: Long = DEFAULT_CACHE_AGE_MS,
        mainOnly: Boolean = false,
        consumeBudget: ((Int) -> Boolean)? = null
    ): CategoryPage? {
        val cleanSiteId = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val cleanPath = cleanActressPagePath(path)
        if (cleanPath.isBlank()) return null
        val cacheKey = PageCacheStore.channelKey(cleanPath, cleanSiteId)
        readFreshCachedPage(cleanSiteId, cleanPath, clockMs(), maxCacheAgeMs)?.let { return it }

        // 预算由每个调用方在进入单飞前独立扣减：缓存命中（含跨语种双查）已在上方零预算返回
        val httpCount = estimateHttpRequestCount(cleanSiteId, cleanPath, mainOnly)
        if (consumeBudget != null && !consumeBudget.invoke(httpCount)) {
            return null
        }

        return rateLimiter.singleFlight("actress-page:$cleanSiteId:$cleanPath:$mainOnly") {
            // 二次检查：并发等待方进入执行体时可能已有其他任务写入新鲜缓存
            readFreshCachedPage(cleanSiteId, cleanPath, clockMs(), maxCacheAgeMs)?.let { return@singleFlight it }
            val site = siteProvider(cleanSiteId)
            val fetched = rateLimiter.pace {
                if (mainOnly) {
                    site.fetchByPathMainOnly(path = cleanPath, label = label, page = 1, params = emptyMap())
                } else {
                    site.fetchByPath(path = cleanPath, label = label, page = 1, params = emptyMap())
                }
            }
            // 空壳页面（无资料、无条目、无视频）不落缓存，避免污染冷启动恢复结果；
            // mainOnly 降级页（非 /ja/ 路径，可能缺少日文合并资料）也不写回共享缓存，避免污染后续完整抓取
            val degradedMainOnly = mainOnly && !cleanPath.startsWith("/ja/", ignoreCase = true)
            if (isMeaningfulPage(fetched) && !degradedMainOnly) {
                pageCacheStore.putList(cacheKey, label, fetched)
            }
            fetched
        }
    }

    private suspend fun readFreshCachedPage(
        siteId: String,
        cleanPath: String,
        nowMs: Long,
        maxCacheAgeMs: Long
    ): CategoryPage? {
        val cachePaths = buildList {
            add(cleanPath)
            addAll(dualLookupPaths(siteId, cleanPath))
        }
        for (cachePath in cachePaths) {
            val cacheKey = PageCacheStore.channelKey(cachePath, siteId)
            val page = runCatchingCancellable {
                pageCacheStore.getList(cacheKey)?.let { (cached, cachedAt) ->
                    val fresh = nowMs - cachedAt <= maxCacheAgeMs
                    if (fresh && isMeaningfulPage(cached.page)) cached.page else null
                }
            }.getOrNull()
            if (page != null) return page
        }
        return null
    }

    /** 123 创作者详情页跨语种缓存候选：优先 `/ja/actresses/<slug>` 与 `/cn/actresses/<slug>` */
    private fun dualLookupPaths(siteId: String, cleanPath: String): List<String> {
        if (siteId != DEFAULT_SITE_ID) return emptyList()
        val match = ACTRESS_DETAIL_LOCALE_PATH.matchEntire(cleanPath) ?: return emptyList()
        val locale = match.groupValues[1].lowercase()
        val slug = match.groupValues[2]
        val jaPath = "/ja/actresses/$slug"
        val cnPath = "/cn/actresses/$slug"
        val alternates = if (locale == "ja") listOf(cnPath) else listOf(jaPath, cnPath)
        return alternates
            .filterNot { it.equals(cleanPath, ignoreCase = true) }
            .distinct()
    }

    private fun isMeaningfulPage(page: CategoryPage): Boolean =
        page.actressProfile != null || page.entries.isNotEmpty() || page.videos.isNotEmpty()
}
