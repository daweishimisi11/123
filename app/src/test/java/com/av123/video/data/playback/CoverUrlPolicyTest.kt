package com.av123.video.data.playback

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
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

    @Test
    fun `query and fragment are stripped for resizable cover comparisons and rewriting`() {
        val withQuery = "https://icdn.123av.me/img2/s500/16/sdab-047/cover.jpg?6b240443"
        val withFragment = "https://icdn.123av.me/img2/s500/16/sdab-047/cover.jpg#top"
        val plain = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg"

        assertEquals("https://icdn.123av.me/img2/s500/16/sdab-047/cover.jpg", CoverUrlPolicy.stripQueryAndFragment(withQuery))
        assertEquals("https://icdn.123av.me/img2/s500/16/sdab-047/cover.jpg", CoverUrlPolicy.stripQueryAndFragment(withFragment))
        assertEquals("", CoverUrlPolicy.stripQueryAndFragment("   "))

        assertTrue(CoverUrlPolicy.isResizableCoverUrl(withQuery))
        assertEquals(500, CoverUrlPolicy.extractCoverWidthPx(withQuery))
        assertTrue(CoverUrlPolicy.isResizableCoverUrl(withFragment))
        assertEquals(500, CoverUrlPolicy.extractCoverWidthPx(withFragment))

        assertEquals(CoverUrlPolicy.canonicalCoverKey(plain), CoverUrlPolicy.canonicalCoverKey(withQuery))
        assertEquals(CoverUrlPolicy.canonicalCoverKey(plain), CoverUrlPolicy.canonicalCoverKey(withFragment))
        assertEquals("https://icdn.123av.me/img2/s*/16/sdab-047/cover.jpg", CoverUrlPolicy.canonicalCoverKey(withQuery))
        assertTrue(CoverUrlPolicy.sameResizableCoverOrEqual(withQuery, plain))
        assertEquals(plain, CoverUrlPolicy.selectHigherResolutionUrl(withQuery, plain))

        assertEquals(
            "https://icdn.123av.me/img2/s477/16/sdab-047/cover.jpg",
            CoverUrlPolicy.toCardResolutionUrl(withQuery, 477)
        )
        assertEquals(
            "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            CoverUrlPolicy.toHighResolutionUrl(withQuery)
        )
        assertEquals(
            "https://icdn.123av.me/img2/s500/16/sdab-047/cover.jpg",
            CoverUrlPolicy.normalize123CoverUrl(withQuery)
        )

        // 非 123 可缩放 URL 的 query 不被剥离
        val ltxWithQuery = "https://media6.ltxjav.com/poster/snos-461/cover.jpg?token=abc"
        assertFalse(CoverUrlPolicy.isResizableCoverUrl(ltxWithQuery))
        assertNull(CoverUrlPolicy.extractCoverWidthPx(ltxWithQuery))
        assertEquals(ltxWithQuery, CoverUrlPolicy.toCardResolutionUrl(ltxWithQuery, 477))
        assertEquals(ltxWithQuery, CoverUrlPolicy.toHighResolutionUrl(ltxWithQuery))
        assertEquals(ltxWithQuery, CoverUrlPolicy.normalize123CoverUrl(ltxWithQuery))
        assertEquals("https://media6.ltxjav.com/poster/snos-461/cover.jpg", CoverUrlPolicy.canonicalCoverKey(ltxWithQuery))

        // 空串、非 http 边界
        assertEquals("", CoverUrlPolicy.canonicalCoverKey(""))
        assertEquals("", CoverUrlPolicy.canonicalCoverKey("   "))
        assertEquals("ftp://icdn.123av.me/img2/s*/a.jpg", CoverUrlPolicy.canonicalCoverKey("ftp://icdn.123av.me/img2/s500/a.jpg"))
        assertFalse(CoverUrlPolicy.isResizableCoverUrl("not a url?x=1"))
        assertNull(CoverUrlPolicy.extractCoverWidthPx("ftp://icdn.123av.me/img2/s500/a.jpg"))
    }

    @Test
    fun `manual cover has highest tier and survives merge with fallback preserved`() {
        val ltxRaw = Video(
            id = "sdab-047",
            title = "SDAB-047",
            category = "",
            coverUrl = "https://ltx.example/sdab-047.webp",
            siteId = LTXJAV_SITE_ID
        )
        val ltxPeer = ltxRaw.copy(
            coverUrl = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            fallbackCoverUrl = "https://ltx.example/sdab-047.webp",
            isCoverResolvedFromPeer = true
        )
        val std123 = Video(
            id = "sdab-047",
            title = "SDAB-047",
            category = "",
            coverUrl = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            siteId = DEFAULT_SITE_ID
        )
        val manual = ltxRaw.copy(
            coverUrl = "https://image.example/sdab-047-rm.jpg",
            fallbackCoverUrl = "https://ltx.example/sdab-047.webp",
            isManualCover = true
        )

        assertEquals(4, CoverUrlPolicy.coverTier(manual))
        assertEquals(3, CoverUrlPolicy.coverTier(ltxPeer))
        assertEquals(2, CoverUrlPolicy.coverTier(std123))
        assertEquals(1, CoverUrlPolicy.coverTier(ltxRaw))
        assertEquals(0, CoverUrlPolicy.coverTier(manual.copy(coverUrl = "")))

        // LTX 候选升级为固定封面：保留 LTX 原封面为 fallback
        val ltxToManual = CoverUrlPolicy.mergePreferBetterCover(target = ltxRaw, candidate = manual)
        assertEquals(manual.coverUrl, ltxToManual.coverUrl)
        assertEquals("https://ltx.example/sdab-047.webp", ltxToManual.fallbackCoverUrl)
        assertTrue(ltxToManual.isManualCover)
        assertFalse(ltxToManual.isCoverResolvedFromPeer)

        // 123 跨站封面候选不得覆盖固定封面
        val manualKept = CoverUrlPolicy.mergePreferBetterCover(target = manual, candidate = ltxPeer)
        assertEquals(manual.coverUrl, manualKept.coverUrl)
        assertEquals("https://ltx.example/sdab-047.webp", manualKept.fallbackCoverUrl)
        assertTrue(manualKept.isManualCover)

        // 固定封面候选压过 123 标准/跨站封面
        val manualWinsOver123 = CoverUrlPolicy.mergePreferBetterCover(target = std123, candidate = manual)
        assertEquals(manual.coverUrl, manualWinsOver123.coverUrl)
        assertTrue(manualWinsOver123.isManualCover)
        assertFalse(manualWinsOver123.isCoverResolvedFromPeer)

        // 同 tier 4 保留 target 封面，且 isManualCover 不丢失
        val otherManual = manual.copy(coverUrl = "https://image.example/other.jpg")
        val sameTier = CoverUrlPolicy.mergePreferBetterCover(target = manual, candidate = otherManual)
        assertEquals(manual.coverUrl, sameTier.coverUrl)
        assertTrue(sameTier.isManualCover)
    }

    @Test
    fun `mergePreferBetterCover keeps 123av over LTX and larger width over smaller`() {
        val ltxRaw = Video(
            id = "snos-461",
            title = "SNOS-461",
            category = "",
            coverUrl = "https://ltx.example/snos-461.webp",
            siteId = LTXJAV_SITE_ID,
            isCoverResolvedFromPeer = false
        )
        val ltxWith123Small = Video(
            id = "snos-461",
            title = "SNOS-461",
            category = "",
            coverUrl = "https://icdn.123av.me/img2/s477/16/snos-461/cover.jpg",
            fallbackCoverUrl = "https://ltx.example/snos-461.webp",
            siteId = LTXJAV_SITE_ID,
            isCoverResolvedFromPeer = true
        )
        val ltxWith123Large = ltxWith123Small.copy(
            coverUrl = "https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg"
        )

        // 新拉取的 LTX 原图不能把已有 123av 封面覆写回 LTX
        val kept123 = CoverUrlPolicy.mergePreferBetterCover(target = ltxRaw, candidate = ltxWith123Small)
        assertEquals("https://icdn.123av.me/img2/s477/16/snos-461/cover.jpg", kept123.coverUrl)
        assertEquals("https://ltx.example/snos-461.webp", kept123.fallbackCoverUrl)
        assertTrue(kept123.isCoverResolvedFromPeer)

        // LTX 现图被 123av 候选升级，且保留 LTX 为 fallback
        val upgraded = CoverUrlPolicy.mergePreferBetterCover(target = ltxWith123Small, candidate = ltxRaw)
        assertEquals("https://icdn.123av.me/img2/s477/16/snos-461/cover.jpg", upgraded.coverUrl)
        assertEquals("https://ltx.example/snos-461.webp", upgraded.fallbackCoverUrl)
        assertTrue(upgraded.isCoverResolvedFromPeer)

        // 同图 s477 不得降级覆盖 s800，反之 s800 应升级 s477
        val keepLarge = CoverUrlPolicy.mergePreferBetterCover(target = ltxWith123Small, candidate = ltxWith123Large)
        assertEquals("https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg", keepLarge.coverUrl)

        val std123Large = Video(
            id = "snos-461",
            title = "SNOS-461",
            category = "",
            coverUrl = "https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg",
            siteId = DEFAULT_SITE_ID
        )
        val std123Small = std123Large.copy(
            coverUrl = "https://icdn.123av.me/img2/s477/16/snos-461/cover.jpg"
        )
        val noDowngrade = CoverUrlPolicy.mergePreferBetterCover(target = std123Small, candidate = std123Large)
        assertEquals("https://icdn.123av.me/img2/s800/16/snos-461/cover.jpg", noDowngrade.coverUrl)
    }
}
