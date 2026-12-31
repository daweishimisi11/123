package com.av123.video.data.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.diagnostics.DiagnosticStage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class OfflineDownloadMode {
    FULL_EPISODE,
    TIME_RANGE
}

enum class OfflineDownloadStatus {
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class OfflineDownloadTask(
    val taskKey: String,
    val videoId: String,
    val episodeIndex: Int,
    val title: String,
    val mode: OfflineDownloadMode,
    val rangeStartMs: Long? = null,
    val rangeEndMs: Long? = null,
    val completedSegments: Int = 0,
    val totalSegments: Int = 0,
    val bytesDownloaded: Long = 0L,
    val status: OfflineDownloadStatus = OfflineDownloadStatus.DOWNLOADING,
    val errorMessage: String? = null,
    val siteId: String = DEFAULT_SITE_ID,
    val rawVideoId: String = videoId,
    val code: String = "",
    val coverUrl: String = "",
    val episodeLabel: String = "",
    val episodeCount: Int = 1,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val createdAtMs: Long = updatedAtMs,
    val fallbackCoverUrl: String = "",
    val isCoverResolvedFromPeer: Boolean = false,
    val isManualCover: Boolean = false,
    val totalBytes: Long = 0L,
    val isByteProgress: Boolean = false,
    val durationText: String = "",
    val threadCount: Int = 1
) {
    val progress: Float
        get() = if (isByteProgress) {
            if (totalBytes <= 0L) 0f else (bytesDownloaded.toFloat() / totalBytes).coerceIn(0f, 1f)
        } else {
            if (totalSegments <= 0) 0f else (completedSegments.toFloat() / totalSegments).coerceIn(0f, 1f)
        }

    val isActive: Boolean
        get() = status == OfflineDownloadStatus.DOWNLOADING

    val isStandard123Cover: Boolean
        get() = !isManualCover &&
            (siteId.trim().ifBlank { DEFAULT_SITE_ID } == DEFAULT_SITE_ID || isCoverResolvedFromPeer)
}

/**
 * 手动离线缓存任务管理器（应用级作用域）：
 * - 写入独立的 `offline-media`（[NoOpCacheEvictor]），完全不占用自动缓存配额；
 * - 支持整集下载与 `[rangeStartMs, rangeEndMs]` 片段区间下载；
 * - 底层使用并发 [CacheWriter]，天然支持跳过已缓存分片实现断点续传。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class OfflineDownloadManager(
    context: Context,
    private val scope: CoroutineScope
) {
    private data class DownloadJobParams(
        val video: Video,
        val episodeIndex: Int,
        val source: PlaybackSource,
        val mode: OfflineDownloadMode,
        val rangeStartMs: Long?,
        val rangeEndMs: Long?
    )

    private val appContext = context.applicationContext
    private val jobParams = ConcurrentHashMap<String, DownloadJobParams>()
    private val jobLock = Any()
    private val downloadCoordinator = OfflineDownloadTaskCoordinator(
        scope = scope,
        dispatcher = Dispatchers.IO,
        onRollback = { request ->
            MediaCache.rollbackManualDownload(
                context = appContext,
                videoId = request.videoId,
                episodeIndex = request.episodeIndex,
                baselineOfflineKeys = request.baselineOfflineKeys
            )
        },
        onPromote = { task ->
            // 全部目标分片落盘后才升格；进行中 kind 保持 cache
            MediaCache.markAsManualDownload(appContext, task.videoId, setOf(task.episodeIndex))
        },
        onRevisionChanged = { notifyCacheChanged() }
    )

    val tasks: StateFlow<Map<String, OfflineDownloadTask>> = downloadCoordinator.tasks

    /**
     * 递增刷新版本号：任何离线写入/锁定/解锁/清理完成或任务状态跃迁后自增，
     * 供个人页、存储页、下载页刷新列表与体积汇总（不在分片下载循环中高频触发）。
     */
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /**
     * 下载进度节流版本号：下载进行中按 [NOTIFY_THROTTLE_MS] 节流递增，
     * 仅用于详情页当前正在下载剧集的实时分片覆盖率条刷新，避免触发列表页全盘扫描。
     */
    private val _progressRevision = MutableStateFlow(0L)
    val progressRevision: StateFlow<Long> = _progressRevision.asStateFlow()

    fun notifyCacheChanged() {
        _revision.update { it + 1L }
    }

    private fun notifyProgressChanged() {
        _progressRevision.update { it + 1L }
    }

