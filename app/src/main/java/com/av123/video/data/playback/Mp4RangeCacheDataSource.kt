package com.av123.video.data.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.RandomAccessFile

/** 抽象上游字节流，便于在不依赖 Android `Uri` 的纯 JVM 单测中完整验证 [Mp4RangeStreamSession] */
internal interface Mp4RangeUpstream {
    fun open(position: Long, length: Long): Long
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
    fun currentUriString(): String?
    fun responseHeaders(): Map<String, List<String>>
    fun close()
}

/**
 * 在线 MP4 字节块 Range 缓存流式会话（纯逻辑，零 Android `Uri` 依赖）：
 * - 对任意长度的 `Range: bytes=0-`（`C.LENGTH_UNSET`）采用固定 4 MiB 惰性流式写盘缓冲，
 *   严控内存占用为 O(1)，且仅在满块（4 MiB）或真实 EOF 时才落盘，彻底杜绝碎文件；
 * - 命中已缓存字节块时直接从磁盘 `.blk` 零流量读取并更新 LRU；
 * - 遇到未缓存空洞时，若后方已有缓存块则自动将上游 `Range` 裁剪至空洞末尾，避免重复下载；
 * - 上游抛出的异常（如 `HttpDataSource.InvalidResponseCodeException` 403 / `'Wrong IP'`）原样透传；
 * - 写入受 [canWriteDisk] 门禁控制（兼容 30 秒观看门槛与「仅内存不写闪存」设置），已落盘块仍保持只读命中。
 * - 存储实例通过 [storeProvider] 惰性获取，确保目录扫描与索引对账发生在 ExoPlayer 加载线程而非主线程。
 */
