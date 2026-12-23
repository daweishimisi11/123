package com.av123.video.ui.components.player

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.PlaybackException
import com.av123.video.R
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.ui.components.DiagnosticLogDialog
import com.av123.video.ui.components.copyDiagnosticText
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 长按快放提示：顶部居中的紧凑胶囊（快进图标 + “2X”），
 * 半透明深色底，尺寸尽量小，不遮挡画面主体。
 */
@Composable
internal fun LongPressSpeedBadge(speed: Float) {
    Row(
        modifier = Modifier
            .clip(AppShapes.ExtraLarge)
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "${formatPlaybackSpeed(speed)}X",
            color = Color.White,
            fontSize = AppTypeScale.Label,
            fontWeight = FontWeight.Bold
        )
        AnimatedFastForwardArrows(modifier = Modifier.size(width = 17.dp, height = 13.dp))
    }
}

/**
 * 快放提示的动态双箭头“»”：两个右箭头错开半个周期，
 * 依次变亮并轻微向右挪动，形成持续“向右冲刺”的速度感。
 * 仅在快放胶囊组合期间存在，松手移除后循环动画自动停止。
 */
@Composable
private fun AnimatedFastForwardArrows(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "fastForward")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = Motion.PULSE_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "progress"
    )
    val density = LocalDensity.current
    val stepPx = remember(density) { with(density) { 5.dp.toPx() } }
    val jitterPx = remember(density) { with(density) { 1.5.dp.toPx() } }

    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        repeat(2) { index ->
            // 两个箭头错开 0.5 个周期，保证任意时刻都有一个在“冲刺”
            val phase = (progress + index * 0.5f) % 1f
            // 三角波：周期中段最亮、两端最暗
            val pulse = 1f - kotlin.math.abs(phase * 2f - 1f)
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.3f + 0.7f * pulse),
                modifier = Modifier
                    .size(13.dp)
                    .graphicsLayer {
                        translationX = index * stepPx + (phase - 0.5f) * jitterPx
                    }
            )
        }
    }
}

/**
 * 拖动进度条时跟随小圆点显示的胶囊：
 * 深色圆角底 + 单行白色时间文案（横滑微调时附带相对起点的秒数变化），尺寸按文案内容自适应。
 * [timeText] 为 null 时不显示绝对时间；两者皆空时不渲染，避免与底栏同步时间重复。
 */
@Composable
internal fun SeekTimeBubble(
    timeText: String? = null,
    deltaText: String? = null,
    modifier: Modifier = Modifier
) {
    val hasTime = !timeText.isNullOrBlank()
    val hasDelta = !deltaText.isNullOrBlank()
    if (!hasTime && !hasDelta) return
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.58f))
            .padding(horizontal = 9.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (hasTime) {
            Text(
                text = timeText.orEmpty(),
                color = Color.White,
                fontSize = AppTypeScale.Caption,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 1
            )
        }
        if (hasDelta) {
            Text(
                text = deltaText.orEmpty(),
                color = MaterialTheme.colorScheme.primary,
                fontSize = AppTypeScale.Caption,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 1
            )
        }
    }
}

/**
 * 双击左/右半屏快退快进的反馈浮层：与长按 2× 提示同款深色胶囊，
 * 横向排列 10 秒跳转图标与累加后的秒数（如 -10s/+10s/+20s/+30s），
 * 出现与换向时带弹性放大动画，同向连击时轻脉冲提醒；
 * 由调用方对齐到画面顶部中央，与长按 2× 提示同位置。
 *
 * @param direction -1=快退（左），1=快进（右）
 * @param seconds 当前窗口内同向累加的实际跳转秒数
 * @param seq 连续双击递增序号，用于同向连击时触发轻脉冲动画
 */
