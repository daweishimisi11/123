package com.av123.video.data.tpdb

import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.TpdbNegativeCacheDao
import com.av123.video.data.db.TpdbNegativeCacheEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.repository.encodeTpdbAliases
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.extractEnglishActressKeys
import com.av123.video.data.source.extractJapaneseActressKeys
import com.av123.video.data.source.normalizeEnglishActressKey
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 123 / LTX（`TpdbProfile.JAV`）自动 TPDB 资料补全器：
 * - 统一读写主空间 Room `actress_overrides` 正缓存与 `tpdb_negative_cache` 21 天负缓存；
 * - 严格精确匹配（含姓名倒置、日文名、别名），同名多条时按 [TpdbProfileMapper.scoreCandidateRichness] 选最详细一条；
 * - 未命中且影片有番号时，用番号反查一次（仅单演员 1:1 或姓名/别名精确对上才绑定）；
 * - **不自动落盘 TPDB 头像**（`tpdbAvatarUrl = ""`, `forceUseTpdbAvatar = false`），保留原站或已有手动/跨站头像；
 * - 对早于 v17 已有 `tpdbPerformerId` 但 `tpdbBirthday` 为空的旧记录，静默补拉一次生日，不覆盖头像与手动字段。
 */
class JavTpdbAutoEnricher(
    private val overrideDaoProvider: () -> ActressOverrideDao?,
    private val negativeDaoProvider: () -> TpdbNegativeCacheDao?,
    private val multiVariantSearcher: suspend (name: String, japaneseName: String, token: String) -> List<TpdbPerformerCandidate>,
    private val codeLookup: suspend (code: String, token: String) -> List<TpdbPerformerCandidate>,
    private val performerDetailFetcher: suspend (id: String, token: String) -> TpdbPerformerCandidate?,
    private val exactMatcher: (candidate: TpdbPerformerCandidate, name: String, japaneseName: String) -> Boolean = ::defaultExactMatch,
    private val delayFn: suspend (Long) -> Unit = { ms -> delay(ms) },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxConcurrency: Int = DEFAULT_CONCURRENCY,
    private val negativeTtlMs: Long = DEFAULT_NEGATIVE_TTL_MS
) {
    private val parallelSemaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    private val serialMutex = Mutex()
    private val forceSerial = AtomicBoolean(false)

    /** 零网络从 Room 读取当前影片创作者已缓存的生日映射（chip.path -> yyyy-MM-dd） */
    suspend fun loadLocalBirthdays(video: Video): Map<String, String> {
        val dao = overrideDaoProvider() ?: return emptyMap()
        val chips = collectCreatorChips(video)
        if (chips.isEmpty()) return emptyMap()
        val birthdays = linkedMapOf<String, String>()
        for (chip in chips) {
            val override = findExistingOverride(dao, chip) ?: continue
            val bday = TpdbProfileMapper.normalizeBirthdayDate(override.tpdbBirthday)
            if (bday.isNotBlank()) {
                birthdays[chip.path] = bday
            }
        }
        return birthdays
    }

    /** 对缺失 TPDB 资料或缺失 `tpdbBirthday` 的旧记录执行后台自动补全 */
    suspend fun enrichMissingCreators(
        video: Video,
        token: String,
        onBirthdaysReady: suspend (Map<String, String>) -> Unit
    ) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return
        val dao = overrideDaoProvider() ?: return
        val negDao = negativeDaoProvider()
        val chips = collectCreatorChips(video)
        if (chips.isEmpty()) return

        val now = clockMs()
        val codeMutex = Mutex()
        var codeLookupDone = false
        var codeCandidates: List<TpdbPerformerCandidate> = emptyList()

        suspend fun getCodeCandidatesOnce(): List<TpdbPerformerCandidate> {
            val code = video.code.trim()
            if (code.isBlank()) return emptyList()
            return codeMutex.withLock {
                if (!codeLookupDone) {
                    codeLookupDone = true
                    codeCandidates = runWithRateLimit {
                        codeLookup(code, cleanToken)
                    }.orEmpty()
                }
                codeCandidates
            }
        }

        val collected = linkedMapOf<String, String>()
        val collectMutex = Mutex()

        coroutineScope {
            chips.map { chip ->
                async {
                    val existing = findExistingOverride(dao, chip)
                    // 已有生日直接跳过（无需发网）
                    if (existing != null && TpdbProfileMapper.normalizeBirthdayDate(existing.tpdbBirthday).isNotBlank()) {
                        return@async
                    }

                    // 情形 1：早于 v17 的旧记录（已有 tpdbPerformerId 但 tpdbBirthday 为空），静默补拉一次
                    if (existing != null && existing.tpdbPerformerId.isNotBlank()) {
                        val bdayNegKey = "jav_bday:${existing.tpdbPerformerId}"
                        if (isNegativelyCached(negDao, bdayNegKey, now)) return@async
                        val detail = runWithRateLimit {
                            performerDetailFetcher(existing.tpdbPerformerId, cleanToken)
                        }
                        if (detail == null) {
                            putNegative(negDao, bdayNegKey, now)
                            return@async
                        }
                        val bday = TpdbProfileMapper.normalizeBirthdayDate(detail.birthday)
                        if (bday.isBlank()) {
                            putNegative(negDao, bdayNegKey, now)
                            return@async
                        }
                        val merged = mergeBirthdayBackfill(existing, detail, bday, now)
                        runCatchingCancellable { dao.upsert(merged) }
                        collectMutex.withLock { collected[chip.path] = bday }
                        return@async
                    }

                    // 情形 2：尚未匹配 TPDB
                    val negKey = buildNegativeKey(video.siteId, chip)
                    if (isNegativelyCached(negDao, negKey, now)) return@async

                    val nameCandidates = runWithRateLimit {
                        multiVariantSearcher(chip.text, chip.japaneseName, cleanToken)
                    }
                    // 网络/限流失败不写入负缓存
                    if (nameCandidates == null) return@async

                    var matched = pickRichestExactMatch(nameCandidates, chip)
                    if (matched == null && video.code.isNotBlank()) {
                        val byCode = getCodeCandidatesOnce()
                        matched = when {
                            chips.size == 1 && byCode.size == 1 -> byCode.single()
                            else -> pickRichestExactMatch(byCode, chip)
                        }
                    }

                    if (matched == null) {
                        putNegative(negDao, negKey, now)
                        return@async
                    }

                    val updated = buildAutoEnrichedEntity(
                        existing = existing,
                        siteId = video.siteId,
                        chip = chip,
                        candidate = matched,
                        now = now
                    )
                    runCatchingCancellable { dao.upsert(updated) }
                    val bday = TpdbProfileMapper.normalizeBirthdayDate(matched.birthday)
                    if (bday.isNotBlank()) {
                        collectMutex.withLock { collected[chip.path] = bday }
                    }
                }
            }.awaitAll()
        }

        if (collected.isNotEmpty()) {
            onBirthdaysReady(collected)
        }
    }

    private suspend fun <T> runWithRateLimit(block: suspend () -> T): T? {
        var attempt = 0
        while (true) {
            val result = try {
                if (forceSerial.get()) {
                    serialMutex.withLock { block() }
                } else {
                    parallelSemaphore.withPermit { block() }
                }
            } catch (e: TpdbApiException.RateLimited) {
                forceSerial.set(true)
                if (attempt >= BACKOFF_MS.size) return null
                val waitMs = e.retryAfterSeconds?.coerceIn(1L, 60L)?.times(1000L)
                    ?: BACKOFF_MS[attempt]
                attempt++
                delayFn(waitMs)
                continue
            } catch (e: TpdbApiException.Unauthorized) {
                return null
            } catch (e: TpdbApiException.NetworkError) {
                return null
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                return null
            }
            return result
        }
    }

    private fun pickRichestExactMatch(
        candidates: List<TpdbPerformerCandidate>,
        chip: InfoChip
    ): TpdbPerformerCandidate? {
        val exact = candidates.filter { exactMatcher(it, chip.text, chip.japaneseName) }
        if (exact.isEmpty()) return null
        return exact.maxByOrNull { TpdbProfileMapper.scoreCandidateRichness(it) }
    }

    private suspend fun findExistingOverride(
        dao: ActressOverrideDao,
        chip: InfoChip
    ): ActressOverrideEntity? {
        val cleanPath = chip.path.substringBefore('?').trim()
        if (cleanPath.isNotBlank()) {
            runCatchingCancellable { dao.findBySitePath(cleanPath) }.getOrNull()?.let { return it }
        }
        val jaKeys = buildSet {
            addAll(extractJapaneseActressKeys(chip.japaneseName))
            addAll(extractJapaneseActressKeys(chip.text))
        }
        for (jaKey in jaKeys) {
            runCatchingCancellable { dao.findByJapaneseName(jaKey) }.getOrNull()?.let { return it }
        }
        val enKeys = buildSet {
            addAll(extractEnglishActressKeys(chip.text))
            addAll(extractEnglishActressKeys(chip.japaneseName))
        }.filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
        for (enKey in enKeys) {
            val found = runCatchingCancellable { dao.findByEnglishKey(enKey) }.getOrNull() ?: continue
            if (jaKeys.isNotEmpty() && found.normalizedJapaneseName.isNotBlank() &&
                found.normalizedJapaneseName !in jaKeys
            ) {
                continue
            }
            return found
        }
        return null
    }

    private fun buildAutoEnrichedEntity(
        existing: ActressOverrideEntity?,
        siteId: String,
        chip: InfoChip,
        candidate: TpdbPerformerCandidate,
        now: Long
    ): ActressOverrideEntity {
        val cleanPath = chip.path.substringBefore('?').trim()
        val resolvedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val jaKey = existing?.normalizedJapaneseName?.ifBlank { null }
            ?: extractJapaneseActressKeys(chip.japaneseName).firstOrNull()
            ?: extractJapaneseActressKeys(chip.text).firstOrNull()
            ?: extractJapaneseActressKeys(candidate.japaneseName).firstOrNull().orEmpty()
        val enKey = existing?.normalizedEnglishKey?.ifBlank { null }
            ?: normalizeEnglishActressKey(chip.text)
                .ifBlank { normalizeEnglishActressKey(chip.japaneseName) }
                .ifBlank { normalizeEnglishActressKey(candidate.name) }

        val path123 = existing?.site123avPath?.ifBlank { null }
            ?: if (resolvedSite == DEFAULT_SITE_ID) cleanPath else ""
        val pathLtx = existing?.siteLtxPath?.ifBlank { null }
            ?: if (resolvedSite == LTXJAV_SITE_ID) cleanPath else ""

        val key = existing?.overrideKey?.ifBlank { null } ?: when {
            jaKey.isNotBlank() -> "ja:$jaKey"
            enKey.isNotBlank() && enKey.count { it == ' ' } + 1 >= 2 -> "en:$enKey"
            cleanPath.isNotBlank() -> "path:$cleanPath"
            else -> "en:${enKey.ifBlank { candidate.id }}"
        }

        // 123/LTX 自动补全明确不自动落盘 TPDB 头像，保留原站/手动/跨站头像
        return (existing ?: ActressOverrideEntity(
            overrideKey = key,
            site123avPath = path123,
            siteLtxPath = pathLtx,
            normalizedJapaneseName = jaKey,
            normalizedEnglishKey = enKey,
            updatedAt = now
        )).copy(
            site123avPath = path123,
            siteLtxPath = pathLtx,
            normalizedJapaneseName = jaKey,
            normalizedEnglishKey = enKey,
            tpdbPerformerId = candidate.id,
            tpdbName = candidate.name,
            tpdbJapaneseName = candidate.japaneseName,
            tpdbAvatarUrl = existing?.tpdbAvatarUrl.orEmpty(),
            forceUseTpdbAvatar = existing?.forceUseTpdbAvatar ?: false,
            tpdbAge = candidate.age,
            tpdbBirthday = candidate.birthday,
            tpdbHeight = candidate.height,
            tpdbMeasurements = candidate.measurements,
            tpdbCup = candidate.cup,
            tpdbDebut = candidate.debut,
            tpdbCareerEndYear = candidate.careerEndYear,
            tpdbRating = candidate.rating,
            tpdbBirthplace = candidate.birthplace,
            tpdbBirthplaceCode = candidate.birthplaceCode,
            tpdbNationality = candidate.nationality,
            tpdbAstrology = candidate.astrology,
            tpdbHairColour = candidate.hairColour,
            tpdbEyeColour = candidate.eyeColour,
            tpdbWeight = candidate.weight,
            tpdbTattoos = TpdbProfileMapper.sanitizeBodyModText(candidate.tattoos),
            tpdbPiercings = TpdbProfileMapper.sanitizeBodyModText(candidate.piercings),
            tpdbGender = candidate.gender,
            tpdbAliasesJson = encodeTpdbAliases(candidate.aliases),
            tpdbBio = candidate.bio,
            updatedAt = now
        )
    }

    private fun mergeBirthdayBackfill(
        existing: ActressOverrideEntity,
        detail: TpdbPerformerCandidate,
        normalizedBirthday: String,
        now: Long
    ): ActressOverrideEntity = existing.copy(
        tpdbBirthday = normalizedBirthday,
        tpdbAge = existing.tpdbAge.ifBlank { detail.age },
        tpdbHeight = existing.tpdbHeight.ifBlank { detail.height },
        tpdbMeasurements = existing.tpdbMeasurements.ifBlank { detail.measurements },
        tpdbCup = existing.tpdbCup.ifBlank { detail.cup },
        tpdbDebut = existing.tpdbDebut.ifBlank { detail.debut },
        tpdbCareerEndYear = existing.tpdbCareerEndYear.ifBlank { detail.careerEndYear },
        tpdbRating = existing.tpdbRating.ifBlank { detail.rating },
        tpdbBirthplace = existing.tpdbBirthplace.ifBlank { detail.birthplace },
        tpdbBirthplaceCode = existing.tpdbBirthplaceCode.ifBlank { detail.birthplaceCode },
        tpdbNationality = existing.tpdbNationality.ifBlank { detail.nationality },
        tpdbAstrology = existing.tpdbAstrology.ifBlank { detail.astrology },
        tpdbHairColour = existing.tpdbHairColour.ifBlank { detail.hairColour },
        tpdbEyeColour = existing.tpdbEyeColour.ifBlank { detail.eyeColour },
        tpdbWeight = existing.tpdbWeight.ifBlank { detail.weight },
        tpdbTattoos = existing.tpdbTattoos.ifBlank { TpdbProfileMapper.sanitizeBodyModText(detail.tattoos) },
        tpdbPiercings = existing.tpdbPiercings.ifBlank { TpdbProfileMapper.sanitizeBodyModText(detail.piercings) },
        tpdbGender = existing.tpdbGender.ifBlank { detail.gender },
        updatedAt = now
    )

    private suspend fun isNegativelyCached(
        negDao: TpdbNegativeCacheDao?,
        key: String,
        nowMs: Long
    ): Boolean {
        val entry = runCatchingCancellable { negDao?.get(key) }.getOrNull() ?: return false
        return nowMs < entry.expiresAtMs
    }

    private suspend fun putNegative(
        negDao: TpdbNegativeCacheDao?,
        key: String,
        nowMs: Long
    ) {
        if (negDao == null) return
        runCatchingCancellable {
            negDao.upsert(
                TpdbNegativeCacheEntity(
                    lookupKey = key,
                    expiresAtMs = nowMs + negativeTtlMs,
                    updatedAt = nowMs
                )
            )
        }
    }

    private fun buildNegativeKey(siteId: String, chip: InfoChip): String {
        val cleanPath = chip.path.substringBefore('?').trim()
        return if (cleanPath.isNotBlank()) "jav:$siteId:$cleanPath"
        else "jav:$siteId:${chip.text.trim().lowercase()}"
    }

    companion object {
        const val DEFAULT_CONCURRENCY = 3
        const val DEFAULT_NEGATIVE_TTL_MS = 21L * 24L * 60L * 60L * 1000L
        private val BACKOFF_MS = longArrayOf(5_000L, 10_000L, 20_000L)

        fun collectCreatorChips(video: Video): List<InfoChip> =
            video.infoRows
                .filter(WesternTpdbAutoEnricher::isCreatorRow)
                .flatMap { it.chips }
                .filter { it.text.isNotBlank() }
                .distinctBy { it.path.ifBlank { it.text } }

        private fun defaultExactMatch(
            candidate: TpdbPerformerCandidate,
            name: String,
            japaneseName: String
        ): Boolean {
            val client = TpdbClient()
            val targetKeys = client.buildExactTargetKeys(name, japaneseName)
            return client.isExactCandidate(candidate, targetKeys)
        }
    }
}
