package com.av123.video.data.workspace

import java.time.LocalDate

/** 默认空间标识：现有 123 + LTX 站点集群所在的主空间 */
const val DEFAULT_WORKSPACE_ID = "default"

/** 默认空间保留既有数据库文件名，零迁移、零改名 */
const val DEFAULT_WORKSPACE_DATABASE_NAME = "videohub.db"

/**
 * 顶层隔离空间模型（纯信息架构与命名预留，本轮不新增 Room 库实例）。
 * 不同空间之间历史、收藏、关注与备份相互隔离；全局外观/播放/安全偏好仍由 SettingsStore 共享。
 */
data class Workspace(
    val workspaceId: String,
    val name: String,
    val siteBadges: List<String> = emptyList()
)

/** 规范化 workspaceId：空白回退默认空间；仅保留字母数字、下划线与连字符，避免把路径分隔符写入文件名 */
fun normalizeWorkspaceId(workspaceId: String?): String {
    val raw = workspaceId.orEmpty().trim()
    if (raw.isEmpty()) return DEFAULT_WORKSPACE_ID
    val sanitized = buildString(raw.length) {
        raw.forEach { ch ->
            append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
        }
    }.trim('_')
    return sanitized.ifEmpty { DEFAULT_WORKSPACE_ID }
}

/** 空间对应的数据库文件名：默认空间固定 videohub.db，扩展空间使用 workspace_<workspaceId>.db */
fun workspaceDatabaseFileName(workspaceId: String?): String {
    val normalized = normalizeWorkspaceId(workspaceId)
    return if (normalized == DEFAULT_WORKSPACE_ID) {
        DEFAULT_WORKSPACE_DATABASE_NAME
    } else {
        "workspace_$normalized.db"
    }
}

/** 空间命名空间前缀：用于缓存目录与导出文件等外部命名 */
fun workspaceNamespacePrefix(workspaceId: String?): String =
    "workspace_${normalizeWorkspaceId(workspaceId)}"

/** 空间备份导出文件名（不含站点特征词，跨空间互不易混淆） */
fun workspaceBackupFileName(workspaceId: String?, date: LocalDate): String =
    "${workspaceNamespacePrefix(workspaceId)}_backup-$date.json"
