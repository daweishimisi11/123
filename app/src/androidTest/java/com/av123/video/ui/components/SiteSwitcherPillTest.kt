package com.av123.video.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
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

        val node123 = composeRule.onNodeWithContentDescription("123")
        val nodeLtx = composeRule.onNodeWithContentDescription("LTX")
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
                            .excludeFromSiteSwipe(guard, canScroll = { true })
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
        composeRule.onNodeWithTag("protected_row").performTouchInput { swipeLeft(startX = width * 0.75f, endX = width * 0.25f) }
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
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeRight(startX = width * 0.25f, endX = width * 0.75f) }
        composeRule.waitForIdle()
        assertEquals(DEFAULT_SITE_ID, latestSite)

        // 在 123 时左划切到 LTX
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeLeft(startX = width * 0.75f, endX = width * 0.25f) }
        composeRule.waitForIdle()
        assertEquals(LTXJAV_SITE_ID, latestSite)

        // 在 LTX 时左划不应循环到 123
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeLeft(startX = width * 0.75f, endX = width * 0.25f) }
        composeRule.waitForIdle()
        assertEquals(LTXJAV_SITE_ID, latestSite)

        // 在 LTX 时右划切回 123
        composeRule.onNodeWithTag("swipe_body").performTouchInput { swipeRight(startX = width * 0.25f, endX = width * 0.75f) }
        composeRule.waitForIdle()
        assertEquals(DEFAULT_SITE_ID, latestSite)
    }

    @Test
    fun siteSwitcherPill_supportsContinuousSelectionFractionWithoutBreakingSelectionSemantics() {
        composeRule.setContent {
            MaterialTheme {
                SiteSwitcherPill(
                    sites = testSites,
                    activeSiteId = DEFAULT_SITE_ID,
                    onSelectSite = {},
                    selectionFraction = 0.5f
                )
            }
        }
        composeRule.onNodeWithContentDescription("123").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithContentDescription("LTX").assertIsDisplayed().assertIsNotSelected()
    }

    @Test
    fun siteHorizontalPager_switchesSmoothlyViaSwipeAndPillAndRespectsGuards() {
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            val pagerState = rememberSitePagerState(testSites, activeSite)
            MaterialTheme {
                Column(modifier = Modifier.size(width = 360.dp, height = 480.dp)) {
                    SiteSwitcherPill(
                        sites = testSites,
                        activeSiteId = activeSite,
                        onSelectSite = { activeSite = it },
                        selectionFraction = sitePagerSelectionFraction(pagerState, testSites.size)
                    )
                    SiteHorizontalPager(
                        sites = testSites,
                        activeSiteId = activeSite,
                        onSwitchSite = { activeSite = it },
                        pagerState = pagerState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("site_pager")
                    ) { site, guard ->
                        Column(modifier = Modifier.fillMaxSize()) {
                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .excludeFromSiteSwipe(guard, canScroll = { true })
                                    .testTag("protected_row_${site.id}"),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items((1..4).toList()) { idx ->
                                    Text("Chip ${site.id} $idx")
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("pager_body_${site.id}")
                            ) {
                                Text("Page ${site.id}")
                            }
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithText("Page $DEFAULT_SITE_ID").assertIsDisplayed()

        // 受保护横向滚动区（即便条目未满屏可滚动）左划不应切站
        composeRule.onNodeWithTag("protected_row_$DEFAULT_SITE_ID").performTouchInput { swipeLeft(startX = width * 0.75f, endX = width * 0.25f) }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("123").assertIsSelected()

        // 左边缘 (<36dp) 向右拖不应触发切站
        composeRule.onNodeWithTag("site_pager").performTouchInput {
            down(Offset(10f, height * 0.7f))
            moveBy(Offset(width * 0.6f, 0f))
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("123").assertIsSelected()

        // 主体区左划切换至 LTX
        composeRule.onNodeWithTag("pager_body_$DEFAULT_SITE_ID").performTouchInput { swipeLeft(startX = width * 0.75f, endX = width * 0.25f) }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("LTX").assertIsSelected()
        composeRule.onNodeWithText("Page $LTXJAV_SITE_ID").assertIsDisplayed()

        // 点击胶囊切回 123，Pager 同步滑回
        composeRule.onNodeWithContentDescription("123").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("123").assertIsSelected()
        composeRule.onNodeWithText("Page $DEFAULT_SITE_ID").assertIsDisplayed()
    }

    @Test
    fun siteHorizontalPager_verticalDragScrollsListWithoutSwitchingSite() {
        var latestSite = DEFAULT_SITE_ID
        lateinit var listState: LazyListState
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            val pagerState = rememberSitePagerState(testSites, activeSite)
            val state = rememberLazyListState()
            listState = state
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
                        .testTag("vertical_site_pager")
                ) { site, _ ->
                    LazyColumn(
                        state = state,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("vertical_list_${site.id}")
                    ) {
                        items((1..40).toList()) { idx ->
                            Text(
                                text = "Row $idx",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(80.dp)
                                    .testTag("row_${site.id}_$idx")
                            )
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("vertical_list_$DEFAULT_SITE_ID").performTouchInput {
            swipeUp(startY = height * 0.85f, endY = height * 0.15f)
        }
        composeRule.waitForIdle()

        assertTrue("纵向滑动必须真正滚动列表", listState.firstVisibleItemIndex > 0)
        assertEquals("纵向滑动不得切站", DEFAULT_SITE_ID, latestSite)
    }

    @Test
    fun siteHorizontalPager_yieldsToConsumedChildLazyRowEvenWithoutExcludeGuard() {
        var latestSite = DEFAULT_SITE_ID
        lateinit var rowState: LazyListState
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            val pagerState = rememberSitePagerState(testSites, activeSite)
            MaterialTheme {
                SiteHorizontalPager(
                    sites = testSites,
                    activeSiteId = activeSite,
                    onSwitchSite = {
                        activeSite = it
                        latestSite = it
                    },
                    pagerState = pagerState,
                    modifier = Modifier.size(width = 360.dp, height = 480.dp)
                ) { site, _ ->
                    val pageRowState = rememberLazyListState()
                    if (site.id == DEFAULT_SITE_ID) {
                        rowState = pageRowState
                    }
                    // 故意不挂 excludeFromSiteSwipe，模拟首帧未命中守卫的竞态场景
                    LazyRow(
                        state = pageRowState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(80.dp)
                            .testTag("unguarded_row_${site.id}"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items((1..12).toList()) { idx ->
                            Box(modifier = Modifier.size(width = 160.dp, height = 64.dp)) {
                                Text("Card $idx")
                            }
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("unguarded_row_$DEFAULT_SITE_ID").performTouchInput {
            swipeLeft(startX = width * 0.75f, endX = width * 0.25f)
        }
        composeRule.waitForIdle()

        assertTrue(
            "横滑应先由子级 LazyRow 滚动",
            rowState.firstVisibleItemIndex > 0 || rowState.firstVisibleItemScrollOffset > 0
        )
        assertEquals("子级已消费横滑时不得触发外层切站", DEFAULT_SITE_ID, latestSite)
    }

    @Test
    fun siteHorizontalPager_diagonalHorizontalSwipeOverVerticalListSwitchesSiteAndSettles() {
        var latestSite = DEFAULT_SITE_ID
        lateinit var listState: LazyListState
        lateinit var pagerStateRef: androidx.compose.foundation.pager.PagerState
        composeRule.setContent {
            var activeSite by remember { mutableStateOf(DEFAULT_SITE_ID) }
            val pagerState = rememberSitePagerState(testSites, activeSite)
            pagerStateRef = pagerState
            val state = rememberLazyListState()
            listState = state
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
                        .testTag("diagonal_site_pager")
                ) { site, _ ->
                    LazyColumn(
                        state = state,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("diagonal_list_${site.id}")
                    ) {
                        items((1..40).toList()) { idx ->
                            Text(
                                text = "Row $idx",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(80.dp)
                            )
                        }
                    }
                }
            }
        }

        // 模拟单手拇指带轻微纵向弧度的横滑（纵向超过单轴 touchSlop，但仍明确横向主导）
        composeRule.onNodeWithTag("diagonal_list_$DEFAULT_SITE_ID").performTouchInput {
            swipe(
                start = Offset(width * 0.8f, height * 0.7f),
                end = Offset(width * 0.2f, height * 0.7f + 80f),
                durationMillis = 180
            )
        }
        composeRule.waitForIdle()

        assertEquals("斜向横滑应切换站点", LTXJAV_SITE_ID, latestSite)
        assertEquals("切站落定后不得半路卡住", 1, pagerStateRef.currentPage)
        assertEquals("切站落定后页偏移必须归零", 0f, pagerStateRef.currentPageOffsetFraction, 0.001f)
        assertEquals("被接管的横滑不得带动列表纵滚", 0, listState.firstVisibleItemIndex)
    }
}
