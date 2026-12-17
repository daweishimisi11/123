package com.av123.video.data.repository

import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.AppJson
import com.av123.video.data.db.DbTransactionRunner
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressFeedDao
import com.av123.video.data.db.FollowedActressFeedEntity
import com.av123.video.data.db.FollowedActressGroupDao
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

private val MergeFeedVideosSerializer = ListSerializer(Video.serializer())

/**
 * 关注创作者手动合并、移除别名与自愈写回事务服务：
 * - [mergeFollowedActresses]：把 duplicate 聚合进 primary（主键 path 保持不变，严禁 DELETE+INSERT 更换主键）；
 * - [removeAliasPath]：移除非主别名路径（解除聚合）；
 * - [applyFeedSelfHeal]：统一委托给 [FollowedActressRepository] 的自愈写回方法，供聚合层调用。
 */
class FollowedActressMergeService(
    private val followedDao: FollowedActressDao,
    private val groupDao: FollowedActressGroupDao? = null,
    private val feedDao: FollowedActressFeedDao? = null,
    private val mappingDao: ActressMappingDao? = null,
    private val overrideDao: ActressOverrideDao? = null,
    private val overrideRepository: ActressOverrideRepository? = null,
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct,
    private val ltxBaseUrlProvider: () -> String = { "" },
    private val onEvictLtxAvatar: (String) -> Unit = {},
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val followedRepository: FollowedActressRepository? = null
) {

    /**
     * 合并两个已关注创作者：
     * - 保留 primary.path 主键与 primary 已有站点首选路径，仅补充缺失站点；
     * - 更早的 followedAt、OR hasUnreadUpdate、别名后缀优先的日文名、本地裁剪/123 头像优先；
     * - 合并分组、作品缓存、override（多路径）、actress_mappings，并激活被手动合并的退役路径；
     * - 删除 duplicate 行（外键级联清理残留），全程事务化。
     */
    suspend fun mergeFollowedActresses(primaryPath: String, duplicatePath: String): Boolean {
        if (primaryPath.isBlank() || duplicatePath.isBlank() || primaryPath == duplicatePath) return false
        var merged = false
        transactionRunner.run {
            val primaryEntity = resolveEntityByPath(primaryPath) ?: return@run
            val duplicateEntity = resolveEntityByPath(duplicatePath) ?: return@run
            if (primaryEntity.path == duplicateEntity.path) return@run
            val pm = primaryEntity.toModel()
            val dm = duplicateEntity.toModel()
            val now = clockMs()

            val mergedName = primaryEntity.name.ifBlank { duplicateEntity.name }
            val mergedJa = when {
                primaryEntity.japaneseName.isBlank() -> duplicateEntity.japaneseName
                duplicateEntity.japaneseName.isBlank() -> primaryEntity.japaneseName
                duplicateEntity.japaneseName.hasAliasSuffix() &&
                    !primaryEntity.japaneseName.hasAliasSuffix() -> duplicateEntity.japaneseName
                else -> primaryEntity.japaneseName
            }
            val mergedMeta = primaryEntity.meta.ifBlank { duplicateEntity.meta }
            val mergedAvatar = selectPreferredActressAvatar(
                existingUrl = primaryEntity.avatarUrl,
                incomingUrl = duplicateEntity.avatarUrl,
                ltxBaseUrl = ltxBaseUrlProvider(),
                onEvictLtxAvatar = onEvictLtxAvatar
            )
            val mergedFollowedAt = minPositive(primaryEntity.followedAt, duplicateEntity.followedAt)

            val mergedSitePaths = linkedMapOf<String, String>()
            mergedSitePaths.putAll(normalizeSitePathsMap(pm.sitePaths))
            normalizeSitePathsMap(dm.sitePaths).forEach { (site, path) ->
                if (mergedSitePaths[site].isNullOrBlank()) mergedSitePaths[site] = path
            }
            val primarySiteOfPrimary = pm.primarySiteId.ifBlank { DEFAULT_SITE_ID }
            val duplicatePrimarySite = dm.primarySiteId.ifBlank { DEFAULT_SITE_ID }
            val duplicatePathNorm = normalizeActressSitePath(duplicateEntity.path)
            if (duplicatePathNorm.isNotBlank() && mergedSitePaths[duplicatePrimarySite].isNullOrBlank()) {
                mergedSitePaths[duplicatePrimarySite] = duplicatePathNorm
            }

            val mergedAliases = linkedMapOf<String, MutableList<String>>()
            fun addAlias(site: String, rawPath: String) {
                val clean = normalizeActressSitePath(rawPath)
                if (clean.isBlank()) return
                val bucket = mergedAliases.getOrPut(site) { mutableListOf() }
                if (clean !in bucket) bucket += clean
            }
            fun addModelPaths(model: FollowedActress) {
                model.sitePaths.forEach { (site, path) -> addAlias(site, path) }
                model.siteAliasPaths.forEach { (site, list) -> list.forEach { addAlias(site, it) } }
            }
            addModelPaths(pm)
            addModelPaths(dm)
            if (normalizeActressSitePath(primaryEntity.path) !in pm.retiredPaths) {
                addAlias(primarySiteOfPrimary, primaryEntity.path)
            }
            // 手动合并的 duplicate 主路径即使曾为墓碑也重新激活
            addAlias(duplicatePrimarySite, duplicateEntity.path)

            val retired = LinkedHashSet<String>().apply {
                addAll(pm.retiredPaths)
                addAll(dm.retiredPaths)
            }
            val activePaths = LinkedHashSet<String>().apply {
                addAll(mergedAliases.values.flatten())
                addAll(mergedSitePaths.values)
            }
            retired.removeAll(activePaths)

            val finalSitePaths = normalizeSitePathsMap(mergedSitePaths)
                .filterValues { it !in retired }
                .toMutableMap()
            val aliasesWithPrimary = normalizeSiteAliasMap(mergedAliases, finalSitePaths, retired)
                .mapValues { (_, list) -> list.toMutableList() }
                .toMutableMap()
            aliasesWithPrimary.forEach { (site, list) ->
                if (finalSitePaths[site].isNullOrBlank() && list.isNotEmpty()) {
                    finalSitePaths[site] = list.first()
                }
            }
            val finalAliases = normalizeSiteAliasMap(aliasesWithPrimary, finalSitePaths, retired)

            val candidate = primaryEntity.copy(
                name = mergedName,
                avatarUrl = mergedAvatar,
                meta = mergedMeta,
                followedAt = mergedFollowedAt,
                primarySiteId = primaryEntity.primarySiteId,
                japaneseName = mergedJa,
                sitePathsJson = encodeSitePaths(finalSitePaths),
                hasUnreadUpdate = primaryEntity.hasUnreadUpdate || duplicateEntity.hasUnreadUpdate,
                siteAliasPathsJson = encodeSiteAliasPaths(finalAliases),
                retiredPathsJson = encodeRetiredPaths(retired)
            )
            if (candidate != primaryEntity) followedDao.upsert(candidate)

            val mergedModel = FollowedActress(
                path = primaryEntity.path,
                name = mergedName,
                avatarUrl = mergedAvatar,
                meta = mergedMeta,
                followedAt = mergedFollowedAt,
                primarySiteId = primaryEntity.primarySiteId.ifBlank { DEFAULT_SITE_ID },
                japaneseName = mergedJa,
                sitePaths = finalSitePaths,
                hasUnreadUpdate = candidate.hasUnreadUpdate,
                siteAliasPaths = finalAliases,
                retiredPaths = retired
            )

            migrateGroups(primaryEntity.path, duplicateEntity.path)
            migrateFeeds(primaryEntity.path, duplicateEntity.path)

            val paths123 = mergedModel.pathsForSite(DEFAULT_SITE_ID)
            val pathsLtx = mergedModel.pathsForSite(LTXJAV_SITE_ID)
            overrideRepository?.mergeOverridesForPaths(
                paths123av = paths123,
                pathsLtx = pathsLtx,
                name = mergedName,
                japaneseName = mergedJa
            )
            migrateMappingsForMerge(
                duplicateEntity = duplicateEntity,
                pm = pm,
                dm = dm,
                mergedModel = mergedModel,
                finalSitePaths = finalSitePaths,
                now = now
            )

            followedDao.delete(duplicateEntity.path)
            groupDao?.deleteItemsForActress(duplicateEntity.path)
            feedDao?.deleteByActress(duplicateEntity.path)
            merged = true
        }
        return merged
    }

    /**
     * 移除非主别名路径（解除聚合）：
     * - 同站仅剩最后一条路径时不允许移除（no-op）；
     * - 移除当前首选路径且存在其他存活路径时，晋升剩余存活路径并同步映射/覆盖；
     * - 不写入 retiredPaths（手动解除聚合，非死链/重定向）。
     */
    suspend fun removeAliasPath(
        actressPath: String,
        siteId: String,
        aliasPath: String
    ): Boolean {
        val cleanSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val cleanAlias = normalizeActressSitePath(aliasPath)
        if (cleanAlias.isBlank()) return false
        var changed = false
        transactionRunner.run {
            val entity = resolveEntityForSelfHeal(actressPath, cleanSite, cleanAlias) ?: return@run
            val model = entity.toModel()
            val livePaths = model.pathsForSite(cleanSite)
            if (cleanAlias !in livePaths || livePaths.size <= 1) return@run
            val nextSitePaths = normalizeSitePathsMap(model.sitePaths).toMutableMap()
            val currentPrimary = normalizeActressSitePath(nextSitePaths[cleanSite].orEmpty())
            val nextAliases = model.siteAliasPaths
                .mapValues { (_, list) -> list.toMutableList() }
                .toMutableMap()
            val bucket = nextAliases.getOrPut(cleanSite) { mutableListOf() }
            bucket.removeAll { normalizeActressSitePath(it) == cleanAlias }
            var promotedPath = ""
            if (currentPrimary == cleanAlias) {
                promotedPath = livePaths.firstOrNull { it != cleanAlias }.orEmpty()
                if (promotedPath.isNotBlank()) nextSitePaths[cleanSite] = promotedPath
            }
            val normalizedAliases = normalizeSiteAliasMap(nextAliases, nextSitePaths, model.retiredPaths)
            val candidate = entity.copy(
                sitePathsJson = encodeSitePaths(nextSitePaths),
                siteAliasPathsJson = encodeSiteAliasPaths(normalizedAliases)
            )
            if (candidate != entity) {
                followedDao.upsert(candidate)
                changed = true
                if (promotedPath.isNotBlank()) {
                    syncSitePathInMappingsAndOverrides(cleanSite, cleanAlias, promotedPath)
                }
            }
        }
        return changed
    }

    /** 聚合流自愈统一委托入口（供 Wave 2 调用，不依赖 ViewModel / 网络） */
    suspend fun applyFeedSelfHeal(
        actressPath: String,
        deadPathsBySite: Map<String, List<String>> = emptyMap(),
        redirectedPathsBySite: Map<String, Map<String, String>> = emptyMap(),
        preferredPathBySite: Map<String, String> = emptyMap()
    ) {
        val repository = followedRepository ?: return
        deadPathsBySite.forEach { (siteId, deadPaths) ->
            deadPaths.forEach { deadPath ->
                repository.pruneDeadSitePath(actressPath, siteId, deadPath)
            }
        }
        redirectedPathsBySite.forEach { (siteId, redirects) ->
            redirects.forEach { (requestedPath, finalPath) ->
                repository.convergeRedirectedSitePath(actressPath, siteId, requestedPath, finalPath)
            }
        }
        preferredPathBySite.forEach { (siteId, preferredPath) ->
            repository.promotePreferredSitePath(actressPath, siteId, preferredPath)
        }
    }

    private suspend fun migrateGroups(primaryPath: String, duplicatePath: String) {
        val gDao = groupDao ?: return
        val items = gDao.getAllItems()
        val primaryGroupIds = items.filter { it.actressPath == primaryPath }.map { it.groupId }.toSet()
        val toAdd = items.filter { it.actressPath == duplicatePath && it.groupId !in primaryGroupIds }
            .map {
                FollowedActressGroupItemEntity(
                    groupId = it.groupId,
                    actressPath = primaryPath,
                    addedAt = it.addedAt
                )
            }
        if (toAdd.isNotEmpty()) gDao.upsertItems(toAdd)
        gDao.deleteItemsForActress(duplicatePath)
    }

    private suspend fun migrateFeeds(primaryPath: String, duplicatePath: String) {
        val fDao = feedDao ?: return
        val primaryFeeds = fDao.getByActress(primaryPath)
            .associateBy { it.siteId.ifBlank { DEFAULT_SITE_ID } }
        val duplicateFeeds = fDao.getByActress(duplicatePath)
        val siteIds = LinkedHashSet<String>().apply {
            addAll(primaryFeeds.keys)
            duplicateFeeds.forEach { add(it.siteId.ifBlank { DEFAULT_SITE_ID }) }
        }
        siteIds.forEach { siteId ->
            val primaryFeed = primaryFeeds[siteId]
            val duplicateFeed = duplicateFeeds.firstOrNull {
                it.siteId.ifBlank { DEFAULT_SITE_ID } == siteId
            }
            if (primaryFeed != null && duplicateFeed == null) return@forEach
            val primaryVideos = primaryFeed?.let { decodeMergeFeedVideos(it.videosJson) }.orEmpty()
            val duplicateVideos = duplicateFeed?.let { decodeMergeFeedVideos(it.videosJson) }.orEmpty()
            val mergedVideos = mergeFeedVideos(primaryVideos, duplicateVideos)
            val updatedAt = maxOf(primaryFeed?.updatedAt ?: 0L, duplicateFeed?.updatedAt ?: 0L)
            fDao.upsert(
                FollowedActressFeedEntity(
                    actressPath = primaryPath,
                    siteId = siteId,
                    videosJson = AppJson.encodeToString(MergeFeedVideosSerializer, mergedVideos),
                    updatedAt = updatedAt
                )
            )
        }
        fDao.deleteByActress(duplicatePath)
    }

    private suspend fun migrateMappingsForMerge(
        duplicateEntity: FollowedActressEntity,
        pm: FollowedActress,
        dm: FollowedActress,
        mergedModel: FollowedActress,
        finalSitePaths: Map<String, String>,
        now: Long
    ) {
        val dao = mappingDao ?: return
        val all = dao.getAll()
        if (all.isEmpty()) return
        val duplicatePaths = LinkedHashSet<String>().apply {
            addAll(dm.allLivePaths())
            addAll(normalizeSitePathsMap(dm.sitePaths).values)
            dm.siteAliasPaths.values.forEach { addAll(it) }
            add(normalizeActressSitePath(duplicateEntity.path))
            addAll(dm.retiredPaths)
        }.filter { it.isNotBlank() }.toSet()
        val mergedLivePaths = mergedModel.allLivePaths()
        val retiredDeadPaths = (pm.retiredPaths + dm.retiredPaths + mergedModel.retiredPaths)
            .filter { it !in mergedLivePaths }
            .toSet()
        val preferred123 = finalSitePaths[DEFAULT_SITE_ID].orEmpty()
        val preferredLtx = finalSitePaths[LTXJAV_SITE_ID].orEmpty()

        val result = linkedMapOf<String, ActressMappingEntity>()
        val attentionRows = mutableListOf<ActressMappingEntity>()
        all.forEach { row ->
            val refsDuplicate = row.referencesAnyPath(duplicatePaths)
            val refsDead = row.referencesAnyPath(retiredDeadPaths)
            if (refsDuplicate || refsDead) {
                attentionRows += row
            } else {
                result[row.matchKey] = row
            }
        }
        attentionRows.forEach { row ->
            val m123 = normalizeActressSitePath(row.site123avPath)
            val mLtx = normalizeActressSitePath(row.siteLtxPath)
            val dead123 = m123.isNotBlank() && m123 in retiredDeadPaths && m123 !in mergedLivePaths
            val deadLtx = mLtx.isNotBlank() && mLtx in retiredDeadPaths && mLtx !in mergedLivePaths
            val next123 = when {
                dead123 -> preferred123
                m123 in duplicatePaths -> preferred123.ifBlank { m123 }
                else -> row.site123avPath
            }
            val nextLtx = when {
                deadLtx -> preferredLtx
                mLtx in duplicatePaths -> preferredLtx.ifBlank { mLtx }
                else -> row.siteLtxPath
            }
            if (next123.isBlank() && nextLtx.isBlank()) return@forEach
            val migrated = row.copy(
                site123avPath = next123,
                siteLtxPath = nextLtx,
                isNegativeHit = if (row.isManualBinding) false else row.isNegativeHit,
                expiresAt = if (row.isManualBinding) Long.MAX_VALUE else row.expiresAt,
                updatedAt = if (row.isManualBinding) now else row.updatedAt
            )
            val sameKey = result[migrated.matchKey]
            val samePair = result.values.firstOrNull {
                it.matchKey != migrated.matchKey && it.coversMappingPair(next123, nextLtx)
            }
            when {
                sameKey != null -> {
                    if (row.isManualBinding && !sameKey.isManualBinding) {
                        result[sameKey.matchKey] = sameKey.copy(
                            isManualBinding = true,
                            isNegativeHit = false,
                            expiresAt = Long.MAX_VALUE,
                            updatedAt = now
                        )
                    }
                }
                samePair != null -> {
                    if (row.isManualBinding && !samePair.isManualBinding) {
                        result[samePair.matchKey] = samePair.copy(
                            isManualBinding = true,
                            isNegativeHit = false,
                            expiresAt = Long.MAX_VALUE,
                            updatedAt = now
                        )
                    }
                }
                else -> result[migrated.matchKey] = migrated
            }
        }
        val original = all.associateBy { it.matchKey }
        result.values.forEach { row ->
            if (original[row.matchKey] != row) dao.upsert(row)
        }
        (original.keys - result.keys).forEach { dao.deleteByMatchKey(it) }
    }

    private suspend fun syncSitePathInMappingsAndOverrides(
        siteId: String,
        oldPath: String,
        newPath: String
    ) {
        if (oldPath.isBlank() || newPath.isBlank() || oldPath == newPath) return
        val cleanSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        mappingDao?.findAllBySitePath(oldPath)?.forEach { entity ->
            val updated = entity.copy(
                site123avPath = if (cleanSite == DEFAULT_SITE_ID && entity.site123avPath == oldPath) newPath else entity.site123avPath,
                siteLtxPath = if (cleanSite == LTXJAV_SITE_ID && entity.siteLtxPath == oldPath) newPath else entity.siteLtxPath
            )
            if (updated != entity) mappingDao.upsert(updated)
        }
        overrideDao?.findAllBySitePath(oldPath)?.forEach { entity ->
            val updated = entity.copy(
                site123avPath = if (cleanSite == DEFAULT_SITE_ID && entity.site123avPath == oldPath) newPath else entity.site123avPath,
                siteLtxPath = if (cleanSite == LTXJAV_SITE_ID && entity.siteLtxPath == oldPath) newPath else entity.siteLtxPath
            )
            if (updated != entity) overrideDao.upsert(updated)
        }
    }

    private suspend fun resolveEntityByPath(path: String): FollowedActressEntity? {
        val clean = normalizeActressSitePath(path)
        return followedDao.get(path)
            ?: clean.takeIf { it.isNotBlank() && it != path }?.let { followedDao.get(it) }
    }

    private suspend fun resolveEntityForSelfHeal(
        actressPath: String,
        siteId: String,
        pathHint: String
    ): FollowedActressEntity? {
        val cleanActressPath = normalizeActressSitePath(actressPath)
        return followedDao.get(actressPath)
            ?: cleanActressPath.takeIf { it.isNotBlank() && it != actressPath }?.let { followedDao.get(it) }
            ?: followedDao.getAll().firstOrNull { entity ->
                val model = entity.toModel()
                model.pathsForSite(siteId).contains(pathHint) ||
                    normalizeActressSitePath(entity.path) == cleanActressPath
            }
    }

    private fun ActressMappingEntity.referencesAnyPath(paths: Set<String>): Boolean {
        if (paths.isEmpty()) return false
        val p123 = normalizeActressSitePath(site123avPath)
        val pLtx = normalizeActressSitePath(siteLtxPath)
        return (p123.isNotBlank() && p123 in paths) || (pLtx.isNotBlank() && pLtx in paths)
    }

    private fun ActressMappingEntity.coversMappingPair(path123: String, pathLtx: String): Boolean {
        val target123 = normalizeActressSitePath(path123)
        val targetLtx = normalizeActressSitePath(pathLtx)
        if (target123.isBlank() && targetLtx.isBlank()) return false
        val own123 = normalizeActressSitePath(site123avPath)
        val ownLtx = normalizeActressSitePath(siteLtxPath)
        val matches123 = target123.isBlank() || own123 == target123
        val matchesLtx = targetLtx.isBlank() || ownLtx == targetLtx
        val hitAtLeastOne = (target123.isNotBlank() && own123 == target123) ||
            (targetLtx.isNotBlank() && ownLtx == targetLtx)
        return matches123 && matchesLtx && hitAtLeastOne
    }

    private fun decodeMergeFeedVideos(raw: String): List<Video> =
        runCatching { AppJson.decodeFromString(MergeFeedVideosSerializer, raw) }
            .getOrDefault(emptyList())

    private fun mergeFeedVideos(primary: List<Video>, duplicate: List<Video>): List<Video> {
        val result = ArrayList<Video>(primary.size + duplicate.size)
        val seen = HashSet<String>()
        (primary + duplicate).forEach { video ->
            val key = video.id.ifBlank { video.code }.ifBlank { video.title }
            if (seen.add(key)) result += video
        }
        return result
    }

    private fun minPositive(a: Long, b: Long): Long =
        listOf(a, b).filter { it > 0L }.minOrNull() ?: minOf(a, b)
}
