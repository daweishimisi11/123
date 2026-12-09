package com.av123.video.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SiteSwitcherPillTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testSites = listOf(
        JsoupSiteConfig(id = DEFAULT_SITE_ID, displayName = "123av", shortBadge = "123av"),
        JsoupSiteConfig(id = LTXJAV_SITE_ID, displayName = "LtxJav", shortBadge = "LTX")
    )

    @Test
    fun siteSwitcherPill_displays123AndLtxWithEqualWidthAndSwitchesOnClick() {
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            MaterialTheme {
                SiteSwitcherPill(
                    sites = testSites,
                    activeSiteId = activeSite,
                    onSelectSite = { activeSite = it }
                )
            }
        }

        val node123 = composeRule.onNodeWithText("123")
        val nodeLtx = composeRule.onNodeWithText("LTX")
        node123.assertIsDisplayed()
        nodeLtx.assertIsDisplayed()
        composeRule.onNodeWithText("123av").assertDoesNotExist()

        val bounds123 = node123.fetchSemanticsNode().boundsInRoot
        val boundsLtx = nodeLtx.fetchSemanticsNode().boundsInRoot
        assertEquals(bounds123.width, boundsLtx.width, 1f)

        node123.assertIsSelected()
        nodeLtx.assertIsNotSelected()

        nodeLtx.performClick()
        composeRule.waitForIdle()

        nodeLtx.assertIsSelected()
        node123.assertIsNotSelected()
    }

    @Test
    fun siteHorizontalSwipe_switchesNonLoopingAndIgnoresEdgesAndProtectedChildren() {
        var latestSite = DEFAULT_SITE_ID
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            val guard = remember { SiteSwipeGestureGuard() }
            MaterialTheme {
                Column(
                    modifier = Modifier
                        .size(width = 360.dp, height = 400.dp)
                        .testTag("swipe_container")
                        .siteHorizontalSwipe(
                            sites = testSites,
                            activeSiteId = activeSite,
                            onSwitchSite = {
                                activeSite = it
                                latestSite = it
                            },
                            guard = guard
                        )
                ) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .excludeFromSiteSwipe(guard)
                            .testTag("protected_row")
                    ) {
                        items((1..10).toList()) { idx ->
                            Text("Item $idx")
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("swipe_body")
                    )
                }
            }
        }

        // 受保护横向滚动区内左划不应触发切站
        composeRule.onNodeWithTag("protected_row").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(DEFAULT_SITE_ID, latestSite)

        // 从屏幕左边缘 (<36dp) 起划不应触发切站
        composeRule.onNodeWithTag("swipe_container").performTouchInput {
            down(Offset(10f, height * 0.7f))
            moveBy(Offset(width * 0.6f, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(DEFAULT_SITE_ID, latestSite)

        // 在 123 时右划不应循环到 LTX
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals(DEFAULT_SITE_ID, latestSite)

        // 在 123 时左划切到 LTX
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(LTXJAV_SITE_ID, latestSite)

        // 在 LTX 时左划不应循环到 123
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(LTXJAV_SITE_ID, latestSite)

        // 在 LTX 时右划切回 123
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals(DEFAULT_SITE_ID, latestSite)
    }
}
