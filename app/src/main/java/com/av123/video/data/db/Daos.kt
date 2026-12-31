package com.av123.video.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Android 低版本 SQLite 单条语句绑定参数上限为 999，批量 IN 删除按 500 分片防崩溃 */
private const val SQLITE_IN_CHUNK_SIZE = 500

@Dao
interface HistoryDao {

    @Query("SELECT * FROM watch_history ORDER BY watchedAt DESC")
    fun observeAll(): Flow<List<HistoryEntity>>

    /** 一次性快照：观看统计页计算影片总数/看完率/分类分布 */
    @Query("SELECT * FROM watch_history ORDER BY watchedAt DESC")
    suspend fun getAll(): List<HistoryEntity>

    @Query("SELECT * FROM watch_history WHERE siteId = :siteId AND videoId = :videoId LIMIT 1")
    suspend fun get(siteId: String, videoId: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: HistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<HistoryEntity>)

    @Query("DELETE FROM watch_history WHERE siteId = :siteId AND videoId = :videoId")
    suspend fun delete(siteId: String, videoId: String)

    @Query("DELETE FROM watch_history WHERE siteId = :siteId AND videoId IN (:videoIds)")
    suspend fun deleteChunk(siteId: String, videoIds: Collection<String>)

    @Transaction
    suspend fun delete(siteId: String, videoIds: Collection<String>) {
        videoIds.chunked(SQLITE_IN_CHUNK_SIZE).forEach { deleteChunk(siteId, it) }
    }

    @Transaction
    suspend fun deleteKeys(keys: Collection<Pair<String, String>>) {
        keys.groupBy({ it.first }, { it.second }).forEach { (siteId, ids) ->
            ids.chunked(SQLITE_IN_CHUNK_SIZE).forEach { deleteChunk(siteId, it) }
        }
    }

    @Query("DELETE FROM watch_history")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM watch_history")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM watch_history")
    fun observeCount(): Flow<Int>

    /** 取最旧的若干条，用于超出上限时淘汰 */
    @Query("SELECT * FROM watch_history ORDER BY watchedAt ASC LIMIT :limit")
    suspend fun oldest(limit: Int): List<HistoryEntity>
}

@Dao
interface WatchDailyDao {

    /** 当天首次计时时建行（playMs=0），已存在则忽略，随后再走增量 UPDATE */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: WatchDailyEntity)

    @Query("UPDATE watch_daily SET playMs = playMs + :deltaMs, updatedAt = :updatedAt WHERE day = :day")
    suspend fun addPlayTime(day: String, deltaMs: Long, updatedAt: Long): Int

    @Query("SELECT * FROM watch_daily WHERE day BETWEEN :start AND :end ORDER BY day ASC")
    suspend fun range(start: String, end: String): List<WatchDailyEntity>

    @Query("SELECT * FROM watch_daily ORDER BY day ASC")
    suspend fun all(): List<WatchDailyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<WatchDailyEntity>)

    /** 观察某天的墙钟时长（无行时为 0）；用于"我的"页入口副标题实时显示今日时长 */
    @Query("SELECT COALESCE((SELECT playMs FROM watch_daily WHERE day = :day), 0)")
    fun observeDayPlayMs(day: String): Flow<Long>

    /** 全部日期的观看时长合计；历史页汇总行用 */
    @Query("SELECT COALESCE(SUM(playMs), 0) FROM watch_daily")
    fun observeTotalPlayMs(): Flow<Long>
}

@Dao
interface FavoriteDao {

    @Query("SELECT * FROM favorites ORDER BY favoritedAt DESC")
    fun observeAll(): Flow<List<FavoriteEntity>>

    @Query("SELECT 1 FROM favorites WHERE siteId = :siteId AND videoId = :videoId LIMIT 1")
    fun observeIsFavorite(siteId: String, videoId: String): Flow<Int?>

    @Query("SELECT COUNT(*) FROM favorites")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE siteId = :siteId AND videoId = :videoId")
    suspend fun delete(siteId: String, videoId: String)

    @Query("DELETE FROM favorites WHERE siteId = :siteId AND videoId IN (:videoIds)")
    suspend fun deleteChunk(siteId: String, videoIds: Collection<String>)

    @Transaction
    suspend fun delete(siteId: String, videoIds: Collection<String>) {
        videoIds.chunked(SQLITE_IN_CHUNK_SIZE).forEach { deleteChunk(siteId, it) }
    }

