package com.av123.video.data.playback

import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 独立 MP4 下载索引与文件存储（无 Android Context 依赖，可直接 JVM 单测）：
 * - 索引采用临时文件写入 + 原子重命名，降低进程强杀时的 JSON 损坏风险；
 * - 单线程进行中文件使用 `.part` 后缀，多线程使用 `.part.{index}` 独立分片文件，
 *   仅在全部分片完整落盘并校验总字节数一致后按序合并并原子重命名为 `.mp4`，避免半成品被当作离线视频播放。
 */
internal class Mp4DownloadStore(
    val baseDir: File
) {
    private val lock = Any()
    private val indexFile = File(baseDir, MP4_DOWNLOAD_INDEX_FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun finalFileOf(fileName: String): File = File(baseDir, fileName)

    fun partFileOf(fileName: String): File = File(baseDir, "$fileName.part")

    fun segmentPartFileOf(fileName: String, segmentIndex: Int): File =
        File(baseDir, "$fileName.part.$segmentIndex")

    fun mergeTempFileOf(fileName: String): File = File(baseDir, "$fileName.merge")

    fun currentDiskBytes(entry: Mp4DownloadEntry): Long =
        if (entry.segments.isNotEmpty()) {
            entry.segments.sumOf { seg ->
                segmentPartFileOf(entry.fileName, seg.index)
                    .let { if (it.isFile) it.length().coerceIn(0L, seg.totalBytes) else 0L }
            }
        } else {
            partFileOf(entry.fileName).let { if (it.isFile) it.length().coerceAtLeast(0L) else 0L }
        }

    fun hasAnySegmentPartFiles(fileName: String): Boolean {
        val prefix = "$fileName.part."
        return baseDir.listFiles()?.any { it.isFile && it.name.startsWith(prefix) } == true
    }

    fun loadReconciled(): List<Mp4DownloadEntry> = synchronized(lock) {
        cleanupStaleMergeTempFiles()
        if (!indexFile.isFile) return emptyList()
        val raw = runCatching { indexFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (raw.isBlank()) return emptyList()
        val snapshot = runCatching {
            json.decodeFromString(Mp4DownloadIndexSnapshot.serializer(), raw)
        }.getOrNull() ?: return emptyList()
        val reconciled = reconcileMp4EntriesOnStartup(
            entries = snapshot.entries,
            fileLengthProvider = { name -> finalFileOf(name).let { if (it.isFile) it.length() else 0L } },
            partLengthProvider = { name -> partFileOf(name).let { if (it.isFile) it.length() else 0L } },
            segmentPartLengthProvider = { name, idx ->
                segmentPartFileOf(name, idx).let { if (it.isFile) it.length() else 0L }
            }
        )
        if (reconciled != snapshot.entries) {
            saveAllLocked(reconciled)
        }
        reconciled
    }

    private fun cleanupStaleMergeTempFiles() {
        runCatching {
            baseDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".merge") }
                ?.forEach { it.delete() }
        }
    }

    fun saveAll(entries: List<Mp4DownloadEntry>) = synchronized(lock) {
        saveAllLocked(entries)
    }

    private fun saveAllLocked(entries: List<Mp4DownloadEntry>) {
        runCatching {
            if (!baseDir.exists()) baseDir.mkdirs()
            val encoded = json.encodeToString(
                Mp4DownloadIndexSnapshot.serializer(),
                Mp4DownloadIndexSnapshot(entries = entries)
            )
            val tmp = File(baseDir, "$MP4_DOWNLOAD_INDEX_FILE_NAME.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (indexFile.exists()) indexFile.delete()
            if (!tmp.renameTo(indexFile)) {
                indexFile.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun deleteFiles(fileName: String) {
        if (fileName.isBlank()) return
        runCatching { finalFileOf(fileName).delete() }
        runCatching { partFileOf(fileName).delete() }
        runCatching { mergeTempFileOf(fileName).delete() }
        deleteSegmentPartFiles(fileName)
    }

    fun deleteSegmentPartFiles(fileName: String) {
        if (fileName.isBlank()) return
        val prefix = "$fileName.part."
        runCatching {
            baseDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith(prefix) }
                ?.forEach { it.delete() }
        }
    }

    /** 将 `.part` 原子提交为正式 `.mp4`；失败时返回 false */
    fun commitPartFile(fileName: String): Boolean {
        val part = partFileOf(fileName)
        val target = finalFileOf(fileName)
        if (!part.isFile || part.length() <= 0L) return false
        if (target.exists() && !target.delete()) return false
        if (part.renameTo(target)) return true
        return runCatching {
            part.copyTo(target, overwrite = true)
            part.delete()
            target.isFile && target.length() > 0L
        }.getOrDefault(false)
    }

    /**
     * 按分片序号顺序校验并合并 `.part.{index}` 为正式 `.mp4`：
     * 1. 先逐片核对磁盘长度与规划区间严格一致；
     * 2. 合并到临时 `.merge` 并复核总字节数；
     * 3. 原子重命名为 `.mp4` 后再清理全部分片临时文件（合并异常时保留分片供重试）。
     */
    fun commitSegmentedFiles(
        fileName: String,
        segments: List<Mp4SegmentState>,
        expectedTotalBytes: Long
    ): Boolean {
        if (segments.isEmpty() || expectedTotalBytes <= 0L) return false
        val ordered = segments.sortedBy { it.index }
        var sum = 0L
        for (seg in ordered) {
            val file = segmentPartFileOf(fileName, seg.index)
            if (!file.isFile || file.length() != seg.totalBytes) {
                return false
            }
            sum += seg.totalBytes
        }
        if (sum != expectedTotalBytes) return false

        val mergeFile = mergeTempFileOf(fileName)
        val targetFile = finalFileOf(fileName)
        val merged = runCatching {
            if (mergeFile.exists()) mergeFile.delete()
            val buffer = ByteArray(64 * 1024)
            FileOutputStream(mergeFile, false).use { out ->
                for (seg in ordered) {
                    val segFile = segmentPartFileOf(fileName, seg.index)
                    FileInputStream(segFile).use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (read > 0) out.write(buffer, 0, read)
                        }
                    }
                }
                out.flush()
            }
            if (!mergeFile.isFile || mergeFile.length() != expectedTotalBytes) {
                mergeFile.delete()
                return@runCatching false
            }
            if (targetFile.exists() && !targetFile.delete()) {
                mergeFile.delete()
                return@runCatching false
            }
            if (!mergeFile.renameTo(targetFile)) {
                mergeFile.copyTo(targetFile, overwrite = true)
                mergeFile.delete()
            }
            targetFile.isFile && targetFile.length() == expectedTotalBytes
        }.getOrDefault(false)

        if (!merged) {
            runCatching { mergeFile.delete() }
            return false
        }
        deleteSegmentPartFiles(fileName)
        runCatching { partFileOf(fileName).delete() }
        return true
    }

    fun ensureBaseDir(): Boolean = baseDir.exists() || baseDir.mkdirs()
}
