package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.AppHaptics
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 提示语义：决定左侧图标与颜色，不影响容器形状 */
enum class SnackbarTone { Neutral, Success, Removal, Error }

class AppSnackbarVisuals(
    override val message: String,
    val tone: SnackbarTone = SnackbarTone.Neutral,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Short
) : SnackbarVisuals

/**
 * 统一入口：页面不再直接调 showSnackbar，避免各写一处文案与样式。
 *
 * 后进先显示：M3 的 [SnackbarHostState.showSnackbar] 是排队语义，新提示会挂起到当前这条
 * 超时才轮到它。这里先关掉正在显示的那条，新提示立刻占位；被顶掉的调用拿到
 * [SnackbarResult.Dismissed]，所以「撤销」类回调不会因为被顶掉而误触发。
 */
suspend fun SnackbarHostState.showAppSnackbar(
    message: String,
    tone: SnackbarTone = SnackbarTone.Neutral,
    actionLabel: String? = null,
    withDismissAction: Boolean = false,
    duration: SnackbarDuration = SnackbarDuration.Short
): SnackbarResult {
    currentSnackbarData?.dismiss()
    return showSnackbar(
        AppSnackbarVisuals(
            message = message,
            tone = tone,
            actionLabel = actionLabel,
            withDismissAction = withDismissAction,
            duration = duration
        )
    )
}

/** 胶囊与屏幕底 / 底栏之间固定留出的呼吸空间 */
private val SnackbarBottomGap = 48.dp

/** 最多同时在视觉层堆叠展示的提示条数量（含前景主卡片） */
internal const val MAX_VISIBLE_STACK = 3

/** 被顶替的旧提示在前景仍在时保留的最长窥视时长（ms），超时自动清理 */
private const val TRAILING_CARD_LIFETIME_MS = 1500L

/** `showAppSnackbar` 顶替瞬间的短交接窗口（ms），避免旧卡片先闪退再被新卡片推后 */
private const val STACK_HANDOFF_DELAY_MS = 60L

/** 整叠退出淡出时长（ms） */
private const val STACK_EXIT_MS = 180

/** 堆叠层级的纯视觉规格 */
internal data class StackVisualSpec(
    val scale: Float,
    val offsetYDp: Float,
    val alpha: Float
)

/**
 * 计算堆叠第 [stackIndex] 层的缩放、上移（dp）与透明度。
 * `0` 为前景激活卡片；负数钳位到 `0`，超出 [MAX_VISIBLE_STACK] - 1 钳位到最底层。
 */
internal fun calculateStackVisualSpec(stackIndex: Int): StackVisualSpec {
    val clamped = stackIndex.coerceIn(0, MAX_VISIBLE_STACK - 1)
    return when (clamped) {
        0 -> StackVisualSpec(scale = 1f, offsetYDp = 0f, alpha = 1f)
        1 -> StackVisualSpec(scale = 0.94f, offsetYDp = -8f, alpha = 0.78f)
        else -> StackVisualSpec(scale = 0.88f, offsetYDp = -16f, alpha = 0.55f)
    }
}

/**
 * 判断横滑手势是否应消除当前前景提示条。
 * 任一阈值满足即消除，并对非有限值或非正阈值做安全兜底。
 */
internal fun shouldDismissSnackbarBySwipe(
    offsetX: Float,
    velocityX: Float,
    dismissDistancePx: Float,
    dismissVelocityPx: Float
): Boolean {
    val byDistance = dismissDistancePx.isFinite() &&
        dismissDistancePx > 0f &&
        offsetX.isFinite() &&
        abs(offsetX) >= dismissDistancePx
    val byVelocity = dismissVelocityPx.isFinite() &&
        dismissVelocityPx > 0f &&
        velocityX.isFinite() &&
        abs(velocityX) >= dismissVelocityPx
    return byDistance || byVelocity
}

/**
 * 将新提示条插入堆叠顶部并裁剪至 [maxSize]。
 */
internal fun <T> pushSnackbarStackItem(
    current: List<T>,
    item: T,
    maxSize: Int = MAX_VISIBLE_STACK
): List<T> {
    if (maxSize <= 0) return emptyList()
    return (listOf(item) + current).take(maxSize)
}

