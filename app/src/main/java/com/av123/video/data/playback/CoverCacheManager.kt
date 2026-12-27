package com.av123.video.data.playback

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.intercept.Interceptor
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.SuccessResult
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private const val PARAM_IS_MANUAL_COVER = "av123_cover_is_manual"

    private const val MAX_EVICTED_LTX_AVATAR_TRACK = 512

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val evictedLtxAvatarUrls = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Long>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
                size > MAX_EVICTED_LTX_AVATAR_TRACK
        }
    )

    fun isStandard123Cover(video: Video): Boolean {
        if (video.isManualCover) return false
        val site = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        return site == DEFAULT_SITE_ID || video.isCoverResolvedFromPeer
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
        isStandard123: Boolean = true,
        localCacheOnly: Boolean = false,
        isManualCover: Boolean = false
    ): ImageRequest {
        val appContext = context.applicationContext
        val displayUrl = resolveCardDisplayUrl(appContext, rawCoverUrl)
        val highResUrl = CoverUrlPolicy.toHighResolutionUrl(rawCoverUrl)
        val isAlreadyHighRes = displayUrl == highResUrl &&
            CoverUrlPolicy.extractCoverWidthPx(displayUrl) == CoverUrlPolicy.MAX_COVER_WIDTH_PX
        val trimmedRaw = rawCoverUrl.trim()
        val rawWidth = CoverUrlPolicy.extractCoverWidthPx(trimmedRaw) ?: 0
        val displayWidth = CoverUrlPolicy.extractCoverWidthPx(displayUrl) ?: 0
        val superseded = trimmedRaw.takeIf {
            it.isNotBlank() && it != displayUrl &&
                (!CoverUrlPolicy.isResizableCoverUrl(it) || rawWidth < displayWidth)
        }.orEmpty()
        return ImageRequest.Builder(appContext)
            .data(displayUrl)
            .memoryCacheKey(MemoryCache.Key(displayUrl))
            .apply {
                if (localCacheOnly) networkCachePolicy(CachePolicy.DISABLED)
            }
            .setParameter(PARAM_IS_CARD_REQUEST, !isAlreadyHighRes, memoryCacheKey = null)
            .setParameter(PARAM_CODE_OR_ID, codeOrId, memoryCacheKey = null)
            .setParameter(PARAM_FALLBACK_URL, fallbackCoverUrl.trim(), memoryCacheKey = null)
            .setParameter(PARAM_SUPERSEDED_URL, superseded, memoryCacheKey = null)
            .setParameter(PARAM_IS_STANDARD_123, isStandard123, memoryCacheKey = null)
            .setParameter(PARAM_IS_MANUAL_COVER, isManualCover, memoryCacheKey = null)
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
        crossfadeMs: Int = 100,
        isManualCover: Boolean = false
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
            .setParameter(PARAM_IS_MANUAL_COVER, isManualCover, memoryCacheKey = null)
            .build()
    }

    fun hasMemoryCacheEntry(context: Context, url: String): Boolean {
        if (url.isBlank()) return false
        return runCatching {
            context.applicationContext.imageLoader.memoryCache?.get(MemoryCache.Key(url)) != null
        }.getOrDefault(false)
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

    fun hasCoilCacheEntry(context: Context, url: String): Boolean =
        hasMemoryCacheEntry(context, url) || hasDiskCacheEntry(context, url)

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

    /** 已被更高优先级头像（如 123av 或手动自定义头像）替代的旧头像从 Coil 缓存清理 */
    fun evictReplacedAvatar(context: Context, url: String, ltxBaseUrl: String = "") {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        if (com.av123.video.data.source.isLtxActressAvatarUrl(cleanUrl, ltxBaseUrl)) {
            evictedLtxAvatarUrls[cleanUrl] = System.currentTimeMillis()
        }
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
            val loadedWidth = if (loadedUrl.isNotBlank()) {
                CoverUrlPolicy.extractCoverWidthPx(loadedUrl) ?: 0
            } else {
                0
            }
            if (loadedUrl.isNotBlank() && loadedWidth == CoverUrlPolicy.MAX_COVER_WIDTH_PX) {
                val cardUrl = CoverUrlPolicy.toCardResolutionUrl(loadedUrl)
                if (cardUrl != loadedUrl) toEvict += cardUrl
            }
            if (supersededUrl.isNotBlank() && supersededUrl != loadedUrl) {
                val supersededWidth = CoverUrlPolicy.extractCoverWidthPx(supersededUrl) ?: 0
                if (loadedWidth == CoverUrlPolicy.MAX_COVER_WIDTH_PX ||
                    loadedWidth > supersededWidth ||
                    !CoverUrlPolicy.isResizableCoverUrl(supersededUrl)
                ) {
                    toEvict += supersededUrl
                }
            }
            if (isStandard123 && fallbackUrl.isNotBlank() && fallbackUrl != loadedUrl) {
                toEvict += fallbackUrl
                if (CoverUrlPolicy.isResizableCoverUrl(fallbackUrl)) {
                    val fallbackCard = CoverUrlPolicy.toCardResolutionUrl(fallbackUrl)
                    if (fallbackCard != loadedUrl && fallbackCard != fallbackUrl) {
                        toEvict += fallbackCard
                    }
                }
            }
            if (toEvict.isNotEmpty()) {
                evictCoilEntries(appContext, *toEvict.toTypedArray())
            }
            if (isStandard123 && loadedUrl.isNotBlank()) {
                OfflineCoverStore.upgradeIfAlreadyCached(
                    context = appContext,
                    coverUrl = loadedUrl,
                    codeOrId = codeOrId,
                    isStandard123Cover = true,
                    fallbackCoverUrl = fallbackUrl,
                    onEvictReplacedUrl = { replacedUrl ->
                        if (replacedUrl != loadedUrl) {
                            evictCoilEntries(appContext, replacedUrl)
                        }
                    }
                )
            }
        }
    }

    internal class SmartCoverInterceptor(
        private val appContext: Context,
        private val peer123CoverLookup: (suspend (normalizedCode: String) -> String?)? = null
    ) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            val rawUrl = (request.data as? String).orEmpty()
            if (rawUrl.isBlank() ||
                (!rawUrl.startsWith("http://", ignoreCase = true) &&
                    !rawUrl.startsWith("https://", ignoreCase = true))
            ) {
                return chain.proceed(request)
            }

            // 手动固定封面请求已是最终 URL：跳过全部 123 替换/离线重定向/升级逻辑
            if (request.parameters.value<Boolean>(PARAM_IS_MANUAL_COVER) == true) {
                return chain.proceed(request)
            }

            val isCardRequest = request.parameters.value<Boolean>(PARAM_IS_CARD_REQUEST) == true
            val codeOrId = request.parameters.value<String>(PARAM_CODE_OR_ID).orEmpty()
            var fallbackUrl = request.parameters.value<String>(PARAM_FALLBACK_URL).orEmpty()
            val supersededUrl = request.parameters.value<String>(PARAM_SUPERSEDED_URL).orEmpty()
            var isStandard123 = request.parameters.value<Boolean>(PARAM_IS_STANDARD_123) != false

            var effectiveRequest = request
            var logicalLoadedUrl: String = rawUrl

            // 快速内存命中直通：已为标准 123av 且命中内存缓存时（含卡片图与其 s800 高清图）无需切线程读盘/查表
            var fastMemoryHit = false
            if (isStandard123) {
                if (isCardRequest) {
                    val highResUrl = CoverUrlPolicy.toHighResolutionUrl(rawUrl)
                    if (highResUrl != rawUrl && hasMemoryCacheEntry(appContext, highResUrl)) {
                        effectiveRequest = effectiveRequest.newBuilder()
                            .data(highResUrl)
                            .memoryCacheKey(MemoryCache.Key(highResUrl))
                            .build()
                        logicalLoadedUrl = highResUrl
                        fastMemoryHit = true
                    } else if (hasMemoryCacheEntry(appContext, rawUrl)) {
                        fastMemoryHit = true
                    }
                } else if (hasMemoryCacheEntry(appContext, rawUrl)) {
                    fastMemoryHit = true
                }
            }
            if (!fastMemoryHit) {
                withContext(Dispatchers.IO) {
                    var activeUrl = rawUrl

                    // 若当前请求仍是 LTX 封面，优先从离线仓库与 cover_mappings 零冗余切到 123av
                    if (!isStandard123 && codeOrId.isNotBlank()) {
                        val normCode = VideoCodeNormalizer.normalizeCode(codeOrId)
                        if (normCode.isNotBlank()) {
                            val offline123Url = OfflineCoverStore
                                .existingStandard123CoverUrl(appContext, normCode)
                                .trim()
                            val db123Url = peer123CoverLookup?.let { lookup ->
                                runCatching { lookup(normCode)?.trim().orEmpty() }.getOrDefault("")
                            }.orEmpty()
                            val best123Url = CoverUrlPolicy.selectHigherResolutionUrl(db123Url, offline123Url)
                            if (best123Url.isNotBlank() && best123Url != rawUrl) {
                                fallbackUrl = fallbackUrl.ifBlank { rawUrl }
                                isStandard123 = true
                                activeUrl = if (isCardRequest) {
                                    CoverUrlPolicy.toCardResolutionUrl(best123Url)
                                } else {
                                    CoverUrlPolicy.toHighResolutionUrl(best123Url)
                                }
                                logicalLoadedUrl = activeUrl
                                effectiveRequest = request.newBuilder()
                                    .data(activeUrl)
                                    .memoryCacheKey(MemoryCache.Key(activeUrl))
                                    .setParameter(PARAM_FALLBACK_URL, fallbackUrl, memoryCacheKey = null)
                                    .setParameter(PARAM_IS_STANDARD_123, true, memoryCacheKey = null)
                                    .build()
                            } else {
                                val offline123 = OfflineCoverStore.existingSatisfyingCoverFile(
                                    context = appContext,
                                    coverUrl = rawUrl,
                                    codeOrId = normCode,
                                    minWidthPx = 0,
                                    requireStandard123 = true
                                )
                                if (offline123 != null) {
                                    effectiveRequest = request.newBuilder()
                                        .data(offline123)
                                        .memoryCacheKey(MemoryCache.Key("offline-cover://$normCode"))
                                        .setParameter(PARAM_FALLBACK_URL, fallbackUrl.ifBlank { rawUrl }, memoryCacheKey = null)
                                        .setParameter(PARAM_IS_STANDARD_123, true, memoryCacheKey = null)
                                        .build()
                                    logicalLoadedUrl = ""
                                    fallbackUrl = fallbackUrl.ifBlank { rawUrl }
                                    isStandard123 = true
                                }
                            }
                        }
                    }

                    if (effectiveRequest.data is String) {
                        if (isCardRequest) {
                            val highResUrl = CoverUrlPolicy.toHighResolutionUrl(activeUrl)
                            var redirectedToHighRes = false
                            if (highResUrl != activeUrl) {
                                if (hasCoilCacheEntry(appContext, highResUrl)) {
                                    effectiveRequest = effectiveRequest.newBuilder()
                                        .data(highResUrl)
                                        .memoryCacheKey(MemoryCache.Key(highResUrl))
                                        .build()
                                    logicalLoadedUrl = highResUrl
                                    redirectedToHighRes = true
                                } else {
                                    val offlineHighRes = OfflineCoverStore.existingHighRes123CoverFile(
                                        context = appContext,
                                        coverUrl = highResUrl,
                                        codeOrId = codeOrId
                                    )
                                    if (offlineHighRes != null) {
                                        effectiveRequest = effectiveRequest.newBuilder()
                                            .data(offlineHighRes)
                                            .memoryCacheKey(MemoryCache.Key(highResUrl))
                                            .build()
                                        logicalLoadedUrl = highResUrl
                                        redirectedToHighRes = true
                                    }
                                }
                            }
                            if (!redirectedToHighRes && !hasCoilCacheEntry(appContext, activeUrl)) {
                                val reqWidth = CoverUrlPolicy.extractCoverWidthPx(activeUrl) ?: 0
                                val offlineSatisfying = OfflineCoverStore.existingSatisfyingCoverFile(
                                    context = appContext,
                                    coverUrl = activeUrl,
                                    codeOrId = codeOrId,
                                    minWidthPx = reqWidth,
                                    requireStandard123 = isStandard123
                                )
                                if (offlineSatisfying != null) {
                                    effectiveRequest = effectiveRequest.newBuilder()
                                        .data(offlineSatisfying)
                                        .memoryCacheKey(MemoryCache.Key(activeUrl))
                                        .build()
                                }
                            }
                        } else if (!hasCoilCacheEntry(appContext, activeUrl)) {
                            // 详情页 / 大图请求：若 Coil 未命中且离线仓库已存有满足当前清晰度的文件，直接读本地，不打网络
                            val reqWidth = CoverUrlPolicy.extractCoverWidthPx(activeUrl) ?: 0
                            val offlineSatisfying = OfflineCoverStore.existingSatisfyingCoverFile(
                                context = appContext,
                                coverUrl = activeUrl,
                                codeOrId = codeOrId,
                                minWidthPx = reqWidth,
                                requireStandard123 = isStandard123
                            )
                            if (offlineSatisfying != null) {
                                effectiveRequest = effectiveRequest.newBuilder()
                                    .data(offlineSatisfying)
                                    .memoryCacheKey(MemoryCache.Key(activeUrl))
                                    .build()
                            }
                        }
                    }
                }
            }

            val result = chain.proceed(effectiveRequest)
            if (result is SuccessResult) {
                val fallbackUsed = result.request.data != effectiveRequest.data
                if (!fallbackUsed) {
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
            }
            return result
        }
    }

    /**
     * 网络/Coil 磁盘缓存未命中时的纯本地兜底拦截器：
     * 1. 若为 123av 请求，优先读取离线仓库中任意清晰的 123av 本地文件；
     * 2. 若高分图（如 s800）网络失败，回退读取 Coil 本地已缓存的同图卡片图（如 s480），避免误退回 LTX；
     * 3. 最后回退离线仓库任意兜底文件。
     */
    internal class OfflineCoverFallbackInterceptor(
        private val appContext: Context
    ) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            val result = chain.proceed(request)
            if (result is ErrorResult) {
                // 手动固定封面失败直接交由 UI onError 切回 fallbackCoverUrl，不做离线 123 兜底
                if (request.parameters.value<Boolean>(PARAM_IS_MANUAL_COVER) == true) {
                    return result
                }
                val url = request.data as? String
                if (!url.isNullOrBlank() &&
                    (url.startsWith("http://", ignoreCase = true) ||
                        url.startsWith("https://", ignoreCase = true))
                ) {
                    val isCardRequest = request.parameters.value<Boolean>(PARAM_IS_CARD_REQUEST) == true
                    val codeOrId = request.parameters.value<String>(PARAM_CODE_OR_ID).orEmpty()
                    val isStandard123 = request.parameters.value<Boolean>(PARAM_IS_STANDARD_123) != false
                    val supersededUrl = request.parameters.value<String>(PARAM_SUPERSEDED_URL).orEmpty()

                    if (isStandard123) {
                        val offline123 = OfflineCoverStore.existingSatisfyingCoverFile(
                            context = appContext,
                            coverUrl = url,
                            codeOrId = codeOrId,
                            minWidthPx = 0,
                            requireStandard123 = true
                        )
                        if (offline123 != null) {
                            val fallbackRequest = request.newBuilder()
                                .data(offline123)
                                .memoryCacheKey(request.memoryCacheKey ?: MemoryCache.Key(url))
                                .build()
                            return chain.proceed(fallbackRequest)
                        }
                    }

                    if (!isCardRequest) {
                        val localCardCandidates = buildList {
                            val cardUrl = CoverUrlPolicy.toCardResolutionUrl(url)
                            if (cardUrl.isNotBlank() && cardUrl != url) add(cardUrl)
                            if (supersededUrl.isNotBlank() && supersededUrl != url) add(supersededUrl)
                        }
                        for (candidateUrl in localCardCandidates) {
                            if (hasCoilCacheEntry(appContext, candidateUrl)) {
                                val fallbackRequest = request.newBuilder()
                                    .data(candidateUrl)
                                    .memoryCacheKey(MemoryCache.Key(candidateUrl))
                                    .networkCachePolicy(CachePolicy.DISABLED)
                                    .build()
                                return chain.proceed(fallbackRequest)
                            }
                        }
                    }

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
