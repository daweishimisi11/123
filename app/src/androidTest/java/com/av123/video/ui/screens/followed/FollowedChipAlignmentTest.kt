package com.av123.video.ui.screens.followed

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.repository.FollowedActress
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 胶囊名字区固定 2 行高 + 顶部对齐：
 * 同一屏内单语胶囊与双语胶囊的下缘必须严格齐平。
 */
@RunWith(AndroidJUnit4::class)
class FollowedChipAlignmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bilingualAndSingleLanguageChipsShareTheSameBottomEdge() {
        composeRule.setContent {
            MaterialTheme {
                Row(modifier = Modifier.padding(8.dp)) {
                    FollowedActressChip(
                        actress = FollowedActress(
                            path = "/cn/actresses/bilingual",
                            name = "Yua Mikami",
                            japaneseName = "三上悠亜"
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(BILINGUAL_CHIP_TAG)
                    )
                    FollowedActressChip(
                        actress = FollowedActress(
                            path = "/cn/actresses/single",
                            name = "Yua Mikami",
                            japaneseName = ""
                        ),
                        dimmed = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier.testTag(SINGLE_LANGUAGE_CHIP_TAG)
                    )
                }
            }
        }

        val bilingual = composeRule.onNodeWithTag(BILINGUAL_CHIP_TAG).fetchSemanticsNode().boundsInRoot
        val single = composeRule.onNodeWithTag(SINGLE_LANGUAGE_CHIP_TAG).fetchSemanticsNode().boundsInRoot

        assertEquals(bilingual.top, single.top, 1f)
        assertEquals(bilingual.bottom, single.bottom, 1f)
        assertEquals(bilingual.height, single.height, 1f)
    }

    private companion object {
        const val BILINGUAL_CHIP_TAG = "followed-chip-bilingual"
        const val SINGLE_LANGUAGE_CHIP_TAG = "followed-chip-single"
    }
}
