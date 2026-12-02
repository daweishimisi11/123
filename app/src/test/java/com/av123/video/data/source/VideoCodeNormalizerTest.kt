package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCodeNormalizerTest {

    @Test
    fun normalizeSlug_stripsVersionSuffixesAndNormalizesFc2() {
        assertEquals("snos-461", VideoCodeNormalizer.normalizeSlug("SNOS-461"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-uncensored-leaked"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-uncensored"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-censored"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-cn-sub"))
        assertEquals("ipx-589", VideoCodeNormalizer.normalizeSlug("ipx-589-sub"))
        assertEquals("fc2-ppv-4025269", VideoCodeNormalizer.normalizeSlug("FC2-PPV-4025269"))
        assertEquals("fc2-ppv-4025269", VideoCodeNormalizer.normalizeSlug("fc2-4025269"))
        assertEquals("fc2-ppv-4025269", VideoCodeNormalizer.normalizeSlug("FC2_PPV_4025269"))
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
