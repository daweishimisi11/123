package com.av123.video.ui.screens.detail

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 09 包：播放器 bounds 四边插值时不能拉伸画面。
 * resize_mode=fit 的视频内容区在任意中间 bounds 下都保持源宽高比，只有黑边收放。
 */
class RotationBoundsTest {

    private data class RectF(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private fun fittedContentRect(container: RectF, aspect: Float): RectF {
        val width = container.right - container.left
        val height = container.bottom - container.top
        if (width <= 0f || height <= 0f) return RectF(0f, 0f, 0f, 0f)
        return if (width / height > aspect) {
            val fittedWidth = height * aspect
            val left = container.left + (width - fittedWidth) / 2f
            RectF(left, container.top, left + fittedWidth, container.bottom)
        } else {
            val fittedHeight = width / aspect
            val top = container.top + (height - fittedHeight) / 2f
            RectF(container.left, top, container.right, top + fittedHeight)
        }
    }

    @Test
    fun `inline bounds keep 16 by 9 and fullscreen bounds fill container`() {
        val inline = resolvePlayerBounds(400.dp, 900.dp, fullscreen = false)
        assertEquals(400f, inline.width.value, 0.001f)
        assertEquals(400f * 9f / 16f, inline.height.value, 0.001f)
        assertEquals(0f, inline.left.value, 0.001f)
        assertEquals(0f, inline.top.value, 0.001f)

        val fullscreen = resolvePlayerBounds(400.dp, 900.dp, fullscreen = true)
        assertEquals(400f, fullscreen.width.value, 0.001f)
        assertEquals(900f, fullscreen.height.value, 0.001f)
    }

    @Test
    fun `four edges interpolated at same progress never stretch fitted content`() {
        val viewportWidth = 400f
        val viewportHeight = 900f
        val inline = resolvePlayerBounds(viewportWidth.dp, viewportHeight.dp, fullscreen = false)
        val fullscreen = resolvePlayerBounds(viewportWidth.dp, viewportHeight.dp, fullscreen = true)
        val sourceAspect = 16f / 9f

        for (step in 0..8) {
            val progress = step / 8f
            val lerp = { from: Float, to: Float -> from + (to - from) * progress }
            val container = RectF(
                left = lerp(inline.left.value, fullscreen.left.value),
                top = lerp(inline.top.value, fullscreen.top.value),
                right = lerp(inline.right.value, fullscreen.right.value),
                bottom = lerp(inline.bottom.value, fullscreen.bottom.value)
            )
            val content = fittedContentRect(container, sourceAspect)
            val contentWidth = content.right - content.left
            val contentHeight = content.bottom - content.top
            assertTrue("step=$step container must stay non-empty", contentWidth > 0f && contentHeight > 0f)
            val ratio = contentWidth / contentHeight
            assertTrue(
                "step=$step ratio=$ratio deviates from source aspect",
                abs(ratio - sourceAspect) / sourceAspect <= 0.02f
            )
        }
    }

    @Test
    fun `portrait fullscreen bounds retarget smoothly after rotation`() {
        val portraitFullscreen = resolvePlayerBounds(400.dp, 900.dp, fullscreen = true)
        val landscapeFullscreen = resolvePlayerBounds(900.dp, 400.dp, fullscreen = true)
        assertEquals(0f, portraitFullscreen.left.value, 0.001f)
        assertEquals(0f, landscapeFullscreen.top.value, 0.001f)
        assertEquals(400f, portraitFullscreen.right.value, 0.001f)
        assertEquals(400f, landscapeFullscreen.bottom.value, 0.001f)
    }
}
