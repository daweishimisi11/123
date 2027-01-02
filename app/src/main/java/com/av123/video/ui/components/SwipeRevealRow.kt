package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import com.av123.video.ui.theme.Motion
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 左滑露出的删除区宽度；与图标、点击热区共用 */
private val RevealWidth = 88.dp

/** 左滑/右滑甩动切换露出态的速度阈值（dp/s） */
private val FlingVelocityThreshold = 450.dp

/** 临界阻尼弹簧 √400 = 20 rad/s，收窄至 18 以保证带初速度落位也绝不过冲 */
private const val SETTLE_VELOCITY_LIMIT_FACTOR = 18f

/**
 * 根据松手时的位移与水平速度决定左滑删除行的目标展开态。
 *
 * - `revealPx <= 0f` 时始终收回（返回 `false`）
 * - 快速向左甩动（`velocityPxPerSec <= -flingVelocityThresholdPxPerSec`）→ 展开
 * - 快速向右甩动（`velocityPxPerSec >= flingVelocityThresholdPxPerSec`）→ 收回
 * - 其余情况（慢拖或速度未达阈值）按位移是否越过一半判定：`offsetPx < -revealPx * 0.5f`
 */
internal fun resolveSwipeRevealTarget(
    offsetPx: Float,
    revealPx: Float,
    velocityPxPerSec: Float,
    currentRevealed: Boolean,
    flingVelocityThresholdPxPerSec: Float
): Boolean {
    if (revealPx <= 0f || !revealPx.isFinite()) return false
    val safeThreshold = if (flingVelocityThresholdPxPerSec.isFinite()) {
        flingVelocityThresholdPxPerSec.coerceAtLeast(0f)
    } else {
        Float.POSITIVE_INFINITY
    }
    if (safeThreshold > 0f && velocityPxPerSec.isFinite()) {
        if (velocityPxPerSec <= -safeThreshold) return true
        if (velocityPxPerSec >= safeThreshold) return false
    }
    return if (offsetPx.isFinite()) {
        offsetPx < -revealPx * 0.5f
    } else {
        currentRevealed
    }
}

/** 将松手初速度限制在与目标同向且不过冲的安全区间内 */
private fun clampSettleVelocity(
    currentOffsetPx: Float,
    targetOffsetPx: Float,
    velocityPxPerSec: Float
): Float {
    if (!velocityPxPerSec.isFinite()) return 0f
    val remaining = targetOffsetPx - currentOffsetPx
    return when {
        remaining > 0f -> velocityPxPerSec.coerceIn(0f, remaining * SETTLE_VELOCITY_LIMIT_FACTOR)
        remaining < 0f -> velocityPxPerSec.coerceIn(remaining * SETTLE_VELOCITY_LIMIT_FACTOR, 0f)
        else -> 0f
    }
}

/**
 * 左滑露出删除图标的行容器（历史 / 收藏共用）。
 *
 * 与「滑到阈值即删除」不同：越过阈值后吸附停在露出态，行不消失；
 * 只有点右侧的删除图标才真正删除。两个动作各给一次触感——
 * 吸附露出时 tick，点删除时 confirm。展开状态下点内容区域先收回。
 */