@UnstableApi
internal class Mp4RangeStreamSession(
    private val storeProvider: () -> Mp4RangeCacheStore,
    private val upstream: Mp4RangeUpstream,
    private val metaProvider: (uriString: String) -> Mp4RangeEntryMeta,
    private val canWriteDisk: (videoId: String) -> Boolean,
    private val onPreUnlockChunk: ((meta: Mp4RangeEntryMeta, start: Long, data: ByteArray, length: Int, totalLength: Long) -> Unit)? = null,
    private val isMemoryOnlyMode: () -> Boolean = { false },
    blockBytes: Int = DEFAULT_MP4_RANGE_BLOCK_BYTES,
    minFlushBytes: Int = DEFAULT_MP4_RANGE_MIN_FLUSH_BYTES
) {
    constructor(
        store: Mp4RangeCacheStore,
        upstream: Mp4RangeUpstream,
        metaProvider: (uriString: String) -> Mp4RangeEntryMeta,
        canWriteDisk: (videoId: String) -> Boolean,
        onPreUnlockChunk: ((meta: Mp4RangeEntryMeta, start: Long, data: ByteArray, length: Int, totalLength: Long) -> Unit)? = null,
        isMemoryOnlyMode: () -> Boolean = { false },
        blockBytes: Int = DEFAULT_MP4_RANGE_BLOCK_BYTES,
        minFlushBytes: Int = DEFAULT_MP4_RANGE_MIN_FLUSH_BYTES
    ) : this(
        storeProvider = { store },
        upstream = upstream,
        metaProvider = metaProvider,
        canWriteDisk = canWriteDisk,
        onPreUnlockChunk = onPreUnlockChunk,
        isMemoryOnlyMode = isMemoryOnlyMode,
        blockBytes = blockBytes,
        minFlushBytes = minFlushBytes
    )

    @Volatile
    private var storeInstance: Mp4RangeCacheStore? = null

    private fun ensureStore(): Mp4RangeCacheStore =
        storeInstance ?: synchronized(this) {
            storeInstance ?: storeProvider().also { storeInstance = it }
        }

    private var opened: Boolean = false
    private var currentUriString: String? = null
    private var currentMeta: Mp4RangeEntryMeta? = null
    private var position: Long = 0L
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var knownTotalLength: Long = -1L

    private var cacheFile: RandomAccessFile? = null
    private var cacheSpanEnd: Long = -1L

    private var upstreamOpen: Boolean = false
    private var upstreamUriString: String? = null
    private var upstreamBoundedToNextSpan: Boolean = false
    private var upstreamEndExclusive: Long = -1L
    private var upstreamHadError: Boolean = false

    // 固定大小（默认 4 MiB）惰性流式写盘缓冲：仅在实际缓冲回源字节时按需分配，严格 O(1)
    private val writeBufferSize: Int = blockBytes.coerceAtLeast(64 * 1024)
    private val effectiveMinFlushBytes: Int = minFlushBytes.coerceIn(1, writeBufferSize)
    private var writeBuffer: ByteArray? = null
    private var writeBufferStart: Long = -1L
    private var writeBufferLen: Int = 0

    fun activeUriString(): String? = upstreamUriString ?: currentUriString

    fun responseHeaders(): Map<String, List<String>> =
        if (upstreamOpen) upstream.responseHeaders() else emptyMap()

    fun open(uriString: String, startPosition: Long, length: Long): Long {
        closeInternal(flushBuffer = false)
        opened = true
        currentUriString = uriString
        val meta = metaProvider(uriString)
        currentMeta = meta
        position = startPosition.coerceAtLeast(0L)
        bytesRemaining = length
        val store = ensureStore()
        knownTotalLength = store.getTotalLength(meta.cacheKey)
        upstreamHadError = false

        val lookup = store.lookupSpan(meta.cacheKey, position)
        return when (lookup) {
            is Mp4RangeLookupResult.Hit -> {
                openCacheSpan(meta, lookup)
                computeOpenReturnLength()
            }
            is Mp4RangeLookupResult.Miss -> {
                openUpstreamForGap(meta, lookup.nextSpanStart)
                computeOpenReturnLength()
            }
        }
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!opened || bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val meta = currentMeta ?: return C.RESULT_END_OF_INPUT

        while (true) {
            if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

            val raf = cacheFile
            if (raf != null) {
                val spanRemaining = (cacheSpanEnd - position).coerceAtLeast(0L)
                if (spanRemaining <= 0L) {
                    closeCacheSpan()
                    if (!advanceToNextSource(meta)) return C.RESULT_END_OF_INPUT
                    continue
                }
                val toRead = minOf(
                    length.toLong(),
                    spanRemaining,
                    if (bytesRemaining == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else bytesRemaining
                ).toInt()
                val readCount = raf.read(buffer, offset, toRead)
                if (readCount == -1) {
                    closeCacheSpan()
                    if (!advanceToNextSource(meta)) return C.RESULT_END_OF_INPUT
                    continue
                }
                position += readCount
                if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                    bytesRemaining = (bytesRemaining - readCount).coerceAtLeast(0L)
                }
                return readCount
            }

            if (upstreamOpen) {
                val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
                    length
                } else {
                    minOf(length.toLong(), bytesRemaining).toInt()
                }
                val readCount = try {
                    upstream.read(buffer, offset, toRead)
                } catch (io: IOException) {
                    upstreamHadError = true
                    resetWriteBuffer()
                    throw io
                }
                if (readCount == C.RESULT_END_OF_INPUT) {
                    val wasBoundedGap = upstreamBoundedToNextSpan
                    val reachedGapEnd = upstreamEndExclusive > 0L && position >= upstreamEndExclusive
                    if (!(wasBoundedGap && reachedGapEnd) && knownTotalLength <= 0L && position > 0L) {
                        knownTotalLength = position
                        ensureStore().updateTotalLength(meta, knownTotalLength)
                    }
                    flushWriteBuffer(meta)
                    closeUpstream()
                    if (wasBoundedGap && reachedGapEnd) {
                        if (!advanceToNextSource(meta)) return C.RESULT_END_OF_INPUT
                        continue
                    }
                    return C.RESULT_END_OF_INPUT
                }
                if (readCount > 0) {
                    appendToWriteBuffer(meta, position, buffer, offset, readCount)
                    position += readCount
                    if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                        bytesRemaining = (bytesRemaining - readCount).coerceAtLeast(0L)
                    }
                }
                return readCount
            }

            if (!advanceToNextSource(meta)) return C.RESULT_END_OF_INPUT
        }
    }

    fun close() {
        closeInternal(flushBuffer = !upstreamHadError)
        opened = false
        currentUriString = null
        currentMeta = null
        upstreamUriString = null
        upstreamHadError = false
    }

    private fun computeOpenReturnLength(): Long {
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) return bytesRemaining
        if (knownTotalLength > 0L) {
            return (knownTotalLength - position).coerceAtLeast(0L)
        }
        return C.LENGTH_UNSET.toLong()
    }

    private fun advanceToNextSource(meta: Mp4RangeEntryMeta): Boolean {
        if (knownTotalLength > 0L && position >= knownTotalLength) {
            return false
        }
        return when (val lookup = ensureStore().lookupSpan(meta.cacheKey, position)) {
            is Mp4RangeLookupResult.Hit -> {
                openCacheSpan(meta, lookup)
                true
            }
            is Mp4RangeLookupResult.Miss -> {
                openUpstreamForGap(meta, lookup.nextSpanStart)
                true
            }
        }
    }

    private fun openCacheSpan(meta: Mp4RangeEntryMeta, hit: Mp4RangeLookupResult.Hit) {
        val raf = RandomAccessFile(hit.file, "r")
        val seekOffset = (position - hit.span.start).coerceAtLeast(0L)
        raf.seek(seekOffset)
        cacheFile = raf
        cacheSpanEnd = hit.span.end
        ensureStore().touchSpan(meta.cacheKey, hit.span.fileName)
    }

    private fun openUpstreamForGap(meta: Mp4RangeEntryMeta, nextSpanStart: Long?) {
        val requestedLen = bytesRemaining
        val gapMaxLen = if (nextSpanStart != null && nextSpanStart > position) {
            nextSpanStart - position
        } else {
            null
        }
        val effectiveLen: Long
        val boundedToNextSpan: Boolean
        if (gapMaxLen != null && (requestedLen == C.LENGTH_UNSET.toLong() || gapMaxLen < requestedLen)) {
            effectiveLen = gapMaxLen
            boundedToNextSpan = true
        } else {
            effectiveLen = requestedLen
            boundedToNextSpan = false
        }

        val openedLen = upstream.open(position, effectiveLen)
        upstreamOpen = true
        upstreamUriString = upstream.currentUriString() ?: currentUriString
        upstreamBoundedToNextSpan = boundedToNextSpan
        upstreamEndExclusive = if (boundedToNextSpan) position + effectiveLen else -1L
        writeBufferStart = -1L
        writeBufferLen = 0

        val totalFromHeader = extractTotalLengthFromHeaders(upstream.responseHeaders())
        val resolvedTotal = when {
            totalFromHeader > 0L -> totalFromHeader
            !boundedToNextSpan && openedLen != C.LENGTH_UNSET.toLong() && openedLen > 0L ->
                position + openedLen
            else -> -1L
        }
        if (resolvedTotal > 0L) {
            knownTotalLength = resolvedTotal
            ensureStore().updateTotalLength(meta, resolvedTotal)
        }
    }

    private fun appendToWriteBuffer(
        meta: Mp4RangeEntryMeta,
        chunkStart: Long,
        src: ByteArray,
        srcOffset: Int,
        len: Int
    ) {
        if (len <= 0) return
        val allowDisk = canWriteDisk(meta.videoId)
        val allowPreUnlock = !allowDisk && !isMemoryOnlyMode() && onPreUnlockChunk != null
        if (!allowDisk && !allowPreUnlock) {
            resetWriteBuffer()
            return
        }

        val buf = writeBuffer ?: ByteArray(writeBufferSize).also { writeBuffer = it }
        var remaining = len
        var srcCursor = srcOffset
        var posCursor = chunkStart
        while (remaining > 0) {
            if (writeBufferStart < 0L) {
                writeBufferStart = posCursor
                writeBufferLen = 0
            } else if (writeBufferStart + writeBufferLen.toLong() != posCursor) {
                flushWriteBuffer(meta)
                writeBufferStart = posCursor
                writeBufferLen = 0
            }
            val space = buf.size - writeBufferLen
            val copyLen = minOf(remaining, space)
            System.arraycopy(src, srcCursor, buf, writeBufferLen, copyLen)
            writeBufferLen += copyLen
            srcCursor += copyLen
            posCursor += copyLen
            remaining -= copyLen
            if (writeBufferLen >= buf.size) {
                flushWriteBuffer(meta)
            }
        }
    }

    private fun flushWriteBuffer(meta: Mp4RangeEntryMeta) {
        val buf = writeBuffer
        val len = writeBufferLen
        val start = writeBufferStart
        if (buf == null || start < 0L || len <= 0) {
            resetWriteBuffer()
            return
        }
        // 零碎片策略：仅当凑满完整块（默认 4 MiB）或真正到达文件末尾 EOF 时才落盘
        val isFullBlock = len >= effectiveMinFlushBytes
        val isRealEof = knownTotalLength > 0L && start + len.toLong() >= knownTotalLength
        if (!isFullBlock && !isRealEof) {
            resetWriteBuffer()
            return
        }
        val allowDisk = canWriteDisk(meta.videoId)
        if (allowDisk) {
            ensureStore().commitChunk(
                meta = meta,
                start = start,
                data = buf,
                length = len,
                totalLength = knownTotalLength
            )
        } else if (!isMemoryOnlyMode()) {
            onPreUnlockChunk?.invoke(meta, start, buf, len, knownTotalLength)
        }
        resetWriteBuffer()
    }

    private fun resetWriteBuffer() {
        writeBufferStart = -1L
        writeBufferLen = 0
    }

    private fun closeCacheSpan() {
        runCatching { cacheFile?.close() }
        cacheFile = null
        cacheSpanEnd = -1L
    }

    private fun closeUpstream() {
        if (upstreamOpen) {
            runCatching { upstream.close() }
            upstreamOpen = false
        }
        upstreamBoundedToNextSpan = false
        upstreamEndExclusive = -1L
    }

    private fun closeInternal(flushBuffer: Boolean) {
        val meta = currentMeta
        if (flushBuffer && meta != null && upstreamOpen) {
            flushWriteBuffer(meta)
        } else {
            resetWriteBuffer()
        }
        closeCacheSpan()
        closeUpstream()
        if (meta != null) {
            storeInstance?.flushPendingTouches()
        }
    }

    private fun extractTotalLengthFromHeaders(headers: Map<String, List<String>>): Long {
        if (headers.isEmpty()) return -1L
        val contentRange = headers.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
        val parsed = parseContentRangeHeader(contentRange)
        return parsed?.total ?: -1L
    }
}

