package com.av123.video.data.tpdb

import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.TpdbNegativeCacheDao
import com.av123.video.data.db.TpdbNegativeCacheEntity
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.repository.encodeTpdbAliases
import com.av123.video.data.repository.resolveOverrideAvatarUrl
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.extractActressSlugFromPath
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private val COLLAPSE_WHITESPACE = Regex("""\s+""")

/** 规范化 WESTERN 创作者查询/存储键（NFKC、折叠空白、转小写） */
fun normalizeWesternCreatorKey(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    return Normalizer.normalize(trimmed, Normalizer.Form.NFKC)
        .replace(COLLAPSE_WHITESPACE, " ")
        .trim()
        .lowercase(Locale.ROOT)
}

/** 单次 WESTERN 自动补全批量结果：头像（path -> url）、性别分类（path -> gender）与生日（path -> yyyy-MM-dd） */
data class WesternCreatorEnrichmentBatch(
    val avatarsByPath: Map<String, String>,
    val gendersByPath: Map<String, TpdbGender>,
    val isFinalBatch: Boolean,
    val birthdaysByPath: Map<String, String> = emptyMap()
)

/** Room 首屏本地缓存命中结果（含统一优先级解析后的头像映射，缺失覆盖项映射为空串以支持清除回退） */
data class WesternLocalCacheResult(
    val video: Video,
    val gendersByPath: Map<String, TpdbGender>,
    val birthdaysByPath: Map<String, String>,
    val avatarsByPath: Map<String, String> = emptyMap()
)

/**
 * 独立空间（Guru 等）`WESTERN` 模式 TPDB 自动精确补全器：
 * - 共用 Bearer Token，直查 `/performers?q={name}`，不做日文/罗马音多轮变体；
 * - 默认并发 `3`，一旦收到 `X-RateLimit-Remaining <= 2` 动态降级为串行；
 * - 遇 `429/503` 按 `Retry-After` 或 `5s → 10s → 20s` 指数退避重试；
 * - 仅接受规范化精确姓名/别名匹配；正缓存统一写入对应空间库 `actress_overrides` 表，
 *   无精确命中写入 `tpdb_negative_cache`（默认 21 天冷却），不再维护独立 JSON 缓存；
 * - 头像解析统一复用 [resolveOverrideAvatarUrl]，保证与创作者页自定义头像 / TPDB 覆盖优先级一致；
 * - 仅在 [VideoInfoRow] 中对创作者行做「非男性在前、未知居中、男性在后」排序。
 */
