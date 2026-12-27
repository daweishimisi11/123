package com.av123.video.data.playback

import android.content.Context
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.DEFAULT_COVER_ASPECT_RATIO
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteCapabilities
import kotlin.math.roundToInt

/**
 * 123av 封面动态分辨率策略与标准纵横比常量：
 * - 123av `/img2/s{width}/...` 路径支持任意整数宽度缩放，最大 800；
 * - 列表与卡片在启动时按竖屏双列网格单卡像素宽计算一次，确保双列网格 1:1 点对点清晰且全列表共用同一 URL；
 * - 详情页与高清晰度预热统一重写为 `s800`。
 */
object CoverUrlPolicy {

    /** 标准影片封面纵横比（约 800×538 / 400×269 ≈ 1.487，统一取 3:2） */
    const val STANDARD_COVER_ASPECT_RATIO = DEFAULT_COVER_ASPECT_RATIO

    /** 按站点返回默认封面纵横比（123/LTX 为 3:2，Guru 为 16:9） */
    fun aspectRatioForSite(siteId: String?): Float {
        val clean = siteId?.trim().orEmpty().ifBlank { DEFAULT_SITE_ID }
        return SiteCapabilities.defaultFor(clean).coverAspectRatio
    }

    /** 123av CDN 支持的最大封面宽度（px） */
    const val MAX_COVER_WIDTH_PX = 800

    /** 非应用上下文（如纯 JVM 单测）默认双列卡片像素宽 */
    const val DEFAULT_CARD_COVER_WIDTH_PX = 480

    /** 双列卡片像素宽下限保护，避免极低分辨率设备过于模糊 */
    const val MIN_CARD_COVER_WIDTH_PX = 200

    private val RESIZABLE_COVER_PATH_REGEX = Regex("""(/img2/s)(\d+)(/)""", RegexOption.IGNORE_CASE)

    @Volatile
    var cardWidthPx: Int = DEFAULT_CARD_COVER_WIDTH_PX
        private set

    @Volatile
    private var initialized = false

