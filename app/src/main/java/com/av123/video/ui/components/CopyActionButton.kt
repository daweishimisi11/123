package com.av123.video.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.delay

/** 复制成功反馈默认回落时长（毫秒）。 */
internal const val COPY_FEEDBACK_RESET_MS = 1_900L

private const val COPY_ICON_EXIT_MS = 110
private const val COPY_TEXT_EXIT_MS = 110
private const val COPY_ICON_SCALE = 0.65f
private const val COPY_TEXT_SCALE = 0.94f

/** 统一剪贴板写入入口：复用系统 `ClipboardManager` 与 `ClipData.newPlainText`。 */
internal fun copyTextToClipboard(
    context: Context,
    text: String,
    label: String? = null
): Boolean {
    if (text.isEmpty()) return false
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}

/**
 * 复制反馈纯逻辑状态机：
 * - 连续触发时递增 [generation]，保持 [copied] 为 `true` 不闪烁；
 * - 仅当定时器对应的 [generation] 仍是最新一次时才回落为 `false`。
 */
internal class CopyFeedbackController(
    val resetDelayMs: Long = COPY_FEEDBACK_RESET_MS
) {
    var copied: Boolean = false
        private set

    var generation: Int = 0
        private set

    fun trigger(): Int {
        copied = true
        generation += 1
        return generation
    }

    fun resetIfCurrent(expectedGeneration: Int): Boolean {
        if (generation != expectedGeneration) return false
        copied = false
        return true
    }

    fun clear() {
        copied = false
        generation += 1
    }
}

/** Compose 侧复制反馈状态，支持连点重置计时且不闪烁。 */
@Stable
class CopyFeedbackState internal constructor(
    internal val resetDelayMs: Long
) {
    private val controller = CopyFeedbackController(resetDelayMs)

    var copied: Boolean by mutableStateOf(false)
        private set

    internal var generation: Int by mutableIntStateOf(0)
        private set

    fun markCopied() {
        generation = controller.trigger()
        copied = controller.copied
    }

    internal fun onTimeout(expectedGeneration: Int) {
        if (controller.resetIfCurrent(expectedGeneration)) {
            copied = controller.copied
        }
    }

    fun reset() {
        controller.clear()
        generation = controller.generation
        copied = controller.copied
    }
}

@Composable
fun rememberCopyFeedbackState(
    resetKey: Any? = Unit,
    resetDelayMs: Long = COPY_FEEDBACK_RESET_MS
): CopyFeedbackState {
    val state = remember(resetKey, resetDelayMs) { CopyFeedbackState(resetDelayMs) }
    val currentGen = state.generation
    LaunchedEffect(state, currentGen) {
        if (currentGen > 0 && state.copied) {
            delay(state.resetDelayMs)
            state.onTimeout(currentGen)
        }
    }
    return state
}

/** 复制按钮外观形态。 */
enum class CopyButtonVariant {
    Filled,
    Outlined,
    Text,
}

/**
 * 居中变形的复制/已复制图标：固定方形槽位内做缩放 + 透明度交叉过渡，
 * 避免切换时偏心、跳位或挤压相邻控件。
 */
@Composable
fun CopyMorphIcon(
    copied: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
    copiedContentDescription: String? = contentDescription
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = copied,
            transitionSpec = {
                (scaleIn(
                    initialScale = COPY_ICON_SCALE,
                    animationSpec = Motion.PopSpring
                ) + fadeIn(
                    animationSpec = tween(
                        durationMillis = Motion.OVERLAY_MS,
                        easing = Motion.StandardEasing
                    )
                )) togetherWith (scaleOut(
                    targetScale = COPY_ICON_SCALE,
                    animationSpec = tween(
                        durationMillis = COPY_ICON_EXIT_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    )
                ) + fadeOut(
                    animationSpec = tween(
                        durationMillis = COPY_ICON_EXIT_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    )
                )) using SizeTransform(clip = false)
            },
            contentAlignment = Alignment.Center,
            label = "copyMorphIcon"
        ) { targetCopied ->
            Icon(
                imageVector = if (targetCopied) AppIcons.Check else AppIcons.ContentCopy,
                contentDescription = if (targetCopied) copiedContentDescription else contentDescription,
                tint = tint,
                modifier = Modifier.size(size)
            )
        }
    }
}

/**
 * 宽度锁定的复制按钮内容区：
 * - 通过不可见占位层同时测量 [label] 与 [copiedLabel]，按钮总宽度取较长者，绝不挤压邻近按钮；
 * - 图标固定占位居中变形，文案柔和淡入淡出。
 */