    @Transaction
    suspend fun deleteKeys(keys: Collection<Pair<String, String>>) {
        keys.groupBy({ it.first }, { it.second }).forEach { (siteId, ids) ->
            ids.chunked(SQLITE_IN_CHUNK_SIZE).forEach { deleteChunk(siteId, it) }
        }
    }

    /**
     * 同 [FollowedActressDao]：favorite_group_items 通过外键 CASCADE 指向 favorites 复合主键，
     * REPLACE 会先删行并把视频从所有收藏夹中移除，必须走 ON CONFLICT DO UPDATE。
     */
    @Upsert
    suspend fun upsertAll(entities: List<FavoriteEntity>)

    @Query("SELECT * FROM favorites ORDER BY favoritedAt DESC")
    suspend fun getAll(): List<FavoriteEntity>

    @Query("DELETE FROM favorites")
    suspend fun clear()
}

@Dao
interface SearchKeywordDao {

    @Query("SELECT * FROM search_keywords ORDER BY searchedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SearchKeywordEntity>>

    @Query("SELECT * FROM search_keywords ORDER BY searchedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<SearchKeywordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SearchKeywordEntity)

    @Query("SELECT * FROM search_keywords ORDER BY searchedAt DESC")
    suspend fun getAll(): List<SearchKeywordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<SearchKeywordEntity>)

    @Query("DELETE FROM search_keywords WHERE keyword = :keyword")
    suspend fun delete(keyword: String)

    @Query("DELETE FROM search_keywords WHERE LOWER(keyword) = LOWER(:keyword)")
    suspend fun deleteIgnoreCase(keyword: String)

    @Query("DELETE FROM search_keywords")
    suspend fun clear()

    /** 超出上限时删除最旧的若干条 */
    @Query(
        "DELETE FROM search_keywords WHERE keyword IN (" +
            "SELECT keyword FROM search_keywords ORDER BY searchedAt ASC LIMIT :count)"
    )
    suspend fun deleteOldest(count: Int)

    @Query("SELECT COUNT(*) FROM search_keywords")
    suspend fun count(): Int
}

/** 页面缓存占用的轻量投影：只取 key 与载荷字节数，不把 JSON 读进内存 */
data class PageCacheStatRow(val cacheKey: String, val bytes: Long)

@Dao
interface PageCacheDao {

    @Query("SELECT * FROM page_cache")
    suspend fun getAll(): List<PageCacheEntity>

    @Query("SELECT cacheKey, LENGTH(CAST(payloadJson AS BLOB)) AS bytes FROM page_cache")
    suspend fun stats(): List<PageCacheStatRow>

    /** 冷启动水合只需要首页/列表页，不把详情缓存整包读进内存 */
    @Query(
        "SELECT * FROM page_cache " +
            "WHERE cacheKey NOT LIKE 'det:%' AND cacheKey NOT LIKE '%:det:%'"
    )
    suspend fun getAllForHydration(): List<PageCacheEntity>

    /** 按最近使用排序，返回超出保留上限的详情缓存 key */
    @Query(
        "SELECT cacheKey FROM page_cache " +
            "WHERE cacheKey LIKE 'det:%' OR cacheKey LIKE '%:det:%' " +
            "ORDER BY cachedAt DESC LIMIT -1 OFFSET :keep"
    )
    suspend fun detailKeysBeyond(keep: Int): List<String>

    /** 按最近写入排序，返回超出总保留条数上限的旧页面缓存 key（涵盖首页/列表/详情） */
    @Query(
        "SELECT cacheKey FROM page_cache " +
            "ORDER BY cachedAt DESC LIMIT -1 OFFSET :keep"
    )
    suspend fun allKeysBeyond(keep: Int): List<String>

    @Query("DELETE FROM page_cache WHERE cacheKey IN (:cacheKeys)")
    suspend fun deleteByKeysChunk(cacheKeys: List<String>)

    @Transaction
    suspend fun deleteByKeys(cacheKeys: List<String>) {
        cacheKeys.chunked(SQLITE_IN_CHUNK_SIZE).forEach { deleteByKeysChunk(it) }
    }

    @Query("SELECT COALESCE(SUM(LENGTH(CAST(payloadJson AS BLOB))), 0) FROM page_cache")
    suspend fun totalBytes(): Long

    @Query("SELECT * FROM page_cache WHERE cacheKey = :cacheKey")
    suspend fun get(cacheKey: String): PageCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PageCacheEntity)

    @Query("DELETE FROM page_cache WHERE cacheKey = :cacheKey")
    suspend fun delete(cacheKey: String)

