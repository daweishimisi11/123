package com.av123.video.data.playback

import android.content.Context
import android.graphics.BitmapFactory
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.av123.video.data.db.AppJson
import com.av123.video.data.net.HttpClient
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest

@Serializable
internal data class OfflineCoverIndex(
    val codeToUrl: MutableMap<String, String> = linkedMapOf(),
    val codeIsStandard123: MutableMap<String, Boolean> = linkedMapOf(),
    val codeCoverWidth: MutableMap<String, Int> = linkedMapOf(),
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
    internal const val MAX_COVER_BYTES = 8 * 1024 * 1024
    internal const val MAX_COVER_EDGE_PX = 16_384
    private const val INDEX_FILE_NAME = "cover-index.json"
    private val SAFE_FILENAME_CHARS = Regex("""[^A-Za-z0-9._-]""")
    private val indexLock = Any()

    private data class CachedIndexEntry(
        val index: OfflineCoverIndex,
        val fileExists: Boolean,
        val lastModified: Long,
        val length: Long
    )

    private val indexCache = HashMap<String, CachedIndexEntry>()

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

    fun existingStandard123CoverUrl(context: Context, codeOrId: String): String =
        existingStandard123CoverUrlInDir(
            dir = File(context.applicationContext.filesDir, DIR_NAME),
            codeOrId = codeOrId
        )

    /** 仅当本地离线仓库已持久化高分辨率（s800）123av 标准封面时返回该文件 */
    fun existingHighRes123CoverFile(
        context: Context,
        coverUrl: String,
        codeOrId: String = ""
    ): File? = existingHighRes123CoverFileInDir(
        dir = File(context.applicationContext.filesDir, DIR_NAME),
        coverUrl = coverUrl,
        codeOrId = codeOrId
    )

    /** 判断本地离线仓库是否已存有满足当前分辨率与来源要求的封面文件（命中即可免网络直读） */
    fun existingSatisfyingCoverFile(
        context: Context,
        coverUrl: String,
        codeOrId: String = "",
        minWidthPx: Int = 0,
        requireStandard123: Boolean = false
    ): File? = existingSatisfyingCoverFileInDir(
        dir = File(context.applicationContext.filesDir, DIR_NAME),
        coverUrl = coverUrl,
        codeOrId = codeOrId,
        minWidthPx = minWidthPx,
        requireStandard123 = requireStandard123
    )

    /** 若该影片已存在离线封面且新地址更优（123av 替换 LTX，或更高分辨率替换低分辨率），则原地升级 */
    @OptIn(ExperimentalCoilApi::class)
    fun upgradeIfAlreadyCached(
        context: Context,
        coverUrl: String,
        codeOrId: String = "",
        isStandard123Cover: Boolean = true,
        fallbackCoverUrl: String = "",
        onEvictReplacedUrl: (String) -> Unit = {}
    ): Boolean {
        if (coverUrl.isBlank()) return false
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, DIR_NAME)
        return upgradeIfAlreadyCachedInDir(
            dir = dir,
            coverUrl = coverUrl,
            codeOrId = codeOrId,
            isStandard123Cover = isStandard123Cover,
            fallbackCoverUrl = fallbackCoverUrl,
            byteFetcher = { targetUrl -> fetchFromCoilOrHttp(appContext, targetUrl) },
            onEvictReplacedUrl = onEvictReplacedUrl
        )
    }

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
        fallbackCoverUrl: String = "",
        onEvictReplacedUrl: (String) -> Unit = {}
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
            },
            onEvictReplacedUrl = onEvictReplacedUrl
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
            val index = loadIndexLocked(dir)
            index.urlToCode[coverUrl] ?: findMappedCodeByCanonicalUrlLocked(index, coverUrl)
        }
        if (!mappedCode.isNullOrBlank()) {
            canonicalCoverFile(dir, mappedCode).takeIf { it.isFile && it.length() > 0L }?.let { return it }
        }

        val inferredCode = inferCodeFromCoverUrlPath(coverUrl)
        if (inferredCode.isNotBlank()) {
            canonicalCoverFile(dir, inferredCode).takeIf { it.isFile && it.length() > 0L }?.let { return it }
        }

        coverFileForUrl(dir, coverUrl).takeIf { it.isFile && it.length() > 0L }?.let { return it }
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

    internal fun existingStandard123CoverUrlInDir(dir: File, codeOrId: String): String {
        val normCode = VideoCodeNormalizer.normalizeCode(codeOrId)
        if (normCode.isBlank()) return ""
        val canonical = canonicalCoverFile(dir, normCode)
        if (!canonical.isFile || canonical.length() <= 0L) return ""
        return synchronized(indexLock) {
            val index = loadIndexLocked(dir)
            if (index.codeIsStandard123[normCode] == true) index.codeToUrl[normCode].orEmpty() else ""
        }
    }

    internal fun existingSatisfyingCoverFileInDir(
        dir: File,
        coverUrl: String,
        codeOrId: String = "",
        minWidthPx: Int = 0,
        requireStandard123: Boolean = false
    ): File? {
        val normCode = resolveNormCodeInDir(dir, coverUrl, codeOrId)
        if (normCode.isNotBlank()) {
            val canonical = canonicalCoverFile(dir, normCode)
            if (canonical.isFile && canonical.length() > 0L) {
                val satisfied = synchronized(indexLock) {
                    val index = loadIndexLocked(dir)
                    val is123 = index.codeIsStandard123[normCode] == true
                    val recordedWidth = resolveRecordedWidthLocked(index, normCode)
                    when {
                        requireStandard123 && !is123 -> false
                        !requireStandard123 && is123 -> true
                        minWidthPx <= 0 -> true
                        !CoverUrlPolicy.isResizableCoverUrl(coverUrl) && recordedWidth <= 0 -> true
                        else -> recordedWidth >= minWidthPx
                    }
                }
                if (satisfied) return canonical
            }
        }
        if (!requireStandard123 && coverUrl.isNotBlank()) {
            coverFileForUrl(dir, coverUrl).takeIf { it.isFile && it.length() > 0L }?.let { return it }
        }
        return null
    }

    private fun resolveNormCodeInDir(dir: File, coverUrl: String, codeOrId: String): String =
        VideoCodeNormalizer.normalizeCode(codeOrId).ifBlank {
            if (coverUrl.isBlank()) ""
            else synchronized(indexLock) {
                val index = loadIndexLocked(dir)
                index.urlToCode[coverUrl] ?: findMappedCodeByCanonicalUrlLocked(index, coverUrl)
            }.orEmpty()
        }.ifBlank {
            inferCodeFromCoverUrlPath(coverUrl)
        }

    internal fun existingHighRes123CoverFileInDir(
        dir: File,
        coverUrl: String,
        codeOrId: String = ""
    ): File? = existingSatisfyingCoverFileInDir(
        dir = dir,
        coverUrl = coverUrl,
        codeOrId = codeOrId,
        minWidthPx = CoverUrlPolicy.MAX_COVER_WIDTH_PX,
        requireStandard123 = true
    )

    internal fun upgradeIfAlreadyCachedInDir(
        dir: File,
        coverUrl: String,
        codeOrId: String = "",
        isStandard123Cover: Boolean = true,
        fallbackCoverUrl: String = "",
        byteFetcher: (String) -> ByteArray?,
        onEvictReplacedUrl: (String) -> Unit = {}
    ): Boolean {
        if (coverUrl.isBlank()) return false
        val normCode = VideoCodeNormalizer.normalizeCode(codeOrId).ifBlank {
            synchronized(indexLock) {
                val index = loadIndexLocked(dir)
                index.urlToCode[coverUrl] ?: findMappedCodeByCanonicalUrlLocked(index, coverUrl)
            }.orEmpty()
        }.ifBlank {
            inferCodeFromCoverUrlPath(coverUrl)
        }
        if (normCode.isBlank()) return false
        val canonical = canonicalCoverFile(dir, normCode)
        if (!canonical.isFile || canonical.length() <= 0L) return false
        return ensureCachedInDir(
            dir = dir,
            coverUrl = coverUrl,
            codeOrId = normCode,
            isStandard123Cover = isStandard123Cover,
            fallbackCoverUrl = fallbackCoverUrl,
            byteFetcher = byteFetcher,
            onEvictReplacedUrl = onEvictReplacedUrl
        )
    }

    internal fun ensureCachedInDir(
        dir: File,
        coverUrl: String,
        codeOrId: String = "",
        isStandard123Cover: Boolean = true,
        fallbackCoverUrl: String = "",
        byteFetcher: (String) -> ByteArray?,
        onEvictReplacedUrl: (String) -> Unit = {}
    ): Boolean {
        if (coverUrl.isBlank()) return false
        val incomingWidth = CoverUrlPolicy.extractCoverWidthPx(coverUrl) ?: 0
        val normCode = VideoCodeNormalizer.normalizeCode(codeOrId)
        if (normCode.isBlank()) {
            val target = coverFileForUrl(dir, coverUrl)
            if (target.isFile && target.length() > 0L) return true
            val bytes = byteFetcher(coverUrl) ?: return false
            if (bytes.isEmpty()) return false
            return synchronized(indexLock) {
                if (target.isFile && target.length() > 0L) return@synchronized true
                dir.mkdirs()
                runCatching {
                    writeAtomically(target) { it.write(bytes) }
                }.getOrDefault(false)
            }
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
                val existingWidth = resolveRecordedWidthLocked(index, normCode)
                val shouldUpgrade = when {
                    !existingIs123 && isStandard123Cover -> true
                    existingIs123 && !isStandard123Cover -> false
                    isStandard123Cover == existingIs123 && incomingWidth > existingWidth -> true
                    else -> false
                }
                if (shouldUpgrade) {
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
                        index.codeCoverWidth[normCode] = incomingWidth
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

        var replacedPreviousUrl = ""
        val result = synchronized(indexLock) {
            dir.mkdirs()
            val written = runCatching {
                writeAtomically(canonical) { it.write(bytes) }
            }.getOrDefault(false)
            if (!written) return false
            val index = loadIndexLocked(dir)
            val previousUrl = index.codeToUrl[normCode].orEmpty()
            index.codeToUrl[normCode] = coverUrl
            index.codeIsStandard123[normCode] = isStandard123Cover
            index.codeCoverWidth[normCode] = incomingWidth
            index.urlToCode[coverUrl] = normCode
            if (previousUrl.isNotBlank() && previousUrl != coverUrl) {
                deleteLegacyFileIfDifferent(dir, previousUrl, canonical)
                replacedPreviousUrl = previousUrl
            }
            if (fallbackCoverUrl.isNotBlank()) {
                index.urlToCode[fallbackCoverUrl] = normCode
                if (isStandard123Cover) {
                    deleteLegacyFileIfDifferent(dir, fallbackCoverUrl, canonical)
                }
            }
            deleteLegacyFileIfDifferent(dir, coverUrl, canonical)
            saveIndexLocked(dir, index)
            true
        }
        if (result && replacedPreviousUrl.isNotBlank()) {
            onEvictReplacedUrl(replacedPreviousUrl)
        }
        return result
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
                index.codeCoverWidth.remove(resolvedCode)
                index.urlToCode.entries.removeAll { it.value == resolvedCode }
            } else if (coverUrl.isNotBlank()) {
                index.urlToCode.remove(coverUrl)
            }
            saveIndexLocked(dir, index)
        }
    }

    internal data class ImageBounds(val width: Int, val height: Int)

    internal fun readLimitedBytes(
        input: InputStream,
        maxBytes: Int = MAX_COVER_BYTES
    ): ByteArray? {
        if (maxBytes <= 0) return null
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            if (read > maxBytes - total) return null
            total += read
            out.write(buffer, 0, read)
        }
        val bytes = out.toByteArray()
        return bytes.takeIf { it.isNotEmpty() }
    }

    internal fun readLimitedCoverFile(
        file: File,
        maxBytes: Int = MAX_COVER_BYTES
    ): ByteArray? {
        if (!file.isFile) return null
        val length = file.length()
        if (length <= 0L || length > maxBytes.toLong()) return null
        return runCatching {
            file.inputStream().use { readLimitedBytes(it, maxBytes) }
        }.getOrNull()
    }

    internal fun readLimitedResponseBody(
        response: Response,
        maxBytes: Int = MAX_COVER_BYTES
    ): ByteArray? {
        if (!response.isSuccessful || maxBytes <= 0) return null
        val body = response.body
        val contentLength = body.contentLength()
        if (contentLength == 0L || contentLength > maxBytes.toLong()) return null
        return body.byteStream().use { readLimitedBytes(it, maxBytes) }
    }

    internal fun fetchCoverBytesFromHttp(
        coverUrl: String,
        client: OkHttpClient = HttpClient.client,
        maxBytes: Int = MAX_COVER_BYTES
    ): ByteArray? = runCatching {
        val request = Request.Builder().url(coverUrl).get().build()
        client.newCall(request).execute().use { response ->
            readLimitedResponseBody(response, maxBytes)
        }
    }.getOrNull()

    internal fun decodeImageBoundsWithBitmapFactory(bytes: ByteArray): ImageBounds? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val width = options.outWidth
        val height = options.outHeight
        return if (width > 0 && height > 0) ImageBounds(width, height) else null
    }

    internal fun validateCoverImageBytes(
        bytes: ByteArray?,
        maxBytes: Int = MAX_COVER_BYTES,
        maxEdgePx: Int = MAX_COVER_EDGE_PX,
        decodeBounds: (ByteArray) -> ImageBounds? = ::decodeImageBoundsWithBitmapFactory
    ): ByteArray? {
        if (bytes == null || bytes.isEmpty() || bytes.size > maxBytes) return null
        val bounds = runCatching { decodeBounds(bytes) }.getOrNull() ?: return null
        if (bounds.width <= 0 || bounds.height <= 0) return null
        if (bounds.width > maxEdgePx || bounds.height > maxEdgePx) return null
        return bytes
    }

    internal fun fetchValidatedCoverFromHttp(
        coverUrl: String,
        client: OkHttpClient = HttpClient.client,
        maxBytes: Int = MAX_COVER_BYTES,
        maxEdgePx: Int = MAX_COVER_EDGE_PX,
        decodeBounds: (ByteArray) -> ImageBounds? = ::decodeImageBoundsWithBitmapFactory
    ): ByteArray? = validateCoverImageBytes(
        bytes = fetchCoverBytesFromHttp(coverUrl, client, maxBytes),
        maxBytes = maxBytes,
        maxEdgePx = maxEdgePx,
        decodeBounds = decodeBounds
    )

    @OptIn(ExperimentalCoilApi::class)
    private fun fetchFromCoilOrHttp(appContext: Context, coverUrl: String): ByteArray? {
        val fromCoil = runCatching {
            appContext.imageLoader.diskCache?.openSnapshot(coverUrl)?.use { snapshot ->
                val src = snapshot.data.toFile()
                readLimitedCoverFile(src)?.let { validateCoverImageBytes(it) }
            }
        }.getOrNull()
        if (fromCoil != null) return fromCoil

        return fetchValidatedCoverFromHttp(coverUrl)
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

    private fun resolveRecordedWidthLocked(index: OfflineCoverIndex, normCode: String): Int =
        index.codeCoverWidth[normCode]
            ?: index.codeToUrl[normCode]?.let { CoverUrlPolicy.extractCoverWidthPx(it) }
            ?: 0

    private fun findMappedCodeByCanonicalUrlLocked(index: OfflineCoverIndex, coverUrl: String): String? {
        val targetCanonical = CoverUrlPolicy.canonicalCoverKey(coverUrl)
        if (targetCanonical.isBlank()) return null
        return index.urlToCode.entries.firstOrNull { (url, _) ->
            CoverUrlPolicy.canonicalCoverKey(url) == targetCanonical
        }?.value
    }

    private fun indexCacheKey(dir: File): String =
        runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)

    private fun loadIndexLocked(dir: File): OfflineCoverIndex {
        val file = File(dir, INDEX_FILE_NAME)
        val exists = file.isFile
        val lastModified = if (exists) file.lastModified() else 0L
        val length = if (exists) file.length() else 0L
        val key = indexCacheKey(dir)
        val cached = indexCache[key]
        if (cached != null &&
            cached.fileExists == exists &&
            cached.lastModified == lastModified &&
            cached.length == length
        ) {
            return cached.index
        }
        val loaded = if (!exists) {
            OfflineCoverIndex()
        } else {
            runCatching {
                AppJson.decodeFromString(OfflineCoverIndex.serializer(), file.readText())
            }.getOrElse { OfflineCoverIndex() }
        }
        indexCache[key] = CachedIndexEntry(
            index = loaded,
            fileExists = exists,
            lastModified = lastModified,
            length = length
        )
        return loaded
    }

    private fun saveIndexLocked(dir: File, index: OfflineCoverIndex) {
        val key = indexCacheKey(dir)
        runCatching {
            dir.mkdirs()
            val target = File(dir, INDEX_FILE_NAME)
            val payload = AppJson.encodeToString(OfflineCoverIndex.serializer(), index)
            val written = writeAtomically(target) { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (written) {
                val exists = target.isFile
                indexCache[key] = CachedIndexEntry(
                    index = index,
                    fileExists = exists,
                    lastModified = if (exists) target.lastModified() else 0L,
                    length = if (exists) target.length() else 0L
                )
            } else {
                indexCache.remove(key)
            }
        }.onFailure {
            indexCache.remove(key)
        }
    }

    private inline fun writeAtomically(target: File, writer: (OutputStream) -> Unit): Boolean {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        return try {
            temp.outputStream().use(writer)
            if (temp.length() <= 0L) {
                false
            } else {
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                }
                true
            }
        } finally {
            if (temp.exists()) {
                runCatching { temp.delete() }
            }
        }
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
