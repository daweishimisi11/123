package com.av123.video.data.repository

import android.util.Log
import com.av123.video.data.prefs.BackupPrefValue
import com.av123.video.data.prefs.BackupSecrets
import com.av123.video.data.prefs.SettingsStore
import com.av123.video.data.source.DEFAULT_WORKSPACE_ID

private const val TAG = "BackupBundleRepository"

/**
 * 双空间合并备份协调器：
 * - 导出：遍历全部空间（`default` / `guru` 等）分别导出单库数据，外层统一包装为 [BackupBundle]，
 *   设置与密钥仅在顶层保存一份；
 * - 导入：自动识别新版 [BackupBundle] 或旧版单库 [BackupData]；旧版备份固定导入到 `default` 空间，
 *   新版按 `workspaceId` 路由到各自独立数据库；
 * - 预览与计数均为跨空间聚合，保留每个空间的独立计数供 UI 展示。
 */
class BackupBundleRepository(
    private val workspaceIdsProvider: () -> List<String>,
    private val repositoryProvider: (String) -> BackupRepository,
    private val settingsStore: SettingsStore?
) {

    private fun allowedWorkspaceIds(): List<String> =
        (listOf(DEFAULT_WORKSPACE_ID) + workspaceIdsProvider())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /** 当前将参与合并导出的空间列表（按 default 优先、其余按注册顺序去重） */
    fun exportWorkspaceIds(): List<String> = allowedWorkspaceIds()

    suspend fun inspectLocalBackup(): BackupCounts {
        var includesSettings = false
        var settingsFieldCount = 0
        var includesSecrets = false
        val stripped = allowedWorkspaceIds().map { workspaceId ->
            val raw = repositoryProvider(workspaceId).inspectLocalBackup()
            if (workspaceId == DEFAULT_WORKSPACE_ID) {
                includesSettings = raw.includesSettings
                settingsFieldCount = raw.settingsFieldCount
                includesSecrets = raw.includesSecrets
                raw.copy(includesSettings = false, settingsFieldCount = 0, includesSecrets = false)
            } else {
                // 搜索记录统一存储在默认主库单表中，忽略副空间残留计数
                raw.copy(
                    searchKeywords = 0,
                    includesSettings = false,
                    settingsFieldCount = 0,
                    includesSecrets = false
                )
            }
        }
        return mergeBackupCounts(
            spaceCounts = stripped,
            includesSettings = includesSettings,
            settingsFieldCount = settingsFieldCount,
            includesSecrets = includesSecrets
        )
    }

    fun previewBackupJson(raw: String): BackupPreviewResult {
        return when (val decoded = decodeBackupEnvelope(raw)) {
            is DecodedBackupEnvelope.Failure -> BackupPreviewResult.Failure(decoded.message)
            is DecodedBackupEnvelope.Success -> BackupPreviewResult.Success(
                buildBackupPreview(
                    envelope = decoded.envelope,
                    rawSizeBytes = decoded.rawSizeBytes,
                    allowedWorkspaceIds = allowedWorkspaceIds().toSet()
                )
            )
        }
    }

    suspend fun exportBackup(selection: BackupSelection = BackupSelection()): BackupExportResult {
        val workspaceIds = allowedWorkspaceIds()
        val spaceData = LinkedHashMap<String, BackupData>()
        val spaceCounts = ArrayList<BackupCounts>()
        var appSettings: Map<String, BackupPrefValue>? = null
        var secrets: BackupSecrets? = null
        for (workspaceId in workspaceIds) {
            val isDefault = workspaceId == DEFAULT_WORKSPACE_ID
            val spaceSelection = selection.copy(
                searchKeywords = selection.searchKeywords && isDefault,
                appSettings = selection.appSettings && isDefault,
                secrets = selection.secrets && isDefault
            )
            val exported = repositoryProvider(workspaceId).exportBackup(spaceSelection)
            val data = decodeBackup(exported.json)
            if (isDefault) {
                appSettings = data.appSettings
                secrets = data.secrets
            }
            spaceData[workspaceId] = data.copy(appSettings = null, secrets = null)
            spaceCounts += exported.counts.copy(
                includesSettings = false,
                settingsFieldCount = 0,
                includesSecrets = false
            )
        }
        val bundle = BackupBundle(
            exportedAt = System.currentTimeMillis(),
            spaces = spaceData,
            appSettings = appSettings,
            secrets = secrets
        )
        val json = encodeBackupBundle(bundle)
        val hasSecrets = hasBackupSecrets(secrets)
        val counts = mergeBackupCounts(
            spaceCounts = spaceCounts,
            includesSettings = appSettings != null,
            settingsFieldCount = appSettings?.size ?: 0,
            includesSecrets = hasSecrets
        )
        return BackupExportResult(
            json = json,
            sizeBytes = json.toByteArray(Charsets.UTF_8).size.toLong(),
            counts = counts,
            selection = selection.copy(
                appSettings = appSettings != null,
                secrets = hasSecrets
            )
        )
    }

    suspend fun importJson(raw: String, selection: BackupSelection? = null): BackupImportResult {
        val decoded = when (val result = decodeBackupEnvelope(raw)) {
            is DecodedBackupEnvelope.Failure -> return BackupImportResult.Failure(result.message)
            is DecodedBackupEnvelope.Success -> result
        }
        val envelope = decoded.envelope
        val effectiveSelection = selection ?: BackupSelection(
            history = true,
            favorites = true,
            followedActresses = true,
            searchKeywords = true,
            watchDaily = true,
            actressOverrides = true,
            localAvatars = true,
            manualActressMappings = true,
            appSettings = envelope.appSettings != null,
            secrets = hasBackupSecrets(envelope.secrets)
        )
        if (!effectiveSelection.hasAnySelected()) {
            return BackupImportResult.Failure("未选择任何要导入的内容")
        }

        val allowed = allowedWorkspaceIds().toSet()
        val filtered = filterKnownBackupSpaces(envelope.spaces, allowed)
        val targets = filtered.known
        val skippedWorkspaceIds = filtered.skippedWorkspaceIds
        val dataSelection = effectiveSelection.copy(appSettings = false, secrets = false)
        val store = settingsStore
        val settingsToApply = envelope.appSettings
        val secretsToApply = envelope.secrets?.takeIf(::hasBackupSecrets)
        val hasSettingsTarget = effectiveSelection.appSettings && settingsToApply != null && store != null
        val hasSecretsTarget = effectiveSelection.secrets && secretsToApply != null && store != null
        if (dataSelection.hasAnySelected() && targets.isEmpty() && !hasSettingsTarget && !hasSecretsTarget) {
            return BackupImportResult.Failure("备份中没有可导入的空间数据")
        }

        val spaceCounts = ArrayList<BackupCounts>()
        val importedWorkspaceIds = ArrayList<String>()
        if (dataSelection.hasAnySelected()) {
            for ((workspaceId, spaceData) in targets) {
                val spaceSelection = dataSelection.copy(
                    searchKeywords = dataSelection.searchKeywords && workspaceId == DEFAULT_WORKSPACE_ID
                )
                if (!spaceSelection.hasAnySelected()) continue
                val repository = repositoryProvider(workspaceId)
                val result = repository.importDecodedBackup(
                    data = spaceData.copy(appSettings = null, secrets = null),
                    rawSizeBytes = decoded.rawSizeBytes,
                    selection = spaceSelection
                )
                when (result) {
                    is BackupImportResult.Success -> {
                        importedWorkspaceIds += workspaceId
                        spaceCounts += result.counts.copy(
                            includesSettings = false,
                            settingsFieldCount = 0,
                            includesSecrets = false
                        )
                    }

                    is BackupImportResult.Failure -> return BackupImportResult.Failure(
                        formatPartialImportFailure(
                            failedWorkspaceId = workspaceId,
                            reason = result.message,
                            importedWorkspaceIds = importedWorkspaceIds
                        )
                    )
                }
            }
        }

        var settingsApplied = 0
        var settingsSuccess = false
        var secretsSuccess = false
        if (effectiveSelection.appSettings && store != null && settingsToApply != null) {
            val result = runCatching { store.applyBackup(settingsToApply) }
            settingsSuccess = result.isSuccess
            settingsApplied = result.getOrNull() ?: 0
            result.onFailure { Log.w(TAG, "空间数据已导入，但导入设置项失败", it) }
        }
        if (effectiveSelection.secrets && store != null && secretsToApply != null) {
            val result = runCatching { store.applySecrets(secretsToApply) }
            secretsSuccess = result.getOrNull() ?: false
            result.onFailure { Log.w(TAG, "空间数据已导入，但导入密钥失败", it) }
        }
        val counts = mergeBackupCounts(
            spaceCounts = spaceCounts,
            includesSettings = settingsSuccess,
            settingsFieldCount = settingsApplied,
            includesSecrets = secretsSuccess
        )
        return BackupImportResult.Success(
            counts = counts,
            fileSizeBytes = decoded.rawSizeBytes,
            appliedSelection = effectiveSelection,
            skippedWorkspaceIds = skippedWorkspaceIds
        )
    }
}
