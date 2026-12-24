package com.av123.video.data.workspace

/**
 * 顶层隔离单元「空间（Workspace）」的中性命名与存储约定。
 *
 * 现有站点集群（123 + LTX）归入默认空间 `default`，继续复用既有 `videohub.db`，
 * 不做任何表结构或库文件迁移；后续接入的独立站点集群各自注册一个扩展空间，
 * 通过独立库文件 `workspace_<workspaceId>.db` 实现历史、收藏、关注、搜索与备份的自然隔离。
 */
const val DEFAULT_WORKSPACE_ID = "default"

const val DEFAULT_WORKSPACE_DB_NAME = "videohub.db"

private const val WORKSPACE_DB_PREFIX = "workspace_"
private const val WORKSPACE_CACHE_PREFIX = "workspace_"

/** 规范化空间标识：空白回退默认空间 */
fun normalizeWorkspaceId(workspaceId: String?): String =
    workspaceId?.trim()?.ifBlank { DEFAULT_WORKSPACE_ID } ?: DEFAULT_WORKSPACE_ID

/** 空间对应 Room 数据库文件名：默认空间保持 `videohub.db`，扩展空间分库隔离 */
fun workspaceDatabaseName(workspaceId: String?): String {
    val id = normalizeWorkspaceId(workspaceId)
    return if (id == DEFAULT_WORKSPACE_ID) {
        DEFAULT_WORKSPACE_DB_NAME
    } else {
        "$WORKSPACE_DB_PREFIX$id.db"
    }
}

/** 空间缓存与导出命名空间前缀，避免把地域或内容分类写入目录与缓存键 */
fun workspaceCacheNamespace(workspaceId: String?): String =
    "$WORKSPACE_CACHE_PREFIX${normalizeWorkspaceId(workspaceId)}"

/** 空间描述模型：本轮仅默认空间可见，预留多空间扩展挂点 */
data class Workspace(
    val id: String = DEFAULT_WORKSPACE_ID,
    val siteBadges: List<String> = emptyList()
) {
    val isDefault: Boolean
        get() = id == DEFAULT_WORKSPACE_ID

    val databaseName: String
        get() = workspaceDatabaseName(id)

    val cacheNamespace: String
        get() = workspaceCacheNamespace(id)
}

/** 当前默认空间（123 + LTX 站点集群共享同一份业务数据） */
val DefaultWorkspace = Workspace(
    id = DEFAULT_WORKSPACE_ID,
    siteBadges = listOf("123", "LTX")
)
