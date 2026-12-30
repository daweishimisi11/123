package com.av123.video.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真实迁移测试：先手工建一个 v1 库（只含 v1 的四张表），
 * 再让 Room 用正式迁移链打开它，验证数据不丢、v2/v3 新表就位。
 */
@RunWith(AndroidJUnit4::class)
class VideoHubDatabaseMigrationTest {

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
    fun migrateFromV1_preservesUserDataAndCreatesNewTables() {
        createV1Database()

        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = db.openHelper.writableDatabase

        assertEquals(CURRENT_DB_VERSION, sqlite.version)

        // v1 的历史/收藏/搜索词/列表缓存必须原样保留，并默认补齐 siteId = '123av'
        sqlite.query(
            "SELECT siteId, positionMs, durationMs, episodeIndex FROM watch_history WHERE videoId = ?",
            arrayOf<Any?>("v1")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("123av", cursor.getString(0))
            assertEquals(12_345L, cursor.getLong(1))
            assertEquals(600_000L, cursor.getLong(2))
            assertEquals(2, cursor.getInt(3))
        }
        sqlite.query(
            "SELECT siteId, favoritedAt FROM favorites WHERE videoId = ?",
            arrayOf<Any?>("v1")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("123av", cursor.getString(0))
            assertEquals(1_700_000_001L, cursor.getLong(1))
        }
        sqlite.query(
            "SELECT searchedAt FROM search_keywords WHERE keyword = ?",
            arrayOf<Any?>("v1")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1_700_000_002L, cursor.getLong(0))
        }
        sqlite.query(
            "SELECT cachedAt FROM page_cache WHERE cacheKey = ?",
            arrayOf<Any?>("123av:feed")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1_700_000_003L, cursor.getLong(0))
        }

        // v2/v3/v4 新表必须全部建好，且能正常写入
        listOf(
            "favorite_groups",
            "favorite_group_items",
            "followed_actresses",
            "followed_actress_groups",
            "followed_actress_group_items",
            "followed_actress_feeds",
            "watch_daily",
            "cover_mappings",
            "actress_mappings",
            "peer_video_hints",
            "actress_avatar_negatives"
        ).forEach { table ->
            assertTrue("缺少迁移表 $table", sqlite.hasTable(table))
        }
        sqlite.execSQL(
            "INSERT INTO watch_daily(day, playMs, updatedAt) VALUES('2026-10-18', 1000, 1)"
        )
        sqlite.query(
            "SELECT playMs FROM watch_daily WHERE day = ?",
            arrayOf<Any?>("2026-10-18")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1000L, cursor.getLong(0))
        }
    }

    @Test
    fun migrateFromV3_preservesCompositeKeysAndCreatesCrossSiteTables() {
        createV3Database()

        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = db.openHelper.writableDatabase

        assertEquals(CURRENT_DB_VERSION, sqlite.version)
        assertTrue(sqlite.hasTable("cover_mappings"))
        assertTrue(sqlite.hasTable("actress_mappings"))
        assertTrue(sqlite.hasTable("actress_overrides"))
        assertTrue(sqlite.hasTable("followed_actress_groups"))
        assertTrue(sqlite.hasTable("followed_actress_group_items"))
        assertTrue(sqlite.hasTable("followed_actress_feeds"))
        assertTrue(sqlite.hasTable("peer_video_hints"))
        assertTrue(sqlite.hasTable("actress_avatar_negatives"))

        sqlite.query(
            "SELECT siteId, addedAt FROM favorite_group_items WHERE videoId = ?",
            arrayOf<Any?>("v1")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("123av", cursor.getString(0))
            assertEquals(99L, cursor.getLong(1))
        }

        sqlite.query(
            "SELECT primarySiteId, japaneseName FROM followed_actresses WHERE path = ?",
            arrayOf<Any?>("/cn/actresses/a1")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("123av", cursor.getString(0))
            assertEquals("", cursor.getString(1))
        }

        // 确认同一 videoId 可在不同站点各自独立存留（复合主键生效）
        sqlite.execSQL(
            "INSERT INTO favorites(siteId, videoId, videoJson, favoritedAt) VALUES('ltxjav', 'v1', '{}', 200)"
        )
        sqlite.query("SELECT COUNT(*) FROM favorites WHERE videoId = 'v1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
        }
    }

    @Test
    fun migrateFromV4_createsFollowedActressGroupAndFeedTablesWithCascade() {
        createV3Database()
        val firstOpen = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = firstOpen.openHelper.writableDatabase

        assertEquals(CURRENT_DB_VERSION, sqlite.version)
        sqlite.execSQL("INSERT INTO followed_actress_groups(groupId, name, createdAt) VALUES(1, '常看', 100)")
        sqlite.execSQL("INSERT INTO followed_actress_group_items(groupId, actressPath, addedAt) VALUES(1, '/cn/actresses/a1', 101)")
        sqlite.execSQL("INSERT INTO followed_actress_feeds(actressPath, siteId, videosJson, updatedAt) VALUES('/cn/actresses/a1', '123av', '[]', 102)")

        sqlite.query("SELECT COUNT(*) FROM followed_actress_group_items WHERE actressPath = '/cn/actresses/a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        sqlite.query("SELECT COUNT(*) FROM followed_actress_feeds WHERE actressPath = '/cn/actresses/a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
    }

    @Test
    fun migrateFromV5_rebuildsActressMappingsPreservingPositiveAndPurgingNegative() {
        val v5Raw = context.openOrCreateDatabase(TEST_DB, Context.MODE_PRIVATE, null)
        try {
            createV5SchemaIn(v5Raw)
            v5Raw.execSQL(
                "INSERT INTO `actress_mappings` VALUES('三上悠亜', '/cn/actresses/yua-mikami', '/idol/yua-mikami', 'Yua Mikami', 'https://cdn.example/yua.jpg', 0, 9999999999, 100)"
            )
            v5Raw.execSQL(
                "INSERT INTO `actress_mappings` VALUES('ネガ', '', '/idol/neg', 'Neg', '', 1, 9999999999, 100)"
            )
            v5Raw.version = 5
        } finally {
            v5Raw.close()
        }

        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = db.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, sqlite.version)
        assertTrue(sqlite.hasTable("actress_overrides"))

        sqlite.query("SELECT matchKey, normalizedJapaneseName, normalizedEnglishKey, site123avPath FROM actress_mappings").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("ja:三上悠亜", c.getString(0))
            assertEquals("三上悠亜", c.getString(1))
            assertEquals("", c.getString(2))
            assertEquals("/cn/actresses/yua-mikami", c.getString(3))
            assertTrue(!c.moveToNext())
        }

        sqlite.execSQL(
            "INSERT INTO actress_mappings(matchKey, normalizedJapaneseName, normalizedEnglishKey, site123avPath, siteLtxPath, displayName, avatarUrl, isNegativeHit, expiresAt, updatedAt) " +
                "VALUES('en:aika', '', 'aika', '/cn/actresses/aika', '/idol/aika', 'Aika', 'https://cdn.example/aika.jpg', 0, 9999999999, 200)"
        )
        sqlite.query("SELECT COUNT(*) FROM actress_mappings WHERE normalizedEnglishKey = 'aika'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
    }

    @Test
    fun migrateFromV6_addsManualBindingAndCreatesActressOverridesTable() {
        val v6Raw = context.openOrCreateDatabase(TEST_DB, Context.MODE_PRIVATE, null)
        try {
            createV6SchemaIn(v6Raw)
            v6Raw.execSQL(
                "INSERT INTO `actress_mappings` VALUES('en:aika', '', 'aika', '/cn/actresses/aika', '/idol/aika', 'Aika', 'https://cdn.example/aika.jpg', 0, 9999999999, 200)"
            )
            v6Raw.version = 6
        } finally {
            v6Raw.close()
        }

        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = db.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, sqlite.version)
        assertTrue(sqlite.hasTable("actress_overrides"))

        sqlite.query("SELECT isManualBinding FROM actress_mappings WHERE matchKey = 'en:aika'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        sqlite.execSQL(
            """
            INSERT INTO actress_overrides(
                overrideKey, site123avPath, siteLtxPath, normalizedJapaneseName, normalizedEnglishKey,
                customAvatarUrl, tpdbPerformerId, tpdbName, tpdbJapaneseName, tpdbAvatarUrl,
                forceUseTpdbAvatar, tpdbAge, tpdbHeight, tpdbMeasurements, tpdbCup, tpdbDebut,
                tpdbAliasesJson, tpdbBio, updatedAt
            ) VALUES(
                'path:/cn/actresses/a1', '/cn/actresses/a1', '/idol/a1', '', 'a1',
                'https://cdn.example/custom.jpg', '', '', '', '',
                0, '', '', '', '', '', '', '', 300
            )
            """.trimIndent()
        )
        sqlite.query("SELECT customAvatarUrl FROM actress_overrides WHERE site123avPath = '/cn/actresses/a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("https://cdn.example/custom.jpg", c.getString(0))
        }
    }

    @Test
    fun migrateFromV7_purgesAutoNegativeActressMappingsPreservingManual() {
        val v7Raw = context.openOrCreateDatabase(TEST_DB, Context.MODE_PRIVATE, null)
        try {
            createV7SchemaIn(v7Raw)
            // 自动负缓存（应被 MIGRATION_7_8 清理）
            v7Raw.execSQL(
                "INSERT INTO `actress_mappings` VALUES('en:alice miyuki', '', 'alice miyuki', '/cn/actresses/miyuki-arisu', '', 'Arisu Miyuki', '', 1, 0, 9999999999, 100)"
            )
            // 正常已匹配缓存（应保留）
            v7Raw.execSQL(
                "INSERT INTO `actress_mappings` VALUES('en:aika', '', 'aika', '/cn/actresses/aika', '/idol/aika', 'Aika', 'https://cdn.example/aika.jpg', 0, 0, 9999999999, 200)"
            )
            // 手动绑定记录（即使 isNegativeHit = 1 也应保留）
            v7Raw.execSQL(
                "INSERT INTO `actress_mappings` VALUES('manual:test', '', 'test', '/cn/actresses/test', '', 'Test', '', 1, 1, 9999999999, 300)"
            )
            v7Raw.execSQL(
                """
                INSERT INTO `actress_overrides`(
                    overrideKey, site123avPath, siteLtxPath, normalizedJapaneseName, normalizedEnglishKey,
                    customAvatarUrl, tpdbPerformerId, tpdbName, tpdbJapaneseName, tpdbAvatarUrl,
                    forceUseTpdbAvatar, tpdbAge, tpdbHeight, tpdbMeasurements, tpdbCup, tpdbDebut,
                    tpdbAliasesJson, tpdbBio, updatedAt
                ) VALUES(
                    'path:/cn/actresses/aika', '/cn/actresses/aika', '/idol/aika', '', 'aika',
                    'https://cdn.example/custom.jpg', '', '', '', '',
                    0, '', '', '', '', '', '', '', 400
                )
                """.trimIndent()
            )
            v7Raw.version = 7
        } finally {
            v7Raw.close()
        }

        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = db.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, sqlite.version)

        sqlite.query("SELECT COUNT(*) FROM actress_mappings WHERE matchKey = 'en:alice miyuki'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        sqlite.query("SELECT COUNT(*) FROM actress_mappings WHERE matchKey = 'en:aika'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        sqlite.query("SELECT COUNT(*) FROM actress_mappings WHERE matchKey = 'manual:test'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        sqlite.query("SELECT customAvatarUrl FROM actress_overrides WHERE overrideKey = 'path:/cn/actresses/aika'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("https://cdn.example/custom.jpg", c.getString(0))
        }
    }

    @Test
    fun migrateFromV8_addsUnreadUpdateAndCustomJapaneseNameColumns() {
        val v8Raw = context.openOrCreateDatabase(TEST_DB, Context.MODE_PRIVATE, null)
        try {
            createV8SchemaIn(v8Raw)
            v8Raw.execSQL(
                "INSERT INTO `followed_actresses` VALUES('/cn/actresses/a1', 'A1', '', '', 100, '123av', '', '{}')"
            )
            v8Raw.execSQL(
                "INSERT INTO `actress_overrides` VALUES('path:/cn/actresses/a1', '/cn/actresses/a1', '', '', 'a1', 'https://cdn.example/a1.jpg', '', '', '', '', 0, '', '', '', '', '', '', '', 200)"
            )
            v8Raw.version = 8
        } finally {
            v8Raw.close()
        }

        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = db.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, sqlite.version)

        sqlite.query("SELECT hasUnreadUpdate FROM followed_actresses WHERE path = '/cn/actresses/a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        sqlite.query("SELECT customJapaneseName FROM actress_overrides WHERE overrideKey = 'path:/cn/actresses/a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("", c.getString(0))
        }
    }

    @Test
    fun migrateFromV10_backfillsGroupSortOrderInPreviousDisplayOrder() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL(
            "INSERT INTO `followed_actress_groups` (`name`, `createdAt`) VALUES ('A', 100), ('B', 200), ('C', 200)"
        )

        // 还原成 v10 的分组表与收藏夹表结构（均无 sortOrder），令正式迁移链只跑 v10 -> v12
        sqlite.execSQL("PRAGMA foreign_keys = OFF")
        sqlite.execSQL(
            """
            CREATE TABLE `followed_actress_groups_v10` (
                `groupId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO `followed_actress_groups_v10` (`groupId`, `name`, `createdAt`) " +
                "SELECT `groupId`, `name`, `createdAt` FROM `followed_actress_groups`"
        )
        sqlite.execSQL("DROP TABLE `followed_actress_groups`")
        sqlite.execSQL("ALTER TABLE `followed_actress_groups_v10` RENAME TO `followed_actress_groups`")
        sqlite.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_followed_actress_groups_name` " +
                "ON `followed_actress_groups` (`name`)"
        )
        sqlite.execSQL(
            """
            CREATE TABLE `favorite_groups_v10` (
                `groupId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO `favorite_groups_v10` (`groupId`, `name`, `createdAt`) " +
                "SELECT `groupId`, `name`, `createdAt` FROM `favorite_groups`"
        )
        sqlite.execSQL("DROP TABLE `favorite_groups`")
        sqlite.execSQL("ALTER TABLE `favorite_groups_v10` RENAME TO `favorite_groups`")
        sqlite.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorite_groups_name` " +
                "ON `favorite_groups` (`name`)"
        )
        // followed_actresses 也必须回到 v12 之前的表结构，否则正式迁移链执行 12 -> 13 时会重复加列
        downgradeFollowedActressesToV12Schema(sqlite)
        downgradeActressOverridesSchema(sqlite, keepBirthday = false)
        sqlite.version = 10
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)
        after.query("SELECT `name`, `sortOrder` FROM `followed_actress_groups` ORDER BY `sortOrder` ASC")
            .use { cursor ->
                val names = mutableListOf<String>()
                val orders = mutableListOf<Int>()
                while (cursor.moveToNext()) {
                    names += cursor.getString(0)
                    orders += cursor.getInt(1)
                }
                // 迁移前界面按 createdAt DESC 显示，同时间按 groupId DESC 稳定
                assertEquals(listOf("C", "B", "A"), names)
                assertEquals(listOf(0, 1, 2), orders)
            }
    }

    @Test
    fun migrateFromV11_backfillsFavoriteGroupSortOrderInPreviousDisplayOrder() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL("PRAGMA foreign_keys = OFF")
        sqlite.execSQL("DELETE FROM `favorite_groups`")
        sqlite.execSQL(
            "INSERT INTO `favorite_groups` (`name`, `createdAt`) VALUES ('A', 100), ('B', 200), ('C', 200)"
        )

        // 还原成 v11 的收藏夹表结构（无 sortOrder），令正式迁移链只跑 v11 -> v12
        sqlite.execSQL(
            """
            CREATE TABLE `favorite_groups_v11` (
                `groupId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO `favorite_groups_v11` (`groupId`, `name`, `createdAt`) " +
                "SELECT `groupId`, `name`, `createdAt` FROM `favorite_groups`"
        )
        sqlite.execSQL("DROP TABLE `favorite_groups`")
        sqlite.execSQL("ALTER TABLE `favorite_groups_v11` RENAME TO `favorite_groups`")
        sqlite.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorite_groups_name` " +
                "ON `favorite_groups` (`name`)"
        )
        // followed_actresses 也必须回到 v12 之前的表结构，否则正式迁移链执行 12 -> 13 时会重复加列
        downgradeFollowedActressesToV12Schema(sqlite)
        downgradeActressOverridesSchema(sqlite, keepBirthday = false)
        sqlite.version = 11
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)
        after.query("SELECT `name`, `sortOrder` FROM `favorite_groups` ORDER BY `sortOrder` ASC")
            .use { cursor ->
                val names = mutableListOf<String>()
                val orders = mutableListOf<Int>()
                while (cursor.moveToNext()) {
                    names += cursor.getString(0)
                    orders += cursor.getInt(1)
                }
                // 迁移前界面按 createdAt DESC 显示，同时间按 groupId DESC 稳定
                assertEquals(listOf("C", "B", "A"), names)
                assertEquals(listOf(0, 1, 2), orders)
            }
    }

    @Test
    fun migrateFromV12_addsAliasAndRetiredColumnsPreservingDataAndForeignKeys() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL(
            "INSERT INTO `followed_actress_groups` (`groupId`, `name`, `createdAt`, `sortOrder`) " +
                "VALUES (1, '常看', 100, 0)"
        )
        sqlite.execSQL(
            "INSERT INTO `followed_actress_group_items` (`groupId`, `actressPath`, `addedAt`) " +
                "VALUES (1, '/cn/actresses/a1', 101)"
        )
        sqlite.execSQL(
            "INSERT INTO `followed_actress_feeds` (`actressPath`, `siteId`, `videosJson`, `updatedAt`) " +
                "VALUES ('/cn/actresses/a1', '123av', '[]', 102)"
        )

        // 还原成 v12 的 followed_actresses 结构（无 v13 新增两列），令正式迁移链只跑 v12 -> v13
        sqlite.execSQL("PRAGMA foreign_keys = OFF")
        sqlite.execSQL(
            """
            CREATE TABLE `followed_actresses_v12` (
                `path` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL,
                `meta` TEXT NOT NULL,
                `followedAt` INTEGER NOT NULL,
                `primarySiteId` TEXT NOT NULL,
                `japaneseName` TEXT NOT NULL,
                `sitePathsJson` TEXT NOT NULL,
                `hasUnreadUpdate` INTEGER NOT NULL,
                PRIMARY KEY(`path`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO `followed_actresses_v12` (" +
                "`path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate`) " +
                "SELECT `path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate` FROM `followed_actresses`"
        )
        sqlite.execSQL("DROP TABLE `followed_actresses`")
        sqlite.execSQL("ALTER TABLE `followed_actresses_v12` RENAME TO `followed_actresses`")
        // actress_overrides 回到 v16 结构，否则 16 -> 17 / 17 -> 18 会对已存在列重复 ADD COLUMN
        downgradeActressOverridesSchema(sqlite, keepBirthday = false)
        sqlite.version = 12
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)

        after.query(
            "SELECT name, followedAt, primarySiteId, sitePathsJson, hasUnreadUpdate, " +
                "siteAliasPathsJson, retiredPathsJson FROM followed_actresses WHERE path = ?",
            arrayOf<Any?>("/cn/actresses/a1")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Actor1", cursor.getString(0))
            assertEquals(50L, cursor.getLong(1))
            assertEquals("123av", cursor.getString(2))
            assertEquals("{}", cursor.getString(3))
            assertEquals(0, cursor.getInt(4))
            assertEquals("{}", cursor.getString(5))
            assertEquals("[]", cursor.getString(6))
        }
        after.query(
            "SELECT COUNT(*) FROM followed_actress_group_items WHERE actressPath = '/cn/actresses/a1'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        after.query(
            "SELECT COUNT(*) FROM followed_actress_feeds WHERE actressPath = '/cn/actresses/a1'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        after.query("PRAGMA foreign_key_check").use { c ->
            assertTrue("迁移后不应存在外键破坏", !c.moveToFirst())
        }

        // 外键级联完整性：删除关注主行后分组项与作品缓存应一并清理
        after.execSQL("PRAGMA foreign_keys = ON")
        after.execSQL("DELETE FROM followed_actresses WHERE path = '/cn/actresses/a1'")
        after.query(
            "SELECT COUNT(*) FROM followed_actress_group_items WHERE actressPath = '/cn/actresses/a1'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        after.query(
            "SELECT COUNT(*) FROM followed_actress_feeds WHERE actressPath = '/cn/actresses/a1'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
    }

    @Test
    fun migrateFromV13_addsLastUpdatedAtAndBackfillsUnreadRows() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL("DELETE FROM `followed_actresses`")
        sqlite.execSQL(
            "INSERT INTO `followed_actresses` (" +
                "`path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate`, `siteAliasPathsJson`, `retiredPathsJson`) " +
                "VALUES ('/cn/actresses/unread', 'Unread', '', '', 100, '123av', '', '{}', 1, '{}', '[]')"
        )
        sqlite.execSQL(
            "INSERT INTO `followed_actresses` (" +
                "`path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate`, `siteAliasPathsJson`, `retiredPathsJson`) " +
                "VALUES ('/cn/actresses/read', 'Read', '', '', 200, '123av', '', '{}', 0, '{}', '[]')"
        )

        // 还原成 v13 的 followed_actresses 结构（无 lastUpdatedAt），令正式迁移链只跑 v13 -> v14
        sqlite.execSQL("PRAGMA foreign_keys = OFF")
        sqlite.execSQL(
            """
            CREATE TABLE `followed_actresses_v13` (
                `path` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL,
                `meta` TEXT NOT NULL,
                `followedAt` INTEGER NOT NULL,
                `primarySiteId` TEXT NOT NULL,
                `japaneseName` TEXT NOT NULL,
                `sitePathsJson` TEXT NOT NULL DEFAULT '{}',
                `hasUnreadUpdate` INTEGER NOT NULL,
                `siteAliasPathsJson` TEXT NOT NULL DEFAULT '{}',
                `retiredPathsJson` TEXT NOT NULL DEFAULT '[]',
                PRIMARY KEY(`path`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO `followed_actresses_v13` (" +
                "`path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate`, `siteAliasPathsJson`, `retiredPathsJson`) " +
                "SELECT `path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate`, `siteAliasPathsJson`, `retiredPathsJson` " +
                "FROM `followed_actresses`"
        )
        sqlite.execSQL("DROP TABLE `followed_actresses`")
        sqlite.execSQL("ALTER TABLE `followed_actresses_v13` RENAME TO `followed_actresses`")
        // actress_overrides 回到 v16 结构，否则 16 -> 17 / 17 -> 18 会对已存在列重复 ADD COLUMN
        downgradeActressOverridesSchema(sqlite, keepBirthday = false)
        sqlite.version = 13
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)

        after.query(
            "SELECT `lastUpdatedAt`, `hasUnreadUpdate` FROM `followed_actresses` WHERE `path` = ?",
            arrayOf<Any?>("/cn/actresses/unread")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(201L, cursor.getLong(0))
            assertEquals(1, cursor.getInt(1))
        }
        after.query(
            "SELECT `lastUpdatedAt`, `hasUnreadUpdate` FROM `followed_actresses` WHERE `path` = ?",
            arrayOf<Any?>("/cn/actresses/read")
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0L, cursor.getLong(0))
            assertEquals(0, cursor.getInt(1))
        }
    }

    @Test
    fun migrateFromV14_createsManualCoversAndPreservesCoverMappings() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL(
            "INSERT INTO cover_mappings(normalizedCode, canonicalSlug, coverUrl123av, isNegativeHit, expiresAt, updatedAt) " +
                "VALUES('SDAB-047', 'sdab-047', 'https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg', 0, 9999999999, 100)"
        )
        // 还原成 v14 结构（无 manual_covers），令正式迁移链只跑 v14 -> v15
        sqlite.execSQL("DROP TABLE `manual_covers`")
        // actress_overrides 回到 v16 结构，否则 16 -> 17 / 17 -> 18 会对已存在列重复 ADD COLUMN
        downgradeActressOverridesSchema(sqlite, keepBirthday = false)
        sqlite.version = 14
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)
        assertTrue(after.hasTable("manual_covers"))

        after.execSQL(
            "INSERT INTO manual_covers(normalizedCode, coverUrl, source, updatedAt) " +
                "VALUES('SDAB-047', 'https://image.hornyjav.com/image/sdab-047-rm.jpg', 'hornyjav', 200)"
        )
        after.query(
            "SELECT coverUrl, source, updatedAt FROM manual_covers WHERE normalizedCode = 'SDAB-047'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("https://image.hornyjav.com/image/sdab-047-rm.jpg", cursor.getString(0))
            assertEquals("hornyjav", cursor.getString(1))
            assertEquals(200L, cursor.getLong(2))
        }
        after.query(
            "SELECT coverUrl123av FROM cover_mappings WHERE normalizedCode = 'SDAB-047'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg", cursor.getString(0))
        }
    }

    @Test
    fun migrateFromV15_createsPeerVideoHintsTableAndIndexIdempotently() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL(
            "INSERT INTO cover_mappings(normalizedCode, canonicalSlug, coverUrl123av, isNegativeHit, expiresAt, updatedAt) " +
                "VALUES('SNOS-461', 'snos-461', 'https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg', 0, 9999999999, 100)"
        )
        // 还原成 v15 结构（无 peer_video_hints / actress_avatar_negatives 表），令正式迁移链只跑 v15 -> v16
        sqlite.execSQL("DROP INDEX IF EXISTS `index_peer_video_hints_peerSiteId_peerVideoId`")
        sqlite.execSQL("DROP TABLE IF EXISTS `peer_video_hints`")
        sqlite.execSQL("DROP TABLE IF EXISTS `actress_avatar_negatives`")
        // actress_overrides 回到 v16 结构，否则 16 -> 17 / 17 -> 18 会对已存在列重复 ADD COLUMN
        downgradeActressOverridesSchema(sqlite, keepBirthday = false)
        sqlite.version = 15
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)
        assertTrue(after.hasTable("peer_video_hints"))
        assertTrue(after.hasIndex("index_peer_video_hints_peerSiteId_peerVideoId"))
        assertTrue(after.hasTable("actress_avatar_negatives"))

        // 旧表数据保留
        after.query(
            "SELECT coverUrl123av FROM cover_mappings WHERE normalizedCode = 'SNOS-461'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg", cursor.getString(0))
        }

        // 新表可插入/查询，列顺序与类型与实体一致
        after.execSQL(
            """
            INSERT INTO `peer_video_hints` (
                `normalizedCode`, `peerSiteId`, `status`, `hasDetailFields`, `peerVideoId`,
                `peerDetailPath`, `peerCode`, `synopsis`, `releaseDateLabel`, `releaseDateValue`,
                `alternateVersionsJson`, `sourceSiteId`, `sourceVideoId`, `sourceDetailPath`,
                `expiresAt`, `updatedAt`
            ) VALUES (
                'SNOS-461', '123av', 'hit', 1, 'snos-461',
                '/cn/v/snos-461', 'SNOS-461', '简介', '发布日期', '2024-05-01',
                '[]', 'ltxjav', 'snos-461', '/video/snos-461',
                9999999999, 200
            )
            """.trimIndent()
        )
        after.query(
            "SELECT status, hasDetailFields, peerVideoId, synopsis, releaseDateValue, sourceSiteId, expiresAt " +
                "FROM peer_video_hints WHERE normalizedCode = 'SNOS-461' AND peerSiteId = '123av'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("hit", cursor.getString(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals("snos-461", cursor.getString(2))
            assertEquals("简介", cursor.getString(3))
            assertEquals("2024-05-01", cursor.getString(4))
            assertEquals("ltxjav", cursor.getString(5))
            assertEquals(9999999999L, cursor.getLong(6))
        }

        after.execSQL(
            "INSERT INTO `actress_avatar_negatives` (`path`, `expiresAt`, `updatedAt`) " +
                "VALUES('/ja/actresses/neg', 9999999999, 300)"
        )
        after.query(
            "SELECT expiresAt, updatedAt FROM actress_avatar_negatives WHERE path = '/ja/actresses/neg'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(9999999999L, cursor.getLong(0))
            assertEquals(300L, cursor.getLong(1))
        }

        // 再次打开幂等：迁移不重复执行、数据保留
        migrated.close()
        database = null
        val reopened = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val reopenedDb = reopened.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, reopenedDb.version)
        assertTrue(reopenedDb.hasTable("peer_video_hints"))
        assertTrue(reopenedDb.hasIndex("index_peer_video_hints_peerSiteId_peerVideoId"))
        assertTrue(reopenedDb.hasTable("actress_avatar_negatives"))
        reopenedDb.query("SELECT COUNT(*) FROM peer_video_hints WHERE normalizedCode = 'SNOS-461'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
        reopenedDb.query("SELECT COUNT(*) FROM actress_avatar_negatives WHERE path = '/ja/actresses/neg'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun migrateFromV16_addsTpdbBirthdayColumnPreservingLegacyOverrides() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL(
            "INSERT INTO actress_overrides(overrideKey, site123avPath, siteLtxPath, normalizedJapaneseName, " +
                "normalizedEnglishKey, customAvatarUrl, customJapaneseName, tpdbPerformerId, tpdbName, " +
                "tpdbJapaneseName, tpdbAvatarUrl, forceUseTpdbAvatar, tpdbAge, tpdbHeight, tpdbMeasurements, " +
                "tpdbCup, tpdbDebut, tpdbAliasesJson, tpdbBio, updatedAt) " +
                "VALUES('k1', '/cn/actresses/a1', '', 'name', 'name', 'https://example.com/a.jpg', '手動', " +
                "'p1', 'TPDB', 'TPDB日', '', 1, '25', '160', 'B85', 'D', '2020', '[]', 'bio', 123)"
        )
        // 还原成 v16 结构（无 tpdbBirthday 与 v18 扩展列），令正式迁移链只跑 v16 -> v18
        downgradeActressOverridesSchema(sqlite, keepBirthday = false)
        sqlite.version = 16
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)
        after.query(
            "SELECT customAvatarUrl, customJapaneseName, tpdbAge, tpdbBirthday, tpdbRating, " +
                "tpdbBirthplace, tpdbWeight FROM actress_overrides WHERE overrideKey = 'k1'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("https://example.com/a.jpg", cursor.getString(0))
            assertEquals("手動", cursor.getString(1))
            assertEquals("25", cursor.getString(2))
            // v17/v18 新增列均以空串默认值补齐
            assertEquals("", cursor.getString(3))
            assertEquals("", cursor.getString(4))
            assertEquals("", cursor.getString(5))
            assertEquals("", cursor.getString(6))
        }
    }

    @Test
    fun migrateFromV17_addsExtendedTpdbColumnsPreservingBirthday() {
        createV3Database()
        val initial = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val sqlite = initial.openHelper.writableDatabase
        sqlite.execSQL(
            "INSERT INTO actress_overrides(overrideKey, site123avPath, siteLtxPath, normalizedJapaneseName, " +
                "normalizedEnglishKey, customAvatarUrl, customJapaneseName, tpdbPerformerId, tpdbName, " +
                "tpdbJapaneseName, tpdbAvatarUrl, forceUseTpdbAvatar, tpdbAge, tpdbBirthday, tpdbHeight, " +
                "tpdbMeasurements, tpdbCup, tpdbDebut, tpdbAliasesJson, tpdbBio, updatedAt) " +
                "VALUES('k2', '/cn/actresses/a2', '', 'name2', 'name2', '', '', 'p2', 'TPDB2', 'TPDB日2', " +
                "'', 0, '', '1995-08-15', '', '', '', '', '[]', '', 456)"
        )
        // 还原成 v17 结构（保留 tpdbBirthday，去掉 v18 的 11 个扩展列），令正式迁移链只跑 v17 -> v18
        downgradeActressOverridesSchema(sqlite, keepBirthday = true)
        sqlite.version = 17
        initial.close()
        database = null

        val migrated = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val after = migrated.openHelper.writableDatabase
        assertEquals(CURRENT_DB_VERSION, after.version)
        after.query(
            "SELECT tpdbBirthday, tpdbCareerEndYear, tpdbRating, tpdbBirthplace, tpdbBirthplaceCode, " +
                "tpdbNationality, tpdbAstrology, tpdbHairColour, tpdbEyeColour, tpdbWeight, tpdbTattoos, " +
                "tpdbPiercings FROM actress_overrides WHERE overrideKey = 'k2'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("1995-08-15", cursor.getString(0))
            for (index in 1..11) {
                assertEquals("", cursor.getString(index))
            }
        }
    }

    /**
     * 把 `followed_actresses` 还原成 v12 及之前的结构（无 v13/v14 新增列）。
     *
     * v10/v11 用例的初始库由当前 Room 直接建出，表里已带 `siteAliasPathsJson`、
     * `retiredPathsJson` 与 `lastUpdatedAt`；若只回退收藏夹/分组表，后续迁移链
     * 执行 12 -> 13 时会对已存在的列再次 `ADD COLUMN` 而失败。
     */
    private fun downgradeFollowedActressesToV12Schema(sqlite: SupportSQLiteDatabase) {
        sqlite.execSQL(
            """
            CREATE TABLE `followed_actresses_v12` (
                `path` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL,
                `meta` TEXT NOT NULL,
                `followedAt` INTEGER NOT NULL,
                `primarySiteId` TEXT NOT NULL,
                `japaneseName` TEXT NOT NULL,
                `sitePathsJson` TEXT NOT NULL,
                `hasUnreadUpdate` INTEGER NOT NULL,
                PRIMARY KEY(`path`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO `followed_actresses_v12` (" +
                "`path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate`) " +
                "SELECT `path`, `name`, `avatarUrl`, `meta`, `followedAt`, `primarySiteId`, " +
                "`japaneseName`, `sitePathsJson`, `hasUnreadUpdate` FROM `followed_actresses`"
        )
        sqlite.execSQL("DROP TABLE `followed_actresses`")
        sqlite.execSQL("ALTER TABLE `followed_actresses_v12` RENAME TO `followed_actresses`")
    }

    /**
     * 把 `actress_overrides` 还原成 v16（[keepBirthday] = false）或 v17（[keepBirthday] = true）结构。
     *
     * v10-v15 用例的初始库由当前 Room 直接建出，表里已带 v17 的 `tpdbBirthday` 与 v18 的 11 个扩展列；
     * 若不回退，正式迁移链执行 16 -> 17 / 17 -> 18 时会对已存在的列重复 `ADD COLUMN` 而报错。
     * 回退时重建表以保留原有数据，并同步重建 4 个二级索引（Room 打开时会校验索引集合）。
     */
    private fun downgradeActressOverridesSchema(sqlite: SupportSQLiteDatabase, keepBirthday: Boolean) {
        val birthdayColumn = if (keepBirthday) "`tpdbBirthday` TEXT NOT NULL DEFAULT ''," else ""
        sqlite.execSQL(
            """
            CREATE TABLE `actress_overrides_downgraded` (
                `overrideKey` TEXT NOT NULL,
                `site123avPath` TEXT NOT NULL,
                `siteLtxPath` TEXT NOT NULL,
                `normalizedJapaneseName` TEXT NOT NULL,
                `normalizedEnglishKey` TEXT NOT NULL,
                `customAvatarUrl` TEXT NOT NULL,
                `customJapaneseName` TEXT NOT NULL DEFAULT '',
                `tpdbPerformerId` TEXT NOT NULL,
                `tpdbName` TEXT NOT NULL,
                `tpdbJapaneseName` TEXT NOT NULL,
                `tpdbAvatarUrl` TEXT NOT NULL,
                `forceUseTpdbAvatar` INTEGER NOT NULL,
                `tpdbAge` TEXT NOT NULL,
                `tpdbHeight` TEXT NOT NULL,
                `tpdbMeasurements` TEXT NOT NULL,
                `tpdbCup` TEXT NOT NULL,
                `tpdbDebut` TEXT NOT NULL,
                `tpdbAliasesJson` TEXT NOT NULL,
                `tpdbBio` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                $birthdayColumn
                PRIMARY KEY(`overrideKey`)
            )
            """.trimIndent()
        )
        val commonColumns =
            "`overrideKey`, `site123avPath`, `siteLtxPath`, `normalizedJapaneseName`, `normalizedEnglishKey`, " +
                "`customAvatarUrl`, `customJapaneseName`, `tpdbPerformerId`, `tpdbName`, `tpdbJapaneseName`, " +
                "`tpdbAvatarUrl`, `forceUseTpdbAvatar`, `tpdbAge`, `tpdbHeight`, `tpdbMeasurements`, `tpdbCup`, " +
                "`tpdbDebut`, `tpdbAliasesJson`, `tpdbBio`, `updatedAt`"
        val copiedColumns = if (keepBirthday) "$commonColumns, `tpdbBirthday`" else commonColumns
        sqlite.execSQL(
            "INSERT INTO `actress_overrides_downgraded` ($copiedColumns) " +
                "SELECT $copiedColumns FROM `actress_overrides`"
        )
        sqlite.execSQL("DROP TABLE `actress_overrides`")
        sqlite.execSQL("ALTER TABLE `actress_overrides_downgraded` RENAME TO `actress_overrides`")
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_site123avPath` " +
                "ON `actress_overrides` (`site123avPath`)"
        )
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_siteLtxPath` " +
                "ON `actress_overrides` (`siteLtxPath`)"
        )
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_normalizedJapaneseName` " +
                "ON `actress_overrides` (`normalizedJapaneseName`)"
        )
        sqlite.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_normalizedEnglishKey` " +
                "ON `actress_overrides` (`normalizedEnglishKey`)"
        )
    }

    private fun SupportSQLiteDatabase.hasTable(table: String): Boolean =
        query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf<Any?>(table)
        ).use { it.moveToFirst() }

    private fun SupportSQLiteDatabase.hasIndex(indexName: String): Boolean =
        query(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND name = ?",
            arrayOf<Any?>(indexName)
        ).use { it.moveToFirst() }

    /**
     * v5-v8 完全相同的基础表。 SQL 直接取自 app/schemas/.../{5,6,7,8}.json，
     * 避免用 ALTER TABLE 手工拼装出与 Room 导出 schema 不一致的复合主键/默认值。
     */
    private fun createCommonV5ToV8SchemaIn(raw: SQLiteDatabase) {
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `watch_history` (
                `siteId` TEXT NOT NULL,
                `videoId` TEXT NOT NULL,
                `videoJson` TEXT NOT NULL,
                `positionMs` INTEGER NOT NULL,
                `durationMs` INTEGER NOT NULL,
                `watchedAt` INTEGER NOT NULL,
                `episodeIndex` INTEGER NOT NULL,
                PRIMARY KEY(`siteId`, `videoId`)
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `favorites` (
                `siteId` TEXT NOT NULL,
                `videoId` TEXT NOT NULL,
                `videoJson` TEXT NOT NULL,
                `favoritedAt` INTEGER NOT NULL,
                PRIMARY KEY(`siteId`, `videoId`)
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `favorite_groups` (
                `groupId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        raw.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorite_groups_name` " +
                "ON `favorite_groups` (`name`)"
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `favorite_group_items` (
                `groupId` INTEGER NOT NULL,
                `siteId` TEXT NOT NULL,
                `videoId` TEXT NOT NULL,
                `addedAt` INTEGER NOT NULL,
                PRIMARY KEY(`groupId`, `siteId`, `videoId`),
                FOREIGN KEY(`groupId`) REFERENCES `favorite_groups`(`groupId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`siteId`, `videoId`) REFERENCES `favorites`(`siteId`, `videoId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_groupId` " +
                "ON `favorite_group_items` (`groupId`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_siteId_videoId` " +
                "ON `favorite_group_items` (`siteId`, `videoId`)"
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `followed_actresses` (
                `path` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL,
                `meta` TEXT NOT NULL,
                `followedAt` INTEGER NOT NULL,
                `primarySiteId` TEXT NOT NULL,
                `japaneseName` TEXT NOT NULL,
                `sitePathsJson` TEXT NOT NULL,
                PRIMARY KEY(`path`)
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `followed_actress_groups` (
                `groupId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        raw.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_followed_actress_groups_name` " +
                "ON `followed_actress_groups` (`name`)"
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `followed_actress_group_items` (
                `groupId` INTEGER NOT NULL,
                `actressPath` TEXT NOT NULL,
                `addedAt` INTEGER NOT NULL,
                PRIMARY KEY(`groupId`, `actressPath`),
                FOREIGN KEY(`groupId`) REFERENCES `followed_actress_groups`(`groupId`)
                    ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`actressPath`) REFERENCES `followed_actresses`(`path`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_followed_actress_group_items_groupId` " +
                "ON `followed_actress_group_items` (`groupId`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_followed_actress_group_items_actressPath` " +
                "ON `followed_actress_group_items` (`actressPath`)"
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `followed_actress_feeds` (
                `actressPath` TEXT NOT NULL,
                `siteId` TEXT NOT NULL,
                `videosJson` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`actressPath`, `siteId`),
                FOREIGN KEY(`actressPath`) REFERENCES `followed_actresses`(`path`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_followed_actress_feeds_actressPath` " +
                "ON `followed_actress_feeds` (`actressPath`)"
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `search_keywords` (
                `keyword` TEXT NOT NULL,
                `searchedAt` INTEGER NOT NULL,
                PRIMARY KEY(`keyword`)
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `page_cache` (
                `cacheKey` TEXT NOT NULL,
                `payloadJson` TEXT NOT NULL,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`cacheKey`)
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `watch_daily` (
                `day` TEXT NOT NULL,
                `playMs` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`day`)
            )
            """.trimIndent()
        )
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `cover_mappings` (
                `normalizedCode` TEXT NOT NULL,
                `canonicalSlug` TEXT NOT NULL,
                `coverUrl123av` TEXT NOT NULL,
                `isNegativeHit` INTEGER NOT NULL,
                `expiresAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`normalizedCode`)
            )
            """.trimIndent()
        )
    }

    private fun createV5SchemaIn(raw: SQLiteDatabase) {
        createCommonV5ToV8SchemaIn(raw)
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `actress_mappings` (
                `normalizedJapaneseName` TEXT NOT NULL,
                `site123avPath` TEXT NOT NULL,
                `siteLtxPath` TEXT NOT NULL,
                `displayName` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL,
                `isNegativeHit` INTEGER NOT NULL,
                `expiresAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`normalizedJapaneseName`)
            )
            """.trimIndent()
        )
    }

    private fun createV6SchemaIn(raw: SQLiteDatabase) {
        createCommonV5ToV8SchemaIn(raw)
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `actress_mappings` (
                `matchKey` TEXT NOT NULL,
                `normalizedJapaneseName` TEXT NOT NULL,
                `normalizedEnglishKey` TEXT NOT NULL,
                `site123avPath` TEXT NOT NULL,
                `siteLtxPath` TEXT NOT NULL,
                `displayName` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL,
                `isNegativeHit` INTEGER NOT NULL,
                `expiresAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`matchKey`)
            )
            """.trimIndent()
        )
        createV6ActressMappingIndicesIn(raw)
    }

    private fun createV7SchemaIn(raw: SQLiteDatabase) {
        createCommonV5ToV8SchemaIn(raw)
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `actress_mappings` (
                `matchKey` TEXT NOT NULL,
                `normalizedJapaneseName` TEXT NOT NULL,
                `normalizedEnglishKey` TEXT NOT NULL,
                `site123avPath` TEXT NOT NULL,
                `siteLtxPath` TEXT NOT NULL,
                `displayName` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL,
                `isNegativeHit` INTEGER NOT NULL,
                `isManualBinding` INTEGER NOT NULL,
                `expiresAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`matchKey`)
            )
            """.trimIndent()
        )
        createV6ActressMappingIndicesIn(raw)
        raw.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `actress_overrides` (
                `overrideKey` TEXT NOT NULL,
                `site123avPath` TEXT NOT NULL,
                `siteLtxPath` TEXT NOT NULL,
                `normalizedJapaneseName` TEXT NOT NULL,
                `normalizedEnglishKey` TEXT NOT NULL,
                `customAvatarUrl` TEXT NOT NULL,
                `tpdbPerformerId` TEXT NOT NULL,
                `tpdbName` TEXT NOT NULL,
                `tpdbJapaneseName` TEXT NOT NULL,
                `tpdbAvatarUrl` TEXT NOT NULL,
                `forceUseTpdbAvatar` INTEGER NOT NULL,
                `tpdbAge` TEXT NOT NULL,
                `tpdbHeight` TEXT NOT NULL,
                `tpdbMeasurements` TEXT NOT NULL,
                `tpdbCup` TEXT NOT NULL,
                `tpdbDebut` TEXT NOT NULL,
                `tpdbAliasesJson` TEXT NOT NULL,
                `tpdbBio` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`overrideKey`)
            )
            """.trimIndent()
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_site123avPath` " +
                "ON `actress_overrides` (`site123avPath`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_siteLtxPath` " +
                "ON `actress_overrides` (`siteLtxPath`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_normalizedJapaneseName` " +
                "ON `actress_overrides` (`normalizedJapaneseName`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_overrides_normalizedEnglishKey` " +
                "ON `actress_overrides` (`normalizedEnglishKey`)"
        )
    }

    private fun createV8SchemaIn(raw: SQLiteDatabase) = createV7SchemaIn(raw)

    private fun createV6ActressMappingIndicesIn(raw: SQLiteDatabase) {
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_mappings_normalizedJapaneseName` " +
                "ON `actress_mappings` (`normalizedJapaneseName`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_mappings_normalizedEnglishKey` " +
                "ON `actress_mappings` (`normalizedEnglishKey`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_mappings_site123avPath` " +
                "ON `actress_mappings` (`site123avPath`)"
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_actress_mappings_siteLtxPath` " +
                "ON `actress_mappings` (`siteLtxPath`)"
        )
    }

    private fun createV1Database() {
        val raw = context.openOrCreateDatabase(TEST_DB, Context.MODE_PRIVATE, null)
        try {
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `watch_history` (
                    `videoId` TEXT NOT NULL,
                    `videoJson` TEXT NOT NULL,
                    `positionMs` INTEGER NOT NULL,
                    `durationMs` INTEGER NOT NULL,
                    `watchedAt` INTEGER NOT NULL,
                    `episodeIndex` INTEGER NOT NULL,
                    PRIMARY KEY(`videoId`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `favorites` (
                    `videoId` TEXT NOT NULL,
                    `videoJson` TEXT NOT NULL,
                    `favoritedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`videoId`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `search_keywords` (
                    `keyword` TEXT NOT NULL,
                    `searchedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`keyword`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `page_cache` (
                    `cacheKey` TEXT NOT NULL,
                    `payloadJson` TEXT NOT NULL,
                    `cachedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`cacheKey`)
                )
                """.trimIndent()
            )

            raw.execSQL(
                "INSERT INTO watch_history VALUES('v1', '{}', 12345, 600000, 1700000000, 2)"
            )
            raw.execSQL("INSERT INTO favorites VALUES('v1', '{}', 1700000001)")
            raw.execSQL("INSERT INTO search_keywords VALUES('v1', 1700000002)")
            raw.execSQL("INSERT INTO page_cache VALUES('feed', '{}', 1700000003)")
            raw.version = 1
        } finally {
            raw.close()
        }
    }

    private fun createV3Database() {
        val raw = context.openOrCreateDatabase(TEST_DB, Context.MODE_PRIVATE, null)
        try {
            createV3SchemaIn(raw)
            raw.execSQL("INSERT INTO favorites VALUES('v1', '{}', 100)")
            raw.execSQL("INSERT INTO favorite_groups(groupId, name, createdAt) VALUES(1, 'g1', 10)")
            raw.execSQL("INSERT INTO favorite_group_items VALUES(1, 'v1', 99)")
            raw.execSQL("INSERT INTO followed_actresses VALUES('/cn/actresses/a1', 'Actor1', '', '', 50)")
            raw.version = 3
        } finally {
            raw.close()
        }
    }

    private fun createV3SchemaIn(raw: android.database.sqlite.SQLiteDatabase) {
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `watch_history` (
                    `videoId` TEXT NOT NULL,
                    `videoJson` TEXT NOT NULL,
                    `positionMs` INTEGER NOT NULL,
                    `durationMs` INTEGER NOT NULL,
                    `watchedAt` INTEGER NOT NULL,
                    `episodeIndex` INTEGER NOT NULL,
                    PRIMARY KEY(`videoId`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `favorites` (
                    `videoId` TEXT NOT NULL,
                    `videoJson` TEXT NOT NULL,
                    `favoritedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`videoId`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `search_keywords` (
                    `keyword` TEXT NOT NULL,
                    `searchedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`keyword`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `page_cache` (
                    `cacheKey` TEXT NOT NULL,
                    `payloadJson` TEXT NOT NULL,
                    `cachedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`cacheKey`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `favorite_groups` (
                    `groupId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            raw.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorite_groups_name` ON `favorite_groups` (`name`)"
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `favorite_group_items` (
                    `groupId` INTEGER NOT NULL,
                    `videoId` TEXT NOT NULL,
                    `addedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`groupId`, `videoId`),
                    FOREIGN KEY(`groupId`) REFERENCES `favorite_groups`(`groupId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`videoId`) REFERENCES `favorites`(`videoId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            raw.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_groupId` ON `favorite_group_items` (`groupId`)"
            )
            raw.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_videoId` ON `favorite_group_items` (`videoId`)"
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `followed_actresses` (
                    `path` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `avatarUrl` TEXT NOT NULL,
                    `meta` TEXT NOT NULL,
                    `followedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`path`)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `watch_daily` (
                    `day` TEXT NOT NULL,
                    `playMs` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`day`)
                )
                """.trimIndent()
            )
    }

    private companion object {
        const val TEST_DB = "videohub-migration-test.db"

        /** 当前 Room schema 版本，迁移完成后 sqlite.version 必须等于它 */
        const val CURRENT_DB_VERSION = 18
    }
}
