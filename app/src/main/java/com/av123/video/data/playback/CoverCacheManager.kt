package com.av123.video.data.playback

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.intercept.Interceptor
import coil.memory.MemoryCache
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.SuccessResult
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 封面图片请求构建与本地缓存治理：
 * 1. 卡片/列表请求优先零流量复用本地已缓存的 `s800` 高清图（Coil 内存/磁盘或 `OfflineCoverStore`）；
 * 2. 详情页 `s800` 加载成功后，自动回收同一张图的卡片分辨率 Coil 缓存，避免双份占用；
 * 3. LTX 影片成功替换为 123av 封面并加载后，自动回收旧 LTX 封面在 Coil 与离线仓库的残留。
 */
object CoverCacheManager {

    private const val PARAM_IS_CARD_REQUEST = "av123_cover_is_card"
    private const val PARAM_CODE_OR_ID = "av123_cover_code_or_id"
    private const val PARAM_FALLBACK_URL = "av123_cover_fallback_url"
    private const val PARAM_SUPERSEDED_URL = "av123_cover_superseded_url"
    private const val PARAM_IS_STANDARD_123 = "av123_cover_is_std_123"

    private const val MAX_EVICTED_LTX_AVATAR_TRACK = 512

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val evictedLtxAvatarUrls = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Long>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
                size > MAX_EVICTED_LTX_AVATAR_TRACK
        }
    )

    fun isStandard123Cover(video: Video): Boolean {
        val site = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        return site != LTXJAV_SITE_ID || video.isCoverResolvedFromPeer
    }

    /** 解析当前应在卡片/列表立即传给 UI 的目标 URL（若内存已命中 s800 则直指 s800，避免绕道卡片图） */
    fun resolveCardDisplayUrl(context: Context, rawCoverUrl: String): String {
        val trimmed = rawCoverUrl.trim()
        if (trimmed.isBlank()) return ""
        val cardUrl = CoverUrlPolicy.toCardResolutionUrl(trimmed)
        val highResUrl = CoverUrlPolicy.toHighResolutionUrl(trimmed)
        if (highResUrl != cardUrl) {
            val memHit = runCatching {
                context.applicationContext.imageLoader.memoryCache?.get(MemoryCache.Key(highResUrl)) != null
            }.getOrDefault(false)
            if (memHit) return highResUrl
        }
        return cardUrl
    }

    /** 构建卡片/列表封面请求（允许在后台拦截器中零流量跳转本地 s800） */
    fun buildCardImageRequest(
        context: Context,
        rawCoverUrl: String,
        fallbackCoverUrl: String = "",
        codeOrId: String = "",
        isStandard123: Boolean = true
    ): ImageRequest {
        val appContext = context.applicationContext
        val displayUrl = resolveCardDisplayUrl(appContext, rawCoverUrl)
        val highResUrl = CoverUrlPolicy.toHighResolutionUrl(rawCoverUrl)
        val isAlreadyHighRes = displayUrl == highResUrl &&
            CoverUrlPolicy.extractCoverWidthPx(displayUrl) == CoverUrlPolicy.MAX_COVER_WIDTH_PX
        val superseded = rawCoverUrl.trim().takeIf {
            it.isNotBlank() && it != displayUrl && !CoverUrlPolicy.isResizableCoverUrl(it)
        }.orEmpty()
        return ImageRequest.Builder(appContext)
            .data(displayUrl)
            .memoryCacheKey(MemoryCache.Key(displayUrl))
            .setParameter(PARAM_IS_CARD_REQUEST, !isAlreadyHighRes, memoryCacheKey = null)
            .setParameter(PARAM_CODE_OR_ID, codeOrId, memoryCacheKey = null)
            .setParameter(PARAM_FALLBACK_URL, fallbackCoverUrl.trim(), memoryCacheKey = null)
            .setParameter(PARAM_SUPERSEDED_URL, superseded, memoryCacheKey = null)
            .setParameter(PARAM_IS_STANDARD_123, isStandard123, memoryCacheKey = null)
            .build()
    }

    /** 构建详情页 `s800` 封面请求（使用卡片图 MemoryCache 作为无缝占位，防闪烁） */
    fun buildHighResImageRequest(
        context: Context,
        rawCoverUrl: String,
        fallbackCoverUrl: String = "",
        codeOrId: String = "",
        isStandard123: Boolean = true,
        placeholderCardUrl: String = "",
        crossfadeMs: Int = 200
    ): ImageRequest {
        val appContext = context.applicationContext
        val highResUrl = CoverUrlPolicy.toHighResolutionUrl(rawCoverUrl)
        val cardUrl = CoverUrlPolicy.toCardResolutionUrl(rawCoverUrl)
        val superseded = rawCoverUrl.trim().takeIf {
            it.isNotBlank() && it != highResUrl && it != cardUrl
        }.orEmpty()
        return ImageRequest.Builder(appContext)
            .data(highResUrl)
            .memoryCacheKey(MemoryCache.Key(highResUrl))
            .apply {
                val placeholder = placeholderCardUrl.trim()
                if (placeholder.isNotBlank() && placeholder != highResUrl) {
                    placeholderMemoryCacheKey(MemoryCache.Key(placeholder))
                }
                if (crossfadeMs > 0) crossfade(crossfadeMs)
            }
            .setParameter(PARAM_IS_CARD_REQUEST, false, memoryCacheKey = null)
            .setParameter(PARAM_CODE_OR_ID, codeOrId, memoryCacheKey = null)
            .setParameter(PARAM_FALLBACK_URL, fallbackCoverUrl.trim(), memoryCacheKey = null)
            .setParameter(PARAM_SUPERSEDED_URL, superseded, memoryCacheKey = null)
            .setParameter(PARAM_IS_STANDARD_123, isStandard123, memoryCacheKey = null)
            .build()
    }

    @OptIn(ExperimentalCoilApi::class)
    fun hasDiskCacheEntry(context: Context, url: String): Boolean {
        if (url.isBlank()) return false
        return runCatching {
            context.applicationContext.imageLoader.diskCache?.openSnapshot(url)?.use { snapshot ->
                snapshot.data.toFile().let { it.isFile && it.length() > 0L }
            } == true
        }.getOrDefault(false)
    }

    /** 从 Coil 内存与磁盘缓存中删除已被替代的旧图片 URL（覆盖所有尺寸 extras key） */
    @OptIn(ExperimentalCoilApi::class)
    fun evictCoilEntries(context: Context, vararg urls: String) {
        val appContext = context.applicationContext
        val loader = appContext.imageLoader
        val targets = urls.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        if (targets.isEmpty()) return
        loader.memoryCache?.let { mem ->
            val matchingKeys = runCatching { mem.keys.filter { it.key in targets } }.getOrDefault(emptyList())
            matchingKeys.forEach { key -> runCatching { mem.remove(key) } }
            targets.forEach { url -> runCatching { mem.remove(MemoryCache.Key(url)) } }
        }
        val removeDisk = {
            targets.forEach { url -> runCatching { loader.diskCache?.remove(url) } }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            cleanupScope.launch { removeDisk() }
        } else {
            removeDisk()
        }
    }

    /** 已被 123av 头像替换后的 LTX 头像统一清理与防回写登记 */
    fun evictReplacedLtxAvatar(context: Context, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        evictedLtxAvatarUrls[cleanUrl] = System.currentTimeMillis()
        evictCoilEntries(context, cleanUrl)
    }

    internal fun isRecentlyEvictedLtxAvatar(url: String): Boolean {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return false
        return evictedLtxAvatarUrls.containsKey(cleanUrl)
    }

    internal fun onCoverLoadSucceeded(
        appContext: Context,
        loadedUrl: String,
        codeOrId: String,
        fallbackUrl: String,
        supersededUrl: String,
        isStandard123: Boolean
    ) {
        cleanupScope.launch {
            val toEvict = mutableListOf<String>()
            val loadedWidth = CoverUrlPolicy.extractCoverWidthPx(loadedUrl)
            if (loadedWidth == CoverUrlPolicy.MAX_COVER_WIDTH_PX) {
                val cardUrl = CoverUrlPolicy.toCardResolutionUrl(loadedUrl)
                if (cardUrl != loadedUrl) toEvict += cardUrl
                if (supersededUrl.isNotBlank() && supersededUrl != loadedUrl) {
                    toEvict += supersededUrl
                }
            }
            if (isStandard123 && fallbackUrl.isNotBlank() && fallbackUrl != loadedUrl) {
                toEvict += fallbackUrl
            }
            if (toEvict.isNotEmpty()) {
                evictCoilEntries(appContext, *toEvict.toTypedArray())
            }
            if (isStandard123) {
                OfflineCoverStore.upgradeIfAlreadyCached(
                    context = appContext,
                    coverUrl = loadedUrl,
                    codeOrId = codeOrId,
                    isStandard123Cover = true,
                    fallbackCoverUrl = fallbackUrl
                )
            }
        }
    }

    internal class SmartCoverInterceptor(
        private val appContext: Context
    ) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            val rawUrl = request.data as? String
            if (rawUrl.isNullOrBlank() ||
                (!rawUrl.startsWith("http://", ignoreCase = true) &&
                    !rawUrl.startsWith("https://", ignoreCase = true))
            ) {
                return chain.proceed(request)
            }

            val isCardRequest = request.parameters.value<Boolean>(PARAM_IS_CARD_REQUEST) == true
            val codeOrId = request.parameters.value<String>(PARAM_CODE_OR_ID).orEmpty()
            val fallbackUrl = request.parameters.value<String>(PARAM_FALLBACK_URL).orEmpty()
            val supersededUrl = request.parameters.value<String>(PARAM_SUPERSEDED_URL).orEmpty()
            val isStandard123 = request.parameters.value<Boolean>(PARAM_IS_STANDARD_123) != false

            var effectiveRequest = request
            var logicalLoadedUrl = rawUrl

            if (isCardRequest) {
                val highResUrl = CoverUrlPolicy.toHighResolutionUrl(rawUrl)
                if (highResUrl != rawUrl) {
                    val hasHighResInCoil = runCatching {
                        appContext.imageLoader.memoryCache?.get(MemoryCache.Key(highResUrl)) != null
                    }.getOrDefault(false) || hasDiskCacheEntry(appContext, highResUrl)

                    if (hasHighResInCoil) {
                        effectiveRequest = request.newBuilder()
                            .data(highResUrl)
                            .memoryCacheKey(MemoryCache.Key(highResUrl))
                            .build()
                        logicalLoadedUrl = highResUrl
                    } else {
                        val offlineHighRes = OfflineCoverStore.existingHighRes123CoverFile(
                            context = appContext,
                            coverUrl = highResUrl,
                            codeOrId = codeOrId
                        )
                        if (offlineHighRes != null) {
                            effectiveRequest = request.newBuilder()
                                .data(offlineHighRes)
                                .memoryCacheKey(MemoryCache.Key(highResUrl))
                                .build()
                            logicalLoadedUrl = highResUrl
                        }
                    }
                }
            }

            val result = chain.proceed(effectiveRequest)
            if (result is SuccessResult) {
                if (isRecentlyEvictedLtxAvatar(rawUrl)) {
                    evictCoilEntries(appContext, rawUrl)
                }
                onCoverLoadSucceeded(
                    appContext = appContext,
                    loadedUrl = logicalLoadedUrl,
                    codeOrId = codeOrId,
                    fallbackUrl = fallbackUrl,
                    supersededUrl = supersededUrl,
                    isStandard123 = isStandard123
                )
            }
            return result
        }
    }

    /** 网络/Coil 磁盘缓存未命中时，回退读取锁定或离线下载持久化在 filesDir 的封面副本 */
    internal class OfflineCoverFallbackInterceptor(
        private val appContext: Context
    ) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            val result = chain.proceed(request)
            if (result is ErrorResult) {
                val url = request.data as? String
                if (!url.isNullOrBlank() &&
                    (url.startsWith("http://", ignoreCase = true) ||
                        url.startsWith("https://", ignoreCase = true))
                ) {
                    val codeOrId = request.parameters.value<String>(PARAM_CODE_OR_ID).orEmpty()
                    val offlineFile = OfflineCoverStore.existingCoverFile(appContext, url, codeOrId)
                    if (offlineFile != null) {
                        val fallbackRequest = request.newBuilder()
                            .data(offlineFile)
                            .memoryCacheKey(request.memoryCacheKey ?: MemoryCache.Key(url))
                            .build()
                        return chain.proceed(fallbackRequest)
                    }
                }
            }
            return result
        }
    }
}
