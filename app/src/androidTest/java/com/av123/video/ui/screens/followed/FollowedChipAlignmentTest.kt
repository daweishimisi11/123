package com.av123.video.ui.screens.followed

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.repository.FollowedActress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 胶囊名字区两行共用同一字号/字重，且每个胶囊占用相同的两行行槽并按真实渲染基线（FirstBaseline）对齐：
 * 第 1 行为英文/主名，第 2 行为精简日文/次要名（括号别名默认剥离）；
 * 无论汉字、假名、英文还是单语/双语，第 1 行基线、第 2 行基线及胶囊上下缘均严格齐平。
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
                            path = "/cn/actresses/bilingual-kanji",
                            name = "Yua Mikami",
                            japaneseName = "三上悠亜（鬼頭桃菜）"
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(BILINGUAL_KANJI_CHIP_TAG)
                    )
                    FollowedActressChip(
                        actress = FollowedActress(
                            path = "/cn/actresses/bilingual-kana",
                            name = "Eimi Fukada",
                            japaneseName = "深田えいみ"
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(BILINGUAL_KANA_CHIP_TAG)
                    )
                    FollowedActressChip(
                        actress = FollowedActress(
                            path = "/cn/actresses/bilingual-latin",
                            name = "MINAMO",
                            japaneseName = "Alice"
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(BILINGUAL_LATIN_CHIP_TAG)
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

        val bilingualKanji = composeRule.onNodeWithTag(BILINGUAL_KANJI_CHIP_TAG).fetchSemanticsNode().boundsInRoot
        val bilingualKana = composeRule.onNodeWithTag(BILINGUAL_KANA_CHIP_TAG).fetchSemanticsNode().boundsInRoot
        val bilingualLatin = composeRule.onNodeWithTag(BILINGUAL_LATIN_CHIP_TAG).fetchSemanticsNode().boundsInRoot
        val single = composeRule.onNodeWithTag(SINGLE_LANGUAGE_CHIP_TAG).fetchSemanticsNode().boundsInRoot
        val japanese = composeRule.onNodeWithTag(JAPANESE_ONLY_CHIP_TAG).fetchSemanticsNode().boundsInRoot

        listOf(bilingualKana, bilingualLatin, single, japanese).forEach { bounds ->
            assertEquals(bilingualKanji.top, bounds.top, 1f)
            assertEquals(bilingualKanji.bottom, bounds.bottom, 1f)
            assertEquals(bilingualKanji.height, bounds.height, 1f)
        }

        // 第 1 行（拉丁/日文混合）真实基线严格齐平
        val row1EnBaseline = composeRule.onNodeWithText("Yua Mikami", useUnmergedTree = true).firstBaselineInRoot()
        val row1KanaChipEnBaseline = composeRule.onNodeWithText("Eimi Fukada", useUnmergedTree = true).firstBaselineInRoot()
        val row1SingleBaseline = composeRule.onNodeWithText("Solo Name", useUnmergedTree = true).firstBaselineInRoot()
        val row1JaOnlyBaseline = composeRule.onNodeWithText("日本語のみ", useUnmergedTree = true).firstBaselineInRoot()
        assertEquals(row1EnBaseline, row1KanaChipEnBaseline, 1f)
        assertEquals(row1EnBaseline, row1SingleBaseline, 1f)
        assertEquals(row1EnBaseline, row1JaOnlyBaseline, 1f)

        // 第 2 行（纯汉字 / 汉字+假名 / 拉丁次要名）真实基线严格齐平，且位于第 1 行下方
        val row2KanjiBaseline = composeRule.onNodeWithText("三上悠亜", useUnmergedTree = true).firstBaselineInRoot()
        val row2KanaBaseline = composeRule.onNodeWithText("深田えいみ", useUnmergedTree = true).firstBaselineInRoot()
        val row2LatinBaseline = composeRule.onNodeWithText("Alice", useUnmergedTree = true).firstBaselineInRoot()
        assertEquals(row2KanjiBaseline, row2KanaBaseline, 1f)
        assertEquals(row2KanjiBaseline, row2LatinBaseline, 1f)
        assertTrue(row2KanjiBaseline > row1EnBaseline)
    }

    private fun SemanticsNodeInteraction.firstBaselineInRoot(): Float {
        val node = fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config[SemanticsActions.GetTextLayoutResult].action
            ?: error("Text node missing GetTextLayoutResult action")
        assertTrue(action(results))
        // 用未裁剪的 positionInRoot，避免文字上沿超出固定行槽时 boundsInRoot 被裁剪导致基线算偏
        return node.positionInRoot.y + results.first().firstBaseline
    }

    private companion object {
        const val BILINGUAL_KANJI_CHIP_TAG = "followed-chip-bilingual-kanji"
        const val BILINGUAL_KANA_CHIP_TAG = "followed-chip-bilingual-kana"
        const val BILINGUAL_LATIN_CHIP_TAG = "followed-chip-bilingual-latin"
        const val SINGLE_LANGUAGE_CHIP_TAG = "followed-chip-single"
        const val JAPANESE_ONLY_CHIP_TAG = "followed-chip-japanese"
    }
}
