package com.av123.video.ui.screens.detail

import androidx.compose.ui.geometry.Offset
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.tpdb.TpdbGender
import com.av123.video.data.tpdb.WesternTpdbAutoEnricher
import com.av123.video.ui.screens.channels.clampCropOffsets
import com.av123.video.ui.screens.channels.computeFocalZoomOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorGroupingAndCropMathTest {

    @Test
    fun `isCreatorRow recognizes normalized simplified label`() {
        val row = VideoInfoRow(
            label = "女优",
            value = "Kana Momonogi",
            chips = listOf(InfoChip(text = "Kana Momonogi", path = "/cn/actresses/kana-momonogi"))
        )
        assertTrue(WesternTpdbAutoEnricher.isCreatorRow(row))
    }

    @Test
    fun `groupCreatorsByGenderLines groups non-male, unknown, and male preserving intra-group order`() {
        val chips = listOf(
            InfoChip(text = "John", path = "/models/john/"),
            InfoChip(text = "Alice", path = "/models/alice/"),
            InfoChip(text = "UnknownOne", path = "/models/unknown-one/"),
            InfoChip(text = "Mike", path = "/models/mike/"),
            InfoChip(text = "Beth", path = "/models/beth/")
        )
        val genders = mapOf(
            "/models/john/" to TpdbGender.MALE,
            "/models/mike/" to TpdbGender.MALE,
            "/models/alice/" to TpdbGender.NON_MALE,
            "/models/beth/" to TpdbGender.NON_MALE
        )

        val groups = groupCreatorsByGenderLines(chips, genders)
        assertEquals(3, groups.size)
        assertEquals(listOf("Alice", "Beth"), groups[0].map { it.text })
        assertEquals(listOf("UnknownOne"), groups[1].map { it.text })
        assertEquals(listOf("John", "Mike"), groups[2].map { it.text })
    }

    @Test
    fun `groupCreatorsByGenderLines returns single row when all genders are unknown`() {
        val chips = listOf(
            InfoChip(text = "A", path = "/models/a/"),
            InfoChip(text = "B", path = "/models/b/")
        )
        val groups = groupCreatorsByGenderLines(chips, emptyMap())
        assertEquals(1, groups.size)
        assertEquals(listOf("A", "B"), groups.single().map { it.text })
    }

    @Test
    fun `computeFocalZoomOffset keeps point under fingers anchored during pinch zoom`() {
        val boxCenter = Offset(150f, 150f)
        val centroid = Offset(200f, 120f) // rel = (+50, -30)
        val (nx, ny) = computeFocalZoomOffset(
            currentZoom = 1f,
            targetZoom = 2f,
            currentOffsetX = 0f,
            currentOffsetY = 0f,
            centroid = centroid,
            boxCenter = boxCenter,
            pan = Offset.Zero
        )
        assertEquals(-50f, nx, 0.001f)
        assertEquals(30f, ny, 0.001f)
    }

    @Test
    fun `clampCropOffsets prevents exposing blank area beyond image bounds`() {
        // 1000x500 image in 300x300 box: baseScale = 0.6 -> drawn 600x300 at zoom=1
        // maxDx = (600 - 300) / 2 = 150, maxDy = 0
        val (cx, cy) = clampCropOffsets(
            imageWidth = 1000,
            imageHeight = 500,
            cropBoxPx = 300f,
            zoom = 1f,
            rawOffsetX = 400f,
            rawOffsetY = -80f
        )
        assertEquals(150f, cx, 0.001f)
        assertEquals(0f, cy, 0.001f)
    }
}
