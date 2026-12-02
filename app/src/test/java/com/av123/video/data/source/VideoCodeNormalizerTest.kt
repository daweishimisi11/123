package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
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
            title = "[Jasna LTX Restored SNOS-461] Surprise Guerrilla Sex",
            category = "LTX Restored",
            code = "SNOS-461",
            infoRows = listOf(VideoInfoRow(label = "番号", value = "SNOS-461")),
            siteId = LTXJAV_SITE_ID
        )
        val normalizedLtx = VideoCodeNormalizer.normalizeVideoPresentation(ltxRestored)
        assertEquals("SNOS-461-L", normalizedLtx.code)
        assertEquals("SNOS-461-L Surprise Guerrilla Sex", normalizedLtx.title)
        assertEquals("SNOS-461-L", normalizedLtx.infoRows.single().value)
        assertEquals(normalizedLtx, VideoCodeNormalizer.normalizeVideoPresentation(normalizedLtx))

        val ltxNonRestored = Video(
            id = "snis-488",
            title = "SNIS-488 Uncut Original",
            category = "",
            code = "SNIS-488",
            siteId = LTXJAV_SITE_ID
        )
        assertEquals(ltxNonRestored, VideoCodeNormalizer.normalizeVideoPresentation(ltxNonRestored))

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
    fun inferVersionLabel_keepsSemanticLabelsWithoutSitePrefix() {
        assertEquals("LTX", VideoCodeNormalizer.inferVersionLabel(LTXJAV_SITE_ID, "fc2-ppv-4025269"))
        assertEquals("无码版", VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "fc2-ppv-4025269"))
        assertEquals("无码流出", VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "snos-461-uncensored-leaked"))
        assertEquals("有码版", VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "snos-461"))
        assertEquals(
            "无码流出",
            VideoCodeNormalizer.inferVersionLabel(DEFAULT_SITE_ID, "snos-461", existingLabel = "无码流出")
        )
    }

    @Test
    fun candidatePeerSlugs_containsNormalizedAndFallbackForms() {
        val candidates = VideoCodeNormalizer.candidatePeerSlugs("fc2-ppv-4025269", "FC2-PPV-4025269")
        assertTrue("fc2-ppv-4025269" in candidates)
        assertTrue("fc2-4025269" in candidates)
    }
}
