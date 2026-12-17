package com.av123.video.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.db.SearchKeywordEntity
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.db.WatchDailyEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.extractJapaneseActressKeys
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val BACKUP_SCHEMA_VERSION = 1
internal const val MAX_BACKUP_CHARS = 20 * 1024 * 1024
internal const val MAX_BACKUP_ITEMS = 50_000

@Serializable
internal data class BackupData(
    val schemaVersion: Int = BACKUP_SCHEMA_VERSION,
    val exportedAt: Long = 0L,
    val history: List<HistoryEntity> = emptyList(),
    val favorites: List<FavoriteEntity> = emptyList(),
    val favoriteGroups: List<FavoriteGroupEntity> = emptyList(),
    val favoriteGroupItems: List<FavoriteGroupItemEntity> = emptyList(),
    val followedActresses: List<FollowedActressEntity> = emptyList(),
    val followedActressGroups: List<FollowedActressGroupEntity> = emptyList(),
    val followedActressGroupItems: List<FollowedActressGroupItemEntity> = emptyList(),
    val searchKeywords: List<SearchKeywordEntity> = emptyList(),
    val watchDaily: List<WatchDailyEntity> = emptyList(),
    val actressOverrides: List<ActressOverrideEntity> = emptyList(),
    val manualActressMappings: List<ActressMappingEntity> = emptyList(),
    /** 仅导出备份时按需生成的本地裁剪头像 Base64（key = overrideKey），日常不落盘 */
    val localAvatarData: Map<String, String> = emptyMap()
)

data class BackupCounts(
    val history: Int,
    val favorites: Int,
    val favoriteGroups: Int,
    val favoriteGroupItems: Int,
    val followedActresses: Int,
    val searchKeywords: Int,
    val watchDays: Int,
    val followedActressGroups: Int = 0,
    val followedActressGroupItems: Int = 0,
    val actressOverrides: Int = 0,
    val manualActressMappings: Int = 0
)

sealed interface BackupImportResult {
    data class Success(val counts: BackupCounts) : BackupImportResult
    data class Failure(val message: String) : BackupImportResult
}

private val BackupJson = Json {
    prettyPrint = true
    ignoreUnknownKeys = true
    encodeDefaults = false
    explicitNulls = false
}

internal fun encodeBackup(data: BackupData): String =
    BackupJson.encodeToString(BackupData.serializer(), data)

internal fun decodeBackup(raw: String): BackupData =
    BackupJson.decodeFromString(BackupData.serializer(), raw)

internal fun sanitizeImportedHttpAvatarUrl(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.isNotEmpty() && isValidCustomAvatarUrl(trimmed)) trimmed else ""
}

internal fun sanitizeImportedOverrideCustomAvatarUrl(raw: String): String =
    sanitizeImportedHttpAvatarUrl(raw)

internal fun restoreImportedOverrideAvatarUrl(
    overrideKey: String,
    importedCustomAvatarUrl: String,
    localAvatarBase64: String?,
    decodeLocalAvatar: ((keyHint: String, base64: String) -> String?)?
): String {
    if (!localAvatarBase64.isNullOrBlank() && decodeLocalAvatar != null) {
        val restored = runCatching { decodeLocalAvatar(overrideKey, localAvatarBase64) }.getOrNull()
        if (!restored.isNullOrBlank()) return restored
    }
    return sanitizeImportedOverrideCustomAvatarUrl(importedCustomAvatarUrl)
}

internal fun restoreImportedActressOverride(
    entity: ActressOverrideEntity,
    localAvatarBase64: String?,
    decodeLocalAvatar: ((keyHint: String, base64: String) -> String?)?
): ActressOverrideEntity? {
    val restoredCustom = restoreImportedOverrideAvatarUrl(
        overrideKey = entity.overrideKey,
        importedCustomAvatarUrl = entity.customAvatarUrl,
        localAvatarBase64 = localAvatarBase64,
        decodeLocalAvatar = decodeLocalAvatar
    )
    val sanitizedTpdbAvatar = sanitizeImportedHttpAvatarUrl(entity.tpdbAvatarUrl)
    val nextEntity = entity.copy(
        customAvatarUrl = restoredCustom,
        tpdbAvatarUrl = sanitizedTpdbAvatar
    )
    return if (nextEntity.isEmptyOverride()) null else nextEntity
}

