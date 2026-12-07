package com.av123.video.ui.screens.channels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.ActressProfile
import com.av123.video.ui.screens.detail.resolveDetailTextMetrics
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ActressHeroCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun actressHeroCard_omitsTopRightFollowersLabelCapsuleAndUsesBottomFollowButton() {
        var toggled = false
        val profile = ActressProfile(
            name = "超长测试演员名字用于确认不会被右侧胶囊挤占",
            videos = "320",
            views = "1.2M",
            followers = "16,291",
            debut = "2020",
            followersLabel = "16.3K"
        )

        composeRule.setContent {
            MaterialTheme {
                ActressHeroCard(
                    profile = profile,
                    isFollowed = false,
                    followEnabled = true,
                    onToggleFollow = { toggled = true }
                )
            }
        }

        composeRule.onNodeWithText("超长测试演员名字用于确认不会被右侧胶囊挤占").assertIsDisplayed()
        composeRule.onNodeWithText("16,291").assertIsDisplayed()
        composeRule.onNodeWithText("16.3K").assertDoesNotExist()
        composeRule.onNodeWithText("关注").assertIsDisplayed().performClick()
        assertTrue(toggled)
    }

    @Test
    fun actressHeroCard_appendsJapaneseNameAfterEnglishName() {
        val profile = ActressProfile(
            name = "Miu Shiramine",
            japaneseName = "白峰ﾐｳ"
        )

        composeRule.setContent {
            MaterialTheme {
                ActressHeroCard(
                    profile = profile,
                    isFollowed = false,
                    followEnabled = false,
                    onToggleFollow = {}
                )
            }
        }

        composeRule.onNodeWithText("Miu Shiramine (白峰ミウ)").assertIsDisplayed()
    }

    @Test
    fun actressHeroCard_longBilingualNameUsesDetailTitleSizeWithoutEllipsis() {
        val profile = ActressProfile(
            name = "Very Long Actress Name Example",
            japaneseName = "とても長い女優名サンプルテスト"
        )
        var expectedFontSp = 0f

        composeRule.setContent {
            val configuration = LocalConfiguration.current
            expectedFontSp = resolveDetailTextMetrics(
                screenWidthDp = configuration.screenWidthDp,
                isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            ).videoTitleFontSp
            MaterialTheme {
                Box(modifier = Modifier.width(320.dp)) {
                    ActressHeroCard(
                        profile = profile,
                        isFollowed = false,
                        followEnabled = false,
                        onToggleFollow = {}
                    )
                }
            }
        }

        val node = composeRule.onNodeWithText("Very Long Actress Name Example (とても長い女優名サンプルテスト)")
        node.assertIsDisplayed()

        val layouts = mutableListOf<TextLayoutResult>()
        val getTextLayout = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(getTextLayout.action?.invoke(layouts) == true)
        assertEquals(1, layouts.size)
        assertFalse(layouts.first().hasVisualOverflow)
        assertEquals(expectedFontSp, layouts.first().layoutInput.style.fontSize.value, 0.01f)
    }

    @Test
    fun actressHeroCard_rendersCrossSiteSwitchPillAndTriggersCallback() {
        var switched = false
        val profile = ActressProfile(
            name = "Hibiki Otsuki",
            japaneseName = "大槻ひびき",
            siteId = "123av"
        )

        composeRule.setContent {
            MaterialTheme {
                ActressHeroCard(
                    profile = profile,
                    isFollowed = false,
                    followEnabled = true,
                    onToggleFollow = {},
                    peerSiteLabel = "LTX",
                    onSwitchPeerSite = { switched = true }
                )
            }
        }

        composeRule.onNodeWithText("在 LTX 查看").assertIsDisplayed().performClick()
        assertTrue(switched)
    }

    @Test
    fun actressHeroCard_rendersMoreMenuAliasesAndExpandableBio() {
        var customAvatarClicked = false
        var tpdbClicked = false
        val profile = ActressProfile(
            name = "Yua Mikami",
            japaneseName = "三上悠亜",
            aliases = listOf("鬼頭桃菜"),
            bio = "第一行个人简介内容用于测试两行折叠展示效果以及点击展开收起交互逻辑，这段文字刻意写得比较长确保在窄屏下触发超过两行的折叠截断。",
            hasCustomAvatar = true,
            hasTpdbEnrichment = false
        )

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(320.dp)) {
                    ActressHeroCard(
                        profile = profile,
                        isFollowed = false,
                        followEnabled = true,
                        onToggleFollow = {},
                        tpdbEnabled = true,
                        targetPeerSiteLabel = "LTX",
                        onOpenCustomAvatar = { customAvatarClicked = true },
                        onRestoreDefaultAvatar = {},
                        onOpenBindPeer = {},
                        onOpenTpdbMatch = { tpdbClicked = true }
                    )
                }
            }
        }

        composeRule.onNodeWithText("鬼頭桃菜").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("更多操作").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("替换头像链接").assertIsDisplayed()
        composeRule.onNodeWithText("恢复默认头像").assertIsDisplayed()
        composeRule.onNodeWithText("关联 LTX 主页").assertIsDisplayed()
        composeRule.onNodeWithText("从 TPDB 拉取资料").assertIsDisplayed().performClick()
        assertTrue(tpdbClicked)
        assertFalse(customAvatarClicked)
    }
}
