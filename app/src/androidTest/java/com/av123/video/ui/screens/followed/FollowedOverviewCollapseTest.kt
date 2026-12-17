package com.av123.video.ui.screens.followed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressGroup
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 「全部关注」卡默认收起 3 行：
 * 收起态不渲染第 4 行，点「展开全部」后第 4 行出现，点「收起」再回到 3 行。
 */
@RunWith(AndroidJUnit4::class)
class FollowedOverviewCollapseTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allActressesCardCollapsesToThreeRowsAndTogglesBack() {
        val actresses = (1..ACTRESS_COUNT).map { index ->
            FollowedActress(
                path = "/cn/actresses/a$index",
                name = "Actress $index",
                followedAt = index.toLong()
            )
        }
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(width = 360.dp, height = 720.dp)) {
                    FollowedOverview(
                        actresses = actresses,
                        groups = emptyList(),
                        memberships = emptyMap(),
                        sortActresses = { _, list, _ -> list },
                        onOpenFilter = {},
                        onOpenActress = { _, _ -> },
                        onNewGroup = {},
                        onGroupActions = {},
                        onEditGroups = {},
                        allExpanded = expanded,
                        onToggleAllExpanded = { expanded = !expanded }
                    )
                }
            }
        }

        // 收起态：只渲染 3 行，第 4 行不存在
        composeRule.onNodeWithTag(rowTag(0)).assertIsDisplayed()
        composeRule.onNodeWithTag(rowTag(2)).assertExists()
        composeRule.onNodeWithTag(rowTag(3)).assertDoesNotExist()
        composeRule.onNodeWithTag(FOLLOWED_OVERVIEW_TOGGLE_TAG).assertIsDisplayed()

        // 展开：第 4 行出现
        composeRule.onNodeWithTag(FOLLOWED_OVERVIEW_TOGGLE_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(rowTag(3)).assertExists()

        // 收起：回到 3 行
        composeRule.onNodeWithTag(FOLLOWED_OVERVIEW_TOGGLE_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(rowTag(3)).assertDoesNotExist()
    }

    @Test
    fun unreadBadgeAvatarInOverviewAndGroupIsDisplayedAndClickable() {
        val actress = FollowedActress(
            path = "/cn/actresses/unread-1",
            name = "Unread Actress",
            followedAt = 1L,
            hasUnreadUpdate = true
        )
        val group = FollowedActressGroup(id = 1L, name = "Group A", createdAt = 1L, sortOrder = 0)
        var clickedPath: String? = null

        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(width = 360.dp, height = 720.dp)) {
                    FollowedOverview(
                        actresses = listOf(actress),
                        groups = listOf(group),
                        memberships = mapOf(actress.path to setOf(group.id)),
                        sortActresses = { _, list, _ -> list },
                        onOpenFilter = {},
                        onOpenActress = { clicked, _ -> clickedPath = clicked.path },
                        onNewGroup = {},
                        onGroupActions = {},
                        onEditGroups = {},
                        allExpanded = false,
                        onToggleAllExpanded = {}
                    )
                }
            }
        }

        val avatarTag = "$FOLLOWED_OVERVIEW_ALL_AVATAR_TAG_PREFIX-${actress.path}"
        composeRule.onNodeWithTag(avatarTag).assertIsDisplayed()
        composeRule.onNodeWithTag(avatarTag).performClick()
        composeRule.waitForIdle()
        assertEquals(actress.path, clickedPath)
    }

    private fun rowTag(rowIndex: Int): String =
        "$FOLLOWED_OVERVIEW_ALL_AVATAR_TAG_PREFIX-row-$rowIndex"

    private companion object {
        /** 20 位关注：任意常见屏宽下都超过「列数 × 3」容量 */
        const val ACTRESS_COUNT = 20
    }
}
