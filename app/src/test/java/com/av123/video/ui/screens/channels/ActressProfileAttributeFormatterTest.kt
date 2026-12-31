package com.av123.video.ui.screens.channels

import com.av123.video.data.model.ActressProfile
import com.av123.video.data.source.LTXJAV_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActressProfileAttributeFormatterTest {

    @Test
    fun unifiesOrderMergesCupIntoMeasurementsAndDeduplicatesGuruCountry() {
        val profile = ActressProfile(
            name = "Kenna James",
            meta = "United States · 1995-01-16 · 31岁 · 172cm · 86-61-86 · D罩杯",
            weight = "55kg",
            birthplace = "Evansville, IN, USA",
            birthplaceCode = "US",
            nationality = "American",
            astrology = "Capricorn",
            hairColour = "Blonde",
            eyeColour = "Hazel",
            piercings = "Navel",
            siteId = "guru"
        )

        val chips = buildActressAttributeChips(profile)
        assertEquals(
            listOf(
                "1995-01-16",
                "31岁",
                "172cm",
                "55kg",
                "86D-61-86",
                "🇺🇸 Evansville, IN, USA",
                "国籍 American",
                "♑ Capricorn",
                "发色 Blonde",
                "瞳色 Hazel",
                "穿孔 Navel"
            ),
            chips.map { it.displayText }
        )
        assertEquals("Evansville, IN, USA", chips[5].copyValue)
        assertEquals("American", chips[6].copyValue)
        assertEquals("Blonde", chips[8].copyValue)
        assertEquals("发色", chips[8].label)
        assertEquals("瞳色", chips[9].label)
        assertTrue(chips[8].swatchColors.isNotEmpty())
        assertTrue(chips[9].swatchColors.isNotEmpty())
        assertEquals("", chips[0].label)
        assertTrue(chips[10].unlimitedLines)
    }

    @Test
    fun deduplicatesLtxBirthplaceDropsBloodTypeAndAddsJapanFlag() {
        val profile = ActressProfile(
            name = "Maria Aine",
            meta = "Height: 165 cm · Cup Size: E · Measurements: B86-W59-H88 · Blood Type: A · Birthplace: Kanagawa · 1996-02-22 · 30岁",
            birthplace = "Kanagawa",
            astrology = "Pisces",
            siteId = LTXJAV_SITE_ID
        )

        val chips = buildActressAttributeChips(profile)
        assertEquals(
            listOf(
                "1996-02-22",
                "30岁",
                "165cm",
                "86E-59-88",
                "🇯🇵 Kanagawa",
                "♓ Pisces"
            ),
            chips.map { it.displayText }
        )
    }

    @Test
    fun filtersEmDashPiercingsAndSupportsDualColorSwatches() {
        val profile = ActressProfile(
            name = "Vanessa Alessia",
            meta = "2004-02-20 · 22岁 · 169cm · 86-58-84 · C罩杯",
            weight = "50kg",
            tattoos = "Inner left ankle, Crucifix",
            piercings = "—",
            eyeColour = "Blue/Green",
            siteId = "guru"
        )

        val chips = buildActressAttributeChips(profile)
        assertTrue(chips.none { it.displayText.startsWith("穿孔") })
        val eyeChip = chips.first { it.displayText == "瞳色 Blue/Green" }
        assertEquals("瞳色", eyeChip.label)
        assertEquals("Blue/Green", eyeChip.copyValue)
        assertEquals(2, eyeChip.swatchColors.size)
        val tattooChip = chips.first { it.displayText == "纹身 Inner left ankle, Crucifix" }
        assertTrue(tattooChip.unlimitedLines)
        assertEquals("Inner left ankle, Crucifix", tattooChip.copyValue)
    }

    @Test
    fun formatsCareerRangeUsingStartYearAndKeepsFirstThreeStatsEqualWidth() {
        assertEquals("2019-2023", formatActressCareerValue("2019-06", "2023"))
        assertEquals("2019-06", formatActressCareerValue("2019-06", ""))
        assertEquals("2023", formatActressCareerValue("", "2023"))

        assertEquals(listOf(1f, 1f, 1f, 1f), resolveActressStatWeights(count = 4, hasCareerRange = false))
        assertEquals(listOf(1f, 1f, 1f), resolveActressStatWeights(count = 3, hasCareerRange = true))
        assertEquals(listOf(1f, 1f, 1f, 1.4f), resolveActressStatWeights(count = 4, hasCareerRange = true))
    }
}
