package com.av123.video.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.model.DEFAULT_SITE_ID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 回归：收藏记录 upsert 不能用 INSERT OR REPLACE，
 * 否则同一 (siteId, videoId) 更新会触发外键级联，把该视频从所有收藏夹中移除。
 */
@RunWith(AndroidJUnit4::class)
class FavoriteGroupMembershipTest {

    private lateinit var context: Context
    private var database: VideoHubDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(TEST_DB)
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun `upserting a favorite keeps its group memberships`() = runBlocking {
        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val favoriteDao = db.favoriteDao()
        val groupDao = db.favoriteGroupDao()
        val videoId = "v1"
        favoriteDao.insertIfAbsent(
            FavoriteEntity(
                siteId = DEFAULT_SITE_ID,
                videoId = videoId,
                videoJson = "{}",
                favoritedAt = 1L
            )
        )
        val groupId = groupDao.insert(FavoriteGroupEntity(name = "G", createdAt = 1L))
        groupDao.upsertItems(
            listOf(
                FavoriteGroupItemEntity(
                    groupId = groupId,
                    siteId = DEFAULT_SITE_ID,
                    videoId = videoId,
                    addedAt = 1L
                )
            )
        )

        // 与备份恢复/收藏记录恢复相同的批量写入路径
        favoriteDao.upsertAll(
            listOf(
                FavoriteEntity(
                    siteId = DEFAULT_SITE_ID,
                    videoId = videoId,
                    videoJson = "{\"title\":\"updated\"}",
                    favoritedAt = 2L
                )
            )
        )

        assertEquals(2L, favoriteDao.getAll().single().favoritedAt)
        assertEquals(listOf(videoId), groupDao.getAllItems().map { it.videoId })
        assertEquals(listOf(groupId), groupDao.getAllItems().map { it.groupId })
    }

    private companion object {
        const val TEST_DB = "favorite-membership-test.db"
    }
}