    @Query("DELETE FROM page_cache")
    suspend fun clear()
}

@Dao
interface FavoriteGroupDao {

    // 按手动排序位次升序展示（兜底按创建时间倒序、groupId 升序），新建收藏夹通过 nextSortOrder 追加到末尾
    @Query("SELECT * FROM favorite_groups ORDER BY sortOrder ASC, createdAt DESC, groupId ASC")
    fun observeGroups(): Flow<List<FavoriteGroupEntity>>

    @Query("SELECT * FROM favorite_group_items")
    fun observeItems(): Flow<List<FavoriteGroupItemEntity>>

    @Query("SELECT * FROM favorite_groups ORDER BY sortOrder ASC, createdAt DESC, groupId ASC")
    suspend fun getAll(): List<FavoriteGroupEntity>

    /** 新建收藏夹的排序位次：当前最大值 + 1 */
    @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM favorite_groups")
    suspend fun nextSortOrder(): Int

    @Query("SELECT * FROM favorite_group_items")
    suspend fun getAllItems(): List<FavoriteGroupItemEntity>

    @Query("SELECT COUNT(*) FROM favorite_groups")
    suspend fun count(): Int

    @Query("SELECT * FROM favorite_groups WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): FavoriteGroupEntity?

    @Query("SELECT * FROM favorite_groups WHERE groupId = :groupId LIMIT 1")
    suspend fun get(groupId: Long): FavoriteGroupEntity?

    /** 重名时返回 -1（IGNORE），由调用方回查已有同名收藏夹 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: FavoriteGroupEntity): Long

    @Query("UPDATE favorite_groups SET name = :name WHERE groupId = :groupId")
    suspend fun rename(groupId: Long, name: String)

    @Query("UPDATE favorite_groups SET sortOrder = :sortOrder WHERE groupId = :groupId")
    suspend fun setSortOrder(groupId: Long, sortOrder: Int)

    /** 整体写回 0..n-1 的排序位次，同时消除历史重复/空洞值 */
    @Transaction
    suspend fun updateGroupOrder(groupIds: List<Long>, sortOrders: List<Int>) {
        groupIds.indices.forEach { index ->
            setSortOrder(groupIds[index], sortOrders[index])
        }
    }

    /** 成员关系由外键级联删除 */
    @Query("DELETE FROM favorite_groups WHERE groupId = :groupId")
    suspend fun delete(groupId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<FavoriteGroupItemEntity>)

    @Query(
        "DELETE FROM favorite_group_items " +
            "WHERE groupId = :groupId AND siteId = :siteId AND videoId IN (:videoIds)"
    )
    suspend fun removeItemsChunk(groupId: Long, siteId: String, videoIds: Collection<String>)

    @Transaction
    suspend fun removeItems(groupId: Long, keys: Collection<Pair<String, String>>) {
        keys.groupBy({ it.first }, { it.second }).forEach { (siteId, ids) ->
            ids.chunked(SQLITE_IN_CHUNK_SIZE).forEach { removeItemsChunk(groupId, siteId, it) }
        }
    }
}

@Dao
interface FollowedActressDao {

    @Query("SELECT * FROM followed_actresses ORDER BY followedAt DESC")
    fun observeAll(): Flow<List<FollowedActressEntity>>

    @Query("SELECT * FROM followed_actresses WHERE path = :path LIMIT 1")
    fun observeByPath(path: String): Flow<FollowedActressEntity?>

    @Query("SELECT * FROM followed_actresses WHERE japaneseName = :japaneseName AND japaneseName != '' LIMIT 1")
    fun observeByJapaneseName(japaneseName: String): Flow<FollowedActressEntity?>

    @Query("SELECT * FROM followed_actresses WHERE path = :path LIMIT 1")
    suspend fun get(path: String): FollowedActressEntity?

    @Query("SELECT * FROM followed_actresses WHERE japaneseName = :japaneseName AND japaneseName != '' LIMIT 1")
    suspend fun getByJapaneseName(japaneseName: String): FollowedActressEntity?

    @Query("SELECT * FROM followed_actresses ORDER BY followedAt DESC")
    suspend fun getAll(): List<FollowedActressEntity>

    /**
     * 必须用 ON CONFLICT DO UPDATE 而非 INSERT OR REPLACE：
     * REPLACE 会先删旧行再插新行，外键级联会把该演员的分组成员与作品缓存一并清掉。
     */
    @Upsert
    suspend fun upsert(entity: FollowedActressEntity)