internal fun sanitizeImportedManualMapping(entity: ActressMappingEntity): ActressMappingEntity =
    entity.copy(
        avatarUrl = sanitizeImportedHttpAvatarUrl(entity.avatarUrl),
        isManualBinding = true,
        isNegativeHit = false,
        expiresAt = Long.MAX_VALUE
    )

internal fun normalizeImportedFollowedActresses(
    actresses: List<FollowedActressEntity>,
    restoredCustomByPath: Map<String, String> = emptyMap()
): List<FollowedActressEntity> = actresses.map { entity ->
    val site = entity.primarySiteId.ifBlank { DEFAULT_SITE_ID }
    val paths = encodeSitePaths(
        normalizeSitePathsMap(decodeSitePaths(entity.sitePathsJson.ifBlank { "{}" }))
    )
    val model = entity.copy(primarySiteId = site, sitePathsJson = paths).toModel()
    val aliasJson = encodeSiteAliasPaths(
        normalizeSiteAliasMap(model.siteAliasPaths, model.sitePaths, model.retiredPaths)
    )
    val retiredJson = encodeRetiredPaths(model.retiredPaths)
    val restoredAvatar = restoredCustomByPath[entity.path]
        ?: model.allLivePaths().firstNotNullOfOrNull { restoredCustomByPath[it] }
    val avatarUrl = if (!restoredAvatar.isNullOrBlank()) {
        restoredAvatar
    } else {
        sanitizeImportedHttpAvatarUrl(entity.avatarUrl)
    }
    if (entity.primarySiteId == site &&
        entity.sitePathsJson == paths &&
        entity.siteAliasPathsJson == aliasJson &&
        entity.retiredPathsJson == retiredJson &&
        entity.avatarUrl == avatarUrl
    ) {
        entity
    } else {
        entity.copy(
            primarySiteId = site,
            sitePathsJson = paths,
            siteAliasPathsJson = aliasJson,
            retiredPathsJson = retiredJson,
            avatarUrl = avatarUrl
        )
    }
}

/**
 * 用户数据导出/导入：兼容导入无 `siteId` 的旧版备份（自动补全为 `"123av"`），
 * 同时保留大小与条目安全上限校验及事务隔离。
 */
