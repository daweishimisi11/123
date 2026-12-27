package com.av123.video.data.repository

import com.av123.video.data.prefs.BackupPrefValue
import com.av123.video.data.prefs.BackupSecrets
import com.av123.video.data.source.DEFAULT_WORKSPACE_ID
import com.av123.video.data.source.GURU_WORKSPACE_ID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** 双空间合并备份（BackupBundle）格式版本 */
internal const val BACKUP_BUNDLE_VERSION = 1

/**
 * 外层合并备份：一次导出全部空间数据为单个 JSON。
 * - [spaces] 以 `workspaceId`（`default` / `guru`）为键，值为该空间单库 [BackupData]（不含设置与密钥）；
 * - [appSettings] 与 [secrets] 为应用级全局设置，位于外层仅保存一份。
 */
@Serializable
internal data class BackupBundle(
    val bundleVersion: Int = BACKUP_BUNDLE_VERSION,
    val exportedAt: Long = 0L,
    val spaces: Map<String, BackupData> = emptyMap(),
    val appSettings: Map<String, BackupPrefValue>? = null,
    val secrets: BackupSecrets? = null
)

/** 统一解包结果：兼容新版 [BackupBundle] 与旧版单库 [BackupData] */
internal data class BackupEnvelope(
    val exportedAt: Long,
    val spaces: Map<String, BackupData>,
    val appSettings: Map<String, BackupPrefValue>?,
    val secrets: BackupSecrets?,
    val legacy: Boolean,
    val schemaVersion: Int
)

internal sealed interface DecodedBackupEnvelope {
    data class Success(val envelope: BackupEnvelope, val rawSizeBytes: Long) : DecodedBackupEnvelope
    data class Failure(val message: String) : DecodedBackupEnvelope
}

