package com.av123.video.data.playback

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import com.av123.video.data.source.isLtxTokenPlaylistUrl
import java.net.URI
import java.util.Locale

/** 剧集分片覆盖统计结果 */
data class EpisodeCoverageInfo(
    val totalSegments: Int = 0,
    val cachedSegments: Int = 0,
    val totalDurationMs: Long = 0L,
    val slots: List<SegmentCacheState> = emptyList(),
    val isPinned: Boolean = false,
    val segmentDurationsMs: List<Long> = emptyList(),
    val cachedBytes: Long = 0L
) {
    val coveragePercent: Int
        get() = if (totalSegments <= 0) 0 else (cachedSegments * 100 / totalSegments).coerceIn(0, 100)

    val isFullyCached: Boolean
        get() = totalSegments > 0 && cachedSegments >= totalSegments

    val isFullyOffline: Boolean
        get() = isFullyCached && (isPinned || slots.all { it == SegmentCacheState.OFFLINE_PINNED })
}

@UnstableApi
data class ResolvedHlsManifest(
    val snapshot: MediaManifestSnapshot,
    val mediaPlaylistUri: Uri,
    val mediaPlaylist: HlsMediaPlaylist
)

private val EPHEMERAL_AUTH_QUERY_PARAMS = setOf(
    "token", "access_token", "auth_token", "auth", "auth_key",
    "sign", "sig", "signature", "expires", "expire", "expired", "exp",
    "timestamp", "wssecret", "wstime", "hmac", "verify", "md5", "sha256",
    "cdn_token", "play_token", "st", "hdnts", "policy", "key-pair-id"
)

private val EPHEMERAL_AUTH_QUERY_PREFIXES = listOf(
    "x-amz-", "x-oss-", "x-cos-", "x-obs-", "x-bce-",
    "q-sign-", "q-ak", "q-key-time", "q-header-list", "q-url-param-list", "q-signature"
)

private fun isEphemeralAuthQueryParam(
    nameLowercase: String,
    extraEphemeralParamsLowercase: Set<String> = emptySet()
): Boolean =
    nameLowercase in EPHEMERAL_AUTH_QUERY_PARAMS ||
        nameLowercase in extraEphemeralParamsLowercase ||
        EPHEMERAL_AUTH_QUERY_PREFIXES.any { prefix -> nameLowercase.startsWith(prefix) }

/** 判断是否为本地文件播放地址（兼容标准 `file:///` 与 Java `File.toURI()` 的单斜杠 `file:/`） */
internal fun isLocalFilePlaybackUrl(url: String): Boolean {
    val normalized = url.trimStart()
    return normalized.startsWith("file://", ignoreCase = true) ||
        normalized.startsWith("file:/", ignoreCase = true)
}

/** 判断 URI 是否为播放列表（`.m3u8` 或 LTX 新版 `/p/{token}`），避免分片失败误回退 m3u8 文本 */
internal fun isPlaylistFallbackUri(uri: String): Boolean {
    if (uri.isBlank()) return false
    val path = uri.substringBefore('#').substringBefore('?')
    return path.endsWith(".m3u8", ignoreCase = true) ||
        isLtxTokenPlaylistUrl(uri)
}

internal fun resolveOfflineManifestFallback(
    uri: String,
    store: MediaCacheIndexStore,
    videoMeta: MediaCacheVideoMeta?
): MediaManifestSnapshot? {
    store.findOfflineManifestByPlaylistUri(uri)?.let { return it }
    if (videoMeta == null || !isPlaylistFallbackUri(uri)) return null
    return store.getManifest(videoMeta.videoId, videoMeta.episodeIndex)
        ?.takeIf { it.mediaPlaylistRaw.isNotBlank() }
}

