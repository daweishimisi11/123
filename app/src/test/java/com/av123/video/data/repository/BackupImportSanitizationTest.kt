package com.av123.video.data.repository

import com.av123.video.data.db.FollowedActressEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupImportSanitizationTest {

    private val dirtyAvatarUrls = listOf(
        "file:///data/data/com.av123.video/files/actress-avatars/avatar_1.jpg",
        "file:///data/../x",
        "FILE:///sdcard/secret.jpg",
        "content://media/external/images/1",
        "javascript:alert(1)",
        "ftp://cdn.example/a.jpg",
        "/data/local/tmp/a.jpg",
        "   "
    )

    @Test
    fun `override customAvatarUrl rejects file content traversal and illegal schemes`() {
        dirtyAvatarUrls.forEach { raw ->
            assertEquals("rejected: $raw", "", sanitizeImportedOverrideCustomAvatarUrl(raw))
        }
        assertEquals("", sanitizeImportedOverrideCustomAvatarUrl(""))
        assertEquals(
            "https://cdn.example/a.jpg",
            sanitizeImportedOverrideCustomAvatarUrl("https://cdn.example/a.jpg")
        )
        assertEquals(
            "http://cdn.example/a.jpg",
            sanitizeImportedOverrideCustomAvatarUrl(" http://cdn.example/a.jpg ")
        )
    }

    @Test
    fun `followedActresses avatarUrl rejects local traversal and illegal schemes`() {
        val base = FollowedActressEntity(
            path = "/cn/actresses/a1",
            name = "A1",
            avatarUrl = "",
            meta = "",
            followedAt = 1L
        )
        dirtyAvatarUrls.forEach { raw ->
            val normalized = normalizeImportedFollowedActresses(listOf(base.copy(avatarUrl = raw))).single()
            assertEquals("rejected: $raw", "", normalized.avatarUrl)
        }
        assertEquals("", normalizeImportedFollowedActresses(listOf(base)).single().avatarUrl)
        assertEquals(
            "https://cdn.example/a1.jpg",
            normalizeImportedFollowedActresses(
                listOf(base.copy(avatarUrl = "https://cdn.example/a1.jpg"))
            ).single().avatarUrl
        )
        assertEquals(
            "http://cdn.example/a1.jpg",
            normalizeImportedFollowedActresses(
                listOf(base.copy(avatarUrl = "http://cdn.example/a1.jpg"))
            ).single().avatarUrl
        )
    }

    @Test
    fun `followedActresses backfills restored local avatar after cleaning`() {
        val base = FollowedActressEntity(
            path = "/cn/actresses/a1",
            name = "A1",
            avatarUrl = "file:///data/../evil.jpg",
            meta = "",
            followedAt = 1L
        )
        val other = base.copy(
            path = "/idol/a2",
            avatarUrl = "https://cdn.example/a2.jpg"
        )
        val restoredNewFile = "file:///data/user/0/com.av123.video/files/actress-avatars/avatar_new.jpg"

        val normalized = normalizeImportedFollowedActresses(
            actresses = listOf(base, other),
            restoredCustomByPath = mapOf("/cn/actresses/a1" to restoredNewFile)
        )

        assertEquals(restoredNewFile, normalized[0].avatarUrl)
        assertEquals("https://cdn.example/a2.jpg", normalized[1].avatarUrl)
    }

    @Test
    fun `override avatar restored from localAvatarData keeps new file path`() {
        val restoredFile = "file:///data/user/0/com.av123.video/files/actress-avatars/avatar_restored.jpg"
        val restored = restoreImportedOverrideAvatarUrl(
            overrideKey = "path:/cn/actresses/a1",
            importedCustomAvatarUrl = "file:///data/../evil.jpg",
            localAvatarBase64 = "AAECAw==",
            decodeLocalAvatar = { keyHint, base64 ->
                if (keyHint == "path:/cn/actresses/a1" && base64 == "AAECAw==") restoredFile else null
            }
        )
        assertEquals(restoredFile, restored)

        assertEquals(
            "",
            restoreImportedOverrideAvatarUrl(
                overrideKey = "path:/cn/actresses/a1",
                importedCustomAvatarUrl = "file:///data/../evil.jpg",
                localAvatarBase64 = null,
                decodeLocalAvatar = null
            )
        )
        assertEquals(
            "https://cdn.example/a.jpg",
            restoreImportedOverrideAvatarUrl(
                overrideKey = "path:/cn/actresses/a1",
                importedCustomAvatarUrl = "https://cdn.example/a.jpg",
                localAvatarBase64 = null,
                decodeLocalAvatar = null
            )
        )
        // localAvatarData 解码失败时回退到清洗后的导入地址
        assertEquals(
            "https://cdn.example/a.jpg",
            restoreImportedOverrideAvatarUrl(
                overrideKey = "path:/cn/actresses/a1",
                importedCustomAvatarUrl = "https://cdn.example/a.jpg",
                localAvatarBase64 = "AAECAw==",
                decodeLocalAvatar = { _, _ -> null }
            )
        )
        assertEquals(
            "",
            restoreImportedOverrideAvatarUrl(
                overrideKey = "path:/cn/actresses/a1",
                importedCustomAvatarUrl = "content://media/1",
                localAvatarBase64 = "AAECAw==",
                decodeLocalAvatar = { _, _ -> null }
            )
        )
    }
}