private val BackupBundleJson = Json {
    prettyPrint = true
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

internal fun encodeBackupBundle(bundle: BackupBundle): String =
    BackupBundleJson.encodeToString(BackupBundle.serializer(), bundle)

internal fun decodeBackupBundle(raw: String): BackupBundle =
    BackupBundleJson.decodeFromString(BackupBundle.serializer(), raw)

internal fun backupDataItemCount(data: BackupData): Int =
    data.history.size +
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

/** 单个空间备份内容的数据条目计数（本地头像按已匹配的 Base64 条目计） */
internal fun backupDataCounts(data: BackupData): BackupCounts = BackupCounts(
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
    localAvatars = data.actressOverrides.count { ov ->
        !data.localAvatarData[ov.overrideKey].isNullOrBlank()
    },
    includesSettings = data.appSettings != null,
    settingsFieldCount = data.appSettings?.size ?: 0,
    includesSecrets = !data.secrets?.tpdbApiToken.isNullOrBlank()
)

/** 合并多个空间的计数，并由外层统一给出设置与密钥状态 */
internal fun mergeBackupCounts(
    spaceCounts: List<BackupCounts>,
    includesSettings: Boolean,
    settingsFieldCount: Int,
    includesSecrets: Boolean
): BackupCounts = BackupCounts(
    history = spaceCounts.sumOf { it.history },
    favorites = spaceCounts.sumOf { it.favorites },
    favoriteGroups = spaceCounts.sumOf { it.favoriteGroups },
    favoriteGroupItems = spaceCounts.sumOf { it.favoriteGroupItems },
    followedActresses = spaceCounts.sumOf { it.followedActresses },
    searchKeywords = spaceCounts.sumOf { it.searchKeywords },
    watchDays = spaceCounts.sumOf { it.watchDays },
    followedActressGroups = spaceCounts.sumOf { it.followedActressGroups },
    followedActressGroupItems = spaceCounts.sumOf { it.followedActressGroupItems },
    actressOverrides = spaceCounts.sumOf { it.actressOverrides },
    manualActressMappings = spaceCounts.sumOf { it.manualActressMappings },
    localAvatars = spaceCounts.sumOf { it.localAvatars },
    includesSettings = includesSettings,
    settingsFieldCount = settingsFieldCount,
    includesSecrets = includesSecrets
)

/**
 * 解析并校验备份 JSON：
 * - 含 `bundleVersion` 或 `spaces` 键按 [BackupBundle] 解析；
 * - 否则按旧版单库 [BackupData] 解析，并自动归入 `default` 空间；
 * - 统一校验版本上限、总条目上限与文件体积上限。
 */
internal fun decodeBackupEnvelope(raw: String): DecodedBackupEnvelope {
    if (raw.isBlank()) return DecodedBackupEnvelope.Failure("备份内容为空")
    if (raw.length > MAX_BACKUP_CHARS) {
        return DecodedBackupEnvelope.Failure("备份文件过大（上限 20 MB）")
    }
    val rawSizeBytes = raw.toByteArray(Charsets.UTF_8).size.toLong()
    val root = runCatching { BackupJson.parseToJsonElement(raw).jsonObject }.getOrElse {
        return DecodedBackupEnvelope.Failure("JSON 解析失败: ${it.message ?: "未知错误"}")
    }
    val isBundle = root.containsKey("bundleVersion") || root.containsKey("spaces")
    if (isBundle) {
        val bundle = runCatching { decodeBackupBundle(raw) }.getOrElse {
            return DecodedBackupEnvelope.Failure("JSON 解析失败: ${it.message ?: "未知错误"}")
        }
        if (bundle.bundleVersion > BACKUP_BUNDLE_VERSION) {
            return DecodedBackupEnvelope.Failure("备份版本过新，请升级 App 后再导入")
        }
        var totalItems = 0
        var maxSchemaVersion = BACKUP_SCHEMA_VERSION
        for (data in bundle.spaces.values) {
            if (data.schemaVersion > BACKUP_SCHEMA_VERSION) {
                return DecodedBackupEnvelope.Failure("备份版本过新，请升级 App 后再导入")
            }
            maxSchemaVersion = maxOf(maxSchemaVersion, data.schemaVersion)
            totalItems += backupDataItemCount(data)
        }
        if (totalItems > MAX_BACKUP_ITEMS) {
            return DecodedBackupEnvelope.Failure("备份条目过多（上限 $MAX_BACKUP_ITEMS）")
        }
        return DecodedBackupEnvelope.Success(
            envelope = BackupEnvelope(
                exportedAt = bundle.exportedAt,
                spaces = bundle.spaces,
                appSettings = bundle.appSettings,
                secrets = bundle.secrets,
                legacy = false,
                schemaVersion = maxSchemaVersion
            ),
            rawSizeBytes = rawSizeBytes
        )
    }
    val data = runCatching { decodeBackup(raw) }.getOrElse {
        return DecodedBackupEnvelope.Failure("JSON 解析失败: ${it.message ?: "未知错误"}")
    }
    if (data.schemaVersion > BACKUP_SCHEMA_VERSION) {
        return DecodedBackupEnvelope.Failure("备份版本过新，请升级 App 后再导入")
    }
    if (backupDataItemCount(data) > MAX_BACKUP_ITEMS) {
        return DecodedBackupEnvelope.Failure("备份条目过多（上限 $MAX_BACKUP_ITEMS）")
    }
    return DecodedBackupEnvelope.Success(
        envelope = BackupEnvelope(
            exportedAt = data.exportedAt,
            spaces = mapOf(DEFAULT_WORKSPACE_ID to data.copy(appSettings = null, secrets = null)),
            appSettings = data.appSettings,
            secrets = data.secrets,
            legacy = true,
            schemaVersion = data.schemaVersion
        ),
        rawSizeBytes = rawSizeBytes
    )
}

internal fun workspaceBackupDisplayName(workspaceId: String): String = when (workspaceId) {
    GURU_WORKSPACE_ID -> "Guru 空间"
    DEFAULT_WORKSPACE_ID -> "默认空间"
    else -> workspaceId
}