private data class SnackbarStackEntry(
    val id: Long,
    val visuals: SnackbarVisuals,
    val activeData: SnackbarData?,
    val demotedAtMs: Long
)

private fun currentMonotonicMs(): Long = System.nanoTime() / 1_000_000L

/**
 * 全 App 共用的底部轻提示：胶囊容器 + 左侧状态图标，浮在悬浮底栏上缘之上。
 * 支持 Sonner 风格的轻量堆叠（最多 3 层，仅前景卡片启用完整液态玻璃模糊）与前景横滑消除。
 * 各页面只负责让出底栏与手势条，这一层统一再抬高 48dp，避免任何页面贴底。
 * 未标记语义的普通消息（旧调用点）按中性处理，不显示图标。
 */
@Composable
fun AppSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null
) {
    val currentSnackbarData = hostState.currentSnackbarData
    val accessibilityManager = LocalAccessibilityManager.current
    val motionEnabled = rememberSystemMotionEnabled()
    val haptics = rememberAppHaptics()

    var stack by remember { mutableStateOf<List<SnackbarStackEntry>>(emptyList()) }
    var nextId by remember { mutableLongStateOf(0L) }
    var lastSeenData by remember { mutableStateOf<SnackbarData?>(null) }
    var swipedHeadId by remember { mutableStateOf<Long?>(null) }
    var isStackExiting by remember { mutableStateOf(false) }

    // 替代 M3 SnackbarHost 的自动超时逻辑，避免其 FadeInFadeOutWithScale 干扰堆叠层动画
    LaunchedEffect(currentSnackbarData, accessibilityManager) {
        if (currentSnackbarData != null) {
            val baseDurationMs = when (currentSnackbarData.visuals.duration) {
                SnackbarDuration.Indefinite -> return@LaunchedEffect
                SnackbarDuration.Long -> 10_000L
                SnackbarDuration.Short -> 4_000L
            }
            val adjustedMs = accessibilityManager?.calculateRecommendedTimeoutMillis(
                baseDurationMs,
                containsIcons = true,
                containsText = true,
                containsControls = currentSnackbarData.visuals.actionLabel != null ||
                    currentSnackbarData.visuals.withDismissAction
            ) ?: baseDurationMs
            delay(adjustedMs)
            currentSnackbarData.dismiss()
        }
    }

    // 同步 M3 SnackbarData 生命周期到视觉堆叠
    LaunchedEffect(currentSnackbarData, motionEnabled) {
        val nowMs = currentMonotonicMs()
        if (currentSnackbarData != null) {
            if (currentSnackbarData !== lastSeenData) {
                lastSeenData = currentSnackbarData
                val dismissedId = swipedHeadId
                swipedHeadId = null
                isStackExiting = false
                val demoted = stack
                    .filterNot { it.id == dismissedId }
                    .map { entry ->
                        if (entry.activeData != null) {
                            entry.copy(activeData = null, demotedAtMs = nowMs)
                        } else {
                            entry
                        }
                    }
                val newEntry = SnackbarStackEntry(
                    id = ++nextId,
                    visuals = currentSnackbarData.visuals,
                    activeData = currentSnackbarData,
                    demotedAtMs = nowMs
                )
                stack = pushSnackbarStackItem(demoted, newEntry, MAX_VISIBLE_STACK)
            }
        } else {
            lastSeenData = null
            if (stack.isEmpty()) return@LaunchedEffect

            val wasSwiped = swipedHeadId != null
            stack = stack.map { entry ->
                if (entry.activeData != null) {
                    entry.copy(activeData = null, demotedAtMs = nowMs)
                } else {
                    entry
                }
            }

            if (wasSwiped) {
                if (motionEnabled && stack.size > 1) {
                    isStackExiting = true
                    delay(STACK_EXIT_MS.toLong())
                }
                stack = emptyList()
                isStackExiting = false
                swipedHeadId = null
                return@LaunchedEffect
            }

            // 短交接窗口：若紧接着有新提示顶替，此 Effect 会被取消，旧卡片保留并退居后排
            delay(STACK_HANDOFF_DELAY_MS)
            if (stack.isEmpty()) return@LaunchedEffect
            isStackExiting = true
            if (motionEnabled) {
                delay(STACK_EXIT_MS.toLong())
            }
            stack = emptyList()
            isStackExiting = false
        }
    }

    // 前景仍在展示时，后排旧提示按最长窥视时长自动退出，避免残留死层
    val tailEntries = stack.drop(1)
    LaunchedEffect(tailEntries.map { it.id }, currentSnackbarData == null, isStackExiting) {
        if (currentSnackbarData == null || isStackExiting || tailEntries.isEmpty()) {
            return@LaunchedEffect
        }
        val oldest = tailEntries.last()
        val elapsedMs = currentMonotonicMs() - oldest.demotedAtMs
        val waitMs = (TRAILING_CARD_LIFETIME_MS - elapsedMs).coerceAtLeast(0L)
        delay(waitMs)
        val cutoffMs = currentMonotonicMs() - TRAILING_CARD_LIFETIME_MS
        stack = stack.filterIndexed { index, entry ->
            index == 0 || (entry.id != oldest.id && entry.demotedAtMs > cutoffMs)
        }
    }

    if (stack.isEmpty()) return

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = SnackbarBottomGap),
        contentAlignment = Alignment.BottomCenter
    ) {
        for (stackIndex in stack.lastIndex downTo 0) {
            val entry = stack[stackIndex]
            val isInteractive = stackIndex == 0 &&
                !isStackExiting &&
                entry.activeData != null &&
                entry.activeData === currentSnackbarData
            key(entry.id) {
                StackedSnackbarCard(
                    entry = entry,
                    stackIndex = stackIndex,
                    isInteractive = isInteractive,
                    isStackExiting = isStackExiting,
                    hazeState = hazeState,
                    motionEnabled = motionEnabled,
                    haptics = haptics,
                    onSwipedAway = { entryId, activeData ->
                        swipedHeadId = entryId
                        isStackExiting = true
                        if (activeData != null && activeData === hostState.currentSnackbarData) {
                            activeData.dismiss()
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun StackedSnackbarCard(
    entry: SnackbarStackEntry,
    stackIndex: Int,
    isInteractive: Boolean,
    isStackExiting: Boolean,
    hazeState: HazeState?,
    motionEnabled: Boolean,
    haptics: AppHaptics,
    onSwipedAway: (Long, SnackbarData?) -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val targetSpec = calculateStackVisualSpec(stackIndex)

    val enterAlpha = remember { Animatable(if (motionEnabled) 0f else 1f) }
    val enterOffsetYDp = remember { Animatable(if (motionEnabled) 18f else 0f) }
    val stackScale = remember { Animatable(targetSpec.scale) }
    val stackOffsetYDp = remember { Animatable(targetSpec.offsetYDp) }
    val stackAlpha = remember { Animatable(targetSpec.alpha) }
    val swipeOffsetX = remember { Animatable(0f) }
    var cardWidthPx by remember { mutableFloatStateOf(0f) }

    val latestActiveData by rememberUpdatedState(entry.activeData)
    val latestOnSwipedAway by rememberUpdatedState(onSwipedAway)

    LaunchedEffect(Unit) {
        if (motionEnabled) {
            launch { enterAlpha.animateTo(1f, Motion.overlay()) }
            launch { enterOffsetYDp.animateTo(0f, Motion.SettleSpring) }
        } else {
            enterAlpha.snapTo(1f)
            enterOffsetYDp.snapTo(0f)
        }
    }

    LaunchedEffect(targetSpec, isStackExiting, isInteractive, motionEnabled) {
        val destScale = if (isStackExiting) targetSpec.scale * 0.96f else targetSpec.scale
        val destOffsetYDp = if (isStackExiting) targetSpec.offsetYDp + 12f else targetSpec.offsetYDp
        val destAlpha = if (isStackExiting) 0f else targetSpec.alpha
        if (!motionEnabled) {
            stackScale.snapTo(destScale)
            stackOffsetYDp.snapTo(destOffsetYDp)
            stackAlpha.snapTo(destAlpha)
            if (!isInteractive && stackIndex > 0 && swipeOffsetX.value != 0f) {
                swipeOffsetX.snapTo(0f)
            }
        } else {
            launch { stackScale.animateTo(destScale, Motion.SnappyNoBounceSpring) }
            launch { stackOffsetYDp.animateTo(destOffsetYDp, Motion.SnappyNoBounceSpring) }
            launch {
                stackAlpha.animateTo(
                    destAlpha,
                    if (isStackExiting) Motion.overlay() else Motion.fadeThrough()
                )
            }
            // 若拖动途中被新提示顶替退居后排，回弹归位避免歪斜残留
            if (!isInteractive && stackIndex > 0 && swipeOffsetX.value != 0f) {
                launch { swipeOffsetX.animateTo(0f, Motion.SettleSpring) }
            }
        }
    }

    val minDismissDistancePx = with(density) { 88.dp.toPx() }
    val dismissVelocityPx = with(density) { 600.dp.toPx() }
    val fallbackWidthPx = with(density) { 240.dp.toPx() }
    val densityPx = density.density

    val gestureModifier = if (!isInteractive) {
        Modifier
    } else {
        Modifier
            .semantics {
                liveRegion = LiveRegionMode.Polite
                dismiss {
                    latestActiveData?.dismiss()
                    true
                }
            }
            .pointerInput(entry.id, motionEnabled, minDismissDistancePx, dismissVelocityPx) {
                val velocityTracker = VelocityTracker()
                var dragPositionX = 0f
                var hasSeededDragStart = false
                var dismissCommitted = false

                fun springBack(velocityX: Float = 0f) {
                    scope.launch {
                        if (motionEnabled) {
                            swipeOffsetX.animateTo(
                                targetValue = 0f,
                                initialVelocity = velocityX.coerceIn(-2000f, 2000f),
                                animationSpec = Motion.SettleSpring
                            )
                        } else {
                            swipeOffsetX.snapTo(0f)
                        }
                    }
                }

                detectHorizontalDragGestures(
                    onDragStart = {
                        if (dismissCommitted) return@detectHorizontalDragGestures
                        velocityTracker.resetTracking()
                        dragPositionX = 0f
                        hasSeededDragStart = false
                        scope.launch { swipeOffsetX.stop() }
                    },
                    onDragEnd = {
                        if (dismissCommitted) return@detectHorizontalDragGestures
                        val velocityX = velocityTracker.calculateVelocity().x
                        velocityTracker.resetTracking()
                        dragPositionX = 0f
                        hasSeededDragStart = false
                        val effectiveWidth = cardWidthPx
                        val dismissDistancePx = maxOf(minDismissDistancePx, effectiveWidth * 0.30f)
                        val shouldDismiss = shouldDismissSnackbarBySwipe(
                            offsetX = swipeOffsetX.value,
                            velocityX = velocityX,
                            dismissDistancePx = dismissDistancePx,
                            dismissVelocityPx = dismissVelocityPx
                        )
                        if (shouldDismiss) {
                            dismissCommitted = true
                            haptics.tick()
                            val direction = when {
                                velocityX.isFinite() && abs(velocityX) >= dismissVelocityPx ->
                                    if (velocityX >= 0f) 1f else -1f
                                swipeOffsetX.value >= 0f -> 1f
                                else -> -1f
                            }
                            val targetX = direction * maxOf(effectiveWidth * 1.25f, dismissDistancePx * 3f)
                            val activeData = latestActiveData
                            scope.launch {
                                if (motionEnabled) {
                                    swipeOffsetX.animateTo(
                                        targetValue = targetX,
                                        initialVelocity = velocityX.coerceIn(-4000f, 4000f),
                                        animationSpec = Motion.SnappyNoBounceSpring
                                    )
                                } else {
                                    swipeOffsetX.snapTo(targetX)
                                }
                                latestOnSwipedAway(entry.id, activeData)
                            }
                        } else {
                            springBack(velocityX)
                        }
                    },
                    onDragCancel = {
                        if (dismissCommitted) return@detectHorizontalDragGestures
                        velocityTracker.resetTracking()
                        dragPositionX = 0f
                        hasSeededDragStart = false
                        springBack()
                    }
                ) { change, dragAmount ->
                    if (dismissCommitted) return@detectHorizontalDragGestures
                    // 累计水平位移而非局部 position，避免节点随 translationX 平移抵消速度采样
                    if (!hasSeededDragStart) {
                        velocityTracker.addPosition(change.previousUptimeMillis, Offset.Zero)
                        hasSeededDragStart = true
                    }
                    dragPositionX += dragAmount
                    velocityTracker.addPosition(change.uptimeMillis, Offset(dragPositionX, 0f))
                    change.consume()
                    scope.launch {
                        swipeOffsetX.snapTo(swipeOffsetX.value + dragAmount)
                    }
                }
            }
    }

    Box(
        modifier = Modifier
            .zIndex((MAX_VISIBLE_STACK - stackIndex).toFloat())
            .onSizeChanged { cardWidthPx = it.width.toFloat() }
            .then(gestureModifier)
            .graphicsLayer {
                val currentSwipeX = swipeOffsetX.value
                val fadeSpan = (cardWidthPx.takeIf { it > 0f } ?: fallbackWidthPx) * 0.9f
                val swipeAlpha = (1f - (abs(currentSwipeX) / fadeSpan)).coerceIn(0f, 1f)
                val scale = stackScale.value
                transformOrigin = TransformOrigin(0.5f, 0f)
                translationX = currentSwipeX
                translationY = (enterOffsetYDp.value + stackOffsetYDp.value) * densityPx
                scaleX = scale
                scaleY = scale
                alpha = (enterAlpha.value * stackAlpha.value * swipeAlpha).coerceIn(0f, 1f)
            }
    ) {
        AppSnackbarCard(
            visuals = entry.visuals,
            activeData = entry.activeData,
            isFront = stackIndex == 0,
            isInteractive = isInteractive,
            hazeState = hazeState,
            haptics = haptics
        )
    }
}

@Composable
private fun AppSnackbarCard(
    visuals: SnackbarVisuals,
    activeData: SnackbarData?,
    isFront: Boolean,
    isInteractive: Boolean,
    hazeState: HazeState?,
    haptics: AppHaptics
) {
    val scheme = MaterialTheme.colorScheme
    val glassMode = LocalLiquidGlassMode.current
    val isDark = scheme.surface.luminance() < 0.5f
    val bannerStyle = GlassStyles.bannerStyle(mode = glassMode, colorScheme = scheme)
    val tone = (visuals as? AppSnackbarVisuals)?.tone ?: SnackbarTone.Neutral
    val icon = when (tone) {
        SnackbarTone.Error -> AppIcons.ErrorOutline
        SnackbarTone.Success -> AppIcons.Check
        SnackbarTone.Removal -> AppIcons.Close
        SnackbarTone.Neutral -> null
    }
    val iconTint = when (tone) {
        SnackbarTone.Error, SnackbarTone.Removal -> scheme.error
        SnackbarTone.Success -> scheme.primary
        SnackbarTone.Neutral -> scheme.onSurfaceVariant
    }

    val snackbarContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(
                start = 14.dp,
                end = if (visuals.actionLabel != null || visuals.withDismissAction) 6.dp else 14.dp,
                top = 9.dp,
                bottom = 9.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = visuals.message,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = AppTypeScale.BodyLarge,
                    lineHeight = 20.sp
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(max = 272.dp)
            )
            visuals.actionLabel?.let { label ->
                Box(
                    modifier = Modifier
                        .clip(AppShapes.Pill)
                        .clickable(enabled = isInteractive) { activeData?.performAction() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = AppTypeScale.Body,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = scheme.primary
                    )
                }
            }
            if (visuals.withDismissAction) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(AppShapes.Pill)
                        .clickable(enabled = isInteractive) {
                            haptics.tick()
                            activeData?.dismiss()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = stringResource(R.string.common_close),
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }

    if (isFront) {
        AppGlassPill(
            hazeState = hazeState,
            style = bannerStyle,
            shape = AppShapes.Pill,
            elevation = GlassSurfacePresets.Snackbar,
            fallbackColor = scheme.surfaceContainerHigh,
            fallbackBorder = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.4f))
        ) {
            CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                snackbarContent()
            }
        }
    } else {
        // 后排堆叠卡片跳过额外实时 hazeGlass 模糊通道，避免 3× GPU 模糊开销
        val trailingColor = scheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.90f else 0.94f)
        Box(
            modifier = Modifier
                .clip(AppShapes.Pill)
                .background(trailingColor)
                .border(
                    width = 1.dp,
                    color = scheme.outlineVariant.copy(alpha = 0.32f),
                    shape = AppShapes.Pill
                ),
            contentAlignment = Alignment.Center
        ) {
            CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                snackbarContent()
            }
        }
    }
}
