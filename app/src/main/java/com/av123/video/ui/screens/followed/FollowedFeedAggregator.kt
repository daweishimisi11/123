package com.av123.video.ui.screens.followed

import com.av123.video.data.model.Video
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
        val finalRelativePath: String? = null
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
    val successfulPaths: List<String> = emptyList()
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

    orderedPaths.forEachIndexed { index, path ->
        when (val outcome = outcomes[index]) {
            is AliasPathFetchOutcome.Success -> {
                successfulPaths += path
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
        successfulPaths = successfulPaths
    )
}

private fun videoDedupKey(video: Video): String {
    val normalized = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
    return normalized.ifBlank { video.id }
}
