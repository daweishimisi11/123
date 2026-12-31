package com.av123.video.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RollingNumberLogicTest {

    @Test
    fun `splits prefix digits and suffix with only changed slots marked`() {
        val result = splitNumberSlots(previous = "123", next = "143")

        assertFalse(result.structureChanged)
        assertEquals("", result.prefix)
        assertEquals("", result.suffix)
        assertEquals(RollingDirection.UP, result.direction)
        assertEquals(3, result.slots.size)

        assertEquals("i2", result.slots[0].key)
        assertEquals('1', result.slots[0].previous)
        assertEquals('1', result.slots[0].current)
        assertFalse(result.slots[0].changed)
        assertEquals(RollingDirection.NONE, result.slots[0].direction)

        assertEquals("i1", result.slots[1].key)
        assertEquals('2', result.slots[1].previous)
        assertEquals('4', result.slots[1].current)
        assertTrue(result.slots[1].changed)
        assertEquals(RollingDirection.UP, result.slots[1].direction)

        assertEquals("i0", result.slots[2].key)
        assertEquals('3', result.slots[2].previous)
        assertEquals('3', result.slots[2].current)
        assertFalse(result.slots[2].changed)
        assertEquals(RollingDirection.NONE, result.slots[2].direction)
    }

    @Test
    fun `handles 9 to 10 digit expansion without bogus previous digit`() {
        val result = splitNumberSlots(previous = "9%", next = "10%")

        assertFalse(result.structureChanged)
        assertEquals("", result.prefix)
        assertEquals("%", result.suffix)
        assertEquals(RollingDirection.UP, result.direction)
        assertEquals(2, result.slots.size)

        // 十位新增：previous 必须为 null
        assertEquals("i1", result.slots[0].key)
        assertNull(result.slots[0].previous)
        assertEquals('1', result.slots[0].current)
        assertTrue(result.slots[0].changed)
        assertEquals(RollingDirection.UP, result.slots[0].direction)

        // 个位从 9 滚到 0
        assertEquals("i0", result.slots[1].key)
        assertEquals('9', result.slots[1].previous)
        assertEquals('0', result.slots[1].current)
        assertTrue(result.slots[1].changed)
        assertEquals(RollingDirection.UP, result.slots[1].direction)
    }

    @Test
    fun `handles 10 to 9 digit shrink with removed slot marked`() {
        val result = splitNumberSlots(previous = "10%", next = "9%")

        assertFalse(result.structureChanged)
        assertEquals("%", result.suffix)
        assertEquals(RollingDirection.DOWN, result.direction)
        assertEquals(2, result.slots.size)

        // 十位移除：current 为 null
        assertEquals("i1", result.slots[0].key)
        assertEquals('1', result.slots[0].previous)
        assertNull(result.slots[0].current)
        assertTrue(result.slots[0].changed)
        assertEquals(RollingDirection.DOWN, result.slots[0].direction)

        // 个位从 0 滚到 9
        assertEquals("i0", result.slots[1].key)
        assertEquals('0', result.slots[1].previous)
        assertEquals('9', result.slots[1].current)
        assertTrue(result.slots[1].changed)
        assertEquals(RollingDirection.DOWN, result.slots[1].direction)
    }

    @Test
    fun `handles 0 to 100 expansion keeping right-aligned ones digit unchanged`() {
        val result = splitNumberSlots(previous = "0%", next = "100%")

        assertFalse(result.structureChanged)
        assertEquals("%", result.suffix)
        assertEquals(RollingDirection.UP, result.direction)
        assertEquals(3, result.slots.size)

        assertNull(result.slots[0].previous)
        assertEquals('1', result.slots[0].current)
        assertTrue(result.slots[0].changed)

        assertNull(result.slots[1].previous)
        assertEquals('0', result.slots[1].current)
        assertTrue(result.slots[1].changed)

        // 右对齐个位 0 -> 0 未变化
        assertEquals('0', result.slots[2].previous)
        assertEquals('0', result.slots[2].current)
        assertFalse(result.slots[2].changed)
    }

    @Test
    fun `handles 99 to 100 expansion marking all three slots changed`() {
        val result = splitNumberSlots(previous = "99%", next = "100%")

        assertEquals(RollingDirection.UP, result.direction)
        assertEquals(3, result.slots.size)
        assertTrue(result.slots.all { it.changed })
        assertNull(result.slots[0].previous)
        assertEquals('1', result.slots[0].current)
        assertEquals('9', result.slots[1].previous)
        assertEquals('0', result.slots[1].current)
        assertEquals('9', result.slots[2].previous)
        assertEquals('0', result.slots[2].current)
    }

    @Test
    fun `aligns decimal points and keeps separator static`() {
        val result = splitNumberSlots(previous = "9.5 MB", next = "10.0 MB")

        assertFalse(result.structureChanged)
        assertEquals("", result.prefix)
        assertEquals(" MB", result.suffix)
        assertEquals(RollingDirection.UP, result.direction)
        assertEquals(4, result.slots.size)

        assertEquals("i1", result.slots[0].key)
        assertNull(result.slots[0].previous)
        assertEquals('1', result.slots[0].current)
        assertTrue(result.slots[0].changed)

        assertEquals("i0", result.slots[1].key)
        assertEquals('9', result.slots[1].previous)
        assertEquals('0', result.slots[1].current)
        assertTrue(result.slots[1].changed)

        assertEquals("dot", result.slots[2].key)
        assertFalse(result.slots[2].isDigit)
        assertFalse(result.slots[2].changed)

        assertEquals("f0", result.slots[3].key)
        assertEquals('5', result.slots[3].previous)
        assertEquals('0', result.slots[3].current)
        assertTrue(result.slots[3].changed)
    }

    @Test
    fun `supports explicit trend override and unchanged equality`() {
        val forcedDown = splitNumberSlots("10", "20", trend = RollingTrend.DOWN)
        assertEquals(RollingDirection.DOWN, forcedDown.direction)
        assertTrue(forcedDown.slots.all { !it.changed || it.direction == RollingDirection.DOWN })

        val forcedUp = splitNumberSlots("20", "10", trend = RollingTrend.UP)
        assertEquals(RollingDirection.UP, forcedUp.direction)

        val unchanged = splitNumberSlots("42%", "42%", trend = RollingTrend.UP)
        assertEquals(RollingDirection.NONE, unchanged.direction)
        assertTrue(unchanged.slots.none { it.changed })
    }

    @Test
    fun `marks unit change and multi-number strings as structureChanged`() {
        val unitUpgrade = splitNumberSlots("800.0 KB", "1.2 MB")
        assertTrue(unitUpgrade.structureChanged)
        assertEquals(RollingDirection.UP, unitUpgrade.direction)

        val unitDowngrade = splitNumberSlots("1.5 GB", "512.0 MB")
        assertTrue(unitDowngrade.structureChanged)
        assertEquals(RollingDirection.DOWN, unitDowngrade.direction)

        val multiNumber = splitNumberSlots("3小时25分钟", "45分钟")
        assertTrue(multiNumber.structureChanged)
    }

    @Test
    fun `splits watch duration parts matching formatter rounding rules`() {
        assertEquals(WatchDurationParts(0L, 0L), splitWatchDurationParts(0L))
        assertEquals(WatchDurationParts(0L, 1L), splitWatchDurationParts(10_000L))
        assertEquals(WatchDurationParts(0L, 45L), splitWatchDurationParts(45 * 60_000L))
        assertEquals(WatchDurationParts(1L, 0L), splitWatchDurationParts(60 * 60_000L))
        assertEquals(WatchDurationParts(1L, 25L), splitWatchDurationParts(85 * 60_000L))
    }
}
