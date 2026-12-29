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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 独立 MP4 整片离线下载管理器（不做按时间段下载）：
 * - 存储于独立的 `filesDir/offline-mp4/`，与 HLS `exo-media` / `offline-media` 彻底隔离，
 *   不受自动缓存配额淘汰与一键清理影响；
 * - 索引持久化为 `mp4-downloads-index.json`，进程被杀重启后自动将中断任务恢复为 `PAUSED` 并保留 `.part` 已下字节；
 * - 续传与普通 `403` 时自动经 [sourceResolver] 重拉详情获取最新 `kt_acctoken` / `v-acctoken` / 302 地址；
 * - 遇到 `403 'Wrong IP'` 直接熔断报错并保留 `.part`，禁止死循环重试；
 * - 支持 `206` 断点追加、`200` 服务端忽略 Range 时从 0 重写、`416` 已完整直接升格完成。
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
    private val onErrorDiagnostic: ((Mp4DownloadEntry, Throwable, Int?, String, String) -> Unit)? = null
) {
    private class ActiveHandle(
        val key: String,
        val generation: Long
    ) {
        val jobRef = AtomicReference<Job?>(null)
        val callRef = AtomicReference<Call?>(null)

        @Volatile
        var detached: Boolean = false
    }

    private sealed interface AttemptResult {
        data object Completed : AttemptResult
        data class RetryFreshSource(val reason: String) : AttemptResult
        data class RetryFromZero(val reason: String) : AttemptResult
        data class Failed(val message: String, val httpCode: Int? = null, val url: String = "", val snippet: String = "") : AttemptResult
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
        source: PlaybackSource? = null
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
        val fileName = existing?.fileName?.takeIf { it.isNotBlank() } ?: buildMp4FileName(key)
        val partLen = store.partFileOf(fileName).let { if (it.isFile) it.length() else 0L }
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
            downloadedBytes = partLen,
            status = OfflineDownloadStatus.DOWNLOADING,
            errorMessage = null,
            updatedAtMs = System.currentTimeMillis(),
            durationText = video.durationText.ifBlank { existing?.durationText.orEmpty() }
        )
        launchDownload(entry, video, source)
    }

    fun pauseDownload(storageKey: String, episodeIndex: Int) {
        val key = OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))
        val shouldPersist: Boolean
        synchronized(lock) {
            val handle = activeHandles[key]
            if (handle != null) {
                handle.detached = true
                handle.callRef.get()?.cancel()
                handle.jobRef.get()?.cancel()
            }
            val current = entriesMap[key] ?: return
            if (current.status == OfflineDownloadStatus.DOWNLOADING) {
                val diskPartBytes = store.partFileOf(current.fileName)
                    .let { if (it.isFile) it.length() else current.downloadedBytes }
                entriesMap[key] = current.copy(
                    status = OfflineDownloadStatus.PAUSED,
                    downloadedBytes = diskPartBytes,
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

    fun resumeDownload(storageKey: String, episodeIndex: Int, fallbackSource: PlaybackSource? = null): Boolean {
        val key = OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))
        val current = entriesMap[key] ?: return false
        if (current.status == OfflineDownloadStatus.COMPLETED) return false
        if (current.status == OfflineDownloadStatus.DOWNLOADING && activeHandles[key]?.detached == false) {
            return true
        }
        val partLen = store.partFileOf(current.fileName).let { if (it.isFile) it.length() else 0L }
        val next = current.copy(
            status = OfflineDownloadStatus.DOWNLOADING,
            downloadedBytes = partLen,
            errorMessage = null,
            updatedAtMs = System.currentTimeMillis()
        )
        launchDownload(next, next.toVideoSnapshot(), fallbackSource)
        return true
    }

    fun cancelDownload(storageKey: String, episodeIndex: Int) {
        val key = OfflineDownloadManager.taskKey(storageKey, episodeIndex.coerceAtLeast(0))
        val removedFileName: String?
        synchronized(lock) {
            val handle = activeHandles.remove(key)
            if (handle != null) {
                handle.detached = true
                handle.callRef.get()?.cancel()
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
                    handle.callRef.get()?.cancel()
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
        return PlaybackSource(url = file.toURI().toString())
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
        initialSource: PlaybackSource?
    ) {
        val handle: ActiveHandle
        val previous: ActiveHandle?
        synchronized(lock) {
            handle = ActiveHandle(initialEntry.taskKey, generation.incrementAndGet())
            previous = activeHandles.put(initialEntry.taskKey, handle)
            entriesMap[initialEntry.taskKey] = initialEntry
            publishTasksLocked()
            previous?.detached = true
            previous?.callRef?.get()?.cancel()
            previous?.jobRef?.get()?.cancel()
            val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                runDownloadLoop(handle, previous, initialEntry, video, initialSource)
            }
            handle.jobRef.set(job)
            job.start()
        }
        persistEntries()
        onRevisionChanged()
    }

    private suspend fun runDownloadLoop(
        handle: ActiveHandle,
        previous: ActiveHandle?,
        initialEntry: Mp4DownloadEntry,
        video: Video,
        initialSource: PlaybackSource?
    ) {
        try {
            previous?.jobRef?.get()?.join()
            if (!isCurrent(handle)) return
            store.ensureBaseDir()
            runCatching { onPrepareOfflineAssets?.invoke(video, initialEntry.episodeIndex) }

            var activeSource = initialSource?.takeIf { it.url.isNotBlank() }
                ?: resolveFreshSourceOrReport(handle, initialEntry, video)
                ?: return

            var refreshed403Once = false
            var resetFromZeroOnce = false
            var consecutiveIoRetries = 0
            var totalIoRetries = 0

            while (isCurrent(handle)) {
                currentCoroutineContext().ensureActive()
                val beforeBytes = store.partFileOf(initialEntry.fileName)
                    .let { if (it.isFile) it.length() else 0L }
                val result = try {
                    executeDownloadAttempt(handle, initialEntry.taskKey, activeSource)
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
                        markCompleted(handle)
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
                        updateEntry(handle) { it.copy(downloadedBytes = 0L, updatedAtMs = System.currentTimeMillis()) }
                    }
                    is AttemptResult.Failed -> {
                        markFailed(handle, result.message, result.httpCode, result.url, result.snippet)
                        return
                    }
                }
            }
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

    private suspend fun executeDownloadAttempt(
        handle: ActiveHandle,
        taskKey: String,
        source: PlaybackSource
    ): AttemptResult {
        val entry = entriesMap[taskKey] ?: return AttemptResult.Failed("任务不存在")
        val partFile = store.partFileOf(entry.fileName)
        val requestedOffset = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L

        val routedHeaders = headerRouter(source.url)
        val effectiveHeaders = buildMap {
            putAll(routedHeaders)
            putAll(source.headers)
        }
        val reqBuilder = Request.Builder()
            .url(source.url)
            .header("User-Agent", effectiveHeaders["User-Agent"] ?: defaultUserAgent)
        effectiveHeaders.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true) && !k.equals("Range", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        if (requestedOffset > 0L) {
            reqBuilder.header("Range", "bytes=$requestedOffset-")
        }

        val call = httpClient.newCall(reqBuilder.build())
        handle.callRef.set(call)
        val response: Response = try {
            call.execute()
        } catch (ioe: IOException) {
            if (!isCurrent(handle) || call.isCanceled()) {
                throw CancellationException("MP4 下载已暂停或取消", ioe)
            }
            throw ioe
        }

        return response.use { resp ->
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
                    totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else cur.totalBytes,
                    updatedAtMs = System.currentTimeMillis()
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
                                    totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else cur.totalBytes,
                                    updatedAtMs = now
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
                    totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else writtenBytes,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            AttemptResult.Completed
        }
    }

    private fun readBoundedSnippet(response: Response): String = runCatching {
        response.peekBody(MAX_ERROR_SNIPPET_BYTES).string()
    }.getOrDefault("")

    private fun markCompleted(handle: ActiveHandle) {
        val current = synchronized(lock) {
            if (!isCurrentLocked(handle)) return
            entriesMap[handle.key] ?: return
        }
        val committed = store.commitPartFile(current.fileName)
        if (!committed) {
            markFailed(handle, "提交离线 MP4 文件失败", null, "", "")
            return
        }
        val finalSize = store.finalFileOf(current.fileName).length().coerceAtLeast(0L)
        val updated = synchronized(lock) {
            if (!isCurrentLocked(handle)) return
            current.copy(
                status = OfflineDownloadStatus.COMPLETED,
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                errorMessage = null,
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
            val diskPartLen = store.partFileOf(cur.fileName).let { if (it.isFile) it.length() else cur.downloadedBytes }
            cur.copy(
                status = OfflineDownloadStatus.FAILED,
                downloadedBytes = diskPartLen,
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
        private const val IO_RETRY_PROGRESS_RESET_BYTES = 64L * 1024L
        private val IO_RETRY_BACKOFFS_MS = longArrayOf(1_000L, 2_000L)

        /**
         * 构造大文件 MP4 下载专用 OkHttpClient：
         * 必须显式关闭继承自 `HttpClient.client` 的 `callTimeout(30s)`，否则任何超过 30 秒的整片下载
         * 都会被强制重置中断（HTTP/2 报 `stream was reset: CANCEL`）。
         * 保留 `connectTimeout` / `readTimeout` 以检测建连与读流卡死。
         */
        internal fun buildDownloadHttpClient(baseClient: OkHttpClient = HttpClient.client): OkHttpClient =
            baseClient.newBuilder()
                .callTimeout(0L, TimeUnit.SECONDS)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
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
                }
            )
        }
    }
}
