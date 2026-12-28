package com.av123.video.ui.components

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import java.util.concurrent.ConcurrentHashMap

/**
 * 三站顶栏切换胶囊统一字标图标：
 * 使用系统 ExtraBold 字重轮廓生成矢量路径（`123` / `LTX` / `GRU`），
 * 三枚均为三字符字标、按自然比例等比缩放到统一字高并居中绘制，避免拉伸压扁字形。
 */
private const val ICON_DESIGN_WIDTH = 32f
private const val ICON_DESIGN_HEIGHT = 16f
private const val ICON_INK_HEIGHT = 9.2f

internal val SiteSwitcherIconWidth = ICON_DESIGN_WIDTH.dp
internal val SiteSwitcherIconHeight = ICON_DESIGN_HEIGHT.dp

/** 内置站点的字标文案（未知站点返回 null 并回退为普通文字短标） */
internal fun siteSwitcherIconWordmark(siteId: String): String? = when (siteId) {
    DEFAULT_SITE_ID -> "123"
    LTXJAV_SITE_ID -> "LTX"
    GURU_SITE_ID -> "GRU"
    else -> null
}

internal fun siteSwitcherHasVectorIcon(siteId: String): Boolean =
    siteSwitcherIconWordmark(siteId) != null

private class WordmarkPath(
    val path: Path,
    val width: Float,
    val height: Float
)

private val wordmarkCache = ConcurrentHashMap<String, WordmarkPath>()

private fun wordmarkFor(siteId: String): WordmarkPath? {
    val text = siteSwitcherIconWordmark(siteId) ?: return null
    return wordmarkCache.computeIfAbsent(siteId) { buildWordmarkPath(text) }
}

/**
 * 用字体轮廓生成字标路径，仅做等比缩放（统一字高），不横向拉伸/压扁字形：
 * - 统一 ExtraBold 字重与紧凑字距，保持品牌字标的厚重现代感；
 * - `GRU` 适当收紧字距，使三枚三字符字标的自然视觉宽度更接近；
 * - 三枚图标在相同设计画布中水平居中，保留自然宽窄比例。
 */
private fun buildWordmarkPath(text: String): WordmarkPath {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, 800, false)
        textSize = 100f
    }
    val rawPath = android.graphics.Path()
    var cursorX = 0f
    val trackingPx = if (text == "GRU") -6.5f else -3.5f
    text.forEach { ch ->
        val glyph = ch.toString()
        // Paint.getTextPath 会重置目标 Path，这里逐字生成后再合并，确保整枚字标完整保留
        val glyphPath = android.graphics.Path()
        paint.getTextPath(glyph, 0, 1, cursorX, 0f, glyphPath)
        rawPath.addPath(glyphPath)
        cursorX += paint.measureText(glyph) + trackingPx
    }
    val bounds = RectF()
    rawPath.computeBounds(bounds, true)
    val rawWidth = bounds.width().coerceAtLeast(1f)
    val rawHeight = bounds.height().coerceAtLeast(1f)
    val scale = ICON_INK_HEIGHT / rawHeight
    val matrix = android.graphics.Matrix().apply {
        setScale(scale, scale)
        postTranslate(-bounds.left * scale, -bounds.top * scale)
    }
    rawPath.transform(matrix)
    return WordmarkPath(
        path = rawPath.asComposePath(),
        width = rawWidth * scale,
        height = ICON_INK_HEIGHT
    )
}

@Composable
internal fun SiteSwitcherIcon(
    siteId: String,
    tint: Color,
    shadowColor: Color? = null,
    modifier: Modifier = Modifier
) {
    val wordmark = remember(siteId) { wordmarkFor(siteId) } ?: return
    Canvas(
        modifier = modifier.size(SiteSwitcherIconWidth, SiteSwitcherIconHeight)
    ) {
        val unit = size.width / ICON_DESIGN_WIDTH
        val originX = (ICON_DESIGN_WIDTH - wordmark.width) / 2f * unit
        val originY = (ICON_DESIGN_HEIGHT - wordmark.height) / 2f * unit
        if (shadowColor != null && shadowColor.alpha > 0f) {
            drawWordmark(
                icon = wordmark,
                color = shadowColor,
                unit = unit,
                topLeft = Offset(originX, originY + 0.55f * density)
            )
        }
        drawWordmark(
            icon = wordmark,
            color = tint,
            unit = unit,
            topLeft = Offset(originX, originY)
        )
    }
}

private fun DrawScope.drawWordmark(
    icon: WordmarkPath,
    color: Color,
    unit: Float,
    topLeft: Offset
) {
    withTransform({
        translate(left = topLeft.x, top = topLeft.y)
        scale(scaleX = unit, scaleY = unit, pivot = Offset.Zero)
    }) {
        drawPath(icon.path, color)
    }
}
