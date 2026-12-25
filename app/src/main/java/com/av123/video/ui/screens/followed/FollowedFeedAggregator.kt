package com.av123.video.ui.screens.followed

import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.normalizeActressSitePath
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 单别名路径拉取结果：仅主请求明确 404/410 才视为 NotFound，其余失败均为瞬时故障 */
sealed interface AliasPathFetchOutcome {
    data class Success(
        val videos: List<Video>,
        val finalRelativePath: String? = null,
        val pagination: Pagination? = null
    ) : AliasPathFetchOutcome

    data object NotFound : AliasPathFetchOutcome

    data object TransientError : AliasPathFetchOutcome
}

/** 同站多路径聚合结果（纯数据，供 ViewModel 更新 feed 与触发自愈） */
data class AggregatedFeedResult(
    val videos: List<Video> = emptyList(),
    /** 至少 1 条路径 Success（含空列表的 200 成功） */
    val succeeded: Boolean = false,
    /** 全部路径均为瞬时故障（超时/IO/429/5xx/解析异常等） */
    val allTransientFailed: Boolean = false,
    /** 全部路径均明确 404/410 */
    val allNotFound: Boolean = false,
    /** 明确 404/410 的死链路径（归一化） */
    val deadPaths: List<String> = emptyList(),
    /** 请求路径 -> 最终落地路径（仅路径确实变化时记录） */
    val redirectedPaths: Map<String, String> = emptyMap(),
    /** 首选路径 Success 但为空壳，且存在非空别名时的晋升候选 */
    val nonEmptyPreferredCandidate: String? = null,
    /** 返回 Success 的路径列表（按请求顺序） */
    val successfulPaths: List<String> = emptyList(),
    /** 是否至少有一个返回结果携带了分页信息 */
    val hasAnyPagination: Boolean = false,
    /** 是否仍有下一页可加载 */
    val hasMore: Boolean = false
)

private const val MAX_ALIAS_CONCURRENCY = 2

/**
 * 聚合单创作者在同站的全部存活路径第 1 页：
 * - 路径归一化去重，preferredPath 固定排首位（结果顺序与去重均以首选优先）；
 * - 单创作者内部最多 [MAX_ALIAS_CONCURRENCY] 并发，不依赖外部锁，避免嵌套持锁死锁；
 * - 单路径异常统一归入 [AliasPathFetchOutcome.TransientError]，不中断其余路径；
 * - 视频去重键优先编号归一化结果，编号为空退回 video.id。
 */
