package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverUrlPolicyTest {

    @Test
    fun `computeCardCoverWidthPx returns exact portrait grid pixel width clamped to 800`() {
        // 1080px 3x phone: (1080 - (32 + 10) * 3) / 2 = 954 / 2 = 477
        assertEquals(477, CoverUrlPolicy.computeCardCoverWidthPx(1080, 2400, 3.0f))
        // 横屏传入同样取短边，避免横竖屏切换分辨率跳变
        assertEquals(477, CoverUrlPolicy.computeCardCoverWidthPx(2400, 1080, 3.0f))
        // 720px 2x phone: (720 - 42 * 2) / 2 = 318
        assertEquals(318, CoverUrlPolicy.computeCardCoverWidthPx(720, 1600, 2.0f))
        // 1440px 3.5x phone: (1440 - 42 * 3.5) / 2 = 646.5 -> 647
        assertEquals(647, CoverUrlPolicy.computeCardCoverWidthPx(1440, 3200, 3.5f))
        // 大平板上限 800
        assertEquals(800, CoverUrlPolicy.computeCardCoverWidthPx(2000, 2800, 2.0f))
        // 极小屏幕下限 200
        assertEquals(200, CoverUrlPolicy.computeCardCoverWidthPx(320, 480, 1.0f))
    }

    @Test
    fun `url rewriting adjusts img2 s-width and leaves other urls untouched`() {
        val src = "https://icdn.123av.me/img2/s300/16/ipzz-497/cover.jpg"
        assertTrue(CoverUrlPolicy.isResizableCoverUrl(src))
        assertEquals(300, CoverUrlPolicy.extractCoverWidthPx(src))
        assertEquals(
            "https://icdn.123av.me/img2/s477/16/ipzz-497/cover.jpg",
            CoverUrlPolicy.toCardResolutionUrl(src, 477)
        )
        assertEquals(
            "https://icdn.123av.me/img2/s800/16/ipzz-497/cover.jpg",
            CoverUrlPolicy.toHighResolutionUrl(src)
        )
        assertTrue(
            CoverUrlPolicy.sameResizableCoverOrEqual(
                "https://icdn.123av.me/img2/s477/16/ipzz-497/cover.jpg",
                "https://icdn.123av.me/img2/s800/16/ipzz-497/cover.jpg"
            )
        )

        val ltxUrl = "https://media6.ltxjav.com/poster/snos-461/cover.jpg"
        assertFalse(CoverUrlPolicy.isResizableCoverUrl(ltxUrl))
        assertNull(CoverUrlPolicy.extractCoverWidthPx(ltxUrl))
        assertEquals(ltxUrl, CoverUrlPolicy.toCardResolutionUrl(ltxUrl, 477))
        assertEquals(ltxUrl, CoverUrlPolicy.toHighResolutionUrl(ltxUrl))

        val legacy123Url = "https://icdn.123av.me/img/side-001/cover.jpg"
        assertFalse(CoverUrlPolicy.isResizableCoverUrl(legacy123Url))
        assertEquals(legacy123Url, CoverUrlPolicy.toHighResolutionUrl(legacy123Url))
    }
}
