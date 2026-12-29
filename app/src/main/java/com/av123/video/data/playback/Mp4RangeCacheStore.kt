package com.av123.video.data.playback

import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile

/** 缓存查询结果 */
internal sealed interface Mp4RangeLookupResult {
    data class Hit(val span: Mp4RangeSpan, val file: File) : Mp4RangeLookupResult
    data class Miss(val nextSpanStart: Long?) : Mp4RangeLookupResult
}

/**
 * 独立在线 MP4 字节块 Range 缓存磁盘存储（无 Android Context 依赖，可直接 JVM 单测）：
 * - 目录结构：`<baseDir>/mp4-range-cache-index.json` + `<baseDir>/<entryId>/<start>-<end>.blk`；
 * - 所有写入先写 `.tmp` 再原子重命名为 `.blk`，杜绝半写损坏；
 * - 索引写入采用 `.tmp` + 原子重命名，`touch` 仅节流持久化，避免每次命中高频刷盘。
 */
internal class Mp4RangeCacheStore(
    val baseDir: File,
    initialMaxBytes: Long = DEFAULT_MP4_RANGE_CACHE_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val indexFile = File(baseDir, MP4_RANGE_CACHE_INDEX_FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val entriesByKey = LinkedHashMap<String, Mp4RangeCacheEntry>()
    private var maxBytes: Long = initialMaxBytes.coerceAtLeast(MIN_MP4_RANGE_CACHE_BYTES)
    private var dirtyTouchCount = 0
    private var lastPersistMs = 0L

    init {
        loadAndReconcile()
    }

    private fun entryDirOf(entryId: String): File = File(baseDir, entryId)

    private fun spanFileOf(entryId: String, fileName: String): File =
        File(entryDirOf(entryId), fileName)

    private fun loadAndReconcile() = synchronized(lock) {
        if (!baseDir.exists()) {
            baseDir.mkdirs()
        }
        cleanupTempFilesAndOrphansLocked(keepEntryIds = null)
        val raw = runCatching {
            if (indexFile.isFile) indexFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        val decoded = if (raw.isBlank()) {
            Mp4RangeCacheIndexSnapshot()
        } else {
            runCatching {
                json.decodeFromString<Mp4RangeCacheIndexSnapshot>(raw)
            }.getOrDefault(Mp4RangeCacheIndexSnapshot())
        }
        val reconciled = reconcileMp4RangeEntriesOnStartup(
            entries = decoded.entries,
            spanLengthProvider = { entryId, fileName ->
                spanFileOf(entryId, fileName).let { if (it.isFile) it.length() else -1L }
            }
        )
        entriesByKey.clear()
        for (entry in reconciled) {
            entriesByKey[entry.cacheKey] = entry
        }
        cleanupTempFilesAndOrphansLocked(keepEntryIds = reconciled.map { it.entryId }.toSet())
        if (reconciled.size != decoded.entries.size ||
            reconciled.sumOf { it.spans.size } != decoded.entries.sumOf { it.spans.size }
        ) {
            persistIndexLocked()
        }
    }

    /** 清理残留 `.tmp` 文件；当 [keepEntryIds] 非空时同时删除无索引引用的孤儿目录 */
    private fun cleanupTempFilesAndOrphansLocked(keepEntryIds: Set<String>?) {
        val children = baseDir.listFiles() ?: return
        for (child in children) {
            if (child.name == MP4_RANGE_CACHE_INDEX_FILE_NAME ||
                child.name == "$MP4_RANGE_CACHE_INDEX_FILE_NAME.tmp"
            ) {
                if (child.name.endsWith(".tmp")) runCatching { child.delete() }
                continue
            }
            if (child.isDirectory) {
                if (keepEntryIds != null && child.name !in keepEntryIds) {
                    runCatching { child.deleteRecursively() }
                    continue
                }
                child.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".tmp")) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
        // 同时清理已知条目目录里未在索引登记的孤儿 .blk 文件
        if (keepEntryIds != null) {
            for (entry in entriesByKey.values) {
                val validNames = entry.spans.mapTo(HashSet(entry.spans.size)) { it.fileName }
                entryDirOf(entry.entryId).listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".blk") && f.name !in validNames) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
    }

    private fun persistIndexLocked() {
        runCatching {
            if (!baseDir.exists()) baseDir.mkdirs()
            val snapshot = Mp4RangeCacheIndexSnapshot(
                schemaVersion = 1,
                entries = entriesByKey.values.toList()
            )
            val tmpFile = File(baseDir, "$MP4_RANGE_CACHE_INDEX_FILE_NAME.tmp")
            val encoded = json.encodeToString(Mp4RangeCacheIndexSnapshot.serializer(), snapshot)
            FileOutputStream(tmpFile).use { fos ->
                fos.write(encoded.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
            if (indexFile.exists() && !tmpFile.renameTo(indexFile)) {
                indexFile.delete()
                if (!tmpFile.renameTo(indexFile)) {
                    indexFile.writeText(encoded, Charsets.UTF_8)
                    tmpFile.delete()
                }
            } else if (!indexFile.exists() && !tmpFile.renameTo(indexFile)) {
                indexFile.writeText(encoded, Charsets.UTF_8)
                tmpFile.delete()
            }
            dirtyTouchCount = 0
            lastPersistMs = clock()
        }
    }

    fun getMaxBytes(): Long = synchronized(lock) { maxBytes }

    fun setMaxBytes(bytes: Long, protectedVideoId: String? = null): Long = synchronized(lock) {
        maxBytes = bytes.coerceAtLeast(MIN_MP4_RANGE_CACHE_BYTES)
        evictToLimitLocked(protectedVideoId = protectedVideoId)
    }

    fun evictToLimit(protectedVideoId: String? = null): Long = synchronized(lock) {
        evictToLimitLocked(protectedVideoId = protectedVideoId)
    }

    private fun evictToLimitLocked(
        protectedVideoId: String? = null,
        protectedEntryId: String? = null
    ): Long {
        val protectId = protectedEntryId ?: protectedVideoId?.takeIf { it.isNotBlank() }?.let { vid ->
            entriesByKey.values.firstOrNull { it.videoId == vid }?.entryId
        }
        val toEvict = selectMp4RangeSpansToEvict(
            entries = entriesByKey.values.toList(),
            maxBytes = maxBytes,
            protectedEntryId = protectId
        )
        if (toEvict.isEmpty()) return 0L

        val evictedByEntry = toEvict.groupBy({ it.first }, { it.second.fileName })
        var freed = 0L
        val keysToRemove = ArrayList<String>()
        for ((key, entry) in entriesByKey) {
            val dropNames = evictedByEntry[entry.entryId]?.toSet() ?: continue
            val kept = ArrayList<Mp4RangeSpan>(entry.spans.size)
            for (span in entry.spans) {
                if (span.fileName in dropNames) {
                    val file = spanFileOf(entry.entryId, span.fileName)
                    if (file.isFile) {
                        val len = file.length()
                        if (file.delete()) freed += len
                    }
                } else {
                    kept += span
                }
            }
            if (kept.isEmpty()) {
                keysToRemove += key
                runCatching { entryDirOf(entry.entryId).deleteRecursively() }
            } else {
                entriesByKey[key] = entry.copy(spans = kept)
            }
        }
        keysToRemove.forEach { entriesByKey.remove(it) }
        persistIndexLocked()
        return freed
    }

    fun stats(clearable: Boolean = true): Mp4RangeCacheStats = synchronized(lock) {
        var bytes = 0L
        var spans = 0
        for (entry in entriesByKey.values) {
            bytes += entry.cachedBytes
            spans += entry.spans.size
        }
        Mp4RangeCacheStats(
            totalBytes = bytes,
            spanCount = spans,
            entryCount = entriesByKey.size,
            clearable = clearable
        )
    }

    fun totalBytes(): Long = synchronized(lock) {
        entriesByKey.values.sumOf { it.cachedBytes }
    }

    fun listEntries(): List<Mp4RangeCacheEntry> = synchronized(lock) {
        entriesByKey.values.toList().sortedByDescending { it.lastTouchMs }
    }

    fun hasCachedSpansForVideo(videoId: String): Boolean = synchronized(lock) {
        videoId.isNotBlank() && entriesByKey.values.any { it.videoId == videoId && it.spans.isNotEmpty() }
    }

    /** 快速检查索引中是否存在该 [cacheKey] 的潜在缓存（不扫磁盘），用于决定是否需要预探测复用 */
    fun hasPotentialCache(cacheKey: String): Boolean = synchronized(lock) {
        if (cacheKey.isBlank()) return@synchronized false
        val entry = entriesByKey[cacheKey] ?: return@synchronized false
        entry.totalLength > 0L && entry.spans.isNotEmpty()
    }

    /**
     * 在 [lock] 保护下返回与 `cacheKey + expectedTotalLength` 严格匹配的已落盘连续区间（只读快照）。
     * 会逐块校验磁盘 `.blk` 文件存在且长度精确匹配 `span.length`。
     */
    fun cachedContiguousIntervals(
        cacheKey: String,
        expectedTotalLength: Long
    ): List<ByteInterval> = synchronized(lock) {
        if (cacheKey.isBlank() || expectedTotalLength <= 0L) return@synchronized emptyList()
        val entry = entriesByKey[cacheKey] ?: return@synchronized emptyList()
        if (entry.totalLength != expectedTotalLength) return@synchronized emptyList()
        val valid = entry.spans
            .filter { span ->
                span.start >= 0L &&
                    span.end > span.start &&
                    span.start < expectedTotalLength &&
                    spanFileOf(entry.entryId, span.fileName).let { f ->
                        f.isFile && f.length() == span.length
                    }
            }
            .map { span ->
                ByteInterval(
                    start = span.start,
                    end = span.end.coerceAtMost(expectedTotalLength)
                )
            }
        mergeContiguousByteIntervals(valid)
    }

    /**
     * 在 [lock] 保护下严格按 `cacheKey + expectedTotalLength` 匹配并将 `[start, endExclusive)`
     * 安全拷贝至 [destFile]（先写同目录临时文件再原子重命名），彻底杜绝与 LRU 淘汰/一键清理并发竞态。
     * 仅当区间被完整覆盖且拷贝字节数精确一致时返回 `true`。
     */
    fun copyRangeToFile(
        cacheKey: String,
        expectedTotalLength: Long,
        start: Long,
        endExclusive: Long,
        destFile: File
    ): Boolean = synchronized(lock) {
        if (cacheKey.isBlank() ||
            expectedTotalLength <= 0L ||
            start < 0L ||
            endExclusive <= start ||
            endExclusive > expectedTotalLength
        ) {
            return@synchronized false
        }
        val entry = entriesByKey[cacheKey] ?: return@synchronized false
        if (entry.totalLength != expectedTotalLength) return@synchronized false

        val candidate = ByteInterval(start = start, end = endExclusive)
        val validSpans = entry.spans
            .filter { span ->
                span.end > start &&
                    span.start < endExclusive &&
                    spanFileOf(entry.entryId, span.fileName).let { f ->
                        f.isFile && f.length() == span.length
                    }
            }
            .sortedBy { it.start }
        if (validSpans.isEmpty()) return@synchronized false
        if (subtractByteIntervals(candidate, validSpans.map { it.toInterval() }).isNotEmpty()) {
            return@synchronized false
        }

        val parentDir = destFile.parentFile ?: baseDir
        if (!parentDir.exists() && !parentDir.mkdirs()) return@synchronized false
        val tmpFile = File(parentDir, "${destFile.name}.copytmp")
        val expectedBytes = endExclusive - start
        val buffer = ByteArray(COPY_BUFFER_BYTES)

        val copiedOk = runCatching {
            if (tmpFile.exists()) tmpFile.delete()
            var cursor = start
            var totalCopied = 0L
            FileOutputStream(tmpFile, false).use { out ->
                for (span in validSpans) {
                    if (cursor >= endExclusive) break
                    if (span.end <= cursor) continue
                    val copyStart = maxOf(span.start, cursor)
                    val copyEnd = minOf(span.end, endExclusive)
                    val toCopy = copyEnd - copyStart
                    if (toCopy <= 0L) continue
                    val spanFile = spanFileOf(entry.entryId, span.fileName)
                    RandomAccessFile(spanFile, "r").use { raf ->
                        raf.seek(copyStart - span.start)
                        var remaining = toCopy
                        while (remaining > 0L) {
                            val chunk = minOf(remaining, buffer.size.toLong()).toInt()
                            val n = raf.read(buffer, 0, chunk)
                            if (n <= 0) {
                                throw IOException("Unexpected EOF while copying cached span ${span.fileName}")
                            }
                            out.write(buffer, 0, n)
                            remaining -= n.toLong()
                            totalCopied += n.toLong()
                        }
                    }
                    cursor = copyEnd
                }
                out.fd.sync()
            }
            if (totalCopied != expectedBytes || !tmpFile.isFile || tmpFile.length() != expectedBytes) {
                tmpFile.delete()
                return@runCatching false
            }
            if (destFile.exists() && !destFile.delete()) {
                tmpFile.delete()
                return@runCatching false
            }
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
            destFile.isFile && destFile.length() == expectedBytes
        }.getOrDefault(false)

        if (!copiedOk) {
            runCatching { tmpFile.delete() }
        }
        copiedOk
    }

    fun getTotalLength(cacheKey: String): Long = synchronized(lock) {
        entriesByKey[cacheKey]?.totalLength ?: -1L
    }

    fun updateTotalLength(meta: Mp4RangeEntryMeta, totalLength: Long) = synchronized(lock) {
        if (totalLength <= 0L) return@synchronized
        val existing = entriesByKey[meta.cacheKey] ?: return@synchronized
        if (existing.totalLength == totalLength) return@synchronized
        entriesByKey[meta.cacheKey] = existing.copy(totalLength = totalLength)
        persistIndexLocked()
    }

    fun lookupSpan(cacheKey: String, offset: Long): Mp4RangeLookupResult = synchronized(lock) {
        val entry = entriesByKey[cacheKey] ?: return@synchronized Mp4RangeLookupResult.Miss(null)
        val hit = findCoveringSpan(entry.spans, offset)
        if (hit != null) {
            val file = spanFileOf(entry.entryId, hit.fileName)
            if (file.isFile && file.length() == hit.length) {
                return@synchronized Mp4RangeLookupResult.Hit(hit, file)
            }
            // 磁盘文件丢失：即时剔除脏记录
            val cleaned = entry.spans.filterNot { it.fileName == hit.fileName }
            if (cleaned.isEmpty()) {
                entriesByKey.remove(cacheKey)
            } else {
                entriesByKey[cacheKey] = entry.copy(spans = cleaned)
            }
            persistIndexLocked()
            return@synchronized Mp4RangeLookupResult.Miss(
                findNextSpanStartAfter(cleaned, offset)
            )
        }
        Mp4RangeLookupResult.Miss(findNextSpanStartAfter(entry.spans, offset))
    }

    fun touchSpan(cacheKey: String, fileName: String) = synchronized(lock) {
        val entry = entriesByKey[cacheKey] ?: return@synchronized
        val now = clock()
        var changed = false
        val updatedSpans = entry.spans.map { span ->
            if (span.fileName == fileName) {
                changed = true
                span.copy(lastTouchMs = now)
            } else {
                span
            }
        }
        if (!changed) return@synchronized
        entriesByKey[cacheKey] = entry.copy(spans = updatedSpans, lastTouchMs = now)
        dirtyTouchCount++
        if (dirtyTouchCount >= TOUCH_PERSIST_BATCH || now - lastPersistMs >= TOUCH_PERSIST_INTERVAL_MS) {
            persistIndexLocked()
        }
    }

    /** 刷新内存中尚未落盘的 LRU 时间戳 */
    fun flushPendingTouches() = synchronized(lock) {
        if (dirtyTouchCount > 0) {
            persistIndexLocked()
        }
    }

    /**
     * 将连续字节 `[start, start + length)` 写入磁盘：
     * - 自动剔除与既有缓存块重叠的部分，保证同条目下所有块严格两两不相交；
     * - 原子写入 `.tmp` → `.blk`，写入后立即按 [maxBytes] 执行块级 LRU 淘汰。
     */
    fun commitChunk(
        meta: Mp4RangeEntryMeta,
        start: Long,
        data: ByteArray,
        length: Int,
        totalLength: Long = -1L
    ): List<Mp4RangeSpan> = synchronized(lock) {
        if (meta.cacheKey.isBlank() || start < 0L || length <= 0 || length > data.size) {
            return@synchronized emptyList()
        }
        val candidate = ByteInterval(start = start, end = start + length.toLong())
        val existing = entriesByKey[meta.cacheKey]
        val entryId = existing?.entryId ?: hashMp4RangeEntryId(meta.cacheKey)
        val gaps = subtractByteIntervals(
            candidate = candidate,
            existing = existing?.spans?.map { it.toInterval() }.orEmpty()
        )
        if (gaps.isEmpty()) {
            if (totalLength > 0L && existing != null && existing.totalLength != totalLength) {
                entriesByKey[meta.cacheKey] = existing.copy(totalLength = totalLength)
                persistIndexLocked()
            }
            return@synchronized emptyList()
        }

        val dir = entryDirOf(entryId)
        if (!dir.exists() && !dir.mkdirs()) return@synchronized emptyList()

        val now = clock()
        val added = ArrayList<Mp4RangeSpan>(gaps.size)
        for (gap in gaps) {
            val fileName = buildMp4RangeSpanFileName(gap.start, gap.end)
            val tmpFile = File(dir, "$fileName.tmp")
            val finalFile = File(dir, fileName)
            val offsetInData = (gap.start - start).toInt()
            val writeLen = gap.length.toInt()
            val wroteOk = runCatching {
                FileOutputStream(tmpFile).use { fos ->
                    fos.write(data, offsetInData, writeLen)
                    fos.fd.sync()
                }
                if (finalFile.exists()) finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.delete()
                    false
                } else {
                    true
                }
            }.getOrDefault(false)
            if (wroteOk) {
                added += Mp4RangeSpan(
                    start = gap.start,
                    end = gap.end,
                    fileName = fileName,
                    lastTouchMs = now
                )
            } else {
                runCatching { tmpFile.delete() }
            }
        }
        if (added.isEmpty()) return@synchronized emptyList()

        val mergedSpans = (existing?.spans.orEmpty() + added).sortedBy { it.start }
        val resolvedTotal = if (totalLength > 0L) totalLength else (existing?.totalLength ?: -1L)
        val updatedEntry = Mp4RangeCacheEntry(
            cacheKey = meta.cacheKey,
            entryId = entryId,
            videoId = meta.videoId.ifBlank { existing?.videoId.orEmpty() },
            siteId = meta.siteId.ifBlank { existing?.siteId.orEmpty() },
            episodeIndex = meta.episodeIndex,
            title = meta.title.ifBlank { existing?.title.orEmpty() },
            code = meta.code.ifBlank { existing?.code.orEmpty() },
            coverUrl = meta.coverUrl.ifBlank { existing?.coverUrl.orEmpty() },
            totalLength = resolvedTotal,
            spans = mergedSpans,
            lastTouchMs = now
        )
        entriesByKey[meta.cacheKey] = updatedEntry
        // 先尝试只淘汰其他影片，不足时再淘汰本条目更旧的块（刚写入的块拥有最新时间戳不会被立刻删）
        evictToLimitLocked(protectedEntryId = entryId)
        persistIndexLocked()
        added
    }

    fun removeVideo(videoId: String): Long = synchronized(lock) {
        if (videoId.isBlank()) return@synchronized 0L
        var freed = 0L
        val keys = entriesByKey.filterValues { it.videoId == videoId }.keys.toList()
        for (key in keys) {
            val removed = entriesByKey.remove(key) ?: continue
            freed += removed.cachedBytes
            runCatching { entryDirOf(removed.entryId).deleteRecursively() }
        }
        if (keys.isNotEmpty()) persistIndexLocked()
        freed
    }

    fun clearAll(): Long = synchronized(lock) {
        val freed = entriesByKey.values.sumOf { it.cachedBytes }
        entriesByKey.clear()
        runCatching {
            baseDir.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
        dirtyTouchCount = 0
        lastPersistMs = clock()
        freed
    }

    private companion object {
        const val TOUCH_PERSIST_BATCH = 8
        const val TOUCH_PERSIST_INTERVAL_MS = 10_000L
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
