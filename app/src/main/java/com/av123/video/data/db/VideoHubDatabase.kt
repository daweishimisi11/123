package com.av123.video.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 应用本地数据库：观看历史、收藏、收藏夹、关注女演员、搜索词、首页/列表页磁盘缓存、
 * 每日观看时长以及跨站封面/女优映射缓存。
 * 旧的 DataStore 字符串记录由 LegacyDataMigrator 一次性迁移进来。
 */
@Database(
    entities = [
        HistoryEntity::class,
        FavoriteEntity::class,
        FavoriteGroupEntity::class,
        FavoriteGroupItemEntity::class,
        FollowedActressEntity::class,
        FollowedActressGroupEntity::class,
        FollowedActressGroupItemEntity::class,
        FollowedActressFeedEntity::class,
        SearchKeywordEntity::class,
        PageCacheEntity::class,
        WatchDailyEntity::class,
        CoverMappingEntity::class,
        ActressMappingEntity::class,
        ActressOverrideEntity::class,
        ManualCoverEntity::class,
        PeerVideoHintEntity::class,
        ActressAvatarNegativeEntity::class,
        TpdbNegativeCacheEntity::class
    ],
    version = 19,
    exportSchema = true
)
abstract class VideoHubDatabase : RoomDatabase() {

    abstract fun historyDao(): HistoryDao
    abstract fun watchDailyDao(): WatchDailyDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun favoriteGroupDao(): FavoriteGroupDao
    abstract fun followedActressDao(): FollowedActressDao
    abstract fun followedActressGroupDao(): FollowedActressGroupDao
    abstract fun followedActressFeedDao(): FollowedActressFeedDao
    abstract fun searchKeywordDao(): SearchKeywordDao
    abstract fun pageCacheDao(): PageCacheDao
    abstract fun coverMappingDao(): CoverMappingDao
    abstract fun actressMappingDao(): ActressMappingDao
    abstract fun actressOverrideDao(): ActressOverrideDao
    abstract fun manualCoverDao(): ManualCoverDao
    abstract fun peerVideoHintDao(): PeerVideoHintDao
    abstract fun actressAvatarNegativeDao(): ActressAvatarNegativeDao
    abstract fun tpdbNegativeCacheDao(): TpdbNegativeCacheDao

