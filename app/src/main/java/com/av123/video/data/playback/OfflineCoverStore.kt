package com.av123.video.data.playback

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.av123.video.data.db.AppJson
import com.av123.video.data.net.HttpClient
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.serialization.Serializable
import okhttp3.Request
import java.io.File
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest

@Serializable
internal data class OfflineCoverIndex(
    val codeToUrl: MutableMap<String, String> = linkedMapOf(),
    val codeIsStandard123: MutableMap<String, Boolean> = linkedMapOf(),
    val urlToCode: MutableMap<String, String> = linkedMapOf()
)

/**
 * 离线视频封面持久化仓库（`filesDir/offline-covers`）：
 * - 按 `VideoCodeNormalizer.normalizeCode` 规范主番号路径统一存盘，同主番号复用 123av 标准封面，
 *   不再为 `-U`/`-L`/原版重复存盘，也不在已有 123av 封面时回写 LTX 封面；
 * - 读取旧数据时兼容 `coverUrl` SHA-256 命名文件，检测到 123av 规范封面时自动清理冗余 LTX 副本；
 * - 锁定或手动离线缓存影片时优先零流量从 Coil 磁盘缓存拷贝，未命中再经 HTTP 拉取。
 */
object OfflineCoverStore {

    internal const val DIR_NAME = "offline-covers"
    private const val INDEX_FILE_NAME = "cover-index.json"
    private val SAFE_FILENAME_CHARS = Regex("""[^A-Za-z0-9._-]""")
    private val indexLock = Any()

    fun existingCoverFile(
        context: Context,
        coverUrl: String,
        codeOrId: String = ""
    ): File? = resolveExistingCoverFile(
        dir = File(context.applicationContext.filesDir, DIR_NAME),
        coverUrl = coverUrl,
        codeOrId = codeOrId
    )

    internal fun hasStandard123Cover(context: Context, codeOrId: String): Boolean =
        hasStandard123CoverInDir(
            dir = File(context.applicationContext.filesDir, DIR_NAME),
            codeOrId = codeOrId
        )

