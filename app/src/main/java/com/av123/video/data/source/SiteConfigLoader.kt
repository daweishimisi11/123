package com.av123.video.data.source

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** P2 对外统一叫 SiteConfig；实现暂时复用现有 JsoupSiteConfig 字段，避免行为变化 */
typealias SiteConfig = JsoupSiteConfig

internal sealed interface DecodedConfigPayload {
    data class Bundle(val bundle: SiteConfigBundle) : DecodedConfigPayload
    data class SingleSite(val site: SiteConfig) : DecodedConfigPayload
}

/**
 * 站点配置加载器。
 *
 * 支持 `schemaVersion = 2` 多站点 Bundle（含 `123av` 与 `ltxjav`），
 * 同时向下兼容旧版单站 v1 JSON。任何异常都回退到代码默认值，保证首屏可用。
 */
object SiteConfigLoader {

    const val BUNDLED_ASSET = "site-config.json"

    /** 当前 App 能理解的配置结构版本；远程/缓存更高版本必须回退 */
    const val CURRENT_SCHEMA_VERSION = 2

    private const val TAG = "SiteConfig"

    internal val siteConfigJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** assets 缺失/损坏时的单站兜底 */
    private val fallback123av: SiteConfig = SiteConfig(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        id = "123av",
        version = 3,
        displayName = "123av",
        shortBadge = "123",
        parserKind = "jsoup",
        sendSiteReferer = true,
        baseUrl = "https://123av.com/",
        localePath = "/cn",
        categoryPaths = mapOf(
            "新发布" to "/new",
            "最近添加" to "/recent"
        ),
        searchQueryParam = "keyword"
    )

    private val fallbackLtxJav: SiteConfig = SiteConfig(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        id = "ltxjav",
        version = 2,
        displayName = "LtxJav",
        shortBadge = "LTX",
        parserKind = "ltxjav",
        sendSiteReferer = true,
        baseUrl = "https://ltxjav.com/",
        localePath = "",
        embedHosts = emptyList(),
        mediaHosts = listOf("media*.ltxjav.com"),
        allowDynamicMediaHosts = true,
        cardSelector = "a.vid-card",
        searchPath = "/search",
        searchQueryParam = "q",
        videoPathSegment = "video",
        detailTitleSelector = "div.deck-main h1"
    )

    val fallbackGuru: SiteConfig = SiteConfig(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        id = GURU_SITE_ID,
        version = 1,
        displayName = "Guru",
        shortBadge = "Guru",
        parserKind = GURU_SITE_ID,
        enabled = false,
        capabilities = SiteCapabilities.GURU,
        sendSiteReferer = true,
        baseUrl = "https://www.guru.porn/",
        localePath = "",
        timeoutMs = 25_000,
        embedHosts = emptyList(),
        mediaHosts = listOf(
            "img.guru.porn",
            "cast.guru.porn",
            "*.fpvcdn.com",
            "fpvcdn.com",
            "*.ahcdn.com"
        ),
        allowDynamicMediaHosts = false,
        cardSelector = ".thumbs.list-videos > .item",
        searchPath = "/search",
        searchQueryParam = "q",
        videoPathSegment = "video",
        detailTitleSelector = "h1"
    )

    val fallbackBundle: SiteConfigBundle = SiteConfigBundle(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        version = 4,
        sites = listOf(fallback123av, fallbackLtxJav, fallbackGuru)
    )

    fun loadBundledBundle(context: Context): SiteConfigBundle {
        val raw = runCatching {
            context.assets.open(BUNDLED_ASSET).bufferedReader().use { it.readText() }
        }.getOrNull()
        if (raw.isNullOrBlank()) {
            Log.w(TAG, "内置站点配置缺失，使用代码兜底配置")
            return fallbackBundle
        }
        val decoded = runCatching { decodeBundle(raw) }.getOrElse {
            Log.e(TAG, "内置站点配置解析失败，使用代码兜底配置", it)
            return fallbackBundle
        }
        val errors = validateBundle(decoded)
        if (errors.isNotEmpty()) {
            Log.e(TAG, "内置站点配置校验失败，使用代码兜底配置: $errors")
            return fallbackBundle
        }
        return decoded
    }

