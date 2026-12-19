package com.av123.video.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.ui.icons.AppIcons

/**
 * 全屏可缩放封面大图弹窗：
 * - 优先加载 `s800` 高清封面（以卡片缓存图作无闪烁占位），支持回退 `fallbackCoverUrl`；
 * - 支持双指捏合缩放（1x–4x）、双击放大/还原、放大后单指拖拽平移；
 * - 未放大时轻触屏幕或点击右上角按钮关闭。
 */
@Composable
fun ZoomableCoverDialog(
    coverUrl: String,
    fallbackCoverUrl: String = "",
    codeOrId: String = "",
    isStandard123: Boolean = true,
    isManualCover: Boolean = false,
    caption: String = "",
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var useFallback by remember(coverUrl, fallbackCoverUrl) { mutableStateOf(false) }
    val activeUrl = when {
        useFallback && fallbackCoverUrl.isNotBlank() -> fallbackCoverUrl
        coverUrl.isNotBlank() -> coverUrl
        else -> fallbackCoverUrl
    }
    val imageModel = remember(activeUrl, fallbackCoverUrl, codeOrId, isStandard123, isManualCover, useFallback) {
        if (activeUrl.isBlank()) {
            null
        } else {
            CoverCacheManager.buildHighResImageRequest(
                context = context,
                rawCoverUrl = activeUrl,
                fallbackCoverUrl = if (useFallback) "" else fallbackCoverUrl,
                codeOrId = codeOrId,
                isStandard123 = isStandard123 && !useFallback,
                placeholderCardUrl = CoverUrlPolicy.toCardResolutionUrl(activeUrl),
                isManualCover = isManualCover
            )
        }
    }

    var scale by remember(activeUrl) { mutableFloatStateOf(1f) }
    var offset by remember(activeUrl) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    fun clampOffset(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) {
            return Offset.Zero
        }
        val maxX = containerSize.width * (targetScale - 1f) / 2f
        val maxY = containerSize.height * (targetScale - 1f) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY)
        )
    }

    AppDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .onSizeChanged { containerSize = it }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            if (scale <= 1.02f) {
                                onDismiss()
                            } else {
                                scale = 1f
                                offset = Offset.Zero
                            }
                        },
                        onDoubleTap = { tapOffset ->
                            if (scale > 1.05f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                val target = 2.5f
                                val centerX = containerSize.width / 2f
                                val centerY = containerSize.height / 2f
                                val rawOffset = Offset(
                                    x = (centerX - tapOffset.x) * (target - 1f),
                                    y = (centerY - tapOffset.y) * (target - 1f)
                                )
                                scale = target
                                offset = clampOffset(rawOffset, target)
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val newScale = (scale * zoom).coerceIn(1f, 4f)
                        val newOffset = if (newScale > 1.01f) {
                            clampOffset(offset + pan, newScale)
                        } else {
                            Offset.Zero
                        }
                        scale = newScale
                        offset = newOffset
                    }
                }
        ) {
            if (imageModel != null) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = caption.ifBlank { null },
                    contentScale = ContentScale.Fit,
                    onError = {
                        if (!useFallback &&
                            fallbackCoverUrl.isNotBlank() &&
                            fallbackCoverUrl != activeUrl
                        ) {
                            useFallback = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 48.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                )
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.52f), CircleShape)
            ) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = null,
                    tint = Color.White
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (caption.isNotBlank()) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.92f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                Text(
                    text = "双击或双指缩放 · 轻触空白关闭",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.58f),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
