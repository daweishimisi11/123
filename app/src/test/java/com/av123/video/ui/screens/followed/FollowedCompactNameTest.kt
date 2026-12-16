package com.av123.video.ui.screens.followed

import org.junit.Assert.assertEquals
import org.junit.Test

class FollowedCompactNameTest {

    @Test
    fun `formatJapaneseNameForCompactDisplay strips half and full width parenthesized aliases`() {
        assertEquals("森沢カナ", formatJapaneseNameForCompactDisplay("森沢カナ(飯岡カナコ)"))
        assertEquals("森沢カナ", formatJapaneseNameForCompactDisplay("森沢カナ（飯岡カナコ）"))
        assertEquals("森沢カナ", formatJapaneseNameForCompactDisplay("森沢カナ (飯岡カナコ)（別名）"))
        assertEquals("森沢 カナ", formatJapaneseNameForCompactDisplay("森沢　カナ (飯岡カナコ)"))
    }

    @Test
    fun `formatJapaneseNameForCompactDisplay preserves non-empty fallback when whole name is parenthesized`() {
        assertEquals("三上悠亜", formatJapaneseNameForCompactDisplay("(三上悠亜)"))
        assertEquals("飯岡カナコ", formatJapaneseNameForCompactDisplay("（飯岡カナコ）"))
        assertEquals("", formatJapaneseNameForCompactDisplay("()"))
        assertEquals("", formatJapaneseNameForCompactDisplay("   "))
    }
}
