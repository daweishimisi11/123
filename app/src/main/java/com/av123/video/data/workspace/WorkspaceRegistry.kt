package com.av123.video.data.workspace

import com.av123.video.data.source.DEFAULT_WORKSPACE_ID
import com.av123.video.data.source.GURU_WORKSPACE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.TpdbProfile
import java.util.Locale

/**
 * 空间隔离规格：
 * - `default` 空间（`123av` + `ltxjav`）保留既有 `videohub.db` 与 `avatars/` 目录，零表结构改动；
 * - `guru` 空间使用独立 `space_guru.db` 与 `avatars/space_guru/` 目录，不挂载跨站解析器。
 */
data class WorkspaceSpec(
    val workspaceId: String,
    val databaseName: String,
    val avatarDirName: String,
    val supportsCrossSite: Boolean,
    val tpdbProfile: TpdbProfile
)

/**
 * 多空间注册中心：负责 `siteId -> workspaceId -> WorkspaceSpec` 的单一映射来源。
 */
class WorkspaceRegistry(
    private val siteRegistry: SiteRegistry
) {
    fun workspaceIdForSite(siteId: String?): String =
        siteRegistry.capabilitiesFor(siteId).workspaceId.trim()
            .ifBlank { DEFAULT_WORKSPACE_ID }

    fun specForWorkspace(workspaceId: String?): WorkspaceSpec {
        val clean = workspaceId?.trim()?.lowercase(Locale.ROOT).orEmpty()
            .ifBlank { DEFAULT_WORKSPACE_ID }
        return when (clean) {
            DEFAULT_WORKSPACE_ID -> DEFAULT_SPEC
            GURU_WORKSPACE_ID -> GURU_SPEC
            else -> {
                val safeId = clean.replace(SAFE_ID_REGEX, "_")
                WorkspaceSpec(
                    workspaceId = clean,
                    databaseName = "space_$safeId.db",
                    avatarDirName = "avatars/space_$safeId",
                    supportsCrossSite = false,
                    tpdbProfile = TpdbProfile.WESTERN
                )
            }
        }
    }

    fun specForSite(siteId: String?): WorkspaceSpec =
        specForWorkspace(workspaceIdForSite(siteId))

    fun allSpecs(): List<WorkspaceSpec> {
        val ids = siteRegistry.allConfiguredConfigs()
            .map { workspaceIdForSite(it.id) }
            .distinct()
        return (listOf(DEFAULT_WORKSPACE_ID) + ids)
            .distinct()
            .map(::specForWorkspace)
    }

    fun siteIdsInWorkspace(workspaceId: String): List<String> {
        val target = workspaceId.trim().lowercase(Locale.ROOT).ifBlank { DEFAULT_WORKSPACE_ID }
        return siteRegistry.allConfiguredConfigs()
            .filter { workspaceIdForSite(it.id).equals(target, ignoreCase = true) }
            .map { it.id }
    }

    fun isCrossSiteEnabled(siteId: String?): Boolean =
        siteRegistry.capabilitiesFor(siteId).supportsCrossSite

    fun coverAspectRatioForSite(siteId: String?): Float =
        siteRegistry.capabilitiesFor(siteId).coverAspectRatio

    companion object {
        private val SAFE_ID_REGEX = Regex("""[^a-z0-9_-]""")

        const val DEFAULT_DATABASE_NAME = "videohub.db"
        const val GURU_DATABASE_NAME = "space_guru.db"

        val DEFAULT_SPEC = WorkspaceSpec(
            workspaceId = DEFAULT_WORKSPACE_ID,
            databaseName = DEFAULT_DATABASE_NAME,
            avatarDirName = "avatars",
            supportsCrossSite = true,
            tpdbProfile = TpdbProfile.JAV
        )

        val GURU_SPEC = WorkspaceSpec(
            workspaceId = GURU_WORKSPACE_ID,
            databaseName = GURU_DATABASE_NAME,
            avatarDirName = "avatars/space_guru",
            supportsCrossSite = false,
            tpdbProfile = TpdbProfile.WESTERN
        )
    }
}