    @Upsert
    suspend fun upsertAll(entities: List<FollowedActressEntity>)

    @Query("UPDATE followed_actresses SET hasUnreadUpdate = :hasUnreadUpdate WHERE path = :path")
    suspend fun updateUnreadFlag(path: String, hasUnreadUpdate: Boolean)

    @Query("DELETE FROM followed_actresses WHERE path = :path")
    suspend fun delete(path: String)

    @Query("DELETE FROM followed_actresses")
    suspend fun clear()
}

@Dao
interface FollowedActressGroupDao {

    @Query("SELECT * FROM followed_actress_groups ORDER BY sortOrder ASC, createdAt DESC, groupId ASC")
    fun observeGroups(): Flow<List<FollowedActressGroupEntity>>

    @Query("SELECT * FROM followed_actress_group_items")
    fun observeItems(): Flow<List<FollowedActressGroupItemEntity>>

    @Query("SELECT * FROM followed_actress_groups ORDER BY sortOrder ASC, createdAt DESC, groupId ASC")
    suspend fun getAll(): List<FollowedActressGroupEntity>

    /** 新建分组的排序位次：当前最大值 + 1 */
    @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM followed_actress_groups")
    suspend fun nextSortOrder(): Int

    @Query("SELECT * FROM followed_actress_group_items")
    suspend fun getAllItems(): List<FollowedActressGroupItemEntity>

    @Query("SELECT COUNT(*) FROM followed_actress_groups")
    suspend fun count(): Int

    @Query("SELECT * FROM followed_actress_groups WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): FollowedActressGroupEntity?

    @Query("SELECT * FROM followed_actress_groups WHERE groupId = :groupId LIMIT 1")
    suspend fun get(groupId: Long): FollowedActressGroupEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: FollowedActressGroupEntity): Long

    @Query("UPDATE followed_actress_groups SET name = :name WHERE groupId = :groupId")
    suspend fun rename(groupId: Long, name: String)

    @Query("UPDATE followed_actress_groups SET sortOrder = :sortOrder WHERE groupId = :groupId")
    suspend fun setSortOrder(groupId: Long, sortOrder: Int)

    /** 整体写回 0..n-1 的排序位次，同时消除历史重复/空洞值 */
    @Transaction
    suspend fun updateGroupOrder(groupIds: List<Long>, sortOrders: List<Int>) {
        groupIds.indices.forEach { index ->
            setSortOrder(groupIds[index], sortOrders[index])
        }
    }

    @Query("DELETE FROM followed_actress_groups WHERE groupId = :groupId")
    suspend fun delete(groupId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<FollowedActressGroupItemEntity>)

    @Query(
        "DELETE FROM followed_actress_group_items " +
            "WHERE groupId = :groupId AND actressPath IN (:actressPaths)"
    )
    suspend fun removeItemsChunk(groupId: Long, actressPaths: Collection<String>)

    @Transaction
    suspend fun removeItems(groupId: Long, actressPaths: Collection<String>) {
        actressPaths.chunked(SQLITE_IN_CHUNK_SIZE).forEach { removeItemsChunk(groupId, it) }
    }

    @Query("DELETE FROM followed_actress_group_items WHERE actressPath = :actressPath")
    suspend fun deleteItemsForActress(actressPath: String)

    @Query("DELETE FROM followed_actress_group_items")
    suspend fun clearItems()

    @Query("DELETE FROM followed_actress_groups")
    suspend fun clearGroups()
}

@Dao
interface FollowedActressFeedDao {

    @Query("SELECT * FROM followed_actress_feeds")
    fun observeAll(): Flow<List<FollowedActressFeedEntity>>

    @Query("SELECT * FROM followed_actress_feeds WHERE actressPath = :actressPath")
    suspend fun getByActress(actressPath: String): List<FollowedActressFeedEntity>

    @Query("SELECT * FROM followed_actress_feeds WHERE actressPath = :actressPath AND siteId = :siteId LIMIT 1")
    suspend fun getByActressAndSite(actressPath: String, siteId: String): FollowedActressFeedEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FollowedActressFeedEntity)

    @Query("DELETE FROM followed_actress_feeds WHERE actressPath = :actressPath")
    suspend fun deleteByActress(actressPath: String)

    @Query("DELETE FROM followed_actress_feeds")
    suspend fun clear()
}

@Dao
interface CoverMappingDao {

    @Query("SELECT * FROM cover_mappings WHERE normalizedCode = :normalizedCode LIMIT 1")
    suspend fun get(normalizedCode: String): CoverMappingEntity?

