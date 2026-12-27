package com.av123.video.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Base64

/**
 * 本地裁剪创作者头像的私有文件存储（高分辨率 1:1 JPG，默认最高 640×640）。
 *
 * 仅在手动裁剪与跨设备备份导入/导出时读写磁盘：
 * - 日常仅在 `ActressOverrideEntity.customAvatarUrl` 中保存 `file://...` URI，不存储 Base64；
 * - 覆盖或恢复默认头像时自动清理旧文件，确保同一创作者仅保留当前一份本地裁剪图。
 */
object ActressAvatarStore {

    const val MIN_AVATAR_SIZE_PX = 125
    const val AVATAR_SIZE_PX = 512
    const val MAX_AVATAR_SIZE_PX = 640
    private const val JPEG_QUALITY = 92
    private const val DIR_NAME = "actress-avatars"
    private const val MAX_BACKUP_DECODED_BYTES = 1024 * 1024

    fun resolveCropOutputSizePx(cropWidthPx: Int, cropHeightPx: Int): Int =
        maxOf(cropWidthPx, cropHeightPx).coerceIn(MIN_AVATAR_SIZE_PX, MAX_AVATAR_SIZE_PX)

    fun isLocalFileAvatarUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("file:", ignoreCase = true)) return false
        return resolveFilePath(trimmed) != null
    }

    fun avatarFileExists(raw: String): Boolean {
        val path = resolveFilePath(raw) ?: return false
        val file = File(path)
        return file.isFile && file.length() > 0L
    }

    fun resolveFilePath(raw: String): String? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("file:", ignoreCase = true)) return null
        val path = runCatching { URI(trimmed).path }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return path
    }

    fun avatarDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR_NAME)

    /** 将位图保存为高分辨率 1:1 JPG 文件（不主动缩小合理原图）并返回 `file://` URI。 */
    fun saveCroppedAvatar(
        context: Context,
        keyHint: String,
        bitmap: Bitmap,
        nowMs: Long = System.currentTimeMillis(),
        dirOverride: File? = null
    ): String {
        val dir = dirOverride ?: avatarDir(context)
        if (!dir.exists()) dir.mkdirs()

        val scaled = if (
            bitmap.width == bitmap.height &&
            bitmap.width in 1..MAX_AVATAR_SIZE_PX
        ) {
            bitmap
        } else {
            val targetSide = maxOf(bitmap.width, bitmap.height)
                .coerceIn(1, MAX_AVATAR_SIZE_PX)
            bitmap.scale(targetSide, targetSide)
        }
        val outFile = File(dir, buildAvatarFileName(keyHint, nowMs))
        val tmpFile = File(dir, "${outFile.name}.tmp")
        try {
            FileOutputStream(tmpFile).use { fos ->
                check(scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)) {
                    "压缩头像图片失败"
                }
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
            if (tmpFile.exists()) tmpFile.delete()
        }
        return Uri.fromFile(outFile).toString()
    }

    /** 仅删除位于应用私有头像目录（默认 `actress-avatars` 或指定空间目录）内的旧头像文件。 */
    fun deleteLocalAvatarIfOwned(
        context: Context,
        rawUrl: String,
        dirOverride: File? = null
    ) {
        val path = resolveFilePath(rawUrl) ?: return
        val dirCanonical = runCatching { (dirOverride ?: avatarDir(context)).canonicalFile }.getOrNull() ?: return
        val targetCanonical = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        val dirPath = dirCanonical.path.trimEnd(File.separatorChar) + File.separator
        if (targetCanonical.path.startsWith(dirPath) && targetCanonical.isFile) {
            runCatching { targetCanonical.delete() }
        }
    }

    /** 仅在备份导出时按需读取本地裁剪 JPG 并编码为 Base64（平时不保存 Base64）。 */
    fun encodeLocalAvatarBase64(
        context: Context,
        rawUrl: String,
        dirOverride: File? = null
    ): String? {
        val path = resolveFilePath(rawUrl) ?: return null
        val dirCanonical = runCatching { (dirOverride ?: avatarDir(context)).canonicalFile }.getOrNull() ?: return null
        val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        val dirPath = dirCanonical.path.trimEnd(File.separatorChar) + File.separator
        if (!target.path.startsWith(dirPath) || !target.isFile || target.length() <= 0L) return null
        if (target.length() > MAX_BACKUP_DECODED_BYTES) return null
        val bytes = runCatching { target.readBytes() }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        return Base64.getEncoder().encodeToString(bytes)
    }

    /** 备份导入时将 Base64 还原为应用私有 JPG 文件并返回新 `file://` URI（兼容旧版 125px 与新版高分辨率备份）。 */
    fun decodeBackupAvatarToLocalFile(
        context: Context,
        keyHint: String,
        base64: String,
        nowMs: Long = System.currentTimeMillis(),
        dirOverride: File? = null
    ): String? {
        val clean = base64.trim()
        if (clean.isBlank()) return null
        val bytes = runCatching { Base64.getDecoder().decode(clean) }.getOrNull() ?: return null
        if (bytes.isEmpty() || bytes.size > MAX_BACKUP_DECODED_BYTES) return null
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return try {
            saveCroppedAvatar(context, keyHint, decoded, nowMs, dirOverride)
        } finally {
            decoded.recycle()
        }
    }

    private fun buildAvatarFileName(keyHint: String, nowMs: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(keyHint.ifBlank { "avatar" }.toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "avatar_${hex}_$nowMs.jpg"
    }
}
