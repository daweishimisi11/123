package com.av123.video.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import java.util.concurrent.ConcurrentHashMap

/**
 * 三站顶栏切换胶囊统一矢量图标（设计稿归档于 `docs/designs/v2.5.0-site-switcher-icons/`）：
 * - 画布统一 `32×20`（宽高比 `1.6:1`），纯单色填充路径，默认展示 `32×20dp`；
 * - `123`（`123-b-script.svg`）与 `GURU`（`guru-c.svg`）使用 `EvenOdd` 镂空；
 * - `LTX`（`ltx-a.svg`）使用 `NonZero` 实心斜切路径。
 */
private const val ICON_DESIGN_WIDTH = 32f
private const val ICON_DESIGN_HEIGHT = 20f

internal val SiteSwitcherIconWidth = ICON_DESIGN_WIDTH.dp
internal val SiteSwitcherIconHeight = ICON_DESIGN_HEIGHT.dp

private data class SiteVectorSpec(
    val pathData: String,
    val evenOdd: Boolean
)

private const val PATH_123_SCRIPT =
    "M10.4 1.3C13.2 1.3 14.9 3.4 16 4.8C17.1 3.4 18.8 1.3 21.6 1.3C24.9 1.3 27.3 5.2 30.2 7.4C31.1 8 31.1 9.4 30.3 10.2C28 12.6 25.8 18.7 16 18.7C6.2 18.7 4 12.6 1.7 10.2C0.9 9.4 0.9 8 1.8 7.4C4.7 5.2 7.1 1.3 10.4 1.3ZM10.7 6.7C10.2 6.5 9.6 6.7 9.1 7.1C8.4 7.7 7.7 8.2 6.9 8.4C6.4 8.6 6.2 9.1 6.5 9.6C6.8 10 7.3 10.1 7.8 9.8C8.3 9.6 8.7 9.3 9 9L7.8 13.3C7.6 13.9 8 14.4 8.6 14.6C9.2 14.7 9.8 14.3 10 13.7L11.4 7.6C11.5 7.2 11.2 6.8 10.7 6.7ZM15.5 6.9C13.7 6.9 12.3 8 12 9.4C11.9 10 12.4 10.5 13 10.5C13.6 10.4 14 10 14.1 9.5C14.3 8.9 14.7 8.5 15.3 8.5C15.9 8.5 16.2 8.9 16.1 9.5C15.8 10.3 15.1 10.9 13.7 11.8L11.6 13.1C11.1 13.4 10.9 14 11.2 14.5C11.5 14.9 12.1 15 12.5 14.7C13.3 14.2 14 14.2 14.7 14.5C15.4 14.8 16.2 14.7 16.7 14.2C17.1 13.9 17.1 13.3 16.7 13C16.4 12.7 15.8 12.7 15.5 13C15.2 13.3 14.9 13.3 14.5 13.1C14.3 13 14.1 12.9 13.9 12.9L15.3 12C16.7 11 17.6 10.2 17.8 9.2C18.1 7.9 17.1 6.9 15.5 6.9ZM22.6 6.6C21.1 6.6 20 7.4 19.5 8.5C19.3 9.1 19.6 9.6 20.2 9.7C20.7 9.8 21.3 9.5 21.4 8.9C21.6 8.4 22 8.1 22.5 8.1C23.1 8.1 23.4 8.5 23.2 9.1C23 9.8 22.4 10.2 21.4 10.2C20.8 10.2 20.4 10.6 20.4 11.2C20.4 11.7 20.8 12.1 21.4 12.1C22.4 12.1 22.8 12.5 22.5 13.1C22.3 13.7 21.6 14 20.8 13.8C20.3 13.7 20 13.4 19.9 13C19.7 12.5 19.2 12.2 18.7 12.4C18.2 12.6 18 13.1 18.2 13.7C18.6 14.7 19.7 15.2 21.1 15.2C22.8 15.2 24.2 14.3 24.6 12.9C24.8 11.9 24.3 11.1 23.4 10.7C24.3 10.2 24.9 9.5 25.1 8.7C25.4 7.4 24.3 6.6 22.6 6.6Z"

private const val PATH_LTX_SLANT =
    "M8.6 2.1C9.3 2.3 9.7 2.9 9.5 3.6L7.2 12.1L11.5 11.2C12.1 11.1 12.7 11.5 12.8 12.1C13 12.7 12.6 13.3 11.9 13.5L5.8 14.8C5.1 15 4.4 14.5 4.2 13.8C4.1 13.5 4.1 13.2 4.2 12.9L6.9 2.9C7.1 2.2 7.9 1.8 8.6 2.1ZM11.5 6.4L21.5 4.5C22.2 4.4 22.9 4.8 23 5.6C23.2 6.3 22.7 7 22 7.1L17.9 7.9L14.5 17.5C14.3 18.2 13.5 18.6 12.8 18.3C12 18 11.6 17.2 11.9 16.5L15 8.4L12 9C11.3 9.1 10.6 8.7 10.5 7.9C10.3 7.2 10.8 6.5 11.5 6.4ZM20.1 2.2C20.7 1.8 21.5 2 21.9 2.6L24.2 6.1L26.7 2.5C27.1 1.9 28 1.8 28.6 2.2C29.2 2.6 29.3 3.5 28.9 4.1L25.7 8.8L28.7 13.7C29.1 14.3 28.9 15.2 28.3 15.6C27.7 16 26.8 15.8 26.4 15.1L24 11.2L21.2 15C20.8 15.6 19.9 15.7 19.3 15.3C18.7 14.9 18.6 14 19 13.4L22.3 8.8L19.6 4.1C19.2 3.5 19.4 2.6 20.1 2.2Z"

