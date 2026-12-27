package com.av123.video.data.crosssite

import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.ManualCoverDao
import com.av123.video.data.db.ManualCoverEntity
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpClient
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.JsoupVideoDataSource
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.SiteUrls
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.parseDetailDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * 跨站封面复用解析器：
 * - 为 LtxJav 与 123av 衍生版本（如无码流出）优先复用同主番号 `123av` 标准封面，
 *   并将原站封面保存在 [Video.fallbackCoverUrl]
 * - `123av` 域名与路径规则严格从 [SiteRegistry] 动态读取，严禁硬编码
 * - 命中与 404 未命中均持久化至 Room `cover_mappings`（负缓存默认 12 小时）
 */
class CrossSiteCoverResolver(
    private val siteRegistry: SiteRegistry,
    private val coverMappingDao: CoverMappingDao,
    private val rateLimiter: CrossSiteRateLimiter = CrossSiteRateLimiter(),
    private val httpFetcher: suspend (String) -> HttpResponse = { url -> HttpClient.execute(url) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val local123CoverLookup: ((normalizedCode: String) -> String?)? = null,
    private val manualCoverDao: ManualCoverDao? = null,
    private val hornyjavCoverFetcher: HornyjavCoverFetcher? = null,
    private val peerVideoHintDao: PeerVideoHintDao? = null,
    private val actressMappingDao: ActressMappingDao? = null
) {

    private val _mappingRevision = MutableStateFlow(0L)
    /** 正向 123av 封面映射变更递增版本号，供历史/收藏/下载/存储页即时同步 */
    val mappingRevision: StateFlow<Long> = _mappingRevision.asStateFlow()

    /** 手动固定封面写入/恢复后通知已监听页面刷新 */
    fun notifyManualCoverChanged() {
        _mappingRevision.update { it + 1L }
    }

    suspend fun resolveCover(video: Video, allowSearchFallback: Boolean = false): Video {
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        if (!isDefaultClusterSite(siteId) || !siteRegistry.capabilitiesFor(siteId).supportsCrossSite) return video

        val normalizedSlug = VideoCodeNormalizer.normalizeSlug(video.id.ifBlank { video.code })
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
        if (normalizedSlug.isBlank() || normalizedCode.isBlank()) return video

        val effectiveVideo = applyManualCoverOrClearStale(video, normalizedCode)
        if (manualCoverDao != null && effectiveVideo.isManualCover) return effectiveVideo
        if (!siteRegistry.hasSite(DEFAULT_SITE_ID)) return effectiveVideo

        val now = clockMs()
        if (siteId == DEFAULT_SITE_ID) {
            return resolve123AvCover(effectiveVideo, normalizedCode, normalizedSlug, now)
        }

        val shouldAllowSearch = allowSearchFallback ||
            !effectiveVideo.id.trim().equals(normalizedSlug, ignoreCase = true)

        val cached = coverMappingDao.get(normalizedCode)
        if (cached != null && !cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
            var preferred = if (effectiveVideo.isCoverResolvedFromPeer && effectiveVideo.coverUrl.isNotBlank()) {
                CoverUrlPolicy.selectHigherResolutionUrl(cached.coverUrl123av, effectiveVideo.coverUrl)
            } else {
                cached.coverUrl123av
            }
            if (CoverUrlPolicy.extractCoverWidthPx(preferred) != CoverUrlPolicy.MAX_COVER_WIDTH_PX) {
                val offlineLocalUrl = local123CoverLookup?.invoke(normalizedCode)?.trim().orEmpty()
                if (offlineLocalUrl.isNotBlank()) {
                    preferred = CoverUrlPolicy.selectHigherResolutionUrl(preferred, offlineLocalUrl)
                }
            }
            if (preferred != cached.coverUrl123av) {
                upsertPositiveMapping(normalizedCode, cached.canonicalSlug.ifBlank { normalizedSlug }, preferred, now)
            }
            return applyPeerCover(effectiveVideo, preferred)
        }

        // 已在本地持有 123av 标准封面（如来自离线/历史/收藏快照）时直接复用并补写映射，不再探测云端
        if (effectiveVideo.isCoverResolvedFromPeer && effectiveVideo.coverUrl.isNotBlank()) {
            upsertPositiveMapping(normalizedCode, normalizedSlug, effectiveVideo.coverUrl, now)
            return effectiveVideo
        }

        val offlineLocalUrl = local123CoverLookup?.invoke(normalizedCode)?.trim().orEmpty()
        if (offlineLocalUrl.isNotBlank()) {
            upsertPositiveMapping(normalizedCode, normalizedSlug, offlineLocalUrl, now)
            return applyPeerCover(effectiveVideo, offlineLocalUrl)
        }

        if (cached != null && cached.isNegativeHit && cached.expiresAt > now) {
            val needSearch = shouldAllowSearch && !hasSearchedMarker(cached.canonicalSlug)
            val needHornyjav = canAutoTryHornyjav(effectiveVideo) && !hasHornyjavMarker(cached.canonicalSlug)
            if (!needSearch && !needHornyjav) {
                return effectiveVideo
            }
        }

        val outcome = runCatchingCancellable {
            rateLimiter.singleFlight("cover:$normalizedCode:$shouldAllowSearch") {
                probeAndCache(effectiveVideo, normalizedCode, normalizedSlug, shouldAllowSearch)
            }
        }.getOrNull()

        return when (outcome) {
            is ProbeOutcome.PeerCover -> applyPeerCover(effectiveVideo, outcome.url)
            is ProbeOutcome.ManualCover -> applyManualCover(effectiveVideo, outcome.entity)
            ProbeOutcome.None, null -> effectiveVideo
        }
    }

    /**
     * 手动固定封面优先：命中 `manual_covers` 直接返回固定封面态；
     * 未命中且入参仍带 `isManualCover = true` 时复位陈旧标记，继续走默认解析。
     */
    private suspend fun applyManualCoverOrClearStale(video: Video, normalizedCode: String): Video {
        val dao = manualCoverDao ?: return video
        val manual = dao.get(normalizedCode)
        if (manual != null) return applyManualCover(video, manual)
        return if (video.isManualCover) clearStaleManualCover(video) else video
    }

    private fun applyManualCover(video: Video, manual: ManualCoverEntity): Video {
        val manualUrl = manual.coverUrl.trim()
        if (manualUrl.isBlank()) return video
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val oldCover = video.coverUrl.trim()
        val fallback = video.fallbackCoverUrl.trim()
            .takeIf { it.isNotBlank() && it != manualUrl }
            ?: oldCover.takeIf {
                siteId == LTXJAV_SITE_ID && it.isNotBlank() && it != manualUrl
            }
            ?: ""
        return video.copy(
            coverUrl = manualUrl,
            fallbackCoverUrl = fallback,
            isCoverResolvedFromPeer = false,
            isManualCover = true
        )
    }

    private fun clearStaleManualCover(video: Video): Video {
        if (!video.isManualCover) return video
        val fallback = video.fallbackCoverUrl.trim()
        return if (fallback.isNotBlank()) {
            video.copy(
                coverUrl = fallback,
                fallbackCoverUrl = "",
                isCoverResolvedFromPeer = false,
                isManualCover = false
            )
        } else {
            video.copy(isManualCover = false)
        }
    }

    /**
     * 零网络开销预热：将 `123av` 列表/首页/搜索结果中已获取的标准封面批量写入 `cover_mappings`，
     * 供后续切换至 `ltxjav` 时直接复用；同封面只升不降（如保留已有 `s800`）。
     */
    suspend fun cacheKnown123AvCovers(videos: List<Video>) {
        if (videos.isEmpty() || !siteRegistry.hasSite(DEFAULT_SITE_ID)) return
        val candidates = videos.mapNotNull { video ->
            val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
            if (siteId != DEFAULT_SITE_ID || video.coverUrl.isBlank()) return@mapNotNull null
            val normSlug = VideoCodeNormalizer.normalizeSlug(video.id.ifBlank { video.code })
            val normCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
            if (normSlug.isBlank() || normCode.isBlank()) return@mapNotNull null
            if (!video.id.trim().equals(normSlug, ignoreCase = true)) return@mapNotNull null
            Triple(normCode, normSlug, video.coverUrl)
        }.distinctBy { it.first }
        if (candidates.isEmpty()) return

        val manualCodes = fetchManualCoversBatch(candidates.map { it.first }).keys
        val filtered = if (manualCodes.isEmpty()) candidates else candidates.filter { it.first !in manualCodes }
        if (filtered.isEmpty()) return

        val existing = fetchCoverMappingsBatch(filtered.map { it.first })
        val now = clockMs()
        for ((normCode, normSlug, coverUrl) in filtered) {
            val cached = existing[normCode]
            val preferred = if (cached != null && !cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                CoverUrlPolicy.selectHigherResolutionUrl(cached.coverUrl123av, coverUrl)
            } else {
                coverUrl
            }
            if (cached == null || cached.isNegativeHit || cached.coverUrl123av != preferred) {
                upsertPositiveMapping(normCode, normSlug, preferred, now)
            }
        }
    }

    /**
     * 将协调器/详情持久化阶段已解析出的对端标准封面直接写入 `cover_mappings`：
     * - 相对 URL 按 `123` 站点 baseUrl 解析，解析失败/空值直接跳过；
     * - 命中 `manual_covers` 时绝不写入，避免覆盖手动固定封面；
     * - 仅做直接 DB upsert，不触发任何探测或 singleFlight，可在单飞块内部安全调用。
     */
    suspend fun cacheResolvedPeerCover(
        normalizedCode: String,
        canonicalSlug: String,
        coverUrl: String
    ) {
        val code = normalizedCode.trim()
        val rawCover = coverUrl.trim()
        if (code.isBlank() || rawCover.isBlank()) return
        val manual = runCatchingCancellable { manualCoverDao?.get(code) }.getOrNull()
        if (manual != null) return
        val baseUrl = runCatching { siteRegistry.siteConfig(DEFAULT_SITE_ID).baseUrl.trimEnd('/') }
            .getOrNull()
            .orEmpty()
        val resolved = runCatching { SiteUrls.resolve(baseUrl, rawCover) }
            .getOrNull()
            ?.trim()
            .orEmpty()
        if (!resolved.startsWith("http://", ignoreCase = true) &&
            !resolved.startsWith("https://", ignoreCase = true)
        ) {
            return
        }
        val existing = runCatchingCancellable { coverMappingDao.get(code) }.getOrNull()
        val slug = canonicalSlug.trim().ifBlank { VideoCodeNormalizer.normalizeSlug(code) }
        val preferred = if (existing != null && !existing.isNegativeHit && existing.coverUrl123av.isNotBlank()) {
            CoverUrlPolicy.selectHigherResolutionUrl(existing.coverUrl123av, resolved)
        } else {
            resolved
        }
        if (existing == null || existing.isNegativeHit || existing.coverUrl123av != preferred) {
            runCatchingCancellable {
                upsertPositiveMapping(
                    normalizedCode = code,
                    canonicalSlug = existing?.canonicalSlug?.takeIf { it.isNotBlank() } ?: slug,
                    coverUrl123av = preferred,
                    now = clockMs()
                )
            }
        }
    }

    suspend fun resolveCoverBatch(
        videos: List<Video>,
        maxCount: Int = Int.MAX_VALUE,
        allowSearchFallback: Boolean = false
    ): List<Video> = resolveCoverBatchProgressive(
        videos = videos,
        maxCount = maxCount,
        allowSearchFallback = allowSearchFallback,
        onProgress = {}
    )

    private data class DbPassResult(
        val videos: MutableList<Video>,
        val changed: Boolean,
        val probeIndices: List<Int>
    )

    /**
     * 零网络批量复用本地 `cover_mappings` 已记录的 123av 标准封面，
     * 供页面首次渲染前直接替换已命中条目，避免发出多余的 LTX 原图请求。
     */
    suspend fun applyCachedCovers(videos: List<Video>): List<Video> {
        if (videos.isEmpty() || !siteRegistry.hasSite(DEFAULT_SITE_ID)) return videos
        return runCachedCoverPass(videos, maxCount = 0, allowSearchFallback = false).videos
    }

    /**
     * 分两阶段渐进式批量替换封面：
     * 1) 零网络先批量读取 Room `cover_mappings`，已命中的卡片立即回传刷新 UI；
     * 2) 其余未命中项经 [CrossSiteRateLimiter] 并发探测，并分批增量回调 [onProgress] 实时刷新列表。
     */
    suspend fun resolveCoverBatchProgressive(
        videos: List<Video>,
        maxCount: Int = Int.MAX_VALUE,
        allowSearchFallback: Boolean = false,
        onProgress: suspend (List<Video>) -> Unit
    ): List<Video> {
        if (videos.isEmpty() || !siteRegistry.hasSite(DEFAULT_SITE_ID)) return videos

        // 顺带把列表中已有的 123av 标准封面写入映射表
        cacheKnown123AvCovers(videos)

        val dbPass = runCachedCoverPass(videos, maxCount = maxCount, allowSearchFallback = allowSearchFallback)
        val mutable = dbPass.videos
        val probeIndices = dbPass.probeIndices

        if (dbPass.changed) {
            onProgress(mutable.toList())
        }
        if (probeIndices.isEmpty()) {
            return mutable.toList()
        }

        val stateMutex = Mutex()
        var resolvedVersion = 0
        var emittedVersion = 0
        var lastEmitAt = 0L

        coroutineScope {
            probeIndices.map { idx ->
                async {
                    val original = mutable[idx]
                    val resolved = resolveCover(original, allowSearchFallback = allowSearchFallback)
                    if (resolved != original) {
                        val snapshotToEmit: List<Video>? = stateMutex.withLock {
                            mutable[idx] = resolved
                            resolvedVersion++
                            val nowMs = clockMs()
                            val shouldEmitNow = resolvedVersion <= INITIAL_IMMEDIATE_EMIT_COUNT ||
                                (resolvedVersion - emittedVersion >= PROGRESS_EMIT_BATCH_SIZE &&
                                    nowMs - lastEmitAt >= PROGRESS_EMIT_INTERVAL_MS)
                            if (shouldEmitNow) {
                                emittedVersion = resolvedVersion
                                lastEmitAt = nowMs
                                mutable.toList()
                            } else {
                                null
                            }
                        }
                        if (snapshotToEmit != null) {
                            onProgress(snapshotToEmit)
                        }
                    }
                }
            }.awaitAll()
        }

        val finalSnapshot = stateMutex.withLock {
            if (resolvedVersion > emittedVersion) {
                emittedVersion = resolvedVersion
                mutable.toList()
            } else {
                null
            }
        }
        if (finalSnapshot != null) {
            onProgress(finalSnapshot)
        }
        return mutable.toList()
    }

    private suspend fun runCachedCoverPass(
        videos: List<Video>,
        maxCount: Int,
        allowSearchFallback: Boolean
    ): DbPassResult {
        val mutable = videos.toMutableList()
        val codeByIndex = videos.map { video ->
            VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
        }
        val distinctCodes = codeByIndex.filter { it.isNotBlank() }.distinct()
        val existingMap = fetchCoverMappingsBatch(distinctCodes)
        val manualMap = fetchManualCoversBatch(distinctCodes)
        val now = clockMs()

        var changedInDbPass = false
        val probeIndices = mutableListOf<Int>()
        for (i in videos.indices) {
            val rawVideo = videos[i]
            val normSlug = VideoCodeNormalizer.normalizeSlug(rawVideo.id.ifBlank { rawVideo.code })
            val normCode = codeByIndex[i]
            if (normSlug.isBlank() || normCode.isBlank()) continue

            val manual = manualMap[normCode]
            if (manual != null) {
                val updated = applyManualCover(rawVideo, manual)
                if (updated != rawVideo) {
                    mutable[i] = updated
                    changedInDbPass = true
                }
                continue
            }
            val video = if (manualCoverDao != null && rawVideo.isManualCover) {
                clearStaleManualCover(rawVideo).also { cleared ->
                    if (cleared != rawVideo) {
                        mutable[i] = cleared
                        changedInDbPass = true
                    }
                }
            } else {
                rawVideo
            }

            val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
            val isStandard123 = siteId == DEFAULT_SITE_ID &&
                video.id.trim().equals(normSlug, ignoreCase = true)
            if (siteId != LTXJAV_SITE_ID && (siteId != DEFAULT_SITE_ID || isStandard123)) continue

            val cached = existingMap[normCode]
            if (cached != null && !cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                val upgraded = applyPeerCover(video, cached.coverUrl123av)
                if (upgraded != video) {
                    mutable[i] = upgraded
                    changedInDbPass = true
                }
                continue
            }
            if (video.isCoverResolvedFromPeer && video.coverUrl.isNotBlank()) {
                if (maxCount > 0) {
                    upsertPositiveMapping(normCode, normSlug, video.coverUrl, now)
                }
                continue
            }
            val offlineLocalUrl = local123CoverLookup?.invoke(normCode)?.trim().orEmpty()
            if (offlineLocalUrl.isNotBlank()) {
                if (maxCount > 0) {
                    upsertPositiveMapping(normCode, normSlug, offlineLocalUrl, now)
                }
                val upgraded = applyPeerCover(video, offlineLocalUrl)
                if (upgraded != video) {
                    mutable[i] = upgraded
                    changedInDbPass = true
                }
                continue
            }
            if (cached != null && cached.isNegativeHit && cached.expiresAt > now) {
                val shouldAllowSearch = allowSearchFallback ||
                    !video.id.trim().equals(normSlug, ignoreCase = true)
                val needSearch = shouldAllowSearch && !hasSearchedMarker(cached.canonicalSlug)
                val needHornyjav = canAutoTryHornyjav(video) && !hasHornyjavMarker(cached.canonicalSlug)
                if (!needSearch && !needHornyjav) {
                    continue
                }
            }
            if (probeIndices.size < maxCount) {
                probeIndices += i
            }
        }
        return DbPassResult(mutable, changedInDbPass, probeIndices)
    }

    private suspend fun fetchCoverMappingsBatch(codes: List<String>): Map<String, CoverMappingEntity> {
        if (codes.isEmpty()) return emptyMap()
        val result = HashMap<String, CoverMappingEntity>(codes.size)
        for (chunk in codes.chunked(SQLITE_BATCH_CHUNK)) {
            coverMappingDao.getBatch(chunk).forEach { entity ->
                result[entity.normalizedCode] = entity
            }
        }
        return result
    }

    private suspend fun fetchManualCoversBatch(codes: List<String>): Map<String, ManualCoverEntity> {
        val dao = manualCoverDao ?: return emptyMap()
        if (codes.isEmpty()) return emptyMap()
        val result = HashMap<String, ManualCoverEntity>(codes.size)
        for (chunk in codes.chunked(SQLITE_BATCH_CHUNK)) {
            dao.getBatch(chunk).forEach { entity ->
                result[entity.normalizedCode] = entity
            }
        }
        return result
    }

    private suspend fun resolve123AvCover(
        inputVideo: Video,
        normalizedCode: String,
        normalizedSlug: String,
        now: Long
    ): Video {
        val video = applyManualCoverOrClearStale(inputVideo, normalizedCode)
        if (manualCoverDao != null && video.isManualCover) return video
        val isStandardSlug = video.id.trim().equals(normalizedSlug, ignoreCase = true)
        val cached = coverMappingDao.get(normalizedCode)
        if (isStandardSlug) {
            val preferred = if (cached != null && !cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                CoverUrlPolicy.selectHigherResolutionUrl(cached.coverUrl123av, video.coverUrl)
            } else {
                video.coverUrl
            }
            if (preferred.isNotBlank() &&
                (cached == null || cached.isNegativeHit || cached.coverUrl123av != preferred)
            ) {
                upsertPositiveMapping(normalizedCode, normalizedSlug, preferred, now)
            }
            return if (preferred.isNotBlank() &&
                preferred != video.coverUrl &&
                (video.coverUrl.isBlank() || CoverUrlPolicy.sameResizableCoverOrEqual(preferred, video.coverUrl))
            ) {
                video.copy(coverUrl = preferred)
            } else {
                video
            }
        }

        if (cached != null && !cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
            var preferred = if (video.isCoverResolvedFromPeer && video.coverUrl.isNotBlank()) {
                CoverUrlPolicy.selectHigherResolutionUrl(cached.coverUrl123av, video.coverUrl)
            } else {
                cached.coverUrl123av
            }
            if (CoverUrlPolicy.extractCoverWidthPx(preferred) != CoverUrlPolicy.MAX_COVER_WIDTH_PX) {
                val offlineLocalUrl = local123CoverLookup?.invoke(normalizedCode)?.trim().orEmpty()
                if (offlineLocalUrl.isNotBlank()) {
                    preferred = CoverUrlPolicy.selectHigherResolutionUrl(preferred, offlineLocalUrl)
                }
            }
            if (preferred != cached.coverUrl123av) {
                upsertPositiveMapping(normalizedCode, cached.canonicalSlug.ifBlank { normalizedSlug }, preferred, now)
            }
            return applyPeerCover(video, preferred)
        }
        if (video.isCoverResolvedFromPeer && video.coverUrl.isNotBlank()) {
            upsertPositiveMapping(normalizedCode, normalizedSlug, video.coverUrl, now)
            return video
        }
        val offlineLocalUrl = local123CoverLookup?.invoke(normalizedCode)?.trim().orEmpty()
        if (offlineLocalUrl.isNotBlank()) {
            upsertPositiveMapping(normalizedCode, normalizedSlug, offlineLocalUrl, now)
            return applyPeerCover(video, offlineLocalUrl)
        }
        if (cached != null && cached.isNegativeHit && cached.expiresAt > now) {
            return video
        }

        val resolvedUrl = runCatchingCancellable {
            rateLimiter.singleFlight("cover:std:$normalizedCode") {
                probeCanonical123AvCover(video, normalizedCode, normalizedSlug)
            }
        }.getOrNull()

        return if (!resolvedUrl.isNullOrBlank()) {
            applyPeerCover(video, resolvedUrl)
        } else {
            video
        }
    }

    private suspend fun probeCanonical123AvCover(
        video: Video,
        normalizedCode: String,
        normalizedSlug: String
    ): String? {
        val existing = coverMappingDao.get(normalizedCode)
        val now = clockMs()
        if (existing != null && !existing.isNegativeHit && existing.coverUrl123av.isNotBlank()) {
            return existing.coverUrl123av
        }

        val peerConfig = siteRegistry.siteConfig(DEFAULT_SITE_ID)
        val baseUrl = peerConfig.baseUrl.trimEnd('/')
        if (baseUrl.isBlank()) return null
        val localePrefix = peerConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val videoSeg = peerConfig.videoPathSegment.trim('/').ifBlank { "v" }
        val parserSource = JsoupVideoDataSource(peerConfig)

        val standardCandidates = VideoCodeNormalizer.candidatePeerSlugs(video.id, video.code)
            .filter { !it.equals(video.id.trim(), ignoreCase = true) }

        var sawTransientError = false
        for (candidateSlug in standardCandidates) {
            val detailPath = "$localePrefix/$videoSeg/$candidateSlug"
            val detailUrl = "$baseUrl$detailPath"
            val response = try {
                rateLimiter.pace { httpFetcher(detailUrl) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                sawTransientError = true
                null
            } ?: continue

            when (response.code) {
                in 200..299 -> {
                    val doc = Jsoup.parse(response.body, detailUrl)
                    val parsed = parserSource.parseDetailDocument(
                        doc = doc,
                        reference = Video(
                            id = candidateSlug,
                            title = "",
                            category = "",
                            detailPath = detailPath,
                            siteId = peerConfig.id
                        ),
                        resolvedUrl = detailUrl,
                        jaDoc = null
                    )
                    if (parsed != null) {
                        // 123 同站衍生版探测：sourceVideo 为 123 来源，来源守卫保证 sourceSiteId 为空，绝不写 LTX
                        writeFullPeerVideoHint(
                            dao = peerVideoHintDao,
                            normalizedCode = normalizedCode,
                            peerSiteId = DEFAULT_SITE_ID,
                            peerVideo = parsed,
                            detailPath = detailPath,
                            sourceVideo = video,
                            nowMs = now,
                            fallbackPeerVideoId = candidateSlug
                        )
                        backfillActressMappingsFromPeerChips(
                            actressMappingDao = actressMappingDao,
                            sourceVideo = video,
                            peerVideo = parsed,
                            peerSiteId = DEFAULT_SITE_ID,
                            nowMs = now
                        )
                    }
                    val rawCover = parsed?.coverUrl?.trim().orEmpty()
                    val cover = if (rawCover.isNotBlank()) SiteUrls.resolve(baseUrl, rawCover) else ""
                    if (cover.isNotBlank()) {
                        upsertPositiveMapping(normalizedCode, candidateSlug, cover)
                        return cover
                    }
                }
                404, 410 -> Unit
                else -> sawTransientError = true
            }
        }

        if (!sawTransientError && video.coverUrl.isNotBlank()) {
            upsertPositiveMapping(
                normalizedCode = normalizedCode,
                canonicalSlug = video.id.trim().lowercase().ifBlank { normalizedSlug },
                coverUrl123av = video.coverUrl
            )
            return video.coverUrl
        }
        return null
    }

    private suspend fun probeAndCache(
        video: Video,
        normalizedCode: String,
        normalizedSlug: String,
        allowSearchFallback: Boolean
    ): ProbeOutcome {
        manualCoverDao?.get(normalizedCode)?.let { return ProbeOutcome.ManualCover(it) }

        val now = clockMs()
        val cached = coverMappingDao.get(normalizedCode)
        var alreadyNegativeUnexpired = false
        var alreadySearched = false
        var alreadyHornyjavTried = false
        if (cached != null) {
            if (!cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                return ProbeOutcome.PeerCover(cached.coverUrl123av)
            }
            if (cached.isNegativeHit && cached.expiresAt > now) {
                alreadyNegativeUnexpired = true
                alreadySearched = hasSearchedMarker(cached.canonicalSlug)
                alreadyHornyjavTried = hasHornyjavMarker(cached.canonicalSlug)
                val needSearch = allowSearchFallback && !alreadySearched
                val needHornyjav = canAutoTryHornyjav(video) && !alreadyHornyjavTried
                if (!needSearch && !needHornyjav) {
                    return ProbeOutcome.None
                }
            }
        }

        // 对端提示已确认无同编号（未过期 miss）或已解析完整详情（未过期完整 hit，含无封面）：
        // 跳过 123 候选/搜索 HTTP 探测，避免与协调器重复；保留外部 hornyjav 自动封面兜底与原有负缓存逻辑。
        val peerHint = runCatchingCancellable {
            peerVideoHintDao?.get(normalizedCode, DEFAULT_SITE_ID)?.toModel()
        }.getOrNull()
        if (peerHint != null && !peerHint.isExpired(now)) {
            if (peerHint.isMiss || (peerHint.isHit && peerHint.hasDetailFields)) {
                return tryAutoHornyjavOrCacheNegative(
                    video = video,
                    normalizedCode = normalizedCode,
                    normalizedSlug = normalizedSlug,
                    searched = true,
                    alreadyHornyjavTried = alreadyHornyjavTried
                )
            }
        }

        val need123Probe = !alreadyNegativeUnexpired || (allowSearchFallback && !alreadySearched)
        if (!need123Probe) {
            return tryAutoHornyjavOrCacheNegative(
                video = video,
                normalizedCode = normalizedCode,
                normalizedSlug = normalizedSlug,
                searched = alreadySearched,
                alreadyHornyjavTried = alreadyHornyjavTried
            )
        }

        val peerConfig = siteRegistry.siteConfig(DEFAULT_SITE_ID)
        val baseUrl = peerConfig.baseUrl.trimEnd('/')
        if (baseUrl.isBlank()) return ProbeOutcome.None

        val localePrefix = peerConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val videoSeg = peerConfig.videoPathSegment.trim('/').ifBlank { "v" }
        val parserSource = JsoupVideoDataSource(peerConfig)

        var sawDefinitiveMiss = false
        var sawTransientError = false
        var sawParseFailure = false
        var sawMatchedWithoutCover = false
        var searchConfirmedNoMatch = false

        val candidates = VideoCodeNormalizer.candidatePeerSlugs(video.id, video.code)
        for (candidateSlug in candidates) {
            val detailPath = "$localePrefix/$videoSeg/$candidateSlug"
            val detailUrl = "$baseUrl$detailPath"
            val response = try {
                rateLimiter.pace { httpFetcher(detailUrl) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                sawTransientError = true
                null
            } ?: continue

            when (response.code) {
                in 200..299 -> {
                    val doc = Jsoup.parse(response.body, detailUrl)
                    val parsed = parserSource.parseDetailDocument(
                        doc = doc,
                        reference = Video(
                            id = candidateSlug,
                            title = "",
                            category = "",
                            detailPath = detailPath,
                            siteId = peerConfig.id
                        ),
                        resolvedUrl = detailUrl,
                        jaDoc = null
                    )
                    if (parsed != null) {
                        // 200 且解析出详情主体（含封面为空）：写入完整 hit 提示，供详情页零网络复用
                        writeFullPeerVideoHint(
                            dao = peerVideoHintDao,
                            normalizedCode = normalizedCode,
                            peerSiteId = DEFAULT_SITE_ID,
                            peerVideo = parsed,
                            detailPath = detailPath,
                            sourceVideo = video,
                            nowMs = now,
                            fallbackPeerVideoId = candidateSlug
                        )
                        backfillActressMappingsFromPeerChips(
                            actressMappingDao = actressMappingDao,
                            sourceVideo = video,
                            peerVideo = parsed,
                            peerSiteId = DEFAULT_SITE_ID,
                            nowMs = now
                        )
                    }
                    val rawCover = parsed?.coverUrl?.trim().orEmpty()
                    val cover = if (rawCover.isNotBlank()) SiteUrls.resolve(baseUrl, rawCover) else ""
                    if (cover.isNotBlank()) {
                        upsertPositiveMapping(normalizedCode, candidateSlug, cover)
                        return ProbeOutcome.PeerCover(cover)
                    } else if (parsed != null) {
                        // 200 解析成功但无封面：不是明确 miss，不得写 peer hint miss
                        sawMatchedWithoutCover = true
                    } else {
                        // 200 但解析失败/空页面：不是明确 miss，不得写 peer hint miss
                        sawParseFailure = true
                    }
                }
                404, 410 -> {
                    sawDefinitiveMiss = true
                }
                else -> {
                    sawTransientError = true
                }
            }
        }

        if (allowSearchFallback && !sawTransientError) {
            val searchResult = probeSearchFallback(
                baseUrl = baseUrl,
                localePrefix = localePrefix,
                peerConfig = peerConfig,
                parserSource = parserSource,
                normalizedSlug = normalizedSlug
            )
            when (searchResult) {
                is SearchProbeResult.Hit -> {
                    // 列表阶段不额外抓详情页：只写精简部分提示，进入详情页后再按 peerDetailPath 补齐升级
                    val peerDetailPath = "$localePrefix/$videoSeg/${searchResult.videoId}"
                    writePartialPeerVideoHint(
                        dao = peerVideoHintDao,
                        normalizedCode = normalizedCode,
                        peerSiteId = DEFAULT_SITE_ID,
                        peerVideoId = searchResult.videoId,
                        peerDetailPath = peerDetailPath,
                        peerCode = searchResult.code,
                        sourceVideo = video,
                        nowMs = now
                    )
                    upsertPositiveMapping(normalizedCode, searchResult.videoId, searchResult.coverUrl)
                    return ProbeOutcome.PeerCover(searchResult.coverUrl)
                }
                is SearchProbeResult.MatchedWithoutCover -> {
                    // 搜索卡片命中但无封面：仍写 partial hint 供详情页补齐，绝不写 miss
                    sawMatchedWithoutCover = true
                    val peerVideoId = searchResult.videoId.trim()
                    val peerDetailPath = if (peerVideoId.isNotBlank()) {
                        "$localePrefix/$videoSeg/$peerVideoId"
                    } else {
                        ""
                    }
                    if (peerDetailPath.isNotBlank()) {
                        writePartialPeerVideoHint(
                            dao = peerVideoHintDao,
                            normalizedCode = normalizedCode,
                            peerSiteId = DEFAULT_SITE_ID,
                            peerVideoId = peerVideoId,
                            peerDetailPath = peerDetailPath,
                            peerCode = searchResult.code,
                            sourceVideo = video,
                            nowMs = now
                        )
                    }
                }
                SearchProbeResult.Miss -> {
                    sawDefinitiveMiss = true
                    searchConfirmedNoMatch = true
                }
                SearchProbeResult.TransientError, SearchProbeResult.Ambiguous -> {
                    sawTransientError = true
                }
            }
        }

        val sawCoverMiss = sawDefinitiveMiss || sawParseFailure || sawMatchedWithoutCover || searchConfirmedNoMatch
        if (!sawTransientError && sawCoverMiss) {
            if (allowSearchFallback &&
                searchConfirmedNoMatch &&
                sawDefinitiveMiss &&
                !sawParseFailure &&
                !sawMatchedWithoutCover
            ) {
                // 仅「本次实际执行搜索兜底且确认无匹配 + 全部候选明确 404/410」才写负向提示
                writeMissPeerVideoHint(
                    dao = peerVideoHintDao,
                    normalizedCode = normalizedCode,
                    peerSiteId = DEFAULT_SITE_ID,
                    nowMs = now
                )
            }
            return tryAutoHornyjavOrCacheNegative(
                video = video,
                normalizedCode = normalizedCode,
                normalizedSlug = normalizedSlug,
                searched = alreadySearched || allowSearchFallback,
                alreadyHornyjavTried = alreadyHornyjavTried
            )
        }
        return ProbeOutcome.None
    }

    private suspend fun tryAutoHornyjavOrCacheNegative(
        video: Video,
        normalizedCode: String,
        normalizedSlug: String,
        searched: Boolean,
        alreadyHornyjavTried: Boolean
    ): ProbeOutcome {
        var hornyjavTried = alreadyHornyjavTried
        if (!alreadyHornyjavTried && canAutoTryHornyjav(video)) {
            val dao = manualCoverDao
            val fetcher = hornyjavCoverFetcher
            if (dao != null && fetcher != null) {
                dao.get(normalizedCode)?.let { return ProbeOutcome.ManualCover(it) }
                val fetched = runCatchingCancellable { fetcher.fetch(video) }.getOrNull()
                if (fetched != null) {
                    val entity = ManualCoverEntity(
                        normalizedCode = normalizedCode,
                        coverUrl = fetched.url,
                        source = HornyjavCoverFetcher.SOURCE_HORNYJAV_AUTO,
                        updatedAt = clockMs()
                    )
                    dao.upsert(entity)
                    coverMappingDao.delete(normalizedCode)
                    _mappingRevision.update { it + 1L }
                    return ProbeOutcome.ManualCover(entity)
                }
                hornyjavTried = true
            }
        }
        val checkedAt = clockMs()
        coverMappingDao.upsert(
            CoverMappingEntity(
                normalizedCode = normalizedCode,
                canonicalSlug = formatNegativeSlug(normalizedSlug, searched, hornyjavTried),
                coverUrl123av = "",
                isNegativeHit = true,
                expiresAt = checkedAt + NEGATIVE_CACHE_TTL_MS,
                updatedAt = checkedAt
            )
        )
        return ProbeOutcome.None
    }

    /** 仅对 LTX 归一化的 CODE-L（或 [LTX ...]）条目且非 uncensored 类别自动尝试外部封面源 */
    private fun canAutoTryHornyjav(video: Video): Boolean {
        if (hornyjavCoverFetcher == null || manualCoverDao == null) return false
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        if (siteId != LTXJAV_SITE_ID) return false
        if (video.category.contains("uncensored", ignoreCase = true)) return false
        return VideoCodeNormalizer.isLtxRestoredPresentation(video)
    }

    private fun hasSearchedMarker(canonicalSlug: String): Boolean =
        canonicalSlug.contains(SEARCHED_NEGATIVE_SUFFIX)

    private fun hasHornyjavMarker(canonicalSlug: String): Boolean =
        canonicalSlug.contains(HORNYJAV_NEGATIVE_SUFFIX)

    private fun formatNegativeSlug(
        baseSlug: String,
        searched: Boolean,
        hornyjavTried: Boolean
    ): String = buildString {
        append(baseSlug)
        if (searched) append(SEARCHED_NEGATIVE_SUFFIX)
        if (hornyjavTried) append(HORNYJAV_NEGATIVE_SUFFIX)
    }

    private suspend fun probeSearchFallback(
        baseUrl: String,
        localePrefix: String,
        peerConfig: com.av123.video.data.source.JsoupSiteConfig,
        parserSource: JsoupVideoDataSource,
        normalizedSlug: String
    ): SearchProbeResult {
        val searchPath = peerConfig.searchPath.trim('/')
        val queryParam = peerConfig.searchQueryParam.ifBlank { "keyword" }
        val encoded = URLEncoder.encode(normalizedSlug, "UTF-8")
        val prefix = if (localePrefix.isBlank()) "" else localePrefix
        val searchUrl = "$baseUrl$prefix/$searchPath?$queryParam=$encoded"
        val response = try {
            rateLimiter.pace { httpFetcher(searchUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return SearchProbeResult.TransientError
        }

        if (response.code == 404 || response.code == 410) return SearchProbeResult.Miss
        if (response.code !in 200..299) return SearchProbeResult.TransientError

        val page = parserSource.parseChannelDocument(
            doc = Jsoup.parse(response.body, searchUrl),
            label = "",
            page = 1
        )
        if (page.videos.isEmpty()) {
            // 空白页/验证页/改版解析失败不是“确认无匹配”：仅可识别的正常搜索页才返回 Miss
            val recognizable = response.body.isNotBlank() && (
                page.totalCount != null ||
                    page.totalCountText != null ||
                    page.pagination != null ||
                    page.filters.isNotEmpty() ||
                    page.isIndex ||
                    page.entries.isNotEmpty()
                )
            return if (recognizable) SearchProbeResult.Miss else SearchProbeResult.Ambiguous
        }
        val matched = page.videos.firstOrNull { candidate ->
            VideoCodeNormalizer.normalizeSlug(candidate.id) == normalizedSlug ||
                VideoCodeNormalizer.normalizeSlug(candidate.code) == normalizedSlug
        } ?: return SearchProbeResult.Miss

        val rawCover = matched.coverUrl.trim()
        if (rawCover.isBlank()) {
            return SearchProbeResult.MatchedWithoutCover(
                videoId = matched.id.trim().ifBlank { matched.code.trim() },
                code = matched.code.trim()
            )
        }
        val resolvedCover = SiteUrls.resolve(baseUrl, rawCover)
        return SearchProbeResult.Hit(
            videoId = matched.id,
            coverUrl = resolvedCover,
            code = matched.code
        )
    }

    private suspend fun upsertPositiveMapping(
        normalizedCode: String,
        canonicalSlug: String,
        coverUrl123av: String,
        now: Long = clockMs()
    ) {
        coverMappingDao.upsert(
            CoverMappingEntity(
                normalizedCode = normalizedCode,
                canonicalSlug = canonicalSlug,
                coverUrl123av = coverUrl123av,
                isNegativeHit = false,
                expiresAt = now + POSITIVE_CACHE_TTL_MS,
                updatedAt = now
            )
        )
        _mappingRevision.update { it + 1L }
    }

    private fun applyPeerCover(video: Video, peerCoverUrl: String): Video {
        if (peerCoverUrl.isBlank()) return video
        val preferred = if (video.isCoverResolvedFromPeer &&
            CoverUrlPolicy.sameResizableCoverOrEqual(video.coverUrl, peerCoverUrl)
        ) {
            CoverUrlPolicy.selectHigherResolutionUrl(video.coverUrl, peerCoverUrl)
        } else {
            peerCoverUrl
        }
        if (preferred == video.coverUrl && video.isCoverResolvedFromPeer) return video
        val fallback = video.fallbackCoverUrl
            .ifBlank { if (!video.isCoverResolvedFromPeer) video.coverUrl else "" }
            .takeIf { it.isNotBlank() && !CoverUrlPolicy.sameResizableCoverOrEqual(it, preferred) }
            .orEmpty()
        return video.copy(
            coverUrl = preferred,
            fallbackCoverUrl = fallback,
            isCoverResolvedFromPeer = true
        )
    }

    private sealed interface ProbeOutcome {
        data class PeerCover(val url: String) : ProbeOutcome
        data class ManualCover(val entity: ManualCoverEntity) : ProbeOutcome
        data object None : ProbeOutcome
    }

    private sealed interface SearchProbeResult {
        data class Hit(
            val videoId: String,
            val coverUrl: String,
            val code: String = ""
        ) : SearchProbeResult
        /** 搜索卡片已匹配同编号但无封面：不是无匹配，仅代表有部分线索 */
        data class MatchedWithoutCover(
            val videoId: String,
            val code: String = ""
        ) : SearchProbeResult
        /** 仅代表搜索请求成功且确认无匹配（不含瞬时错误/匹配无封面） */
        data object Miss : SearchProbeResult
        data object TransientError : SearchProbeResult
        /** 搜索页无法识别（空白页/验证页/改版解析失败）：按瞬时/不确定处理，不写 miss/负缓存 */
        data object Ambiguous : SearchProbeResult
    }

    companion object {
        const val NEGATIVE_CACHE_TTL_MS = 12L * 60L * 60L * 1000L
        const val POSITIVE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
        private const val SEARCHED_NEGATIVE_SUFFIX = "#searched"
        private const val HORNYJAV_NEGATIVE_SUFFIX = "#hj"
        private const val SQLITE_BATCH_CHUNK = 200
        private const val INITIAL_IMMEDIATE_EMIT_COUNT = 4
        private const val PROGRESS_EMIT_BATCH_SIZE = 2
        private const val PROGRESS_EMIT_INTERVAL_MS = 250L
    }
}
