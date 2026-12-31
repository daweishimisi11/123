package com.av123.video.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.av123.video.data.model.DEFAULT_SITE_ID
import kotlinx.serialization.Serializable

/**
 * 观看历史（按 watchedAt 倒序），v4 起以 (siteId, videoId) 复合主键隔离双站数据。
 * 完整 Video 以 JSON 落盘（videoJson），列表卡片/详情恢复时可拿到全部字段；
 * position/duration/episode 为结构化列，续播查询无需反序列化。
 */
@Serializable
@Entity(
    tableName = "watch_history",
    primaryKeys = ["siteId", "videoId"]
)
data class HistoryEntity(
    val siteId: String = DEFAULT_SITE_ID,
    val videoId: String,
    val videoJson: String,
    val positionMs: Long,
    val durationMs: Long,
    val watchedAt: Long,
    val episodeIndex: Int
)

/** 收藏记录（按 favoritedAt 倒序），v4 起以 (siteId, videoId) 复合主键隔离双站数据 */
@Serializable
@Entity(
    tableName = "favorites",
    primaryKeys = ["siteId", "videoId"]
)
data class FavoriteEntity(
    val siteId: String = DEFAULT_SITE_ID,
    val videoId: String,
    val videoJson: String,
    val favoritedAt: Long
)

/** 搜索历史关键词（按 searchedAt 倒序，同词去重置顶） */
@Serializable
@Entity(tableName = "search_keywords")
data class SearchKeywordEntity(
    @PrimaryKey val keyword: String,
    val searchedAt: Long
)

/**
 * 收藏夹（文件夹）：名称唯一。一个收藏视频可属于 0..n 个收藏夹，
 * 不属于任何收藏夹的收藏即“未分组”。
 */
@Serializable
@Entity(
    tableName = "favorite_groups",
    indices = [Index(value = ["name"], unique = true)]
)
data class FavoriteGroupEntity(
    @PrimaryKey(autoGenerate = true) val groupId: Long = 0,
    val name: String,
    val createdAt: Long,
    /** 手动排序位次，越小越靠前；新建收藏夹追加到末尾 */
    val sortOrder: Int = 0
)

/**
 * 收藏夹-收藏视频多对多成员关系，v4 起携带 siteId 对齐 favorites 复合主键。
 * 删除收藏夹或取消视频收藏时通过外键级联清理成员关系。
 */