@Composable
fun CopyActionContent(
    copied: Boolean,
    label: String,
    copiedLabel: String,
    modifier: Modifier = Modifier,
    iconSize: Dp = 16.dp,
    iconSpacing: Dp = 6.dp,
    textStyle: TextStyle = LocalTextStyle.current,
    maxLines: Int = 1
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        // 不可见测量占位：取两种文案中较宽者，保证状态切换期间按钮总宽恒定。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clearAndSetSemantics { }
                .graphicsLayer { alpha = 0f }
        ) {
            Spacer(Modifier.size(iconSize))
            Spacer(Modifier.width(iconSpacing))
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    style = textStyle,
                    maxLines = maxLines,
                    softWrap = maxLines > 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = copiedLabel,
                    style = textStyle,
                    maxLines = maxLines,
                    softWrap = maxLines > 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            CopyMorphIcon(
                copied = copied,
                size = iconSize
            )
            Spacer(Modifier.width(iconSpacing))
            AnimatedContent(
                targetState = copied,
                transitionSpec = {
                    (fadeIn(
                        animationSpec = tween(
                            durationMillis = Motion.OVERLAY_MS,
                            easing = Motion.StandardEasing
                        )
                    ) + scaleIn(
                        initialScale = COPY_TEXT_SCALE,
                        animationSpec = tween(
                            durationMillis = Motion.OVERLAY_MS,
                            easing = Motion.StandardEasing
                        )
                    )) togetherWith fadeOut(
                        animationSpec = tween(
                            durationMillis = COPY_TEXT_EXIT_MS,
                            easing = Motion.EmphasizedAccelerateEasing
                        )
                    ) using SizeTransform(clip = false)
                },
                contentAlignment = Alignment.Center,
                label = "copyActionLabel"
            ) { targetCopied ->
                Text(
                    text = if (targetCopied) copiedLabel else label,
                    style = textStyle,
                    maxLines = maxLines,
                    softWrap = maxLines > 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 统一复制操作按钮：
 * - 内置一次 `haptics.tick()`（遵循全局触感开关）；
 * - 固定图标区居中变形 + 按钮总宽度锁定 + 定时平滑回落（支持连续点击重置计时不闪烁）。
 */
@Composable
fun CopyActionButton(
    label: String,
    copiedLabel: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    variant: CopyButtonVariant = CopyButtonVariant.Filled,
    enabled: Boolean = true,
    resetKey: Any? = Unit,
    resetDelayMs: Long = COPY_FEEDBACK_RESET_MS,
    iconSize: Dp = 16.dp,
    iconSpacing: Dp = 6.dp,
    textStyle: TextStyle = LocalTextStyle.current,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null
) {
    val haptics = rememberAppHaptics()
    val feedback = rememberCopyFeedbackState(resetKey = resetKey, resetDelayMs = resetDelayMs)
    val handleClick: () -> Unit = {
        haptics.tick()
        onCopy()
        feedback.markCopied()
    }
    val content: @Composable () -> Unit = {
        CopyActionContent(
            copied = feedback.copied,
            label = label,
            copiedLabel = copiedLabel,
            iconSize = iconSize,
            iconSpacing = iconSpacing,
            textStyle = textStyle
        )
    }

    when (variant) {
        CopyButtonVariant.Filled -> Button(
            onClick = handleClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.shape,
            colors = colors ?: ButtonDefaults.buttonColors(),
            border = border,
            contentPadding = contentPadding ?: ButtonDefaults.ContentPadding
        ) { content() }

        CopyButtonVariant.Outlined -> OutlinedButton(
            onClick = handleClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.outlinedShape,
            colors = colors ?: ButtonDefaults.outlinedButtonColors(),
            border = border ?: ButtonDefaults.outlinedButtonBorder(enabled),
            contentPadding = contentPadding ?: ButtonDefaults.ContentPadding
        ) { content() }

        CopyButtonVariant.Text -> TextButton(
            onClick = handleClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.textShape,
            colors = colors ?: ButtonDefaults.textButtonColors(),
            border = border,
            contentPadding = contentPadding ?: ButtonDefaults.TextButtonContentPadding
        ) { content() }
    }
}

/** 统一纯图标复制按钮：居中变形 + 触感反馈 + 定时回落。 */
@Composable
fun CopyIconButton(
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    resetKey: Any? = Unit,
    resetDelayMs: Long = COPY_FEEDBACK_RESET_MS,
    iconSize: Dp = 18.dp,
    tint: Color = LocalContentColor.current,
    copiedTint: Color = tint,
    contentDescription: String? = null,
    copiedContentDescription: String? = contentDescription
) {
    val haptics = rememberAppHaptics()
    val feedback = rememberCopyFeedbackState(resetKey = resetKey, resetDelayMs = resetDelayMs)
    IconButton(
        onClick = {
            haptics.tick()
            onCopy()
            feedback.markCopied()
        },
        enabled = enabled,
        modifier = modifier
    ) {
        CopyMorphIcon(
            copied = feedback.copied,
            size = iconSize,
            tint = if (feedback.copied) copiedTint else tint,
            contentDescription = contentDescription,
            copiedContentDescription = copiedContentDescription
        )
    }
}
