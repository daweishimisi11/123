package com.av123.video.ui.components

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.ui.navigation.DockLayout
import com.av123.video.ui.screens.home.shouldExcludeContinueWatchingFromSiteSwipe
import androidx.compose.ui.input.pointer.PointerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteNavigationComponentsTest {

    private val twoSites = listOf(
        JsoupSiteConfig(
            id = DEFAULT_SITE_ID,
            displayName = "123av",
            shortBadge = "123av"
        ),
        JsoupSiteConfig(
            id = LTXJAV_SITE_ID,
            displayName = "LtxJav",
            shortBadge = "LTX"
        )
    )

    @Test
    fun siteSwitcherLabel_mapsLegacy123avBadgeTo123() {
        assertEquals("123", siteSwitcherLabel(twoSites[0]))
        assertEquals("LTX", siteSwitcherLabel(twoSites[1]))
    }

    @Test
    fun siteSwitcherVectorIcons_coverThreeKnownSitesOnly() {
        assertTrue(siteSwitcherHasVectorIcon(DEFAULT_SITE_ID))
        assertTrue(siteSwitcherHasVectorIcon(LTXJAV_SITE_ID))
        assertTrue(siteSwitcherHasVectorIcon(com.av123.video.data.source.GURU_SITE_ID))
        assertFalse(siteSwitcherHasVectorIcon("unknown"))
        assertEquals("123", siteSwitcherIconWordmark(DEFAULT_SITE_ID))
        assertEquals("LTX", siteSwitcherIconWordmark(LTXJAV_SITE_ID))
        assertEquals("GRU", siteSwitcherIconWordmark(com.av123.video.data.source.GURU_SITE_ID))
        assertNull(siteSwitcherIconWordmark("unknown"))
    }

    @Test
    fun switcherSwipeLift_liftsOnlyBetweenSlots() {
        // 无外部 pager / 停在整槽位：不抬起
        assertEquals(0f, switcherSwipeLift(null), 1e-4f)
        assertEquals(0f, switcherSwipeLift(0f), 1e-4f)
        assertEquals(0f, switcherSwipeLift(1f), 1e-4f)
        // 刚离开槽位轻微抬起，滑到槽位之间完全抬起
        assertEquals(0.4f, switcherSwipeLift(0.1f), 1e-4f)
        assertEquals(1f, switcherSwipeLift(0.25f), 1e-4f)
        assertEquals(1f, switcherSwipeLift(0.5f), 1e-4f)
        assertEquals(1f, switcherSwipeLift(1.5f), 1e-4f)
        // 回落到整槽位重新落回
        assertEquals(0f, switcherSwipeLift(2f), 1e-4f)
    }

    @Test
    fun resolveDirectionalSwipeSiteId_switchesOnlyInValidNonLoopingDirection() {
        // 在 123 时左划（deltaX < 0）切到 LTX；右划（deltaX > 0）不循环
        assertEquals(
            LTXJAV_SITE_ID,
            resolveDirectionalSwipeSiteId(twoSites, DEFAULT_SITE_ID, deltaX = -120f, thresholdPx = 72f)
        )
        assertNull(
            resolveDirectionalSwipeSiteId(twoSites, DEFAULT_SITE_ID, deltaX = 120f, thresholdPx = 72f)
        )

        // 在 LTX 时右划（deltaX > 0）切回 123；左划（deltaX < 0）不循环
        assertEquals(
            DEFAULT_SITE_ID,
            resolveDirectionalSwipeSiteId(twoSites, LTXJAV_SITE_ID, deltaX = 120f, thresholdPx = 72f)
        )
        assertNull(
            resolveDirectionalSwipeSiteId(twoSites, LTXJAV_SITE_ID, deltaX = -120f, thresholdPx = 72f)
        )

        // 未达阈值不触发切换
        assertNull(
            resolveDirectionalSwipeSiteId(twoSites, DEFAULT_SITE_ID, deltaX = -71f, thresholdPx = 72f)
        )
    }

    @Test
    fun siteSwipeGuard_releasesBlockedPointerOnlyForMatchingGesture() {
        val guard = SiteSwipeGestureGuard()
        val pointer = PointerId(0)

        guard.blockedPointerId = pointer
        // 别的指针请求释放时不能清掉当前标记
        guard.release(PointerId(1))
        assertEquals(pointer, guard.blockedPointerId)

        // 手势结束必须释放：单指 PointerId 恒为 0，残留会让之后每一次切站手势都被误判
        guard.release(pointer)
        assertNull(guard.blockedPointerId)
    }

    @Test
    fun computeSitePageVisualState_interpolatesScaleAndAlphaWithinRange() {
        val center = computeSitePageVisualState(0f)
        assertEquals(1f, center.scale, 1e-4f)
        assertEquals(1f, center.alpha, 1e-4f)

        val half = computeSitePageVisualState(0.5f)
        assertEquals(0.9825f, half.scale, 1e-4f)
        assertEquals(0.89f, half.alpha, 1e-4f)

        val edgeLeft = computeSitePageVisualState(-1f)
        val edgeRight = computeSitePageVisualState(1f)
        assertEquals(0.965f, edgeLeft.scale, 1e-4f)
        assertEquals(0.78f, edgeLeft.alpha, 1e-4f)
        assertEquals(edgeLeft, edgeRight)

        // 超出 [-1, 1] 时钳位
        val clamped = computeSitePageVisualState(2.5f)
        assertEquals(edgeRight, clamped)
    }

    @Test
    fun clampSiteDragFraction_keepsPagerOffsetInsideSupportedRange() {
        // PagerState.scrollToPage 的 pageOffsetFraction 必须在 [-0.5, 0.5]，
        // 长滑会算出 ±0.9 之类的值，直接传给 Pager 会抛 IllegalArgumentException。
        assertEquals(0.5f, clampSiteDragFraction(0.9f), 1e-6f)
        assertEquals(-0.5f, clampSiteDragFraction(-0.9f), 1e-6f)
        assertEquals(0.2f, clampSiteDragFraction(0.2f), 1e-6f)
        assertEquals(0f, clampSiteDragFraction(0f), 1e-6f)
    }

    @Test
    fun resolveSiteDragFraction_neverClaimsVerticalChildOrEdgeGestures() {
        val slop = 12f
        val stride = 400f

        // 纵向与斜向纵向：立刻放弃，绝不能提前 consume
        assertTrue(
            resolveSiteDragFraction(
                dx = 10f, dy = 60f, touchSlop = slop, startPage = 0,
                stridePx = stride, childBlocked = false, edgeBlocked = false,
                pageCount = 2, locked = false
            ).abort
        )
        // 未过 slop：继续观察，不 abort 也不锁定
        val waiting = resolveSiteDragFraction(
            dx = 3f, dy = 3f, touchSlop = slop, startPage = 0,
            stridePx = stride, childBlocked = false, edgeBlocked = false,
            pageCount = 2, locked = false
        )
        assertFalse(waiting.abort)
        assertNull(waiting.fraction)

        // 起点在轮播/继续观看等子级横滚区，或系统手势边缘：整次手势都不切站
        assertTrue(
            resolveSiteDragFraction(
                dx = 80f, dy = 5f, touchSlop = slop, startPage = 0,
                stridePx = stride, childBlocked = true, edgeBlocked = false,
                pageCount = 2, locked = false
            ).abort
        )
        assertTrue(
            resolveSiteDragFraction(
                dx = 80f, dy = 5f, touchSlop = slop, startPage = 0,
                stridePx = stride, childBlocked = false, edgeBlocked = true,
                pageCount = 2, locked = false
            ).abort
        )

        // 明确横滑：给出跟手 fraction，左划为正向下一页
        val left = resolveSiteDragFraction(
            dx = -200f, dy = 5f, touchSlop = slop, startPage = 0,
            stridePx = stride, childBlocked = false, edgeBlocked = false,
            pageCount = 2, locked = false
        )
        assertFalse(left.abort)
        assertNotNull(left.fraction)
        assertEquals(0.5f, left.fraction!!, 1e-4f)

        // 首站继续右划 / 末站继续左划都钳位在 0，不越界
        assertEquals(
            0f,
            resolveSiteDragFraction(
                dx = 80f, dy = 0f, touchSlop = slop, startPage = 0,
                stridePx = stride, childBlocked = false, edgeBlocked = false,
                pageCount = 2, locked = false
            ).fraction
        )
        assertEquals(
            0f,
            resolveSiteDragFraction(
                dx = -80f, dy = 0f, touchSlop = slop, startPage = 1,
                stridePx = stride, childBlocked = false, edgeBlocked = false,
                pageCount = 2, locked = false
            ).fraction
        )

        // 方向锁定后即便 dy 反超也不改判，避免手势中途被纵向分支抢走
        val locked = resolveSiteDragFraction(
            dx = -100f, dy = 90f, touchSlop = slop, startPage = 0,
            stridePx = stride, childBlocked = false, edgeBlocked = false,
            pageCount = 2, locked = true
        )
        assertFalse(locked.abort)
        assertNotNull(locked.fraction)

        // 锁定前若子级滚动容器已消费该事件，即使未命中 guard 也必须让出，避免双重滚动/误切站
        assertTrue(
            resolveSiteDragFraction(
                dx = -80f, dy = 5f, touchSlop = slop, startPage = 0,
                stridePx = stride, childBlocked = false, edgeBlocked = false,
                pageCount = 2, locked = false, consumed = true
            ).abort
        )
        // 锁定后自身消费标记不得反向中断当前切站手势
        val lockedConsumed = resolveSiteDragFraction(
            dx = -120f, dy = 5f, touchSlop = slop, startPage = 0,
            stridePx = stride, childBlocked = false, edgeBlocked = false,
            pageCount = 2, locked = true, consumed = true
        )
        assertFalse(lockedConsumed.abort)
        assertNotNull(lockedConsumed.fraction)
    }

    @Test
    fun shouldExcludeContinueWatchingFromSiteSwipe_protectsBeforeLayoutAndWhenScrollable() {
        // 刚打开/返回首页尚未完成首次布局时默认保护，避免首帧误判为不可滚动而切站
        assertTrue(
            shouldExcludeContinueWatchingFromSiteSwipe(
                totalItemsCount = 0,
                canScrollForward = false,
                canScrollBackward = false
            )
        )
        // 布局完成且确实不可滚动（如单条或大屏未铺满）时交还外层切站
        assertFalse(
            shouldExcludeContinueWatchingFromSiteSwipe(
                totalItemsCount = 1,
                canScrollForward = false,
                canScrollBackward = false
            )
        )
        assertTrue(
            shouldExcludeContinueWatchingFromSiteSwipe(
                totalItemsCount = 2,
                canScrollForward = true,
                canScrollBackward = false
            )
        )
        assertTrue(
            shouldExcludeContinueWatchingFromSiteSwipe(
                totalItemsCount = 2,
                canScrollForward = false,
                canScrollBackward = true
            )
        )
    }

    @Test
    fun computeSwitcherLensGeometry_clampsAndScalesWithLiftAndJelly() {
        val layout = DockLayout(
            slotCount = 2,
            widthPx = 92f,
            heightPx = 38f,
            horizontalPaddingPx = 3f
        )
        val baseWidth = layout.slotWidthPx // 43f

        // 静止态：无抬升、无果冻拉伸，基准缩放比应为 1
        val rest = computeSwitcherLensGeometry(
            layout = layout,
            centerX = layout.slotCenterX(0),
            baseWidthPx = baseWidth,
            baseVerticalPadPx = 3f,
            lift = 0f,
            maxOutsetPx = 4f,
            jellyScaleX = 1f,
            jellyScaleY = 1f
        )
        assertEquals(baseWidth, rest.width, 1e-4f)
        assertEquals(32f, rest.height, 1e-4f)
        assertEquals(3f, rest.left, 1e-4f)
        assertEquals(3f, rest.top, 1e-4f)
        assertEquals(0f, rest.lift, 1e-4f)

        // 越界中心点会被夹取到首末槽位，抬升与果冻拉伸会同步作用于宽高
        val lifted = computeSwitcherLensGeometry(
            layout = layout,
            centerX = 999f,
            baseWidthPx = baseWidth,
            baseVerticalPadPx = 3f,
            lift = 1.5f,
            maxOutsetPx = 4f,
            jellyScaleX = 1.1f,
            jellyScaleY = 0.9f
        )
        assertEquals(layout.maxCenterX, lifted.centerX, 1e-4f)
        assertEquals(1f, lifted.lift, 1e-4f)
        assertEquals((baseWidth + 8f) * 1.1f, lifted.width, 1e-4f)
        assertEquals((32f + 8f) * 0.9f, lifted.height, 1e-4f)
    }
}
