package com.av123.video.data.crosssite

import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.extractEnglishActressKeys
import com.av123.video.data.source.extractJapaneseActressKeys
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.normalizeJapaneseDisplayName

/**
 * P2-4：从对端详情页的创作者 chips 回填 `actress_mappings`：
 * - 对端 chips 与来源视频 chips 按 slug / 日文归一化名 / 英文归一化名匹配同一创作者；
 * - 已有映射仅用 ifBlank 补空 `site123avPath` / `siteLtxPath`（不覆盖非空路径与手动绑定）；
 * - 无映射时按日文优先生成 matchKey 播种新映射（仅填已知路径，不写头像/负缓存）；
 * - 全程幂等、失败静默（不向上抛非取消异常）。
 */
internal suspend fun backfillActressMappingsFromPeerChips(
    actressMappingDao: ActressMappingDao?,
    sourceVideo: Video,
    peerVideo: Video,
    peerSiteId: String,
    nowMs: Long
) {
    val dao = actressMappingDao ?: return
    val normalizedPeerSite = peerSiteId.trim()
    if (!isDefaultClusterSite(normalizedPeerSite)) return

    runCatchingCancellable {
        val peerChips = peerVideo.infoRows
            .flatMap { it.chips }
            .filter { extractActressSlugFromPath(it.path) != null }
        if (peerChips.isEmpty()) return@runCatchingCancellable

        val sourceChips = sourceVideo.infoRows
            .flatMap { it.chips }
            .filter { extractActressSlugFromPath(it.path) != null }
        val sourceSiteId = sourceVideo.siteId.trim().ifBlank { DEFAULT_SITE_ID }

        for (peerChip in peerChips.distinctBy { extractActressSlugFromPath(it.path).orEmpty().lowercase() }) {
            val peerSlug = extractActressSlugFromPath(peerChip.path) ?: continue
            val peerPath = peerChip.path.substringBefore('?').trim()
            if (peerPath.isBlank()) continue

            val sourceChip = sourceChips.firstOrNull { candidate ->
                val sourceSlug = extractActressSlugFromPath(candidate.path).orEmpty()
                (sourceSlug.isNotBlank() && sourceSlug.equals(peerSlug, ignoreCase = true)) ||
                    (japaneseKeysOf(candidate).intersect(japaneseKeysOf(peerChip)).isNotEmpty()) ||
                    (englishKeysOf(candidate).intersect(englishKeysOf(peerChip)).isNotEmpty())
            }
            val sourcePath = sourceChip?.path?.substringBefore('?')?.trim().orEmpty()

            var path123 = ""
            var pathLtx = ""
            when (normalizedPeerSite) {
                DEFAULT_SITE_ID -> path123 = peerPath
                LTXJAV_SITE_ID -> pathLtx = peerPath
            }
            if (sourcePath.isNotBlank()) {
                when (sourceSiteId) {
                    DEFAULT_SITE_ID -> if (path123.isBlank()) path123 = sourcePath
                    LTXJAV_SITE_ID -> if (pathLtx.isBlank()) pathLtx = sourcePath
                }
            }
            if (path123.isBlank() && pathLtx.isBlank()) continue

            val sourceName = sourceChip?.text?.trim().orEmpty()
            val peerName = peerChip.text.trim()
            val sourceJa = sourceChip?.japaneseName?.trim().orEmpty()
            val peerJa = peerChip.japaneseName.trim()

            val jaDisplay = listOf(sourceJa, peerJa, sourceName, peerName)
                .firstOrNull { it.isNotBlank() && hasJapaneseScript(it) }
                .orEmpty()
            val enDisplay = listOf(sourceName, peerName, sourceJa, peerJa)
                .firstOrNull { it.isNotBlank() && !hasJapaneseScript(it) }
                .orEmpty()
            val displayName = sourceName
                .ifBlank { peerName }
                .ifBlank { jaDisplay }
                .ifBlank { enDisplay }
            if (displayName.isBlank()) continue

            // 与 CrossSiteActressResolver 既有口径一致：先拆分别名变体，再取首个日文/英文归一化键
            val normalizedJa = if (jaDisplay.isNotBlank()) {
                extractJapaneseActressKeys(jaDisplay).firstOrNull().orEmpty()
            } else {
                ""
            }
            val normalizedEn = if (enDisplay.isNotBlank()) {
                extractEnglishActressKeys(enDisplay).firstOrNull().orEmpty()
            } else {
                ""
            }
            val matchKey = when {
                normalizedJa.isNotBlank() -> "ja:$normalizedJa"
                normalizedEn.isNotBlank() -> "en:$normalizedEn"
                else -> continue
            }

            val existing = findExistingMapping(
                dao = dao,
                peerPath = peerPath,
                sourcePath = sourcePath,
                normalizedJa = normalizedJa,
                normalizedEn = normalizedEn,
                matchKey = matchKey
            )
            if (existing != null) {
                if (existing.isManualBinding) continue
                val merged123 = existing.site123avPath.ifBlank { path123 }
                val mergedLtx = existing.siteLtxPath.ifBlank { pathLtx }
                val pathsChanged = merged123 != existing.site123avPath || mergedLtx != existing.siteLtxPath
                if (pathsChanged) {
                    // 给已有非手动负向映射补上路径时解除负缓存并延长正向有效期
                    val resetNegative = existing.isNegativeHit
                    dao.upsert(
                        existing.copy(
                            site123avPath = merged123,
                            siteLtxPath = mergedLtx,
                            isNegativeHit = if (resetNegative) false else existing.isNegativeHit,
                            expiresAt = if (resetNegative) {
                                nowMs + CrossSiteActressResolver.POSITIVE_CACHE_TTL_MS
                            } else {
                                existing.expiresAt
                            },
                            updatedAt = nowMs
                        )
                    )
                }
            } else {
                dao.upsert(
                    ActressMappingEntity(
                        matchKey = matchKey,
                        normalizedJapaneseName = normalizedJa,
                        japaneseDisplayName = if (jaDisplay.isNotBlank()) {
                            normalizeJapaneseDisplayName(jaDisplay)
                        } else {
                            ""
                        },
                        normalizedEnglishKey = normalizedEn,
                        site123avPath = path123,
                        siteLtxPath = pathLtx,
                        displayName = displayName,
                        avatarUrl = "",
                        isNegativeHit = false,
                        expiresAt = 0L,
                        updatedAt = nowMs,
                        isManualBinding = false
                    )
                )
            }
        }
    }
}

