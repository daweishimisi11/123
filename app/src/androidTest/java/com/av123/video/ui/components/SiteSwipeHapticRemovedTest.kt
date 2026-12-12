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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 切站不再震动：两条生产/测试路径都必须零触感调用。
 * 通过包装 [LocalHapticFeedback] 注入记录型 fake 来统计 `performHapticFeedback` 次数。
 */
@RunWith(AndroidJUnit4::class)
class SiteSwipeHapticRemovedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testSites = listOf(
        JsoupSiteConfig(id = DEFAULT_SITE_ID, displayName = "123av", shortBadge = "123av"),
        JsoupSiteConfig(id = LTXJAV_SITE_ID, displayName = "LtxJav", shortBadge = "LTX")
    )

    private class RecordingHapticFeedback : HapticFeedback {
        var calls = 0

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            calls += 1
        }
    }

    @Test
    fun siteHorizontalPager_settlingOnNewSiteDoesNotVibrate() {
        val haptics = RecordingHapticFeedback()
        var latestSite = DEFAULT_SITE_ID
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

        composeRule.onNodeWithTag("pager_body_$DEFAULT_SITE_ID").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        assertEquals(LTXJAV_SITE_ID, latestSite)
        assertEquals("切站落定后不应有任何震动", 0, haptics.calls)
    }

    @Test
    fun siteHorizontalSwipe_thresholdSwitchDoesNotVibrate() {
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

        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        assertEquals(LTXJAV_SITE_ID, latestSite)
        assertEquals("阈值滑动切站不应有任何震动", 0, haptics.calls)
    }
}
