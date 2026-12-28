package com.av123.video.data.repository

import android.content.Context
import android.util.Log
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
import com.av123.video.data.prefs.BackupPrefValue
import com.av123.video.data.prefs.BackupSecrets
import com.av123.video.data.prefs.SettingsStore
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.extractJapaneseActressKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "BackupRepository"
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
    val localAvatarData: Map<String, String> = emptyMap(),
    /** 非密钥应用设置快照（自动采集 DataStore 键值）；null 表示本次备份未包含设置项 */
    val appSettings: Map<String, BackupPrefValue>? = null,
    /** 独立隔离的密钥快照；仅当用户主动勾选导出密钥时写入 */
    val secrets: BackupSecrets? = null
)

/**
 * 导出/导入时可选的数据类别。
 * - `favorites` 联动收藏视频、收藏分组与分组关联；
 * - `followedActresses` 联动关注创作者、关注分组与分组关联；
 * - `localAvatars` 为 `actressOverrides` 的子选项；
 * - `secrets` 导出时默认关闭，避免误将明文 Token 写入备份文件。
 */
data class BackupSelection(
    val history: Boolean = true,
    val favorites: Boolean = true,
    val followedActresses: Boolean = true,
    val searchKeywords: Boolean = true,
    val watchDaily: Boolean = true,
    val actressOverrides: Boolean = true,
    val localAvatars: Boolean = true,
    val manualActressMappings: Boolean = true,
    val appSettings: Boolean = true,
    val secrets: Boolean = false
) {
    val effectiveLocalAvatars: Boolean
        get() = actressOverrides && localAvatars

    fun hasAnySelected(): Boolean =
        history ||
            favorites ||
            followedActresses ||
            searchKeywords ||
            watchDaily ||
            actressOverrides ||
            manualActressMappings ||
            appSettings ||
            secrets

    companion object {
        fun allForImport(counts: BackupCounts): BackupSelection = BackupSelection(
            history = counts.history > 0,
            favorites = counts.favorites > 0 || counts.favoriteGroups > 0 || counts.favoriteGroupItems > 0,
            followedActresses = counts.followedActresses > 0 ||
                counts.followedActressGroups > 0 ||
                counts.followedActressGroupItems > 0,
            searchKeywords = counts.searchKeywords > 0,
            watchDaily = counts.watchDays > 0,
            actressOverrides = counts.actressOverrides > 0,
            localAvatars = counts.actressOverrides > 0 && counts.localAvatars > 0,
            manualActressMappings = counts.manualActressMappings > 0,
            appSettings = counts.includesSettings,
            secrets = counts.includesSecrets
        )

        fun defaultForExport(counts: BackupCounts): BackupSelection = BackupSelection(
            history = counts.history > 0,
            favorites = counts.favorites > 0 || counts.favoriteGroups > 0 || counts.favoriteGroupItems > 0,
            followedActresses = counts.followedActresses > 0 ||
                counts.followedActressGroups > 0 ||
                counts.followedActressGroupItems > 0,
            searchKeywords = counts.searchKeywords > 0,
            watchDaily = counts.watchDays > 0,
            actressOverrides = counts.actressOverrides > 0,
            localAvatars = counts.actressOverrides > 0 && counts.localAvatars > 0,
            manualActressMappings = counts.manualActressMappings > 0,
            appSettings = counts.includesSettings,
            secrets = false
        )
    }
}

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
    val manualActressMappings: Int = 0,
    val localAvatars: Int = 0,
    val includesSettings: Boolean = false,
    val settingsFieldCount: Int = 0,
    val includesSecrets: Boolean = false
)

data class BackupExportResult(
    val json: String,
    val sizeBytes: Long,
    val counts: BackupCounts,
    val selection: BackupSelection = BackupSelection(
        appSettings = counts.includesSettings,
        secrets = counts.includesSecrets
    )
)