private const val PATH_GURU_WAVE =
    "M16.4 1.3C20.9 1.3 24.7 2.5 26.8 4.8C27.3 5.4 27 6.3 26.2 6.5H23.6C23.1 6.5 22.6 6.3 22.2 5.9C20.8 4.6 18.8 4 16.5 4C15.8 4 15.1 4.1 14.4 4.2C15.6 5.2 16.4 6.5 16.8 7.6C17.1 8.3 17.8 8.8 18.4 9.1C18.7 9.2 18.7 9.6 18.3 9.8C17.9 10 17.7 10.1 17.5 10.2C17.8 10.4 17.9 10.7 17.6 10.9C17.3 11.1 17.3 11.2 17.5 11.4C17.7 11.6 17.6 12 17.3 12.1C16.9 12.3 16.8 12.5 17 12.9C17.2 13.4 16.9 14 16.3 14.2C15.4 14.5 14.4 14.5 13.5 14.7C12.7 14.9 12.1 15.5 12 16.3C12 16.5 12 16.7 12 16.8C13.4 17.2 14.9 17.3 16.5 17.3C21.1 17.3 24.6 15.5 25.8 12.4H22.2C21.5 12.4 20.9 11.8 20.9 11.1C20.9 10.4 21.5 9.8 22.2 9.8H27.3C28 9.8 28.6 10.4 28.6 11.1C28.6 13.2 27.6 15.2 25.7 16.6C23.5 18.1 20.2 18.7 16.2 18.7C11.1 18.7 7.2 17.4 5.2 15C4 13.6 3.7 12.1 4.4 10.5C4.8 9.6 4.7 8.8 4.4 8C3.9 6.6 4.7 5.2 6.3 4.3C7.2 3.8 8 3.2 9.1 2.7C11.3 1.8 13.8 1.3 16.4 1.3ZM12.8 2.6C10.5 3.1 8.4 4.3 7.1 6.1C6.2 7.4 6.1 8.8 6.5 10.1C6.8 8.7 7.4 7.3 8.5 6C9.7 4.6 11.2 3.5 12.8 2.6ZM12.6 4.1C10.4 4.9 8.7 6.5 8.2 8.4C7.8 9.9 8.1 11.3 7.3 12.8C6.8 13.8 6 14.5 5.1 15C6.7 14.7 8 13.7 8.8 12.2C9.6 10.7 9.4 9.2 9.7 7.8C10.1 6.3 11.2 5 12.6 4.1ZM13.5 5.7C11.8 6.6 10.7 8.1 10.4 9.8C10.2 11.1 10.5 12.3 9.6 13.7C9 14.8 8.1 15.6 7.1 16.2C8.8 15.8 10.2 14.8 11 13.1C11.8 11.6 11.5 10.2 11.8 8.9C12 7.6 12.7 6.5 13.5 5.7ZM14.6 7.6C13.6 8.6 13 10 12.9 11.4C12.8 12.5 12.4 13.5 11.4 14.5C12.7 13.9 13.6 12.8 13.9 11.3C14.2 9.9 14.3 8.6 14.6 7.6Z"

/** 内置站点的语义短标文案（未知站点返回 null 并回退为普通文字短标） */
internal fun siteSwitcherIconWordmark(siteId: String): String? = when (siteId) {
    DEFAULT_SITE_ID -> "123"
    LTXJAV_SITE_ID -> "LTX"
    GURU_SITE_ID -> "GRU"
    else -> null
}

private fun siteSwitcherVectorSpec(siteId: String): SiteVectorSpec? = when (siteId) {
    DEFAULT_SITE_ID -> SiteVectorSpec(PATH_123_SCRIPT, evenOdd = true)
    LTXJAV_SITE_ID -> SiteVectorSpec(PATH_LTX_SLANT, evenOdd = false)
    GURU_SITE_ID -> SiteVectorSpec(PATH_GURU_WAVE, evenOdd = true)
    else -> null
}

internal fun siteSwitcherHasVectorIcon(siteId: String): Boolean =
    siteSwitcherVectorSpec(siteId) != null

private val vectorPathCache = ConcurrentHashMap<String, Path>()

private fun iconPathFor(siteId: String): Path? {
    val spec = siteSwitcherVectorSpec(siteId) ?: return null
    return vectorPathCache.computeIfAbsent(siteId) {
        PathParser().parsePathString(spec.pathData).toPath().apply {
            fillType = if (spec.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero
        }
    }
}

@Composable
internal fun SiteSwitcherIcon(
    siteId: String,
    tint: Color,
    shadowColor: Color? = null,
    modifier: Modifier = Modifier
) {
    val path = remember(siteId) { iconPathFor(siteId) } ?: return
    Canvas(
        modifier = modifier.size(SiteSwitcherIconWidth, SiteSwitcherIconHeight)
    ) {
        val scale = minOf(size.width / ICON_DESIGN_WIDTH, size.height / ICON_DESIGN_HEIGHT)
        val originX = (size.width - ICON_DESIGN_WIDTH * scale) / 2f
        val originY = (size.height - ICON_DESIGN_HEIGHT * scale) / 2f
        if (shadowColor != null && shadowColor.alpha > 0f) {
            drawSiteIconPath(
                path = path,
                color = shadowColor,
                scale = scale,
                topLeft = Offset(originX, originY + 0.55f * density)
            )
        }
        drawSiteIconPath(
            path = path,
            color = tint,
            scale = scale,
            topLeft = Offset(originX, originY)
        )
    }
}

private fun DrawScope.drawSiteIconPath(
    path: Path,
    color: Color,
    scale: Float,
    topLeft: Offset
) {
    withTransform({
        translate(left = topLeft.x, top = topLeft.y)
        scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
    }) {
        drawPath(path, color)
    }
}
