package com.av123.video.data.repository

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeJapaneseKana
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * 本地关注的女演员（跨站统一实体）：
 * - [path] 为主站路径（兼作 Room 主键）
 * - [primarySiteId] 为首次关注来源站
 * - [japaneseName] 为归一化日文原名，供跨站匹配判断关注状态
 * - [sitePaths] 记录各站点已映射的个人页路径（如 `{"123av": "/cn/actresses/...", "ltxjav": "/idol/..."}`）
 */
data class FollowedActress(
    val path: String,
    val name: String,
    val avatarUrl: String = "",
    val meta: String = "",
    val followedAt: Long = 0L,
    val primarySiteId: String = DEFAULT_SITE_ID,
    val japaneseName: String = "",
    val sitePaths: Map<String, String> = emptyMap()
) {
    fun pathForSite(siteId: String): String? =
        sitePaths[siteId]?.takeIf { it.isNotBlank() }
            ?: if (primarySiteId == siteId && path.isNotBlank()) path else null

    fun matches(targetPath: String, targetJapaneseName: String = ""): Boolean {
        if (targetPath.isNotBlank()) {
            if (path == targetPath || sitePaths.values.any { it == targetPath }) return true
        }
        if (targetJapaneseName.isNotBlank() && japaneseName.isNotBlank() &&
            hasJapaneseScript(targetJapaneseName) && hasJapaneseScript(japaneseName)
        ) {
            return normalizeActressMatchKey(targetJapaneseName) == normalizeActressMatchKey(japaneseName)
        }
        return false
    }
}

private val SitePathsSerializer = MapSerializer(String.serializer(), String.serializer())

/** 关注女演员仓库：双站统一关注列表、跨站关注态查询、关注/取关 */
class FollowedActressRepository(private val dao: FollowedActressDao) {

    val actresses: Flow<List<FollowedActress>> =
        dao.observeAll().map { entities -> entities.map { it.toModel() } }

    /** 指定演员是否已关注（同时匹配当前路径与日文原名），供两站女优页实时同步 */
    fun isFollowed(path: String, japaneseName: String = ""): Flow<Boolean> =
        actresses.map { list -> list.any { it.matches(path, japaneseName) } }

    /** 关注（若同日文原名女优已在另一站关注，合并 sitePaths 保留统一实体） */
    suspend fun follow(actress: FollowedActress) {
        val normalizedJa = actress.japaneseName.trim().let { raw ->
            if (raw.isNotBlank() && hasJapaneseScript(raw)) normalizeJapaneseKana(raw) else raw
        }
        val sourceSite = actress.primarySiteId.trim().ifBlank { DEFAULT_SITE_ID }
        val existing = dao.get(actress.path)
            ?: normalizedJa.takeIf { it.isNotBlank() }?.let { dao.getByJapaneseName(it) }
            ?: dao.getAll().firstOrNull { it.toModel().matches(actress.path, normalizedJa) }

        val mergedPaths = linkedMapOf<String, String>()
        existing?.let { mergedPaths.putAll(decodeSitePaths(it.sitePathsJson)) }
        mergedPaths.putAll(actress.sitePaths)
        if (actress.path.isNotBlank()) {
            mergedPaths[sourceSite] = actress.path
        }

        val targetPkPath = existing?.path?.takeIf { it.isNotBlank() } ?: actress.path
        dao.upsert(
            FollowedActressEntity(
                path = targetPkPath,
                name = actress.name.ifBlank { existing?.name.orEmpty() },
                avatarUrl = actress.avatarUrl.ifBlank { existing?.avatarUrl.orEmpty() },
                meta = actress.meta.ifBlank { existing?.meta.orEmpty() },
                followedAt = existing?.followedAt ?: System.currentTimeMillis(),
                primarySiteId = existing?.primarySiteId?.ifBlank { sourceSite } ?: sourceSite,
                japaneseName = normalizedJa.ifBlank { existing?.japaneseName.orEmpty() },
                sitePathsJson = encodeSitePaths(mergedPaths)
            )
        )
    }

    suspend fun unfollow(path: String, japaneseName: String = "") {
        val existing = dao.get(path)
            ?: dao.getAll().firstOrNull { it.toModel().matches(path, japaneseName) }
        dao.delete(existing?.path ?: path)
    }

    /** 跨站匹配成功后补充另一站的路径映射 */
    suspend fun linkSitePath(path: String, japaneseName: String, targetSiteId: String, targetPath: String) {
        if (targetPath.isBlank()) return
        val existing = dao.get(path)
            ?: dao.getAll().firstOrNull { it.toModel().matches(path, japaneseName) }
            ?: return
        val paths = decodeSitePaths(existing.sitePathsJson).toMutableMap()
        if (paths[targetSiteId] == targetPath) return
        paths[targetSiteId] = targetPath
        dao.upsert(existing.copy(sitePathsJson = encodeSitePaths(paths)))
    }
}

internal fun decodeSitePaths(raw: String): Map<String, String> =
    if (raw.isBlank() || raw == "{}") emptyMap()
    else runCatching { AppJson.decodeFromString(SitePathsSerializer, raw) }.getOrDefault(emptyMap())

internal fun encodeSitePaths(paths: Map<String, String>): String =
    AppJson.encodeToString(SitePathsSerializer, paths)

internal fun FollowedActressEntity.toModel(): FollowedActress {
    val decodedPaths = decodeSitePaths(sitePathsJson).toMutableMap()
    val primary = primarySiteId.ifBlank { DEFAULT_SITE_ID }
    if (path.isNotBlank() && !decodedPaths.containsKey(primary)) {
        decodedPaths[primary] = path
    }
    return FollowedActress(
        path = path,
        name = name,
        avatarUrl = avatarUrl,
        meta = meta,
        followedAt = followedAt,
        primarySiteId = primary,
        japaneseName = japaneseName,
        sitePaths = decodedPaths
    )
}
