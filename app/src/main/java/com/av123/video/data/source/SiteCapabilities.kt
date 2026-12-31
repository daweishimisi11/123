package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import kotlinx.serialization.Serializable
import java.util.Locale

/** Guru 站点标识（首期预留，独立于 `123 ↔ LTX` 跨站聚类） */
const val GURU_SITE_ID = "guru"

/** 默认空间标识（承载 `123av` 与 `ltxjav`，沿用 `videohub.db`） */
const val DEFAULT_WORKSPACE_ID = "default"

/** Guru 独立空间标识（使用独立数据库 `space_guru.db`） */
const val GURU_WORKSPACE_ID = "guru"

/** 支持 `123 ↔ LTX` 跨站封面/创作者/版本互通的默认站点集合 */
val DEFAULT_CLUSTER_SITE_IDS: Set<String> = setOf(DEFAULT_SITE_ID, LTXJAV_SITE_ID)

/** 标准影片封面纵横比（3:2，供 123 / LTX 使用） */
const val DEFAULT_COVER_ASPECT_RATIO = 3f / 2f

/** Guru 影片封面纵横比（实测 744×420，标准 16:9） */
const val GURU_COVER_ASPECT_RATIO = 16f / 9f

/** 判断站点是否属于 `123 ↔ LTX` 跨站聚类；空白/null 兼容旧默认 `123av` */
fun isDefaultClusterSite(siteId: String?): Boolean {
    val clean = siteId?.trim().orEmpty().ifBlank { DEFAULT_SITE_ID }
    return clean in DEFAULT_CLUSTER_SITE_IDS
}

/**
 * 返回 `123 ↔ LTX` 聚类内的对端站点 ID；
 * 对于 `guru` 或任何未知站点统一返回 `null`，避免误入 `123 ↔ LTX` 跨站逻辑。
 */
fun defaultClusterPeerSiteId(siteId: String?): String? =
    when (siteId?.trim().orEmpty().ifBlank { DEFAULT_SITE_ID }) {
        DEFAULT_SITE_ID -> LTXJAV_SITE_ID
        LTXJAV_SITE_ID -> DEFAULT_SITE_ID
        else -> null
    }

/** 流媒体播放协议类型 */
@Serializable
enum class StreamProtocol {
    HLS,
    PROGRESSIVE_MP4
}

/** TPDB 创作者检索策略画像 */
@Serializable
enum class TpdbProfile {
    JAV,
    WESTERN
}

/**
 * 站点能力声明：
 * 集中描述某站点所属空间、播放协议、封面比例、跨站互通、离线下载与时效参数行为，
 * 避免业务层通过 `!= LTXJAV_SITE_ID` 或 `else` 隐式把新站点误判为 `123av`。
 */
@Serializable
data class SiteCapabilities(
    val workspaceId: String = DEFAULT_WORKSPACE_ID,
    val streamProtocol: StreamProtocol = StreamProtocol.HLS,
    val coverAspectRatio: Float = DEFAULT_COVER_ASPECT_RATIO,
    val supportsCrossSite: Boolean = true,
    val supportsOfflineDownload: Boolean = true,
    val tpdbProfile: TpdbProfile = TpdbProfile.JAV,
    val validationTimeoutMs: Long = DEFAULT_VALIDATION_TIMEOUT_MS,
    val ephemeralQueryParams: Set<String> = emptySet(),
    val cachePlaybackSource: Boolean = true,
    val supportsSearchSuggestions: Boolean = false,
    val supportsMultilingualTitle: Boolean = false,
    val displayQualityMap: Map<String, String> = emptyMap()
) {
    /** 将站点原始清晰度标签映射为 UI 展示标签（如 Guru 的 `2160p -> 1080p`） */
    fun mapDisplayQuality(label: String): String {
        val trimmed = label.trim()
        if (trimmed.isEmpty() || displayQualityMap.isEmpty()) return trimmed
        displayQualityMap[trimmed]?.let { return it }
        val lower = trimmed.lowercase(Locale.ROOT)
        return displayQualityMap.entries
            .firstOrNull { it.key.lowercase(Locale.ROOT) == lower }
            ?.value
            ?: trimmed
    }

    companion object {
        const val DEFAULT_VALIDATION_TIMEOUT_MS = 8_000L
        const val GURU_VALIDATION_TIMEOUT_MS = 25_000L

        /** `123av` / `ltxjav` 默认能力 */
        val DEFAULT_JAV = SiteCapabilities(
            workspaceId = DEFAULT_WORKSPACE_ID,
            streamProtocol = StreamProtocol.HLS,
            coverAspectRatio = DEFAULT_COVER_ASPECT_RATIO,
            supportsCrossSite = true,
            supportsOfflineDownload = true,
            tpdbProfile = TpdbProfile.JAV,
            validationTimeoutMs = DEFAULT_VALIDATION_TIMEOUT_MS,
            ephemeralQueryParams = emptySet(),
            cachePlaybackSource = true,
            supportsMultilingualTitle = true,
            displayQualityMap = emptyMap()
        )

        /** `guru` 独立空间默认能力 */
        val GURU = SiteCapabilities(
            workspaceId = GURU_WORKSPACE_ID,
            streamProtocol = StreamProtocol.PROGRESSIVE_MP4,
            coverAspectRatio = GURU_COVER_ASPECT_RATIO,
            supportsCrossSite = false,
            supportsOfflineDownload = true,
            tpdbProfile = TpdbProfile.WESTERN,
            validationTimeoutMs = GURU_VALIDATION_TIMEOUT_MS,
            ephemeralQueryParams = setOf("v-acctoken"),
            cachePlaybackSource = false,
            supportsSearchSuggestions = true,
            supportsMultilingualTitle = false,
            displayQualityMap = mapOf("2160p" to "1080p")
        )

        /**
         * 根据站点 ID 与解析器类型派生默认能力；
         * 未识别的新站点默认采取安全隔离策略（不参与 `123 ↔ LTX` 跨站、不启用离线与直链持久化）。
         */
        fun defaultFor(siteId: String, parserKind: String = ""): SiteCapabilities {
            val cleanId = siteId.trim().lowercase(Locale.ROOT)
            val cleanParser = parserKind.trim().lowercase(Locale.ROOT)
            return when {
                cleanId in DEFAULT_CLUSTER_SITE_IDS -> DEFAULT_JAV
                cleanId == GURU_SITE_ID || cleanParser == GURU_SITE_ID -> GURU
                else -> SiteCapabilities(
                    workspaceId = cleanId.ifBlank { DEFAULT_WORKSPACE_ID },
                    streamProtocol = StreamProtocol.HLS,
                    coverAspectRatio = DEFAULT_COVER_ASPECT_RATIO,
                    supportsCrossSite = false,
                    supportsOfflineDownload = false,
                    tpdbProfile = TpdbProfile.JAV,
                    validationTimeoutMs = DEFAULT_VALIDATION_TIMEOUT_MS,
                    ephemeralQueryParams = emptySet(),
                    cachePlaybackSource = false,
                    supportsMultilingualTitle = false,
                    displayQualityMap = emptyMap()
                )
            }
        }
    }
}

/** 解析站点生效的能力配置：优先显式声明，缺省时按站点 ID / parserKind 派生 */
fun JsoupSiteConfig.effectiveCapabilities(): SiteCapabilities =
    capabilities ?: SiteCapabilities.defaultFor(id, parserKind)
