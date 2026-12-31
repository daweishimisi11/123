package com.av123.video.data.importing

import com.av123.video.data.db.AppJson
import java.io.File

/**
 * 导入任务原子 JSON 持久化（零 Room Migration 风险）：
 * - 通过临时文件写入后原子替换主文件，防止写一半被杀导致 JSON 损坏；
 * - 读取失败时安全返回 null。
 */
class FavoriteImportStore(private val file: File) {

    @Synchronized
    fun load(): FavoriteImportTask? {
        if (!file.exists()) return null
        return runCatching {
            val content = file.readText(Charsets.UTF_8)
            if (content.isBlank()) return@runCatching null
            AppJson.decodeFromString(FavoriteImportTask.serializer(), content)
        }.getOrNull()
    }

    @Synchronized
    fun save(task: FavoriteImportTask) {
        runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmp = File(parent, "${file.name}.tmp")
            val json = AppJson.encodeToString(FavoriteImportTask.serializer(), task)
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                if (file.exists()) file.delete()
                tmp.renameTo(file)
            }
        }
    }

    @Synchronized
    fun clear() {
        runCatching {
            if (file.exists()) file.delete()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            if (tmp.exists()) tmp.delete()
        }
    }
}
