package com.av123.video.data.source

import com.av123.video.data.net.HttpClient
import com.av123.video.data.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import java.io.File

enum class SiteConfigSource {
    /** assets 内置配置 */
    BUNDLED,

    /** filesDir 下已校验的缓存配置 */
    CACHE,

    /** 代码兜底（assets 与缓存都不可用） */
    FALLBACK
}

data class SiteConfigState(
    val bundle: SiteConfigBundle,
    val source: SiteConfigSource,
    val cachedAt: Long? = null,
    val etag: String? = null,
    val lastCheckedAt: Long? = null,
    val lastError: String? = null
) {
    val config: SiteConfig
        get() = bundle.sites.firstOrNull { it.id == "123av" } ?: bundle.sites.first()

    fun siteConfig(siteId: String): SiteConfig? =
        bundle.sites.firstOrNull { it.id == siteId }
}

@Serializable
private data class CachedSiteConfigBundle(
    val savedAt: Long,
    val bundle: SiteConfigBundle,
    val etag: String? = null,
    val lastCheckedAt: Long = 0L,
    /** 通过 v1 单站 JSON 局部更新过的站点 id，用于等版本冷启动时保留更新 */
    val singleSiteUpdatedIds: List<String> = emptyList()
)

@Serializable
private data class LegacyCachedSiteConfig(
    val savedAt: Long,
    val config: SiteConfig,
    val etag: String? = null,
    val lastCheckedAt: Long = 0L
)

/** 远程配置 HTTP 响应（测试可注入假实现） */
data class SiteConfigHttpResult(
    val code: Int,
    val body: String,
    val etag: String? = null
)

sealed interface SiteConfigRefreshResult {
    data class Updated(val config: SiteConfig) : SiteConfigRefreshResult
    data object NotModified : SiteConfigRefreshResult
    data object Skipped : SiteConfigRefreshResult
    data class Failed(val message: String) : SiteConfigRefreshResult
}

/**
 * 站点配置存储（支持 v2 多站 Bundle + 向下兼容单站 v1 局部更新）：
 *
 * 启动顺序：有效缓存（version 高于内置）→ assets 内置 → 代码兜底。
 * 远程刷新：HTTPS + ETag/304 + 最短刷新间隔 + [SiteConfig.remoteEnabled] kill switch。
 *
 * 远程成功后只更新本地缓存/StateFlow；当前进程的数据源仍使用启动时配置，
 * 新配置在下次冷启动生效，避免运行中替换仓库造成页面状态撕裂。
 */
