package com.av123.video.data.playback

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.SimpleCache
import java.io.ByteArrayOutputStream
import java.io.IOException

@UnstableApi
internal object FailingDataSourceFactory : DataSource.Factory {
    override fun createDataSource(): DataSource = object : BaseDataSource(/* isNetwork = */ false) {
        override fun open(dataSpec: DataSpec): Long {
            throw IOException("Cache-only read miss")
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }
}

/** 动态分流数据源的写入目标路由 */
internal enum class DynamicPlaybackRoute {
    OFFLINE_WRITE,
    AUTO_WRITE,
    STAGING_OR_READ_ONLY
}

/** 决定播放读取未命中 `offline` 时的上游路由：手动下载中/已下载直接写离线池，避免泄露到自动池 */
internal fun resolveDynamicPlaybackRoute(
    routeToOfflineCache: Boolean,
    canWriteAutoDiskCache: Boolean
): DynamicPlaybackRoute = when {
    routeToOfflineCache -> DynamicPlaybackRoute.OFFLINE_WRITE
    canWriteAutoDiskCache -> DynamicPlaybackRoute.AUTO_WRITE
    else -> DynamicPlaybackRoute.STAGING_OR_READ_ONLY
}

/**
 * 动态分流数据源工厂：
 * - 当影片正处于手动下载或已归属手动下载时，并发播放写入直接路由到 `offline-media`，绝不泄露进 `exo-media`；
 * - 否则当影片尚未跨过「真实观看时长阈值」时，优先读内存临时池，未命中则走上游并暂存进内存临时池，
 *   绝不向 `exo-media` 或索引文件写入任何数据；
 * - 一旦达到阈值解锁，后续请求切换为标准可写 `exo-media` CacheDataSource。
 */
@UnstableApi
internal class DynamicAutoOrStagingDataSourceFactory(
    private val appContext: Context,
    private val videoMeta: MediaCacheVideoMeta?,
    private val auto: SimpleCache,
    private val pureKeyFactory: CacheKeyFactory,
    private val offlineWriteFactory: DataSource.Factory,
    private val autoWriteFactory: DataSource.Factory,
    private val autoReadOnlyFactory: DataSource.Factory,
    private val networkFallbackFactory: DataSource.Factory
) : DataSource.Factory {

    override fun createDataSource(): DataSource = DynamicAutoOrStagingDataSource(
        appContext = appContext,
        videoMeta = videoMeta,
        auto = auto,
        pureKeyFactory = pureKeyFactory,
        offlineWrite = offlineWriteFactory.createDataSource(),
        autoWrite = autoWriteFactory.createDataSource(),
        autoReadOnly = autoReadOnlyFactory.createDataSource(),
        networkFallback = networkFallbackFactory.createDataSource()
    )
}

@UnstableApi
internal class DynamicAutoOrStagingDataSource(
    private val appContext: Context,
    private val videoMeta: MediaCacheVideoMeta?,
    private val auto: SimpleCache,
    private val pureKeyFactory: CacheKeyFactory,
    private val offlineWrite: DataSource,
    private val autoWrite: DataSource,
    private val autoReadOnly: DataSource,
    private val networkFallback: DataSource,
    private val shouldRouteToOfflineCache: () -> Boolean = {
        val videoId = videoMeta?.videoId.orEmpty()
        val episodeIndex = videoMeta?.episodeIndex ?: 0
        MediaCache.shouldRoutePlaybackToOfflineCache(appContext, videoId, episodeIndex)
    },
    private val canWriteAutoDiskCache: () -> Boolean = {
        val videoId = videoMeta?.videoId.orEmpty()
        MediaCache.canWriteAutoDiskCache(appContext, videoId)
    }
) : DataSource {

    private var activeDelegate: DataSource? = null
    private var capturingToMemory = false
    private var captureKey: String = ""
    private var captureDataSpec: DataSpec? = null
    private var captureBuffer: ByteArrayOutputStream? = null
    private var captureBytesRead = 0L
    private var captureSawEof = false
    private var captureHadError = false
    private var captureOverflowed = false

    private var memoryBytes: ByteArray? = null
    private var memoryOffset = 0
    private var memoryUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        offlineWrite.addTransferListener(transferListener)
        autoWrite.addTransferListener(transferListener)
        autoReadOnly.addTransferListener(transferListener)
        networkFallback.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        resetState()
        when (resolveDynamicPlaybackRoute(shouldRouteToOfflineCache(), canWriteAutoDiskCache())) {
            DynamicPlaybackRoute.OFFLINE_WRITE -> {
                activeDelegate = offlineWrite
                return offlineWrite.open(dataSpec)
            }
            DynamicPlaybackRoute.AUTO_WRITE -> {
                activeDelegate = autoWrite
                return autoWrite.open(dataSpec)
            }
            DynamicPlaybackRoute.STAGING_OR_READ_ONLY -> Unit
        }

        val key = pureKeyFactory.buildCacheKey(dataSpec)
        val staged = MediaCache.readMemoryStagedSlice(key, dataSpec.position, dataSpec.length)
        if (staged != null) {
            memoryUri = staged.first.toUri()
            memoryBytes = staged.second
            memoryOffset = 0
            return staged.second.size.toLong()
        }

        val probeLength = if (dataSpec.length > 0L) dataSpec.length else 1L
        if (auto.isCached(key, dataSpec.position, probeLength)) {
            activeDelegate = autoReadOnly
            return autoReadOnly.open(dataSpec)
        }

        activeDelegate = networkFallback
        capturingToMemory = true
        captureKey = key
        captureDataSpec = dataSpec
        captureBuffer = ByteArrayOutputStream()
        return try {
            networkFallback.open(dataSpec)
        } catch (t: Throwable) {
            captureHadError = true
            throw t
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val mem = memoryBytes
        if (mem != null) {
            val remaining = mem.size - memoryOffset
            if (remaining <= 0) return C.RESULT_END_OF_INPUT
            val toCopy = minOf(length, remaining)
            System.arraycopy(mem, memoryOffset, buffer, offset, toCopy)
            memoryOffset += toCopy
            return toCopy
        }

        val delegate = activeDelegate ?: return C.RESULT_END_OF_INPUT
        return try {
            val n = delegate.read(buffer, offset, length)
            if (capturingToMemory) {
                if (n == C.RESULT_END_OF_INPUT) {
                    captureSawEof = true
                } else if (n > 0) {
                    captureBytesRead += n.toLong()
                    val buf = captureBuffer
                    if (buf != null && !captureOverflowed) {
                        if (buf.size().toLong() + n.toLong() <= DEFAULT_MEMORY_STAGING_MAX_ENTRY_BYTES) {
                            buf.write(buffer, offset, n)
                        } else {
                            captureOverflowed = true
                            captureBuffer = null
                        }
                    }
                }
            }
            n
        } catch (t: Throwable) {
            if (capturingToMemory) captureHadError = true
            throw t
        }
    }

    override fun getUri(): Uri? = activeDelegate?.uri ?: memoryUri

    override fun close() {
        val delegate = activeDelegate
        val resolvedUri = delegate?.uri
        try {
            delegate?.close()
        } finally {
            if (capturingToMemory) {
                val spec = captureDataSpec
                val buf = captureBuffer
                val expected = spec?.length ?: C.LENGTH_UNSET.toLong()
                val complete = !captureHadError &&
                    !captureOverflowed &&
                    spec != null &&
                    buf != null &&
                    buf.size() > 0 &&
                    (captureSawEof || (expected > 0L && captureBytesRead >= expected))
                if (complete) {
                    val bytes = buf.toByteArray()
                    val chunk = StagedMediaChunk(
                        videoId = videoMeta?.videoId.orEmpty(),
                        episodeIndex = videoMeta?.episodeIndex ?: 0,
                        cacheKey = captureKey,
                        uriString = resolvedUri?.toString() ?: spec.uri.toString(),
                        position = spec.position,
                        length = spec.length,
                        bytes = bytes,
                        videoMeta = videoMeta
                    )
                    MediaCache.stageOrCommitCapturedChunk(appContext, chunk)
                }
            }
            resetState()
        }
    }

    private fun resetState() {
        activeDelegate = null
        capturingToMemory = false
        captureKey = ""
        captureDataSpec = null
        captureBuffer = null
        captureBytesRead = 0L
        captureSawEof = false
        captureHadError = false
        captureOverflowed = false
        memoryBytes = null
        memoryOffset = 0
        memoryUri = null
    }
}

@UnstableApi
internal class InMemoryChunkDataSourceFactory(
    private val bytes: ByteArray,
    private val uri: Uri,
    private val basePosition: Long = 0L
) : DataSource.Factory {
    override fun createDataSource(): DataSource = object : BaseDataSource(/* isNetwork = */ false) {
        private var offset = 0
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            val rel = (dataSpec.position - basePosition).toInt()
            if (rel < 0 || rel > bytes.size) {
                throw IOException("Out of range staged slice: pos=${dataSpec.position}, base=$basePosition")
            }
            offset = rel
            opened = true
            transferInitializing(dataSpec)
            transferStarted(dataSpec)
            val available = bytes.size - offset
            return if (dataSpec.length > 0L) minOf(available.toLong(), dataSpec.length) else available.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val remaining = bytes.size - this.offset
            if (remaining <= 0) return C.RESULT_END_OF_INPUT
            val toCopy = minOf(length, remaining)
            System.arraycopy(bytes, this.offset, buffer, offset, toCopy)
            this.offset += toCopy
            bytesTransferred(toCopy)
            return toCopy
        }

        override fun getUri(): Uri = uri

        override fun close() {
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}

/**
 * 离线清单兜底数据源：优先走上游 HTTP；当网络不可达/请求失败且本地存有该播放列表的离线快照时，
 * 直接返回本地 `.m3u8` 内容，使已离线或锁定片段在飞行模式下也能直接起播。
 */
@UnstableApi
internal class OfflineManifestFallbackDataSourceFactory(
    private val upstreamFactory: DataSource.Factory,
    private val manifestLookup: (String) -> MediaManifestSnapshot?
) : DataSource.Factory {

    override fun createDataSource(): DataSource = OfflineManifestFallbackDataSource(
        upstream = upstreamFactory.createDataSource(),
        manifestLookup = manifestLookup
    )
}

@UnstableApi
internal class OfflineManifestFallbackDataSource(
    private val upstream: DataSource,
    private val manifestLookup: (String) -> MediaManifestSnapshot?
) : BaseDataSource(/* isNetwork = */ true) {

    private var activeUpstream = false
    private var localBytes: ByteArray? = null
    private var localOffset = 0
    private var openedUri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        openedUri = dataSpec.uri
        return try {
            val len = upstream.open(dataSpec)
            activeUpstream = true
            len
        } catch (ioe: IOException) {
            val snapshot = manifestLookup(dataSpec.uri.toString()) ?: throw ioe
            val bytes = snapshot.mediaPlaylistRaw.toByteArray(Charsets.UTF_8)
            val start = dataSpec.position.toInt().coerceIn(0, bytes.size)
            localBytes = bytes
            localOffset = start
            activeUpstream = false
            transferInitializing(dataSpec)
            transferStarted(dataSpec)
            (bytes.size - start).toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (activeUpstream) return upstream.read(buffer, offset, length)
        val bytes = localBytes ?: return C.RESULT_END_OF_INPUT
        val remaining = bytes.size - localOffset
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val toCopy = minOf(length, remaining)
        System.arraycopy(bytes, localOffset, buffer, offset, toCopy)
        localOffset += toCopy
        bytesTransferred(toCopy)
        return toCopy
    }

    override fun getUri(): Uri? = if (activeUpstream) upstream.uri else openedUri

    override fun close() {
        if (activeUpstream) {
            activeUpstream = false
            upstream.close()
        } else if (localBytes != null) {
            localBytes = null
            transferEnded()
        }
        openedUri = null
    }
}

/**
 * 在 [CacheDataSink] 外层统计真正写入缓存的字节数。
 * SimpleCache.cacheSpace 会随 LRU 淘汰回落，不能反映写入速率；
 * 这里按写入调用累加，缓存满后仍能统计到持续写入。
 */
@UnstableApi
internal class CountingCacheDataSinkFactory(
    cache: Cache,
    private val onBytesWritten: (Long) -> Unit
) : DataSink.Factory {

    private val delegateFactory = CacheDataSink.Factory()
        .setCache(cache)
        .setBufferSize(MediaCache.SINK_BUFFER_SIZE_BYTES)

    override fun createDataSink(): DataSink = CountingDataSink(
        delegate = delegateFactory.createDataSink(),
        onBytesWritten = onBytesWritten
    )
}

@UnstableApi
internal class CountingDataSink(
    private val delegate: DataSink,
    private val onBytesWritten: (Long) -> Unit
) : DataSink {

    override fun open(dataSpec: DataSpec) {
        delegate.open(dataSpec)
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        delegate.write(buffer, offset, length)
        onBytesWritten(length.toLong())
    }

    override fun close() {
        delegate.close()
    }
}
