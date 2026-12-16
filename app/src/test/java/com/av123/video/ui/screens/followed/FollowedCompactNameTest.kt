package com.av123.video.ui.screens.followed

import com.av123.video.data.repository.FollowedActress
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

    @Test
    fun `compact and feed header lines display non-japanese secondary names after stripping aliases`() {
        val englishSecondary = FollowedActress(
            path = "/cn/actresses/demo",
            name = "Yua Mikami",
            japaneseName = "Alice (Alias)"
        )
        assertEquals("Yua Mikami" to "Alice", resolveCompactActressLines(englishSecondary))
        assertEquals("Alice" to "Yua Mikami", resolveFeedSectionActressLines(englishSecondary))

        val otherLanguageSecondary = FollowedActress(
            path = "/cn/actresses/demo-ko",
            name = "Minji",
            japaneseName = "김민지 (별명)"
        )
        assertEquals("Minji" to "김민지", resolveCompactActressLines(otherLanguageSecondary))
        assertEquals("김민지" to "Minji", resolveFeedSectionActressLines(otherLanguageSecondary))
    }

    @Test
    fun `compact and feed header lines deduplicate identical English names`() {
        val duplicate = FollowedActress(
            path = "/cn/actresses/dup",
            name = "Yua Mikami",
            japaneseName = "yua mikami (三上悠亜)"
        )
        assertEquals("Yua Mikami" to "", resolveCompactActressLines(duplicate))
        assertEquals("yua mikami" to "", resolveFeedSectionActressLines(duplicate))
    }
}
