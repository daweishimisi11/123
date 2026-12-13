package com.av123.video.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressFeedEntity
import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 回归：关注演员表的 upsert 绝不能用 INSERT OR REPLACE，
 * 否则同一主键更新会先删行，外键 CASCADE 会连带清掉分组成员与作品缓存。
 */
@RunWith(AndroidJUnit4::class)
class FollowedActressGroupMembershipTest {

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
    fun upsertingAnActressKeepsGroupMembershipAndFeedCache() = runBlocking {
        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val actressDao = db.followedActressDao()
        val groupDao = db.followedActressGroupDao()
        val feedDao = db.followedActressFeedDao()
        val repo = FollowedActressRepository(
            dao = actressDao,
            groupDao = groupDao,
            feedDao = feedDao
        )
        val path = "/cn/actresses/a1"
        val actress = FollowedActressEntity(
            path = path,
            name = "A1",
            avatarUrl = "old-avatar",
            meta = "",
            followedAt = 1L,
            primarySiteId = DEFAULT_SITE_ID,
            japaneseName = "",
            sitePathsJson = "{}"
        )
        // 子表对 followed_actresses 有外键约束，必须先写入父行再写分组成员与作品缓存。
        actressDao.upsert(actress)
        val groupId = groupDao.insert(FollowedActressGroupEntity(name = "G", createdAt = 1L, sortOrder = 0))
        groupDao.upsertItems(listOf(FollowedActressGroupItemEntity(groupId, path, 1L)))
        feedDao.upsert(FollowedActressFeedEntity(path, DEFAULT_SITE_ID, "[]", 1L))

        suspend fun assertMembershipPreserved(stage: String) {
            assertEquals(stage, listOf(path), groupDao.getAllItems().map { it.actressPath })
            assertEquals(stage, setOf(groupId), groupDao.getAllItems().map { it.groupId }.toSet())
            assertNotNull(stage, feedDao.getByActressAndSite(path, DEFAULT_SITE_ID))
        }

        // 1. 直接 upsert 同一主键（头像升级、资料补全都会走这里）
        actressDao.upsert(actress.copy(avatarUrl = "new-avatar"))
        assertMembershipPreserved("upsert")

        // 2. 跨站路径合并
        repo.linkSitePath(
            path = path,
            japaneseName = "",
            targetSiteId = LTXJAV_SITE_ID,
            targetPath = "/idol/a1"
        )
        assertMembershipPreserved("linkSitePath")

        // 3. 自动 123 头像升级
        repo.upgradeAvatarTo123(
            path = path,
            japaneseName = "",
            avatarUrl123 = "https://img.123av.example/avatars/a1.jpg"
        )
        assertMembershipPreserved("upgradeAvatarTo123")

        // 4. 备份恢复的批量写入
        actressDao.upsertAll(listOf(actress.copy(avatarUrl = "restored-avatar")))
        assertMembershipPreserved("upsertAll")
    }

    private companion object {
        const val TEST_DB = "followed-membership-test.db"
    }
}
