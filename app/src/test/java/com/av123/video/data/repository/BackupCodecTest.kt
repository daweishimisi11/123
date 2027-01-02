package com.av123.video.data.repository

import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.prefs.BackupPrefType
import com.av123.video.data.prefs.BackupPrefValue
import com.av123.video.data.prefs.BackupSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BackupCodecTest {

    @Test
    fun backupJson_roundTripsUserData() {
        val data = BackupData(
            exportedAt = 1_700_000_000_000L,
            history = listOf(
                HistoryEntity(
                    videoId = "v1",
                    videoJson = "{}",
                    positionMs = 1_234,
                    durationMs = 5_678,
                    watchedAt = 100,
                    episodeIndex = 2
                )
            ),
            followedActressGroups = listOf(FollowedActressGroupEntity(groupId = 3L, name = "精选", createdAt = 200L)),
            followedActressGroupItems = listOf(
                FollowedActressGroupItemEntity(groupId = 3L, actressPath = "/cn/actresses/a1", addedAt = 201L)
            ),
            actressOverrides = listOf(
                ActressOverrideEntity(
                    overrideKey = "path:/cn/actresses/a1",
                    site123avPath = "/cn/actresses/a1",
                    siteLtxPath = "/idol/a1",
                    normalizedJapaneseName = "テスト",
                    normalizedEnglishKey = "test actor",
                    customAvatarUrl = "https://cdn.example/custom.jpg",
                    tpdbPerformerId = "tpdb-1",
                    tpdbName = "Test Actor",
                    tpdbJapaneseName = "テスト",
                    tpdbAvatarUrl = "https://cdn.theporndb.net/face.jpg",
                    forceUseTpdbAvatar = true,
                    tpdbAge = "25岁",
                    tpdbHeight = "162cm",
                    tpdbMeasurements = "86-60-88",
                    tpdbCup = "D罩杯",
                    tpdbDebut = "2020",
                    tpdbAliasesJson = "[\"Alias A\"]",
                    tpdbBio = "Bio text",
                    updatedAt = 300L
                )
            ),
            manualActressMappings = listOf(
                ActressMappingEntity(
                    matchKey = "manual:/cn/actresses/a1|/idol/a1",
                    normalizedJapaneseName = "",
                    normalizedEnglishKey = "",
                    site123avPath = "/cn/actresses/a1",
                    siteLtxPath = "/idol/a1",
                    displayName = "Test Actor",
                    avatarUrl = "https://cdn.example/a1.jpg",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 301L,
                    isManualBinding = true
                )
            ),
            localAvatarData = mapOf("path:/cn/actresses/a1" to "AAECAw=="),
            appSettings = mapOf(
                "dynamic_color" to BackupPrefValue(BackupPrefType.BOOLEAN, "true"),
                "active_site_id" to BackupPrefValue(BackupPrefType.STRING, "ltxjav")
            ),
            secrets = BackupSecrets(tpdbApiToken = "tok_123")
        )

        val encoded = encodeBackup(data)
        assertFalse("导出 JSON 不应包含 searchKeywords 字段", encoded.contains("searchKeywords"))
        val decoded = decodeBackup(encoded)

        assertEquals(BACKUP_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(1_700_000_000_000L, decoded.exportedAt)
        assertEquals(data.history, decoded.history)
        assertEquals(data.followedActressGroups, decoded.followedActressGroups)
        assertEquals(data.followedActressGroupItems, decoded.followedActressGroupItems)
        assertEquals(data.actressOverrides, decoded.actressOverrides)
        assertEquals(data.manualActressMappings, decoded.manualActressMappings)
        assertEquals(data.localAvatarData, decoded.localAvatarData)
        assertEquals(data.appSettings, decoded.appSettings)
        assertEquals(data.secrets, decoded.secrets)
    }

    @Test
    fun decodeBackup_legacyWithoutSiteId_defaultsTo123av() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "exportedAt": 1700000000000,
              "favorites": [
                {"videoId": "legacy-v1", "videoJson": "{}", "favoritedAt": 100}
              ],
              "favoriteGroupItems": [
                {"groupId": 1, "videoId": "legacy-v1", "addedAt": 20}
              ],
              "history": [
                {"videoId": "legacy-v1", "videoJson": "{}", "positionMs": 5, "durationMs": 50, "watchedAt": 30, "episodeIndex": 0}
              ],
              "followedActresses": [
                {"path": "/cn/actresses/legacy-a1", "name": "Legacy Actor", "avatarUrl": "", "meta": "", "followedAt": 40}
              ],
              "searchKeywords": [
                {"keyword": "legacy-keyword", "searchedAt": 50}
              ]
            }
        """.trimIndent()

        val decoded = decodeBackup(legacyJson)
        assertEquals("123av", decoded.favorites.single().siteId)
        assertEquals("123av", decoded.favoriteGroupItems.single().siteId)
        assertEquals("123av", decoded.history.single().siteId)
        val actress = decoded.followedActresses.single()
        assertEquals("123av", actress.primarySiteId)
        assertEquals("", actress.japaneseName)
        assertEquals("{}", actress.sitePathsJson)
        assertNull(decoded.appSettings)
        assertNull(decoded.secrets)
    }
}