@Composable
internal fun DoubleSeekFeedback(
    direction: Int,
    seconds: Int = 10,
    seq: Long = 1L,
    modifier: Modifier = Modifier
) {
    val scale = remember { Animatable(0.6f) }
    var lastDirection by remember { mutableIntStateOf(0) }
    LaunchedEffect(direction, seq) {
        val startScale = if (lastDirection != direction) 0.6f else 0.88f
        lastDirection = direction
        scale.snapTo(startScale)
        scale.animateTo(
            targetValue = 1f,
            animationSpec = Motion.PopSpring
        )
    }
    val isRewind = direction < 0
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clip(AppShapes.ExtraLarge)
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = if (isRewind) AppIcons.Replay10 else AppIcons.Forward10,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = if (isRewind) "-${seconds}s" else "+${seconds}s",
            color = Color.White,
            fontSize = AppTypeScale.Label,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * 全屏左侧上下滑动亮度 / 右侧上下滑动音量的对侧竖向指示条：
 * 顶部百分比 + 中间自底向上平滑填充竖条 + 底部图标，玻璃质感深色胶囊不遮挡画面中央。
 */
@Composable
internal fun GestureLevelOverlay(
    side: VerticalGestureSide,
    fraction: Float,
    modifier: Modifier = Modifier
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 70, easing = LinearEasing),
        label = "gestureLevelFraction"
    )
    val percent = (clamped * 100f).roundToInt()
    val shape = RoundedCornerShape(24.dp)
    val fillBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        )
    )
    Column(
        modifier = modifier
            .widthIn(min = 50.dp)
            .clip(shape)
            .background(Color(0xFF14161B).copy(alpha = 0.78f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "$percent%",
            color = Color.White,
            fontSize = AppTypeScale.Caption,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .width(6.dp)
                .height(104.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f)),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(animatedFraction)
                    .clip(CircleShape)
                    .background(fillBrush)
            )
        }
        if (side == VerticalGestureSide.BRIGHTNESS) {
            BrightnessSunIcon(modifier = Modifier.size(18.dp))
        } else {
            Icon(
                imageVector = if (percent == 0) AppIcons.VolumeOff else AppIcons.VolumeUp,
                contentDescription = null,
                tint = if (percent == 0) Color.White.copy(alpha = 0.65f) else Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun BrightnessSunIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val innerRadius = size.minDimension * 0.22f
        val rayStart = size.minDimension * 0.34f
        val rayEnd = size.minDimension * 0.46f
        val stroke = Stroke(width = size.minDimension * 0.1f, cap = StrokeCap.Round)
        drawCircle(
            color = Color.White,
            radius = innerRadius,
            center = center,
            style = stroke
        )
        repeat(8) { i ->
            val angle = i * (PI / 4.0)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            drawLine(
                color = Color.White,
                start = Offset(center.x + rayStart * cosA, center.y + rayStart * sinA),
                end = Offset(center.x + rayEnd * cosA, center.y + rayEnd * sinA),
                strokeWidth = size.minDimension * 0.1f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
internal fun ErrorOverlay(
    error: PlaybackException?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    playbackUrl: String = "",
    playbackHeaders: Map<String, String> = emptyMap(),
    diagnosticEntry: DiagnosticLogEntry? = null
) {
    val context = LocalContext.current
    val details = remember(error, playbackUrl, playbackHeaders) {
        describePlaybackError(
            context = context,
            error = error,
            fallbackUrl = playbackUrl,
            fallbackHeaders = playbackHeaders
        )
    }
    var showDetailDialog by remember { mutableStateOf(false) }
    var copied by remember(error) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000L)
            copied = false
        }
    }
    val copyableText = remember(diagnosticEntry, details, error) {
        diagnosticEntry?.formatForCopy() ?: buildString {
            appendLine("===== 播放失败排查日志 =====")
            appendLine("原因: ${details.userMessage}")
            if (details.technicalLine.isNotBlank()) appendLine("错误码: ${details.technicalLine}")
            if (details.failingUrl.isNotBlank()) appendLine("请求URL: ${details.failingUrl}")
            if (details.requestHeaders.isNotEmpty()) {
                appendLine("请求头:")
                details.requestHeaders.forEach { (k, v) -> appendLine("  $k: $v") }
            }
            if (details.responseSnippet.isNotBlank()) {
                appendLine("响应片段:")
                appendLine(details.responseSnippet)
            }
            if (details.stackTrace.isNotBlank()) {
                appendLine("异常堆栈:")
                appendLine(details.stackTrace)
            }
        }.trimEnd()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 轻遮罩：保留一点画面信息，视觉重心交给卡片
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center
    ) {
        // 160ms 淡入 + 轻微放大，避免失败卡片硬切出现
        val visibleState = remember {
            MutableTransitionState(false).apply { targetState = true }
        }
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(tween(ERROR_OVERLAY_ENTER_MS)) +
                scaleIn(tween(ERROR_OVERLAY_ENTER_MS), initialScale = 0.96f)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    // 全屏横屏时也保持卡片宽度，不铺满整块画面
                    .widthIn(max = 380.dp)
                    .fillMaxWidth(0.86f)
                    .clip(AppShapes.ExtraLarge)
                    .background(Color(0xFF17181D).copy(alpha = 0.96f))
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.08f),
                        shape = AppShapes.ExtraLarge
                    )
                    // 详情页播放器高度有限：极端字号下仍可滚动到重试按钮
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.player_error_title),
                    color = Color.White,
                    fontSize = AppTypeScale.OverlayTitle,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = details.userMessage,
                    color = Color.White.copy(alpha = 0.84f),
                    fontSize = AppTypeScale.Body,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                val techLine = diagnosticEntry?.shortTechnicalLine().orEmpty()
                    .ifBlank { details.technicalLine }
                if (techLine.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = techLine,
                        color = Color.White.copy(alpha = 0.50f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.player_retry),
                            fontSize = AppTypeScale.Body,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            copyDiagnosticText(context, copyableText)
                            copied = true
                        },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Color.White.copy(alpha = 0.92f)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        if (copied) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = stringResource(
                                if (copied) R.string.common_log_copied else R.string.common_copy_log
                            ),
                            fontSize = AppTypeScale.Body
                        )
                    }
                }
                TextButton(
                    onClick = { showDetailDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.common_view_details),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }

    if (showDetailDialog) {
        DiagnosticLogDialog(
            logText = copyableText,
            onDismiss = { showDetailDialog = false }
        )
    }
}

