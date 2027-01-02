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

/** 密钥是否有效：仅当 TPDB Token 非空白时视为包含密钥，导出/预览/导入统一口径 */
internal fun hasBackupSecrets(secrets: BackupSecrets?): Boolean =
    !secrets?.tpdbApiToken.isNullOrBlank()

/** 按当前已注册空间过滤备份内空间，并记录被跳过的未知 workspaceId（保持原始顺序） */
internal data class BackupSpaceFilterResult(
    val known: Map<String, BackupData>,
    val skippedWorkspaceIds: List<String>
)

internal fun filterKnownBackupSpaces(
    spaces: Map<String, BackupData>,
    allowedWorkspaceIds: Set<String>
): BackupSpaceFilterResult {
    val known = LinkedHashMap<String, BackupData>()
    val skipped = ArrayList<String>()
    for ((workspaceId, data) in spaces) {
        if (workspaceId in allowedWorkspaceIds) {
            known[workspaceId] = data
        } else {
            skipped += workspaceId
        }
    }
    return BackupSpaceFilterResult(known = known, skippedWorkspaceIds = skipped)
}

/** 多空间部分导入失败文案：明确已生效空间与失败空间，避免误导用户以为全部回滚 */
internal fun formatPartialImportFailure(
    failedWorkspaceId: String,
    reason: String,
    importedWorkspaceIds: List<String>
): String {
    val failedName = workspaceBackupDisplayName(failedWorkspaceId)
    val head = "空间「$failedName」导入失败：$reason"
    if (importedWorkspaceIds.isEmpty()) return head
    val importedNames = importedWorkspaceIds.joinToString("、") { workspaceBackupDisplayName(it) }
    return "$head（已导入生效：$importedNames；其余空间未导入）"
}

/** 由解包结果与当前已注册空间构造备份预览（跳过未知空间并在预览中显式告知） */
internal fun buildBackupPreview(
    envelope: BackupEnvelope,
    rawSizeBytes: Long,
    allowedWorkspaceIds: Set<String>
): BackupPreview {
    val filtered = filterKnownBackupSpaces(envelope.spaces, allowedWorkspaceIds)
    val spaceCounts = LinkedHashMap<String, BackupCounts>()
    filtered.known.forEach { (workspaceId, data) ->
        val rawCounts = backupDataCounts(data)
        // 搜索记录统一存储在默认主库单表中，预览忽略副空间残留计数
        spaceCounts[workspaceId] = if (workspaceId == DEFAULT_WORKSPACE_ID) {
            rawCounts
        } else {
            rawCounts.copy(searchKeywords = 0)
        }
    }
    val counts = mergeBackupCounts(
        spaceCounts = spaceCounts.values.toList(),
        includesSettings = envelope.appSettings != null,
        settingsFieldCount = envelope.appSettings?.size ?: 0,
        includesSecrets = hasBackupSecrets(envelope.secrets)
    )
    return BackupPreview(
        fileSizeBytes = rawSizeBytes,
        exportedAt = envelope.exportedAt,
        schemaVersion = envelope.schemaVersion,
        counts = counts,
        spaceCounts = spaceCounts,
        isBundle = !envelope.legacy,
        skippedWorkspaceIds = filtered.skippedWorkspaceIds
    )
}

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
        for (data in bundle.spaces.values) {
            if (data.schemaVersion > BACKUP_SCHEMA_VERSION) {
                return DecodedBackupEnvelope.Failure("备份版本过新，请升级 App 后再导入")
            }
            totalItems += backupDataItemCount(data)
        }
        if (totalItems > MAX_BACKUP_ITEMS) {
            return DecodedBackupEnvelope.Failure("备份条目过多（上限 $MAX_BACKUP_ITEMS）")
        }
        val maxSchemaVersion = bundle.spaces.values.maxOfOrNull { it.schemaVersion }
            ?: BACKUP_SCHEMA_VERSION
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
