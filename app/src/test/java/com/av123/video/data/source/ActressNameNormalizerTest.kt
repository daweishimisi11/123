package com.av123.video.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActressNameNormalizerTest {

    @Test
    fun normalizeEnglishRomajiToken_foldsCommonLoanwordEquivalentsOnlyAsWholeTokens() {
        assertEquals("alice", normalizeEnglishRomajiToken("arisu"))
        assertEquals("alice", normalizeEnglishRomajiToken("Alice"))
        assertEquals("erika", normalizeEnglishRomajiToken("erica"))
        assertEquals("maria", normalizeEnglishRomajiToken("mariya"))
        assertEquals("crea", normalizeEnglishRomajiToken("kurea"))

        // 仅整词匹配，避免局部子串误伤，也不误合并 yuri 与 julie
        assertEquals("marisuya", normalizeEnglishRomajiToken("marisuya"))
        assertEquals("yuri", normalizeEnglishRomajiToken("yuri"))
        assertEquals("julie", normalizeEnglishRomajiToken("julie"))
    }

    @Test
    fun matchesActressCrossSite_matchesLoanwordVariantsAndOrderSwap() {
        assertEquals("alice miyuki", normalizeEnglishActressKey("Arisu Miyuki"))
        assertEquals("alice miyuki", normalizeEnglishActressKey("Miyuki Alice"))

        assertTrue(
            matchesActressCrossSite(
                sourceName = "Arisu Miyuki",
                sourceJapaneseName = "",
                sourceSlug = "arisu-miyuki",
                candidateName = "Miyuki Alice",
                candidateJapaneseName = "",
                candidateSlug = "miyuki-alice"
            )
        )
        assertTrue(
            matchesActressCrossSite(
                sourceName = "Erica Momotani",
                sourceJapaneseName = "",
                sourceSlug = "erica-momotani",
                candidateName = "Momotani Erika",
                candidateJapaneseName = "",
                candidateSlug = "erika-momotani"
            )
        )
        assertFalse(
            matchesActressCrossSite(
                sourceName = "Yuri Oshikawa",
                sourceJapaneseName = "",
                sourceSlug = "yuri-oshikawa",
                candidateName = "Julie Oshikawa",
                candidateJapaneseName = "",
                candidateSlug = "julie-oshikawa"
            )
        )
    }

    @Test
    fun buildEnglishSearchFallbackQueries_expandsLoanwordVariantsBidirectionally() {
        val fromAlice = buildEnglishSearchFallbackQueries("Miyuki Alice")
        assertTrue("Alice Miyuki" in fromAlice)
        assertTrue("Miyuki Arisu" in fromAlice)
        assertTrue("Arisu Miyuki" in fromAlice)

        val fromArisu = buildEnglishSearchFallbackQueries("Arisu Miyuki")
        assertTrue("Miyuki Arisu" in fromArisu)
        assertTrue("Alice Miyuki" in fromArisu)
        assertTrue("Miyuki Alice" in fromArisu)
    }
}