@Composable
fun SwipeRevealRow(
    revealed: Boolean,
    onRevealedChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = AppShapes.Large,
    content: @Composable () -> Unit
) {
    val haptics = rememberAppHaptics()
    val deleteLabel = stringResource(R.string.common_delete)
    val scope = rememberCoroutineScope()
    val currentRevealed by rememberUpdatedState(revealed)
    val currentOnRevealedChange by rememberUpdatedState(onRevealedChange)
    val density = LocalDensity.current
    val revealPx = with(density) { RevealWidth.toPx() }
    val flingVelocityThresholdPxPerSec = with(density) { FlingVelocityThreshold.toPx() }
    val offset = remember { Animatable(0f) }
    // 记录手势主动发起的目标态与上次宽度，避免状态回流时 LaunchedEffect 打断带初速度的落位动画
    val lastGestureTarget = remember { arrayOfNulls<Boolean>(1) }
    val lastRevealPx = remember { floatArrayOf(revealPx) }
    val scheme = MaterialTheme.colorScheme
    // 浅色用实心 error（#BA1A1A），深色用 errorContainer（#93000A）：
    // errorContainer 在浅色下是淡粉，正是要避开的那个颜色
    val dark = scheme.background.luminance() < 0.5f
    val containerColor = if (dark) scheme.errorContainer else scheme.error
    val contentColor = if (dark) scheme.onErrorContainer else scheme.onError

    fun settle(open: Boolean, velocityPxPerSec: Float = 0f) {
        val target = if (open) -revealPx else 0f
        val initialVelocity = clampSettleVelocity(
            currentOffsetPx = offset.value,
            targetOffsetPx = target,
            velocityPxPerSec = velocityPxPerSec
        )
        scope.launch {
            offset.animateTo(
                targetValue = target,
                animationSpec = Motion.SnappyNoBounceSpring,
                initialVelocity = initialVelocity
            )
        }
    }

    // 外部状态变化（例如另一行滑开、进入多选）时跟着收放
    LaunchedEffect(revealed, revealPx) {
        val target = if (revealed) -revealPx else 0f
        val revealPxChanged = lastRevealPx[0] != revealPx
        lastRevealPx[0] = revealPx
        val matchesGestureTarget = lastGestureTarget[0] == revealed
        lastGestureTarget[0] = null
        if (!revealPxChanged && matchesGestureTarget) return@LaunchedEffect
        if (offset.targetValue != target) {
            offset.animateTo(
                targetValue = target,
                animationSpec = Motion.SnappyNoBounceSpring
            )
        }
    }

    // 只有真正在滑动/展开时才铺红色删除底：
    // 常驻的话，长按卡片缩放到 0.97 时四周（尤其底部）会漏出红色
    val showDeleteBackground by remember(enabled, revealed) {
        derivedStateOf { enabled && (revealed || offset.value < -0.5f) }
    }

    Box(modifier = modifier.clip(shape)) {
        if (showDeleteBackground) {
            // 底层：整条删除底色，右侧露出区可点
            Box(Modifier.matchParentSize().background(containerColor)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(RevealWidth)
                        .clickable(enabled = revealed) {
                            haptics.confirm()
                            onDelete()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Delete,
                        contentDescription = deleteLabel,
                        tint = contentColor
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .then(
                    if (!enabled) {
                        Modifier
                    } else {
                        Modifier.pointerInput(revealPx, flingVelocityThresholdPxPerSec) {
                            val velocityTracker = VelocityTracker()
                            var dragPositionX = 0f
                            var hasSeededDragStart = false
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    velocityTracker.resetTracking()
                                    dragPositionX = 0f
                                    hasSeededDragStart = false
                                },
                                onDragEnd = {
                                    val velocityX = velocityTracker.calculateVelocity().x
                                    velocityTracker.resetTracking()
                                    dragPositionX = 0f
                                    hasSeededDragStart = false
                                    val open = resolveSwipeRevealTarget(
                                        offsetPx = offset.value,
                                        revealPx = revealPx,
                                        velocityPxPerSec = velocityX,
                                        currentRevealed = currentRevealed,
                                        flingVelocityThresholdPxPerSec = flingVelocityThresholdPxPerSec
                                    )
                                    if (open && !currentRevealed) haptics.tick()
                                    if (open != currentRevealed) {
                                        lastGestureTarget[0] = open
                                        currentOnRevealedChange(open)
                                    }
                                    settle(open, velocityX)
                                },
                                onDragCancel = {
                                    velocityTracker.resetTracking()
                                    dragPositionX = 0f
                                    hasSeededDragStart = false
                                    settle(currentRevealed)
                                }
                            ) { change, dragAmount ->
                                // 累计水平位移而非直接使用局部 position，避免节点随 offset 平移抵消速度采样
                                if (!hasSeededDragStart) {
                                    velocityTracker.addPosition(change.previousUptimeMillis, Offset.Zero)
                                    hasSeededDragStart = true
                                }
                                dragPositionX += dragAmount
                                velocityTracker.addPosition(change.uptimeMillis, Offset(dragPositionX, 0f))
                                change.consume()
                                scope.launch {
                                    offset.snapTo(
                                        (offset.value + dragAmount).coerceIn(-revealPx, 0f)
                                    )
                                }
                            }
                        }
                    }
                )
        ) {
            content()
            // 展开时盖一层透明点击区：点内容只收回，不跳转
            if (revealed) {
                Box(
                    Modifier
                        .matchParentSize()
                        .clickable { onRevealedChange(false) }
                )
            }
        }
    }
}
