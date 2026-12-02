package com.av123.video.data.repository

import com.av123.video.data.model.DEFAULT_SITE_ID
import java.util.concurrent.ConcurrentHashMap

/**
 * 已验证可用的播放源：无头 WebView 拦截或直解拿到的 m3u8 地址 + CDN 防盗链校验
 * 所需请求头（Referer/Origin/User-Agent 等）。
 */
data class PlaybackSource(
    val url: String,
    val headers: Map<String, String> = emptyMap()
)

/**
 * 进程内播放源缓存（"siteId:videoId#选集下标" -> m3u8 地址+请求头）。
 * 仅内存、不持久化，m3u8 签名过期后由详情页 invalidate 后重新抓流。
 */
class PlaybackCache {
    private val cache = ConcurrentHashMap<String, PlaybackSource>()

    fun get(
        videoId: String,
        episodeIndex: Int = 0,
        siteId: String = DEFAULT_SITE_ID
    ): PlaybackSource? = cache[key(siteId, videoId, episodeIndex)]

    fun put(
        videoId: String,
        episodeIndex: Int,
        source: PlaybackSource,
        siteId: String = DEFAULT_SITE_ID
    ) {
        cache[key(siteId, videoId, episodeIndex)] = source
    }

    fun invalidate(
        videoId: String,
        episodeIndex: Int = 0,
        siteId: String = DEFAULT_SITE_ID
    ) {
        cache.remove(key(siteId, videoId, episodeIndex))
    }

    fun clear() {
        cache.clear()
    }

    private fun key(siteId: String, videoId: String, episodeIndex: Int): String {
        val site = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        return if (episodeIndex <= 0) "$site:$videoId" else "$site:$videoId#$episodeIndex"
    }
}
