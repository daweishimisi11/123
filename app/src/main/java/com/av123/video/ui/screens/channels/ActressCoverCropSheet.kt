package com.av123.video.ui.screens.channels

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import com.av123.video.R
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.repository.ActressAvatarStore
import com.av123.video.ui.components.AppDialog
import com.av123.video.ui.components.AppGlassSheet
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.GlassSurfacePresets
import com.av123.video.ui.components.LocalCurrentOverlayZIndex
import com.av123.video.ui.components.LocalOverlayHazeState
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_CROP_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.4f
private const val MAX_REMOTE_CROP_DECODE_PX = 2048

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

/**
 * TPDB 返图选择器：以 2 列竖向卡片网格展示当前创作者返回的全部可用图片，
 * 支持后台补拉完整详情返图并无缝衔接头像截取弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TpdbImagePickerSheet(
    imageUrls: List<String>,
    isLoading: Boolean,
    errorMessage: String? = null,
    onSelectImageUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val distinctUrls = remember(imageUrls) {
        imageUrls.map { it.trim() }.filter { it.isNotBlank() }.distinct()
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.actress_tpdb_image_picker_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (distinctUrls.isNotEmpty()) {
                    Text(
                        text = "${distinctUrls.size} 张",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isLoading) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LinearProgressIndicator(modifier = Modifier.weight(1f))
                    Text(
                        text = stringResource(R.string.actress_tpdb_image_picker_loading),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Surface(
                    shape = AppShapes.Medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (distinctUrls.isEmpty() && !isLoading) {
                Text(
                    text = stringResource(R.string.actress_tpdb_image_picker_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            } else if (distinctUrls.isNotEmpty()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    gridItems(distinctUrls, key = { it }) { url ->
                        val imageReq = remember(url) {
                            ImageRequest.Builder(context.applicationContext)
                                .data(url)
                                .crossfade(true)
                                .build()
                        }
                        Surface(
                            shape = AppShapes.Medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.75f)
                                .clip(AppShapes.Medium)
                                .clickable { onSelectImageUrl(url) }
                        ) {
                            AsyncImage(
                                model = imageReq,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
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
    val scope = rememberCoroutineScope()
    val sourceKey: Any? = video ?: imageUrl?.trim()
    val isRemoteUrl = video == null
    var loadedBitmap by remember(sourceKey) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(sourceKey) { mutableStateOf(true) }
    var loadFailed by remember(sourceKey) { mutableStateOf(false) }

    var cropBoxPx by remember { mutableFloatStateOf(0f) }
    // 高频手势帧直接写 FloatState（零协程派发、零整弹窗重组），仅双击缩放/重置走弹簧动画
    var zoom by remember(sourceKey) { mutableFloatStateOf(1f) }
    var offsetX by remember(sourceKey) { mutableFloatStateOf(0f) }
    var offsetY by remember(sourceKey) { mutableFloatStateOf(0f) }
    var isGestureActive by remember(sourceKey) { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }

    val gridAlpha by animateFloatAsState(
        targetValue = if (isGestureActive) 0.52f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cropGridAlpha"
    )

    LaunchedEffect(sourceKey) {
        isLoading = true
        loadFailed = false
        loadedBitmap = null
        val loader = context.imageLoader
        val result = if (video != null) {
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
                    .size(MAX_REMOTE_CROP_DECODE_PX)
                    .precision(Precision.INEXACT)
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
        return clampCropOffsets(
            imageWidth = bmp.width,
            imageHeight = bmp.height,
            cropBoxPx = cropBoxPx,
            zoom = targetZoom,
            rawOffsetX = rawX,
            rawOffsetY = rawY
        )
    }

    fun animateTransformTo(bmp: Bitmap, targetZoom: Float, targetRawX: Float, targetRawY: Float) {
        settleJob?.cancel()
        val clampedZoom = targetZoom.coerceIn(1f, MAX_CROP_ZOOM)
        val (targetX, targetY) = clampOffsets(bmp, clampedZoom, targetRawX, targetRawY)
        val startZoom = zoom
        val startX = offsetX
        val startY = offsetY
        settleJob = scope.launch {
            val anim = Animatable(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = Spring.StiffnessMedium
                )
            ) {
                val t = value
                zoom = startZoom + (clampedZoom - startZoom) * t
                offsetX = startX + (targetX - startX) * t
                offsetY = startY + (targetY - startY) * t
            }
        }
    }

    AppDialog(onDismissRequest = onDismiss) {
        val glassMode = LocalLiquidGlassMode.current
        val overlayHazeState = LocalOverlayHazeState.current
        val overlayZIndex = LocalCurrentOverlayZIndex.current
        val glassStyle = GlassStyles.alertStyle(mode = glassMode)
        AppGlassSheet(
            overlayHazeState = overlayHazeState,
            overlayZIndex = if (overlayZIndex > 0f) overlayZIndex else 1f,
            style = glassStyle,
            shape = AppShapes.ExtraLarge,
            elevation = GlassSurfacePresets.SheetOrDialog,
            fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            fallbackTonalElevation = 6.dp,
            glassBorder = BorderStroke(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)
            ),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 420.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.actress_cover_crop_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (loadedBitmap != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.1f×", zoom),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(AppShapes.Large)
                        .background(Color.Black)
                        .onSizeChanged { cropBoxPx = minOf(it.width, it.height).toFloat() },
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
                                text = stringResource(
                                    if (isRemoteUrl) R.string.actress_cover_crop_loading_image
                                    else R.string.actress_cover_crop_loading
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.8f)
                            )
                        }
                        loadFailed || bmp == null -> Text(
                            text = stringResource(
                                if (isRemoteUrl) R.string.actress_cover_crop_image_failed
                                else R.string.actress_cover_crop_failed
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(16.dp)
                        )
                        else -> {
                            val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    // 1) 即时跟手的单指拖动 + 双指围绕指尖中心缩放（置于双击前，拖动立即消费避免迟滞）
                                    .pointerInput(bmp) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            settleJob?.cancel()
                                            isGestureActive = true
                                            try {
                                                do {
                                                    val event = awaitPointerEvent()
                                                    val pressedCount = event.changes.count { it.pressed }
                                                    if (pressedCount == 0) break
                                                    val gestureZoom = event.calculateZoom()
                                                    val pan = event.calculatePan()
                                                    val centroid = event.calculateCentroid(useCurrent = true)
                                                    val hasTransform = abs(gestureZoom - 1f) > 0.0001f ||
                                                        pan.x != 0f || pan.y != 0f
                                                    if (hasTransform) {
                                                        val boxCenter = Offset(size.width / 2f, size.height / 2f)
                                                        val nextZoom = (zoom * gestureZoom).coerceIn(1f, MAX_CROP_ZOOM)
                                                        val (rawX, rawY) = computeFocalZoomOffset(
                                                            currentZoom = zoom,
                                                            targetZoom = nextZoom,
                                                            currentOffsetX = offsetX,
                                                            currentOffsetY = offsetY,
                                                            centroid = if (centroid == Offset.Unspecified) boxCenter else centroid,
                                                            boxCenter = boxCenter,
                                                            pan = pan
                                                        )
                                                        val (cx, cy) = clampOffsets(bmp, nextZoom, rawX, rawY)
                                                        zoom = nextZoom
                                                        offsetX = cx
                                                        offsetY = cy
                                                        event.changes.forEach { change ->
                                                            if (change.positionChanged()) {
                                                                change.consume()
                                                            }
                                                        }
                                                    }
                                                } while (event.changes.any { it.pressed })
                                            } finally {
                                                isGestureActive = false
                                            }
                                        }
                                    }
                                    // 2) 双击快速缩放（以点击位置为锚点 1× ↔ 2.4×）
                                    .pointerInput(bmp) {
                                        detectTapGestures(
                                            onDoubleTap = { tapOffset ->
                                                val boxCenter = Offset(size.width / 2f, size.height / 2f)
                                                if (zoom > 1.25f) {
                                                    animateTransformTo(bmp, 1f, 0f, 0f)
                                                } else {
                                                    val (rawX, rawY) = computeFocalZoomOffset(
                                                        currentZoom = zoom,
                                                        targetZoom = DOUBLE_TAP_ZOOM,
                                                        currentOffsetX = offsetX,
                                                        currentOffsetY = offsetY,
                                                        centroid = tapOffset,
                                                        boxCenter = boxCenter,
                                                        pan = Offset.Zero
                                                    )
                                                    animateTransformTo(bmp, DOUBLE_TAP_ZOOM, rawX, rawY)
                                                }
                                            }
                                        )
                                    }
                                    // 缓存镂空遮罩 Path，避免 120Hz 拖动每帧执行 Boolean Path.combine
                                    .drawWithCache {
                                        val boxW = size.width
                                        val boxH = size.height
                                        val circleSize = minOf(boxW, boxH)
                                        val circleLeft = (boxW - circleSize) / 2f
                                        val circleTop = (boxH - circleSize) / 2f
                                        val circleRect = ComposeRect(
                                            circleLeft,
                                            circleTop,
                                            circleLeft + circleSize,
                                            circleTop + circleSize
                                        )
                                        val fullRect = Path().apply { addRect(ComposeRect(0f, 0f, boxW, boxH)) }
                                        val circlePath = Path().apply { addOval(circleRect) }
                                        val scrimPath = Path.combine(PathOperation.Difference, fullRect, circlePath)
                                        val ringStroke = Stroke(width = 1.5.dp.toPx())
                                        val gridStroke = 0.75.dp.toPx()
                                        val ringRadius = circleSize / 2f - 0.75.dp.toPx()
                                        val center = Offset(boxW / 2f, boxH / 2f)

                                        onDrawBehind {
                                            val baseScale = max(
                                                boxW / bmp.width.toFloat(),
                                                boxH / bmp.height.toFloat()
                                            )
                                            val totalScale = baseScale * zoom
                                            val drawW = bmp.width * totalScale
                                            val drawH = bmp.height * totalScale
                                            val drawLeft = (boxW - drawW) / 2f + offsetX
                                            val drawTop = (boxH - drawH) / 2f + offsetY

                                            // 浮点变换绘制，消除 IntOffset/IntSize 取整造成的 1px 抖动
                                            withTransform({
                                                translate(left = drawLeft, top = drawTop)
                                                scale(scaleX = totalScale, scaleY = totalScale, pivot = Offset.Zero)
                                            }) {
                                                drawImage(image = imageBitmap)
                                            }

                                            // 拖动/缩放期间淡入圆内三分线辅助参考
                                            val currentGridAlpha = gridAlpha
                                            if (currentGridAlpha > 0.01f) {
                                                val gridColor = Color.White.copy(alpha = currentGridAlpha)
                                                clipPath(circlePath) {
                                                    for (i in 1..2) {
                                                        val fx = circleLeft + circleSize * (i / 3f)
                                                        val fy = circleTop + circleSize * (i / 3f)
                                                        drawLine(
                                                            color = gridColor,
                                                            start = Offset(fx, circleTop),
                                                            end = Offset(fx, circleTop + circleSize),
                                                            strokeWidth = gridStroke
                                                        )
                                                        drawLine(
                                                            color = gridColor,
                                                            start = Offset(circleLeft, fy),
                                                            end = Offset(circleLeft + circleSize, fy),
                                                            strokeWidth = gridStroke
                                                        )
                                                    }
                                                }
                                            }

                                            drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.56f))
                                            drawCircle(
                                                color = Color.White.copy(alpha = 0.9f),
                                                radius = ringRadius,
                                                center = center,
                                                style = ringStroke
                                            )
                                        }
                                    }
                            )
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
                            settleJob?.cancel()
                            val clampedZoom = nextZoom.coerceIn(1f, MAX_CROP_ZOOM)
                            val ratio = if (zoom > 0f) clampedZoom / zoom else 1f
                            val (cx, cy) = clampOffsets(bmp, clampedZoom, offsetX * ratio, offsetY * ratio)
                            zoom = clampedZoom
                            offsetX = cx
                            offsetY = cy
                        },
                        valueRange = 1f..MAX_CROP_ZOOM,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onReselect,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = reselectLabel, maxLines = 1, softWrap = false)
                    }
                    if (loadedBitmap != null) {
                        TextButton(
                            onClick = {
                                loadedBitmap?.let { bmp ->
                                    animateTransformTo(bmp, 1f, 0f, 0f)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = stringResource(R.string.actress_cover_crop_reset),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.common_cancel),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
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
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.common_save),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/**
 * 以手指中心（或双击点）[centroid] 为锚点计算缩放 + 平移后的新偏移，
 * 确保手指按住的图像像素在缩放过程中保持贴合不漂移。
 */