    companion object {
        @Volatile
        private var instance: VideoHubDatabase? = null

        /**
         * v1 -> v2：收藏夹（favorite_groups）、收藏夹成员关系（favorite_group_items）、
         * 本地关注女演员（followed_actresses）。SQL 必须与 Room 根据实体生成的结构逐字一致，
         * 否则启动时的 schema 校验会失败并走兜底重建。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS favorite_groups (
                        groupId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorite_groups_name` " +
                        "ON favorite_groups (`name`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS favorite_group_items (
                        groupId INTEGER NOT NULL,
                        videoId TEXT NOT NULL,
                        addedAt INTEGER NOT NULL,
                        PRIMARY KEY(groupId, videoId),
                        FOREIGN KEY(groupId) REFERENCES favorite_groups(groupId)
                            ON DELETE CASCADE,
                        FOREIGN KEY(videoId) REFERENCES favorites(videoId)
                            ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_groupId` " +
                        "ON favorite_group_items (`groupId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_videoId` " +
                        "ON favorite_group_items (`videoId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS followed_actresses (
                        path TEXT NOT NULL,
                        name TEXT NOT NULL,
                        avatarUrl TEXT NOT NULL,
                        meta TEXT NOT NULL,
                        followedAt INTEGER NOT NULL,
                        PRIMARY KEY(path)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * v2 -> v3：每日观看时长表 watch_daily（观看统计页）。
         * 新表独立、不改动既有表，历史观看时长无法回填（上线后开始累计）。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS watch_daily (
                        day TEXT NOT NULL PRIMARY KEY,
                        playMs INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * v3 -> v4：多站点隔离与跨站映射表：
         * 1. 重建 `watch_history`、`favorites`、`favorite_group_items` 为 `(siteId, videoId)` 复合主键（存量默认 `'123av'`）；
         * 2. 扩展 `followed_actresses` 增加 `primarySiteId`、`japaneseName`、`sitePathsJson`；
         * 3. 将存量 `page_cache` 无前缀键迁入 `123av:` 命名空间；
         * 4. 新建 `cover_mappings` 与 `actress_mappings`。
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. watch_history
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watch_history_new` (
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
                db.execSQL(
                    """
                    INSERT INTO `watch_history_new` (
                        `siteId`, `videoId`, `videoJson`, `positionMs`, `durationMs`, `watchedAt`, `episodeIndex`
                    )
                    SELECT '123av', `videoId`, `videoJson`, `positionMs`, `durationMs`, `watchedAt`, `episodeIndex`
                    FROM `watch_history`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `watch_history`")
                db.execSQL("ALTER TABLE `watch_history_new` RENAME TO `watch_history`")

                // 2. favorites & favorite_group_items（先暂存成员，避免 DROP favorites 时外键受阻）
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `favorites_new` (
                        `siteId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `videoJson` TEXT NOT NULL,
                        `favoritedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`siteId`, `videoId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `favorites_new` (`siteId`, `videoId`, `videoJson`, `favoritedAt`)
                    SELECT '123av', `videoId`, `videoJson`, `favoritedAt`
                    FROM `favorites`
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `favorite_group_items_tmp` (
                        `groupId` INTEGER NOT NULL,
                        `siteId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `addedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `favorite_group_items_tmp` (`groupId`, `siteId`, `videoId`, `addedAt`)
                    SELECT `groupId`, '123av', `videoId`, `addedAt`
                    FROM `favorite_group_items`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `favorite_group_items`")
                db.execSQL("DROP TABLE `favorites`")
                db.execSQL("ALTER TABLE `favorites_new` RENAME TO `favorites`")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `favorite_group_items` (
                        `groupId` INTEGER NOT NULL,
                        `siteId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`groupId`, `siteId`, `videoId`),
                        FOREIGN KEY(`groupId`) REFERENCES `favorite_groups`(`groupId`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                        FOREIGN KEY(`siteId`, `videoId`) REFERENCES `favorites`(`siteId`, `videoId`) ON UPDATE NO ACTION ON DELETE CASCADE 
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_groupId` " +
                        "ON `favorite_group_items` (`groupId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_favorite_group_items_siteId_videoId` " +
                        "ON `favorite_group_items` (`siteId`, `videoId`)"
                )
                db.execSQL(
                    """
                    INSERT INTO `favorite_group_items` (`groupId`, `siteId`, `videoId`, `addedAt`)
                    SELECT `groupId`, `siteId`, `videoId`, `addedAt`
                    FROM `favorite_group_items_tmp`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `favorite_group_items_tmp`")

                // 3. followed_actresses
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `followed_actresses_new` (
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
                db.execSQL(
                    """
                    INSERT INTO `followed_actresses_new` (
                        `path`, `name`, `avatarUrl`, `meta`, `followedAt`,
                        `primarySiteId`, `japaneseName`, `sitePathsJson`
                    )
                    SELECT `path`, `name`, `avatarUrl`, `meta`, `followedAt`, '123av', '', '{}'
                    FROM `followed_actresses`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `followed_actresses`")
                db.execSQL("ALTER TABLE `followed_actresses_new` RENAME TO `followed_actresses`")

                // 4. page_cache 存量键加上 123av: 前缀
                db.execSQL(
                    """
                    UPDATE OR IGNORE `page_cache`
                    SET `cacheKey` = '123av:' || `cacheKey`
                    WHERE `cacheKey` NOT LIKE '123av:%' AND `cacheKey` NOT LIKE 'ltxjav:%'
                    """.trimIndent()
                )
                db.execSQL(
                    "DELETE FROM `page_cache` WHERE `cacheKey` NOT LIKE '123av:%' AND `cacheKey` NOT LIKE 'ltxjav:%'"
                )

                // 5. cover_mappings & actress_mappings
                db.execSQL(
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
                db.execSQL(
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
        }

        /**
         * v4 -> v5：关注分组表（followed_actress_groups / followed_actress_group_items）与
         * 关注作品本地缓存表（followed_actress_feeds）。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `followed_actress_groups` (
                        `groupId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_followed_actress_groups_name` " +
                        "ON `followed_actress_groups` (`name`)"
                )
                db.execSQL(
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
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_followed_actress_group_items_groupId` " +
                        "ON `followed_actress_group_items` (`groupId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_followed_actress_group_items_actressPath` " +
                        "ON `followed_actress_group_items` (`actressPath`)"
                )
                db.execSQL(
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
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_followed_actress_feeds_actressPath` " +
                        "ON `followed_actress_feeds` (`actressPath`)"
                )
            }
        }

        /**
         * v5 -> v6：重建 `actress_mappings` 表为通用主键 `matchKey`，拆出独立的日文/英文归一化列与路径索引，
         * 迁移原有正向映射并清理旧负缓存，使此前无日文名被误记负缓存的演员升级后立即恢复探测。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `actress_mappings_v6` (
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
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `actress_mappings_v6` (
                        `matchKey`,
                        `normalizedJapaneseName`,
                        `normalizedEnglishKey`,
                        `site123avPath`,
                        `siteLtxPath`,
                        `displayName`,
                        `avatarUrl`,
                        `isNegativeHit`,
                        `expiresAt`,
                        `updatedAt`
                    )
                    SELECT
                        'ja:' || `normalizedJapaneseName`,
                        `normalizedJapaneseName`,
                        '',
                        `site123avPath`,
                        `siteLtxPath`,
                        `displayName`,
                        `avatarUrl`,
                        `isNegativeHit`,
                        `expiresAt`,
                        `updatedAt`
                    FROM `actress_mappings`
                    WHERE `isNegativeHit` = 0 AND `normalizedJapaneseName` != ''
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `actress_mappings`")
                db.execSQL("ALTER TABLE `actress_mappings_v6` RENAME TO `actress_mappings`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_mappings_normalizedJapaneseName` " +
                        "ON `actress_mappings` (`normalizedJapaneseName`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_mappings_normalizedEnglishKey` " +
                        "ON `actress_mappings` (`normalizedEnglishKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_mappings_site123avPath` " +
                        "ON `actress_mappings` (`site123avPath`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_mappings_siteLtxPath` " +
                        "ON `actress_mappings` (`siteLtxPath`)"
                )
            }
        }

        /**
         * v6 -> v7：
         * 1. `actress_mappings` 新增 `isManualBinding` 列（手动跨站绑定标记，永久优先于自动探测与负缓存）；
         * 2. 新建 `actress_overrides` 表（自定义头像链接 + TPDB 资料补全本地持久化，跨站共用）。
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `actress_mappings` ADD COLUMN `isManualBinding` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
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
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_overrides_site123avPath` " +
                        "ON `actress_overrides` (`site123avPath`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_overrides_siteLtxPath` " +
                        "ON `actress_overrides` (`siteLtxPath`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_overrides_normalizedJapaneseName` " +
                        "ON `actress_overrides` (`normalizedJapaneseName`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_actress_overrides_normalizedEnglishKey` " +
                        "ON `actress_overrides` (`normalizedEnglishKey`)"
                )
            }
        }

        /**
         * v7 -> v8：清理此前未引入外来语检索变体时写入的自动负缓存，
         * 使 `arisu <-> alice` 等跨站演员页在升级后立即恢复探测（保留手动绑定）。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "DELETE FROM `actress_mappings` WHERE `isNegativeHit` = 1 AND `isManualBinding` = 0"
                )
            }
        }

        /**
         * v8 -> v9：
         * 1. `followed_actresses` 新增 `hasUnreadUpdate` 列（手动更新后置顶与小红点角标持久化）；
         * 2. `actress_overrides` 新增 `customJapaneseName` 列（双站均缺日文名时的手动输入日文名持久化）。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `followed_actresses` ADD COLUMN `hasUnreadUpdate` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `actress_overrides` ADD COLUMN `customJapaneseName` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * v9 -> v10：`actress_mappings` 新增 `japaneseDisplayName` 列，
         * 将匹配用归一化 key 与保留括号/别名的显示名拆开，避免括号别名粘连。
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `actress_mappings` ADD COLUMN `japaneseDisplayName` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * v10 -> v11：`followed_actress_groups` 新增 `sortOrder` 列（手动分组排序）。
         * 按升级前界面顺序 `createdAt DESC` 回填（同一时间按 groupId DESC 稳定排序），
         * 使已有分组保持原顺序，后续新建分组追加到末尾。
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `followed_actress_groups` " +
                        "ADD COLUMN `sortOrder` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    UPDATE `followed_actress_groups`
                    SET `sortOrder` = (
                        SELECT COUNT(*) FROM `followed_actress_groups` AS `other`
                        WHERE `other`.`createdAt` > `followed_actress_groups`.`createdAt`
                            OR (`other`.`createdAt` = `followed_actress_groups`.`createdAt`
                                AND `other`.`groupId` > `followed_actress_groups`.`groupId`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * v11 -> v12：`favorite_groups` 新增 `sortOrder` 列（手动收藏夹排序）。
         * 按升级前界面顺序 `createdAt DESC` 回填（同一时间按 groupId DESC 稳定排序），
         * 使已有收藏夹保持原顺序，后续新建收藏夹追加到末尾。
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `favorite_groups` " +
                        "ADD COLUMN `sortOrder` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    UPDATE `favorite_groups`
                    SET `sortOrder` = (
                        SELECT COUNT(*) FROM `favorite_groups` AS `other`
                        WHERE `other`.`createdAt` > `favorite_groups`.`createdAt`
                            OR (`other`.`createdAt` = `favorite_groups`.`createdAt`
                                AND `other`.`groupId` > `favorite_groups`.`groupId`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * v12 -> v13：`followed_actresses` 新增同站多路径聚合字段：
         * 1. `siteAliasPathsJson`：各站全部存活路径有序列表（默认 `'{}'`）；
         * 2. `retiredPathsJson`：已清理/重定向退役路径墓碑集合（默认 `'[]'`）。
         */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `followed_actresses` ADD COLUMN `siteAliasPathsJson` TEXT NOT NULL DEFAULT '{}'"
                )
                db.execSQL(
                    "ALTER TABLE `followed_actresses` ADD COLUMN `retiredPathsJson` TEXT NOT NULL DEFAULT '[]'"
                )
            }
        }

        /**
         * v13 -> v14：`followed_actresses` 新增 `lastUpdatedAt` 列（默认 `0`），
         * 将原处于未读置顶态（`hasUnreadUpdate = 1`）的记录回填为高于当前最大 `followedAt` 的基准值，
         * 确保升级后已有的更新置顶顺序不断档，且后续点击仅消红点不退回。
         */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `followed_actresses` ADD COLUMN `lastUpdatedAt` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    UPDATE `followed_actresses`
                    SET `lastUpdatedAt` = COALESCE(
                        (SELECT MAX(`followedAt`) FROM `followed_actresses`),
                        0
                    ) + 1
                    WHERE `hasUnreadUpdate` = 1
                    """.trimIndent()
                )
            }
        }

        /**
         * v14 -> v15：新建 `manual_covers` 表（用户手动固定封面），不改动 `cover_mappings` 结构与数据。
         */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `manual_covers` (
                        `normalizedCode` TEXT NOT NULL,
                        `coverUrl` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`normalizedCode`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * v15 -> v16：新建 `peer_video_hints` 表（跨站对端详情轻量提示缓存）及其 (peerSiteId, peerVideoId) 索引，
         * 并新建 `actress_avatar_negatives` 表（创作者头像负缓存），不改动既有表结构与数据。
         * SQL 必须与 Room 根据实体生成的结构逐字一致。
         */
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `peer_video_hints` (
                        `normalizedCode` TEXT NOT NULL,
                        `peerSiteId` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `hasDetailFields` INTEGER NOT NULL,
                        `peerVideoId` TEXT NOT NULL,
                        `peerDetailPath` TEXT NOT NULL,
                        `peerCode` TEXT NOT NULL,
                        `synopsis` TEXT NOT NULL,
                        `releaseDateLabel` TEXT NOT NULL,
                        `releaseDateValue` TEXT NOT NULL,
                        `alternateVersionsJson` TEXT NOT NULL,
                        `sourceSiteId` TEXT NOT NULL,
                        `sourceVideoId` TEXT NOT NULL,
                        `sourceDetailPath` TEXT NOT NULL,
                        `expiresAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`normalizedCode`, `peerSiteId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_peer_video_hints_peerSiteId_peerVideoId` " +
                        "ON `peer_video_hints` (`peerSiteId`, `peerVideoId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `actress_avatar_negatives` (
                        `path` TEXT NOT NULL,
                        `expiresAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`path`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * v16 -> v17：`actress_overrides` 新增 `tpdbBirthday` 列（yyyy-MM-dd），
         * 用于持久保存出生日期并在展示时动态计算周岁（保留旧 `tpdbAge` 列作历史数据兜底）。
         */
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `actress_overrides` ADD COLUMN `tpdbBirthday` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * v17 -> v18：`actress_overrides` 新增 TPDB 扩展资料列（评分/出生地/国家码/国籍/星座/发色/瞳色/体重/纹身/穿孔/生涯结束年）。
         */
        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "tpdbCareerEndYear",
                    "tpdbRating",
                    "tpdbBirthplace",
                    "tpdbBirthplaceCode",
                    "tpdbNationality",
                    "tpdbAstrology",
                    "tpdbHairColour",
                    "tpdbEyeColour",
                    "tpdbWeight",
                    "tpdbTattoos",
                    "tpdbPiercings"
                ).forEach { column ->
                    db.execSQL(
                        "ALTER TABLE `actress_overrides` ADD COLUMN `$column` TEXT NOT NULL DEFAULT ''"
                    )
                }
            }
        }

        /**
         * v18 -> v19：统一 TPDB 正/负缓存至 Room：
         * - `actress_overrides` 新增 `tpdbGender` 列（供 WESTERN 性别分组排序直接读表，停用独立 JSON 正缓存）；
         * - 新增 `tpdb_negative_cache` 轻量负缓存表（21 天冷却，不污染业务覆盖行）。
         */
        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `actress_overrides` ADD COLUMN `tpdbGender` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tpdb_negative_cache` (
                        `lookupKey` TEXT NOT NULL,
                        `expiresAtMs` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`lookupKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        private const val DATABASE_NAME = "videohub.db"

        /**
         * 指定库名创建实例（迁移测试使用，应用内统一走 [get]）。
         * 只注册已知迁移；未识别版本让 Room 显式失败，绝不静默删库。
         */
        fun create(context: Context, databaseName: String): VideoHubDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                VideoHubDatabase::class.java,
                databaseName
            )
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                    MIGRATION_15_16,
                    MIGRATION_16_17,
                    MIGRATION_17_18,
                    MIGRATION_18_19
                )
                .build()

        fun get(context: Context): VideoHubDatabase =
            instance ?: synchronized(this) {
                instance ?: create(context, DATABASE_NAME).also { instance = it }
            }
    }
}