    fun startDownload(
        video: Video,
        episodeIndex: Int,
        source: PlaybackSource,
        mode: OfflineDownloadMode,
        rangeStartMs: Long? = null,
        rangeEndMs: Long? = null
    ) {
        if (video.id.isBlank() || source.url.isBlank()) return
        val storageId = MediaCache.storageKey(video.siteId, video.id)
        val key = taskKey(storageId, episodeIndex)
        val normalizedSite = video.siteId.ifBlank { DEFAULT_SITE_ID }
        val episodeLabel = video.episodes.getOrNull(episodeIndex)?.name.orEmpty()

        val nowMs = System.currentTimeMillis()
        val preservedCreatedAtMs = downloadCoordinator.tasks.value[key]?.createdAtMs ?: nowMs
        val initial = OfflineDownloadTask(
            taskKey = key,
            videoId = storageId,
            episodeIndex = episodeIndex,
            title = video.title.ifBlank { video.id },
            mode = mode,
            rangeStartMs = rangeStartMs,
            rangeEndMs = rangeEndMs,
            status = OfflineDownloadStatus.DOWNLOADING,
            siteId = normalizedSite,
            rawVideoId = video.id,
            code = video.code,
            coverUrl = video.coverUrl,
            episodeLabel = episodeLabel,
            episodeCount = video.episodeCount.coerceAtLeast(1),
            updatedAtMs = nowMs,
            createdAtMs = preservedCreatedAtMs,
            fallbackCoverUrl = video.fallbackCoverUrl,
            isCoverResolvedFromPeer = video.isCoverResolvedFromPeer,
            isManualCover = video.isManualCover,
            durationText = video.durationText
        )
        synchronized(jobLock) {
            jobParams[key] = DownloadJobParams(
                video = video,
                episodeIndex = episodeIndex,
                source = source,
                mode = mode,
                rangeStartMs = rangeStartMs,
                rangeEndMs = rangeEndMs
            )
            downloadCoordinator.start(key, initial) { handle ->
                MediaCache.markManualDownloadActive(storageId, episodeIndex, handle.generation)
                try {
                    val meta = MediaCacheVideoMeta(
                        videoId = storageId,
                        episodeIndex = episodeIndex,
                        title = video.title,
                        code = video.code,
                        coverUrl = video.coverUrl
                    )
                    // 开始前记录离线池基线：取消时只回滚本次写入，不触碰用户已有离线分片
                    val baselineKeys = MediaCache.baselineOfflineKeysForEpisode(
                        context = appContext,
                        videoId = storageId,
                        episodeIndex = episodeIndex
                    )
                    if (!downloadCoordinator.recordBaseline(handle, baselineKeys)) {
                        throw CancellationException("离线下载任务已被替换")
                    }
                    // 若内存暂存已有该集切片（试看 <60s），先转存入离线池避免重复拉取并杜绝回流自动池
                    MediaCache.promoteStagingToOffline(
                        context = appContext,
                        videoId = storageId,
                        episodeIndex = episodeIndex,
                        fallbackMeta = meta
                    )
                    // 下载中不置 pin/kind：杜绝「半成品却全保护」，完成时才升格为 download
                    MediaCache.saveOfflineVideo(
                        context = appContext,
                        video = video,
                        pinned = false,
                        episodeIndex = episodeIndex
                    )
                    MediaCache.ensureOfflineCoversCached(
                        context = appContext,
                        primaryCoverUrl = video.coverUrl,
                        fallbackCoverUrl = video.fallbackCoverUrl,
                        normalizedCode = video.code.ifBlank { video.id },
                        siteId = video.siteId,
                        isCoverResolvedFromPeer = video.isCoverResolvedFromPeer,
                        isManualCover = video.isManualCover
                    )
                    val resolved = MediaCache.resolveAndSnapshotManifest(
                        context = appContext,
                        url = source.url,
                        headers = source.headers,
                        videoMeta = meta
                    ) ?: throw IllegalStateException("无法解析媒体清单")

                    val allSegments = resolved.mediaPlaylist.segments
                    val indices = when (mode) {
                        OfflineDownloadMode.FULL_EPISODE -> allSegments.indices.toList()
                        OfflineDownloadMode.TIME_RANGE -> selectSegmentIndicesInRange(
                            segmentDurationsMs = resolved.snapshot.segmentDurationsMs,
                            startMs = rangeStartMs ?: 0L,
                            endMs = rangeEndMs ?: resolved.snapshot.totalDurationMs
                        )
                    }
                    if (indices.isEmpty()) throw IllegalStateException("所选区间没有可缓存分片")

                    val selectedSegments = indices.map { allSegments[it] }
                    val playlistSpecs = MediaCache.buildHlsDataSpecs(
                        mediaPlaylistUri = resolved.mediaPlaylistUri,
                        baseUri = resolved.mediaPlaylist.baseUri,
                        segments = emptyList(),
                        includePlaylist = true
                    )
                    val segmentSpecs = MediaCache.buildHlsDataSpecs(
                        mediaPlaylistUri = resolved.mediaPlaylistUri,
                        baseUri = resolved.mediaPlaylist.baseUri,
                        segments = selectedSegments,
                        includePlaylist = false
                    )

                    val totalCount = selectedSegments.size
                    downloadCoordinator.updateTask(handle) { current ->
                        current.copy(totalSegments = totalCount)
                    }

                    val routedHeaders = com.av123.video.data.net.HttpClient.siteHeaderRouter
                        ?.invoke(source.url)
                        .orEmpty()
                    val effectiveHeaders = buildMap {
                        putAll(routedHeaders)
                        putAll(source.headers)
                    }
                    val httpFactory = DefaultHttpDataSource.Factory()
                        .setAllowCrossProtocolRedirects(true)
                        .setConnectTimeoutMs(TIMEOUT_MS)
                        .setReadTimeoutMs(TIMEOUT_MS)
                        .setUserAgent(
                            effectiveHeaders["User-Agent"]
                                ?: com.av123.video.data.net.HttpClient.defaultUserAgent
                        )
                        .setDefaultRequestProperties(effectiveHeaders)
                    val dataSourceFactory = MediaCache.offlineWriteDataSourceFactory(
                        context = appContext,
                        upstreamFactory = httpFactory,
                        videoMeta = meta
                    )
                    // 收集命中自动池的 key，全部落盘成功后一次性删除原件：
                    // 既避免逐片调用 getKeys() 的重复扫描，也保证取消/失败时自动池原件不被提前删掉。
                    val autoKeysToRemove = ConcurrentHashMap.newKeySet<String>()

                    // 先把媒体清单本身写入 offlineCache
                    playlistSpecs.forEach { spec ->
                        cacheSpecWithRetry(dataSourceFactory = dataSourceFactory, spec = spec)
                        autoKeysToRemove += MediaCache.mediaCacheKeyFor(meta, spec)
                    }

                    // 并发拉取目标分片（上限 3 并发），跳过已有分片实现断点续传
                    val doneCounter = AtomicInteger(0)
                    val bytesCounter = AtomicLong(0L)
                    val lastNotifyMs = AtomicLong(0L)
                    val semaphore = Semaphore(CONCURRENCY)

                    coroutineScope {
                        segmentSpecs.map { spec ->
                            async {
                                semaphore.withPermit {
                                    cacheSpecWithRetry(
                                        dataSourceFactory = dataSourceFactory,
                                        spec = spec
                                    ) { newBytes ->
                                        bytesCounter.addAndGet(newBytes)
                                    }
                                    autoKeysToRemove += MediaCache.mediaCacheKeyFor(meta, spec)
                                    val done = doneCounter.incrementAndGet().coerceAtMost(totalCount)
                                    val totalBytes = bytesCounter.get()
                                    downloadCoordinator.updateTask(handle) { current ->
                                        current.copy(
                                            completedSegments = done,
                                            bytesDownloaded = totalBytes
                                        )
                                    }
                                    val now = System.currentTimeMillis()
                                    val prev = lastNotifyMs.get()
                                    if (now - prev >= NOTIFY_THROTTLE_MS &&
                                        lastNotifyMs.compareAndSet(prev, now) &&
                                        downloadCoordinator.isCurrent(handle)
                                    ) {
                                        notifyProgressChanged()
                                    }
                                }
                            }
                        }.awaitAll()
                    }

                    // 全部目标分片落盘成功后，统一删除本次命中的自动池原件，避免双份占用。
                    // 若中途取消/失败，这里不会执行，自动池原件保留，回滚离线池写入也不会丢数据；
                    // 若该片仍在播放中，removeAutoOriginals 会延后到播放器释放后再清理。
                    currentCoroutineContext().ensureActive()
                    MediaCache.removeAutoOriginals(appContext, autoKeysToRemove, storageId)
                    // 全部目标分片落盘后才升格；进行中 kind 保持 cache（由 coordinator 身份门控执行）
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    val appErr = AppError.from(t)
                    DiagnosticLogStore.record(
                        stage = DiagnosticStage.OFFLINE_DOWNLOAD,
                        summary = "离线缓存失败: ${appErr.detailMessage ?: t.message ?: appErr.kind.name}",
                        siteId = video.siteId,
                        videoId = video.id,
                        episodeIndex = episodeIndex,
                        requestUrl = appErr.requestUrl ?: source.url,
                        httpCode = appErr.httpCode,
                        errorCodeName = appErr.exceptionName.orEmpty(),
                        requestHeaders = source.headers,
                        responseSnippet = appErr.responseSnippet.orEmpty(),
                        stackTrace = appErr.stackTrace.orEmpty()
                    )
                    throw t
                } finally {
                    MediaCache.clearManualDownloadActive(storageId, episodeIndex, handle.generation)
                }
            }
        }
    }

