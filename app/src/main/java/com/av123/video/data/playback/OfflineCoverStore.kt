package com.av123.video.data.playback

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.av123.video.data.net.HttpClient
import okhttp3.Request
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

/**
 * 离线视频封面持久化仓库（`filesDir/offline-covers`）：
 * 锁定或手动离线缓存影片时把封面图保存独立副本（优先零流量从 Coil 磁盘缓存拷贝，
 * 未命中再经 HTTP 拉取），即使自动图片缓存被清理或淘汰，断网状态下封面依然可正常展示。
 */
object OfflineCoverStore {

    internal const val DIR_NAME = "offline-covers"

    fun existingCoverFile(context: Context, coverUrl: String): File? {
        if (coverUrl.isBlank()) return null
        val file = coverFileForUrl(context.applicationContext, coverUrl)
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun ensureCached(context: Context, coverUrl: String): Boolean {
        if (coverUrl.isBlank()) return false
        val appContext = context.applicationContext
        val target = coverFileForUrl(appContext, coverUrl)
        if (target.isFile && target.length() > 0L) return true
        target.parentFile?.mkdirs()

        val copiedFromCoil = runCatching {
            appContext.imageLoader.diskCache?.openSnapshot(coverUrl)?.use { snapshot ->
                val src = snapshot.data.toFile()
                if (!src.isFile || src.length() <= 0L) return@use false
                writeAtomically(target) { out ->
                    src.inputStream().use { input -> input.copyTo(out) }
                }
            } ?: false
        }.getOrDefault(false)
        if (copiedFromCoil) return true

        return runCatching {
            val request = Request.Builder().url(coverUrl).get().build()
            HttpClient.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                writeAtomically(target) { out ->
                    response.body.byteStream().use { input -> input.copyTo(out) }
                }
            }
        }.getOrDefault(false)
    }

    fun deleteCover(context: Context, coverUrl: String) {
        if (coverUrl.isBlank()) return
        runCatching {
            coverFileForUrl(context.applicationContext, coverUrl).delete()
        }
    }

    private inline fun writeAtomically(target: File, writer: (OutputStream) -> Unit): Boolean {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.outputStream().use(writer)
        if (temp.length() <= 0L) {
            temp.delete()
            return false
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return true
    }

    private fun coverFileForUrl(context: Context, coverUrl: String): File {
        val dir = File(context.filesDir, DIR_NAME)
        val digest = MessageDigest.getInstance("SHA-256").digest(coverUrl.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$name.img")
    }
}