class WesternTpdbAutoEnricher(
    private val overrideDaoProvider: () -> ActressOverrideDao? = { null },
    private val negativeDaoProvider: () -> TpdbNegativeCacheDao? = { null },
    private val searcher: suspend (query: String, token: String) -> TpdbSearchResult,
    private val delayFn: suspend (Long) -> Unit = { ms -> delay(ms) },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxConcurrency: Int = DEFAULT_CONCURRENCY,
    private val batchFlushWindowMs: Long = DEFAULT_BATCH_FLUSH_WINDOW_MS,
    private val negativeTtlMs: Long = DEFAULT_NEGATIVE_TTL_MS
) {
    private val parallelSemaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    private val serialMutex = Mutex()
    private val forceSerial = AtomicBoolean(false)

    /** 从统一 Room `actress_overrides` 表零网络读取头像（复用统一覆盖优先级）、性别与生日 */
    suspend fun applyLocalCacheFromRoom(video: Video): WesternLocalCacheResult {
        val dao = overrideDaoProvider() ?: return WesternLocalCacheResult(video, emptyMap(), emptyMap())
        val chips = collectCreatorChips(video)
        if (chips.isEmpty()) return WesternLocalCacheResult(video, emptyMap(), emptyMap())
        val avatars = linkedMapOf<String, String>()
        val genders = linkedMapOf<String, TpdbGender>()
        val birthdays = linkedMapOf<String, String>()
        for (chip in chips) {
            val override = findRoomOverride(dao, video.siteId, chip)
            avatars[chip.path] = if (override != null) {
                resolveOverrideAvatarUrl(
                    baseAvatarUrl = "",
                    override = override,
                    preferTpdbOverBase = true
                )
            } else {
                ""
            }
            if (override != null) {
                val gender = classifyTpdbGender(override.tpdbGender)
                if (gender != TpdbGender.UNKNOWN) {
                    genders[chip.path] = gender
                }
                val bday = TpdbProfileMapper.normalizeBirthdayDate(override.tpdbBirthday)
                if (bday.isNotBlank()) {
                    birthdays[chip.path] = bday
                }
            }
        }
        val updated = applyCreatorAvatarsAndOrder(
            video = video,
            avatarsByPath = avatars,
            gendersByPath = genders,
            applyReorder = genders.isNotEmpty(),
            allowClearEmpty = true
        )
        return WesternLocalCacheResult(
            video = updated,
            gendersByPath = genders,
            birthdaysByPath = birthdays,
            avatarsByPath = avatars
        )
    }

    /**
     * 针对尚未命中 Room 缓存（且不在负缓存冷却期内）的创作者执行 TPDB 精确查询。
     * 按批次（或 ~1.2s 兜底窗口）通过 [onBatchReady] 一次性提交更新，减少多次跳动重排。
     */
    suspend fun enrichMissingCreators(
        video: Video,
        token: String,
        onBatchReady: suspend (WesternCreatorEnrichmentBatch) -> Unit
    ) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return
        val dao = overrideDaoProvider()
        val negDao = negativeDaoProvider()
        val now = clockMs()
        val uncachedChips = collectCreatorChips(video).filter { chip ->
            if (dao != null) {
                val existing = findRoomOverride(dao, video.siteId, chip)
                if (existing != null && existing.tpdbPerformerId.isNotBlank() &&
                    existing.tpdbGender.isNotBlank() &&
                    TpdbProfileMapper.normalizeBirthdayDate(existing.tpdbBirthday).isNotBlank()
                ) {
                    return@filter false
                }
            }
            if (negDao != null) {
                val negKey = buildNegativeKey(chip.text)
                val neg = runCatchingCancellable { negDao.get(negKey) }.getOrNull()
                if (neg != null && now < neg.expiresAtMs) return@filter false
            }
            true
        }
        if (uncachedChips.isEmpty()) return

        val collectedAvatars = linkedMapOf<String, String>()
        val collectedGenders = linkedMapOf<String, TpdbGender>()
        val collectedBirthdays = linkedMapOf<String, String>()
        val collectMutex = Mutex()
        var lastEmitAtMs = clockMs()
        var emittedPartial = false

        coroutineScope {
            val tasks = uncachedChips.map { chip ->
                async {
                    val resolved = fetchExactCandidateWithRateLimit(chip.text, cleanToken)
                        ?: return@async
                    val candidate = resolved.candidate
                    if (candidate == null) {
                        if (resolved.cacheNegative && negDao != null) {
                            runCatchingCancellable {
                                negDao.upsert(
                                    TpdbNegativeCacheEntity(
                                        lookupKey = buildNegativeKey(chip.text),
                                        expiresAtMs = clockMs() + negativeTtlMs,
                                        updatedAt = clockMs()
                                    )
                                )
                            }
                        }
                        return@async
                    }
                    val savedEntity = persistToWorkspaceOverrideDao(video.siteId, chip, candidate)
                    val resolvedAvatar = if (savedEntity != null) {
                        resolveOverrideAvatarUrl(
                            baseAvatarUrl = "",
                            override = savedEntity,
                            preferTpdbOverBase = true
                        )
                    } else {
                        candidate.avatarUrl.trim()
                    }
                    val avatar = resolvedAvatar.takeIf(::isUsableAvatarUrl).orEmpty()
                    val gender = classifyTpdbGender(candidate.gender)
                    val birthday = TpdbProfileMapper.normalizeBirthdayDate(candidate.birthday)
                    val partialToEmit = collectMutex.withLock {
                        if (avatar.isNotBlank()) collectedAvatars[chip.path] = avatar
                        collectedGenders[chip.path] = gender
                        if (birthday.isNotBlank()) collectedBirthdays[chip.path] = birthday
                        val elapsed = clockMs() - lastEmitAtMs
                        if (elapsed >= batchFlushWindowMs) {
                            lastEmitAtMs = clockMs()
                            emittedPartial = true
                            WesternCreatorEnrichmentBatch(
                                avatarsByPath = collectedAvatars.toMap(),
                                gendersByPath = collectedGenders.toMap(),
                                isFinalBatch = false,
                                birthdaysByPath = collectedBirthdays.toMap()
                            )
                        } else {
                            null
                        }
                    }
                    if (partialToEmit != null) {
                        onBatchReady(partialToEmit)
                    }
                }
            }
            tasks.awaitAll()
        }

        val finalBatch = collectMutex.withLock {
            if (collectedAvatars.isEmpty() && collectedGenders.isEmpty() &&
                collectedBirthdays.isEmpty() && !emittedPartial
            ) {
                null
            } else {
                WesternCreatorEnrichmentBatch(
                    avatarsByPath = collectedAvatars.toMap(),
                    gendersByPath = collectedGenders.toMap(),
                    isFinalBatch = true,
                    birthdaysByPath = collectedBirthdays.toMap()
                )
            }
        }
        if (finalBatch != null) {
            onBatchReady(finalBatch)
        }
    }

    private suspend fun findRoomOverride(
        dao: ActressOverrideDao,
        siteId: String,
        chip: InfoChip
    ): ActressOverrideEntity? {
        val cleanPath = chip.path.substringBefore('?').trim()
        if (cleanPath.isNotBlank()) {
            runCatchingCancellable { dao.getByKey("path:$cleanPath") }.getOrNull()?.let { return it }
        }
        val key = normalizeWesternCreatorKey(chip.text)
        if (key.isNotBlank()) {
            runCatchingCancellable { dao.getByKey("$siteId:$key") }.getOrNull()?.let { return it }
            runCatchingCancellable { dao.findByEnglishKey(key) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun buildNegativeKey(rawName: String): String =
        "western:${normalizeWesternCreatorKey(rawName)}"

    private data class ExactFetchOutcome(
        val candidate: TpdbPerformerCandidate?,
        val cacheNegative: Boolean
    )

    private suspend fun fetchExactCandidateWithRateLimit(
        creatorName: String,
        token: String
    ): ExactFetchOutcome? {
        val runBlock: suspend () -> ExactFetchOutcome? = {
            executeWithBackoff(creatorName, token)
        }
        return if (forceSerial.get()) {
            serialMutex.withLock { runBlock() }
        } else {
            parallelSemaphore.withPermit {
                if (forceSerial.get()) {
                    serialMutex.withLock { runBlock() }
                } else {
                    runBlock()
                }
            }
        }
    }

    private suspend fun executeWithBackoff(
        creatorName: String,
        token: String
    ): ExactFetchOutcome? {
        var attempt = 0
        while (attempt < MAX_RATE_LIMIT_RETRIES) {
            val result = try {
                searcher(creatorName, token)
            } catch (rateLimited: TpdbApiException.RateLimited) {
                forceSerial.set(true)
                attempt += 1
                if (attempt >= MAX_RATE_LIMIT_RETRIES) return null
                val waitMs = computeBackoffMs(attempt, rateLimited.retryAfterSeconds)
                delayFn(waitMs)
                continue
            } catch (_: TpdbApiException.Unauthorized) {
                return null
            } catch (_: Throwable) {
                return null
            }

            result.rateLimitRemaining?.let { remaining ->
                if (remaining <= SERIAL_DOWNGRADE_THRESHOLD) {
                    forceSerial.set(true)
                }
            }

            val exact = findExactPerformerMatch(creatorName, result.candidates)
            return if (exact != null) {
                ExactFetchOutcome(candidate = exact, cacheNegative = false)
            } else {
                ExactFetchOutcome(candidate = null, cacheNegative = true)
            }
        }
        return null
    }

    private suspend fun persistToWorkspaceOverrideDao(
        siteId: String,
        chip: InfoChip,
        candidate: TpdbPerformerCandidate
    ): ActressOverrideEntity? {
        val dao = overrideDaoProvider() ?: return null
        val key = normalizeWesternCreatorKey(chip.text)
        if (key.isBlank()) return null
        val overrideKey = "$siteId:$key"
        val now = clockMs()
        return runCatchingCancellable {
            val existing = findRoomOverride(dao, siteId, chip)
            val updated = (existing ?: ActressOverrideEntity(
                overrideKey = overrideKey,
                normalizedEnglishKey = key,
                updatedAt = now
            )).copy(
                normalizedEnglishKey = existing?.normalizedEnglishKey?.ifBlank { key } ?: key,
                tpdbPerformerId = candidate.id,
                tpdbName = candidate.name,
                tpdbAvatarUrl = candidate.avatarUrl,
                forceUseTpdbAvatar = existing?.forceUseTpdbAvatar ?: true,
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
            dao.upsert(updated)
            updated
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_CONCURRENCY = 3
        const val SERIAL_DOWNGRADE_THRESHOLD = 2
        const val DEFAULT_BATCH_FLUSH_WINDOW_MS = 1_200L
        const val DEFAULT_NEGATIVE_TTL_MS = 21L * 24L * 60L * 60L * 1000L
        const val MAX_RATE_LIMIT_RETRIES = 4
        private const val MAX_BACKOFF_MS = 60_000L
        private val BACKOFF_STEPS_MS = longArrayOf(5_000L, 10_000L, 20_000L)

        internal fun computeBackoffMs(attempt: Int, retryAfterSeconds: Long?): Long {
            if (retryAfterSeconds != null && retryAfterSeconds > 0L) {
                return (retryAfterSeconds * 1_000L).coerceAtMost(MAX_BACKOFF_MS)
            }
            val idx = (attempt - 1).coerceIn(0, BACKOFF_STEPS_MS.lastIndex)
            return BACKOFF_STEPS_MS[idx]
        }

        internal fun findExactPerformerMatch(
            creatorName: String,
            candidates: List<TpdbPerformerCandidate>
        ): TpdbPerformerCandidate? {
            val targetKey = normalizeWesternCreatorKey(creatorName)
            if (targetKey.isBlank()) return null
            val exact = candidates.filter { candidate ->
                normalizeWesternCreatorKey(candidate.name) == targetKey ||
                    candidate.aliases.any { alias ->
                        normalizeWesternCreatorKey(alias) == targetKey
                    }
            }
            if (exact.isEmpty()) return null
            return exact.maxByOrNull { TpdbProfileMapper.scoreCandidateRichness(it) }
        }

        internal fun isCreatorRow(row: VideoInfoRow): Boolean {
            if (row.chips.isEmpty()) return false
            val label = row.label.trim().lowercase()
            if (label in CREATOR_ROW_LABELS) return true
            return row.chips.any { chip ->
                chip.path.startsWith("/models/", ignoreCase = true) &&
                    extractActressSlugFromPath(chip.path) != null
            }
        }

        internal fun collectCreatorChips(video: Video): List<InfoChip> =
            video.infoRows.asSequence()
                .filter(::isCreatorRow)
                .flatMap { it.chips.asSequence() }
                .filter { it.text.isNotBlank() && it.path.isNotBlank() }
                .distinctBy { it.path }
                .toList()

        /**
         * 将已解析头像与可选性别排序应用到创作者行：
         * - [applyReorder] 为 `false` 时只补头像、不改顺序（用于用户正在交互创作者栏的防误触保护）；
         * - [applyReorder] 为 `true` 时按 `NON_MALE → UNKNOWN → MALE` 稳定排序（保留同组原始顺序）；
         * - [allowClearEmpty] 为 `true` 时，若 [avatarsByPath] 显式包含某路径且值为空串，则清空该芯片头像。
         */
        internal fun applyCreatorAvatarsAndOrder(
            video: Video,
            avatarsByPath: Map<String, String>,
            gendersByPath: Map<String, TpdbGender>,
            applyReorder: Boolean,
            allowClearEmpty: Boolean = false
        ): Video {
            if (avatarsByPath.isEmpty() && (!applyReorder || gendersByPath.isEmpty())) return video
            var changed = false
            val updatedRows = video.infoRows.map { row ->
                if (!isCreatorRow(row)) return@map row
                var rowChanged = false
                val avatarUpdated = row.chips.map { chip ->
                    val hasEntry = avatarsByPath.containsKey(chip.path)
                    val nextAvatar = avatarsByPath[chip.path]
                    if (allowClearEmpty && hasEntry && nextAvatar.isNullOrBlank()) {
                        if (chip.avatarUrl.isNotEmpty()) {
                            rowChanged = true
                            chip.copy(avatarUrl = "")
                        } else {
                            chip
                        }
                    } else if (!nextAvatar.isNullOrBlank() &&
                        isUsableAvatarUrl(nextAvatar) &&
                        nextAvatar != chip.avatarUrl
                    ) {
                        rowChanged = true
                        chip.copy(avatarUrl = nextAvatar)
                    } else {
                        chip
                    }
                }
                val finalChips = if (applyReorder && gendersByPath.isNotEmpty()) {
                    val sorted = avatarUpdated.withIndex()
                        .sortedWith(
                            compareBy<IndexedValue<InfoChip>>(
                                { iv ->
                                    when (gendersByPath[iv.value.path] ?: TpdbGender.UNKNOWN) {
                                        TpdbGender.NON_MALE -> 0
                                        TpdbGender.UNKNOWN -> 1
                                        TpdbGender.MALE -> 2
                                    }
                                },
                                { it.index }
                            )
                        )
                        .map { it.value }
                    if (sorted != avatarUpdated) rowChanged = true
                    sorted
                } else {
                    avatarUpdated
                }
                if (rowChanged) {
                    changed = true
                    row.copy(chips = finalChips)
                } else {
                    row
                }
            }
            return if (changed) video.copy(infoRows = updatedRows) else video
        }

        /**
         * 进度条头像安全过滤：仅透出已明确判定为 `NON_MALE` 的创作者头像 URL；
         * 未判定或判定为 `MALE` 的创作者一律剔除，避免默认圆点闪出男性头像。
         */
        internal fun extractConfirmedNonMaleAvatarUrls(
            video: Video,
            gendersByPath: Map<String, TpdbGender>
        ): List<String> =
            video.infoRows.asSequence()
                .filter(::isCreatorRow)
                .flatMap { it.chips.asSequence() }
                .filter { chip ->
                    gendersByPath[chip.path] == TpdbGender.NON_MALE &&
                        isUsableAvatarUrl(chip.avatarUrl)
                }
                .map { it.avatarUrl.trim() }
                .distinct()
                .toList()

        private val CREATOR_ROW_LABELS = setOf(
            "models", "model", "performers", "performer", "pornstars", "pornstar", "cast",
            "演员", "创作者", "女优", "女優", "actresses", "actress"
        )
    }
}