    private suspend fun cacheSpecWithRetry(
        dataSourceFactory: CacheDataSource.Factory,
        spec: DataSpec,
        maxRetries: Int = SEGMENT_MAX_RETRIES,
        onBytesCached: ((Long) -> Unit)? = null
    ) {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val ds = dataSourceFactory.createDataSource()
            val buffer = ByteArray(CacheWriter.DEFAULT_BUFFER_SIZE_BYTES)
            val listener = onBytesCached?.let { callback ->
                CacheWriter.ProgressListener { _, _, newBytes ->
                    if (newBytes > 0L) callback(newBytes)
                }
            }
            val writer = CacheWriter(ds, spec, buffer, listener)
            val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { writer.cancel() }
            try {
                writer.cache()
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (attempt >= maxRetries) throw t
                val backoffMs = SEGMENT_RETRY_BACKOFFS_MS.getOrElse(attempt) { 1_500L }
                attempt++
                delay(backoffMs)
            } finally {
                handle?.dispose()
            }
        }
    }

    fun pauseDownload(videoId: String, episodeIndex: Int) {
        val key = taskKey(videoId, episodeIndex)
        downloadCoordinator.pause(key)
    }

    fun pauseAllActive() {
        downloadCoordinator.tasks.value.values
            .filter { it.status == OfflineDownloadStatus.DOWNLOADING }
            .forEach { task -> downloadCoordinator.pause(task.taskKey) }
    }

    fun resumeDownload(videoId: String, episodeIndex: Int): Boolean {
        val key = taskKey(videoId, episodeIndex)
        val params = jobParams[key]
        if (params != null) {
            startDownload(
                video = params.video,
                episodeIndex = params.episodeIndex,
                source = params.source,
                mode = params.mode,
                rangeStartMs = params.rangeStartMs,
                rangeEndMs = params.rangeEndMs
            )
            return true
        }
        val task = downloadCoordinator.tasks.value[key] ?: return false
        val video = MediaCache.getOfflineVideoSnapshot(appContext, videoId) ?: return false
        val source = MediaCache.getOfflinePlaybackSource(appContext, videoId, episodeIndex) ?: return false
        startDownload(
            video = video,
            episodeIndex = episodeIndex,
            source = source,
            mode = task.mode,
            rangeStartMs = task.rangeStartMs,
            rangeEndMs = task.rangeEndMs
        )
        return true
    }

    fun cancelDownload(videoId: String, episodeIndex: Int) {
        val key = taskKey(videoId, episodeIndex)
        synchronized(jobLock) {
            downloadCoordinator.cancel(key)
            jobParams.remove(key)
        }
    }

    fun removeTask(videoId: String, episodeIndex: Int? = null) {
        synchronized(jobLock) {
            if (episodeIndex != null) {
                val key = taskKey(videoId, episodeIndex)
                downloadCoordinator.remove(key)
                jobParams.remove(key)
            } else {
                val prefix = "$videoId#"
                val keys = downloadCoordinator.tasks.value.keys.filter { it.startsWith(prefix) }
                keys.forEach { key ->
                    downloadCoordinator.remove(key)
                    jobParams.remove(key)
                }
            }
        }
    }

    companion object {
        private const val CONCURRENCY = 3
        private const val TIMEOUT_MS = 10_000
        private const val SEGMENT_MAX_RETRIES = 2
        private val SEGMENT_RETRY_BACKOFFS_MS = longArrayOf(500L, 1_500L)
        private const val NOTIFY_THROTTLE_MS = 1_000L

        fun taskKey(videoId: String, episodeIndex: Int): String = "$videoId#$episodeIndex"
    }
}
