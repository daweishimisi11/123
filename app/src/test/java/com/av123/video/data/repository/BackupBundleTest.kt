package com.av123.video.data.repository

import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.db.WatchDailyEntity
import com.av123.video.data.prefs.BackupPrefType
import com.av123.video.data.prefs.BackupPrefValue
import com.av123.video.data.prefs.BackupSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupBundleTest {

    private fun history(id: String) = HistoryEntity(
        videoId = id,
        videoJson = "{}",
        positionMs = 100L,
        durationMs = 1_000L,
        watchedAt = 1L,
        episodeIndex = 0
    )

    @Test
    fun bundleJson_roundTripsBothSpacesAndGlobalSettings() {
        val bundle = BackupBundle(
            exportedAt = 1_700_000_000_000L,
            spaces = linkedMapOf(
                "default" to BackupData(
                    exportedAt = 1_700_000_000_000L,
                    history = listOf(history("v1"))
                ),
                "guru" to BackupData(
                    exportedAt = 1_700_000_000_000L,
                    history = listOf(history("g1")),
                    watchDaily = listOf(WatchDailyEntity("2026-12-28", 60_000L, 1L))
                )
            ),
            appSettings = mapOf(
                "dynamic_color" to BackupPrefValue(BackupPrefType.BOOLEAN, "true")
            ),
            secrets = BackupSecrets(tpdbApiToken = "tok_123")
        )

        val json = encodeBackupBundle(bundle)
        assertTrue("bundleVersion 应显式写入 JSON", json.contains("\"bundleVersion\": 1"))
        val decoded = decodeBackupBundle(json)

        assertEquals(BACKUP_BUNDLE_VERSION, decoded.bundleVersion)
        assertEquals(1_700_000_000_000L, decoded.exportedAt)
        assertEquals(setOf("default", "guru"), decoded.spaces.keys)
        assertEquals(listOf("v1"), decoded.spaces.getValue("default").history.map { it.videoId })
        assertEquals(listOf("g1"), decoded.spaces.getValue("guru").history.map { it.videoId })
        assertEquals(60_000L, decoded.spaces.getValue("guru").watchDaily.single().playMs)
        assertEquals(bundle.appSettings, decoded.appSettings)
        assertEquals(bundle.secrets, decoded.secrets)
        // 外层合并备份中，空间内部不再重复保存设置与密钥
        assertNull(decoded.spaces.getValue("default").appSettings)
        assertNull(decoded.spaces.getValue("default").secrets)
    }

    @Test
    fun decodeEnvelope_legacySingleJson_mapsToDefaultWorkspace() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "exportedAt": 1700000000000,
              "history": [
                {"videoId": "legacy-v1", "videoJson": "{}", "positionMs": 5, "durationMs": 50, "watchedAt": 30, "episodeIndex": 0}
              ],
              "watchDaily": [
                {"day": "2026-12-27", "playMs": 120000, "updatedAt": 1}
              ],
              "appSettings": {
                "dynamic_color": {"type": "BOOLEAN", "value": "true"}
              },
              "secrets": {"tpdbApiToken": "legacy-token"}
            }
        """.trimIndent()

        val decoded = decodeBackupEnvelope(legacyJson)
        assertTrue(decoded is DecodedBackupEnvelope.Success)
        val envelope = (decoded as DecodedBackupEnvelope.Success).envelope

        assertTrue(envelope.legacy)
        assertEquals(setOf("default"), envelope.spaces.keys)
        assertEquals(listOf("legacy-v1"), envelope.spaces.getValue("default").history.map { it.videoId })
        assertEquals(120_000L, envelope.spaces.getValue("default").watchDaily.single().playMs)
        assertEquals("true", envelope.appSettings?.get("dynamic_color")?.value)
        assertEquals("legacy-token", envelope.secrets?.tpdbApiToken)
        // 空间内部不应保留旧版顶层设置/密钥
        assertNull(envelope.spaces.getValue("default").appSettings)
        assertNull(envelope.spaces.getValue("default").secrets)
    }

    @Test
    fun decodeEnvelope_bundle_aggregatesSpaceCounts() {
        val bundle = BackupBundle(
            exportedAt = 99L,
            spaces = linkedMapOf(
                "default" to BackupData(
                    history = listOf(history("v1"), history("v2"))
                ),
                "guru" to BackupData(
                    history = listOf(history("g1")),
                    watchDaily = listOf(WatchDailyEntity("2026-12-28", 1_000L, 1L))
                )
            ),
            appSettings = mapOf(
                "dynamic_color" to BackupPrefValue(BackupPrefType.BOOLEAN, "true")
            )
        )

        val decoded = decodeBackupEnvelope(encodeBackupBundle(bundle))
        val envelope = (decoded as DecodedBackupEnvelope.Success).envelope
        assertFalse(envelope.legacy)
        assertEquals(setOf("default", "guru"), envelope.spaces.keys)

        val spaceCounts = envelope.spaces.mapValues { (_, data) -> backupDataCounts(data) }
        val merged = mergeBackupCounts(
            spaceCounts = spaceCounts.values.toList(),
            includesSettings = envelope.appSettings != null,
            settingsFieldCount = envelope.appSettings?.size ?: 0,
            includesSecrets = false
        )
        assertEquals(3, merged.history)
        assertEquals(1, merged.watchDays)
        assertTrue(merged.includesSettings)
        assertEquals(1, merged.settingsFieldCount)
        assertEquals(2, spaceCounts.getValue("default").history)
        assertEquals(1, spaceCounts.getValue("guru").history)
    }

    @Test
    fun decodeEnvelope_rejectsNewerBundleOrSpaceVersion() {
        val newerBundle = encodeBackupBundle(
            BackupBundle(bundleVersion = BACKUP_BUNDLE_VERSION + 1)
        )
        val bundleResult = decodeBackupEnvelope(newerBundle)
        assertTrue(bundleResult is DecodedBackupEnvelope.Failure)
        assertTrue((bundleResult as DecodedBackupEnvelope.Failure).message.contains("版本过新"))

        val newerSpace = encodeBackupBundle(
            BackupBundle(
                spaces = mapOf(
                    "default" to BackupData(schemaVersion = BACKUP_SCHEMA_VERSION + 1)
                )
            )
        )
        val spaceResult = decodeBackupEnvelope(newerSpace)
        assertTrue(spaceResult is DecodedBackupEnvelope.Failure)
        assertTrue((spaceResult as DecodedBackupEnvelope.Failure).message.contains("版本过新"))
    }

    @Test
    fun decodeEnvelope_rejectsBlankAndMalformedJson() {
        assertTrue(decodeBackupEnvelope("   ") is DecodedBackupEnvelope.Failure)
        assertTrue(decodeBackupEnvelope("not-json") is DecodedBackupEnvelope.Failure)
    }

    @Test
    fun backupDataCounts_countsMatchedLocalAvatarsOnly() {
        val data = BackupData(
            history = listOf(history("v1")),
            actressOverrides = listOf(
                com.av123.video.data.db.ActressOverrideEntity(
                    overrideKey = "path:/a",
                    tpdbName = "A",
                    updatedAt = 1L
                ),
                com.av123.video.data.db.ActressOverrideEntity(
                    overrideKey = "path:/b",
                    tpdbName = "B",
                    updatedAt = 1L
                )
            ),
            localAvatarData = mapOf("path:/a" to "AAECAw==")
        )
        val counts = backupDataCounts(data)
        assertEquals(2, counts.actressOverrides)
        assertEquals(1, counts.localAvatars)
    }

    @Test
    fun decodeEnvelope_maxSchemaVersionUsesActualSpaceSchemaVersions() {
        val singleZero = encodeBackupBundle(
            BackupBundle(spaces = mapOf("default" to BackupData(schemaVersion = 0)))
        )
        val zeroEnvelope = (decodeBackupEnvelope(singleZero) as DecodedBackupEnvelope.Success).envelope
        assertEquals(0, zeroEnvelope.schemaVersion)

        val mixed = encodeBackupBundle(
            BackupBundle(
                spaces = linkedMapOf(
                    "default" to BackupData(schemaVersion = 0),
                    "guru" to BackupData(schemaVersion = 1)
                )
            )
        )
        val mixedEnvelope = (decodeBackupEnvelope(mixed) as DecodedBackupEnvelope.Success).envelope
        assertEquals(1, mixedEnvelope.schemaVersion)

        val emptySpaces = encodeBackupBundle(BackupBundle(spaces = emptyMap()))
        val emptyEnvelope = (decodeBackupEnvelope(emptySpaces) as DecodedBackupEnvelope.Success).envelope
        assertEquals(BACKUP_SCHEMA_VERSION, emptyEnvelope.schemaVersion)
    }

    @Test
    fun buildPreview_skipsUnknownWorkspacesAndReportsThem() {
        val envelope = BackupEnvelope(
            exportedAt = 1L,
            spaces = linkedMapOf(
                "default" to BackupData(history = listOf(history("v1"))),
                "guru" to BackupData(history = listOf(history("g1"))),
                "future_space" to BackupData(history = listOf(history("f1"), history("f2")))
            ),
            appSettings = null,
            secrets = null,
            legacy = false,
            schemaVersion = 1
        )

        val preview = buildBackupPreview(
            envelope = envelope,
            rawSizeBytes = 321L,
            allowedWorkspaceIds = setOf("default", "guru")
        )

        assertEquals(listOf("future_space"), preview.skippedWorkspaceIds)
        assertEquals(setOf("default", "guru"), preview.spaceCounts.keys)
        assertEquals(2, preview.counts.history)
        assertTrue(preview.isBundle)
    }

    @Test
    fun filterKnownBackupSpaces_preservesOrderAndSeparatesSkipped() {
        val spaces = linkedMapOf(
            "future_b" to BackupData(),
            "default" to BackupData(),
            "future_a" to BackupData(),
            "guru" to BackupData()
        )
        val filtered = filterKnownBackupSpaces(spaces, setOf("default", "guru"))
        assertEquals(listOf("default", "guru"), filtered.known.keys.toList())
        assertEquals(listOf("future_b", "future_a"), filtered.skippedWorkspaceIds)
    }

    @Test
    fun formatPartialImportFailure_reportsImportedAndFailedSpaces() {
        val noImported = formatPartialImportFailure(
            failedWorkspaceId = "default",
            reason = "数据库错误",
            importedWorkspaceIds = emptyList()
        )
        assertEquals("空间「默认空间」导入失败：数据库错误", noImported)

        val partial = formatPartialImportFailure(
            failedWorkspaceId = "guru",
            reason = "磁盘空间不足",
            importedWorkspaceIds = listOf("default")
        )
        assertTrue(partial.contains("Guru 空间"))
        assertTrue(partial.contains("磁盘空间不足"))
        assertTrue(partial.contains("已导入生效：默认空间"))
        assertTrue(partial.contains("其余空间未导入"))
    }

    @Test
    fun hasBackupSecrets_requiresNonBlankToken() {
        assertFalse(hasBackupSecrets(null))
        assertFalse(hasBackupSecrets(BackupSecrets(tpdbApiToken = "")))
        assertFalse(hasBackupSecrets(BackupSecrets(tpdbApiToken = "   ")))
        assertTrue(hasBackupSecrets(BackupSecrets(tpdbApiToken = "tok")))
    }

    @Test
    fun buildPreview_blankTokenIsNotCountedAsSecrets() {
        val envelope = BackupEnvelope(
            exportedAt = 1L,
            spaces = mapOf("default" to BackupData()),
            appSettings = null,
            secrets = BackupSecrets(tpdbApiToken = "   "),
            legacy = false,
            schemaVersion = 1
        )
        val preview = buildBackupPreview(envelope, rawSizeBytes = 10L, allowedWorkspaceIds = setOf("default"))
        assertFalse(preview.counts.includesSecrets)
    }

    @Test
    fun decodeEnvelope_ignoresLegacySearchKeywordsField() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "exportedAt": 1700000000000,
              "history": [
                {"videoId": "legacy-v1", "videoJson": "{}", "positionMs": 5, "durationMs": 50, "watchedAt": 30, "episodeIndex": 0}
              ],
              "searchKeywords": [
                {"keyword": "old-term", "searchedAt": 123}
              ]
            }
        """.trimIndent()
        val decoded = decodeBackupEnvelope(legacyJson)
        assertTrue(decoded is DecodedBackupEnvelope.Success)
        val envelope = (decoded as DecodedBackupEnvelope.Success).envelope
        assertEquals(listOf("legacy-v1"), envelope.spaces.getValue("default").history.map { it.videoId })

        val bundleJson = """
            {
              "bundleVersion": 1,
              "exportedAt": 1700000000000,
              "spaces": {
                "default": {
                  "schemaVersion": 1,
                  "searchKeywords": [{"keyword": "bundle-term", "searchedAt": 456}],
                  "history": [
                    {"videoId": "b1", "videoJson": "{}", "positionMs": 1, "durationMs": 10, "watchedAt": 2, "episodeIndex": 0}
                  ]
                }
              }
            }
        """.trimIndent()
        val bundleDecoded = decodeBackupEnvelope(bundleJson)
        assertTrue(bundleDecoded is DecodedBackupEnvelope.Success)
        val bundleEnvelope = (bundleDecoded as DecodedBackupEnvelope.Success).envelope
        assertEquals(listOf("b1"), bundleEnvelope.spaces.getValue("default").history.map { it.videoId })
    }
}
