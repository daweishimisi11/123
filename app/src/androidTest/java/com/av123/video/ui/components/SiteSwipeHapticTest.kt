package com.av123.video.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 切站触感必须「跟手」：
 * - 越过判定点的那一刻就震（早于落定回调），而不是等吸附动画结束才震
 * - 每次手势只震一次，未越过阈值不震
 * - 点击胶囊走 `SiteSwitcherPill` 自己的 tick，Pager 的程序化滚动不得重复震
 */
@RunWith(AndroidJUnit4::class)
class SiteSwipeHapticTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testSites = listOf(
        JsoupSiteConfig(id = DEFAULT_SITE_ID, displayName = "123av", shortBadge = "123av"),
        JsoupSiteConfig(id = LTXJAV_SITE_ID, displayName = "LtxJav", shortBadge = "LTX")
    )

    private class RecordingHapticFeedback : HapticFeedback {
        var calls = 0
        var lastCallAtNanos = 0L

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            calls += 1
            lastCallAtNanos = System.nanoTime()
        }
    }

    @Test
    fun siteHorizontalPager_ticksOnceBeforeSettleWhenDraggingToNextSite() {
        val haptics = RecordingHapticFeedback()
        var latestSite = DEFAULT_SITE_ID
        var switchAtNanos = 0L
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            val pagerState = rememberSitePagerState(testSites, activeSite)
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                MaterialTheme {
                    SiteHorizontalPager(
                        sites = testSites,
                        activeSiteId = activeSite,
                        onSwitchSite = {
                            activeSite = it
                            latestSite = it
                            switchAtNanos = System.nanoTime()
                        },
                        pagerState = pagerState,
                        modifier = Modifier
                            .size(width = 360.dp, height = 480.dp)
                            .testTag("site_pager")
                    ) { site, _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("pager_body_${site.id}")
                        )
                    }
                }
            }
        }

        // 从 75% 屏宽处起手：避开左右各 36dp 的系统手势边缘保护
        composeRule.onNodeWithTag("pager_body_$DEFAULT_SITE_ID").performTouchInput {
            swipeLeft(startX = width * 0.75f, endX = width * 0.25f)
        }
        composeRule.waitForIdle()

        assertEquals("ticks=${haptics.calls}", LTXJAV_SITE_ID, latestSite)
        assertEquals("一次手势只震一次", 1, haptics.calls)
        assertTrue(
            "触感必须早于落定回调（跟手），实际 tick=${haptics.lastCallAtNanos} switch=$switchAtNanos",
            haptics.lastCallAtNanos <= switchAtNanos
        )
    }

    @Test
    fun siteHorizontalSwipe_ticksAtThresholdCrossingAndIgnoresShortDrag() {
        val haptics = RecordingHapticFeedback()
        var latestSite = DEFAULT_SITE_ID
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                MaterialTheme {
                    Box(
                        modifier = Modifier
                            .size(width = 360.dp, height = 400.dp)
                            .testTag("swipe_body")
                            .siteHorizontalSwipe(
                                sites = testSites,
                                activeSiteId = activeSite,
                                onSwitchSite = {
                                    activeSite = it
                                    latestSite = it
                                }
                            )
                    )
                }
            }
        }

        // 位移 36dp：未达 72dp 阈值 → 不震也不切站
        composeRule.onNodeWithTag("swipe_body").performTouchInput {
            down(center)
            moveBy(Offset(-width * 0.1f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(DEFAULT_SITE_ID, latestSite)
        assertEquals("未越过阈值不应震动", 0, haptics.calls)

        // 位移 60% 屏宽：越过阈值 → 拖动中震一次并切站
        composeRule.onNodeWithTag("swipe_body").performTouchInput {
            down(center)
            moveBy(Offset(-width * 0.6f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(LTXJAV_SITE_ID, latestSite)
        assertEquals("越过阈值只震一次", 1, haptics.calls)
    }
}