class BackupRepository(
    private val database: VideoHubDatabase,
    private val appContext: Context? = null
) {

    suspend fun exportJson(): String = database.withTransaction {
        val rawOverrides = database.actressOverrideDao().getAll()
        val localAvatarData = linkedMapOf<String, String>()
        val exportOverrides = rawOverrides.map { entity ->
            if (ActressAvatarStore.isLocalFileAvatarUrl(entity.customAvatarUrl)) {
                if (appContext != null) {
                    val base64 = ActressAvatarStore.encodeLocalAvatarBase64(appContext, entity.customAvatarUrl)
                    if (!base64.isNullOrBlank()) {
                        localAvatarData[entity.overrideKey] = base64
                    }
                }
                // 不把本机私有绝对路径写入跨设备备份 JSON，由 localAvatarData 按需恢复
                entity.copy(customAvatarUrl = "")
            } else {
                entity
            }
        }
        val exportFollowed = database.followedActressDao().getAll().map { followed ->
            if (ActressAvatarStore.isLocalFileAvatarUrl(followed.avatarUrl)) {
                followed.copy(avatarUrl = "")
            } else {
                followed
            }
        }
        encodeBackup(
            BackupData(
                exportedAt = System.currentTimeMillis(),
                history = database.historyDao().getAll(),
                favorites = database.favoriteDao().getAll(),
                favoriteGroups = database.favoriteGroupDao().getAll(),
                favoriteGroupItems = database.favoriteGroupDao().getAllItems(),
                followedActresses = exportFollowed,
                followedActressGroups = database.followedActressGroupDao().getAll(),
                followedActressGroupItems = database.followedActressGroupDao().getAllItems(),
                searchKeywords = database.searchKeywordDao().getAll(),
                watchDaily = database.watchDailyDao().all(),
                actressOverrides = exportOverrides,
                manualActressMappings = database.actressMappingDao().getManualBindings(),
                localAvatarData = localAvatarData
            )
        )
    }

    suspend fun importJson(raw: String): BackupImportResult {
        if (raw.isBlank()) return BackupImportResult.Failure("备份内容为空")
        if (raw.length > MAX_BACKUP_CHARS) {
            return BackupImportResult.Failure("备份文件过大（上限 20 MB）")
        }
        val data = runCatching { decodeBackup(raw) }.getOrElse {
            return BackupImportResult.Failure("JSON 解析失败: ${it.message ?: "未知错误"}")
        }
        if (data.schemaVersion > BACKUP_SCHEMA_VERSION) {
            return BackupImportResult.Failure("备份版本过新，请升级 App 后再导入")
        }
        val totalItems = data.history.size +
            data.favorites.size +
            data.favoriteGroups.size +
            data.favoriteGroupItems.size +
            data.followedActresses.size +
            data.followedActressGroups.size +
            data.followedActressGroupItems.size +
            data.searchKeywords.size +
            data.watchDaily.size +
            data.actressOverrides.size +
            data.manualActressMappings.size
        if (totalItems > MAX_BACKUP_ITEMS) {
            return BackupImportResult.Failure("备份条目过多（上限 $MAX_BACKUP_ITEMS）")
        }

        val normalizedFavorites = data.favorites.map { entity ->
            if (entity.siteId.isBlank()) entity.copy(siteId = DEFAULT_SITE_ID) else entity
        }
        val normalizedHistory = data.history.map { entity ->
            if (entity.siteId.isBlank()) entity.copy(siteId = DEFAULT_SITE_ID) else entity
        }
        val normalizedActresses = normalizeImportedFollowedActresses(data.followedActresses)
        val normalizedManualMappings = data.manualActressMappings.map(::sanitizeImportedManualMapping)
        val newlyDecodedLocalFiles = mutableListOf<String>()
        val pendingOldLocalDeletes = mutableListOf<String>()

        return runCatching {
            database.withTransaction {
                val favoriteDao = database.favoriteDao()
                favoriteDao.upsertAll(normalizedFavorites)
                val validFavorites = favoriteDao.getAll().mapTo(HashSet()) {
                    it.siteId.ifBlank { DEFAULT_SITE_ID } to it.videoId
                }

                val groupDao = database.favoriteGroupDao()
                val groupIdMap = mutableMapOf<Long, Long>()
                data.favoriteGroups.forEach { group ->
                    val newId = groupDao.findByName(group.name)?.groupId
                        ?: groupDao.insert(group.copy(groupId = 0)).takeIf { it > 0 }
                        ?: groupDao.findByName(group.name)?.groupId
                    if (newId != null) groupIdMap[group.groupId] = newId
                }
                val items = data.favoriteGroupItems.mapNotNull { item ->
                    val groupId = groupIdMap[item.groupId] ?: return@mapNotNull null
                    val siteId = item.siteId.ifBlank { DEFAULT_SITE_ID }
                    if ((siteId to item.videoId) !in validFavorites) return@mapNotNull null
                    item.copy(groupId = groupId, siteId = siteId)
                }
                groupDao.upsertItems(items)

                database.historyDao().upsertAll(normalizedHistory)
                val followedActressDao = database.followedActressDao()
                followedActressDao.upsertAll(normalizedActresses)
                val validActressPaths = followedActressDao.getAll().mapTo(HashSet()) { it.path }

                val followGroupDao = database.followedActressGroupDao()
                val followGroupIdMap = mutableMapOf<Long, Long>()
                data.followedActressGroups.forEach { group ->
                    val newId = followGroupDao.findByName(group.name)?.groupId
                        ?: followGroupDao.insert(group.copy(groupId = 0)).takeIf { it > 0 }
                        ?: followGroupDao.findByName(group.name)?.groupId
                    if (newId != null) followGroupIdMap[group.groupId] = newId
                }
                val followGroupItems = data.followedActressGroupItems.mapNotNull { item ->
                    val groupId = followGroupIdMap[item.groupId] ?: return@mapNotNull null
                    if (item.actressPath !in validActressPaths) return@mapNotNull null
                    item.copy(groupId = groupId)
                }
                followGroupDao.upsertItems(followGroupItems)

                database.searchKeywordDao().upsertAll(data.searchKeywords)
                database.watchDailyDao().upsertAll(data.watchDaily)

                if (data.actressOverrides.isNotEmpty()) {
                    val overrideDao = database.actressOverrideDao()
                    val restoredOverrides = data.actressOverrides.mapNotNull { entity ->
                        val base64 = data.localAvatarData[entity.overrideKey]
                        val existingCustom = if (appContext != null) {
                            overrideDao.getByKey(entity.overrideKey)?.customAvatarUrl.orEmpty()
                        } else {
                            ""
                        }
                        val localAvatarDecoder: ((String, String) -> String?)? =
                            if (appContext != null && !base64.isNullOrBlank()) {
                                { keyHint, payload ->
                                    ActressAvatarStore.decodeBackupAvatarToLocalFile(
                                        context = appContext,
                                        keyHint = keyHint,
                                        base64 = payload
                                    )?.also { decodedPath ->
                                        if (decodedPath.isNotBlank()) {
                                            newlyDecodedLocalFiles += decodedPath
                                        }
                                    }
                                }
                            } else {
                                null
                            }
                        val nextEntity = restoreImportedActressOverride(
                            entity = entity,
                            localAvatarBase64 = base64,
                            decodeLocalAvatar = localAvatarDecoder
                        )
                        if (nextEntity != null &&
                            appContext != null &&
                            existingCustom.isNotBlank() &&
                            existingCustom != nextEntity.customAvatarUrl
                        ) {
                            pendingOldLocalDeletes += existingCustom
                        }
                        nextEntity
                    }
                    if (restoredOverrides.isNotEmpty()) {
                        overrideDao.upsertAll(restoredOverrides)
                        // 若已关注列表中有对应创作者，回填还原后的本地裁剪头像路径
                        val restoredCustomByPath = buildMap<String, String> {
                            restoredOverrides.forEach { ov ->
                                if (ov.customAvatarUrl.isNotBlank()) {
                                    if (ov.site123avPath.isNotBlank()) put(ov.site123avPath, ov.customAvatarUrl)
                                    if (ov.siteLtxPath.isNotBlank()) put(ov.siteLtxPath, ov.customAvatarUrl)
                                }
                            }
                        }
                        val restoredCustomByJa = buildMap<String, String> {
                            restoredOverrides.forEach { ov ->
                                if (ov.customAvatarUrl.isNotBlank() && ov.normalizedJapaneseName.isNotBlank()) {
                                    put(ov.normalizedJapaneseName, ov.customAvatarUrl)
                                }
                            }
                        }
                        if (restoredCustomByPath.isNotEmpty() || restoredCustomByJa.isNotEmpty()) {
                            followedActressDao.getAll().forEach { followed ->
                                val model = followed.toModel()
                                val matchedAvatar = restoredCustomByPath[followed.path]
                                    ?: model.allLivePaths().firstNotNullOfOrNull { restoredCustomByPath[it] }
                                    ?: extractJapaneseActressKeys(followed.japaneseName)
                                        .firstNotNullOfOrNull { restoredCustomByJa[it] }
                                if (!matchedAvatar.isNullOrBlank() && matchedAvatar != followed.avatarUrl) {
                                    followedActressDao.upsert(followed.copy(avatarUrl = matchedAvatar))
                                }
                            }
                        }
                    }
                }
                if (normalizedManualMappings.isNotEmpty()) {
                    val mappingDao = database.actressMappingDao()
                    normalizedManualMappings.forEach { manual ->
                        if (manual.site123avPath.isNotBlank()) {
                            mappingDao.findAllBySitePath(manual.site123avPath)
                                .filter { it.matchKey != manual.matchKey }
                                .forEach { mappingDao.deleteByMatchKey(it.matchKey) }
                        }
                        if (manual.siteLtxPath.isNotBlank()) {
                            mappingDao.findAllBySitePath(manual.siteLtxPath)
                                .filter { it.matchKey != manual.matchKey }
                                .forEach { mappingDao.deleteByMatchKey(it.matchKey) }
                        }
                    }
                    mappingDao.upsertAll(normalizedManualMappings)
                }

                BackupCounts(
                    history = normalizedHistory.size,
                    favorites = normalizedFavorites.size,
                    favoriteGroups = data.favoriteGroups.size,
                    favoriteGroupItems = items.size,
                    followedActresses = normalizedActresses.size,
                    searchKeywords = data.searchKeywords.size,
                    watchDays = data.watchDaily.size,
                    followedActressGroups = data.followedActressGroups.size,
                    followedActressGroupItems = followGroupItems.size,
                    actressOverrides = data.actressOverrides.size,
                    manualActressMappings = normalizedManualMappings.size
                )
            }
        }.fold(
            onSuccess = { counts ->
                if (appContext != null) {
                    pendingOldLocalDeletes.forEach { oldUrl ->
                        ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, oldUrl)
                    }
                }
                BackupImportResult.Success(counts)
            },
            onFailure = { error ->
                if (appContext != null) {
                    newlyDecodedLocalFiles.forEach { newUrl ->
                        ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, newUrl)
                    }
                }
                BackupImportResult.Failure("导入失败: ${error.message ?: "未知错误"}")
            }
        )
    }
}
