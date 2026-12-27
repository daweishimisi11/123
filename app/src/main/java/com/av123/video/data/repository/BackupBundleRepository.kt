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
            }
            raw.copy(includesSettings = false, settingsFieldCount = 0, includesSecrets = false)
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
            is DecodedBackupEnvelope.Success -> {
                val envelope = decoded.envelope
                val spaceCounts = LinkedHashMap<String, BackupCounts>()
                envelope.spaces.forEach { (workspaceId, data) ->
                    spaceCounts[workspaceId] = backupDataCounts(data)
                }
                val counts = mergeBackupCounts(
                    spaceCounts = spaceCounts.values.toList(),
                    includesSettings = envelope.appSettings != null,
                    settingsFieldCount = envelope.appSettings?.size ?: 0,
                    includesSecrets = !envelope.secrets?.tpdbApiToken.isNullOrBlank()
                )
                BackupPreviewResult.Success(
                    BackupPreview(
                        fileSizeBytes = decoded.rawSizeBytes,
                        exportedAt = envelope.exportedAt,
                        schemaVersion = envelope.schemaVersion,
                        counts = counts,
                        spaceCounts = spaceCounts,
                        isBundle = !envelope.legacy
                    )
                )
            }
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
        val counts = mergeBackupCounts(
            spaceCounts = spaceCounts,
            includesSettings = appSettings != null,
            settingsFieldCount = appSettings?.size ?: 0,
            includesSecrets = secrets != null
        )
        return BackupExportResult(
            json = json,
            sizeBytes = json.toByteArray(Charsets.UTF_8).size.toLong(),
            counts = counts,
            selection = selection.copy(
                appSettings = appSettings != null,
                secrets = secrets != null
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
            secrets = !envelope.secrets?.tpdbApiToken.isNullOrBlank()
        )
        if (!effectiveSelection.hasAnySelected()) {
            return BackupImportResult.Failure("未选择任何要导入的内容")
        }

        val allowed = allowedWorkspaceIds().toSet()
        val targets = envelope.spaces.filterKeys { it in allowed }
        val dataSelection = effectiveSelection.copy(appSettings = false, secrets = false)
        val store = settingsStore
        val settingsToApply = envelope.appSettings
        val secretsToApply = envelope.secrets
        val hasSettingsTarget = effectiveSelection.appSettings && settingsToApply != null && store != null
        val hasSecretsTarget = effectiveSelection.secrets && secretsToApply != null && store != null
        if (dataSelection.hasAnySelected() && targets.isEmpty() && !hasSettingsTarget && !hasSecretsTarget) {
            return BackupImportResult.Failure("备份中没有可导入的空间数据")
        }

        val spaceCounts = ArrayList<BackupCounts>()
        if (dataSelection.hasAnySelected()) {
            for ((workspaceId, spaceData) in targets) {
                val repository = repositoryProvider(workspaceId)
                val spaceJson = encodeBackup(spaceData.copy(appSettings = null, secrets = null))
                when (val result = repository.importJson(spaceJson, dataSelection)) {
                    is BackupImportResult.Success -> spaceCounts += result.counts.copy(
                        includesSettings = false,
                        settingsFieldCount = 0,
                        includesSecrets = false
                    )

                    is BackupImportResult.Failure -> return BackupImportResult.Failure(
                        "空间「${workspaceBackupDisplayName(workspaceId)}」导入失败：${result.message}"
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
            appliedSelection = effectiveSelection
        )
    }
}
