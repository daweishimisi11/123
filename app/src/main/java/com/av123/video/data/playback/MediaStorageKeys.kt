package com.av123.video.data.playback

import com.av123.video.data.model.DEFAULT_SITE_ID

/**
 * 多站点隔离媒体存储键工具（不依赖 Media3 `@UnstableApi`，供 Repository 与 UI 安全调用）：
 * - `123av` 保持原 `videoId` 兼容旧缓存
 * - 其余站点采用 `"$siteId:$videoId"`
 */
object MediaStorageKeys {

    fun storageKey(siteId: String, videoId: String): String {
        val cleanSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        return if (cleanSite == DEFAULT_SITE_ID || videoId.startsWith("$cleanSite:")) {
            videoId
        } else {
            "$cleanSite:$videoId"
        }
    }

    fun parseStorageKey(storageKey: String): Pair<String, String> {
        val idx = storageKey.indexOf(':')
        return if (idx > 0) {
            storageKey.substring(0, idx) to storageKey.substring(idx + 1)
        } else {
            DEFAULT_SITE_ID to storageKey
        }
    }
}