data class BackupPreview(
    val fileSizeBytes: Long,
    val exportedAt: Long,
    val schemaVersion: Int,
    val counts: BackupCounts,
    /** 各空间独立计数（新版合并备份用于展示包含空间，旧版单库备份为空） */
    val spaceCounts: Map<String, BackupCounts> = emptyMap(),
    /** 是否为新版双空间合并备份 */
    val isBundle: Boolean = false,
    /** 备份内存在但当前版本未注册、导入时将被跳过的 workspaceId */
    val skippedWorkspaceIds: List<String> = emptyList()
)

sealed interface BackupPreviewResult {
    data class Success(val preview: BackupPreview) : BackupPreviewResult
    data class Failure(val message: String) : BackupPreviewResult
}

sealed interface BackupImportResult {
    data class Success(
        val counts: BackupCounts,
        val fileSizeBytes: Long = 0L,
        val appliedSelection: BackupSelection = BackupSelection(
            appSettings = counts.includesSettings,
            secrets = counts.includesSecrets
        ),
        /** 备份内存在但当前版本未注册、导入时已跳过的 workspaceId */
        val skippedWorkspaceIds: List<String> = emptyList()
    ) : BackupImportResult
    data class Failure(val message: String) : BackupImportResult
}

/** 备份文件大小的可读格式（B / KB / MB / GB） */
fun formatBackupSize(bytes: Long): String = formatCacheSize(bytes.coerceAtLeast(0L))

