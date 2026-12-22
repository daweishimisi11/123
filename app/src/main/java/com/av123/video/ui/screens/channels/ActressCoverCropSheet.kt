package com.av123.video.ui.screens.channels

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.av123.video.R
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.repository.ActressAvatarStore
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.theme.AppShapes
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 选定视频封面或自定义图片链接后手动截取高分辨率 1:1 JPG 创作者头像的完整流程：
 * 1) 封面选择器直接展示大图（无番号与标题文字干扰）；
 * 2) 选中封面或传入图片链接后进入带圆形遮罩预览的 1:1 自由缩放拖拽裁剪弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActressCoverPickerSheet(
    videos: List<Video>,
    onSelectVideo: (Video) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val coverVideos = remember(videos) {
        videos.filter { it.coverUrl.isNotBlank() || it.fallbackCoverUrl.isNotBlank() }
    }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.actress_cover_picker_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (coverVideos.isEmpty()) {
                Text(
                    text = stringResource(R.string.actress_cover_picker_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(coverVideos, key = { "${it.siteId}|${it.id}|${it.coverUrl}" }) { video ->
                        val rawUrl = video.coverUrl.ifBlank { video.fallbackCoverUrl }
                        val imageReq = remember(rawUrl, video.fallbackCoverUrl, video.id, video.isManualCover) {
                            CoverCacheManager.buildHighResImageRequest(
                                context = context,
                                rawCoverUrl = rawUrl,
                                fallbackCoverUrl = video.fallbackCoverUrl,
                                codeOrId = video.code.ifBlank { video.id },
                                isStandard123 = CoverCacheManager.isStandard123Cover(video),
                                placeholderCardUrl = CoverCacheManager.resolveCardDisplayUrl(context, rawUrl),
                                isManualCover = video.isManualCover
                            )
                        }
                        Surface(
                            shape = AppShapes.Medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppShapes.Medium)
                                .clickable { onSelectVideo(video) }
                        ) {
                            AsyncImage(
                                model = imageReq,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActressAvatarCropDialog(
    video: Video? = null,
    imageUrl: String? = null,
    reselectLabel: String = stringResource(R.string.actress_cover_crop_reselect),
    onReselect: () -> Unit,
    onDismiss: () -> Unit,
    onConfirmBitmap: (Bitmap) -> Unit
) {
    val context = LocalContext.current
    val sourceKey: Any? = video ?: imageUrl?.trim()
    var loadedBitmap by remember(sourceKey) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(sourceKey) { mutableStateOf(true) }
    var loadFailed by remember(sourceKey) { mutableStateOf(false) }

    var cropBoxPx by remember { mutableFloatStateOf(0f) }
    var zoom by remember(sourceKey) { mutableFloatStateOf(1f) }
    var offsetX by remember(sourceKey) { mutableFloatStateOf(0f) }
    var offsetY by remember(sourceKey) { mutableFloatStateOf(0f) }

    LaunchedEffect(sourceKey) {
        isLoading = true
        loadFailed = false
        loadedBitmap = null
        val loader = context.imageLoader
        var result = if (video != null) {
            val primaryUrl = video.coverUrl.ifBlank { video.fallbackCoverUrl }
            val primaryReq = CoverCacheManager.buildHighResImageRequest(
                context = context,
                rawCoverUrl = primaryUrl,
                fallbackCoverUrl = video.fallbackCoverUrl,
                codeOrId = video.code.ifBlank { video.id },
                isStandard123 = CoverCacheManager.isStandard123Cover(video),
                crossfadeMs = 0,
                isManualCover = video.isManualCover
            ).newBuilder()
                .allowHardware(false)
                .build()
            var res = loader.execute(primaryReq)
            if (res !is SuccessResult &&
                video.fallbackCoverUrl.isNotBlank() &&
                video.fallbackCoverUrl != primaryUrl
            ) {
                val fallbackReq = CoverCacheManager.buildHighResImageRequest(
                    context = context,
                    rawCoverUrl = video.fallbackCoverUrl,
                    codeOrId = video.code.ifBlank { video.id },
                    isStandard123 = false,
                    crossfadeMs = 0,
                    isManualCover = video.isManualCover
                ).newBuilder()
                    .allowHardware(false)
                    .build()
                res = loader.execute(fallbackReq)
            }
            res
        } else {
            val cleanUrl = imageUrl.orEmpty().trim()
            if (cleanUrl.isBlank()) {
                null
            } else {
                val directReq = ImageRequest.Builder(context.applicationContext)
                    .data(cleanUrl)
                    .crossfade(0)
                    .allowHardware(false)
                    .build()
                loader.execute(directReq)
            }
        }
        val bmp = (result as? SuccessResult)?.drawable?.let { drawable ->
            (drawable as? BitmapDrawable)?.bitmap ?: drawable.toBitmap()
        }
        loadedBitmap = bmp
        loadFailed = bmp == null
        isLoading = false
    }

    fun clampOffsets(bmp: Bitmap, targetZoom: Float, rawX: Float, rawY: Float): Pair<Float, Float> {
        if (cropBoxPx <= 0f || bmp.width <= 0 || bmp.height <= 0) return 0f to 0f
        val baseScale = max(cropBoxPx / bmp.width.toFloat(), cropBoxPx / bmp.height.toFloat())
        val totalScale = baseScale * targetZoom
        val maxDx = ((bmp.width * totalScale) - cropBoxPx).coerceAtLeast(0f) / 2f
        val maxDy = ((bmp.height * totalScale) - cropBoxPx).coerceAtLeast(0f) / 2f
        return rawX.coerceIn(-maxDx, maxDx) to rawY.coerceIn(-maxDy, maxDy)
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.actress_cover_crop_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(260.dp)
                        .clip(AppShapes.Large)
                        .background(Color.Black)
                        .onSizeChanged { cropBoxPx = it.width.toFloat() },
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = loadedBitmap
                    when {
                        isLoading -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            Text(
                                text = stringResource(R.string.actress_cover_crop_loading),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.8f)
                            )
                        }
                        loadFailed || bmp == null -> Text(
                            text = stringResource(R.string.actress_cover_crop_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(16.dp)
                        )
                        else -> {
                            val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(bmp) {
                                        detectTransformGestures { _, pan, gestureZoom, _ ->
                                            val nextZoom = (zoom * gestureZoom).coerceIn(1f, 5f)
                                            val (cx, cy) = clampOffsets(
                                                bmp = bmp,
                                                targetZoom = nextZoom,
                                                rawX = offsetX + pan.x,
                                                rawY = offsetY + pan.y
                                            )
                                            zoom = nextZoom
                                            offsetX = cx
                                            offsetY = cy
                                        }
                                    }
                            ) {
                                val boxW = size.width
                                val boxH = size.height
                                val baseScale = max(boxW / bmp.width.toFloat(), boxH / bmp.height.toFloat())
                                val totalScale = baseScale * zoom
                                val drawW = bmp.width * totalScale
                                val drawH = bmp.height * totalScale
                                val drawLeft = (boxW - drawW) / 2f + offsetX
                                val drawTop = (boxH - drawH) / 2f + offsetY

                                drawImage(
                                    image = imageBitmap,
                                    dstOffset = IntOffset(drawLeft.roundToInt(), drawTop.roundToInt()),
                                    dstSize = IntSize(drawW.roundToInt().coerceAtLeast(1), drawH.roundToInt().coerceAtLeast(1))
                                )

                                // 圆形镂空半透明遮罩 + 白色参考圆环
                                val fullRect = Path().apply { addRect(ComposeRect(0f, 0f, boxW, boxH)) }
                                val circleHole = Path().apply {
                                    addOval(ComposeRect(0f, 0f, boxW, boxH))
                                }
                                val scrimPath = Path.combine(PathOperation.Difference, fullRect, circleHole)
                                drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.56f))
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.88f),
                                    radius = (minOf(boxW, boxH) / 2f) - 1.dp.toPx(),
                                    center = Offset(boxW / 2f, boxH / 2f),
                                    style = Stroke(width = 1.5.dp.toPx())
                                )
                            }
                        }
                    }
                }

                if (loadedBitmap != null) {
                    Text(
                        text = stringResource(R.string.actress_cover_crop_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = zoom,
                        onValueChange = { nextZoom ->
                            val bmp = loadedBitmap ?: return@Slider
                            val clampedZoom = nextZoom.coerceIn(1f, 5f)
                            val (cx, cy) = clampOffsets(bmp, clampedZoom, offsetX, offsetY)
                            zoom = clampedZoom
                            offsetX = cx
                            offsetY = cy
                        },
                        valueRange = 1f..5f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onReselect) {
                        Text(reselectLabel)
                    }
                    if (loadedBitmap != null) {
                        TextButton(
                            onClick = {
                                zoom = 1f
                                offsetX = 0f
                                offsetY = 0f
                            }
                        ) {
                            Text(stringResource(R.string.actress_cover_crop_reset))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = loadedBitmap != null && cropBoxPx > 0f,
                onClick = {
                    val bmp = loadedBitmap ?: return@TextButton
                    val cropped = cropSquareAvatarBitmap(
                        source = bmp,
                        cropBoxPx = cropBoxPx,
                        zoom = zoom,
                        offsetX = offsetX,
                        offsetY = offsetY
                    )
                    onConfirmBitmap(cropped)
                }
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

internal fun cropSquareAvatarBitmap(
    source: Bitmap,
    cropBoxPx: Float,
    zoom: Float,
    offsetX: Float,
    offsetY: Float,
    outputSizePx: Int? = null
): Bitmap {
    val safeBox = cropBoxPx.coerceAtLeast(1f)
    val baseScale = max(safeBox / source.width.toFloat(), safeBox / source.height.toFloat())
    val totalScale = (baseScale * zoom.coerceAtLeast(1f)).coerceAtLeast(0.0001f)
    val drawW = source.width * totalScale
    val drawH = source.height * totalScale
    val drawLeft = (safeBox - drawW) / 2f + offsetX
    val drawTop = (safeBox - drawH) / 2f + offsetY

    val srcLeft = ((0f - drawLeft) / totalScale).coerceIn(0f, source.width.toFloat())
    val srcTop = ((0f - drawTop) / totalScale).coerceIn(0f, source.height.toFloat())
    val srcRight = ((safeBox - drawLeft) / totalScale).coerceIn(0f, source.width.toFloat())
    val srcBottom = ((safeBox - drawTop) / totalScale).coerceIn(0f, source.height.toFloat())

    val srcRect = Rect(
        srcLeft.roundToInt().coerceIn(0, (source.width - 1).coerceAtLeast(0)),
        srcTop.roundToInt().coerceIn(0, (source.height - 1).coerceAtLeast(0)),
        srcRight.roundToInt().coerceIn(1, source.width),
        srcBottom.roundToInt().coerceIn(1, source.height)
    )
    val resolvedSize = (outputSizePx ?: ActressAvatarStore.resolveCropOutputSizePx(
        srcRect.width(),
        srcRect.height()
    )).coerceIn(1, ActressAvatarStore.MAX_AVATAR_SIZE_PX)
    val out = createBitmap(resolvedSize, resolvedSize)
    val canvas = AndroidCanvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(source, srcRect, RectF(0f, 0f, resolvedSize.toFloat(), resolvedSize.toFloat()), paint)
    return out
}
