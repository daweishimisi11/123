package com.av123.video.data.repository

import com.av123.video.data.db.AppJson
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteCapabilities
import com.av123.video.data.source.isLtxTokenPlaylistUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File

/**
 * 已验证可用的播放源：无头 WebView 拦截或直解拿到的 m3u8 地址 + CDN 防盗链校验
 * 所需请求头（Referer/Origin/User-Agent 等）。
 */
data class PlaybackSource(
    val url: String,
    val headers: Map<String, String> = emptyMap()
)

@Serializable
private data class PersistedPlaybackEntry(
    val key: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val savedAtMs: Long,
    val expiresAtMs: Long? = null
)

@Serializable
private data class PersistedPlaybackSnapshot(
    val entries: List<PersistedPlaybackEntry> = emptyList()
)

/**
 * 播放源持久化缓存（"siteId:videoId#选集下标" -> m3u8 地址 + 请求头 + 有效期）：
 * - LTX 无 `expires=` 的静态地址（如 media8）持久化长期复用，播放失效再清理重抓；
 * - LTX 带 `expires=` 的签名地址（如 media6）解析时间戳并在过期前（留 5 分钟余量）复用；
 * - 123 等站点使用较短 TTL（默认 2 小时），兼顾冷启动直开与防盗链时效；
 * - 传 `persistFile = null` 时退化为纯内存缓存（供单测使用）。
 */
