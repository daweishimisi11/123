package com.av123.video.ui.screens.followed

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.repository.FollowedActress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 胶囊名字区两行共用同一字号/行距，且每个胶囊都占用相同的两行行槽并顶部对齐：
 * 第 1 行为英文/主名，第 2 行为精简日文名（括号别名默认剥离）；无论单语还是双语，第 1 行与胶囊下缘严格齐平。
 */
@RunWith(AndroidJUnit4::class)
class FollowedChipAlignmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bilingualAndSingleLanguageChipsShareRowBaselines() {
        composeRule.setContent {
            MaterialTheme {
                Row(modifier = Modifier.padding(8.dp)) {
                    FollowedActressChip(
                        actress = FollowedActress(
                            path = "/cn/actresses/bilingual",
                            name = "Yua Mikami",
                            japaneseName = "三上悠亜（鬼頭桃菜）"
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(BILINGUAL_CHIP_TAG)
                    )
                    FollowedActressChip(
                        actress = FollowedActress(
                            path = "/cn/actresses/single",
                            name = "Solo Name",
                            japaneseName = ""
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(SINGLE_LANGUAGE_CHIP_TAG)
                    )
                    FollowedActressChip(
                        actress = FollowedActress(
                            path = "/cn/actresses/japanese",
                            name = "",
                            japaneseName = "日本語のみ"
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(JAPANESE_ONLY_CHIP_TAG)
                    )
                }
            }
        }

        val bilingual = composeRule.onNodeWithTag(BILINGUAL_CHIP_TAG).fetchSemanticsNode().boundsInRoot
        val single = composeRule.onNodeWithTag(SINGLE_LANGUAGE_CHIP_TAG).fetchSemanticsNode().boundsInRoot
        val japanese = composeRule.onNodeWithTag(JAPANESE_ONLY_CHIP_TAG).fetchSemanticsNode().boundsInRoot

        assertEquals(bilingual.top, single.top, 1f)
        assertEquals(bilingual.bottom, single.bottom, 1f)
        assertEquals(bilingual.height, single.height, 1f)
        assertEquals(bilingual.bottom, japanese.bottom, 1f)

        // 第一行均为英文/主名，顶部严格齐平
        val enBounds = composeRule.onNodeWithText("Yua Mikami").fetchSemanticsNode().boundsInRoot
        val singleBounds = composeRule.onNodeWithText("Solo Name").fetchSemanticsNode().boundsInRoot
        val jaOnlyBounds = composeRule.onNodeWithText("日本語のみ").fetchSemanticsNode().boundsInRoot
        assertEquals(enBounds.top, singleBounds.top, 1f)
        assertEquals(enBounds.top, jaOnlyBounds.top, 1f)
        assertEquals(enBounds.bottom, singleBounds.bottom, 1f)
        assertEquals(enBounds.height, singleBounds.height, 1f)

        // 第二行为剥离括号别名后的日文名，位于第一行下方
        val jaBounds = composeRule.onNodeWithText("三上悠亜").fetchSemanticsNode().boundsInRoot
        assertTrue(jaBounds.top >= enBounds.bottom - 1f)
    }

    private companion object {
        const val BILINGUAL_CHIP_TAG = "followed-chip-bilingual"
        const val SINGLE_LANGUAGE_CHIP_TAG = "followed-chip-single"
        const val JAPANESE_ONLY_CHIP_TAG = "followed-chip-japanese"
    }
}