/**
 * LTX 分片地址路径：
 * - `/{前缀}/{token}/segment_000.ts`（前缀与 token 每次拉清单都会轮换，如 `/s/`、`/i/`）
 * - `/videos/{slug}/segment_000.ts`（另一路 CDN 分片路径）
 * 结合 `videoScope`（`videoId#episodeIndex`）统一归一化为 `/ltx-seg/{fileName}`，防止两路路径切换时缓存键分裂。
 */
private val LTX_SEGMENT_TOKEN_PATH_REGEX = Regex("""^/[A-Za-z0-9_-]{1,8}/[A-Za-z0-9_-]{16,}/([^/]+)$""")
private val LTX_SEGMENT_VIDEOS_PATH_REGEX = Regex("""^/videos/[^/]+/([^/]+)$""")

/** LTX 分片时效签名参数值：`?v=<timestamp>-<signature>`（如 `1798007950-hxU-3z56pwN-...`） */
private val LTX_EPHEMERAL_V_PARAM_REGEX = Regex("""^\d{9,}-[A-Za-z0-9_-]{16,}$""")

private fun isLtxHost(host: String?): Boolean {
    if (host.isNullOrBlank()) return false
    val lowerHost = host.lowercase(Locale.ROOT)
    return lowerHost == "ltxjav.com" || lowerHost.endsWith(".ltxjav.com")
}

private fun isLtxEphemeralVParam(host: String?, nameLowercase: String, rawValue: String): Boolean =
    nameLowercase == "v" && isLtxHost(host) && LTX_EPHEMERAL_V_PARAM_REGEX.matches(rawValue)

private fun normalizeLtxSegmentPath(host: String?, path: String): String? {
    if (!isLtxHost(host)) return null
    val fileName = LTX_SEGMENT_TOKEN_PATH_REGEX.matchEntire(path)?.groupValues?.getOrNull(1)
        ?: LTX_SEGMENT_VIDEOS_PATH_REGEX.matchEntire(path)?.groupValues?.getOrNull(1)
        ?: return null
    return "/ltx-seg/$fileName"
}

/** 删除自动池原件时的执行决策 */
internal enum class AutoOriginalsRemovalAction {
    SKIP_EMPTY,
    DEFER_ACTIVE_PLAYBACK,
    REMOVE_NOW
}

/** 根据待删 key 与当前播放状态决定立即删除还是延后到播放器释放后再删 */
internal fun resolveAutoOriginalsRemovalAction(
    hasKeys: Boolean,
    isPlaybackActive: Boolean
): AutoOriginalsRemovalAction = when {
    !hasKeys -> AutoOriginalsRemovalAction.SKIP_EMPTY
    isPlaybackActive -> AutoOriginalsRemovalAction.DEFER_ACTIVE_PLAYBACK
    else -> AutoOriginalsRemovalAction.REMOVE_NOW
}

/**
 * 构建媒体缓存键：
 * - 若调用方显式指定了 [explicitKey]，直接沿用（与 [CacheKeyFactory.DEFAULT] 一致）；
 * - `.m3u8` 及 LTX 无后缀 `/p/{token}` 播放列表保留完整 URI（含域名与签名参数），确保每次拉最新清单且不被旧清单覆盖；
 * - 媒体分片（含伪装成 `.css`/`.svg`/`.webp`/`.woff2` 等后缀的 HLS 分片）：
 *   1) 仅剥离已知的时效鉴权/签名 Query 参数，保留 `id`/`part` 等资源定位参数；
 *   2) 当提供了 [videoScope]（如 `videoId#episodeIndex`）时，用 `videoScope:pathAndQuery` 替代完整域名，
 *      从而消除实测抓流观察到的 CDN 轮换域名（如 `jd50.softtrueheart.site` ↔ `jd50.colton-studio.site`）
 *      导致的跨次缓存失效，同时保证不同影片/选集绝不碰撞。
 */