    @Query("SELECT * FROM cover_mappings WHERE normalizedCode IN (:codes)")
    suspend fun getBatch(codes: List<String>): List<CoverMappingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CoverMappingEntity)

    @Query("DELETE FROM cover_mappings WHERE expiresAt > 0 AND expiresAt < :nowMs")
    suspend fun deleteExpired(nowMs: Long)

    @Query("DELETE FROM cover_mappings WHERE normalizedCode = :normalizedCode")
    suspend fun delete(normalizedCode: String)

    @Query("DELETE FROM cover_mappings")
    suspend fun clear()
}

@Dao
interface PeerVideoHintDao {

    @Query("SELECT * FROM peer_video_hints WHERE normalizedCode = :normalizedCode AND peerSiteId = :peerSiteId LIMIT 1")
    suspend fun get(normalizedCode: String, peerSiteId: String): PeerVideoHintEntity?

    @Query("SELECT * FROM peer_video_hints WHERE peerSiteId = :peerSiteId AND peerVideoId = :peerVideoId LIMIT 1")
    suspend fun getByPeerVideoId(peerSiteId: String, peerVideoId: String): PeerVideoHintEntity?

    @Query("SELECT * FROM peer_video_hints WHERE normalizedCode IN (:codes) AND peerSiteId = :peerSiteId")
    suspend fun getBatch(codes: List<String>, peerSiteId: String): List<PeerVideoHintEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PeerVideoHintEntity)

    // 与 PeerVideoHint.isExpired(expiresAt <= nowMs) 统一：到达 expiresAt 边界即视为过期
    @Query("DELETE FROM peer_video_hints WHERE expiresAt <= :nowMs")
    suspend fun deleteExpired(nowMs: Long)

    @Query("DELETE FROM peer_video_hints")
    suspend fun clear()
}

@Dao
interface ActressAvatarNegativeDao {

    @Query("SELECT * FROM actress_avatar_negatives WHERE path = :path LIMIT 1")
    suspend fun get(path: String): ActressAvatarNegativeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ActressAvatarNegativeEntity)

    @Query("DELETE FROM actress_avatar_negatives WHERE path = :path")
    suspend fun delete(path: String)

    // 与内存负缓存 expiresAt > now 口径统一：到达 expiresAt 边界即视为过期
    @Query("DELETE FROM actress_avatar_negatives WHERE expiresAt <= :nowMs")
    suspend fun deleteExpired(nowMs: Long)

    @Query("DELETE FROM actress_avatar_negatives")
    suspend fun clear()
}

@Dao
interface ManualCoverDao {

    @Query("SELECT * FROM manual_covers WHERE normalizedCode = :normalizedCode LIMIT 1")
    suspend fun get(normalizedCode: String): ManualCoverEntity?

    @Query("SELECT * FROM manual_covers WHERE normalizedCode IN (:codes)")
    suspend fun getBatch(codes: List<String>): List<ManualCoverEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ManualCoverEntity)

    @Query("DELETE FROM manual_covers WHERE normalizedCode = :normalizedCode")
    suspend fun delete(normalizedCode: String)

    @Query("DELETE FROM manual_covers")
    suspend fun clear()
}

@Dao
interface ActressMappingDao {

    @Query("SELECT * FROM actress_mappings WHERE matchKey = :matchKey LIMIT 1")
    suspend fun getByMatchKey(matchKey: String): ActressMappingEntity?

    @Query(
        "SELECT * FROM actress_mappings " +
            "WHERE normalizedJapaneseName = :normalizedJapaneseName AND normalizedJapaneseName != '' " +
            "ORDER BY isManualBinding DESC, isNegativeHit ASC, updatedAt DESC LIMIT 1"
    )
    suspend fun get(normalizedJapaneseName: String): ActressMappingEntity?

    @Query(
        "SELECT * FROM actress_mappings " +
            "WHERE normalizedEnglishKey = :normalizedEnglishKey AND normalizedEnglishKey != '' " +
            "ORDER BY isManualBinding DESC, isNegativeHit ASC, updatedAt DESC LIMIT 1"
    )
    suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity?

    @Query(
        "SELECT * FROM actress_mappings " +
            "WHERE site123avPath = :path OR siteLtxPath = :path " +
            "ORDER BY isManualBinding DESC, isNegativeHit ASC, updatedAt DESC LIMIT 1"
    )
    suspend fun findBySitePath(path: String): ActressMappingEntity?

