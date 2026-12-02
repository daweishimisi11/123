package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import java.util.concurrent.ConcurrentHashMap

/**
 * 多站点注册中心：
 * - 从 [SiteConfigStore] 读取当前生效的站点配置包（`123av` + `ltxjav` 等）
 * - 按 `siteId` 与 `parserKind` 提供动态切换/热更新的 [VideoSite] 实例
 * - 为 [com.av123.video.data.net.HttpClient] 与播放器提供按域名路由的请求头规则
 */
class SiteRegistry(
    private val bundleProvider: () -> SiteConfigBundle,
    private val customSiteFactory: ((JsoupSiteConfig) -> VideoSite)? = null
) {
    constructor(store: SiteConfigStore) : this(bundleProvider = { store.currentBundle })

    private data class CachedSite(
        val config: JsoupSiteConfig,
        val site: VideoSite
    )

    private val cachedSites = ConcurrentHashMap<String, CachedSite>()

    fun currentBundle(): SiteConfigBundle = bundleProvider()

    fun allConfigs(): List<JsoupSiteConfig> {
        val sites = currentBundle().sites
        return sites.ifEmpty { SiteConfigLoader.fallbackBundle.sites }
    }

    fun hasSite(siteId: String): Boolean =
        allConfigs().any { it.id == siteId }

    fun normalizeSiteId(siteId: String?): String {
        val trimmed = siteId?.trim().orEmpty()
        if (trimmed.isBlank()) return DEFAULT_SITE_ID
        return if (hasSite(trimmed)) trimmed else DEFAULT_SITE_ID
    }

    fun siteConfig(siteId: String?): JsoupSiteConfig {
        val targetId = normalizeSiteId(siteId)
        val configs = allConfigs()
        return configs.firstOrNull { it.id == targetId }
            ?: configs.firstOrNull { it.id == DEFAULT_SITE_ID }
            ?: configs.first()
    }

    fun siteFor(siteId: String?): VideoSite {
        val config = siteConfig(siteId)
        val existing = cachedSites[config.id]
        if (existing != null && existing.config == config) {
            return existing.site
        }
        val created = createVideoSite(config)
        cachedSites[config.id] = CachedSite(config = config, site = created)
        return created
    }

    internal fun allowlistFor(siteId: String?): HostAllowlist =
        HostAllowlist.fromConfig(siteConfig(siteId))

    fun displayName(siteId: String?): String {
        val cfg = siteConfig(siteId)
        return cfg.displayName.ifBlank { cfg.id }
    }

    fun shortBadge(siteId: String?): String {
        val cfg = siteConfig(siteId)
        return cfg.shortBadge.ifBlank { cfg.displayName.ifBlank { cfg.id } }
    }

    /**
     * 按请求 URL 域名决定是否注入站点 `Referer` / `Origin`：
     * - 仅当命中站点配置且 `sendSiteReferer == true`（如 `123av`）时注入该站 `Referer`/`Origin`
     * - 对 `ltxjav.com` / `media*.ltxjav.com`（`sendSiteReferer == false`）与第三方图床/公网接口返回空 Map
     */
    fun routeHeadersForUrl(url: String): Map<String, String> {
        val host = SiteUrls.host(url) ?: return emptyMap()
        val matched = allConfigs().firstOrNull { cfg ->
            val baseHost = SiteUrls.host(cfg.baseUrl)
            (baseHost != null && host.equals(baseHost, ignoreCase = true)) ||
                HostAllowlist.matchesHostPatterns(cfg.embedHosts, host) ||
                HostAllowlist.matchesHostPatterns(cfg.mediaHosts, host)
        } ?: return emptyMap()
        if (!matched.sendSiteReferer) return emptyMap()
        val origin = matched.baseUrl.trimEnd('/')
        if (origin.isBlank()) return emptyMap()
        return mapOf(
            "Referer" to "$origin/",
            "Origin" to origin
        )
    }

    private fun createVideoSite(config: JsoupSiteConfig): VideoSite {
        customSiteFactory?.let { return it(config) }
        return when (config.parserKind.lowercase()) {
            LTXJAV_SITE_ID -> LtxJavVideoDataSource(configProvider = { siteConfig(config.id) })
            else -> JsoupSiteAdapter(JsoupVideoDataSource(config), config)
        }
    }
}
