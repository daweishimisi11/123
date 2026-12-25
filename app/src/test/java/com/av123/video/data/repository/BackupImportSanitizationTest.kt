package com.av123.video.data.repository

import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    @Test
    fun `override tpdbAvatarUrl and manual mapping avatarUrl reject illegal schemes`() {
        dirtyAvatarUrls.forEach { raw ->
            val sanitizedOverride = restoreImportedActressOverride(
                entity = ActressOverrideEntity(
                    overrideKey = "path:/cn/actresses/a1",
                    tpdbName = "A1",
                    tpdbAvatarUrl = raw,
                    updatedAt = 1L
                ),
                localAvatarBase64 = null,
                decodeLocalAvatar = null
            )
            assertEquals("rejected tpdbAvatarUrl: $raw", "", sanitizedOverride?.tpdbAvatarUrl)

            val emptyOnlyDirtyAvatar = restoreImportedActressOverride(
                entity = ActressOverrideEntity(
                    overrideKey = "path:/cn/actresses/a1",
                    customAvatarUrl = raw,
                    tpdbAvatarUrl = raw,
                    updatedAt = 1L
                ),
                localAvatarBase64 = null,
                decodeLocalAvatar = null
            )
            assertNull("only dirty avatars should become empty override: $raw", emptyOnlyDirtyAvatar)

            val sanitizedMapping = sanitizeImportedManualMapping(
                ActressMappingEntity(
                    matchKey = "manual:/a|/b",
                    site123avPath = "/a",
                    siteLtxPath = "/b",
                    displayName = "A1",
                    avatarUrl = raw,
                    isNegativeHit = true,
                    expiresAt = 1L,
                    updatedAt = 1L,
                    isManualBinding = false
                )
            )
            assertEquals("rejected mapping avatarUrl: $raw", "", sanitizedMapping.avatarUrl)
            assertTrue(sanitizedMapping.isManualBinding)
        }

        val validOverride = restoreImportedActressOverride(
            entity = ActressOverrideEntity(
                overrideKey = "path:/cn/actresses/a1",
                tpdbAvatarUrl = " https://cdn.example/tpdb.jpg ",
                updatedAt = 1L
            ),
            localAvatarBase64 = null,
            decodeLocalAvatar = null
        )
        assertEquals("https://cdn.example/tpdb.jpg", validOverride?.tpdbAvatarUrl)

        val validMapping = sanitizeImportedManualMapping(
            ActressMappingEntity(
                matchKey = "manual:/a|/b",
                site123avPath = "/a",
                siteLtxPath = "/b",
                displayName = "A1",
                avatarUrl = " https://cdn.example/m.jpg ",
                isNegativeHit = false,
                expiresAt = 1L,
                updatedAt = 1L,
                isManualBinding = true
            )
        )
        assertEquals("https://cdn.example/m.jpg", validMapping.avatarUrl)
    }

    @Test
    fun `followedActresses normalize alias and retired path json and stay unchanged on repeat`() {
        val entity = FollowedActressEntity(
            path = "/cn/actresses/a1",
            name = "A1",
            avatarUrl = "",
            meta = "",
            followedAt = 1L,
            primarySiteId = DEFAULT_SITE_ID,
            sitePathsJson = """{"ltxjav":"/idol/a?page=2/"}""",
            siteAliasPathsJson = """{"ltxjav":["/idol/a/","/idol/a?x=1","/idol/old"],"123av":["/cn/actresses/a1/"]}""",
            retiredPathsJson = """["/idol/old/","/idol/old",""]"""
        )
        val normalized = normalizeImportedFollowedActresses(listOf(entity)).single()
        assertEquals("""{"ltxjav":"/idol/a"}""", normalized.sitePathsJson)
        val model = normalized.toModel()
        assertEquals(setOf("/idol/old"), model.retiredPaths)
        assertEquals(listOf("/idol/a"), model.siteAliasPaths[LTXJAV_SITE_ID])
        assertEquals(listOf("/cn/actresses/a1"), model.siteAliasPaths[DEFAULT_SITE_ID])

        val again = normalizeImportedFollowedActresses(listOf(normalized)).single()
        assertEquals(normalized, again)
    }

    @Test
    fun `followedActresses restores custom avatar matched by alias path`() {
        val entity = FollowedActressEntity(
            path = "/idol/a",
            name = "A",
            avatarUrl = "",
            meta = "",
            followedAt = 1L,
            primarySiteId = LTXJAV_SITE_ID,
            sitePathsJson = """{"ltxjav":"/idol/a"}""",
            siteAliasPathsJson = """{"ltxjav":["/idol/a","/idol/b"]}"""
        )
        val restored = "file:///data/user/0/com.av123.video/files/actress-avatars/avatar_alias.jpg"
        val normalized = normalizeImportedFollowedActresses(
            actresses = listOf(entity),
            restoredCustomByPath = mapOf("/idol/b" to restored)
        ).single()
        assertEquals(restored, normalized.avatarUrl)
    }

    @Test
    fun `cleanupUncommittedDecodedAvatars never deletes committed files even on post-commit failure`() {
        val decoded = listOf(
            "file:///data/user/0/pkg/files/actress-avatars/avatar_a_100.jpg",
            "file:///data/user/0/pkg/files/actress-avatars/avatar_b_101.jpg"
        )
        val deleted = mutableListOf<String>()

        cleanupUncommittedDecodedAvatars(
            roomCommitted = true,
            newlyDecodedLocalFiles = decoded,
            deleteLocalAvatar = { deleted += it }
        )

        assertTrue("已提交事务引用的头像文件绝不能被回删", deleted.isEmpty())
    }

    @Test
    fun `cleanupUncommittedDecodedAvatars removes all new files when room transaction rolled back`() {
        val decoded = listOf(
            "file:///data/user/0/pkg/files/actress-avatars/avatar_a_100.jpg",
            "file:///data/user/0/pkg/files/actress-avatars/avatar_b_101.jpg"
        )
        val deleted = mutableListOf<String>()

        cleanupUncommittedDecodedAvatars(
            roomCommitted = false,
            newlyDecodedLocalFiles = decoded,
            deleteLocalAvatar = { url ->
                if (url == decoded.first()) error("模拟首个文件删除失败")
                deleted += url
            }
        )

        assertEquals(listOf(decoded.last()), deleted)
    }

    @Test
    fun `cleanupReplacedOldAvatars deletes old files without touching reused new paths`() {
        val old1 = "file:///data/user/0/pkg/files/actress-avatars/avatar_old1.jpg"
        val old2 = "file:///data/user/0/pkg/files/actress-avatars/avatar_old2.jpg"
        val new1 = "file:///data/user/0/pkg/files/actress-avatars/avatar_new1.jpg"
        val deleted = mutableListOf<String>()

        cleanupReplacedOldAvatars(
            pendingOldLocalDeletes = listOf(old1, old2, old1),
            newlyDecodedLocalFiles = listOf(old2, new1),
            deleteLocalAvatar = { deleted += it }
        )

        assertEquals(listOf(old1), deleted)
    }

    @Test
    fun `restoreImportedOverrideAvatarUrl propagates CancellationException instead of dropping avatar`() {
        assertThrows(CancellationException::class.java) {
            restoreImportedOverrideAvatarUrl(
                overrideKey = "ja:test",
                importedCustomAvatarUrl = "",
                localAvatarBase64 = "AAECAw==",
                decodeLocalAvatar = { _, _ -> throw CancellationException("模拟导入协程取消") }
            )
        }
    }
}
