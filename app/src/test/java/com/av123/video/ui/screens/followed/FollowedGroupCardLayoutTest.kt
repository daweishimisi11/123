package com.av123.video.ui.screens.followed

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 分组卡布局纯函数：头像预览数量封顶与动态行数。
 * 3 列布局下 1 人 1 行、4 人 2 行、12 人 4 行，超过 12 人不再增长。
 */
class FollowedGroupCardLayoutTest {

    @Test
    fun `rows follow ceil of three columns and clamp between one and four`() {
        assertEquals(1, followGroupCardRows(1))
        assertEquals(1, followGroupCardRows(2))
        assertEquals(1, followGroupCardRows(3))
        assertEquals(2, followGroupCardRows(4))
        assertEquals(2, followGroupCardRows(5))
        assertEquals(2, followGroupCardRows(6))
        assertEquals(3, followGroupCardRows(7))
        assertEquals(3, followGroupCardRows(9))
        assertEquals(4, followGroupCardRows(10))
        assertEquals(4, followGroupCardRows(12))
        assertEquals(4, followGroupCardRows(20))
    }

    @Test
    fun `rows stay at one row when group is empty`() {
        assertEquals(1, followGroupCardRows(0))
    }

    @Test
    fun `previews are capped at three columns times four rows`() {
        assertEquals(0, followGroupCardPreviewCount(0))
        assertEquals(5, followGroupCardPreviewCount(5))
        assertEquals(12, followGroupCardPreviewCount(12))
        assertEquals(12, followGroupCardPreviewCount(13))
        assertEquals(12, followGroupCardPreviewCount(20))
    }

    @Test
    fun `capped preview count still drives four rows for large groups`() {
        val previews = followGroupCardPreviewCount(20)
        assertEquals(GROUP_CARD_MAX_PREVIEWS, previews)
        assertEquals(GROUP_CARD_MAX_ROWS, followGroupCardRows(previews))
    }
}
