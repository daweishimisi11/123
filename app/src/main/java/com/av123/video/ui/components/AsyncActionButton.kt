package com.av123.video.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import kotlinx.coroutines.delay

/** 异步操作按钮状态机。 */
enum class AsyncActionState {
    Idle,
    Loading,
    Success,
    Error
}

/** 完成/错误状态默认自动回落时长（毫秒）。 */
internal const val ASYNC_FEEDBACK_RESET_MS = 1_900L

private const val ASYNC_EXIT_MS = 110
private const val ASYNC_ENTER_SCALE = 0.72f
private const val ASYNC_EXIT_SCALE = 0.84f

/** 纯函数：Loading 态与禁用态下不允许再次触发点击。 */
internal fun isAsyncActionClickable(
    state: AsyncActionState,
    enabled: Boolean = true
): Boolean = enabled && state != AsyncActionState.Loading

/** 纯函数：仅成功/错误态需要定时回落到 Idle。 */
internal fun shouldAutoResetAsyncAction(state: AsyncActionState): Boolean =
    state == AsyncActionState.Success || state == AsyncActionState.Error

/** 纯函数：仅在非 Idle 且已测得 Idle 宽度时锁定按钮宽度，避免空闲态留白同时保证点击反馈期不跳宽。 */
internal fun shouldLockAsyncActionWidth(
    state: AsyncActionState,
    measuredIdleWidthPx: Int
): Boolean = state != AsyncActionState.Idle && measuredIdleWidthPx > 0

/** 纯函数：按状态解析对应文案（用于无障碍描述）。 */
internal fun resolveAsyncActionLabel(
    state: AsyncActionState,
    idleLabel: String,
    loadingLabel: String,
    successLabel: String,
    errorLabel: String
): String = when (state) {
    AsyncActionState.Idle -> idleLabel
    AsyncActionState.Loading -> loadingLabel
    AsyncActionState.Success -> successLabel
    AsyncActionState.Error -> errorLabel
}

/**
 * 异步按钮反馈纯逻辑状态机：
 * - Loading 态防重复进入；
 * - 完成/错误后递增 [generation]，仅最新一次回调允许把状态回落到 Idle，避免连续重试闪烁。
 */
internal class AsyncActionFeedbackController(
    val resetDelayMs: Long = ASYNC_FEEDBACK_RESET_MS
) {
    var state: AsyncActionState = AsyncActionState.Idle
        private set

    var generation: Int = 0
        private set

    fun startLoading(): Boolean {
        if (state == AsyncActionState.Loading) return false
        state = AsyncActionState.Loading
        generation += 1
        return true
    }

    fun complete(success: Boolean): Int {
        state = if (success) AsyncActionState.Success else AsyncActionState.Error
        generation += 1
        return generation
    }

    fun resetIfCurrent(expectedGeneration: Int): Boolean {
        if (generation != expectedGeneration) return false
        if (!shouldAutoResetAsyncAction(state)) return false
        state = AsyncActionState.Idle
        return true
    }

    fun clear() {
        state = AsyncActionState.Idle
        generation += 1
    }
}

/** Compose 侧异步按钮状态容器，支持 Loading 防重入与 Success/Error 自动回落。 */
@Stable
class AsyncActionStateHolder internal constructor(
    internal val resetDelayMs: Long
) {
    private val controller = AsyncActionFeedbackController(resetDelayMs)

    var state: AsyncActionState by mutableStateOf(AsyncActionState.Idle)
        private set

    internal var generation: Int by mutableIntStateOf(0)
        private set

    fun startLoading(): Boolean {
        if (!controller.startLoading()) return false
        state = controller.state
        generation = controller.generation
        return true
    }

    fun complete(success: Boolean) {
        generation = controller.complete(success)
        state = controller.state
    }

    internal fun onTimeout(expectedGeneration: Int) {
        if (controller.resetIfCurrent(expectedGeneration)) {
            state = controller.state
        }
    }

    fun reset() {
        controller.clear()
        state = controller.state
        generation = controller.generation
    }
}

@Composable
fun rememberAsyncActionState(
    resetKey: Any? = Unit,
    resetDelayMs: Long = ASYNC_FEEDBACK_RESET_MS
): AsyncActionStateHolder {
    val holder = remember(resetKey, resetDelayMs) { AsyncActionStateHolder(resetDelayMs) }
    val currentGen = holder.generation
    val currentState = holder.state
    LaunchedEffect(holder, currentGen, currentState) {
        if (currentGen > 0 && shouldAutoResetAsyncAction(currentState)) {
            delay(holder.resetDelayMs)
            holder.onTimeout(currentGen)
        }
    }
    return holder
}

/**
 * 四态异步操作按钮（Idle / Loading / Success / Error）：
 * - Idle 态按文案与可选图标自然紧凑排版，绝不为其他状态预留空白宽度；
 * - 首次离开 Idle（进入 Loading / Success / Error）时锁定为实测 Idle 宽度，
 *   居中展示转圈或截断文案，不挤压相邻控件；回到 Idle 自动释放锁宽；
 * - Loading 态居中展示等宽指示器并拦截重复点击（保持容器饱满不灰化）；
 * - 图标与文案使用 `AnimatedContent` 做轻缩放 + 透明度交叉过渡，并遵循系统动效开关。
 */