internal fun buildMediaCacheKey(
    uriString: String,
    explicitKey: String? = null,
    videoScope: String? = null,
    extraEphemeralQueryParams: Set<String> = emptySet()
): String {
    if (!explicitKey.isNullOrBlank()) return explicitKey
    val hashIdx = uriString.indexOf('#')
    val withoutFragment = if (hashIdx >= 0) uriString.substring(0, hashIdx) else uriString
    val fragment = if (hashIdx >= 0) uriString.substring(hashIdx) else ""
    val qIdx = withoutFragment.indexOf('?')
    val base = if (qIdx >= 0) withoutFragment.substring(0, qIdx) else withoutFragment
    val parsedUri = runCatching { URI(uriString) }.getOrNull()
    val pathPart = parsedUri?.rawPath ?: base
    if (pathPart.endsWith(".m3u8", ignoreCase = true) || isLtxTokenPlaylistUrl(uriString)) return uriString

    val normalizedExtraParams = if (extraEphemeralQueryParams.isEmpty()) {
        emptySet()
    } else {
        extraEphemeralQueryParams.mapTo(HashSet(extraEphemeralQueryParams.size)) {
            it.trim().lowercase(Locale.ROOT)
        }
    }

    val keptQuery = if (qIdx >= 0) {
        val rawQuery = withoutFragment.substring(qIdx + 1)
        if (rawQuery.isEmpty()) {
            ""
        } else {
            val kept = rawQuery.split('&').filter { part ->
                val eqIdx = part.indexOf('=')
                val name = (if (eqIdx >= 0) part.substring(0, eqIdx) else part).lowercase(Locale.ROOT)
                val value = if (eqIdx >= 0) part.substring(eqIdx + 1) else ""
                name.isNotEmpty() &&
                    !isEphemeralAuthQueryParam(name, normalizedExtraParams) &&
                    !isLtxEphemeralVParam(parsedUri?.host, name, value)
            }
            if (kept.isEmpty()) "" else "?${kept.joinToString("&")}"
        }
    } else {
        ""
    }

    if (!videoScope.isNullOrBlank() && pathPart.isNotBlank()) {
        // LTX 新方案每次拉播放列表都会轮换分片路径中的 token 与前缀（/s/ 或 /i/），
        // 用 videoScope + 归一化后的文件名建键，跨次播放才能命中已缓存分片。
        val scopedPath = normalizeLtxSegmentPath(parsedUri?.host, pathPart) ?: pathPart
        return "$videoScope:$scopedPath$keptQuery$fragment"
    }
    return "$base$keptQuery$fragment"
}

/** 根据起播位置（ms）从分片时长列表定位首个应预加载的分片下标 */
internal fun selectPrefetchStartSegmentIndex(
    segmentDurationsUs: List<Long>,
    startPositionMs: Long
): Int {
    if (segmentDurationsUs.isEmpty() || startPositionMs <= 0L) return 0
    val targetUs = startPositionMs * 1_000L
    var accumulatedUs = 0L
    for (i in segmentDurationsUs.indices) {
        val segDurationUs = segmentDurationsUs[i].coerceAtLeast(0L)
        if (targetUs < accumulatedUs + segDurationUs) {
            return i
        }
        accumulatedUs += segDurationUs
    }
    return segmentDurationsUs.lastIndex
}

/** 按最久未访问顺序选出需要淘汰的缓存项，直到总占用不超过 [maxBytes] */
internal fun <T> selectLruItemsToEvict(
    items: List<T>,
    currentBytes: Long,
    maxBytes: Long,
    lengthOf: (T) -> Long,
    lastTouchOf: (T) -> Long
): List<T> {
    if (currentBytes <= maxBytes || items.isEmpty()) return emptyList()
    val sorted = items.sortedBy(lastTouchOf)
    val evicted = ArrayList<T>()
    var remaining = currentBytes
    for (item in sorted) {
        if (remaining <= maxBytes) break
        evicted += item
        remaining = (remaining - lengthOf(item).coerceAtLeast(0L)).coerceAtLeast(0L)
    }
    return evicted
}
