package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCodeNormalizerTest {

    @Test
    fun normalizeSlug_stripsVersionSuffixesAndNormalizesFc2() {
        assertEquals("snos-461", VideoCodeNormalizer.normalizeSlug("SNOS-461"))
        assertEquals("snos-461", VideoCodeNormalizer.normalizeSlug("SNOS-461-L"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-uncensored-leaked"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-U"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-uncensored"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-censored"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-cn-sub"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-sub"))
        assertEquals("fc2-ppv-4025269", VideoCodeNormalizer.normalizeSlug("FC2-PPV-4025269"))
        assertEquals("fc2-ppv-4025269", VideoCodeNormalizer.normalizeSlug("fc2-4025269"))
        assertEquals("fc2-ppv-4025269", VideoCodeNormalizer.normalizeSlug("FC2_PPV_4025269"))
        assertEquals("fc2-ppv-4025269", VideoCodeNormalizer.normalizeSlug("FC2-PPV-4025269-L"))
    }

    @Test
    fun normalizeVideoPresentation_unifiesLtxRestoredAnd123UncensoredIdempotently() {
        val ltxRestored = Video(
            id = "snos-461",
            title = "[LTX snos-461] Surprise Guerrilla Sex",
            category = "LTX Restored",
            code = "snos-461",
            infoRows = listOf(VideoInfoRow(label = "番号", value = "snos-461")),
            siteId = LTXJAV_SITE_ID
        )
        val normalizedLtx = VideoCodeNormalizer.normalizeVideoPresentation(ltxRestored)
        assertEquals("SNOS-461-L", normalizedLtx.code)
        assertEquals("SNOS-461-L Surprise Guerrilla Sex", normalizedLtx.title)
        assertEquals("SNOS-461-L", normalizedLtx.infoRows.single().value)
        assertEquals(normalizedLtx, VideoCodeNormalizer.normalizeVideoPresentation(normalizedLtx))

        val ltxRestoredJaBrackets = Video(
            id = "avsa-334",
            title = "「LTX AVSA-334」つるてかサテンを身に纏い男を狂わす長身プリ尻痴女",
            category = "LTX Restored",
            code = "avsa-334",
            infoRows = listOf(VideoInfoRow(label = "番号", value = "avsa-334")),
            siteId = LTXJAV_SITE_ID
        )
        val normalizedLtxJa = VideoCodeNormalizer.normalizeVideoPresentation(ltxRestoredJaBrackets)
        assertEquals("AVSA-334-L", normalizedLtxJa.code)
        assertEquals("AVSA-334-L つるてかサテンを身に纏い男を狂わす長身プリ尻痴女", normalizedLtxJa.title)
        assertEquals("AVSA-334-L", normalizedLtxJa.infoRows.single().value)
        assertEquals(normalizedLtxJa, VideoCodeNormalizer.normalizeVideoPresentation(normalizedLtxJa))

        val ltxNonRestoredJaBrackets = Video(
            id = "abp-123",
            title = "「ABP-123」オリジナルタイトル",
            category = "",
            code = "ABP-123",
            siteId = LTXJAV_SITE_ID
        )
        assertEquals(ltxNonRestoredJaBrackets, VideoCodeNormalizer.normalizeVideoPresentation(ltxNonRestoredJaBrackets))

        val ltxNonRestored = Video(
            id = "snis-488",
            title = "SNIS-488 Uncut Original",
            category = "",
            code = "SNIS-488",
            siteId = LTXJAV_SITE_ID
        )
        assertEquals(ltxNonRestored, VideoCodeNormalizer.normalizeVideoPresentation(ltxNonRestored))

        val ltxNonRestoredBracketed = Video(
            id = "abp-123",
            title = "[ABP-123] Uncut Original",
            category = "",
            code = "ABP-123",
            siteId = LTXJAV_SITE_ID
        )
        assertEquals(ltxNonRestoredBracketed, VideoCodeNormalizer.normalizeVideoPresentation(ltxNonRestoredBracketed))

        val leaked123 = Video(
            id = "cawb-069-uncensored-leaked",
            title = "CAWB-069-Uncensored-Leaked — 可爱少女",
            category = "无码流出",
            code = "CAWB-069-Uncensored-Leaked",
            infoRows = listOf(VideoInfoRow(label = "代码", value = "CAWB-069-Uncensored-Leaked")),
            siteId = DEFAULT_SITE_ID
        )
        val normalized123 = VideoCodeNormalizer.normalizeVideoPresentation(leaked123)
        assertEquals("CAWB-069-U", normalized123.code)
        assertEquals("CAWB-069-U — 可爱少女", normalized123.title)
        assertEquals("CAWB-069-U", normalized123.infoRows.single().value)
        assertEquals(normalized123, VideoCodeNormalizer.normalizeVideoPresentation(normalized123))
    }

    @Test
    fun inferVersionLabel_unifiesLabelsTo123AndLtx() {
        assertEquals("LTX", VideoCodeNormalizer.inferVersionLabel(LTXJAV_SITE_ID, "fc2-ppv-4025269"))
        assertEquals("123无码", VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "fc2-ppv-4025269"))
        assertEquals("123无码", VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "snos-461-uncensored-leaked"))
        assertEquals("123有码", VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "snos-461"))
        assertEquals(
            "123无码",
            VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "snos-461", existingLabel = "无码流出")
        )
        assertEquals(
            "123有码",
            VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "snos-461", existingLabel = "有码版")
        )

        val videoWithLegacyVersions = Video(
            id = "snos-461",
            title = "SNOS-461",
            category = "",
            code = "SNOS-461",
            alternateVersions = listOf(
                VideoVersionLink(videoId = "snos-461-uncensored-leaked", label = "无码流出", path = "/cn/v/snos-461-uncensored-leaked"),
                VideoVersionLink(videoId = "snos-461", label = "有码版", path = "/cn/v/snos-461"),
                VideoVersionLink(videoId = "snos-461", label = "LTX", path = "/video/snos-461", siteId = LTXJAV_SITE_ID)
            )
        )
        val normalized = VideoCodeNormalizer.normalizeVideoPresentation(videoWithLegacyVersions)
        assertEquals(listOf("123无码", "123有码", "LTX"), normalized.alternateVersions.map { it.label })
    }

    @Test
    fun normalizeVideoPresentation_dropsRestoredEngineAndNormalizesTwoCharLabels() {
        val legacy = Video(
            id = "snos-461",
            title = "SNOS-461-L",
            category = "",
            code = "SNOS-461",
            infoRows = listOf(
                VideoInfoRow(label = "番号", value = "SNOS-461-L"),
                VideoInfoRow(label = "修复引擎", value = "Jasna LTX"),
                VideoInfoRow(label = "发布日期", value = "2026-11-06"),
                VideoInfoRow(label = "制作商", value = "S1 NO.1 STYLE")
            )
        )
        val normalized = VideoCodeNormalizer.normalizeVideoPresentation(legacy)
        assertEquals(listOf("番号", "日期", "片商"), normalized.infoRows.map { it.label })
        assertEquals("2026-11-06", normalized.infoRows[1].value)
        assertTrue(normalized.infoRows.all { it.label.length == 2 })
    }

    @Test
    fun candidatePeerSlugs_containsNormalizedAndFallbackForms() {
        val candidates = VideoCodeNormalizer.candidatePeerSlugs("fc2-ppv-4025269", "FC2-PPV-4025269")
        assertTrue("fc2-ppv-4025269" in candidates)
        assertTrue("fc2-4025269" in candidates)
    }
}
