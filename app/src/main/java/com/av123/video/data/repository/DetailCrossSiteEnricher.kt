package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.crosssite.PeerDetailFetchCoordinator
import com.av123.video.data.crosssite.PeerProbeOutcome
import com.av123.video.data.crosssite.PeerVideoHint
import com.av123.video.data.crosssite.VersionResolution
import com.av123.video.data.crosssite.backfillActressMappingsFromPeerChips
import com.av123.video.data.crosssite.toModel
import com.av123.video.data.crosssite.writeFullPeerVideoHint
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.DETAIL_LABEL_DATE
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.defaultClusterPeerSiteId
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.normalizeDetailInfoRows
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 详情页跨站增强职责：跨站封面升级、对端简介/发布日期补全、跨站版本聚合与缓存回写。
 *
 * 其中 [peerDetailPersistMutex] 负责对端详情缓存写入与版本链接回写之间的互斥，
 * 避免探测回写与补全落盘并发覆盖同一对端缓存条目。
 */
internal class DetailCrossSiteEnricher(
    private val siteProvider: (String) -> VideoSite,
    private val pageCacheStore: PageCacheStore,
    private val siteRegistry: SiteRegistry?,
    private val coverResolver: CrossSiteCoverResolver?,
    private val versionResolver: CrossSiteVersionResolver?,
    private val crossSiteRateLimiter: CrossSiteRateLimiter?,
    private val normalizeSiteId: (String) -> String,
    private val applyLocalCachedCover: suspend (Video) -> Video,
    private val applyLocalCachedActressAvatars: suspend (Video) -> Video,
    private val applyLocalCachedActressJapaneseNames: suspend (Video) -> Video,
    private val mergeChipAvatars: (Video, Video) -> Video,
    private val mergeVideo: (Video, Video, String) -> Video,
    private val peerVideoHintDao: PeerVideoHintDao? = null,
    private val peerDetailCoordinator: PeerDetailFetchCoordinator? = null,
    private val actressMappingDao: ActressMappingDao? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val peerDetailPersistMutex = Mutex()

    /**
     * 异步跨站增强：
     * - LtxJav 尝试升级为同番号 123av 高清封面（详情页允许 search 兜底）
     * - LtxJav 缺少简介 / 发布日期时，按候选 slug 顺序读取/拉取同番号 123av 页面补齐
     * - 双向探测同番号跨站片源版本并聚合到 `alternateVersions`
     * 仅更新增强结果并回写详情磁盘缓存，失败静默降级。
     */
    suspend fun enrichCrossSite(
        video: Video,
        related: List<Video> = emptyList()
    ): Video = coroutineScope {
        val base = if (video.siteId.isBlank()) video.copy(siteId = DEFAULT_SITE_ID) else video
        val normalized = base.copy(infoRows = normalizeDetailInfoRows(base.infoRows))
        if (!isDefaultClusterSite(normalized.siteId) ||
            siteRegistry?.capabilitiesFor(normalized.siteId)?.supportsCrossSite == false
        ) {
            return@coroutineScope normalized
        }
        val normalizedCode = VideoCodeNormalizer.normalizeCode(normalized.id.ifBlank { normalized.code })

        suspend fun resolveCover(): Video =
            coverResolver?.let {
                runCatchingCancellable { it.resolveCover(normalized, allowSearchFallback = true) }
                    .getOrNull()
            } ?: normalized

        suspend fun resolveVersionResolution(): VersionResolution? =
            versionResolver?.let { resolver ->
                runCatchingCancellable {
                    if (peerDetailCoordinator != null) {
                        // 由协调器单飞块内部统一触发一次 persistProbedPeerDetail，并带回 outcome 供简介消费
                        resolver.resolveVersionsDetailed(normalized)
                    } else {
                        VersionResolution(
                            resolver.resolveVersions(normalized) { peerDetail ->
                                persistProbedPeerDetail(
                                    sourceVideo = normalized,
                                    peerDetail = peerDetail
                                )
                            }
                        )
                    }
                }.getOrNull()
            }

        suspend fun resolvePeerDetail(prefetchedOutcome: PeerProbeOutcome?): PeerDetailResolution? =
            if (normalized.siteId == LTXJAV_SITE_ID && needsPeerDetail(normalized)) {
                runCatchingCancellable {
                    resolvePeerDetailForLtx(normalized, prefetchedOutcome)
                }.getOrNull()
            } else {
                null
            }

        val withCover: Video
        val resolvedVersions: List<VideoVersionLink>?
        val peerDetail: PeerDetailEnrichment?
        if (normalized.siteId == LTXJAV_SITE_ID && peerDetailCoordinator != null) {
            // 深链/提示缺失场景：版本解析只发起一次协调器探测，简介直接顺序消费同一 outcome，
            // 瞬时失败/解析失败时不再二次探测；待 persistProbedPeerDetail 写入封面映射后，
            // 再按需解析封面即可命中本地映射零网络。
            val versionResolution = resolveVersionResolution()
            resolvedVersions = versionResolution?.versions
            val prefetchedOutcome = versionResolution?.peerOutcome
            val resolution = resolvePeerDetail(prefetchedOutcome)
            peerDetail = resolution?.enrichment
            val skipCoverProbe = if (resolution != null) {
                resolution.skipCoverProbe
            } else {
                // needsPeerDetail=false 时未生成 resolution，仍需按共享 outcome 判断是否跳过封面探测，
                // 并先用搜索 partial 卡片封面预热映射（命中后 resolveCover 零网络应用）
                val nowMs = clockMs()
                warmPartialOutcomeCover(prefetchedOutcome, normalizedCode)
                outcomeSkipsCoverProbe(prefetchedOutcome, nowMs)
            }
            withCover = if (skipCoverProbe) normalized else resolveCover()
        } else {
            val coverDeferred = async { resolveCover() }
            val versionsDeferred = async { resolveVersionResolution() }
            val peerDetailDeferred = async { resolvePeerDetail(null) }
            withCover = coverDeferred.await()
            resolvedVersions = versionsDeferred.await()?.versions
            peerDetail = peerDetailDeferred.await()?.enrichment
        }
        val mergedCover = CoverUrlPolicy.mergePreferBetterCover(withCover, normalized)
        val enriched = mergedCover.copy(
            alternateVersions = resolvedVersions?.ifEmpty { mergedCover.alternateVersions } ?: mergedCover.alternateVersions,
            synopsis = mergedCover.synopsis.ifBlank { peerDetail?.synopsis.orEmpty() },
            infoRows = mergePeerReleaseDateRow(
                current = mergedCover.infoRows,
                peerRows = listOfNotNull(peerDetail?.releaseDateRow)
            )
        )
        if (enriched != normalized) {
            runCatchingCancellable {
                val latestCached = pageCacheStore.getDetail(enriched.id, enriched.siteId)?.first?.video
                val toPersist = if (latestCached != null) {
                    val avatarMerged = mergeChipAvatars(enriched, latestCached)
                    CoverUrlPolicy.mergePreferBetterCover(avatarMerged, latestCached)
                } else {
                    enriched
                }
                pageCacheStore.putDetail(
                    videoId = toPersist.id,
                    video = toPersist,
                    related = related,
                    siteId = toPersist.siteId
                )
                // 把当前站点版本补进对端已存在的缓存条目，切过去后无需再探测
                writeBackVersionToPeerCache(toPersist, resolvedVersions)
            }
        }
        enriched
    }

    /**
     * 探测成功后，仅向“已存在”的对端详情缓存追加当前站点版本链接。
     * 红线：只追加、不去重覆盖对端自身解析出的 alternateVersions，不凭空造缓存条目。
     */
    private suspend fun writeBackVersionToPeerCache(
        currentVideo: Video,
        resolvedVersions: List<VideoVersionLink>?
    ) {
        if (resolvedVersions == null || currentVideo.id.isBlank()) return
        val registry = siteRegistry ?: return
        val currentSiteId = normalizeSiteId(currentVideo.siteId)
        val peerSiteId = defaultClusterPeerSiteId(currentSiteId) ?: return
        if (peerSiteId == currentSiteId) return

        val currentLink = VideoVersionLink(
            videoId = currentVideo.id,
            label = VideoCodeNormalizer.inferVersionLabel(
                siteId = currentSiteId,
                slug = currentVideo.id,
                code = currentVideo.code
            ),
            path = currentVideo.detailPath,
            siteId = currentSiteId
        )
        // 优先按探测到的对端链接 id 找条目，兼容两站 slug 不一致的情况
        val peerVideoIds = linkedSetOf<String>()
        resolvedVersions
            .asSequence()
            .filter { registry.normalizeSiteId(it.siteId) == peerSiteId }
            .mapNotNull { it.videoId.takeIf(String::isNotBlank) }
            .forEach(peerVideoIds::add)
        peerVideoIds += currentVideo.id

        for (peerVideoId in peerVideoIds) {
            peerDetailPersistMutex.withLock {
                val cached = pageCacheStore.getDetail(peerVideoId, peerSiteId)?.first ?: return@withLock
                val merged = appendVersionLink(cached.video, currentLink)
                if (merged == cached.video) return@withLock
                runCatchingCancellable {
                    pageCacheStore.putDetail(
                        videoId = merged.id.ifBlank { peerVideoId },
                        video = merged,
                        related = cached.related,
                        siteId = peerSiteId
                    )
                }
            }
        }
    }

    /**
     * 跨站探测或补全拉取到完整对端 [VideoDetail] 后立即预热写入 `pageCacheStore`：
     * - 已有缓存时保留其原有 `alternateVersions` 顺序与更优封面，同时合并新字段与回链；
     * - 尚无缓存时补全本地演员日文名/头像/封面与反向版本链接后落盘，切到对端页直接命中热缓存；
     * - 写入后顺带回填对端创作者 chips 到 `actress_mappings`（幂等、仅补空缺）。
     */
    internal suspend fun persistProbedPeerDetail(
        sourceVideo: Video,
        peerDetail: VideoDetail
    ) {
        val rawPeer = peerDetail.video ?: return
        val peerId = rawPeer.id.trim()
        if (peerId.isBlank()) return
        val peerSiteId = normalizeSiteId(rawPeer.siteId.ifBlank { DEFAULT_SITE_ID })
        val normalizedPeer = rawPeer.copy(id = peerId, siteId = peerSiteId)
        val sourceSiteId = normalizeSiteId(sourceVideo.siteId)

        // 对端为 123 时，将详情页已解析出的封面直接预热进 cover_mappings（不覆盖 manual_covers），
        // 供后续详情页封面解析命中本地映射零网络；仅直接 DB upsert，不触发封面探测/单飞重入。
        if (peerSiteId == DEFAULT_SITE_ID && normalizedPeer.coverUrl.isNotBlank()) {
            val normalizedCode = VideoCodeNormalizer.normalizeCode(
                sourceVideo.id.ifBlank { sourceVideo.code }
            ).ifBlank {
                VideoCodeNormalizer.normalizeCode(normalizedPeer.id.ifBlank { normalizedPeer.code })
            }
            if (normalizedCode.isNotBlank()) {
                runCatchingCancellable {
                    coverResolver?.cacheResolvedPeerCover(
                        normalizedCode = normalizedCode,
                        canonicalSlug = normalizedPeer.id.trim().ifBlank {
                            VideoCodeNormalizer.normalizeSlug(normalizedPeer.id.ifBlank { normalizedPeer.code })
                        },
                        coverUrl = normalizedPeer.coverUrl
                    )
                }
            }
        }

        val backLink = if (sourceVideo.id.isNotBlank() && sourceSiteId != peerSiteId) {
            VideoVersionLink(
                videoId = sourceVideo.id,
                label = VideoCodeNormalizer.inferVersionLabel(
                    siteId = sourceSiteId,
                    slug = sourceVideo.id,
                    code = sourceVideo.code
                ),
                path = sourceVideo.detailPath,
                siteId = sourceSiteId
            )
        } else {
            null
        }

        val preparedPeer = applyLocalCachedCover(
            applyLocalCachedActressAvatars(
                applyLocalCachedActressJapaneseNames(normalizedPeer)
            )
        )
        val rawRelated = dedupRelated(peerDetail.relatedStatic, preparedPeer.id, DetailRepository.RELATED_MAX_POOL)
        val upgradedRelated = coverResolver?.let { resolver ->
            runCatchingCancellable { resolver.applyCachedCovers(rawRelated) }.getOrNull()
        } ?: rawRelated

        peerDetailPersistMutex.withLock {
            val existing = pageCacheStore.getDetail(peerId, peerSiteId)?.first
            val mergedVideo = if (existing != null) {
                var merged = mergeVideo(existing.video, preparedPeer, peerSiteId)
                    .copy(alternateVersions = existing.video.alternateVersions)
                preparedPeer.alternateVersions.forEach { link ->
                    merged = appendVersionLink(merged, link)
                }
                if (backLink != null) {
                    merged = appendVersionLink(merged, backLink)
                }
                merged
            } else {
                var fresh = preparedPeer
                if (backLink != null) {
                    fresh = appendVersionLink(fresh, backLink)
                }
                fresh
            }
            val finalRelated = if (existing != null && existing.related.isNotEmpty() && upgradedRelated.isEmpty()) {
                existing.related
            } else {
                upgradedRelated
            }
            runCatchingCancellable {
                pageCacheStore.putDetail(
                    videoId = mergedVideo.id,
                    video = mergedVideo,
                    related = finalRelated,
                    siteId = peerSiteId
                )
            }
        }

        // P2-4：对端创作者 chips 回填映射（静默、幂等，仅补空缺）
        runCatchingCancellable {
            backfillActressMappingsFromPeerChips(
                actressMappingDao = actressMappingDao,
                sourceVideo = sourceVideo,
                peerVideo = normalizedPeer,
                peerSiteId = peerSiteId,
                nowMs = clockMs()
            )
        }
    }

    /** 只追加不存在的 `(siteId, videoId)`，保留对端自身解析结果及其顺序 */
    internal fun appendVersionLink(video: Video, link: VideoVersionLink): Video {
        if (video.alternateVersions.any { versionLinkKey(it) == versionLinkKey(link) }) return video
        return video.copy(alternateVersions = video.alternateVersions + link)
    }

    private fun versionLinkKey(link: VideoVersionLink): String =
        "${normalizeSiteId(link.siteId)}|${link.videoId}"

    /**
     * LTX 详情页缺少简介 / 发布日期时才去同番号 123 页面补齐。
     */
    private fun needsPeerDetail(video: Video): Boolean =
        video.synopsis.isBlank() ||
            video.infoRows.none(::isReleaseDateInfoRow)

    /**
     * 读取同番号 123 页面的简介 / 发布日期（与简介搬运同一路径）：
     * 1) 未过期提示命中：miss 零网络返回；完整 hit 直接构造（空字段也视为权威）；部分 hit 按已知路径抓 1 次升级；
     * 2) 提示缺失/过期：按候选 slug 查本地 123 详情缓存（任意语种），命中即写回完整 hit 并停止；
     * 3) 仍未命中：协调器单飞抓主页面（或旧候选循环兜底）。
     */
    private suspend fun resolvePeerDetailForLtx(
        video: Video,
        prefetchedOutcome: PeerProbeOutcome? = null
    ): PeerDetailResolution {
        if (video.siteId != LTXJAV_SITE_ID) return PeerDetailResolution()
        if (siteRegistry != null && !siteRegistry.hasSite(DEFAULT_SITE_ID)) return PeerDetailResolution()
        val candidates = VideoCodeNormalizer.candidatePeerSlugs(video.id, video.code)
        if (candidates.isEmpty()) return PeerDetailResolution()

        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
        val now = clockMs()

        // 0. 版本解析阶段已由协调器抓取/复用同一 outcome：直接顺序消费，不再重复探测
        if (prefetchedOutcome != null) {
            val coordinator = peerDetailCoordinator
            val finalOutcome = if (coordinator != null && !prefetchedOutcome.transientFailure) {
                // 仅 partial hit 时按 peerDetailPath 升级；detail 命中/miss/无 partial 均原样返回
                upgradePartialOutcomeIfNeeded(
                    coordinator = coordinator,
                    outcome = prefetchedOutcome,
                    video = video,
                    normalizedCode = normalizedCode,
                    candidates = candidates,
                    nowMs = now
                )
            } else {
                prefetchedOutcome
            }
            return resolutionFromOutcome(finalOutcome, normalizedCode, now)
        }

        // 1. 提示表
        val hint = if (normalizedCode.isNotBlank()) {
            runCatchingCancellable {
                peerVideoHintDao?.get(normalizedCode, DEFAULT_SITE_ID)?.toModel()
            }.getOrNull()
        } else {
            null
        }
        if (hint != null && !hint.isExpired(now)) {
            when {
                hint.isMiss -> return PeerDetailResolution(definitiveMiss = true)
                hint.isHit && hint.hasDetailFields -> {
                    // 空字段同样视为权威结果：直接返回，不再回退网络
                    return PeerDetailResolution(
                        enrichment = PeerDetailEnrichment(
                            synopsis = hint.synopsis,
                            releaseDateRow = releaseDateRowFromHint(hint)
                        )
                    )
                }
                hint.isHit && !hint.hasDetailFields -> {
                    val preferredPath = hint.peerDetailPath.ifBlank {
                        val slug = hint.peerVideoId.ifBlank { candidates.first() }
                        buildPeerDetailPath(DEFAULT_SITE_ID, slug)
                    }
                    val coordinator = peerDetailCoordinator
                    if (coordinator != null) {
                        val outcome = runCatchingCancellable {
                            coordinator.fetchPeerDetail(
                                sourceVideo = video,
                                peerSiteId = DEFAULT_SITE_ID,
                                normalizedCode = normalizedCode,
                                candidates = candidates,
                                preferredDetailPath = preferredPath
                            )
                        }.getOrNull() ?: return PeerDetailResolution()
                        return resolutionFromOutcome(outcome, normalizedCode, now)
                    }
                    return PeerDetailResolution(
                        enrichment = fetchSinglePeerDetailPath(
                            video = video,
                            normalizedCode = normalizedCode,
                            preferredPath = preferredPath,
                            peerVideoId = hint.peerVideoId,
                            nowMs = now
                        )
                    )
                }
            }
        }

        // 2. 本地 123 详情缓存（任意语种均可提取 synopsis/发布日期）
        for (candidateSlug in candidates) {
            val cached = runCatchingCancellable {
                pageCacheStore.getDetail(candidateSlug, DEFAULT_SITE_ID)?.first?.video
            }.getOrNull() ?: continue
            val cachedDetailPath = cached.detailPath.ifBlank {
                buildPeerDetailPath(DEFAULT_SITE_ID, candidateSlug)
            }
            writeFullPeerVideoHint(
                dao = peerVideoHintDao,
                normalizedCode = normalizedCode,
                peerSiteId = DEFAULT_SITE_ID,
                peerVideo = cached,
                detailPath = cachedDetailPath,
                sourceVideo = video,
                nowMs = now,
                fallbackPeerVideoId = candidateSlug
            )
            val enrichment = peerDetailEnrichmentOf(cached)
            if (cached.coverUrl.isNotBlank()) {
                runCatchingCancellable {
                    coverResolver?.cacheResolvedPeerCover(
                        normalizedCode = normalizedCode,
                        canonicalSlug = cached.id.trim().ifBlank { candidateSlug },
                        coverUrl = cached.coverUrl
                    )
                }
            }
            // 命中本地缓存即视为权威结果：字段为空也返回 null 并停止尝试后续候选（不再网络）
            return PeerDetailResolution(enrichment = if (enrichment.isEmpty) null else enrichment)
        }

        // 3. 协调器单飞（提示缺失/过期）
        val coordinator = peerDetailCoordinator
        if (coordinator != null) {
            val outcome = runCatchingCancellable {
                coordinator.fetchPeerDetail(
                    sourceVideo = video,
                    peerSiteId = DEFAULT_SITE_ID,
                    normalizedCode = normalizedCode,
                    candidates = candidates
                )
            }.getOrNull() ?: return PeerDetailResolution()
            val finalOutcome = upgradePartialOutcomeIfNeeded(
                coordinator = coordinator,
                outcome = outcome,
                video = video,
                normalizedCode = normalizedCode,
                candidates = candidates,
                nowMs = now
            )
            return resolutionFromOutcome(finalOutcome, normalizedCode, now)
        }

        // 4. 旧候选循环兜底：只抓主页面 + pace，命中后写回并补写完整提示
        val peerSite = siteProvider(DEFAULT_SITE_ID)
        for (candidateSlug in candidates) {
            val detailPath = buildPeerDetailPath(DEFAULT_SITE_ID, candidateSlug)
            val fetchedDetail = runCatchingCancellable {
                val fetchAction: suspend () -> VideoDetail? = {
                    peerSite.fetchVideoDetailMainOnly(
                        Video(
                            id = candidateSlug,
                            title = "",
                            category = "",
                            detailPath = detailPath,
                            siteId = DEFAULT_SITE_ID
                        )
                    )
                }
                if (crossSiteRateLimiter != null) {
                    crossSiteRateLimiter.pace { fetchAction() }
                } else {
                    fetchAction()
                }
            }.getOrNull()
            val fetched = fetchedDetail?.video
            if (fetched != null) {
                val normalizedHit = fetched.copy(
                    siteId = fetched.siteId.ifBlank { DEFAULT_SITE_ID },
                    detailPath = fetched.detailPath.ifBlank { detailPath }
                )
                val normalizedDetail = fetchedDetail.copy(video = normalizedHit)
                persistProbedPeerDetail(sourceVideo = video, peerDetail = normalizedDetail)
                writeFullPeerVideoHint(
                    dao = peerVideoHintDao,
                    normalizedCode = normalizedCode,
                    peerSiteId = DEFAULT_SITE_ID,
                    peerVideo = normalizedHit,
                    detailPath = normalizedHit.detailPath,
                    sourceVideo = video,
                    nowMs = now,
                    fallbackPeerVideoId = candidateSlug
                )
                val fromNetwork = peerDetailEnrichmentOf(normalizedHit)
                if (!fromNetwork.isEmpty) return PeerDetailResolution(enrichment = fromNetwork)
            }
        }
        return PeerDetailResolution()
    }

    /**
     * 协调器首轮仅搜索兜底命中（partial hit）时，按已知 `peerDetailPath` 顺序再抓 1 次主页面升级为完整提示：
     * - 仅抓该唯一路径、不搜索、不写 miss；
     * - 二次调用与首轮共用单飞 key，但为顺序调用不会死锁；
     * - 若二次失败/仍无详情，则回退首轮 outcome。
     */
    private suspend fun upgradePartialOutcomeIfNeeded(
        coordinator: PeerDetailFetchCoordinator,
        outcome: PeerProbeOutcome,
        video: Video,
        normalizedCode: String,
        candidates: List<String>,
        nowMs: Long
    ): PeerProbeOutcome {
        if (outcome.detail != null) return outcome
        val hint = outcome.hint ?: return outcome
        if (!hint.isHit || hint.hasDetailFields || hint.isExpired(nowMs)) return outcome
        val preferredPath = hint.peerDetailPath.trim()
        if (preferredPath.isBlank()) return outcome
        val upgraded = runCatchingCancellable {
            coordinator.fetchPeerDetail(
                sourceVideo = video,
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = normalizedCode,
                candidates = candidates,
                preferredDetailPath = preferredPath
            )
        }.getOrNull() ?: return outcome
        val upgradedHasDetail = upgraded.detail?.video != null
        val upgradedFullHit = upgraded.hint?.let { it.isHit && it.hasDetailFields && !it.isExpired(nowMs) } == true
        if (!(upgradedHasDetail || upgradedFullHit)) return outcome
        // 升级后详情无封面时保留原 partial 卡片封面线索，供后续预热映射/应用封面
        return if (upgraded.coverUrl.isBlank() && outcome.coverUrl.isNotBlank()) {
            upgraded.copy(coverUrl = outcome.coverUrl)
        } else {
            upgraded
        }
    }

    private suspend fun resolutionFromOutcome(
        outcome: PeerProbeOutcome,
        normalizedCode: String,
        nowMs: Long
    ): PeerDetailResolution {
        // 搜索兜底 partial hit 卡片带封面时先预热映射，后续 resolveCover 走本地映射 0 HTTP 应用封面
        warmPartialOutcomeCover(outcome, normalizedCode)
        val hint = outcome.hint
        val definitiveMiss = hint != null &&
            hint.isMiss &&
            !outcome.transientFailure &&
            !hint.isExpired(nowMs)
        return PeerDetailResolution(
            enrichment = enrichmentFromOutcome(outcome),
            definitiveMiss = definitiveMiss,
            skipCoverProbe = outcomeSkipsCoverProbe(outcome, nowMs)
        )
    }

    /**
     * 将 outcome 自带的对端卡片封面预热进 `cover_mappings`：
     * 当 `outcome.coverUrl` 非空且无完整详情封面可用（无详情，或详情封面为空）时执行；
     * 相对 URL 由 [CrossSiteCoverResolver.cacheResolvedPeerCover] 按对端站点 baseUrl 解析。
     */
    private suspend fun warmPartialOutcomeCover(
        outcome: PeerProbeOutcome?,
        normalizedCode: String
    ) {
        if (outcome == null) return
        val coverUrl = outcome.coverUrl.trim()
        if (coverUrl.isBlank()) return
        val detailVideo = outcome.detail?.video
        if (detailVideo != null && detailVideo.coverUrl.isNotBlank()) return
        val hint = outcome.hint
        val resolver = coverResolver ?: return
        val code = normalizedCode.trim().ifBlank { hint?.normalizedCode?.trim().orEmpty() }
        if (code.isBlank()) return
        val peerVideoId = hint?.peerVideoId?.trim().orEmpty()
            .ifBlank { detailVideo?.id?.trim().orEmpty() }
            .ifBlank { hint?.peerDetailPath?.trim()?.substringAfterLast('/')?.trim().orEmpty() }
        runCatchingCancellable {
            resolver.cacheResolvedPeerCover(
                normalizedCode = code,
                canonicalSlug = peerVideoId,
                coverUrl = coverUrl
            )
        }
    }

    /**
     * 是否跳过 LTX 详情阶段的独立封面探测：
     * - 瞬时失败（无可用结果，避免重复请求 123）；
     * - 详情有非空封面或卡片封面已预热映射（detail 无封面但 outcome.coverUrl 非空）时不跳过；
     * - 详情封面为空且无可用卡片封面：仅当提示无法落盘（[peerVideoHintDao] 为空，
     *   CoverResolver 无法借助完整 hit 提示短路 123 探测）时跳过，否则交由 CoverResolver
     *   读取完整 hit 提示短路 123 候选/搜索，仅保留 hornyjav 兜底与负缓存；
     * - 仅搜索兜底 partial hit 未升级且卡片无封面（无可用封面线索）时跳过；
     *   partial hit 且卡片有封面时映射已预热，不跳过（走本地映射 0 HTTP）。
     * 明确 miss 不在此跳过：交由 CoverResolver 读取 miss 提示跳过 123 请求，保留外部 hornyjav 兜底。
     */
    private fun outcomeSkipsCoverProbe(outcome: PeerProbeOutcome?, nowMs: Long): Boolean {
        if (outcome == null) return false
        if (outcome.transientFailure) return true
        val detailVideo = outcome.detail?.video
        if (detailVideo != null) {
            if (detailVideo.coverUrl.isNotBlank()) return false
            if (outcome.coverUrl.isNotBlank()) return false
            return peerVideoHintDao == null
        }
        val hint = outcome.hint ?: return false
        return hint.isHit &&
            !hint.hasDetailFields &&
            !hint.isExpired(nowMs) &&
            outcome.coverUrl.isBlank()
    }

    /** 部分提示（hasDetailFields=false）无协调器兜底：按已知路径只抓 1 次主页面并升级为完整提示 */
    private suspend fun fetchSinglePeerDetailPath(
        video: Video,
        normalizedCode: String,
        preferredPath: String,
        peerVideoId: String,
        nowMs: Long
    ): PeerDetailEnrichment? {
        val peerSite = runCatchingCancellable { siteProvider(DEFAULT_SITE_ID) }.getOrNull() ?: return null
        val slug = peerVideoId.ifBlank { preferredPath.substringAfterLast('/').trim() }
        val fetchedDetail = runCatchingCancellable {
            val fetchAction: suspend () -> VideoDetail? = {
                peerSite.fetchVideoDetailMainOnly(
                    Video(
                        id = slug,
                        title = "",
                        category = "",
                        detailPath = preferredPath,
                        siteId = DEFAULT_SITE_ID
                    )
                )
            }
            if (crossSiteRateLimiter != null) {
                crossSiteRateLimiter.pace { fetchAction() }
            } else {
                fetchAction()
            }
        }.getOrNull()
        val fetched = fetchedDetail?.video ?: return null
        val normalizedHit = fetched.copy(
            siteId = fetched.siteId.ifBlank { DEFAULT_SITE_ID },
            detailPath = fetched.detailPath.ifBlank { preferredPath }
        )
        val normalizedDetail = fetchedDetail.copy(video = normalizedHit)
        persistProbedPeerDetail(sourceVideo = video, peerDetail = normalizedDetail)
        writeFullPeerVideoHint(
            dao = peerVideoHintDao,
            normalizedCode = normalizedCode,
            peerSiteId = DEFAULT_SITE_ID,
            peerVideo = normalizedHit,
            detailPath = normalizedHit.detailPath,
            sourceVideo = video,
            nowMs = nowMs,
            fallbackPeerVideoId = slug
        )
        val enrichment = peerDetailEnrichmentOf(normalizedHit)
        return if (enrichment.isEmpty) null else enrichment
    }

    private fun enrichmentFromOutcome(outcome: PeerProbeOutcome): PeerDetailEnrichment? {
        val detailVideo = outcome.detail?.video
        if (detailVideo != null) {
            val enrichment = peerDetailEnrichmentOf(detailVideo)
            if (!enrichment.isEmpty) return enrichment
        }
        val hint = outcome.hint
        if (hint != null && hint.isHit) {
            val enrichment = PeerDetailEnrichment(
                synopsis = hint.synopsis,
                releaseDateRow = releaseDateRowFromHint(hint)
            )
            if (!enrichment.isEmpty) return enrichment
        }
        return null
    }

    private fun releaseDateRowFromHint(hint: PeerVideoHint): VideoInfoRow? =
        if (hint.releaseDateValue.isBlank()) {
            null
        } else {
            VideoInfoRow(
                label = DETAIL_LABEL_DATE,
                value = hint.releaseDateValue
            )
        }

    private fun buildPeerDetailPath(peerSiteId: String, slug: String): String {
        if (peerSiteId == LTXJAV_SITE_ID) return "/video/$slug"
        val peerConfig = siteRegistry?.siteConfig(peerSiteId)
        val localePrefix = peerConfig?.localePath?.trim('/')?.let { if (it.isBlank()) "" else "/$it" } ?: "/cn"
        val videoSeg = peerConfig?.videoPathSegment?.trim('/')?.ifBlank { "v" } ?: "v"
        return "$localePrefix/$videoSeg/$slug"
    }

    /** 从对端 123 条目中提取可补全到 LTX 详情页的字段（空值一律丢弃，避免覆盖本站内容） */
    private fun peerDetailEnrichmentOf(peer: Video): PeerDetailEnrichment =
        PeerDetailEnrichment(
            synopsis = peer.synopsis.trim(),
            releaseDateRow = peer.infoRows.firstOrNull(::isReleaseDateInfoRow)
                ?.let { if (it.label == DETAIL_LABEL_DATE) it else it.copy(label = DETAIL_LABEL_DATE) }
        )

    /** LTX 详情页从同番号 123av 页面补全的字段 */
    private data class PeerDetailEnrichment(
        val synopsis: String = "",
        val releaseDateRow: VideoInfoRow? = null
    ) {
        val isEmpty: Boolean
            get() = synopsis.isBlank() && releaseDateRow == null
    }

    /** 对端详情解析结果 + 是否为明确 miss + 是否跳过独立封面探测 */
    private data class PeerDetailResolution(
        val enrichment: PeerDetailEnrichment? = null,
        val definitiveMiss: Boolean = false,
        val skipCoverProbe: Boolean = false
    )
}