    /**
     * 按应用当前设备的竖屏尺寸一次性计算双列网格单卡的物理像素宽度。
     * 仅以竖屏宽 `min(widthPixels, heightPixels)` 计算，避免横竖屏切换导致分辨率来回变化而重复缓存。
     */
    fun initFromContext(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val dm = context.applicationContext.resources.displayMetrics
            cardWidthPx = computeCardCoverWidthPx(
                widthPx = dm.widthPixels,
                heightPx = dm.heightPixels,
                density = dm.density
            )
            initialized = true
        }
    }

    internal fun setCardWidthPxForTesting(widthPx: Int) {
        cardWidthPx = widthPx.coerceIn(MIN_CARD_COVER_WIDTH_PX, MAX_COVER_WIDTH_PX)
    }

    /**
     * 计算双列网格单卡物理像素宽：
     * `(竖屏总像素宽 - 外边距 32dp - 列间距 10dp) / 2`，精确整数步长，上限 800。
     */
    fun computeCardCoverWidthPx(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        outerHorizontalPaddingDp: Float = 32f,
        columnSpacingDp: Float = 10f
    ): Int {
        val portraitWidthPx = minOf(widthPx, heightPx).coerceAtLeast(1)
        val gridChromePx = (outerHorizontalPaddingDp + columnSpacingDp) * density.coerceAtLeast(1f)
        val raw = ((portraitWidthPx - gridChromePx) / 2f).roundToInt()
        return raw.coerceIn(MIN_CARD_COVER_WIDTH_PX, MAX_COVER_WIDTH_PX)
    }

    /** 去掉 query 与 fragment，用于稳定比较 123 封面与生成缓存 key */
    fun stripQueryAndFragment(url: String): String =
        url.trim().substringBefore('#').substringBefore('?')

    /** 仅在可缩放 123 封面时剥离 query/fragment，其余 URL 原样返回 */
    fun normalize123CoverUrl(url: String): String {
        val trimmed = url.trim()
        return if (isResizableCoverUrl(trimmed)) stripQueryAndFragment(trimmed) else trimmed
    }

    /** 判断 URL 是否为支持 `/img2/s{width}/` 动态调整尺寸的 123av 封面地址 */
    fun isResizableCoverUrl(url: String): Boolean {
        val clean = stripQueryAndFragment(url)
        if (!isHttpUrl(clean)) return false
        return RESIZABLE_COVER_PATH_REGEX.containsMatchIn(clean)
    }

    /** 提取 `/img2/s{width}/` 中的整数宽度；非动态尺寸 URL 返回 null */
    fun extractCoverWidthPx(url: String): Int? {
        val clean = stripQueryAndFragment(url)
        if (!isHttpUrl(clean)) return null
        return RESIZABLE_COVER_PATH_REGEX.find(clean)?.groupValues?.getOrNull(2)?.toIntOrNull()
    }

    /** 将动态尺寸封面 URL 重写为指定宽度（丢弃 query/fragment）；非动态尺寸 URL 原样返回 */
    fun rewriteCoverWidth(url: String, targetWidthPx: Int): String {
        val trimmed = url.trim()
        val clean = stripQueryAndFragment(trimmed)
        if (!isHttpUrl(clean)) return trimmed
        val clamped = targetWidthPx.coerceIn(MIN_CARD_COVER_WIDTH_PX, MAX_COVER_WIDTH_PX)
        val match = RESIZABLE_COVER_PATH_REGEX.find(clean) ?: return trimmed
        return clean.replaceRange(match.range, "/img2/s$clamped/")
    }

    /** 转换为卡片/列表统一分辨率封面 URL */
    fun toCardResolutionUrl(url: String, targetWidthPx: Int = cardWidthPx): String =
        rewriteCoverWidth(url, targetWidthPx)

    /** 转换为详情页最高清 `s800` 封面 URL */
    fun toHighResolutionUrl(url: String): String =
        rewriteCoverWidth(url, MAX_COVER_WIDTH_PX)

    /** 剥离 query/fragment 与 `/img2/s{width}/` 具体数字后的规范标识，用于判断两个 URL 是否指向同一张封面 */
    fun canonicalCoverKey(url: String): String {
        val clean = stripQueryAndFragment(url)
        if (clean.isBlank()) return ""
        val match = RESIZABLE_COVER_PATH_REGEX.find(clean) ?: return clean
        return clean.replaceRange(match.range, "/img2/s*/")
    }

    fun sameResizableCoverOrEqual(urlA: String, urlB: String): Boolean {
        if (urlA.isBlank() || urlB.isBlank()) return false
        if (urlA == urlB) return true
        return canonicalCoverKey(urlA) == canonicalCoverKey(urlB)
    }

    /** 同一张可缩放封面时保留宽度更大者，否则返回 [incomingUrl]（空串不覆盖） */
    fun selectHigherResolutionUrl(existingUrl: String, incomingUrl: String): String {
        val existing = existingUrl.trim()
        val incoming = incomingUrl.trim()
        if (incoming.isBlank()) return existing
        if (existing.isBlank()) return incoming
        if (sameResizableCoverOrEqual(existing, incoming)) {
            val existingW = extractCoverWidthPx(existing) ?: 0
            val incomingW = extractCoverWidthPx(incoming) ?: 0
            return if (existingW >= incomingW) existing else incoming
        }
        return incoming
    }

    /** 封面优先级（手动固定 4 > 123av 跨站 3 > 123av 同源 2 > 其他站点 1），同级且同图时保留更大分辨率 */
    fun coverTier(video: Video): Int {
        if (video.coverUrl.isBlank()) return 0
        if (video.isManualCover) return 4
        val site = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        return when {
            video.isCoverResolvedFromPeer -> 3
            site == DEFAULT_SITE_ID -> 2
            else -> 1
        }
    }

    /**
     * 在 [target] 与 [candidate] 两份同影片快照间择优保留封面：
     * - 有 123av 封面优先保留 123av（LTX 仅存放在 [Video.fallbackCoverUrl]）；
     * - 同优先级同图时保留更大分辨率（如 `s800 > s480`）；
     * - 返回基于 [target] 的合并结果（保留 [target] 的其余字段）。
     */
    fun mergePreferBetterCover(target: Video, candidate: Video?): Video {
        if (candidate == null) return target
        val targetTier = coverTier(target)
        val candidateTier = coverTier(candidate)
        val chosenCover: String
        val chosenPeerFlag: Boolean
        val chosenManual: Boolean
        val secondaryCover: String

        when {
            candidateTier > targetTier -> {
                chosenCover = candidate.coverUrl
                chosenManual = candidateTier == 4
                chosenPeerFlag = if (chosenManual) false else candidate.isCoverResolvedFromPeer
                secondaryCover = if (targetTier == 1) target.coverUrl else ""
            }
            targetTier > candidateTier -> {
                chosenCover = target.coverUrl
                chosenManual = targetTier == 4
                chosenPeerFlag = if (chosenManual) false else target.isCoverResolvedFromPeer
                secondaryCover = if (candidateTier == 1) candidate.coverUrl else ""
            }
            targetTier == 0 -> return target
            targetTier == 4 -> {
                chosenCover = target.coverUrl
                chosenManual = true
                chosenPeerFlag = false
                secondaryCover = ""
            }
            else -> {
                chosenCover = if (sameResizableCoverOrEqual(target.coverUrl, candidate.coverUrl)) {
                    selectHigherResolutionUrl(target.coverUrl, candidate.coverUrl)
                } else {
                    target.coverUrl
                }
                chosenManual = false
                chosenPeerFlag = target.isCoverResolvedFromPeer || candidate.isCoverResolvedFromPeer
                secondaryCover = ""
            }
        }

        val mergedFallback = target.fallbackCoverUrl
            .ifBlank { candidate.fallbackCoverUrl }
            .ifBlank { secondaryCover }
            .takeIf { it.isNotBlank() && !sameResizableCoverOrEqual(it, chosenCover) }
            .orEmpty()

        if (chosenCover == target.coverUrl &&
            mergedFallback == target.fallbackCoverUrl &&
            chosenPeerFlag == target.isCoverResolvedFromPeer &&
            chosenManual == target.isManualCover
        ) {
            return target
        }
        return target.copy(
            coverUrl = chosenCover,
            fallbackCoverUrl = mergedFallback,
            isCoverResolvedFromPeer = chosenPeerFlag,
            isManualCover = chosenManual
        )
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}
