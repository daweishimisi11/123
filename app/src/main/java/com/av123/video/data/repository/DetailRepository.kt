package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.AppErrorKind
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

/**
 * 详情加载结果：网络失败时仍可能带回列表缓存条目（cached），
 * UI 据 [error] 决定显示错误重试态还是在缓存内容上轻提示。
 */
sealed interface DetailResult {
    data class Success(
        val video: Video,
        val relatedStatic: List<Video> = emptyList(),
        val staleFromDisk: Boolean = false
    ) : DetailResult

    data class Failure(val error: AppError, val cached: Video?) : DetailResult
}

/**
 * 详情页职责：多站点磁盘缓存 SWR、网络拉取与列表条目合并、直解播放源、跨站封面与版本聚合。
 */
class DetailRepository(
    private val siteProvider: (siteId: String) -> VideoSite,
    private val pageCacheStore: PageCacheStore,
    private val errorReporter: ErrorReporter,
    private val cachedVideoProvider: (siteId: String, videoId: String) -> Video?,
    private val coverResolver: CrossSiteCoverResolver? = null,
    private val versionResolver: CrossSiteVersionResolver? = null
) {
    constructor(
        dataSource: VideoSite,
        pageCacheStore: PageCacheStore,
        errorReporter: ErrorReporter,
        cachedVideoProvider: (String) -> Video?
    ) : this(
        siteProvider = { dataSource },
        pageCacheStore = pageCacheStore,
        errorReporter = errorReporter,
        cachedVideoProvider = { _, id -> cachedVideoProvider(id) },
        coverResolver = null,
        versionResolver = null
    )

    /** 同片切换版本时暂存目标站内相对路径（key = "siteId|videoId"） */
    private val pendingDetailPaths = ConcurrentHashMap<String, String>()

    fun rememberDetailPath(
        videoId: String,
        path: String,
        siteId: String = DEFAULT_SITE_ID
    ) {
        if (videoId.isNotBlank() && path.isNotBlank()) {
            pendingDetailPaths[pendingKey(siteId, videoId)] = path
        }
    }

    suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int = 0): PlaybackSource? =
        runCatchingCancellable {
            siteProvider(normalizeSiteId(video.siteId)).resolveDirectPlayback(video, episodeIndex)
        }.getOrNull()

    suspend fun getVideo(
        videoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): DetailResult {
        val targetSite = normalizeSiteId(siteId)
        pageCacheStore.getDetail(videoId, targetSite)?.let { (cachedDetail, cachedAt) ->
            pendingDetailPaths.remove(pendingKey(targetSite, videoId))
            val stale = System.currentTimeMillis() - cachedAt > DETAIL_STALE_MS
            val video = if (cachedDetail.video.siteId.isBlank()) {
                cachedDetail.video.copy(siteId = targetSite)
            } else {
                cachedDetail.video
            }
            return DetailResult.Success(
                video = video,
                relatedStatic = cachedDetail.related,
                staleFromDisk = stale
            )
        }
        return fetchDetailFromNetwork(videoId, targetSite, reportFailureSnackbar = true)
    }

    suspend fun refreshDetail(
        videoId: String,
        reportFailureSnackbar: Boolean = true,
        siteId: String = DEFAULT_SITE_ID
    ): DetailResult = fetchDetailFromNetwork(videoId, normalizeSiteId(siteId), reportFailureSnackbar)

    /**
     * 异步跨站增强：
     * - LtxJav 尝试升级为同番号 123av 高清封面（详情页允许 search 兜底）
     * - 双向探测同番号跨站片源版本并聚合到 `alternateVersions`
     * 仅更新增强结果并回写详情磁盘缓存，失败静默降级。
     */
    suspend fun enrichCrossSite(
        video: Video,
        related: List<Video> = emptyList()
    ): Video = coroutineScope {
        val normalized = if (video.siteId.isBlank()) video.copy(siteId = DEFAULT_SITE_ID) else video
        val coverDeferred = async {
            coverResolver?.let {
                runCatchingCancellable { it.resolveCover(normalized, allowSearchFallback = true) }
                    .getOrNull()
            } ?: normalized
        }
        val versionsDeferred = async {
            versionResolver?.let {
                runCatchingCancellable { it.resolveVersions(normalized) }.getOrNull()
            }
        }

        val withCover = coverDeferred.await()
        val resolvedVersions = versionsDeferred.await()
        val enriched = withCover.copy(
            alternateVersions = resolvedVersions ?: withCover.alternateVersions
        )
        if (enriched != normalized) {
            runCatchingCancellable {
                pageCacheStore.putDetail(
                    videoId = enriched.id,
                    video = enriched,
                    related = related,
                    siteId = enriched.siteId
                )
            }
        }
        enriched
    }

    /** 批量解析相关推荐条目的跨站 123av 高清封面（零网络命中缓存先行回调，再并发补全） */
    suspend fun enrichRelatedCovers(
        related: List<Video>,
        onProgress: suspend (List<Video>) -> Unit = {}
    ): List<Video> {
        if (related.isEmpty()) return related
        val resolver = coverResolver ?: return related
        return runCatchingCancellable {
            resolver.resolveCoverBatchProgressive(
                videos = related,
                allowSearchFallback = true,
                onProgress = onProgress
            )
        }.getOrElse { related }
    }

    /** 回写更新后的详情与相关推荐池至磁盘缓存 */
    suspend fun saveDetailRelatedCache(video: Video, related: List<Video>) {
        if (video.id.isBlank()) return
        runCatchingCancellable {
            pageCacheStore.putDetail(
                videoId = video.id,
                video = video,
                related = related,
                siteId = video.siteId
            )
        }
    }

    suspend fun parseRelated(
        html: String,
        baseUrlHint: String,
        currentVideoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): List<Video> {
        val parsed = runCatchingCancellable {
            siteProvider(normalizeSiteId(siteId)).parseRelatedFromRenderedHtml(html, baseUrlHint)
        }
            .getOrDefault(emptyList())
            .let { dedupRelated(it, currentVideoId, RELATED_MAX_POOL) }
        return coverResolver?.let { resolver ->
            runCatchingCancellable { resolver.applyCachedCovers(parsed) }.getOrNull()
        } ?: parsed
    }

    private suspend fun fetchDetailFromNetwork(
        videoId: String,
        siteId: String,
        reportFailureSnackbar: Boolean
    ): DetailResult {
        val cached = cachedVideoProvider(siteId, videoId)
        val pendingKey = pendingKey(siteId, videoId)
        val pendingPath = pendingDetailPaths[pendingKey].orEmpty()
        val dataSource = siteProvider(siteId)
        val detail = try {
            dataSource.fetchVideoDetail(
                cached ?: Video(
                    id = videoId,
                    title = videoId,
                    category = "",
                    detailPath = pendingPath,
                    siteId = siteId
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = AppError.from(e)
            DiagnosticsMetrics.recordLoadFailure(error, siteId = siteId, videoId = videoId)
            if (cached != null && reportFailureSnackbar) errorReporter.report(error)
            return DetailResult.Failure(error, cached)
        }
        val detailVideo = detail.video?.let { v ->
            if (v.siteId.isBlank()) v.copy(siteId = siteId) else v
        }
        val merged = when {
            detailVideo != null && cached != null -> mergeVideo(cached, detailVideo, siteId)
            detailVideo != null -> detailVideo
            else -> cached
        }
        return if (merged != null) {
            if (pendingPath.isNotEmpty()) {
                pendingDetailPaths.remove(pendingKey, pendingPath)
            }
            val rawRelated = dedupRelated(detail.relatedStatic, merged.id, RELATED_MAX_POOL)
            val related = coverResolver?.let { resolver ->
                runCatchingCancellable { resolver.applyCachedCovers(rawRelated) }.getOrNull()
            } ?: rawRelated
            pageCacheStore.putDetail(merged.id, merged, related, merged.siteId)
            DetailResult.Success(merged, related)
        } else {
            val error = AppError(AppErrorKind.PARSE, detailMessage = "详情页面结构未匹配到视频信息")
            DiagnosticsMetrics.recordLoadFailure(error, siteId = siteId, videoId = videoId)
            DetailResult.Failure(error, null)
        }
    }

    private fun mergeVideo(base: Video, detail: Video, siteId: String): Video {
        val preferDetailCover = detail.coverUrl.isNotBlank() && !base.isCoverResolvedFromPeer
        return base.copy(
            title = detail.title.ifBlank { base.title },
            code = detail.code.ifBlank { base.code },
            category = detail.category.ifBlank { base.category },
            coverUrl = if (preferDetailCover) detail.coverUrl else base.coverUrl.ifBlank { detail.coverUrl },
            fallbackCoverUrl = detail.fallbackCoverUrl.ifBlank {
                if (base.isCoverResolvedFromPeer) detail.coverUrl.ifBlank { base.fallbackCoverUrl }
                else base.fallbackCoverUrl
            },
            isCoverResolvedFromPeer = base.isCoverResolvedFromPeer || detail.isCoverResolvedFromPeer,
            embedUrl = detail.embedUrl.ifBlank { base.embedUrl },
            synopsis = detail.synopsis.ifBlank { base.synopsis },
            infoRows = detail.infoRows.ifEmpty { base.infoRows },
            year = if (detail.year > 0) detail.year else base.year,
            episodeCount = maxOf(detail.episodeCount, base.episodeCount),
            episodes = detail.episodes.ifEmpty { base.episodes },
            durationText = detail.durationText.ifBlank { base.durationText },
            viewsText = detail.viewsText.ifBlank { base.viewsText },
            views = if (detail.views > 0) detail.views else base.views,
            publishedAgo = detail.publishedAgo.ifBlank { base.publishedAgo },
            sourcePageUrl = detail.sourcePageUrl.ifBlank { base.sourcePageUrl },
            detailPath = detail.detailPath.ifBlank { base.detailPath },
            alternateVersions = detail.alternateVersions,
            siteId = detail.siteId.ifBlank { base.siteId.ifBlank { siteId } }
        )
    }

    private fun normalizeSiteId(siteId: String): String =
        siteId.trim().ifBlank { DEFAULT_SITE_ID }

    private fun pendingKey(siteId: String, videoId: String): String =
        "${normalizeSiteId(siteId)}|$videoId"

    companion object {
        const val RELATED_PAGE_SIZE = 6
        const val RELATED_MAX_POOL = 30
        const val DETAIL_STALE_MS = 24L * 60 * 60_000L
    }
}

fun dedupRelated(videos: List<Video>, currentVideoId: String, limit: Int = 6): List<Video> {
    val seen = LinkedHashSet<String>()
    val result = ArrayList<Video>()
    for (video in videos) {
        if (video.id.isBlank() || video.id == currentVideoId) continue
        if (seen.add(video.id)) result.add(video)
        if (result.size >= limit) break
    }
    return result
}