class PlaybackCache(
    private val persistFile: File? = null,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = LinkedHashMap<String, PersistedPlaybackEntry>(32, 0.75f, true)
    private var loaded = persistFile == null
    private var persistJob: Job? = null

    fun warmUp() {
        synchronized(this) {
            ensureLoadedLocked()
        }
    }

    @Synchronized
    fun get(
        videoId: String,
        episodeIndex: Int = 0,
        siteId: String = DEFAULT_SITE_ID
    ): PlaybackSource? {
        ensureLoadedLocked()
        val entryKey = key(siteId, videoId, episodeIndex)
        val entry = entries[entryKey] ?: return null
        val now = clockMs()
        val expiresAt = entry.expiresAtMs
        if (expiresAt != null && now >= expiresAt) {
            entries.remove(entryKey)
            schedulePersistLocked()
            return null
        }
        return PlaybackSource(url = entry.url, headers = entry.headers)
    }

    @Synchronized
    fun put(
        videoId: String,
        episodeIndex: Int,
        source: PlaybackSource,
        siteId: String = DEFAULT_SITE_ID
    ) {
        if (source.url.isBlank()) return
        ensureLoadedLocked()
        val normalizedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val entryKey = key(normalizedSite, videoId, episodeIndex)
        val now = clockMs()
        val expiresAt = computePlaybackCacheExpiresAtMs(
            url = source.url,
            siteId = normalizedSite,
            savedAtMs = now
        )
        if (expiresAt != null && now >= expiresAt) {
            entries.remove(entryKey)
            schedulePersistLocked()
            return
        }
        entries[entryKey] = PersistedPlaybackEntry(
            key = entryKey,
            url = source.url,
            headers = source.headers.toMap(),
            savedAtMs = now,
            expiresAtMs = expiresAt
        )
        trimToMaxEntriesLocked()
        schedulePersistLocked()
    }

    @Synchronized
    fun invalidate(
        videoId: String,
        episodeIndex: Int = 0,
        siteId: String = DEFAULT_SITE_ID
    ) {
        ensureLoadedLocked()
        if (entries.remove(key(siteId, videoId, episodeIndex)) != null) {
            schedulePersistLocked()
        }
    }

    @Synchronized
    fun clear() {
        loaded = true
        entries.clear()
        persistJob?.cancel()
        val target = persistFile ?: return
        ioScope.launch {
            runCatching { if (target.exists()) target.delete() }
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val file = persistFile ?: return
        if (!file.isFile || file.length() <= 0L) return
        val snapshot = runCatching {
            AppJson.decodeFromString(PersistedPlaybackSnapshot.serializer(), file.readText())
        }.getOrNull() ?: return
        val now = clockMs()
        var droppedExpired = false
        for (item in snapshot.entries) {
            val exp = item.expiresAtMs
            if (item.key.isBlank() || item.url.isBlank()) {
                droppedExpired = true
                continue
            }
            if (exp != null && now >= exp) {
                droppedExpired = true
                continue
            }
            entries[item.key] = item
        }
        trimToMaxEntriesLocked()
        if (droppedExpired) {
            schedulePersistLocked()
        }
    }

    private fun trimToMaxEntriesLocked() {
        val safeMax = maxEntries.coerceAtLeast(1)
        if (entries.size <= safeMax) return
        val iter = entries.entries.iterator()
        while (entries.size > safeMax && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }

    private fun schedulePersistLocked() {
        val target = persistFile ?: return
        val snapshot = PersistedPlaybackSnapshot(entries = entries.values.toList())
        persistJob?.cancel()
        persistJob = ioScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            writeSnapshotAtomically(target, snapshot)
        }
    }

    private fun writeSnapshotAtomically(target: File, snapshot: PersistedPlaybackSnapshot) {
        runCatching {
            target.parentFile?.let { parent -> if (!parent.exists()) parent.mkdirs() }
            val json = AppJson.encodeToString(PersistedPlaybackSnapshot.serializer(), snapshot)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun key(siteId: String, videoId: String, episodeIndex: Int): String {
        val site = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        return if (episodeIndex <= 0) "$site:$videoId" else "$site:$videoId#$episodeIndex"
    }

    companion object {
        private const val DEFAULT_MAX_ENTRIES = 500
        private const val PERSIST_DEBOUNCE_MS = 250L
    }
}

internal const val URL_EXPIRES_SAFETY_MARGIN_MS = 5L * 60_000L
internal const val SHORT_SITE_PLAYBACK_TTL_MS = 2L * 60L * 60_000L

/** LTX 新版 `/p/{token}` 播放列表依赖 24h `lxp` Cookie，缓存留出余量按 12h 过期 */
internal const val LTX_TOKEN_PLAYLIST_TTL_MS = 12L * 60L * 60_000L

private val URL_EXPIRES_REGEX = Regex("""(?i)(?:[?&/]|^)expires=(\d{9,13})(?:[&/#]|$)""")

/** 从 CDN 链接中提取显式 `expires=` 时间戳并转为毫秒；支持秒级（9-10位）与毫秒级（13位） */
internal fun extractUrlExpiresEpochMs(url: String): Long? {
    val raw = URL_EXPIRES_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return null
    val parsed = raw.toLongOrNull() ?: return null
    return if (raw.length <= 10) parsed * 1_000L else parsed
}

/**
 * 计算播放源缓存过期时间（毫秒时间戳，`null` 表示长期有效直至报错失效）：
 * - LTX：仅当 URL 含 `expires=` 时按 `expires - 5min` 过期；无 `expires=`（如 media8）长期复用；
 * - 其他站点（如 123）：使用较短 TTL（2 小时），若 URL 另带更早的 `expires=` 则取更早值。
 */
internal fun computePlaybackCacheExpiresAtMs(
    url: String,
    siteId: String,
    savedAtMs: Long
): Long? {
    val normalizedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
    if (!SiteCapabilities.defaultFor(normalizedSite).cachePlaybackSource) return savedAtMs
    val urlExpiresWithMargin = extractUrlExpiresEpochMs(url)
        ?.let { (it - URL_EXPIRES_SAFETY_MARGIN_MS).coerceAtLeast(0L) }
    return when (normalizedSite) {
        LTXJAV_SITE_ID -> urlExpiresWithMargin ?: if (isLtxTokenPlaylistUrl(url)) {
            savedAtMs + LTX_TOKEN_PLAYLIST_TTL_MS
        } else {
            null
        }
        else -> {
            val shortExpiry = savedAtMs + SHORT_SITE_PLAYBACK_TTL_MS
            urlExpiresWithMargin?.let { minOf(it, shortExpiry) } ?: shortExpiry
        }
    }
}
