package com.av123.video.data.playback

import kotlinx.serialization.json.Json
import java.io.File

/**
 * 独立 MP4 下载索引与文件存储（无 Android Context 依赖，可直接 JVM 单测）：
 * - 索引采用临时文件写入 + 原子重命名，降低进程强杀时的 JSON 损坏风险；
 * - 进行中文件使用 `.part` 后缀，仅在整片完整落盘后原子重命名为 `.mp4`，避免半成品被当作离线视频播放。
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

    fun loadReconciled(): List<Mp4DownloadEntry> = synchronized(lock) {
        if (!indexFile.isFile) return emptyList()
        val raw = runCatching { indexFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (raw.isBlank()) return emptyList()
        val snapshot = runCatching {
            json.decodeFromString(Mp4DownloadIndexSnapshot.serializer(), raw)
        }.getOrNull() ?: return emptyList()
        val reconciled = reconcileMp4EntriesOnStartup(
            entries = snapshot.entries,
            fileLengthProvider = { name -> finalFileOf(name).let { if (it.isFile) it.length() else 0L } },
            partLengthProvider = { name -> partFileOf(name).let { if (it.isFile) it.length() else 0L } }
        )
        if (reconciled != snapshot.entries) {
            saveAllLocked(reconciled)
        }
        reconciled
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

    fun ensureBaseDir(): Boolean = baseDir.exists() || baseDir.mkdirs()
}
