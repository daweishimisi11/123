package com.av123.video.data.repository

import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.db.SearchKeywordEntity
import org.junit.Assert.assertEquals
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
            searchKeywords = listOf(SearchKeywordEntity("测试", 42)),
            followedActressGroups = listOf(FollowedActressGroupEntity(groupId = 3L, name = "精选", createdAt = 200L)),
            followedActressGroupItems = listOf(
                FollowedActressGroupItemEntity(groupId = 3L, actressPath = "/cn/actresses/a1", addedAt = 201L)
            )
        )

        val decoded = decodeBackup(encodeBackup(data))

        assertEquals(BACKUP_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(1_700_000_000_000L, decoded.exportedAt)
        assertEquals(data.history, decoded.history)
        assertEquals(data.searchKeywords, decoded.searchKeywords)
        assertEquals(data.followedActressGroups, decoded.followedActressGroups)
        assertEquals(data.followedActressGroupItems, decoded.followedActressGroupItems)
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
    }

    @Test
    fun formatCacheSize_usesReadableUnits() {
        assertEquals("512 B", formatCacheSize(512))
        assertEquals("1.0 KB", formatCacheSize(1024))
        assertEquals("1.5 KB", formatCacheSize(1536))
        assertEquals("1.0 MB", formatCacheSize(1024L * 1024L))
        assertEquals("1.00 GB", formatCacheSize(1024L * 1024L * 1024L))
    }
}