    internal fun mapUrlToCode(context: Context, coverUrl: String, codeOrId: String) {
        if (coverUrl.isBlank()) return
        val normCode = VideoCodeNormalizer.normalizeCode(codeOrId)
        if (normCode.isBlank()) return
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        synchronized(indexLock) {
            val index = loadIndexLocked(dir)
            if (index.urlToCode[coverUrl] != normCode) {
                index.urlToCode[coverUrl] = normCode
                saveIndexLocked(dir, index)
            }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun ensureCached(
        context: Context,
        coverUrl: String,
        codeOrId: String = "",
        isStandard123Cover: Boolean = true,
        fallbackCoverUrl: String = ""
    ): Boolean {
        if (coverUrl.isBlank()) return false
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, DIR_NAME)
        return ensureCachedInDir(
            dir = dir,
            coverUrl = coverUrl,
            codeOrId = codeOrId,
            isStandard123Cover = isStandard123Cover,
            fallbackCoverUrl = fallbackCoverUrl,
            byteFetcher = { targetUrl ->
                fetchFromCoilOrHttp(appContext, targetUrl)
            }
        )
    }

    fun deleteCover(
        context: Context,
        coverUrl: String,
        codeOrId: String = ""
    ) {
        deleteCoverInDir(
            dir = File(context.applicationContext.filesDir, DIR_NAME),
            coverUrl = coverUrl,
            codeOrId = codeOrId
        )
    }

    internal fun resolveExistingCoverFile(
        dir: File,
        coverUrl: String,
        codeOrId: String = ""
    ): File? {
        val hintCode = VideoCodeNormalizer.normalizeCode(codeOrId)
        if (hintCode.isNotBlank()) {
            canonicalCoverFile(dir, hintCode).takeIf { it.isFile && it.length() > 0L }?.let { return it }
        }
        if (coverUrl.isBlank()) return null

        val mappedCode = synchronized(indexLock) {
            loadIndexLocked(dir).urlToCode[coverUrl]
        }
        if (!mappedCode.isNullOrBlank()) {
            canonicalCoverFile(dir, mappedCode).takeIf { it.isFile && it.length() > 0L }?.let { return it }
        }

        coverFileForUrl(dir, coverUrl).takeIf { it.isFile && it.length() > 0L }?.let { return it }

        val inferredCode = inferCodeFromCoverUrlPath(coverUrl)
        if (inferredCode.isNotBlank()) {
            canonicalCoverFile(dir, inferredCode).takeIf { it.isFile && it.length() > 0L }?.let { return it }
        }
        return null
    }

    internal fun hasStandard123CoverInDir(dir: File, codeOrId: String): Boolean {
        val normCode = VideoCodeNormalizer.normalizeCode(codeOrId)
        if (normCode.isBlank()) return false
        val canonical = canonicalCoverFile(dir, normCode)
        if (!canonical.isFile || canonical.length() <= 0L) return false
        return synchronized(indexLock) {
            loadIndexLocked(dir).codeIsStandard123[normCode] == true
        }
    }

    internal fun ensureCachedInDir(
        dir: File,
        coverUrl: String,
        codeOrId: String = "",
        isStandard123Cover: Boolean = true,
        fallbackCoverUrl: String = "",
        byteFetcher: (String) -> ByteArray?
    ): Boolean {
        if (coverUrl.isBlank()) return false
        val normCode = VideoCodeNormalizer.normalizeCode(codeOrId)
        if (normCode.isBlank()) {
            val target = coverFileForUrl(dir, coverUrl)
            if (target.isFile && target.length() > 0L) return true
            dir.mkdirs()
            val bytes = byteFetcher(coverUrl) ?: return false
            if (bytes.isEmpty()) return false
            return writeAtomically(target) { it.write(bytes) }
        }

        val canonical = canonicalCoverFile(dir, normCode)
        var shouldFetchBytes = false
        synchronized(indexLock) {
            val index = loadIndexLocked(dir)
            index.urlToCode[coverUrl] = normCode
            if (fallbackCoverUrl.isNotBlank()) {
                index.urlToCode[fallbackCoverUrl] = normCode
            }

            if (canonical.isFile && canonical.length() > 0L) {
                val existingIs123 = index.codeIsStandard123[normCode] == true
                if (!existingIs123 && isStandard123Cover) {
                    shouldFetchBytes = true
                } else {
                    deleteLegacyFileIfDifferent(dir, coverUrl, canonical)
                    if (isStandard123Cover && fallbackCoverUrl.isNotBlank()) {
                        deleteLegacyFileIfDifferent(dir, fallbackCoverUrl, canonical)
                    }
                    saveIndexLocked(dir, index)
                    return true
                }
            } else {
                val legacy = coverFileForUrl(dir, coverUrl)
                if (legacy.isFile && legacy.length() > 0L) {
                    dir.mkdirs()
                    val migrated = runCatching {
                        writeAtomically(canonical) { out ->
                            legacy.inputStream().use { input -> input.copyTo(out) }
                        }
                    }.getOrDefault(false)
                    if (migrated) {
                        runCatching { legacy.delete() }
                        index.codeToUrl[normCode] = coverUrl
                        index.codeIsStandard123[normCode] = isStandard123Cover
                        if (isStandard123Cover && fallbackCoverUrl.isNotBlank()) {
                            deleteLegacyFileIfDifferent(dir, fallbackCoverUrl, canonical)
                        }
                        saveIndexLocked(dir, index)
                        return true
                    }
                }
                shouldFetchBytes = true
            }
            saveIndexLocked(dir, index)
        }

        if (!shouldFetchBytes) return false
        val bytes = byteFetcher(coverUrl)
        if (bytes == null || bytes.isEmpty()) {
            return canonical.isFile && canonical.length() > 0L
        }

        synchronized(indexLock) {
            dir.mkdirs()
            val written = runCatching {
                writeAtomically(canonical) { it.write(bytes) }
            }.getOrDefault(false)
            if (!written) return false
            val index = loadIndexLocked(dir)
            index.codeToUrl[normCode] = coverUrl
            index.codeIsStandard123[normCode] = isStandard123Cover
            index.urlToCode[coverUrl] = normCode
            if (fallbackCoverUrl.isNotBlank()) {
                index.urlToCode[fallbackCoverUrl] = normCode
                if (isStandard123Cover) {
                    deleteLegacyFileIfDifferent(dir, fallbackCoverUrl, canonical)
                }
            }
            deleteLegacyFileIfDifferent(dir, coverUrl, canonical)
            saveIndexLocked(dir, index)
            return true
        }
    }

    internal fun deleteCoverInDir(
        dir: File,
        coverUrl: String,
        codeOrId: String = ""
    ) {
        val hintCode = VideoCodeNormalizer.normalizeCode(codeOrId)
        synchronized(indexLock) {
            if (coverUrl.isNotBlank()) {
                runCatching { coverFileForUrl(dir, coverUrl).delete() }
            }
            val index = loadIndexLocked(dir)
            val resolvedCode = hintCode.ifBlank { index.urlToCode[coverUrl].orEmpty() }
            if (resolvedCode.isNotBlank()) {
                runCatching { canonicalCoverFile(dir, resolvedCode).delete() }
                index.codeToUrl.remove(resolvedCode)?.let { mappedUrl ->
                    runCatching { coverFileForUrl(dir, mappedUrl).delete() }
                }
                index.codeIsStandard123.remove(resolvedCode)
                index.urlToCode.entries.removeAll { it.value == resolvedCode }
            } else if (coverUrl.isNotBlank()) {
                index.urlToCode.remove(coverUrl)
            }
            saveIndexLocked(dir, index)
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun fetchFromCoilOrHttp(appContext: Context, coverUrl: String): ByteArray? {
        val fromCoil = runCatching {
            appContext.imageLoader.diskCache?.openSnapshot(coverUrl)?.use { snapshot ->
                val src = snapshot.data.toFile()
                if (src.isFile && src.length() > 0L) src.readBytes() else null
            }
        }.getOrNull()
        if (fromCoil != null && fromCoil.isNotEmpty()) return fromCoil

        return runCatching {
            val request = Request.Builder().url(coverUrl).get().build()
            HttpClient.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body.bytes().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun deleteLegacyFileIfDifferent(dir: File, url: String, canonical: File) {
        if (url.isBlank()) return
        val legacy = coverFileForUrl(dir, url)
        if (legacy.absolutePath != canonical.absolutePath && legacy.exists()) {
            runCatching { legacy.delete() }
        }
    }

    private fun inferCodeFromCoverUrlPath(coverUrl: String): String {
        val path = runCatching { URI(coverUrl).path }.getOrNull().orEmpty()
        if (path.isBlank()) return ""
        val segments = path.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return ""
        val last = segments.last().lowercase()
        if (!last.startsWith("cover.") && !last.startsWith("thumbnail.") && !last.startsWith("poster.")) {
            return ""
        }
        val candidate = segments[segments.lastIndex - 1]
        if (!candidate.contains('-')) return ""
        return VideoCodeNormalizer.normalizeCode(candidate)
    }

    private fun loadIndexLocked(dir: File): OfflineCoverIndex {
        val file = File(dir, INDEX_FILE_NAME)
        if (!file.isFile) return OfflineCoverIndex()
        return runCatching {
            AppJson.decodeFromString(OfflineCoverIndex.serializer(), file.readText())
        }.getOrElse { OfflineCoverIndex() }
    }

    private fun saveIndexLocked(dir: File, index: OfflineCoverIndex) {
        runCatching {
            dir.mkdirs()
            val target = File(dir, INDEX_FILE_NAME)
            val payload = AppJson.encodeToString(OfflineCoverIndex.serializer(), index)
            writeAtomically(target) { it.write(payload.toByteArray(Charsets.UTF_8)) }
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

    internal fun canonicalCoverFile(dir: File, normalizedCode: String): File {
        val safe = normalizedCode.replace(SAFE_FILENAME_CHARS, "_")
        return File(dir, "code_$safe.img")
    }

    internal fun coverFileForUrl(dir: File, coverUrl: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(coverUrl.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$name.img")
    }
}