    fun loadBundled(context: Context): SiteConfig =
        loadBundledBundle(context).sites.firstOrNull() ?: fallback123av

    internal fun decodePayload(raw: String): DecodedConfigPayload {
        val obj = siteConfigJson.parseToJsonElement(raw).jsonObject
        return if ("sites" in obj) {
            DecodedConfigPayload.Bundle(
                siteConfigJson.decodeFromString(SiteConfigBundle.serializer(), raw)
            )
        } else {
            DecodedConfigPayload.SingleSite(
                siteConfigJson.decodeFromString(JsoupSiteConfig.serializer(), raw)
            )
        }
    }

    internal fun decodeBundle(raw: String): SiteConfigBundle = when (val payload = decodePayload(raw)) {
        is DecodedConfigPayload.Bundle -> payload.bundle
        is DecodedConfigPayload.SingleSite -> SiteConfigBundle(
            schemaVersion = payload.site.schemaVersion,
            version = payload.site.version,
            sites = listOf(payload.site)
        )
    }

    internal fun decode(raw: String): SiteConfig = when (val payload = decodePayload(raw)) {
        is DecodedConfigPayload.SingleSite -> payload.site
        is DecodedConfigPayload.Bundle -> payload.bundle.sites.firstOrNull()
            ?: error("站点配置 Bundle 中 sites 为空")
    }

    /** 校验多站 Bundle 契约 */
    internal fun validateBundle(bundle: SiteConfigBundle): List<String> = buildList {
        if (bundle.schemaVersion <= 0) add("schemaVersion 必须大于 0")
        if (bundle.schemaVersion > CURRENT_SCHEMA_VERSION) {
            add("schemaVersion 高于当前支持版本: ${bundle.schemaVersion} > $CURRENT_SCHEMA_VERSION")
        }
        if (bundle.version <= 0) add("version 必须大于 0")
        if (bundle.sites.isEmpty()) {
            add("sites 不能为空")
            return@buildList
        }
        val seenIds = HashSet<String>()
        bundle.sites.forEach { site ->
            if (!seenIds.add(site.id)) {
                add("存在重复站点 id: ${site.id}")
            }
            validate(site).forEach { err ->
                add("[${site.id.ifBlank { "unknown" }}] $err")
            }
        }
    }

    /** 配置契约校验：错误信息返回给诊断/测试，不在这里抛异常 */
    internal fun validate(config: SiteConfig): List<String> = buildList {
        if (config.schemaVersion <= 0) add("schemaVersion 必须大于 0")
        if (config.schemaVersion > CURRENT_SCHEMA_VERSION) {
            add("schemaVersion 高于当前支持版本: ${config.schemaVersion} > $CURRENT_SCHEMA_VERSION")
        }
        if (config.id.isBlank()) add("id 不能为空")
        if (config.version <= 0) add("version 必须大于 0")
        if (config.remoteRefreshHours <= 0) add("remoteRefreshHours 必须大于 0")
        if (config.cardSelector.isBlank()) add("cardSelector 不能为空")
        if (config.detailTitleSelector.isBlank()) add("detailTitleSelector 不能为空")
        if (config.localePath.isNotEmpty() && !config.localePath.startsWith("/")) {
            add("localePath 必须以 / 开头")
        }

        val base = runCatching { java.net.URI(config.baseUrl) }.getOrNull()
        if (base == null || base.scheme != "https" || base.host.isNullOrBlank()) {
            add("baseUrl 必须是合法 HTTPS 地址")
        }
        if (config.hotPath.isNotBlank() && !config.hotPath.startsWith("/")) {
            add("hotPath 必须以 / 开头")
        }
        config.categoryPaths.forEach { (name, path) ->
            if (name.isBlank() || !path.startsWith("/")) {
                add("categoryPaths 非法: $name=$path")
            }
        }
        config.capabilities?.let { caps ->
            if (caps.workspaceId.isBlank()) add("capabilities.workspaceId 不能为空")
            if (caps.coverAspectRatio <= 0f || !caps.coverAspectRatio.isFinite()) {
                add("capabilities.coverAspectRatio 必须为正有限数")
            }
            if (caps.validationTimeoutMs <= 0L) {
                add("capabilities.validationTimeoutMs 必须大于 0")
            }
        }
    }
}