private suspend fun findExistingMapping(
    dao: ActressMappingDao,
    peerPath: String,
    sourcePath: String,
    normalizedJa: String,
    normalizedEn: String,
    matchKey: String
): ActressMappingEntity? {
    if (peerPath.isNotBlank()) {
        dao.findBySitePath(peerPath)?.let { return it }
    }
    if (sourcePath.isNotBlank()) {
        dao.findBySitePath(sourcePath)?.let { return it }
    }
    if (normalizedJa.isNotBlank()) {
        dao.getByMatchKey("ja:$normalizedJa")?.let { return it }
        dao.get(normalizedJa)?.let { return it }
    }
    if (normalizedEn.isNotBlank()) {
        dao.getByMatchKey("en:$normalizedEn")?.let { return it }
        dao.findByEnglishKey(normalizedEn)?.let { return it }
    }
    return dao.getByMatchKey(matchKey)
}

private fun japaneseKeysOf(chip: InfoChip): Set<String> = buildSet {
    addAll(extractJapaneseActressKeys(chip.japaneseName))
    addAll(extractJapaneseActressKeys(chip.text))
}

private fun englishKeysOf(chip: InfoChip): Set<String> = buildSet {
    addAll(extractEnglishActressKeys(chip.text))
    addAll(extractEnglishActressKeys(chip.japaneseName))
}