class SiteConfigStore(
    private val bundledBundle: SiteConfigBundle,
    private val cacheFile: File,
    private val hydrateAsync: Boolean = false,
    private val hydrateDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val fetcher: suspend (url: String, etag: String?) -> SiteConfigHttpResult =
        ::fetchRemoteConfig
) {
    constructor(
        bundled: SiteConfig,
        cacheFile: File,
        hydrateAsync: Boolean = false,
        hydrateDispatcher: CoroutineDispatcher = Dispatchers.IO,
        fetcher: suspend (url: String, etag: String?) -> SiteConfigHttpResult = ::fetchRemoteConfig
    ) : this(
        bundledBundle = SiteConfigBundle(
            schemaVersion = bundled.schemaVersion,
            version = bundled.version,
            sites = listOf(bundled)
        ),
        cacheFile = cacheFile,
        hydrateAsync = hydrateAsync,
        hydrateDispatcher = hydrateDispatcher,
        fetcher = fetcher
    )

    private val _state = MutableStateFlow(
        SiteConfigState(bundle = bundledBundle, source = SiteConfigSource.BUNDLED)
    )
    val state: StateFlow<SiteConfigState> = _state.asStateFlow()

    val currentBundle: SiteConfigBundle get() = _state.value.bundle
    val current: SiteConfig get() = _state.value.config

    private var hydrateJob: Job? = null

    init {
        if (hydrateAsync) {
            // 构造期不读盘：异步在 IO 上 hydrate 缓存，首帧先用内置配置
            hydrateJob = CoroutineScope(SupervisorJob() + hydrateDispatcher).launch {
                hydrateFromCache()
            }
        } else {
            hydrateFromCache()
        }
    }

    /** 测试用：等待异步 hydrate 完成（同步模式立即返回） */
    internal suspend fun awaitHydration() {
        hydrateJob?.join()
    }

    /**
     * 拉取远程配置。返回 [SiteConfigRefreshResult.Skipped] 表示 URL 非 HTTPS、
     * kill switch 关闭或仍在 TTL 内。
     */
    suspend fun refreshFromNetwork(
        url: String,
        force: Boolean = false
    ): SiteConfigRefreshResult {
        if (!url.startsWith("https://")) return SiteConfigRefreshResult.Skipped
        val snapshot = _state.value
        if (!snapshot.config.remoteEnabled) return SiteConfigRefreshResult.Skipped
        if (!force && !isRefreshDue(snapshot)) return SiteConfigRefreshResult.Skipped

        val response = runCatchingCancellable { fetcher(url, snapshot.etag) }.getOrElse { error ->
            return withContext(Dispatchers.IO) {
                fail("远程配置请求失败: ${error.message ?: "未知错误"}")
            }
        }
        return when {
            response.code == 304 -> {
                withContext(Dispatchers.IO) { markChecked() }
                SiteConfigRefreshResult.NotModified
            }

            response.code !in 200..399 -> withContext(Dispatchers.IO) {
                fail("远程配置 HTTP ${response.code}")
            }

            else -> withContext(Dispatchers.IO) {
                accept(response.body, response.etag)
            }.fold(
                onSuccess = { SiteConfigRefreshResult.Updated(it) },
                onFailure = { error ->
                    withContext(Dispatchers.IO) { markChecked() }
                    SiteConfigRefreshResult.Failed(error.message ?: "配置校验失败")
                }
            )
        }
    }

    /**
     * 接受一份已下载/已校验的配置并落盘：
     * - v2 Bundle：整体校验后按 Bundle version 防回滚更新；
     * - v1 单站 JSON：校验单站后按 `site.id` 局部合并进当前多站注册表（同样做单站版本防回滚）。
     */
    @Synchronized
    fun accept(rawJson: String, etag: String? = null): Result<SiteConfig> = runCatching {
        val currentState = _state.value
        val existingSingleSiteIds = readCache()?.singleSiteUpdatedIds.orEmpty()
        var singleSiteUpdatedIds = emptyList<String>()
        val newBundle = when (val payload = SiteConfigLoader.decodePayload(rawJson)) {
            is DecodedConfigPayload.Bundle -> {
                val errors = SiteConfigLoader.validateBundle(payload.bundle)
                require(errors.isEmpty()) { errors.joinToString("; ") }
                if (payload.bundle.version < currentState.bundle.version) {
                    error("配置版本低于当前版本: ${payload.bundle.version} < ${currentState.bundle.version}")
                }
                payload.bundle
            }

            is DecodedConfigPayload.SingleSite -> {
                val site = payload.site
                val errors = SiteConfigLoader.validate(site)
                require(errors.isEmpty()) { errors.joinToString("; ") }
                val existingSite = currentState.bundle.sites.firstOrNull { it.id == site.id }
                if (existingSite != null && site.version < existingSite.version) {
                    error("配置版本低于当前版本: ${site.version} < ${existingSite.version}")
                }
                val mergedSites = if (existingSite != null) {
                    currentState.bundle.sites.map { if (it.id == site.id) site else it }
                } else {
                    currentState.bundle.sites + site
                }
                singleSiteUpdatedIds = (existingSingleSiteIds + site.id).distinct()
                currentState.bundle.copy(
                    version = maxOf(currentState.bundle.version, site.version),
                    sites = mergedSites
                )
            }
        }

        val savedAt = System.currentTimeMillis()
        writeCache(
            CachedSiteConfigBundle(
                savedAt = savedAt,
                bundle = newBundle,
                etag = etag,
                lastCheckedAt = savedAt,
                singleSiteUpdatedIds = singleSiteUpdatedIds
            )
        )
        val newState = SiteConfigState(
            bundle = newBundle,
            source = SiteConfigSource.CACHE,
            cachedAt = savedAt,
            etag = etag,
            lastCheckedAt = savedAt
        )
        _state.value = newState
        newState.config
    }.onFailure { error ->
        _state.value = _state.value.copy(lastError = error.message)
    }

    /** 清空缓存并恢复内置配置 */
    @Synchronized
    fun clearCache() {
        runCatching { cacheFile.delete() }
        _state.value = SiteConfigState(
            bundle = bundledBundle,
            source = SiteConfigSource.BUNDLED
        )
    }

    private fun isRefreshDue(state: SiteConfigState): Boolean {
        val last = state.lastCheckedAt ?: 0L
        val hours = state.config.remoteRefreshHours.coerceAtLeast(1)
        return System.currentTimeMillis() - last >= hours * 3_600_000L
    }

    @Synchronized
    private fun markChecked() {
        val now = System.currentTimeMillis()
        readCache()?.let { cached ->
            // 回写缓存失败（磁盘满/目录被占）不能中断刷新流程，内存状态仍要记录检查时间
            runCatching { writeCache(cached.copy(lastCheckedAt = now)) }
        }
        _state.value = _state.value.copy(lastCheckedAt = now)
    }

    @Synchronized
    private fun fail(message: String): SiteConfigRefreshResult {
        markChecked()
        _state.value = _state.value.copy(lastError = message)
        return SiteConfigRefreshResult.Failed(message)
    }

    @Synchronized
    private fun hydrateFromCache() {
        if (!cacheFile.isFile) return
        val cached = runCatching {
            decodeCachedBundle(cacheFile.readText())
        }.getOrElse { error ->
            invalidate("缓存解析失败: ${error.message}")
            return
        }

        val errors = SiteConfigLoader.validateBundle(cached.bundle)
        if (errors.isNotEmpty()) {
            invalidate("缓存校验失败: ${errors.joinToString("; ")}")
            return
        }

        when {
            cached.bundle.version > bundledBundle.version -> {
                val mergedBundle = mergeWithBundledSites(cached.bundle)
                _state.value = SiteConfigState(
                    bundle = mergedBundle,
                    source = SiteConfigSource.CACHE,
                    cachedAt = cached.savedAt,
                    etag = cached.etag,
                    lastCheckedAt = cached.lastCheckedAt
                )
            }

            cached.bundle.version == bundledBundle.version -> {
                val appliedBundle = applySingleSiteUpdates(cached)
                if (appliedBundle != null) {
                    _state.value = SiteConfigState(
                        bundle = appliedBundle,
                        source = SiteConfigSource.CACHE,
                        cachedAt = cached.savedAt,
                        etag = cached.etag,
                        lastCheckedAt = cached.lastCheckedAt
                    )
                } else {
                    _state.value = SiteConfigState(
                        bundle = bundledBundle,
                        source = SiteConfigSource.BUNDLED,
                        cachedAt = cached.savedAt,
                        etag = cached.etag,
                        lastCheckedAt = cached.lastCheckedAt
                    )
                }
            }

            else -> {
                runCatching { cacheFile.delete() }
            }
        }
    }

    /** 等版本冷启动时仅应用通过 v1 单站更新覆盖过的站点，其余站点保持内置版本 */
    private fun applySingleSiteUpdates(cached: CachedSiteConfigBundle): SiteConfigBundle? {
        val updatedIds = cached.singleSiteUpdatedIds
        if (updatedIds.isEmpty()) return null
        val bundledById = bundledBundle.sites.associateBy { it.id }
        var sites = bundledBundle.sites
        var appliedAny = false
        for (id in updatedIds.distinct()) {
            val cachedSite = cached.bundle.sites.firstOrNull { it.id == id } ?: continue
            val bundledSite = bundledById[id]
            // 防回滚：内置同 id 站点版本更高时，不允许旧缓存覆盖新内置站点
            if (bundledSite != null && cachedSite.version < bundledSite.version) continue
            sites = if (bundledSite != null) {
                sites.map { if (it.id == id) cachedSite else it }
            } else {
                sites + cachedSite
            }
            appliedAny = true
        }
        return if (appliedAny) bundledBundle.copy(sites = sites) else null
    }

    private fun mergeWithBundledSites(cached: SiteConfigBundle): SiteConfigBundle {
        val cachedIds = cached.sites.mapTo(HashSet()) { it.id }
        val missingBundled = bundledBundle.sites.filter { it.id !in cachedIds }
        val bundledById = bundledBundle.sites.associateBy { it.id }
        val sites = cached.sites.map { cachedSite ->
            val bundledSite = bundledById[cachedSite.id]
            if (bundledSite != null && bundledSite.version > cachedSite.version) {
                bundledSite
            } else {
                cachedSite
            }
        } + missingBundled
        return cached.copy(sites = sites)
    }

    private fun decodeCachedBundle(raw: String): CachedSiteConfigBundle {
        val obj = SiteConfigLoader.siteConfigJson.parseToJsonElement(raw).jsonObject
        return if ("bundle" in obj) {
            SiteConfigLoader.siteConfigJson.decodeFromString(CachedSiteConfigBundle.serializer(), raw)
        } else {
            val legacy = SiteConfigLoader.siteConfigJson.decodeFromString(
                LegacyCachedSiteConfig.serializer(),
                raw
            )
            CachedSiteConfigBundle(
                savedAt = legacy.savedAt,
                bundle = SiteConfigBundle(
                    schemaVersion = legacy.config.schemaVersion,
                    version = legacy.config.version,
                    sites = listOf(legacy.config)
                ),
                etag = legacy.etag,
                lastCheckedAt = legacy.lastCheckedAt
            )
        }
    }

    private fun invalidate(reason: String) {
        runCatching { cacheFile.delete() }
        _state.value = SiteConfigState(
            bundle = bundledBundle,
            source = SiteConfigSource.BUNDLED,
            lastError = reason
        )
    }

    private fun readCache(): CachedSiteConfigBundle? = runCatching {
        if (!cacheFile.isFile) return null
        decodeCachedBundle(cacheFile.readText())
    }.getOrNull()

    private fun writeCache(cached: CachedSiteConfigBundle) {
        val parent = cacheFile.absoluteFile.parentFile ?: return
        parent.mkdirs()
        val tmp = File(parent, "${cacheFile.name}.tmp")
        tmp.writeText(
            SiteConfigLoader.siteConfigJson.encodeToString(CachedSiteConfigBundle.serializer(), cached)
        )
        if (!tmp.renameTo(cacheFile)) {
            cacheFile.writeText(tmp.readText())
            tmp.delete()
        }
    }
}

private suspend fun fetchRemoteConfig(
    url: String,
    etag: String?
): SiteConfigHttpResult = withContext(Dispatchers.IO) {
    val headers = if (etag.isNullOrBlank()) {
        emptyMap()
    } else {
        mapOf("If-None-Match" to etag)
    }
    val response = HttpClient.execute(url, headers = headers, timeoutMs = 8_000)
    val responseEtag = response.headers.entries
        .firstOrNull { it.key.equals("ETag", ignoreCase = true) }
        ?.value
    SiteConfigHttpResult(
        code = response.code,
        body = response.body,
        etag = responseEtag
    )
}