@Serializable
@Entity(
    tableName = "favorite_group_items",
    primaryKeys = ["groupId", "siteId", "videoId"],
    foreignKeys = [
        ForeignKey(
            entity = FavoriteGroupEntity::class,
            parentColumns = ["groupId"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = FavoriteEntity::class,
            parentColumns = ["siteId", "videoId"],
            childColumns = ["siteId", "videoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("groupId"), Index("siteId", "videoId")]
)
data class FavoriteGroupItemEntity(
    val groupId: Long,
    val siteId: String = DEFAULT_SITE_ID,
    val videoId: String,
    val addedAt: Long
)

/**
 * 本地关注的女演员（不依赖站点账号）：
 * path 为首次关注时的个人页相对路径（仅作不可变行主键，不再等同于唯一存活路径）；
 * v4 起扩展 [primarySiteId]、[japaneseName]、[sitePathsJson]，支持双站统一关注状态与跨站切换；
 * v13 起新增同站多路径聚合字段：
 * - [sitePathsJson]：`Map<String, String>`，各站点当前首选存活主路径（`siteId -> path`）；
 * - [siteAliasPathsJson]：`Map<String, List<String>>`，各站点全部已知存活路径有序列表（`siteId -> paths`）；
 * - [retiredPathsJson]：`List<String>`，已由 404/410 清理或 301/302 重定向退役的路径墓碑集合；
 * - v14 起新增 [lastUpdatedAt]：最近一次刷新检测到新作品的时间戳（毫秒），用于永久按最近更新/关注活动排序。
 */
@Serializable
@Entity(tableName = "followed_actresses")
data class FollowedActressEntity(
    @PrimaryKey val path: String,
    val name: String,
    val avatarUrl: String,
    val meta: String,
    val followedAt: Long,
    val primarySiteId: String = DEFAULT_SITE_ID,
    val japaneseName: String = "",
    val sitePathsJson: String = "{}",
    val hasUnreadUpdate: Boolean = false,
    @ColumnInfo(defaultValue = "'{}'")
    val siteAliasPathsJson: String = "{}",
    @ColumnInfo(defaultValue = "'[]'")
    val retiredPathsJson: String = "[]",
    @ColumnInfo(defaultValue = "0")
    val lastUpdatedAt: Long = 0L
)

/**
 * 关注创作者分组：名称唯一。一个已关注创作者可属于 0..n 个分组，
 * 不属于任何分组的关注即「未分组」。
 */
@Serializable
@Entity(
    tableName = "followed_actress_groups",
    indices = [Index(value = ["name"], unique = true)]
)
data class FollowedActressGroupEntity(
    @PrimaryKey(autoGenerate = true) val groupId: Long = 0,
    val name: String,
    val createdAt: Long,
    /** 手动排序位次，越小越靠前；新建分组追加到末尾 */
    val sortOrder: Int = 0
)

/**
 * 关注分组-已关注创作者多对多成员关系。
 * 删除分组或取消关注时通过外键级联清理成员关系。
 */
@Serializable
@Entity(
    tableName = "followed_actress_group_items",
    primaryKeys = ["groupId", "actressPath"],
    foreignKeys = [
        ForeignKey(
            entity = FollowedActressGroupEntity::class,
            parentColumns = ["groupId"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = FollowedActressEntity::class,
            parentColumns = ["path"],
            childColumns = ["actressPath"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("groupId"), Index("actressPath")]
)
data class FollowedActressGroupItemEntity(
    val groupId: Long,
    val actressPath: String,
    val addedAt: Long
)

/**
 * 关注创作者最近作品缓存：按 (actressPath, siteId) 持久化最近一次拉取的影片列表，
 * 进入「我的关注」直接复用缓存，不再每次打开都重拉全量创作者页。
 */
@Serializable
@Entity(
    tableName = "followed_actress_feeds",
    primaryKeys = ["actressPath", "siteId"],
    foreignKeys = [
        ForeignKey(
            entity = FollowedActressEntity::class,
            parentColumns = ["path"],
            childColumns = ["actressPath"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("actressPath")]
)
data class FollowedActressFeedEntity(
    val actressPath: String,
    val siteId: String,
    val videosJson: String,
    val updatedAt: Long
)

/**
 * 每日观看时长聚合（设备时区，day 主键格式 yyyy-MM-dd）：
 * 播放墙钟秒数增量累计（暂停/缓冲/seek 不计时），供观看统计页使用。
 */
@Serializable
@Entity(tableName = "watch_daily")
data class WatchDailyEntity(
    @PrimaryKey val day: String,
    val playMs: Long,
    val updatedAt: Long
)

/**
 * 首页/列表页磁盘缓存：
 * - cacheKey 规则：{siteId}:feed=首页；{siteId}:cat:<分类名>=分类页；{siteId}:ch:<路径>=分栏栏目页；{siteId}:det:<videoId>=详情页
 * - payloadJson 为 CachedHomeFeed / CachedListPage / CachedDetail 的 JSON
 * - 只缓存第 1 页（无筛选参数），命中后先展示再后台刷新
 */
@Entity(tableName = "page_cache")
data class PageCacheEntity(
    @PrimaryKey val cacheKey: String,
    val payloadJson: String,
    val cachedAt: Long
)

/**
 * 跨站 `123av` 封面复用映射缓存（v4 新增）：
 * - [normalizedCode] 归一化番号键（如 "SNOS-461"）
 * - [canonicalSlug] 规范化请求 slug（如 "snos-461"）
 * - [coverUrl123av] 解析到的 123av 高清封面地址（负缓存时为空串）
 * - [isNegativeHit] true 表示已探测未命中（写入 12h 负缓存，避免重复穿透请求）
 */
@Entity(tableName = "cover_mappings")
data class CoverMappingEntity(
    @PrimaryKey val normalizedCode: String,
    val canonicalSlug: String,
    val coverUrl123av: String,
    val isNegativeHit: Boolean,
    val expiresAt: Long,
    val updatedAt: Long
)

/**
 * 跨站对端详情轻量提示缓存（v16 新增）：
 * - 主键 (normalizedCode, peerSiteId)，同一编号同一对端站点仅保留一条；
 * - [status] 为 `"hit"` / `"miss"`；`hit` 且 [hasDetailFields] = true 表示已解析对端主页面，
 *   synopsis / 发布日期 / alternateVersionsJson 为权威结果；`hasDetailFields` = false 表示仅搜索卡片命中；
 * - [sourceSiteId] 仅在跨站探测且来源站点 != peerSiteId 时写入（如 LTX），供反向生成版本链接；
 * - 纯可重建缓存，不纳入备份，随 `CacheKind.PAGE` 清理。
 */
@Entity(
    tableName = "peer_video_hints",
    primaryKeys = ["normalizedCode", "peerSiteId"],
    indices = [Index(value = ["peerSiteId", "peerVideoId"])]
)
data class PeerVideoHintEntity(
    val normalizedCode: String,
    val peerSiteId: String,
    val status: String,
    val hasDetailFields: Boolean = true,
    val peerVideoId: String = "",
    val peerDetailPath: String = "",
    val peerCode: String = "",
    val synopsis: String = "",
    val releaseDateLabel: String = "",
    val releaseDateValue: String = "",
    val alternateVersionsJson: String = "",
    val sourceSiteId: String = "",
    val sourceVideoId: String = "",
    val sourceDetailPath: String = "",
    val expiresAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * TPDB 自动补全负缓存（v19 新增）：
 * - 主键 [lookupKey] 带前缀区分场景（如 `"western:<key>"`、`"jav:<site>:<path>"`、`"jav_bday:<id>"`）；
 * - [expiresAtMs] 之前视为冷却期内不重复联网查询；
 * - 纯可重建缓存，不污染 `actress_overrides` 业务覆盖行，不纳入备份。
 */
@Entity(tableName = "tpdb_negative_cache")
data class TpdbNegativeCacheEntity(
    @PrimaryKey val lookupKey: String,
    val expiresAtMs: Long,
    val updatedAt: Long
)

/**
 * 创作者头像负缓存（v16 新增）：
 * - 主键为 123 创作者页路径；[expiresAt] 之前视为已知无可用头像，重启后仍生效；
 * - 纯可重建缓存，不纳入备份，随页面缓存（`CacheKind.PAGE`）清理同步清空。
 */
@Entity(tableName = "actress_avatar_negatives")
data class ActressAvatarNegativeEntity(
    @PrimaryKey val path: String,
    val expiresAt: Long,
    val updatedAt: Long
)

/**
 * 用户手动固定的封面记录（v15 新增）：
 * - 独立于可丢弃的 `cover_mappings` 缓存，永久有效，不会被 123 缓存覆盖或随缓存清理丢失；
 * - [source] 为 "hornyjav" | "hornyjav_auto" | "ltx_fallback"。
 */
@Entity(tableName = "manual_covers")
data class ManualCoverEntity(
    @PrimaryKey val normalizedCode: String,
    val coverUrl: String,
    val source: String = "hornyjav",
    val updatedAt: Long = 0L
)

/**
 * 跨站女优映射缓存（v6 起以通用 [matchKey] 为主键，拆出 [normalizedJapaneseName] 与 [normalizedEnglishKey]）：
 * - [matchKey] 如 `"ja:三上悠亜"` 或 `"en:aika"`
 * - [normalizedJapaneseName] 仅存有效日文归一化键（无日文名时为空串）
 * - [japaneseDisplayName] 保留括号与分隔符的显示用日文名（仅用于界面展示，不参与匹配）
 * - [normalizedEnglishKey] 英文/罗马音归一化键（如 `"nanatsumori riri"`）
 * - [site123avPath] `123av` 站点路径（如 `"/cn/actresses/hibiki-ohtsuki"`）
 * - [siteLtxPath] `ltxjav` 站点路径（如 `"/idol/hibiki-otsuki"`）
 */
@Serializable
@Entity(
    tableName = "actress_mappings",
    indices = [
        Index(value = ["normalizedJapaneseName"]),
        Index(value = ["normalizedEnglishKey"]),
        Index(value = ["site123avPath"]),
        Index(value = ["siteLtxPath"])
    ]
)
data class ActressMappingEntity(
    @PrimaryKey val matchKey: String,
    val normalizedJapaneseName: String = "",
    val japaneseDisplayName: String = "",
    val normalizedEnglishKey: String = "",
    val site123avPath: String,
    val siteLtxPath: String,
    val displayName: String,
    val avatarUrl: String,
    val isNegativeHit: Boolean,
    val expiresAt: Long,
    val updatedAt: Long,
    val isManualBinding: Boolean = false
)

/**
 * 创作者本地覆盖与 TPDB 资料补全记录（v7 新增，支持 123av / LTX 双站共用）：
 * - [overrideKey] 稳定主键（优先使用路径/日文/英文键生成）
 * - [customAvatarUrl] 用户手动粘贴的自定义头像链接（最高优先级）
 * - [tpdb*] 用户手动匹配应用的 TPDB 补全资料（空字段不覆盖原站已有内容）
 */
@Serializable
@Entity(
    tableName = "actress_overrides",
    indices = [
        Index(value = ["site123avPath"]),
        Index(value = ["siteLtxPath"]),
        Index(value = ["normalizedJapaneseName"]),
        Index(value = ["normalizedEnglishKey"])
    ]
)
data class ActressOverrideEntity(
    @PrimaryKey val overrideKey: String,
    val site123avPath: String = "",
    val siteLtxPath: String = "",
    val normalizedJapaneseName: String = "",
    val normalizedEnglishKey: String = "",
    val customAvatarUrl: String = "",
    val customJapaneseName: String = "",
    val tpdbPerformerId: String = "",
    val tpdbName: String = "",
    val tpdbJapaneseName: String = "",
    val tpdbAvatarUrl: String = "",
    val forceUseTpdbAvatar: Boolean = false,
    val tpdbAge: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbBirthday: String = "",
    val tpdbHeight: String = "",
    val tpdbMeasurements: String = "",
    val tpdbCup: String = "",
    val tpdbDebut: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbCareerEndYear: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbRating: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbBirthplace: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbBirthplaceCode: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbNationality: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbAstrology: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbHairColour: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbEyeColour: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbWeight: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbTattoos: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbPiercings: String = "",
    @ColumnInfo(defaultValue = "''")
    val tpdbGender: String = "",
    val tpdbAliasesJson: String = "",
    val tpdbBio: String = "",
    val updatedAt: Long
)