/**
 * 隔离进度读取的缓冲健康胶囊包装：将 [PlaybackProgressState] 读取下沉到叶子节点。
 */
@Composable
internal fun PlayerBufferHealthBadge(
    progressState: PlaybackProgressState,
    modifier: Modifier = Modifier
) {
    BufferHealthBadge(
        bufferSeconds = computeBufferHealthSeconds(
            positionMs = progressState.positionMs,
            bufferedPositionMs = progressState.bufferedPositionMs
        ),
        modifier = modifier
    )
}

/**
 * 全屏左上角轻量级缓冲健康胶囊：
 * 紧贴屏幕最左侧留白区展示状态小圆点 + 等宽数字秒数（如 12.4s），
 * 体积尽量精简，避免侵占 16:9 视频画面区域。
 */
@Composable
internal fun BufferHealthBadge(
    bufferSeconds: Float,
    modifier: Modifier = Modifier
) {
    val level = resolveBufferHealthLevel(bufferSeconds)
    val dotColor by animateColorAsState(
        targetValue = when (level) {
            BufferHealthLevel.GOOD -> Color(0xFF4ADE80)
            BufferHealthLevel.FAIR -> Color(0xFFFBBF24)
            BufferHealthLevel.LOW -> Color(0xFFF87171)
        },
        animationSpec = tween(durationMillis = 250),
        label = "bufferHealthDot"
    )
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.34f))
            .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = formatBufferHealthSeconds(bufferSeconds),
            color = Color.White.copy(alpha = 0.92f),
            fontSize = AppTypeScale.Caption,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1
        )
    }
}

/**
 * 全屏右上角轻量级实时网速胶囊：与左上角 [BufferHealthBadge] 同款半透明圆角底与等宽数字，
 * 不呼出控制栏时也常驻显示当前应用下行网速。
 */
@Composable
internal fun NetworkSpeedBadge(
    speedText: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.34f))
            .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = speedText,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = AppTypeScale.Caption,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1
        )
    }
}
