package com.av123.video.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSnackbarStackLogicTest {

    @Test
    fun `calculateStackVisualSpec returns expected specs for front middle and back`() {
        val front = calculateStackVisualSpec(0)
        assertEquals(1f, front.scale, 1e-4f)
        assertEquals(0f, front.offsetYDp, 1e-4f)
        assertEquals(1f, front.alpha, 1e-4f)

        val middle = calculateStackVisualSpec(1)
        assertEquals(0.94f, middle.scale, 1e-4f)
        assertEquals(-8f, middle.offsetYDp, 1e-4f)
        assertEquals(0.78f, middle.alpha, 1e-4f)

        val back = calculateStackVisualSpec(2)
        assertEquals(0.88f, back.scale, 1e-4f)
        assertEquals(-16f, back.offsetYDp, 1e-4f)
        assertEquals(0.55f, back.alpha, 1e-4f)
    }

    @Test
    fun `calculateStackVisualSpec clamps out of range indices safely`() {
        assertEquals(calculateStackVisualSpec(0), calculateStackVisualSpec(-1))
        assertEquals(calculateStackVisualSpec(0), calculateStackVisualSpec(-99))
        assertEquals(
            calculateStackVisualSpec(MAX_VISIBLE_STACK - 1),
            calculateStackVisualSpec(MAX_VISIBLE_STACK)
        )
        assertEquals(
            calculateStackVisualSpec(MAX_VISIBLE_STACK - 1),
            calculateStackVisualSpec(10)
        )
    }

    @Test
    fun `shouldDismissSnackbarBySwipe triggers on distance threshold in both directions`() {
        assertTrue(
            shouldDismissSnackbarBySwipe(
                offsetX = 120f,
                velocityX = 0f,
                dismissDistancePx = 120f,
                dismissVelocityPx = 800f
            )
        )
        assertTrue(
            shouldDismissSnackbarBySwipe(
                offsetX = -150f,
                velocityX = 10f,
                dismissDistancePx = 120f,
                dismissVelocityPx = 800f
            )
        )
        assertFalse(
            shouldDismissSnackbarBySwipe(
                offsetX = 119.9f,
                velocityX = 0f,
                dismissDistancePx = 120f,
                dismissVelocityPx = 800f
            )
        )
        assertFalse(
            shouldDismissSnackbarBySwipe(
                offsetX = -119.9f,
                velocityX = -799.9f,
                dismissDistancePx = 120f,
                dismissVelocityPx = 800f
            )
        )
    }

    @Test
    fun `shouldDismissSnackbarBySwipe triggers on velocity threshold in both directions`() {
        assertTrue(
            shouldDismissSnackbarBySwipe(
                offsetX = 10f,
                velocityX = 800f,
                dismissDistancePx = 120f,
                dismissVelocityPx = 800f
            )
        )
        assertTrue(
            shouldDismissSnackbarBySwipe(
                offsetX = -5f,
                velocityX = -1400f,
                dismissDistancePx = 120f,
                dismissVelocityPx = 800f
            )
        )
        assertFalse(
            shouldDismissSnackbarBySwipe(
                offsetX = 0f,
                velocityX = 799.9f,
                dismissDistancePx = 120f,
                dismissVelocityPx = 800f
            )
        )
    }

    @Test
    fun `shouldDismissSnackbarBySwipe guards non-finite and non-positive values`() {
        assertFalse(
            shouldDismissSnackbarBySwipe(
                offsetX = Float.NaN,
                velocityX = Float.NaN,
                dismissDistancePx = 100f,
                dismissVelocityPx = 600f
            )
        )
        assertFalse(
            shouldDismissSnackbarBySwipe(
                offsetX = Float.POSITIVE_INFINITY,
                velocityX = Float.NEGATIVE_INFINITY,
                dismissDistancePx = 100f,
                dismissVelocityPx = 600f
            )
        )
        assertFalse(
            shouldDismissSnackbarBySwipe(
                offsetX = 500f,
                velocityX = 5000f,
                dismissDistancePx = 0f,
                dismissVelocityPx = 0f
            )
        )
        assertFalse(
            shouldDismissSnackbarBySwipe(
                offsetX = 500f,
                velocityX = 5000f,
                dismissDistancePx = -10f,
                dismissVelocityPx = -50f
            )
        )
        // 单侧阈值为 0 或 NaN 时，另一侧合法阈值仍可生效
        assertTrue(
            shouldDismissSnackbarBySwipe(
                offsetX = 200f,
                velocityX = Float.NaN,
                dismissDistancePx = 100f,
                dismissVelocityPx = 0f
            )
        )
        assertTrue(
            shouldDismissSnackbarBySwipe(
                offsetX = Float.NaN,
                velocityX = -900f,
                dismissDistancePx = Float.NaN,
                dismissVelocityPx = 600f
            )
        )
    }

    @Test
    fun `pushSnackbarStackItem prepends newest and trims to maxSize`() {
        val s1 = pushSnackbarStackItem(emptyList(), "A")
        assertEquals(listOf("A"), s1)

        val s2 = pushSnackbarStackItem(s1, "B")
        assertEquals(listOf("B", "A"), s2)

        val s3 = pushSnackbarStackItem(s2, "C")
        assertEquals(listOf("C", "B", "A"), s3)

        val s4 = pushSnackbarStackItem(s3, "D")
        assertEquals(listOf("D", "C", "B"), s4)
        assertEquals(MAX_VISIBLE_STACK, s4.size)
    }

    @Test
    fun `pushSnackbarStackItem handles custom maxSize and non-positive bounds`() {
        assertEquals(listOf("C", "B"), pushSnackbarStackItem(listOf("B", "A"), "C", maxSize = 2))
        assertEquals(listOf("C"), pushSnackbarStackItem(listOf("B", "A"), "C", maxSize = 1))
        assertEquals(emptyList<String>(), pushSnackbarStackItem(listOf("A"), "B", maxSize = 0))
        assertEquals(emptyList<String>(), pushSnackbarStackItem(listOf("A"), "B", maxSize = -3))
    }
}
