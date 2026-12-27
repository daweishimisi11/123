package com.av123.video.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID

/**
 * 三站顶栏切换胶囊统一矢量图标：
 * 以 26×16 设计坐标绘制 `123` / `LTX` / `G` 三枚等宽简洁图标，
 * 视觉宽度统一控制在约 15–16dp，避免文字短标长短不一造成的胶囊重心偏移。
 */
private const val ICON_DESIGN_WIDTH = 26f
private const val ICON_DESIGN_HEIGHT = 16f
private const val ICON_STROKE = 1.85f

internal val SiteSwitcherIconWidth = ICON_DESIGN_WIDTH.dp
internal val SiteSwitcherIconHeight = ICON_DESIGN_HEIGHT.dp

/** 是否为内置矢量图标站点（未知站点回退为文字短标） */
internal fun siteSwitcherHasVectorIcon(siteId: String): Boolean =
    siteId == DEFAULT_SITE_ID || siteId == LTXJAV_SITE_ID || siteId == GURU_SITE_ID

@Composable
internal fun SiteSwitcherIcon(
    siteId: String,
    tint: Color,
    shadowColor: Color? = null,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier.size(SiteSwitcherIconWidth, SiteSwitcherIconHeight)
    ) {
        val unit = size.width / ICON_DESIGN_WIDTH
        val strokeWidth = ICON_STROKE * unit
        if (shadowColor != null && shadowColor.alpha > 0f) {
            drawSiteIcon(
                siteId = siteId,
                color = shadowColor,
                unit = unit,
                strokeWidth = strokeWidth,
                offset = Offset(0f, 0.55f * density)
            )
        }
        drawSiteIcon(
            siteId = siteId,
            color = tint,
            unit = unit,
            strokeWidth = strokeWidth,
            offset = Offset.Zero
        )
    }
}

private fun DrawScope.drawSiteIcon(
    siteId: String,
    color: Color,
    unit: Float,
    strokeWidth: Float,
    offset: Offset
) {
    val stroke = Stroke(
        width = strokeWidth,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round
    )
    fun x(value: Float) = value * unit + offset.x
    fun y(value: Float) = value * unit + offset.y

    when (siteId) {
        DEFAULT_SITE_ID -> {
            // 1
            val one = Path().apply {
                moveTo(x(6.55f), y(5.95f))
                lineTo(x(7.85f), y(3.55f))
                lineTo(x(7.85f), y(12.55f))
            }
            drawPath(one, color, style = stroke)
            // 2
            val two = Path().apply {
                moveTo(x(11.05f), y(5.35f))
                cubicTo(x(11.05f), y(2.05f), x(14.95f), y(2.05f), x(14.95f), y(5.35f))
                cubicTo(x(14.95f), y(7.45f), x(12.25f), y(9.15f), x(11.05f), y(12.55f))
                lineTo(x(15.05f), y(12.55f))
            }
            drawPath(two, color, style = stroke)
            // 3
            val three = Path().apply {
                moveTo(x(16.35f), y(5.25f))
                cubicTo(x(16.35f), y(2.05f), x(20.05f), y(2.05f), x(20.05f), y(5.25f))
                cubicTo(x(20.05f), y(6.95f), x(19.05f), y(7.65f), x(18.10f), y(7.75f))
                cubicTo(x(19.35f), y(7.75f), x(20.35f), y(8.55f), x(20.35f), y(10.20f))
                cubicTo(x(20.35f), y(13.60f), x(16.30f), y(13.60f), x(16.30f), y(10.10f))
            }
            drawPath(three, color, style = stroke)
        }

        LTXJAV_SITE_ID -> {
            val l = Path().apply {
                moveTo(x(5.90f), y(3.60f))
                lineTo(x(5.90f), y(12.40f))
                lineTo(x(9.60f), y(12.40f))
            }
            drawPath(l, color, style = stroke)
            val t = Path().apply {
                moveTo(x(11.10f), y(3.60f))
                lineTo(x(14.90f), y(3.60f))
                moveTo(x(13.00f), y(3.60f))
                lineTo(x(13.00f), y(12.40f))
            }
            drawPath(t, color, style = stroke)
            val xMark = Path().apply {
                moveTo(x(16.50f), y(3.60f))
                lineTo(x(20.10f), y(12.40f))
                moveTo(x(20.10f), y(3.60f))
                lineTo(x(16.50f), y(12.40f))
            }
            drawPath(xMark, color, style = stroke)
        }

        GURU_SITE_ID -> {
            // 宽椭圆 G：与 123 / LTX 视觉宽度对齐（约 16dp）
            val centerX = 13.0f
            val centerY = 8.0f
            val radiusX = 7.10f
            val radiusY = 4.60f
            drawArc(
                color = color,
                startAngle = 40f,
                sweepAngle = 280f,
                useCenter = false,
                topLeft = Offset(x(centerX - radiusX), y(centerY - radiusY)),
                size = Size(radiusX * 2f * unit, radiusY * 2f * unit),
                style = stroke
            )
            val lowerRightX = centerX + radiusX * kotlin.math.cos(Math.toRadians(40.0)).toFloat()
            val lowerRightY = centerY + radiusY * kotlin.math.sin(Math.toRadians(40.0)).toFloat()
            val bar = Path().apply {
                moveTo(x(lowerRightX), y(lowerRightY))
                lineTo(x(lowerRightX), y(centerY))
                lineTo(x(centerX - 0.30f), y(centerY))
            }
            drawPath(bar, color, style = stroke)
        }
    }
}
