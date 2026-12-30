package com.av123.video.ui.screens.channels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.ui.screens.detail.resolveDetailTextMetrics
import com.av123.video.ui.components.InWindowOverlayHost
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
    fun actressHeroCard_displaysEnglishAndNormalizedJapaneseNamesSeparately() {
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

        composeRule.onNodeWithText("Miu Shiramine").assertIsDisplayed()
        composeRule.onNodeWithText("白峰ミウ").assertIsDisplayed()
        composeRule.onNodeWithText("Miu Shiramine (白峰ミウ)").assertDoesNotExist()
    }

    @Test
    fun actressHeroCard_usesCompact84dpAvatarAndEnlargedBilingualTypographyWithoutEllipsis() {
        val profile = ActressProfile(
            name = "Very Long Actress Name Example",
            japaneseName = "とても長い女優名サンプルテスト"
        )
        var expectedPrimaryFontSp = 0f

        composeRule.setContent {
            val configuration = LocalConfiguration.current
            expectedPrimaryFontSp = (
                resolveDetailTextMetrics(
                    screenWidthDp = configuration.screenWidthDp,
                    isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                ).videoTitleFontSp + 1f
            ).coerceIn(16.5f, 17.5f)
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

        composeRule.onNodeWithTag("actress_hero_avatar")
            .assertIsDisplayed()
            .assertWidthIsEqualTo(84.dp)
            .assertHeightIsEqualTo(84.dp)

        val englishNode = composeRule.onNodeWithText("Very Long Actress Name Example")
        englishNode.assertIsDisplayed()
        val englishLayouts = mutableListOf<TextLayoutResult>()
        val getEnglishLayout = englishNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(getEnglishLayout.action?.invoke(englishLayouts) == true)
        assertEquals(1, englishLayouts.size)
        assertFalse(englishLayouts.first().hasVisualOverflow)
        val actualPrimaryFontSp = englishLayouts.first().layoutInput.style.fontSize.value
        assertEquals(expectedPrimaryFontSp, actualPrimaryFontSp, 0.01f)
        assertTrue(actualPrimaryFontSp in 16.5f..17.5f)

        val japaneseNode = composeRule.onNodeWithText("とても長い女優名サンプルテスト")
        japaneseNode.assertIsDisplayed()
        val japaneseLayouts = mutableListOf<TextLayoutResult>()
        val getJapaneseLayout = japaneseNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(getJapaneseLayout.action?.invoke(japaneseLayouts) == true)
        assertEquals(1, japaneseLayouts.size)
        assertFalse(japaneseLayouts.first().hasVisualOverflow)
        assertEquals(16f, japaneseLayouts.first().layoutInput.style.fontSize.value, 0.01f)
    }

    @Test
    fun actressHeroCard_longPressCopiesEnglishAndJapaneseIndependentlyWithoutDialog() {
        val copied = mutableListOf<String>()
        val profile = ActressProfile(
            name = "Miu Shiramine",
            japaneseName = "白峰ミウ"
        )

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(320.dp)) {
                    ActressHeroCard(
                        profile = profile,
                        isFollowed = false,
                        followEnabled = false,
                        onToggleFollow = {},
                        onCopyName = { copied.add(it) }
                    )
                }
            }
        }

        composeRule.onNodeWithText("Miu Shiramine").performTouchInput { longClick() }
        assertEquals(listOf("Miu Shiramine"), copied)
        composeRule.onNodeWithText("选择要复制的名称").assertDoesNotExist()

        composeRule.onNodeWithText("白峰ミウ").performTouchInput { longClick() }
        assertEquals(listOf("Miu Shiramine", "白峰ミウ"), copied)
        composeRule.onNodeWithText("选择要复制的名称").assertDoesNotExist()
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
                InWindowOverlayHost {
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
        }

        composeRule.onNodeWithText("鬼頭桃菜", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("更多操作").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("从链接截取头像").assertIsDisplayed()
        composeRule.onNodeWithText("恢复默认头像").assertIsDisplayed()
        composeRule.onNodeWithText("关联 LTX 主页").assertIsDisplayed()
        composeRule.onNodeWithText("从 TPDB 拉取资料").assertIsDisplayed().performClick()
        assertTrue(tpdbClicked)
        assertFalse(customAvatarClicked)
    }

    @Test
    fun actressHeroCard_hidesFollowersColumnForLtxWhenBlankAndShowsWhenPresent() {
        val ltxWithoutFollowers = ActressProfile(
            name = "Remu Suzumori",
            meta = "Height: 160 cm · Measurements: B87-W58-H85",
            videos = "142",
            views = "98.4K",
            followers = "",
            debut = "2019-04",
            siteId = LTXJAV_SITE_ID
        )

        composeRule.setContent {
            MaterialTheme {
                ActressHeroCard(
                    profile = ltxWithoutFollowers,
                    isFollowed = false,
                    followEnabled = true,
                    onToggleFollow = {}
                )
            }
        }

        composeRule.onNodeWithText("Measurements: B87-W58-H85").assertIsDisplayed()
        composeRule.onNodeWithText("2019-04").assertIsDisplayed()
        composeRule.onNodeWithText("视频").assertIsDisplayed()
        composeRule.onNodeWithText("观看").assertIsDisplayed()
        composeRule.onNodeWithText("出道").assertIsDisplayed()
        composeRule.onNodeWithText("关注者").assertDoesNotExist()
    }
}
