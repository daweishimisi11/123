package com.av123.video.data.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.diagnostics.DiagnosticStage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.HttpClient
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.source.GuruWrongIpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 独立 MP4 整片离线下载管理器（不做按时间段下载）：
 * - 存储于独立的 `filesDir/offline-mp4/`，与 HLS `exo-media` / `offline-media` 彻底隔离，
 *   不受自动缓存配额淘汰与一键清理影响；
 * - 支持单线程整片 Range 下载与可选多线程分片并发下载（`2/4/8/16/32`），
 *   多线程前先单次探测并预解析 302 最终 CDN 直链，避免各线程重复卡在慢速重定向；
 * - 索引持久化为 `mp4-downloads-index.json`，进程被杀重启后自动将中断任务恢复为 `PAUSED`
 *   并以磁盘 `.part` / `.part.{index}` 真实字节数精确对账；
 * - 任一分片遇普通 `403` 时由协调器 single-flight 统一刷新一次 `kt_acctoken` / `v-acctoken` / 302 地址，
 *   避免多线程并发风暴重拉详情；遇 `403 'Wrong IP'` 立即熔断全任务并保留已下分片；
 * - 服务端不支持 Range 或返回 `200` 时自动降级回单线程整片下载。
 */
class Mp4DownloadManager(
    baseDir: File,
    private val scope: CoroutineScope,
    private val httpClient: OkHttpClient,
    private val headerRouter: (String) -> Map<String, String> = { emptyMap() },
    private val defaultUserAgent: String = HttpClient.DEFAULT_USER_AGENT,
    private val sourceResolver: (suspend (Video, episodeIndex: Int) -> PlaybackSource?)? = null,
    private val isVideoPlaybackActive: (String) -> Boolean = { false },
    private val onPrepareOfflineAssets: (suspend (Video, Int) -> Unit)? = null,
    private val onRevisionChanged: () -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onErrorDiagnostic: ((Mp4DownloadEntry, Throwable, Int?, String, String) -> Unit)? = null,
    private val minMultiThreadFileBytes: Long = DEFAULT_MIN_MP4_SEGMENT_BYTES * 2L,
    private val minSegmentBytes: Long = DEFAULT_MIN_MP4_SEGMENT_BYTES,
    private val onlineCacheBridge: Mp4OnlineCacheBridge? = null
) {
    private class ActiveHandle(
        val key: String,
        val generation: Long
    ) {
        val jobRef = AtomicReference<Job?>(null)
        val activeCalls: MutableSet<Call> = ConcurrentHashMap.newKeySet()

        @Volatile
        var detached: Boolean = false

        fun cancelAllCalls() {
            val snapshot = activeCalls.toList()
            snapshot.forEach { runCatching { it.cancel() } }
        }
    }

    private data class ResolvedTarget(
        val url: String,
        val headers: Map<String, String>,
        val totalBytes: Long,
        val supportsRange: Boolean,
        val generation: Long
    )

    private sealed interface ProbeResult {
        data class Ready(val target: ResolvedTarget) : ProbeResult
        data object RetryFreshSource : ProbeResult
        data class Failed(
            val message: String,
            val httpCode: Int? = null,
            val url: String = "",
            val snippet: String = ""
        ) : ProbeResult
    }

    private sealed interface AttemptResult {
        data object Completed : AttemptResult
        data class RetryFreshSource(val reason: String) : AttemptResult
        data class RetryFromZero(val reason: String) : AttemptResult
        data class Failed(
            val message: String,
            val httpCode: Int? = null,
            val url: String = "",
            val snippet: String = ""
        ) : AttemptResult
    }

    private sealed interface SegmentedRunResult {
        data class Completed(val segments: List<Mp4SegmentState>, val totalBytes: Long) : SegmentedRunResult
        data class FallbackSingleThread(val reason: String) : SegmentedRunResult
        data class Failed(
            val message: String,
            val httpCode: Int? = null,
            val url: String = "",
            val snippet: String = ""
        ) : SegmentedRunResult
    }

    private sealed interface SegmentAttemptResult {
        data object Completed : SegmentAttemptResult
        data class RetryWithRefreshedSource(val failedGeneration: Long, val reason: String) : SegmentAttemptResult
        data class FallbackSingleThread(val reason: String) : SegmentAttemptResult
        data class Failed(
            val message: String,
            val httpCode: Int? = null,
            val url: String = "",
            val snippet: String = ""
        ) : SegmentAttemptResult
    }

    private val store = Mp4DownloadStore(baseDir)
    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val activeHandles = ConcurrentHashMap<String, ActiveHandle>()
    private val entriesMap = ConcurrentHashMap<String, Mp4DownloadEntry>()

    private val _tasks = MutableStateFlow<Map<String, OfflineDownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, OfflineDownloadTask>> = _tasks.asStateFlow()

    private val _progressRevision = MutableStateFlow(0L)
    val progressRevision: StateFlow<Long> = _progressRevision.asStateFlow()

    init {
        val initialEntries = store.loadReconciled()
        initialEntries.forEach { entry -> entriesMap[entry.taskKey] = entry }
        publishTasksLocked()
    }

    fun startDownload(
        video: Video,
        episodeIndex: Int,
        source: PlaybackSource? = null,
        threadCount: Int = 1
    ) {
        if (video.id.isBlank()) return
        val normalizedSite = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val storageId = MediaStorageKeys.storageKey(normalizedSite, video.id)
        val safeEp = episodeIndex.coerceAtLeast(0)
        val key = OfflineDownloadManager.taskKey(storageId, safeEp)
        val existing = entriesMap[key]
        if (existing?.status == OfflineDownloadStatus.COMPLETED &&
            store.finalFileOf(existing.fileName).let { it.isFile && it.length() > 0L }
        ) {
            return
        }
        val safeThreads = threadCount.coerceAtLeast(1)
        val fileName = existing?.fileName?.takeIf { it.isNotBlank() } ?: buildMp4FileName(key)
        val existingSegments = existing?.segments.orEmpty()
        val diskBytes = if (existingSegments.isNotEmpty() && existing != null) {
            store.currentDiskBytes(existing)
        } else {
            store.partFileOf(fileName).let { if (it.isFile) it.length() else 0L }
        }
        val epLabel = video.episodes.getOrNull(safeEp)?.name.orEmpty().ifBlank {
            existing?.episodeLabel.orEmpty()
        }
        val entry = Mp4DownloadEntry(
            taskKey = key,
            videoId = storageId,
            rawVideoId = video.id,
            siteId = normalizedSite,
            episodeIndex = safeEp,
            episodeLabel = epLabel,
            episodeCount = maxOf(video.episodes.size, video.episodeCount, safeEp + 1),
            title = video.title.ifBlank { existing?.title ?: video.id },
            code = video.code.ifBlank { existing?.code.orEmpty() },
            coverUrl = video.coverUrl.ifBlank { existing?.coverUrl.orEmpty() },
            fallbackCoverUrl = video.fallbackCoverUrl.ifBlank { existing?.fallbackCoverUrl.orEmpty() },
            isManualCover = video.isManualCover || (existing?.isManualCover == true),
            sourcePageUrl = video.sourcePageUrl.ifBlank { existing?.sourcePageUrl.orEmpty() },
            detailPath = video.detailPath.ifBlank { existing?.detailPath.orEmpty() },
            fileName = fileName,
            totalBytes = existing?.totalBytes ?: -1L,
            downloadedBytes = diskBytes,
            status = OfflineDownloadStatus.DOWNLOADING,
            errorMessage = null,
            updatedAtMs = System.currentTimeMillis(),
            createdAtMs = existing?.let {
                if (it.createdAtMs > 0L) it.createdAtMs else it.updatedAtMs
            } ?: System.currentTimeMillis(),
            durationText = video.durationText.ifBlank { existing?.durationText.orEmpty() },
            threadCount = safeThreads,
            segments = existingSegments
        )
        launchDownload(entry, video, source, requestedThreads = safeThreads)
    }

    fun pauseDownload(storageKey: String, episodeIndex: Int) {
        val key = OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))
        val shouldPersist: Boolean
        synchronized(lock) {
            val handle = activeHandles[key]
            if (handle != null) {
                handle.detached = true
                handle.cancelAllCalls()
                handle.jobRef.get()?.cancel()
            }
            val current = entriesMap[key] ?: return
            if (current.status == OfflineDownloadStatus.DOWNLOADING) {
                val reconciledSegments = if (current.segments.isNotEmpty()) {
                    reconcileSegmentsFromDisk(current)
                } else {
                    emptyList()
                }
                val diskBytes = if (reconciledSegments.isNotEmpty()) {
                    reconciledSegments.sumOf { it.downloaded }
                } else {
                    store.partFileOf(current.fileName)
                        .let { if (it.isFile) it.length() else current.downloadedBytes }
                }
                entriesMap[key] = current.copy(
                    status = OfflineDownloadStatus.PAUSED,
                    downloadedBytes = diskBytes,
                    segments = reconciledSegments,
                    updatedAtMs = System.currentTimeMillis()
                )
                publishTasksLocked()
                shouldPersist = true
            } else {
                shouldPersist = false
            }
        }
        if (shouldPersist) {
            persistEntries()
            onRevisionChanged()
        }
    }

    fun pauseAllActive() {
        entriesMap.values
            .filter { it.status == OfflineDownloadStatus.DOWNLOADING }
            .forEach { entry -> pauseDownload(entry.videoId, entry.episodeIndex) }
    }

    fun resumeDownload(
        storageKey: String,
        episodeIndex: Int,
        fallbackSource: PlaybackSource? = null,
        threadCount: Int? = null
    ): Boolean {
        val key = OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))
        val current = entriesMap[key] ?: return false
        if (current.status == OfflineDownloadStatus.COMPLETED) return false
        if (current.status == OfflineDownloadStatus.DOWNLOADING && activeHandles[key]?.detached == false) {
            return true
        }
        val effectiveThreads = (threadCount ?: current.threadCount).coerceAtLeast(1)
        val reconciledSegments = if (current.segments.isNotEmpty()) {
            reconcileSegmentsFromDisk(current)
        } else {
            emptyList()
        }
        val diskBytes = if (reconciledSegments.isNotEmpty()) {
            reconciledSegments.sumOf { it.downloaded }
        } else {
            store.partFileOf(current.fileName).let { if (it.isFile) it.length() else 0L }
        }
        val next = current.copy(
            status = OfflineDownloadStatus.DOWNLOADING,
            downloadedBytes = diskBytes,
            errorMessage = null,
            threadCount = effectiveThreads,
            segments = reconciledSegments,
            updatedAtMs = System.currentTimeMillis()
        )
        launchDownload(next, next.toVideoSnapshot(), fallbackSource, requestedThreads = effectiveThreads)
        return true
    }

    fun cancelDownload(storageKey: String, episodeIndex: Int) {
        val key = OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))
        val removedFileName: String?
        synchronized(lock) {
            val handle = activeHandles.remove(key)
            if (handle != null) {
                handle.detached = true
                handle.cancelAllCalls()
                handle.jobRef.get()?.cancel()
            }
            removedFileName = entriesMap.remove(key)?.fileName
            publishTasksLocked()
        }
        if (removedFileName != null) {
            store.deleteFiles(removedFileName)
            persistEntries()
            onRevisionChanged()
        }
    }

    /** 删除已完成或未完成的 MP4 下载条目；若该视频正在播放则拒绝删除并返回 `false` */
    fun deleteDownload(storageKey: String, episodeIndex: Int? = null): Boolean {
        if (isVideoPlaybackActive(storageKey)) return false
        val targetKeys = if (episodeIndex != null) {
            val k = OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))
            if (entriesMap.containsKey(k)) listOf(k) else emptyList()
        } else {
            val prefix = "$storageKey#"
            entriesMap.keys.filter { it.startsWith(prefix) }
        }
        if (targetKeys.isEmpty()) return false
        val filesToDelete = ArrayList<String>(targetKeys.size)
        synchronized(lock) {
            for (key in targetKeys) {
                val handle = activeHandles.remove(key)
                if (handle != null) {
                    handle.detached = true
                    handle.cancelAllCalls()
                    handle.jobRef.get()?.cancel()
                }
                entriesMap.remove(key)?.fileName?.let { filesToDelete += it }
            }
            publishTasksLocked()
        }
        filesToDelete.forEach { store.deleteFiles(it) }
        persistEntries()
        onRevisionChanged()
        return true
    }

    fun hasEntry(storageKey: String, episodeIndex: Int? = null): Boolean {
        if (episodeIndex != null) {
            return entriesMap.containsKey(OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0)))
        }
        val prefix = "$storageKey#"
        return entriesMap.keys.any { it.startsWith(prefix) }
    }

    fun getEntry(storageKey: String, episodeIndex: Int): Mp4DownloadEntry? =
        entriesMap[OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))]

    fun getCompletedFile(storageKey: String, episodeIndex: Int): File? {
        val entry = getEntry(storageKey, episodeIndex) ?: return null
        if (entry.status != OfflineDownloadStatus.COMPLETED) return null
        val file = store.finalFileOf(entry.fileName)
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun getCompletedPlaybackSource(storageKey: String, episodeIndex: Int): PlaybackSource? {
        val file = getCompletedFile(storageKey, episodeIndex) ?: return null
        val rawUri = file.toURI().toString()
        val canonicalUri = if (rawUri.startsWith("file:/") && !rawUri.startsWith("file://")) {
            "file:///" + rawUri.removePrefix("file:/")
        } else {
            rawUri
        }
        return PlaybackSource(url = canonicalUri)
    }

    /** 返回该视频任意已完成离线下载的 MP4 条目（优先最新更新时间），供断网兜底打开详情页 */
    fun getAnyCompletedEntry(storageKey: String): Mp4DownloadEntry? {
        val prefix = "$storageKey#"
        return entriesMap.values
            .filter {
                it.taskKey.startsWith(prefix) &&
                    it.status == OfflineDownloadStatus.COMPLETED &&
                    store.finalFileOf(it.fileName).let { f -> f.isFile && f.length() > 0L }
            }
            .maxByOrNull { it.updatedAtMs }
    }

    fun listCompletedAsCachedMedia(): List<CachedVideoMedia> =
        entriesMap.values
            .filter { it.status == OfflineDownloadStatus.COMPLETED }
            .mapNotNull { entry ->
                val file = store.finalFileOf(entry.fileName)
                if (!file.isFile || file.length() <= 0L) null
                else entry.toCachedVideoMedia(actualBytes = file.length())
            }
            .sortedByDescending { it.lastCachedAt }

    fun completedUsage(): Pair<Long, Int> {
        var totalBytes = 0L
        var count = 0
        for (entry in entriesMap.values) {
            if (entry.status != OfflineDownloadStatus.COMPLETED) continue
            val file = store.finalFileOf(entry.fileName)
            if (file.isFile && file.length() > 0L) {
                totalBytes += file.length()
                count++
            }
        }
        return totalBytes to count
    }

    private fun launchDownload(
        initialEntry: Mp4DownloadEntry,
        video: Video,
        initialSource: PlaybackSource?,
        requestedThreads: Int
    ) {
        val handle: ActiveHandle
        val previous: ActiveHandle?
        synchronized(lock) {
            handle = ActiveHandle(initialEntry.taskKey, generation.incrementAndGet())
            previous = activeHandles.put(initialEntry.taskKey, handle)
            entriesMap[initialEntry.taskKey] = initialEntry
            publishTasksLocked()
            previous?.detached = true
            previous?.cancelAllCalls()
            previous?.jobRef?.get()?.cancel()
            val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                runDownloadCoordinator(handle, previous, initialEntry, video, initialSource, requestedThreads)
            }
            handle.jobRef.set(job)
            job.start()
        }
        persistEntries()
        onRevisionChanged()
    }

    private suspend fun runDownloadCoordinator(
        handle: ActiveHandle,
        previous: ActiveHandle?,
        initialEntry: Mp4DownloadEntry,
        video: Video,
        initialSource: PlaybackSource?,
        requestedThreads: Int
    ) {
        try {
            previous?.jobRef?.get()?.join()
            if (!isCurrent(handle)) return
            store.ensureBaseDir()
            runCatching { onPrepareOfflineAssets?.invoke(video, initialEntry.episodeIndex) }

            var activeSource = initialSource?.takeIf { it.url.isNotBlank() }
                ?: resolveFreshSourceOrReport(handle, initialEntry, video)
                ?: return

            val existingSinglePartLen = store.partFileOf(initialEntry.fileName)
                .let { if (it.isFile) it.length() else 0L }
            val hasExistingSegments = initialEntry.segments.isNotEmpty()
            val hasPotentialOnlineCache = if (onlineCacheBridge != null &&
                !hasExistingSegments &&
                existingSinglePartLen <= 0L
            ) {
                val key = onlineCacheBridge.cacheKeyFor(activeSource.url, video, initialEntry.episodeIndex)
                key.isNotBlank() && onlineCacheBridge.hasPotentialCache(key)
            } else {
                false
            }
            val shouldAttemptSegmented = hasExistingSegments ||
                (requestedThreads > 1 && existingSinglePartLen <= 0L) ||
                hasPotentialOnlineCache

            if (shouldAttemptSegmented) {
                when (val segResult = runSegmentedFlow(handle, initialEntry, video, activeSource, requestedThreads)) {
                    is SegmentedRunResult.Completed -> {
                        markSegmentedCompleted(handle, segResult.segments, segResult.totalBytes)
                        return
                    }
                    is SegmentedRunResult.Failed -> {
                        markFailed(handle, segResult.message, segResult.httpCode, segResult.url, segResult.snippet)
                        return
                    }
                    is SegmentedRunResult.FallbackSingleThread -> {
                        if (!isCurrent(handle)) return
                        store.deleteSegmentPartFiles(initialEntry.fileName)
                        updateEntry(handle) { cur ->
                            cur.copy(
                                threadCount = 1,
                                segments = emptyList(),
                                downloadedBytes = 0L
                            )
                        }
                        persistEntries()
                        // 降级后重新走单线程整片下载
                    }
                }
            } else if (initialEntry.threadCount != 1) {
                updateEntry(handle) { it.copy(threadCount = 1) }
            }

            runSingleThreadLoop(handle, initialEntry, video, activeSource)
        } catch (ce: CancellationException) {
            throw ce
        } catch (wrongIp: GuruWrongIpException) {
            markFailed(handle, MP4_WRONG_IP_MESSAGE, 403, wrongIp.url, "Wrong IP")
        } catch (t: Throwable) {
            if (!isCurrent(handle)) return
            val appErr = AppError.from(t)
            markFailed(
                handle = handle,
                message = appErr.detailMessage ?: t.message ?: "下载失败",
                httpCode = appErr.httpCode,
                url = appErr.requestUrl ?: initialSource?.url.orEmpty(),
                snippet = appErr.responseSnippet.orEmpty(),
                cause = t
            )
        } finally {
            synchronized(lock) {
                activeHandles.remove(handle.key, handle)
            }
        }
    }

    private suspend fun runSegmentedFlow(
        handle: ActiveHandle,
        initialEntry: Mp4DownloadEntry,
        video: Video,
        initialSource: PlaybackSource,
        requestedThreads: Int
    ): SegmentedRunResult {
        var sourceGen = 0L
        var refreshesUsed = 0
        var activeSource = initialSource

        // 1. 主协调器先执行一次轻量 Range 探测（0-0）并预解析 302 最终 CDN 直链
        var target: ResolvedTarget? = null
        var probeAttempts = 0
        while (isCurrent(handle) && target == null) {
            probeAttempts++
            val probe = try {
                probeSourceAndResolveRedirect(handle, activeSource, sourceGen)
            } catch (ce: CancellationException) {
                throw ce
            } catch (ioe: IOException) {
                if (!isCurrent(handle)) throw CancellationException("MP4 下载已暂停或取消", ioe)
                if (probeAttempts <= MAX_PROBE_IO_RETRIES) {
                    delay(IO_RETRY_BACKOFFS_MS[(probeAttempts - 1).coerceAtMost(IO_RETRY_BACKOFFS_MS.lastIndex)])
                    continue
                }
                throw ioe
            }
            when (probe) {
                is ProbeResult.Ready -> target = probe.target
                ProbeResult.RetryFreshSource -> {
                    if (refreshesUsed >= MAX_403_REFRESHES || sourceResolver == null) {
                        return SegmentedRunResult.Failed("播放授权已失效（HTTP 403）", 403, activeSource.url)
                    }
                    refreshesUsed++
                    val fresh = resolveFreshSourceOrThrow(handle, initialEntry, video)
                        ?: return SegmentedRunResult.Failed("无法获取最新 MP4 播放地址", null, initialEntry.sourcePageUrl)
                    activeSource = fresh
                    sourceGen++
                }
                is ProbeResult.Failed -> {
                    return SegmentedRunResult.Failed(probe.message, probe.httpCode, probe.url, probe.snippet)
                }
            }
        }
        val initialTarget = target ?: return SegmentedRunResult.FallbackSingleThread("任务已取消")

        val hasExistingSegments = initialEntry.segments.isNotEmpty()
        if (!initialTarget.supportsRange || initialTarget.totalBytes <= 0L) {
            return SegmentedRunResult.FallbackSingleThread("服务端不支持 Range 分片下载")
        }

        // 若续传前持久化 totalBytes 与新探测结果不一致，说明远端文件变更，需重置分片
        val plannedSegments = if (hasExistingSegments &&
            (initialEntry.totalBytes <= 0L || initialEntry.totalBytes == initialTarget.totalBytes)
        ) {
            reconcileSegmentsFromDisk(initialEntry.copy(totalBytes = initialTarget.totalBytes))
        } else {
            if (hasExistingSegments) {
                store.deleteSegmentPartFiles(initialEntry.fileName)
            }
            // 在线 MP4 缓存复用：按 cacheKey + totalLength 精确匹配，命中的连续区间直接拷贝进 .part.{index}
            val cacheMatch = if (onlineCacheBridge != null) {
                val candidateUrls = listOf(activeSource.url, initialTarget.url).distinct()
                candidateUrls.firstNotNullOfOrNull { candidateUrl ->
                    val cacheKey = onlineCacheBridge.cacheKeyFor(candidateUrl, video, initialEntry.episodeIndex)
                    val intervals = if (cacheKey.isNotBlank()) {
                        onlineCacheBridge.cachedContiguousIntervals(cacheKey, initialTarget.totalBytes)
                    } else {
                        emptyList()
                    }
                    if (intervals.isNotEmpty()) cacheKey to intervals else null
                }
            } else {
                null
            }

            if (cacheMatch != null) {
                val (matchedKey, cachedIntervals) = cacheMatch
                val (rawSegments, cachedIndices) = planMp4SegmentsWithCache(
                    totalBytes = initialTarget.totalBytes,
                    requestedThreads = requestedThreads,
                    cachedIntervals = cachedIntervals,
                    minSegmentBytes = minSegmentBytes
                )
                if (rawSegments.isEmpty()) {
                    return SegmentedRunResult.FallbackSingleThread("无法规划复用分片")
                }
                rawSegments.map { seg ->
                    if (seg.index in cachedIndices && onlineCacheBridge != null) {
                        val destFile = store.segmentPartFileOf(initialEntry.fileName, seg.index)
                        val copied = onlineCacheBridge.copyRangeToFile(
                            cacheKey = matchedKey,
                            expectedTotalLength = initialTarget.totalBytes,
                            start = seg.start,
                            endExclusive = seg.end + 1L,
                            destFile = destFile
                        )
                        if (copied) {
                            seg.copy(downloaded = seg.totalBytes, completed = true)
                        } else {
                            seg
                        }
                    } else {
                        seg
                    }
                }
            } else {
                if (requestedThreads <= 1 || initialTarget.totalBytes < minMultiThreadFileBytes) {
                    return SegmentedRunResult.FallbackSingleThread("文件较小，自动切换为单线程")
                }
                val created = planMp4Segments(
                    totalBytes = initialTarget.totalBytes,
                    requestedThreads = requestedThreads,
                    minSegmentBytes = minSegmentBytes
                )
                if (created.size <= 1) {
                    return SegmentedRunResult.FallbackSingleThread("文件较小，自动切换为单线程")
                }
                created
            }
        }

        val concurrency = requestedThreads.coerceIn(1, plannedSegments.size)
        val totalBytes = initialTarget.totalBytes
        val segmentStates = Array(plannedSegments.size) { plannedSegments[it] }
        val stateLock = Any()
        val refreshMutex = Mutex()
        val targetRef = AtomicReference(initialTarget)
        val fatalRef = AtomicReference<SegmentedRunResult?>(null)
        val fallbackFlag = AtomicBoolean(false)
        val lastNotifyMs = AtomicLong(0L)
        val lastPersistMs = AtomicLong(System.currentTimeMillis())
        val bytesSincePersist = AtomicLong(0L)
        val pendingCount = AtomicInteger(plannedSegments.count { !it.completed })

        fun snapshotSegments(): List<Mp4SegmentState> = synchronized(stateLock) {
            segmentStates.toList()
        }

        fun publishProgress(force: Boolean, deltaBytes: Long = 0L) {
            val now = System.currentTimeMillis()
            val accumulated = bytesSincePersist.addAndGet(deltaBytes)
            val prevNotify = lastNotifyMs.get()
            if (force || now - prevNotify >= PROGRESS_NOTIFY_THROTTLE_MS) {
                if (force || lastNotifyMs.compareAndSet(prevNotify, now)) {
                    val segs = snapshotSegments()
                    val downloaded = segs.sumOf { it.downloaded }
                    updateEntry(handle) { cur ->
                        cur.copy(
                            downloadedBytes = downloaded,
                            totalBytes = totalBytes,
                            threadCount = concurrency,
                            segments = segs
                        )
                    }
                    _progressRevision.update { it + 1L }
                }
            }
            val prevPersist = lastPersistMs.get()
            if (force ||
                now - prevPersist >= INDEX_PERSIST_INTERVAL_MS ||
                accumulated >= INDEX_PERSIST_BYTES_THRESHOLD
            ) {
                if (force || lastPersistMs.compareAndSet(prevPersist, now)) {
                    bytesSincePersist.set(0L)
                    persistEntries()
                }
            }
        }

        updateEntry(handle) { cur ->
            cur.copy(
                downloadedBytes = plannedSegments.sumOf { it.downloaded },
                totalBytes = totalBytes,
                threadCount = concurrency,
                segments = plannedSegments
            )
        }
        persistEntries()

        if (pendingCount.get() == 0) {
            return SegmentedRunResult.Completed(snapshotSegments(), totalBytes)
        }

        // single-flight 刷新 token 与 302 直链，避免多线程同时风暴重拉详情
        suspend fun refreshSourceSingleFlight(failedGeneration: Long): ResolvedTarget? {
            // 已触发 Wrong IP / 降级 / 失败熔断时不再重拉播放源：
            // 其余分片在途请求被 cancelAllCalls() 取消后可能读到空响应片段而被误判为普通 403。
            if (fatalRef.get() != null || fallbackFlag.get()) return null
            return refreshMutex.withLock {
                if (fatalRef.get() != null || fallbackFlag.get()) return@withLock null
                val current = targetRef.get()
                if (current.generation > failedGeneration) {
                    return@withLock current
                }
                if (refreshesUsed >= MAX_403_REFRESHES || sourceResolver == null) {
                    return@withLock null
                }
                refreshesUsed++
                val fresh = resolveFreshSourceOrThrow(handle, initialEntry, video)
                    ?: return@withLock null
                val nextGen = current.generation + 1L
                when (val probe = probeSourceAndResolveRedirect(handle, fresh, nextGen)) {
                    is ProbeResult.Ready -> {
                        if (!probe.target.supportsRange || probe.target.totalBytes != totalBytes) {
                            fallbackFlag.set(true)
                            fatalRef.compareAndSet(
                                null,
                                SegmentedRunResult.FallbackSingleThread("刷新地址后远端不支持 Range 或文件长度变更")
                            )
                            handle.cancelAllCalls()
                            return@withLock null
                        }
                        targetRef.set(probe.target)
                        probe.target
                    }
                    ProbeResult.RetryFreshSource -> null
                    is ProbeResult.Failed -> {
                        fatalRef.compareAndSet(
                            null,
                            SegmentedRunResult.Failed(probe.message, probe.httpCode, probe.url, probe.snippet)
                        )
                        handle.cancelAllCalls()
                        null
                    }
                }
            }
        }

        val semaphore = Semaphore(concurrency)
        coroutineScope {
            plannedSegments
                .filter { !it.completed }
                .map { seg ->
                    async(dispatcher) {
                        semaphore.withPermit {
                            if (!isCurrent(handle) || fatalRef.get() != null || fallbackFlag.get()) {
                                return@withPermit
                            }
                            var consecutiveIoRetries = 0
                            var totalIoRetries = 0
                            while (isCurrent(handle) && fatalRef.get() == null && !fallbackFlag.get()) {
                                currentCoroutineContext().ensureActive()
                                val currentSeg = synchronized(stateLock) { segmentStates[seg.index] }
                                if (currentSeg.completed) return@withPermit
                                val segFile = store.segmentPartFileOf(initialEntry.fileName, seg.index)
                                val beforeBytes = if (segFile.isFile) segFile.length().coerceIn(0L, currentSeg.totalBytes) else 0L
                                val activeTarget = targetRef.get()

                                val attempt = try {
                                    executeSegmentAttempt(
                                        handle = handle,
                                        segFile = segFile,
                                        segment = currentSeg,
                                        target = activeTarget,
                                        expectedTotalBytes = totalBytes,
                                        onBytesDelta = { newDiskLen, delta ->
                                            synchronized(stateLock) {
                                                val s = segmentStates[seg.index]
                                                segmentStates[seg.index] = s.copy(
                                                    downloaded = newDiskLen.coerceIn(0L, s.totalBytes),
                                                    completed = newDiskLen >= s.totalBytes
                                                )
                                            }
                                            publishProgress(force = false, deltaBytes = delta)
                                        }
                                    )
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (ioe: IOException) {
                                    if (!isCurrent(handle) || fatalRef.get() != null || fallbackFlag.get()) {
                                        return@withPermit
                                    }
                                    val afterBytes = if (segFile.isFile) segFile.length().coerceIn(0L, currentSeg.totalBytes) else 0L
                                    if (afterBytes - beforeBytes >= IO_RETRY_PROGRESS_RESET_BYTES) {
                                        consecutiveIoRetries = 0
                                    }
                                    if (consecutiveIoRetries < MAX_CONSECUTIVE_IO_RETRIES &&
                                        totalIoRetries < MAX_TOTAL_IO_RETRIES
                                    ) {
                                        val backoff = IO_RETRY_BACKOFFS_MS
                                            .getOrElse(consecutiveIoRetries) { IO_RETRY_BACKOFFS_MS.last() }
                                        consecutiveIoRetries++
                                        totalIoRetries++
                                        delay(backoff)
                                        continue
                                    }
                                    fatalRef.compareAndSet(
                                        null,
                                        SegmentedRunResult.Failed(
                                            message = AppError.from(ioe).detailMessage ?: ioe.message ?: "分片下载失败",
                                            url = activeTarget.url
                                        )
                                    )
                                    handle.cancelAllCalls()
                                    return@withPermit
                                }

                                when (attempt) {
                                    SegmentAttemptResult.Completed -> {
                                        synchronized(stateLock) {
                                            val s = segmentStates[seg.index]
                                            segmentStates[seg.index] = s.copy(
                                                downloaded = s.totalBytes,
                                                completed = true
                                            )
                                        }
                                        publishProgress(force = true)
                                        return@withPermit
                                    }
                                    is SegmentAttemptResult.RetryWithRefreshedSource -> {
                                        val refreshed = try {
                                            refreshSourceSingleFlight(attempt.failedGeneration)
                                        } catch (wrongIp: GuruWrongIpException) {
                                            fatalRef.compareAndSet(
                                                null,
                                                SegmentedRunResult.Failed(MP4_WRONG_IP_MESSAGE, 403, wrongIp.url, "Wrong IP")
                                            )
                                            handle.cancelAllCalls()
                                            return@withPermit
                                        }
                                        if (refreshed == null) {
                                            if (!fallbackFlag.get() && fatalRef.get() == null) {
                                                fatalRef.compareAndSet(
                                                    null,
                                                    SegmentedRunResult.Failed(
                                                        message = attempt.reason,
                                                        httpCode = 403,
                                                        url = activeTarget.url
                                                    )
                                                )
                                            }
                                            handle.cancelAllCalls()
                                            return@withPermit
                                        }
                                    }
                                    is SegmentAttemptResult.FallbackSingleThread -> {
                                        fallbackFlag.set(true)
                                        fatalRef.compareAndSet(
                                            null,
                                            SegmentedRunResult.FallbackSingleThread(attempt.reason)
                                        )
                                        handle.cancelAllCalls()
                                        return@withPermit
                                    }
                                    is SegmentAttemptResult.Failed -> {
                                        fatalRef.compareAndSet(
                                            null,
                                            SegmentedRunResult.Failed(
                                                message = attempt.message,
                                                httpCode = attempt.httpCode,
                                                url = attempt.url,
                                                snippet = attempt.snippet
                                            )
                                        )
                                        handle.cancelAllCalls()
                                        return@withPermit
                                    }
                                }
                            }
                        }
                    }
                }
                .awaitAll()
        }

        if (!isCurrent(handle)) {
            throw CancellationException("MP4 下载已暂停或取消")
        }
        fatalRef.get()?.let { return it }
        if (fallbackFlag.get()) {
            return SegmentedRunResult.FallbackSingleThread("服务端中止 Range 支持")
        }

        val finalSegments = snapshotSegments()
        return if (finalSegments.all { it.completed }) {
            SegmentedRunResult.Completed(finalSegments, totalBytes)
        } else {
            SegmentedRunResult.Failed("部分分片未完成，请重试续传")
        }
    }

    private fun probeSourceAndResolveRedirect(
        handle: ActiveHandle,
        source: PlaybackSource,
        generation: Long
    ): ProbeResult {
        val reqBuilder = buildBaseRequest(source.url, source.headers)
        reqBuilder.header("Range", "bytes=0-0")
        val call = httpClient.newCall(reqBuilder.build())
        handle.activeCalls.add(call)
        return try {
            val response = try {
                call.execute()
            } catch (ioe: IOException) {
                // 仅外部暂停/取消（句柄已失效）才按协程取消处理；其他分片触发
                // Wrong IP / 降级 / 失败时会 cancelAllCalls() 取消在途请求，此时必须按普通
                // IOException 交回上层依据 fatalRef/fallbackFlag 收尾，避免整个分段协程被误取消。
                if (!isCurrent(handle)) {
                    throw CancellationException("MP4 下载已暂停或取消", ioe)
                }
                throw ioe
            }
            response.use { resp ->
                val code = resp.code
                val finalUrl = resp.request.url.toString()
                if (code == 403) {
                    val snippet = readBoundedSnippet(resp)
                    return@use if (isMp4WrongIpError(code, snippet)) {
                        ProbeResult.Failed(MP4_WRONG_IP_MESSAGE, 403, finalUrl, snippet)
                    } else {
                        ProbeResult.RetryFreshSource
                    }
                }
                if (code != 200 && code != 206) {
                    val snippet = readBoundedSnippet(resp)
                    return@use ProbeResult.Failed("下载失败（HTTP $code）", code, finalUrl, snippet)
                }
                val resolvedHeaders = buildResolvedHeaders(
                    originalUrl = source.url,
                    resolvedUrl = finalUrl,
                    sourceHeaders = source.headers
                )
                val contentRange = parseContentRangeHeader(resp.header("Content-Range"))
                val totalBytes = when {
                    code == 206 && contentRange != null && contentRange.total > 0L -> contentRange.total
                    code == 200 -> resp.body.contentLength().takeIf { it > 0L } ?: -1L
                    else -> -1L
                }
                val supportsRange = (code == 206 && contentRange != null && totalBytes > 0L)
                ProbeResult.Ready(
                    ResolvedTarget(
                        url = finalUrl,
                        headers = resolvedHeaders,
                        totalBytes = totalBytes,
                        supportsRange = supportsRange,
                        generation = generation
                    )
                )
            }
        } finally {
            handle.activeCalls.remove(call)
        }
    }

    private fun executeSegmentAttempt(
        handle: ActiveHandle,
        segFile: File,
        segment: Mp4SegmentState,
        target: ResolvedTarget,
        expectedTotalBytes: Long,
        onBytesDelta: (newDiskLen: Long, delta: Long) -> Unit
    ): SegmentAttemptResult {
        val rawLen = if (segFile.isFile) segFile.length().coerceAtLeast(0L) else 0L
        val existingLen = if (rawLen > segment.totalBytes) {
            runCatching { segFile.delete() }
            0L
        } else {
            rawLen
        }
        if (existingLen >= segment.totalBytes) {
            return SegmentAttemptResult.Completed
        }
        val reqStart = segment.start + existingLen
        val reqEnd = segment.end
        val reqBuilder = buildBaseRequest(target.url, target.headers)
        reqBuilder.header("Range", "bytes=$reqStart-$reqEnd")
        val call = httpClient.newCall(reqBuilder.build())
        handle.activeCalls.add(call)
        return try {
            val response = try {
                call.execute()
            } catch (ioe: IOException) {
                // 仅外部暂停/取消（句柄已失效）才按协程取消处理；其他分片触发
                // Wrong IP / 降级 / 失败时会 cancelAllCalls() 取消在途请求，此时必须按普通
                // IOException 交回上层依据 fatalRef/fallbackFlag 收尾，避免整个分段协程被误取消。
                if (!isCurrent(handle)) {
                    throw CancellationException("MP4 下载已暂停或取消", ioe)
                }
                throw ioe
            }
            response.use { resp ->
                val code = resp.code
                val finalUrl = resp.request.url.toString()
                if (code == 403) {
                    val snippet = readBoundedSnippet(resp)
                    return@use if (isMp4WrongIpError(code, snippet)) {
                        SegmentAttemptResult.Failed(MP4_WRONG_IP_MESSAGE, 403, finalUrl, snippet)
                    } else {
                        SegmentAttemptResult.RetryWithRefreshedSource(
                            failedGeneration = target.generation,
                            reason = "播放授权已失效（HTTP 403）"
                        )
                    }
                }
                if (code == 200) {
                    return@use SegmentAttemptResult.FallbackSingleThread("服务端忽略 Range 请求（HTTP 200）")
                }
                if (code != 206) {
                    val snippet = readBoundedSnippet(resp)
                    return@use SegmentAttemptResult.Failed("分片下载失败（HTTP $code）", code, finalUrl, snippet)
                }
                val contentRange = parseContentRangeHeader(resp.header("Content-Range"))
                if (contentRange == null || contentRange.start != reqStart) {
                    return@use SegmentAttemptResult.FallbackSingleThread("服务端返回的分片区间不匹配")
                }
                if (contentRange.total > 0L && contentRange.total != expectedTotalBytes) {
                    return@use SegmentAttemptResult.FallbackSingleThread("远端文件总长度发生变化")
                }

                var written = existingLen
                val buffer = ByteArray(STREAM_BUFFER_SIZE_BYTES)
                resp.body.byteStream().use { input ->
                    FileOutputStream(segFile, existingLen > 0L).use { output ->
                        while (written < segment.totalBytes) {
                            if (!isCurrent(handle)) {
                                output.flush()
                                throw CancellationException("MP4 下载已暂停或取消")
                            }
                            val remaining = (segment.totalBytes - written).coerceAtMost(buffer.size.toLong()).toInt()
                            val read = input.read(buffer, 0, remaining)
                            if (read == -1) break
                            if (read == 0) continue
                            output.write(buffer, 0, read)
                            written += read.toLong()
                            onBytesDelta(written, read.toLong())
                        }
                        output.flush()
                    }
                }
                if (written < segment.totalBytes) {
                    throw IOException("分片提前结束（$written/${segment.totalBytes} B）")
                }
                SegmentAttemptResult.Completed
            }
        } finally {
            handle.activeCalls.remove(call)
        }
    }

    private suspend fun runSingleThreadLoop(
        handle: ActiveHandle,
        initialEntry: Mp4DownloadEntry,
        video: Video,
        initialSource: PlaybackSource
    ) {
        var activeSource = initialSource
        var refreshed403Once = false
        var resetFromZeroOnce = false
        var consecutiveIoRetries = 0
        var totalIoRetries = 0

        while (isCurrent(handle)) {
            currentCoroutineContext().ensureActive()
            val beforeBytes = store.partFileOf(initialEntry.fileName)
                .let { if (it.isFile) it.length() else 0L }
            val result = try {
                executeSingleThreadAttempt(handle, initialEntry.taskKey, activeSource)
            } catch (ce: CancellationException) {
                throw ce
            } catch (ioe: IOException) {
                if (!isCurrent(handle)) throw CancellationException("MP4 下载已暂停或取消", ioe)
                val afterBytes = store.partFileOf(initialEntry.fileName)
                    .let { if (it.isFile) it.length() else 0L }
                if (afterBytes - beforeBytes >= IO_RETRY_PROGRESS_RESET_BYTES) {
                    consecutiveIoRetries = 0
                }
                if (consecutiveIoRetries < MAX_CONSECUTIVE_IO_RETRIES &&
                    totalIoRetries < MAX_TOTAL_IO_RETRIES
                ) {
                    val backoffMs = IO_RETRY_BACKOFFS_MS
                        .getOrElse(consecutiveIoRetries) { IO_RETRY_BACKOFFS_MS.last() }
                    consecutiveIoRetries++
                    totalIoRetries++
                    delay(backoffMs)
                    continue
                }
                throw ioe
            }
            when (result) {
                AttemptResult.Completed -> {
                    markSingleThreadCompleted(handle)
                    return
                }
                is AttemptResult.RetryFreshSource -> {
                    if (refreshed403Once || sourceResolver == null) {
                        markFailed(handle, result.reason, null, activeSource.url, "")
                        return
                    }
                    refreshed403Once = true
                    activeSource = resolveFreshSourceOrReport(handle, initialEntry, video) ?: return
                }
                is AttemptResult.RetryFromZero -> {
                    if (resetFromZeroOnce) {
                        markFailed(handle, result.reason, null, activeSource.url, "")
                        return
                    }
                    resetFromZeroOnce = true
                    store.partFileOf(initialEntry.fileName).delete()
                    updateEntry(handle) { it.copy(downloadedBytes = 0L) }
                }
                is AttemptResult.Failed -> {
                    markFailed(handle, result.message, result.httpCode, result.url, result.snippet)
                    return
                }
            }
        }
    }

    private suspend fun resolveFreshSourceOrThrow(
        handle: ActiveHandle,
        entry: Mp4DownloadEntry,
        video: Video
    ): PlaybackSource? {
        val resolver = sourceResolver ?: return null
        val resolved = resolver.invoke(video, entry.episodeIndex)
        if (!isCurrent(handle)) throw CancellationException("MP4 下载已暂停或取消")
        return resolved?.takeIf { it.url.isNotBlank() }
    }

    private suspend fun resolveFreshSourceOrReport(
        handle: ActiveHandle,
        entry: Mp4DownloadEntry,
        video: Video
    ): PlaybackSource? {
        val resolver = sourceResolver
        if (resolver == null) {
            markFailed(handle, "播放地址已失效，请重新打开视频后重试", null, entry.sourcePageUrl, "")
            return null
        }
        return try {
            val resolved = resolver.invoke(video, entry.episodeIndex)
            if (resolved == null || resolved.url.isBlank()) {
                markFailed(handle, "无法获取最新 MP4 播放地址，请重试或切换清晰度", null, entry.sourcePageUrl, "")
                null
            } else {
                resolved
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (wrongIp: GuruWrongIpException) {
            markFailed(handle, MP4_WRONG_IP_MESSAGE, 403, wrongIp.url, "Wrong IP")
            null
        } catch (t: Throwable) {
            markFailed(handle, t.message ?: "获取播放地址失败", null, entry.sourcePageUrl, "", cause = t)
            null
        }
    }

    private suspend fun executeSingleThreadAttempt(
        handle: ActiveHandle,
        taskKey: String,
        source: PlaybackSource
    ): AttemptResult {
        val entry = entriesMap[taskKey] ?: return AttemptResult.Failed("任务不存在")
        val partFile = store.partFileOf(entry.fileName)
        val requestedOffset = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L

        val reqBuilder = buildBaseRequest(source.url, source.headers)
        if (requestedOffset > 0L) {
            reqBuilder.header("Range", "bytes=$requestedOffset-")
        }

        val call = httpClient.newCall(reqBuilder.build())
        handle.activeCalls.add(call)
        return try {
            val response: Response = try {
                call.execute()
            } catch (ioe: IOException) {
                // 仅外部暂停/取消（句柄已失效）才按协程取消处理；其他分片触发
                // Wrong IP / 降级 / 失败时会 cancelAllCalls() 取消在途请求，此时必须按普通
                // IOException 交回上层依据 fatalRef/fallbackFlag 收尾，避免整个分段协程被误取消。
                if (!isCurrent(handle)) {
                    throw CancellationException("MP4 下载已暂停或取消", ioe)
                }
                throw ioe
            }

            response.use { resp ->
                val code = resp.code
                val finalUrl = resp.request.url.toString()
                if (code == 403) {
                    val snippet = readBoundedSnippet(resp)
                    return@use if (isMp4WrongIpError(code, snippet)) {
                        AttemptResult.Failed(
                            message = MP4_WRONG_IP_MESSAGE,
                            httpCode = 403,
                            url = finalUrl,
                            snippet = snippet
                        )
                    } else {
                        AttemptResult.RetryFreshSource("HTTP 403")
                    }
                }

                if (code == 416) {
                    val parsedRange = parseContentRangeHeader(resp.header("Content-Range"))
                    return@use when (decideMp4RangeAction(code, requestedOffset, parsedRange)) {
                        Mp4RangeResponseAction.ALREADY_COMPLETE -> AttemptResult.Completed
                        else -> AttemptResult.RetryFromZero("Range 失效（HTTP 416）")
                    }
                }

                if (code != 200 && code != 206) {
                    val snippet = readBoundedSnippet(resp)
                    return@use AttemptResult.Failed(
                        message = "下载失败（HTTP $code）",
                        httpCode = code,
                        url = finalUrl,
                        snippet = snippet
                    )
                }

                val contentRange = parseContentRangeHeader(resp.header("Content-Range"))
                val body = resp.body
                val contentLength = body.contentLength()
                val action = if (requestedOffset > 0L) {
                    decideMp4RangeAction(code, requestedOffset, contentRange)
                } else {
                    Mp4RangeResponseAction.RESTART_FROM_ZERO
                }

                val appendMode: Boolean
                var writtenBytes: Long
                var knownTotalBytes: Long
                when (action) {
                    Mp4RangeResponseAction.APPEND -> {
                        appendMode = true
                        writtenBytes = requestedOffset
                        knownTotalBytes = when {
                            contentRange != null && contentRange.total > 0L -> contentRange.total
                            contentLength >= 0L -> requestedOffset + contentLength
                            else -> entry.totalBytes
                        }
                    }
                    Mp4RangeResponseAction.RESTART_FROM_ZERO -> {
                        appendMode = false
                        writtenBytes = 0L
                        knownTotalBytes = when {
                            code == 206 && contentRange != null && contentRange.total > 0L -> contentRange.total
                            contentLength >= 0L -> contentLength
                            else -> -1L
                        }
                    }
                    Mp4RangeResponseAction.ALREADY_COMPLETE -> return@use AttemptResult.Completed
                    Mp4RangeResponseAction.INVALID_RANGE -> {
                        return@use AttemptResult.RetryFromZero("服务端返回的字节区间与本地断点不匹配")
                    }
                }

                updateEntry(handle) { cur ->
                    cur.copy(
                        downloadedBytes = writtenBytes,
                        totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else cur.totalBytes
                    )
                }
                persistEntries()

                val buffer = ByteArray(STREAM_BUFFER_SIZE_BYTES)
                var lastNotifyMs = 0L
                var lastPersistMs = System.currentTimeMillis()
                var bytesSincePersist = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile, appendMode).use { output ->
                        while (true) {
                            if (!isCurrent(handle)) {
                                output.flush()
                                throw CancellationException("MP4 下载已暂停或取消")
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (read == 0) continue
                            output.write(buffer, 0, read)
                            writtenBytes += read.toLong()
                            bytesSincePersist += read.toLong()

                            val now = System.currentTimeMillis()
                            if (now - lastNotifyMs >= PROGRESS_NOTIFY_THROTTLE_MS) {
                                lastNotifyMs = now
                                updateEntry(handle) { cur ->
                                    cur.copy(
                                        downloadedBytes = writtenBytes,
                                        totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else cur.totalBytes
                                    )
                                }
                                _progressRevision.update { it + 1L }
                            }
                            if (now - lastPersistMs >= INDEX_PERSIST_INTERVAL_MS ||
                                bytesSincePersist >= INDEX_PERSIST_BYTES_THRESHOLD
                            ) {
                                output.flush()
                                lastPersistMs = now
                                bytesSincePersist = 0L
                                persistEntries()
                            }
                        }
                        output.flush()
                    }
                }

                if (knownTotalBytes > 0L && writtenBytes < knownTotalBytes) {
                    return@use AttemptResult.Failed(
                        message = "下载中断，文件未完整（${writtenBytes}/${knownTotalBytes} B）",
                        url = finalUrl
                    )
                }
                updateEntry(handle) { cur ->
                    cur.copy(
                        downloadedBytes = writtenBytes,
                        totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else writtenBytes
                    )
                }
                AttemptResult.Completed
            }
        } finally {
            handle.activeCalls.remove(call)
        }
    }

    private fun buildBaseRequest(url: String, sourceHeaders: Map<String, String>): Request.Builder {
        val routedHeaders = headerRouter(url)
        val effectiveHeaders = buildMap {
            putAll(routedHeaders)
            putAll(sourceHeaders)
        }
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", effectiveHeaders["User-Agent"] ?: defaultUserAgent)
        effectiveHeaders.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true) && !k.equals("Range", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        return reqBuilder
    }

    private fun buildResolvedHeaders(
        originalUrl: String,
        resolvedUrl: String,
        sourceHeaders: Map<String, String>
    ): Map<String, String> {
        val origHost = originalUrl.toHttpUrlOrNull()?.host
        val resolvedHost = resolvedUrl.toHttpUrlOrNull()?.host
        val sameHost = origHost != null && resolvedHost != null && origHost.equals(resolvedHost, ignoreCase = true)
        return buildMap {
            putAll(headerRouter(resolvedUrl))
            sourceHeaders.forEach { (k, v) ->
                if (!k.equals("Range", ignoreCase = true) &&
                    (sameHost || !k.equals("Cookie", ignoreCase = true))
                ) {
                    put(k, v)
                }
            }
        }
    }

    private fun reconcileSegmentsFromDisk(entry: Mp4DownloadEntry): List<Mp4SegmentState> =
        entry.segments.map { seg ->
            val maxLen = seg.totalBytes
            val diskLen = store.segmentPartFileOf(entry.fileName, seg.index)
                .let { if (it.isFile) it.length().coerceIn(0L, maxLen) else 0L }
            seg.copy(
                downloaded = diskLen,
                completed = maxLen > 0L && diskLen == maxLen
            )
        }

    private fun readBoundedSnippet(response: Response): String = runCatching {
        response.peekBody(MAX_ERROR_SNIPPET_BYTES).string()
    }.getOrDefault("")

    private fun markSingleThreadCompleted(handle: ActiveHandle) {
        val current = synchronized(lock) {
            if (!isCurrentLocked(handle)) return
            entriesMap[handle.key] ?: return
        }
        val committed = store.commitPartFile(current.fileName)
        if (!committed) {
            markFailed(handle, "提交离线 MP4 文件失败", null, "", "")
            return
        }
        finishCompleted(handle, current)
    }

    private fun markSegmentedCompleted(
        handle: ActiveHandle,
        segments: List<Mp4SegmentState>,
        expectedTotalBytes: Long
    ) {
        val current = synchronized(lock) {
            if (!isCurrentLocked(handle)) return
            entriesMap[handle.key] ?: return
        }
        val committed = store.commitSegmentedFiles(current.fileName, segments, expectedTotalBytes)
        if (!committed) {
            markFailed(handle, "合并离线 MP4 分片文件失败，请重试", null, "", "")
            return
        }
        finishCompleted(handle, current)
    }

    private fun finishCompleted(handle: ActiveHandle, current: Mp4DownloadEntry) {
        val finalSize = store.finalFileOf(current.fileName).length().coerceAtLeast(0L)
        // 整片离线提交完成后立即清理在线 MP4 缓存池中的重复字节块，归还磁盘空间。
        // 必须先于 COMPLETED 状态对外发布，确保观察者（UI / 单测）看到完成态时清理已同步生效，
        // 避免先发布状态再异步清理导致的竞态。
        runCatching { onlineCacheBridge?.removeVideo(current.videoId) }
        val updated = synchronized(lock) {
            if (!isCurrentLocked(handle)) return
            current.copy(
                status = OfflineDownloadStatus.COMPLETED,
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                errorMessage = null,
                segments = emptyList(),
                updatedAtMs = System.currentTimeMillis()
            ).also {
                entriesMap[handle.key] = it
                publishTasksLocked()
            }
        }
        if (updated.status == OfflineDownloadStatus.COMPLETED) {
            persistEntries()
            onRevisionChanged()
        }
    }

    private fun markFailed(
        handle: ActiveHandle,
        message: String,
        httpCode: Int?,
        url: String,
        snippet: String,
        cause: Throwable? = null
    ) {
        val entry = synchronized(lock) {
            if (!isCurrentLocked(handle)) return
            val cur = entriesMap[handle.key] ?: return
            val reconciledSegments = if (cur.segments.isNotEmpty()) {
                reconcileSegmentsFromDisk(cur)
            } else {
                emptyList()
            }
            val diskBytes = if (reconciledSegments.isNotEmpty()) {
                reconciledSegments.sumOf { it.downloaded }
            } else {
                store.partFileOf(cur.fileName).let { if (it.isFile) it.length() else cur.downloadedBytes }
            }
            cur.copy(
                status = OfflineDownloadStatus.FAILED,
                downloadedBytes = diskBytes,
                segments = reconciledSegments,
                errorMessage = message,
                updatedAtMs = System.currentTimeMillis()
            ).also {
                entriesMap[handle.key] = it
                publishTasksLocked()
            }
        }
        persistEntries()
        onRevisionChanged()
        onErrorDiagnostic?.invoke(
            entry,
            cause ?: IOException(message),
            httpCode,
            url,
            snippet
        )
    }

    private fun updateEntry(
        handle: ActiveHandle,
        transform: (Mp4DownloadEntry) -> Mp4DownloadEntry
    ): Boolean = synchronized(lock) {
        if (!isCurrentLocked(handle)) return@synchronized false
        val current = entriesMap[handle.key] ?: return@synchronized false
        entriesMap[handle.key] = transform(current)
        publishTasksLocked()
        true
    }

    private fun isCurrent(handle: ActiveHandle): Boolean = synchronized(lock) {
        isCurrentLocked(handle)
    }

    private fun isCurrentLocked(handle: ActiveHandle): Boolean =
        activeHandles[handle.key] === handle && !handle.detached

    private fun publishTasksLocked() {
        _tasks.value = entriesMap.mapValues { (_, entry) -> entry.toOfflineDownloadTask() }
    }

    private fun persistEntries() {
        val snapshot = synchronized(lock) { entriesMap.values.toList() }
        store.saveAll(snapshot)
    }

    companion object {
        private const val STREAM_BUFFER_SIZE_BYTES = 64 * 1024
        private const val PROGRESS_NOTIFY_THROTTLE_MS = 500L
        private const val INDEX_PERSIST_INTERVAL_MS = 2_000L
        private const val INDEX_PERSIST_BYTES_THRESHOLD = 2L * 1024L * 1024L
        private const val MAX_ERROR_SNIPPET_BYTES = 2048L
        private const val CONNECT_TIMEOUT_SECONDS = 25L
        private const val READ_TIMEOUT_SECONDS = 30L
        private const val MAX_CONSECUTIVE_IO_RETRIES = 2
        private const val MAX_TOTAL_IO_RETRIES = 6
        private const val MAX_PROBE_IO_RETRIES = 2
        private const val MAX_403_REFRESHES = 2
        private const val IO_RETRY_PROGRESS_RESET_BYTES = 64L * 1024L
        private const val MAX_CONNECTION_POOL_IDLE = 36
        private val IO_RETRY_BACKOFFS_MS = longArrayOf(1_000L, 2_000L)

        /**
         * 构造大文件 MP4 下载专用 OkHttpClient：
         * 必须显式关闭继承自 `HttpClient.client` 的 `callTimeout(30s)`，否则任何超过 30 秒的整片下载
         * 都会被强制重置中断（HTTP/2 报 `stream was reset: CANCEL`）。
         * 保留 `connectTimeout` / `readTimeout` 以检测建连与读流卡死，并扩大连接池以支撑最高 32 线程并发。
         */
        internal fun buildDownloadHttpClient(baseClient: OkHttpClient = HttpClient.client): OkHttpClient =
            baseClient.newBuilder()
                .callTimeout(0L, TimeUnit.SECONDS)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .connectionPool(ConnectionPool(MAX_CONNECTION_POOL_IDLE, 2L, TimeUnit.MINUTES))
                .followRedirects(true)
                .followSslRedirects(true)
                .build()

        @androidx.annotation.OptIn(UnstableApi::class)
        fun create(
            context: Context,
            scope: CoroutineScope,
            sourceResolver: suspend (Video, Int) -> PlaybackSource?,
            onRevisionChanged: () -> Unit
        ): Mp4DownloadManager {
            val appContext = context.applicationContext
            val downloadClient = buildDownloadHttpClient()
            return Mp4DownloadManager(
                baseDir = File(appContext.filesDir, MP4_DOWNLOAD_DIR_NAME),
                scope = scope,
                httpClient = downloadClient,
                headerRouter = { url -> HttpClient.siteHeaderRouter?.invoke(url).orEmpty() },
                defaultUserAgent = HttpClient.defaultUserAgent,
                sourceResolver = sourceResolver,
                isVideoPlaybackActive = { videoId -> MediaCache.isVideoPlaybackActive(videoId) },
                onPrepareOfflineAssets = { video, _ ->
                    MediaCache.ensureOfflineCoversCached(
                        context = appContext,
                        primaryCoverUrl = video.coverUrl,
                        fallbackCoverUrl = video.fallbackCoverUrl,
                        normalizedCode = video.code.ifBlank { video.id },
                        siteId = video.siteId,
                        isCoverResolvedFromPeer = video.isCoverResolvedFromPeer,
                        isManualCover = video.isManualCover
                    )
                },
                onRevisionChanged = onRevisionChanged,
                onErrorDiagnostic = { entry, throwable, httpCode, url, snippet ->
                    val appErr = AppError.from(throwable)
                    DiagnosticLogStore.record(
                        stage = DiagnosticStage.OFFLINE_DOWNLOAD,
                        summary = "MP4 离线下载失败: ${entry.errorMessage ?: appErr.detailMessage ?: throwable.message}",
                        siteId = entry.siteId,
                        videoId = entry.rawVideoId,
                        episodeIndex = entry.episodeIndex,
                        requestUrl = url.ifBlank { appErr.requestUrl.orEmpty() },
                        httpCode = httpCode ?: appErr.httpCode,
                        errorCodeName = appErr.exceptionName.orEmpty(),
                        responseSnippet = snippet.ifBlank { appErr.responseSnippet.orEmpty() },
                        stackTrace = appErr.stackTrace.orEmpty()
                    )
                },
                onlineCacheBridge = object : Mp4OnlineCacheBridge {
                    override fun cacheKeyFor(uriString: String, video: Video, episodeIndex: Int): String {
                        val storageId = MediaStorageKeys.storageKey(
                            video.siteId.trim().ifBlank { DEFAULT_SITE_ID },
                            video.id
                        )
                        return Mp4RangeCache.cacheKeyFor(
                            uriString = uriString,
                            videoMeta = MediaCacheVideoMeta(
                                videoId = storageId,
                                episodeIndex = episodeIndex,
                                title = video.title,
                                code = video.code,
                                coverUrl = video.coverUrl
                            )
                        )
                    }

                    override fun hasPotentialCache(cacheKey: String): Boolean =
                        Mp4RangeCache.getStore(appContext).hasPotentialCache(cacheKey)

                    override fun cachedContiguousIntervals(
                        cacheKey: String,
                        expectedTotalLength: Long
                    ): List<ByteInterval> =
                        Mp4RangeCache.getStore(appContext).cachedContiguousIntervals(cacheKey, expectedTotalLength)

                    override fun copyRangeToFile(
                        cacheKey: String,
                        expectedTotalLength: Long,
                        start: Long,
                        endExclusive: Long,
                        destFile: File
                    ): Boolean = Mp4RangeCache.getStore(appContext).copyRangeToFile(
                        cacheKey = cacheKey,
                        expectedTotalLength = expectedTotalLength,
                        start = start,
                        endExclusive = endExclusive,
                        destFile = destFile
                    )

                    override fun removeVideo(storageVideoKey: String) {
                        Mp4RangeCache.removeVideo(appContext, storageVideoKey, ignoreActivePlayback = true)
                    }
                }
            )
        }
    }
}