internal val BackupJson = Json {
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
        val restored = runCatchingCancellable { decodeLocalAvatar(overrideKey, localAvatarBase64) }.getOrNull()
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

/**
 * 导入失败清理本地新解码头像：仅当 Room 事务未提交（已回滚）时才删除新解出的文件。
 * 一旦 Room 事务已提交，数据库已引用这些文件，绝不能因后续设置/密钥写入失败而删除。
 */
internal fun cleanupUncommittedDecodedAvatars(
    roomCommitted: Boolean,
    newlyDecodedLocalFiles: List<String>,
    deleteLocalAvatar: (String) -> Unit
) {
    if (roomCommitted) return
    newlyDecodedLocalFiles.forEach { url ->
        runCatching { deleteLocalAvatar(url) }
    }
}

/** Room 事务提交成功后清理已被替换的旧本地头像（排除仍被本次新头像引用的路径）。 */
internal fun cleanupReplacedOldAvatars(
    pendingOldLocalDeletes: List<String>,
    newlyDecodedLocalFiles: List<String>,
    deleteLocalAvatar: (String) -> Unit
) {
    val keepUrls = newlyDecodedLocalFiles.toHashSet()
    pendingOldLocalDeletes.distinct().forEach { oldUrl ->
        if (oldUrl !in keepUrls) {
            runCatching { deleteLocalAvatar(oldUrl) }
        }
    }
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
    private val appContext: Context? = null,
    private val settingsStore: SettingsStore? = null,
    /** 独立空间的本地头像目录（如 `avatars/space_guru/`）；null 表示默认空间 `avatars/` */
    private val avatarDir: File? = null
) {

    /**
     * 快速扫描本机可导出数据数量（不做 Base64 编码），供导出选择弹窗实时展示。
     */
    suspend fun inspectLocalBackup(): BackupCounts {
        val counts = database.withTransaction {
            val rawOverrides = database.actressOverrideDao().getAll()
            val localAvatarCount = if (appContext != null) {
                rawOverrides.count { entity ->
                    ActressAvatarStore.isLocalFileAvatarUrl(entity.customAvatarUrl) &&
                        ActressAvatarStore.avatarFileExists(entity.customAvatarUrl)
                }
            } else {
                0
            }
            BackupCounts(
                history = database.historyDao().getAll().size,
                favorites = database.favoriteDao().getAll().size,
                favoriteGroups = database.favoriteGroupDao().getAll().size,
                favoriteGroupItems = database.favoriteGroupDao().getAllItems().size,
                followedActresses = database.followedActressDao().getAll().size,
                searchKeywords = database.searchKeywordDao().getAll().size,
                watchDays = database.watchDailyDao().all().size,
                followedActressGroups = database.followedActressGroupDao().getAll().size,
                followedActressGroupItems = database.followedActressGroupDao().getAllItems().size,
                actressOverrides = rawOverrides.size,
                manualActressMappings = database.actressMappingDao().getManualBindings().size,
                localAvatars = localAvatarCount
            )
        }
        val currentSettings = settingsStore?.readSettings()
        val settingsCount = settingsStore?.countBackupSettings() ?: 0
        return counts.copy(
            includesSettings = settingsStore != null,
            settingsFieldCount = settingsCount,
            includesSecrets = !currentSettings?.tpdbApiToken.isNullOrBlank()
        )
    }

    /**
     * 校验并解析备份 JSON，返回文件大小、导出时间及各类条目数量预览（不写入数据库）。
     */
    fun previewBackupJson(raw: String): BackupPreviewResult {
        val parsed = parseAndValidateBackup(raw)
        return when (parsed) {
            is ParsedBackup.Failure -> BackupPreviewResult.Failure(parsed.message)
            is ParsedBackup.Success -> {
                val data = parsed.data
                val matchedLocalAvatarCount = data.actressOverrides.count { ov ->
                    !data.localAvatarData[ov.overrideKey].isNullOrBlank()
                }
                BackupPreviewResult.Success(
                    BackupPreview(
                        fileSizeBytes = parsed.rawSizeBytes,
                        exportedAt = data.exportedAt,
                        schemaVersion = data.schemaVersion,
                        counts = BackupCounts(
                            history = data.history.size,
                            favorites = data.favorites.size,
                            favoriteGroups = data.favoriteGroups.size,
                            favoriteGroupItems = data.favoriteGroupItems.size,
                            followedActresses = data.followedActresses.size,
                            searchKeywords = data.searchKeywords.size,
                            watchDays = data.watchDaily.size,
                            followedActressGroups = data.followedActressGroups.size,
                            followedActressGroupItems = data.followedActressGroupItems.size,
                            actressOverrides = data.actressOverrides.size,
                            manualActressMappings = data.manualActressMappings.size,
                            localAvatars = matchedLocalAvatarCount,
                            includesSettings = data.appSettings != null,
                            settingsFieldCount = data.appSettings?.size ?: 0,
                            includesSecrets = !data.secrets?.tpdbApiToken.isNullOrBlank()
                        )
                    )
                )
            }
        }
    }

    suspend fun exportJson(): String = exportBackup().json

    suspend fun exportBackup(selection: BackupSelection = BackupSelection()): BackupExportResult {
        val appSettingsBackup = if (selection.appSettings && settingsStore != null) {
            settingsStore.exportPreferencesBackup()
        } else {
            null
        }
        val token = if (selection.secrets && settingsStore != null) {
            settingsStore.readSettings().tpdbApiToken.trim()
        } else {
            ""
        }
        val secretsBackup = if (token.isNotBlank()) BackupSecrets(tpdbApiToken = token) else null

        return database.withTransaction {
            val localAvatarData = linkedMapOf<String, String>()
            val exportOverrides = if (selection.actressOverrides) {
                database.actressOverrideDao().getAll().map { entity ->
                    if (ActressAvatarStore.isLocalFileAvatarUrl(entity.customAvatarUrl)) {
                        if (selection.effectiveLocalAvatars && appContext != null) {
                            val base64 = ActressAvatarStore.encodeLocalAvatarBase64(
                                appContext,
                                entity.customAvatarUrl,
                                avatarDir
                            )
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
            } else {
                emptyList()
            }
            val history = if (selection.history) database.historyDao().getAll() else emptyList()
            val favorites = if (selection.favorites) database.favoriteDao().getAll() else emptyList()
            val favoriteGroups = if (selection.favorites) database.favoriteGroupDao().getAll() else emptyList()
            val favoriteGroupItems = if (selection.favorites) {
                database.favoriteGroupDao().getAllItems()
            } else {
                emptyList()
            }
            val exportFollowed = if (selection.followedActresses) {
                database.followedActressDao().getAll().map { followed ->
                    if (ActressAvatarStore.isLocalFileAvatarUrl(followed.avatarUrl)) {
                        followed.copy(avatarUrl = "")
                    } else {
                        followed
                    }
                }
            } else {
                emptyList()
            }
            val followedActressGroups = if (selection.followedActresses) {
                database.followedActressGroupDao().getAll()
            } else {
                emptyList()
            }
            val followedActressGroupItems = if (selection.followedActresses) {
                database.followedActressGroupDao().getAllItems()
            } else {
                emptyList()
            }
            val searchKeywords = if (selection.searchKeywords) {
                database.searchKeywordDao().getAll()
            } else {
                emptyList()
            }
            val watchDaily = if (selection.watchDaily) database.watchDailyDao().all() else emptyList()
            val manualActressMappings = if (selection.manualActressMappings) {
                database.actressMappingDao().getManualBindings()
            } else {
                emptyList()
            }
            val json = encodeBackup(
                BackupData(
                    exportedAt = System.currentTimeMillis(),
                    history = history,
                    favorites = favorites,
                    favoriteGroups = favoriteGroups,
                    favoriteGroupItems = favoriteGroupItems,
                    followedActresses = exportFollowed,
                    followedActressGroups = followedActressGroups,
                    followedActressGroupItems = followedActressGroupItems,
                    searchKeywords = searchKeywords,
                    watchDaily = watchDaily,
                    actressOverrides = exportOverrides,
                    manualActressMappings = manualActressMappings,
                    localAvatarData = localAvatarData,
                    appSettings = appSettingsBackup,
                    secrets = secretsBackup
                )
            )
            val sizeBytes = json.toByteArray(Charsets.UTF_8).size.toLong()
            val counts = BackupCounts(
                history = history.size,
                favorites = favorites.size,
                favoriteGroups = favoriteGroups.size,
                favoriteGroupItems = favoriteGroupItems.size,
                followedActresses = exportFollowed.size,
                searchKeywords = searchKeywords.size,
                watchDays = watchDaily.size,
                followedActressGroups = followedActressGroups.size,
                followedActressGroupItems = followedActressGroupItems.size,
                actressOverrides = exportOverrides.size,
                manualActressMappings = manualActressMappings.size,
                localAvatars = localAvatarData.size,
                includesSettings = appSettingsBackup != null,
                settingsFieldCount = appSettingsBackup?.size ?: 0,
                includesSecrets = secretsBackup != null
            )
            BackupExportResult(
                json = json,
                sizeBytes = sizeBytes,
                counts = counts,
                selection = selection.copy(
                    appSettings = appSettingsBackup != null,
                    secrets = secretsBackup != null
                )
            )
        }
    }

    private sealed interface ParsedBackup {
        data class Success(val data: BackupData, val rawSizeBytes: Long) : ParsedBackup
        data class Failure(val message: String) : ParsedBackup
    }

    private fun parseAndValidateBackup(raw: String): ParsedBackup {
        if (raw.isBlank()) return ParsedBackup.Failure("备份内容为空")
        if (raw.length > MAX_BACKUP_CHARS) {
            return ParsedBackup.Failure("备份文件过大（上限 20 MB）")
        }
        val rawSizeBytes = raw.toByteArray(Charsets.UTF_8).size.toLong()
        val data = runCatching { decodeBackup(raw) }.getOrElse {
            return ParsedBackup.Failure("JSON 解析失败: ${it.message ?: "未知错误"}")
        }
        if (data.schemaVersion > BACKUP_SCHEMA_VERSION) {
            return ParsedBackup.Failure("备份版本过新，请升级 App 后再导入")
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
            return ParsedBackup.Failure("备份条目过多（上限 $MAX_BACKUP_ITEMS）")
        }
        return ParsedBackup.Success(data, rawSizeBytes)
    }

    suspend fun importJson(raw: String, selection: BackupSelection? = null): BackupImportResult {
        val parsed = parseAndValidateBackup(raw)
        if (parsed is ParsedBackup.Failure) return BackupImportResult.Failure(parsed.message)
        val (data, rawSizeBytes) = parsed as ParsedBackup.Success
        return importDecodedBackup(data, rawSizeBytes, selection)
    }

    /**
     * 接收已解码 [BackupData] 的导入入口：供合并备份协调器直接传入各空间数据，
     * 避免先序列化为 JSON 再重新解析的重复编解码开销；对外 [importJson] 行为不变。
     */
    internal suspend fun importDecodedBackup(
        data: BackupData,
        rawSizeBytes: Long = 0L,
        selection: BackupSelection? = null
    ): BackupImportResult {
        val effectiveSelection = selection ?: BackupSelection(
            history = true,
            favorites = true,
            followedActresses = true,
            searchKeywords = true,
            watchDaily = true,
            actressOverrides = true,
            localAvatars = true,
            manualActressMappings = true,
            appSettings = data.appSettings != null,
            secrets = !data.secrets?.tpdbApiToken.isNullOrBlank()
        )
        if (!effectiveSelection.hasAnySelected()) {
            return BackupImportResult.Failure("未选择任何要导入的内容")
        }

        val normalizedFavorites = if (effectiveSelection.favorites) {
            data.favorites.map { entity ->
                if (entity.siteId.isBlank()) entity.copy(siteId = DEFAULT_SITE_ID) else entity
            }
        } else {
            emptyList()
        }
        val normalizedHistory = if (effectiveSelection.history) {
            data.history.map { entity ->
                if (entity.siteId.isBlank()) entity.copy(siteId = DEFAULT_SITE_ID) else entity
            }
        } else {
            emptyList()
        }
        val normalizedActresses = if (effectiveSelection.followedActresses) {
            normalizeImportedFollowedActresses(data.followedActresses)
        } else {
            emptyList()
        }
        val normalizedManualMappings = if (effectiveSelection.manualActressMappings) {
            data.manualActressMappings.map(::sanitizeImportedManualMapping)
        } else {
            emptyList()
        }
        val newlyDecodedLocalFiles = mutableListOf<String>()
        val pendingOldLocalDeletes = mutableListOf<String>()
        var roomCommitted = false

        val dbCountsOrError: Result<BackupCounts> = runCatchingCancellable {
            // 头像文件落盘与 Room 事务提交构成原子边界：一旦进入提交阶段不被外部作用域取消打断，
            // 避免协程取消发生在“事务已提交、收尾未完成”之间导致文件与数据库引用错位。
            val committedCounts = withContext(Dispatchers.IO + NonCancellable) {
                database.withTransaction {
                var importedFavoriteGroups = 0
                var importedFavoriteGroupItems = 0
                if (effectiveSelection.favorites) {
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
                    importedFavoriteGroups = data.favoriteGroups.size
                    importedFavoriteGroupItems = items.size
                }

                if (effectiveSelection.history) {
                    database.historyDao().upsertAll(normalizedHistory)
                }

                val followedActressDao = database.followedActressDao()
                var importedFollowGroups = 0
                var importedFollowGroupItems = 0
                if (effectiveSelection.followedActresses) {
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
                    importedFollowGroups = data.followedActressGroups.size
                    importedFollowGroupItems = followGroupItems.size
                }

                val importedSearchKeywords = if (effectiveSelection.searchKeywords) {
                    database.searchKeywordDao().upsertAll(data.searchKeywords)
                    data.searchKeywords.size
                } else {
                    0
                }
                val importedWatchDays = if (effectiveSelection.watchDaily) {
                    database.watchDailyDao().upsertAll(data.watchDaily)
                    data.watchDaily.size
                } else {
                    0
                }

                var restoredOverrideCount = 0
                if (effectiveSelection.actressOverrides && data.actressOverrides.isNotEmpty()) {
                    val overrideDao = database.actressOverrideDao()
                    val restoredOverrides = data.actressOverrides.mapNotNull { entity ->
                        val base64 = if (effectiveSelection.effectiveLocalAvatars) {
                            data.localAvatarData[entity.overrideKey]
                        } else {
                            null
                        }
                        val existingCustom = if (appContext != null) {
                            overrideDao.getByKey(entity.overrideKey)?.customAvatarUrl.orEmpty()
                        } else {
                            ""
                        }
                        val localAvatarDecoder: ((String, String) -> String?)? =
                            if (effectiveSelection.effectiveLocalAvatars &&
                                appContext != null &&
                                !base64.isNullOrBlank()
                            ) {
                                { keyHint, payload ->
                                    ActressAvatarStore.decodeBackupAvatarToLocalFile(
                                        context = appContext,
                                        keyHint = keyHint,
                                        base64 = payload,
                                        dirOverride = avatarDir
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
                            // 若本次未勾选恢复头像且新记录无自定义头像，避免误删本机已有本地裁剪头像
                            val keepExistingAvatar = !effectiveSelection.effectiveLocalAvatars &&
                                nextEntity.customAvatarUrl.isBlank() &&
                                ActressAvatarStore.isLocalFileAvatarUrl(existingCustom)
                            if (!keepExistingAvatar) {
                                pendingOldLocalDeletes += existingCustom
                            }
                        }
                        val finalEntity = if (
                            nextEntity != null &&
                            !effectiveSelection.effectiveLocalAvatars &&
                            nextEntity.customAvatarUrl.isBlank() &&
                            ActressAvatarStore.isLocalFileAvatarUrl(existingCustom)
                        ) {
                            nextEntity.copy(customAvatarUrl = existingCustom)
                        } else {
                            nextEntity
                        }
                        finalEntity
                    }
                    restoredOverrideCount = restoredOverrides.size
                    if (restoredOverrides.isNotEmpty()) {
                        overrideDao.upsertAll(restoredOverrides)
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
                if (effectiveSelection.manualActressMappings && normalizedManualMappings.isNotEmpty()) {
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
                    favoriteGroups = importedFavoriteGroups,
                    favoriteGroupItems = importedFavoriteGroupItems,
                    followedActresses = normalizedActresses.size,
                    searchKeywords = importedSearchKeywords,
                    watchDays = importedWatchDays,
                    followedActressGroups = importedFollowGroups,
                    followedActressGroupItems = importedFollowGroupItems,
                    actressOverrides = restoredOverrideCount,
                    manualActressMappings = normalizedManualMappings.size,
                    localAvatars = newlyDecodedLocalFiles.size
                )
                }
            }
            roomCommitted = true
            committedCounts
        }

        val dbCounts = dbCountsOrError.getOrElse { error ->
            withContext(NonCancellable) {
                if (appContext != null) {
                    cleanupUncommittedDecodedAvatars(roomCommitted, newlyDecodedLocalFiles) { newUrl ->
                        ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, newUrl, avatarDir)
                    }
                }
            }
            if (error is CancellationException) throw error
            return BackupImportResult.Failure("导入失败: ${error.message ?: "未知错误"}")
        }

        // Room 事务已提交：清理旧头像并写入 DataStore 设置与密钥；此处任何异常都不能回删新头像文件或误报整体导入失败
        return withContext(Dispatchers.IO + NonCancellable) {
            if (appContext != null) {
                cleanupReplacedOldAvatars(pendingOldLocalDeletes, newlyDecodedLocalFiles) { oldUrl ->
                    ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, oldUrl, avatarDir)
                }
            }

            val settingsResult = if (
                effectiveSelection.appSettings && data.appSettings != null && settingsStore != null
            ) {
                runCatching { settingsStore.applyBackup(data.appSettings) }
                    .onFailure { Log.w(TAG, "数据库与头像已提交，但导入设置项失败", it) }
            } else {
                null
            }
            val secretsResult = if (
                effectiveSelection.secrets && data.secrets != null && settingsStore != null
            ) {
                runCatching { settingsStore.applySecrets(data.secrets) }
                    .onFailure { Log.w(TAG, "数据库与头像已提交，但导入密钥失败", it) }
            } else {
                null
            }
            BackupImportResult.Success(
                counts = dbCounts.copy(
                    includesSettings = settingsResult?.isSuccess ?: false,
                    settingsFieldCount = settingsResult?.getOrNull() ?: 0,
                    includesSecrets = secretsResult?.getOrNull() ?: false
                ),
                fileSizeBytes = rawSizeBytes,
                appliedSelection = effectiveSelection
            )
        }
    }
}
