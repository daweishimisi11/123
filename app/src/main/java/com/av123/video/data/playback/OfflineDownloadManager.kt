package com.av123.video.data.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import com.av123.video.data.model.Video
import com.av123.video.data.repository.PlaybackSource
import kotlinx.coroutines.CancellationException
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
    val errorMessage: String? = null
) {
    val progress: Float
        get() = if (totalSegments <= 0) 0f else (completedSegments.toFloat() / totalSegments).coerceIn(0f, 1f)

    val isActive: Boolean
        get() = status == OfflineDownloadStatus.DOWNLOADING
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
    private val appContext = context.applicationContext
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val jobLock = Any()

    private val _tasks = MutableStateFlow<Map<String, OfflineDownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, OfflineDownloadTask>> = _tasks.asStateFlow()

    /**
     * 递增刷新版本号：任何离线写入/锁定/解锁/清理完成后自增，
     * 供详情页和存储页即时刷新分片覆盖率条。
     */
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyCacheChanged() {
        _revision.update { it + 1L }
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

        val initial = OfflineDownloadTask(
            taskKey = key,
            videoId = storageId,
            episodeIndex = episodeIndex,
            title = video.title.ifBlank { video.id },
            mode = mode,
            rangeStartMs = rangeStartMs,
            rangeEndMs = rangeEndMs,
            status = OfflineDownloadStatus.DOWNLOADING
        )

        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                val meta = MediaCacheVideoMeta(
                    videoId = storageId,
                    episodeIndex = episodeIndex,
                    title = video.title,
                    code = video.code,
                    coverUrl = video.coverUrl
                )
                MediaCache.markDiskCacheUnlocked(storageId)
                MediaCache.saveOfflineVideo(
                    context = appContext,
                    video = video,
                    pinned = true,
                    episodeIndex = episodeIndex
                )
                MediaCache.ensureOfflineCoversCached(
                    context = appContext,
                    primaryCoverUrl = video.coverUrl,
                    fallbackCoverUrl = video.fallbackCoverUrl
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
                _tasks.update { map ->
                    val current = map[key] ?: return@update map
                    map + (key to current.copy(totalSegments = totalCount))
                }

                val httpFactory = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(TIMEOUT_MS)
                    .setReadTimeoutMs(TIMEOUT_MS)
                    .setUserAgent(
                        source.headers["User-Agent"]
                            ?: com.av123.video.data.net.HttpClient.DEFAULT_USER_AGENT
                    )
                    .setDefaultRequestProperties(source.headers)
                val dataSourceFactory = MediaCache.offlineWriteDataSourceFactory(
                    context = appContext,
                    upstreamFactory = httpFactory,
                    videoMeta = meta
                )

                // 先把媒体清单本身写入 offlineCache
                playlistSpecs.forEach { spec ->
                    cacheSpecWithRetry(dataSourceFactory = dataSourceFactory, spec = spec)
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
                                val done = doneCounter.incrementAndGet().coerceAtMost(totalCount)
                                val totalBytes = bytesCounter.get()
                                _tasks.update { map ->
                                    val current = map[key] ?: return@update map
                                    map + (key to current.copy(
                                        completedSegments = done,
                                        bytesDownloaded = totalBytes
                                    ))
                                }
                                val now = System.currentTimeMillis()
                                val prev = lastNotifyMs.get()
                                if (now - prev >= NOTIFY_THROTTLE_MS &&
                                    lastNotifyMs.compareAndSet(prev, now)
                                ) {
                                    notifyCacheChanged()
                                }
                            }
                        }
                    }.awaitAll()
                }

                _tasks.update { map ->
                    val current = map[key] ?: return@update map
                    map + (key to current.copy(
                        completedSegments = totalCount,
                        status = OfflineDownloadStatus.COMPLETED
                    ))
                }
                notifyCacheChanged()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _tasks.update { map ->
                    val current = map[key] ?: return@update map
                    map + (key to current.copy(
                        status = OfflineDownloadStatus.FAILED,
                        errorMessage = t.message ?: "缓存失败"
                    ))
                }
                notifyCacheChanged()
            } finally {
                val currentJob = coroutineContext[Job]
                if (currentJob != null) {
                    activeJobs.remove(key, currentJob)
                }
            }
        }
        synchronized(jobLock) {
            _tasks.update { it + (key to initial) }
            activeJobs.put(key, job)?.cancel()
            job.start()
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
        synchronized(jobLock) {
            activeJobs.remove(key)?.cancel()
            _tasks.update { map ->
                val current = map[key] ?: return@update map
                if (current.status == OfflineDownloadStatus.DOWNLOADING) {
                    map + (key to current.copy(status = OfflineDownloadStatus.PAUSED))
                } else {
                    map
                }
            }
        }
    }

    fun cancelDownload(videoId: String, episodeIndex: Int) {
        val key = taskKey(videoId, episodeIndex)
        synchronized(jobLock) {
            activeJobs.remove(key)?.cancel()
            _tasks.update { map ->
                val current = map[key] ?: return@update map
                map + (key to current.copy(status = OfflineDownloadStatus.CANCELLED))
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