internal fun computeFocalZoomOffset(
    currentZoom: Float,
    targetZoom: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
    centroid: Offset,
    boxCenter: Offset,
    pan: Offset
): Pair<Float, Float> {
    val safeCurrent = currentZoom.coerceAtLeast(0.0001f)
    val ratio = targetZoom / safeCurrent
    val relX = centroid.x - boxCenter.x
    val relY = centroid.y - boxCenter.y
    val nextX = (currentOffsetX - relX) * ratio + relX + pan.x
    val nextY = (currentOffsetY - relY) * ratio + relY + pan.y
    return nextX to nextY
}

internal fun clampCropOffsets(
    imageWidth: Int,
    imageHeight: Int,
    cropBoxPx: Float,
    zoom: Float,
    rawOffsetX: Float,
    rawOffsetY: Float
): Pair<Float, Float> {
    if (cropBoxPx <= 0f || imageWidth <= 0 || imageHeight <= 0) return 0f to 0f
    val baseScale = max(cropBoxPx / imageWidth.toFloat(), cropBoxPx / imageHeight.toFloat())
    val totalScale = baseScale * zoom.coerceAtLeast(1f)
    val maxDx = ((imageWidth * totalScale) - cropBoxPx).coerceAtLeast(0f) / 2f
    val maxDy = ((imageHeight * totalScale) - cropBoxPx).coerceAtLeast(0f) / 2f
    return rawOffsetX.coerceIn(-maxDx, maxDx) to rawOffsetY.coerceIn(-maxDy, maxDy)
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

    val clampedLeft = srcLeft.roundToInt().coerceIn(0, (source.width - 1).coerceAtLeast(0))
    val clampedTop = srcTop.roundToInt().coerceIn(0, (source.height - 1).coerceAtLeast(0))
    val clampedRight = srcRight.roundToInt().coerceIn((clampedLeft + 1).coerceAtMost(source.width), source.width)
    val clampedBottom = srcBottom.roundToInt().coerceIn((clampedTop + 1).coerceAtMost(source.height), source.height)
    val srcRect = Rect(clampedLeft, clampedTop, clampedRight, clampedBottom)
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