/** 独立在线 MP4 字节块 Range 缓存数据源（Media3 `DataSource` 薄适配器） */
@UnstableApi
internal class Mp4RangeCacheDataSource(
    storeProvider: () -> Mp4RangeCacheStore,
    private val upstream: DataSource,
    private val metaProvider: (Uri) -> Mp4RangeEntryMeta,
    canWriteDisk: (videoId: String) -> Boolean,
    onPreUnlockChunk: ((meta: Mp4RangeEntryMeta, start: Long, data: ByteArray, length: Int, totalLength: Long) -> Unit)? = null,
    isMemoryOnlyMode: () -> Boolean = { false },
    blockBytes: Int = DEFAULT_MP4_RANGE_BLOCK_BYTES,
    minFlushBytes: Int = DEFAULT_MP4_RANGE_MIN_FLUSH_BYTES
) : DataSource {

    private var baseDataSpec: DataSpec? = null

    private val session = Mp4RangeStreamSession(
        storeProvider = storeProvider,
        upstream = object : Mp4RangeUpstream {
            override fun open(position: Long, length: Long): Long {
                val spec = baseDataSpec ?: throw IOException("Missing base DataSpec")
                return upstream.open(
                    spec.buildUpon()
                        .setPosition(position)
                        .setLength(length)
                        .build()
                )
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                upstream.read(buffer, offset, length)

            override fun currentUriString(): String? = upstream.uri?.toString()

            override fun responseHeaders(): Map<String, List<String>> = upstream.responseHeaders

            override fun close() = upstream.close()
        },
        metaProvider = { uriString -> metaProvider(Uri.parse(uriString)) },
        canWriteDisk = canWriteDisk,
        onPreUnlockChunk = onPreUnlockChunk,
        isMemoryOnlyMode = isMemoryOnlyMode,
        blockBytes = blockBytes,
        minFlushBytes = minFlushBytes
    )

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseDataSpec = dataSpec
        return session.open(
            uriString = dataSpec.uri.toString(),
            startPosition = dataSpec.position,
            length = dataSpec.length
        )
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        session.read(buffer, offset, length)

    override fun getUri(): Uri? =
        upstream.uri ?: baseDataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        session.responseHeaders()

    override fun close() {
        session.close()
        baseDataSpec = null
    }
}

/** [Mp4RangeCacheDataSource] 的 Media3 工厂 */
@UnstableApi
internal class Mp4RangeCacheDataSourceFactory(
    private val storeProvider: () -> Mp4RangeCacheStore,
    private val upstreamFactory: DataSource.Factory,
    private val metaProvider: (Uri) -> Mp4RangeEntryMeta,
    private val canWriteDisk: (videoId: String) -> Boolean,
    private val onPreUnlockChunk: ((meta: Mp4RangeEntryMeta, start: Long, data: ByteArray, length: Int, totalLength: Long) -> Unit)? = null,
    private val isMemoryOnlyMode: () -> Boolean = { false },
    private val blockBytes: Int = DEFAULT_MP4_RANGE_BLOCK_BYTES,
    private val minFlushBytes: Int = DEFAULT_MP4_RANGE_MIN_FLUSH_BYTES
) : DataSource.Factory {
    override fun createDataSource(): DataSource = Mp4RangeCacheDataSource(
        storeProvider = storeProvider,
        upstream = upstreamFactory.createDataSource(),
        metaProvider = metaProvider,
        canWriteDisk = canWriteDisk,
        onPreUnlockChunk = onPreUnlockChunk,
        isMemoryOnlyMode = isMemoryOnlyMode,
        blockBytes = blockBytes,
        minFlushBytes = minFlushBytes
    )
}