    @Query("SELECT * FROM actress_mappings WHERE site123avPath = :path OR siteLtxPath = :path")
    suspend fun findAllBySitePath(path: String): List<ActressMappingEntity>

    @Query("SELECT * FROM actress_mappings")
    fun observeAll(): Flow<List<ActressMappingEntity>>

    @Query("SELECT * FROM actress_mappings")
    suspend fun getAll(): List<ActressMappingEntity>

    @Query("SELECT * FROM actress_mappings WHERE isManualBinding = 1")
    suspend fun getManualBindings(): List<ActressMappingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ActressMappingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ActressMappingEntity>)

    @Query("DELETE FROM actress_mappings WHERE matchKey = :matchKey")
    suspend fun deleteByMatchKey(matchKey: String)

    @Query("DELETE FROM actress_mappings")
    suspend fun clear()
}

@Dao
interface ActressOverrideDao {

    @Query("SELECT * FROM actress_overrides")
    fun observeAll(): Flow<List<ActressOverrideEntity>>

    @Query("SELECT * FROM actress_overrides")
    suspend fun getAll(): List<ActressOverrideEntity>

    @Query("SELECT * FROM actress_overrides WHERE overrideKey = :overrideKey LIMIT 1")
    suspend fun getByKey(overrideKey: String): ActressOverrideEntity?

    @Query("SELECT * FROM actress_overrides WHERE site123avPath = :path OR siteLtxPath = :path LIMIT 1")
    suspend fun findBySitePath(path: String): ActressOverrideEntity?

    @Query("SELECT * FROM actress_overrides WHERE site123avPath = :path OR siteLtxPath = :path")
    suspend fun findAllBySitePath(path: String): List<ActressOverrideEntity>

    @Query(
        "SELECT * FROM actress_overrides " +
            "WHERE normalizedJapaneseName = :normalizedJapaneseName AND normalizedJapaneseName != '' LIMIT 1"
    )
    suspend fun findByJapaneseName(normalizedJapaneseName: String): ActressOverrideEntity?

    @Query(
        "SELECT * FROM actress_overrides " +
            "WHERE normalizedEnglishKey = :normalizedEnglishKey AND normalizedEnglishKey != '' LIMIT 1"
    )
    suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressOverrideEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ActressOverrideEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ActressOverrideEntity>)

    @Query("UPDATE actress_overrides SET customAvatarUrl = '', updatedAt = :updatedAt WHERE overrideKey = :overrideKey")
    suspend fun clearCustomAvatar(overrideKey: String, updatedAt: Long)

    @Query(
        "UPDATE actress_overrides SET " +
            "tpdbPerformerId = '', tpdbName = '', tpdbJapaneseName = '', tpdbAvatarUrl = '', " +
            "forceUseTpdbAvatar = 0, tpdbAge = '', tpdbBirthday = '', tpdbHeight = '', tpdbMeasurements = '', " +
            "tpdbCup = '', tpdbDebut = '', tpdbCareerEndYear = '', tpdbRating = '', " +
            "tpdbBirthplace = '', tpdbBirthplaceCode = '', tpdbNationality = '', " +
            "tpdbAstrology = '', tpdbHairColour = '', tpdbEyeColour = '', tpdbWeight = '', " +
            "tpdbTattoos = '', tpdbPiercings = '', tpdbGender = '', tpdbAliasesJson = '', tpdbBio = '', updatedAt = :updatedAt " +
            "WHERE overrideKey = :overrideKey"
    )
    suspend fun clearTpdbFields(overrideKey: String, updatedAt: Long)

    @Query("DELETE FROM actress_overrides WHERE overrideKey = :overrideKey")
    suspend fun deleteByKey(overrideKey: String)

    @Query("DELETE FROM actress_overrides")
    suspend fun clear()
}

@Dao
interface TpdbNegativeCacheDao {

    @Query("SELECT * FROM tpdb_negative_cache WHERE lookupKey = :lookupKey LIMIT 1")
    suspend fun get(lookupKey: String): TpdbNegativeCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TpdbNegativeCacheEntity)

    @Query("DELETE FROM tpdb_negative_cache WHERE lookupKey = :lookupKey")
    suspend fun delete(lookupKey: String)

    @Query("DELETE FROM tpdb_negative_cache WHERE expiresAtMs <= :nowMs")
    suspend fun deleteExpired(nowMs: Long)

    @Query("DELETE FROM tpdb_negative_cache")
    suspend fun clear()
}