internal suspend fun aggregateSiteFeeds(
    paths: List<String>,
    preferredPath: String,
    fetchPath: suspend (path: String) -> AliasPathFetchOutcome
): AggregatedFeedResult {
    val normalizedPreferred = normalizeActressSitePath(preferredPath)
    val orderedPaths = LinkedHashSet<String>().apply {
        if (normalizedPreferred.isNotBlank()) add(normalizedPreferred)
        paths.forEach { raw ->
            val clean = normalizeActressSitePath(raw)
            if (clean.isNotBlank()) add(clean)
        }
    }.toList()
    if (orderedPaths.isEmpty()) return AggregatedFeedResult()

    val aliasSemaphore = Semaphore(MAX_ALIAS_CONCURRENCY)
    val outcomes = coroutineScope {
        orderedPaths.map { path ->
            async {
                aliasSemaphore.withPermit {
                    runCatchingCancellable { fetchPath(path) }
                        .getOrElse { AliasPathFetchOutcome.TransientError }
                }
            }
        }.awaitAll()
    }

    val deadPaths = mutableListOf<String>()
    val redirectedPaths = linkedMapOf<String, String>()
    val successfulPaths = mutableListOf<String>()
    val mergedVideos = mutableListOf<Video>()
    val seenKeys = HashSet<String>()
    var firstNonEmptyAlias: String? = null
    var transientCount = 0
    var hasAnyPagination = false
    var hasMore = false

    orderedPaths.forEachIndexed { index, path ->
        when (val outcome = outcomes[index]) {
            is AliasPathFetchOutcome.Success -> {
                successfulPaths += path
                outcome.pagination?.let { pager ->
                    hasAnyPagination = true
                    if (pager.currentPage < pager.totalPages) hasMore = true
                }
                if (index > 0 && outcome.videos.isNotEmpty() && firstNonEmptyAlias == null) {
                    firstNonEmptyAlias = path
                }
                outcome.videos.forEach { video ->
                    val key = videoDedupKey(video)
                    if (seenKeys.add(key)) mergedVideos += video
                }
                val finalPath = normalizeActressSitePath(outcome.finalRelativePath.orEmpty())
                if (finalPath.isNotBlank() && finalPath != path) {
                    redirectedPaths[path] = finalPath
                }
            }
            AliasPathFetchOutcome.NotFound -> deadPaths += path
            AliasPathFetchOutcome.TransientError -> transientCount += 1
        }
    }

    val preferredSuccess = if (normalizedPreferred.isNotBlank()) {
        outcomes.first() as? AliasPathFetchOutcome.Success
    } else {
        null
    }
    val nonEmptyPreferredCandidate = if (preferredSuccess != null && preferredSuccess.videos.isEmpty()) {
        firstNonEmptyAlias
    } else {
        null
    }

    return AggregatedFeedResult(
        videos = mergedVideos,
        succeeded = successfulPaths.isNotEmpty(),
        allTransientFailed = transientCount == orderedPaths.size,
        allNotFound = deadPaths.size == orderedPaths.size,
        deadPaths = deadPaths,
        redirectedPaths = redirectedPaths,
        nonEmptyPreferredCandidate = nonEmptyPreferredCandidate,
        successfulPaths = successfulPaths,
        hasAnyPagination = hasAnyPagination,
        hasMore = hasMore
    )
}

/** 合并既有视频列表与新页视频，按编号/ID 去重并保持原顺序 */
internal fun mergeUniqueVideos(existing: List<Video>, incoming: List<Video>): List<Video> {
    if (incoming.isEmpty()) return existing
    val seen = existing.mapTo(HashSet()) { videoDedupKey(it) }
    val result = ArrayList<Video>(existing.size + incoming.size)
    result.addAll(existing)
    incoming.forEach { video ->
        if (seen.add(videoDedupKey(video))) result += video
    }
    return result
}

/** 「全部更新」聚合视频项：携带来源创作者，便于卡片标注归属 */
internal data class FollowedUpdateVideo(
    val actress: FollowedActress,
    val video: Video
)

/**
 * 汇总当前分组内所有未读更新的视频列表：
 * - 会话内刷新过且有精确新增差异时优先使用新增列表；
 * - 进程重启后仅保留持久化红点时兜底取该创作者最新缓存的前 [fallbackPerUnread] 条。
 */
internal fun buildAllUpdatesFeed(
    actresses: List<FollowedActress>,
    feeds: Map<String, ActressFeedState>,
    newVideosByPath: Map<String, List<Video>>,
    fallbackPerUnread: Int = 4
): List<FollowedUpdateVideo> {
    val result = mutableListOf<FollowedUpdateVideo>()
    val seenKeys = HashSet<String>()
    actresses.forEach { actress ->
        if (!actress.hasUnreadUpdate) return@forEach
        val recorded = newVideosByPath[actress.path]
        val sourceVideos = if (!recorded.isNullOrEmpty()) {
            recorded
        } else {
            feeds[actress.path]?.videos.orEmpty().take(fallbackPerUnread)
        }
        sourceVideos.forEach { video ->
            val key = videoDedupKey(video)
            if (seenKeys.add(key)) {
                result += FollowedUpdateVideo(actress = actress, video = video)
            }
        }
    }
    return result
}

internal fun videoDedupKey(video: Video): String {
    val normalized = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
    return normalized.ifBlank { video.id }
}
