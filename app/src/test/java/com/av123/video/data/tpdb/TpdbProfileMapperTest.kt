package com.av123.video.data.tpdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TpdbProfileMapperTest {

    private val fixedToday = LocalDate.of(2026, 12, 7)

    @Test
    fun parseTpdbMeasurements_convertsImperialAndPreservesMetric() {
        assertEquals("86-61-86" to "C罩杯", TpdbProfileMapper.parseTpdbMeasurements("34C-24-34"))
        assertEquals("86-61-86" to "C罩杯", TpdbProfileMapper.parseTpdbMeasurements("34C/24/34"))
        assertEquals("76-56-89" to "D罩杯", TpdbProfileMapper.parseTpdbMeasurements("30D-22-35", "30D"))
        assertEquals("88-59-85" to "E罩杯", TpdbProfileMapper.parseTpdbMeasurements("88E - 59 - 85"))
        assertEquals("88-59-85" to "", TpdbProfileMapper.parseTpdbMeasurements("88-59-85", "33"))
        assertEquals("86-61-86" to "", TpdbProfileMapper.parseTpdbMeasurements("34in-24in-34in"))
        assertEquals("86-61-86" to "", TpdbProfileMapper.parseTpdbMeasurements("34\"-24\"-34\""))
        assertEquals("" to "", TpdbProfileMapper.parseTpdbMeasurements("invalid"))
    }

    @Test
    fun normalizeTpdbHeight_handlesCmAndFeetInches() {
        assertEquals("165cm", TpdbProfileMapper.normalizeTpdbHeight("165"))
        assertEquals("165cm", TpdbProfileMapper.normalizeTpdbHeight("165cm"))
        assertEquals("165cm", TpdbProfileMapper.normalizeTpdbHeight("5'5\""))
        assertEquals("165cm", TpdbProfileMapper.normalizeTpdbHeight("5 ft 5 in"))
        assertEquals("", TpdbProfileMapper.normalizeTpdbHeight("10cm"))
    }

    @Test
    fun calculateAgeFromBirthday_computesFullYears() {
        assertEquals("33岁", TpdbProfileMapper.calculateAgeFromBirthday("1993-08-16", fixedToday))
        assertEquals("32岁", TpdbProfileMapper.calculateAgeFromBirthday("1993-12-20", fixedToday))
        assertEquals("", TpdbProfileMapper.calculateAgeFromBirthday("invalid", fixedToday))
    }

    @Test
    fun parsePerformersListResponse_supportsDataArrayAndJsonApiAttributes() {
        val json = """
            {
              "data": [
                {
                  "id": "perf-1",
                  "slug": "yua-mikami",
                  "attributes": {
                    "name": "Yua Mikami",
                    "bio": "  Former idol and actress.  ",
                    "face": "https://cdn.theporndb.net/face.jpg",
                    "thumbnail": "https://cdn.theporndb.net/thumb.jpg",
                    "image": "https://cdn.theporndb.net/full.jpg",
                    "aliases": ["三上悠亜", "Momona Kito", "Yua Mikami"],
                    "extras": {
                      "birthday": "1993-08-16",
                      "height": "5'3\"",
                      "measurements": "30D-22-35",
                      "cupsize": "30D",
                      "career_start_year": 2015,
                      "nationality": "Japanese"
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val result = TpdbProfileMapper.parsePerformersListResponse(json, fixedToday)
        assertEquals(1, result.size)
        val cand = result.single()
        assertEquals("perf-1", cand.id)
        assertEquals("Yua Mikami", cand.name)
        assertEquals("三上悠亜", cand.japaneseName)
        assertEquals("https://cdn.theporndb.net/face.jpg", cand.avatarUrl)
        assertEquals("33岁", cand.age)
        assertEquals("160cm", cand.height)
        assertEquals("76-56-89", cand.measurements)
        assertEquals("D罩杯", cand.cup)
        assertEquals("2015", cand.debut)
        assertEquals("Former idol and actress.", cand.bio)
        assertEquals(listOf("三上悠亜", "Momona Kito"), cand.aliases)
    }

    @Test
    fun parseJavScenePerformersResponse_unwrapsParentAndWikipediaJapaneseFallback() {
        val json = """
            {
              "data": [
                {
                  "id": "scene-1",
                  "performers": [
                    {
                      "id": "site-perf-1",
                      "name": "Tsukasa Aoi",
                      "face": null,
                      "thumbnail": "https://cdn.theporndb.net/site-thumb.jpg",
                      "parent": {
                        "id": "parent-1",
                        "slug": "tsukasa-aoi",
                        "name": "Tsukasa Aoi",
                        "face": "https://cdn.theporndb.net/parent-face.jpg",
                        "aliases": [],
                        "extras": {
                          "birthday": "1990-08-14",
                          "height": "163cm",
                          "measurements": "35E-23-34",
                          "cupsize": "35E",
                          "links": {
                            "Wikipedia": "https://ja.wikipedia.org/wiki/%E8%91%B5%E3%81%A4%E3%81%8B%E3%81%95"
                          }
                        }
                      }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val performers = TpdbProfileMapper.parseJavScenePerformersResponse(json, fixedToday)
        assertEquals(1, performers.size)
        val p = performers.single()
        assertEquals("parent-1", p.id)
        assertEquals("Tsukasa Aoi", p.name)
        assertEquals("葵つかさ", p.japaneseName)
        assertEquals("https://cdn.theporndb.net/parent-face.jpg", p.avatarUrl)
        assertEquals("89-58-86", p.measurements)
        assertEquals("E罩杯", p.cup)
        assertNull(TpdbProfileMapper.parseSinglePerformerResponse("{}"))
    }

    @Test
    fun parseExtendedWesternFields_filtersPlaceholdersAndMapsEmojis() {
        val json = """
            {
              "data": {
                "id": "kelly-uuid",
                "slug": "kelly-collins",
                "name": "Kelly Collins",
                "rating": 4.717391304347826,
                "extras": {
                  "birthday": "1999-08-15",
                  "birthplace": "Russian Federation",
                  "birthplace_code": "RU",
                  "nationality": "Russian",
                  "astrology": "Leo",
                  "hair_colour": "Blonde",
                  "eye_colour": "Green",
                  "weight": "43kg",
                  "height": "165cm",
                  "measurements": "34C-24-33",
                  "cupsize": "34C",
                  "tattoos": "Left lower arm",
                  "piercings": "No Piercings",
                  "career_start_year": 2022,
                  "career_end_year": 2025
                }
              }
            }
        """.trimIndent()
        val p = TpdbProfileMapper.parseSinglePerformerResponse(json, fixedToday)!!
        assertEquals("4.72", p.rating)
        assertEquals("1999-08-15", p.birthday)
        assertEquals("Russian Federation", p.birthplace)
        assertEquals("RU", p.birthplaceCode)
        assertEquals("Russian", p.nationality)
        assertEquals("Leo", p.astrology)
        assertEquals("Blonde", p.hairColour)
        assertEquals("Green", p.eyeColour)
        assertEquals("43kg", p.weight)
        assertEquals("Left lower arm", p.tattoos)
        assertEquals("", p.piercings)
        assertEquals("2022", p.debut)
        assertEquals("2025", p.careerEndYear)
        assertEquals("🇷🇺", countryCodeToFlagEmoji("RU"))
        assertEquals("🇺🇦", countryCodeToFlagEmoji("ua"))
        assertEquals("", countryCodeToFlagEmoji("USA"))
        assertEquals("♌", astrologyToEmoji("Leo"))
        assertEquals("♏", astrologyToEmoji("scorpio"))
        assertEquals("", astrologyToEmoji("unknown"))
        assertEquals("", TpdbProfileMapper.sanitizeBodyModText("No"))
        assertEquals("", TpdbProfileMapper.sanitizeBodyModText("null"))
        assertEquals("", TpdbProfileMapper.sanitizeBodyModText("-"))
        assertEquals("43kg", TpdbProfileMapper.normalizeWeightText("95lb"))
        assertTrue(p.summaryLine.contains("2022-2025"))
        assertTrue(p.summaryLine.contains("🇷🇺 Russian"))
        assertTrue(p.summaryLine.contains("★ 4.72"))
    }
}
