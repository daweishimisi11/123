package com.av123.video.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.db.SearchKeywordEntity
import com.av123.video.data.db.VideoHubDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupRepositoryTest {

    private lateinit var database: VideoHubDatabase
    private lateinit var repository: BackupRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context,
            VideoHubDatabase::class.java
        ).build()
        repository = BackupRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun exportImport_restoresFavoritesGroupsAndHistoryWithoutSearch() = runBlocking {
        database.favoriteDao().upsertAll(
            listOf(FavoriteEntity(videoId = "v1", videoJson = "{}", favoritedAt = 100))
        )
        val groupId = database.favoriteGroupDao().insert(
            FavoriteGroupEntity(name = "默认", createdAt = 1)
        )
        database.favoriteGroupDao().upsertItems(
            listOf(FavoriteGroupItemEntity(groupId = groupId, videoId = "v1", addedAt = 2))
        )
        database.searchKeywordDao().upsert(SearchKeywordEntity("keyword", 3))
        database.historyDao().upsert(
            HistoryEntity(videoId = "v1", videoJson = "{}", positionMs = 10, durationMs = 20, watchedAt = 30, episodeIndex = 1)
        )

        val backup = repository.exportJson()

        database.favoriteDao().clear()
        database.favoriteGroupDao().delete(groupId)
        database.searchKeywordDao().clear()
        database.historyDao().clear()

        val result = repository.importJson(backup)

        assertTrue(result is BackupImportResult.Success)
        assertEquals(1, database.favoriteDao().getAll().size)
        assertEquals(1, database.historyDao().count())
        // 备份不包含搜索历史：导出后导入不会还原搜索词
        assertEquals(0, database.searchKeywordDao().getAll().size)
        assertEquals(1, database.favoriteGroupDao().getAll().size)
        assertEquals(1, database.favoriteGroupDao().getAllItems().size)
    }

    @Test
    fun import_ignoresLegacySearchKeywords() = runBlocking {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "exportedAt": 1700000000000,
              "history": [
                {"videoId": "legacy-h1", "videoJson": "{}", "positionMs": 5, "durationMs": 50, "watchedAt": 30, "episodeIndex": 0}
              ],
              "searchKeywords": [
                {"keyword": "should-not-import", "searchedAt": 100}
              ]
            }
        """.trimIndent()

        val result = repository.importJson(legacyJson)
        assertTrue(result is BackupImportResult.Success)
        assertEquals(1, database.historyDao().count())
        assertEquals(0, database.searchKeywordDao().getAll().size)
    }

    @Test
    fun import_legacyBackupWithoutSiteId_defaultsTo123av() = runBlocking {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "exportedAt": 1700000000000,
              "favorites": [
                {"videoId": "legacy-v1", "videoJson": "{}", "favoritedAt": 100}
              ],
              "favoriteGroups": [
                {"groupId": 1, "name": "默认", "createdAt": 10}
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
              "searchKeywords": []
            }
        """.trimIndent()

        val result = repository.importJson(legacyJson)
        assertTrue(result is BackupImportResult.Success)

        val fav = database.favoriteDao().getAll().single()
        assertEquals("123av", fav.siteId)
        assertEquals("legacy-v1", fav.videoId)

        val hist = database.historyDao().getAll().single()
        assertEquals("123av", hist.siteId)
        assertEquals("legacy-v1", hist.videoId)

        val groupItem = database.favoriteGroupDao().getAllItems().single()
        assertEquals("123av", groupItem.siteId)
        assertEquals("legacy-v1", groupItem.videoId)

        val actress = database.followedActressDao().getAll().single()
        assertEquals("123av", actress.primarySiteId)
        assertEquals("{}", actress.sitePathsJson)
    }

    @Test
    fun import_rejectsNewerSchemaVersion() = runBlocking {
        val result = repository.importJson("""{"schemaVersion":99}""")
        assertTrue(result is BackupImportResult.Failure)
    }

    @Test
    fun exportImport_includesOverridesAndOnlyManualMappings() = runBlocking {
        database.actressOverrideDao().upsert(
            ActressOverrideEntity(
                overrideKey = "path:/cn/actresses/a1",
                site123avPath = "/cn/actresses/a1",
                customAvatarUrl = "https://cdn.example/avatar.jpg",
                updatedAt = 100L
            )
        )
        database.actressMappingDao().upsertAll(
            listOf(
                ActressMappingEntity(
                    matchKey = "en:auto",
                    normalizedEnglishKey = "auto",
                    site123avPath = "/cn/actresses/auto",
                    siteLtxPath = "/idol/auto",
                    displayName = "Auto",
                    avatarUrl = "",
                    isNegativeHit = false,
                    expiresAt = 999L,
                    updatedAt = 10L,
                    isManualBinding = false
                ),
                ActressMappingEntity(
                    matchKey = "manual:/cn/actresses/a1|/idol/b1",
                    site123avPath = "/cn/actresses/a1",
                    siteLtxPath = "/idol/b1",
                    displayName = "Manual",
                    avatarUrl = "",
                    isNegativeHit = false,
                    expiresAt = Long.MAX_VALUE,
                    updatedAt = 20L,
                    isManualBinding = true
                )
            )
        )

        val backup = repository.exportJson()
        database.actressOverrideDao().clear()
        database.actressMappingDao().clear()

        val result = repository.importJson(backup)
        assertTrue(result is BackupImportResult.Success)
        val counts = (result as BackupImportResult.Success).counts
        assertEquals(1, counts.actressOverrides)
        assertEquals(1, counts.manualActressMappings)
        assertEquals(1, database.actressOverrideDao().getAll().size)
        val restoredMappings = database.actressMappingDao().getAll()
        assertEquals(1, restoredMappings.size)
        assertTrue(restoredMappings.single().isManualBinding)
        assertEquals("/idol/b1", restoredMappings.single().siteLtxPath)
    }
}
