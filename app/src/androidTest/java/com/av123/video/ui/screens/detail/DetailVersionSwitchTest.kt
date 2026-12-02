package com.av123.video.ui.screens.detail

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.playback.EpisodeCoverageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DetailVersionSwitchTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun versionSwitchButton_displaysLabelAndDispatchesTarget() {
        var clicked: VideoVersionLink? = null
        val target = VideoVersionLink(
            videoId = "ipx-589-uncensored-leaked",
            label = "123无码",
            path = "/cn/v/ipx-589-uncensored-leaked"
        )

        composeRule.setContent {
            MaterialTheme {
                DetailVersionSwitchButton(
                    version = target,
                    onClick = { clicked = target }
                )
            }
        }

        composeRule.onNodeWithText("123无码").assertIsDisplayed().performClick()
        assertEquals(target, clicked)
    }

    @Test
    fun versionSwitchButton_displaysLtxSemanticLabel() {
        var clicked: VideoVersionLink? = null
        val ltxTarget = VideoVersionLink(
            videoId = "fc2-ppv-4025269",
            label = "LTX",
            path = "/video/fc2-ppv-4025269",
            siteId = "ltxjav"
        )

        composeRule.setContent {
            MaterialTheme {
                DetailVersionSwitchButton(
                    version = ltxTarget,
                    onClick = { clicked = ltxTarget }
                )
            }
        }

        composeRule.onNodeWithText("LTX").assertIsDisplayed().performClick()
        assertEquals(ltxTarget, clicked)
    }

    @Test
    fun actionRow_rendersThreePrimaryButtonsAndSecondRowVersionsWithoutTitle() {
        var favoriteClicked = false
        var pinClicked = false
        var offlineClicked = false
        var switchedVersion: VideoVersionLink? = null
        val versions = listOf(
            VideoVersionLink(videoId = "snos-461", label = "123有码", path = "/cn/v/snos-461"),
            VideoVersionLink(
                videoId = "snos-461-uncensored-leaked",
                label = "123无码",
                path = "/cn/v/snos-461-uncensored-leaked"
            ),
            VideoVersionLink(
                videoId = "snos-461",
                label = "LTX",
                path = "/video/snos-461",
                siteId = "ltxjav"
            )
        )

        composeRule.setContent {
            MaterialTheme {
                DetailCacheActionRow(
                    isFavorite = false,
                    onToggleFavorite = { favoriteClicked = true },
                    isPinned = false,
                    coverage = EpisodeCoverageInfo(),
                    offlineTask = null,
                    onTogglePin = { pinClicked = true },
                    onOpenOfflineSheet = { offlineClicked = true },
                    alternateVersions = versions,
                    onSwitchVersion = { switchedVersion = it }
                )
            }
        }

        composeRule.onNodeWithText("切换版本").assertDoesNotExist()
        composeRule.onNodeWithText("收藏").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("锁定").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("离线").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("123有码").assertIsDisplayed()
        composeRule.onNodeWithText("123无码").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("LTX").assertIsDisplayed()

        assertTrue(favoriteClicked)
        assertTrue(pinClicked)
        assertTrue(offlineClicked)
        assertEquals("123无码", switchedVersion?.label)
    }
}