@Composable
fun AsyncActionButton(
    state: AsyncActionState,
    idleLabel: String,
    loadingLabel: String,
    successLabel: String,
    errorLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    idleIcon: ImageVector? = AppIcons.Refresh,
    successIcon: ImageVector? = AppIcons.Check,
    errorIcon: ImageVector? = AppIcons.ErrorOutline,
    minWidth: Dp = Dp.Unspecified,
    height: Dp = 38.dp,
    iconSize: Dp = 16.dp,
    iconSpacing: Dp = 6.dp,
    textStyle: TextStyle = LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold),
    shape: Shape = AppShapes.Pill,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    errorContainerColor: Color = MaterialTheme.colorScheme.error,
    errorContentColor: Color = MaterialTheme.colorScheme.onError
) {
    val clickable = isAsyncActionClickable(state = state, enabled = enabled)
    val motionEnabled = rememberSystemMotionEnabled()
    val density = LocalDensity.current
    var measuredIdleWidthPx by remember(idleLabel) { mutableIntStateOf(0) }
    val lockWidth = shouldLockAsyncActionWidth(
        state = state,
        measuredIdleWidthPx = measuredIdleWidthPx
    )
    val hasMinWidth = minWidth != Dp.Unspecified && minWidth > 0.dp
    val widthModifier = when {
        lockWidth -> Modifier.width(with(density) { measuredIdleWidthPx.toDp() })
        hasMinWidth -> Modifier.widthIn(min = minWidth)
        else -> Modifier
    }
    val targetContainer = if (state == AsyncActionState.Error) errorContainerColor else colors.containerColor
    val targetContent = if (state == AsyncActionState.Error) errorContentColor else colors.contentColor
    val colorSpec = if (motionEnabled) Motion.MorphColorSpring else snap<Color>()
    val animatedContainer by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = colorSpec,
        label = "asyncActionContainer"
    )
    val animatedContent by animateColorAsState(
        targetValue = targetContent,
        animationSpec = colorSpec,
        label = "asyncActionContent"
    )
    val stateDesc = resolveAsyncActionLabel(
        state = state,
        idleLabel = idleLabel,
        loadingLabel = loadingLabel,
        successLabel = successLabel,
        errorLabel = errorLabel
    )

    Button(
        onClick = { if (clickable) onClick() },
        enabled = enabled,
        shape = shape,
        colors = colors.copy(
            containerColor = animatedContainer,
            contentColor = animatedContent
        ),
        elevation = elevation,
        contentPadding = contentPadding,
        modifier = modifier
            .then(widthModifier)
            .height(height)
            .onSizeChanged { size ->
                if (state == AsyncActionState.Idle && size.width > 0) {
                    measuredIdleWidthPx = size.width
                }
            }
            .semantics {
                if (state != AsyncActionState.Idle) {
                    stateDescription = stateDesc
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = state,
                transitionSpec = {
                    if (!motionEnabled) {
                        (EnterTransition.None togetherWith ExitTransition.None) using SizeTransform(clip = false)
                    } else {
                        val enterSpec = if (targetState == AsyncActionState.Success) {
                            Motion.PopSpring
                        } else {
                            tween(
                                durationMillis = Motion.OVERLAY_MS,
                                easing = Motion.StandardEasing
                            )
                        }
                        (scaleIn(
                            initialScale = ASYNC_ENTER_SCALE,
                            animationSpec = enterSpec
                        ) + fadeIn(
                            animationSpec = tween(
                                durationMillis = Motion.OVERLAY_MS,
                                easing = Motion.StandardEasing
                            )
                        )) togetherWith (scaleOut(
                            targetScale = ASYNC_EXIT_SCALE,
                            animationSpec = tween(
                                durationMillis = ASYNC_EXIT_MS,
                                easing = Motion.EmphasizedAccelerateEasing
                            )
                        ) + fadeOut(
                            animationSpec = tween(
                                durationMillis = ASYNC_EXIT_MS,
                                easing = Motion.EmphasizedAccelerateEasing
                            )
                        )) using SizeTransform(clip = false)
                    }
                },
                contentAlignment = Alignment.Center,
                label = "asyncActionContentMorph"
            ) { targetState ->
                when (targetState) {
                    AsyncActionState.Loading -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(iconSize),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current
                        )
                    }

                    AsyncActionState.Idle -> {
                        AsyncActionLabelRow(
                            icon = idleIcon,
                            label = idleLabel,
                            iconSize = iconSize,
                            iconSpacing = iconSpacing,
                            textStyle = textStyle
                        )
                    }

                    AsyncActionState.Success -> {
                        AsyncActionLabelRow(
                            icon = successIcon,
                            label = successLabel,
                            iconSize = iconSize,
                            iconSpacing = iconSpacing,
                            textStyle = textStyle
                        )
                    }

                    AsyncActionState.Error -> {
                        AsyncActionLabelRow(
                            icon = errorIcon,
                            label = errorLabel,
                            iconSize = iconSize,
                            iconSpacing = iconSpacing,
                            textStyle = textStyle
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AsyncActionLabelRow(
    icon: ImageVector?,
    label: String,
    iconSize: Dp,
    iconSpacing: Dp,
    textStyle: TextStyle
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize)
            )
            Spacer(Modifier.width(iconSpacing))
        }
        Text(
            text = label,
            style = textStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
