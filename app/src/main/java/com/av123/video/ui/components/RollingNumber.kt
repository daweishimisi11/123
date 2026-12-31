package com.av123.video.ui.components

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.av123.video.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * 滚动方向：
 * - [UP] 数值增大，旧数字向上退场、新数字从下方滚入
 * - [DOWN] 数值减小，旧数字向下退场、新数字从上方滚入
 * - [NONE] 无变化
 */
enum class RollingDirection(val sign: Int) {
    NONE(0),
    UP(1),
    DOWN(-1),
}

/** 滚动方向策略：默认 [AUTO] 按数值大小自动判断，也可显式指定。 */
enum class RollingTrend {
    AUTO,
    UP,
    DOWN,
}

/**
 * 单个字符槽位的变更描述：
 * - 整数位从右向左对齐（`key = "i0"` 为个位），避免增减位时旧个位被错当新十位
 * - 小数点静止（`isDigit = false`）
 * - 小数位从左向右对齐（`key = "f0"` 为十分位）
 */
data class RollingCharSlot(
    val previous: Char?,
    val current: Char?,
    val isDigit: Boolean,
    val changed: Boolean,
    val direction: RollingDirection,
    val key: String,
)

/** 前后缀 + 槽位列表 + 整体方向。 */
data class RollingNumberSlots(
    val prefix: String,
    val slots: List<RollingCharSlot>,
    val suffix: String,
    val direction: RollingDirection,
    val structureChanged: Boolean = false,
)

/** 观看时长拆分（与 `formatWatchDurationMs` 保持一致的四舍五入口径）。 */
internal data class WatchDurationParts(
    val hours: Long,
    val minutes: Long,
)

internal fun splitWatchDurationParts(ms: Long): WatchDurationParts {
    if (ms <= 0L) return WatchDurationParts(0L, 0L)
    val totalMinutes = (ms + 30_000L) / 60_000L
    if (totalMinutes < 1L) return WatchDurationParts(0L, 1L)
    return WatchDurationParts(hours = totalMinutes / 60L, minutes = totalMinutes % 60L)
}

private data class ParsedSingleNumber(
    val prefix: String,
    val core: String,
    val suffix: String,
)

private val BYTE_UNIT_SCALES = mapOf(
    "b" to 1.0,
    "kb" to 1024.0,
    "mb" to 1024.0 * 1024.0,
    "gb" to 1024.0 * 1024.0 * 1024.0,
    "tb" to 1024.0 * 1024.0 * 1024.0 * 1024.0,
)

/** 提取单个数字片段（仅允许数字、`.`、`,` 且最多一个小数点）。 */
private fun extractSingleNumber(text: String): ParsedSingleNumber? {
    val firstDigit = text.indexOfFirst { it in '0'..'9' }
    if (firstDigit < 0) return null
    val lastDigit = text.indexOfLast { it in '0'..'9' }
    val core = text.substring(firstDigit, lastDigit + 1)
    var dotCount = 0
    for (ch in core) {
        if (ch == '.') {
            dotCount++
            if (dotCount > 1) return null
        } else if (ch !in '0'..'9' && ch != ',') {
            return null
        }
    }
    return ParsedSingleNumber(
        prefix = text.substring(0, firstDigit),
        core = core,
        suffix = text.substring(lastDigit + 1),
    )
}

private fun parseNumericValue(core: String): Double? =
    core.replace(",", "").toDoubleOrNull()

private fun comparableMagnitude(parsed: ParsedSingleNumber): Double? {
    val raw = parseNumericValue(parsed.core) ?: return null
    val unitKey = parsed.suffix.trim().lowercase()
    val scale = BYTE_UNIT_SCALES[unitKey] ?: 1.0
    return raw * scale
}

private fun resolveDirection(
    prevValue: Double?,
    nextValue: Double?,
    trend: RollingTrend,
): RollingDirection = when (trend) {
    RollingTrend.UP -> RollingDirection.UP
    RollingTrend.DOWN -> RollingDirection.DOWN
    RollingTrend.AUTO -> when {
        prevValue == null || nextValue == null -> RollingDirection.NONE
        nextValue > prevValue -> RollingDirection.UP
        nextValue < prevValue -> RollingDirection.DOWN
        else -> RollingDirection.NONE
    }
}

/**
 * 纯函数：将前后两个格式化数字文本拆分为「静态前缀 + 等宽槽位列表 + 静态后缀」，
 * 标记真正变化的槽位与滚动方向，正确处理增减位与小数点对齐。
 */
fun splitNumberSlots(
    previous: String,
    next: String,
    trend: RollingTrend = RollingTrend.AUTO,
): RollingNumberSlots {
    val nextParsed = extractSingleNumber(next)
    if (previous == next) {
        if (nextParsed == null) {
            return RollingNumberSlots(
                prefix = next,
                slots = emptyList(),
                suffix = "",
                direction = RollingDirection.NONE,
                structureChanged = false,
            )
        }
        return RollingNumberSlots(
            prefix = nextParsed.prefix,
            slots = buildStaticSlots(nextParsed.core),
            suffix = nextParsed.suffix,
            direction = RollingDirection.NONE,
            structureChanged = false,
        )
    }

    val prevParsed = extractSingleNumber(previous)
    if (prevParsed == null || nextParsed == null ||
        prevParsed.prefix != nextParsed.prefix ||
        prevParsed.suffix != nextParsed.suffix
    ) {
        val dir = resolveDirection(
            prevValue = prevParsed?.let(::comparableMagnitude),
            nextValue = nextParsed?.let(::comparableMagnitude),
            trend = trend,
        )
        return RollingNumberSlots(
            prefix = next,
            slots = emptyList(),
            suffix = "",
            direction = dir,
            structureChanged = true,
        )
    }

    val direction = resolveDirection(
        prevValue = parseNumericValue(prevParsed.core),
        nextValue = parseNumericValue(nextParsed.core),
        trend = trend,
    )

    val prevDot = prevParsed.core.indexOf('.')
    val nextDot = nextParsed.core.indexOf('.')
    val prevHasDot = prevDot >= 0
    val nextHasDot = nextDot >= 0

    val prevInt = if (prevHasDot) prevParsed.core.substring(0, prevDot) else prevParsed.core
    val nextInt = if (nextHasDot) nextParsed.core.substring(0, nextDot) else nextParsed.core
    val prevFrac = if (prevHasDot) prevParsed.core.substring(prevDot + 1) else ""
    val nextFrac = if (nextHasDot) nextParsed.core.substring(nextDot + 1) else ""

    val slots = mutableListOf<RollingCharSlot>()

    // 整数部分从右向左对齐（0 = 个位）
    val maxIntLen = maxOf(prevInt.length, nextInt.length)
    for (placeFromRight in maxIntLen - 1 downTo 0) {
        val prevIndex = prevInt.length - 1 - placeFromRight
        val nextIndex = nextInt.length - 1 - placeFromRight
        val prevCh = prevInt.getOrNull(prevIndex)
        val nextCh = nextInt.getOrNull(nextIndex)
        val isDigit = (nextCh ?: prevCh)?.let { it in '0'..'9' } == true
        val changed = prevCh != nextCh
        slots += RollingCharSlot(
            previous = prevCh,
            current = nextCh,
            isDigit = isDigit,
            changed = changed,
            direction = if (changed) direction else RollingDirection.NONE,
            key = "i$placeFromRight",
        )
    }

    // 小数点固定不滚
    if (prevHasDot || nextHasDot) {
        val prevCh = if (prevHasDot) '.' else null
        val nextCh = if (nextHasDot) '.' else null
        val changed = prevCh != nextCh
        slots += RollingCharSlot(
            previous = prevCh,
            current = nextCh,
            isDigit = false,
            changed = changed,
            direction = if (changed) direction else RollingDirection.NONE,
            key = "dot",
        )
    }

    // 小数部分从左向右对齐
    val maxFracLen = maxOf(prevFrac.length, nextFrac.length)
    for (index in 0 until maxFracLen) {
        val prevCh = prevFrac.getOrNull(index)
        val nextCh = nextFrac.getOrNull(index)
        val isDigit = (nextCh ?: prevCh)?.let { it in '0'..'9' } == true
        val changed = prevCh != nextCh
        slots += RollingCharSlot(
            previous = prevCh,
            current = nextCh,
            isDigit = isDigit,
            changed = changed,
            direction = if (changed) direction else RollingDirection.NONE,
            key = "f$index",
        )
    }

    return RollingNumberSlots(
        prefix = nextParsed.prefix,
        slots = slots,
        suffix = nextParsed.suffix,
        direction = direction,
        structureChanged = false,
    )
}

private fun buildStaticSlots(core: String): List<RollingCharSlot> {
    val dotIndex = core.indexOf('.')
    val hasDot = dotIndex >= 0
    val intPart = if (hasDot) core.substring(0, dotIndex) else core
    val fracPart = if (hasDot) core.substring(dotIndex + 1) else ""
    val slots = ArrayList<RollingCharSlot>(core.length)

    for (i in intPart.indices) {
        val ch = intPart[i]
        val placeFromRight = intPart.length - 1 - i
        slots += RollingCharSlot(
            previous = ch,
            current = ch,
            isDigit = ch in '0'..'9',
            changed = false,
            direction = RollingDirection.NONE,
            key = "i$placeFromRight",
        )
    }
    if (hasDot) {
        slots += RollingCharSlot(
            previous = '.',
            current = '.',
            isDigit = false,
            changed = false,
            direction = RollingDirection.NONE,
            key = "dot",
        )
    }
    for (i in fracPart.indices) {
        val ch = fracPart[i]
        slots += RollingCharSlot(
            previous = ch,
            current = ch,
            isDigit = ch in '0'..'9',
            changed = false,
            direction = RollingDirection.NONE,
            key = "f$i",
        )
    }
    return slots
}

/** 读取系统动画缩放开关（为 0 时直接落终态）。 */
@Composable
fun rememberSystemMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        }.getOrDefault(true)
    }
}

/** 对高频连续值做轻量节流，并保证冷却期结束后落到最新值。 */
@Composable
fun <T> rememberThrottledValue(
    value: T,
    minIntervalMs: Long = 120L,
    immediateWhen: (T) -> Boolean = { false },
): T {
    var displayed by remember { mutableStateOf(value) }
    var lastEmitMs by remember { mutableLongStateOf(0L) }
    val latest by rememberUpdatedState(value)
    LaunchedEffect(value) {
        if (immediateWhen(value)) {
            displayed = value
            lastEmitMs = SystemClock.uptimeMillis()
            return@LaunchedEffect
        }
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastEmitMs
        if (elapsed >= minIntervalMs) {
            displayed = value
            lastEmitMs = now
        } else {
            delay(minIntervalMs - elapsed)
            displayed = latest
            lastEmitMs = SystemClock.uptimeMillis()
        }
    }
    return displayed
}

/**
 * 逐位滚动数字文本（自驱动模式）：
 * - 固定 `fontFeatureSettings = "tnum"`，前/后缀静止不晃
 * - 仅变化位在裁剪框内做竖向滚动，动画值仅在 `graphicsLayer` 读取
 * - 中途变更目标时从当前视觉偏移续接，不跳回起点
 * - 读屏仅播报最终完整文案
 */
@Composable
fun RollingNumberText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    softWrap: Boolean = false,
    trend: RollingTrend = RollingTrend.AUTO,
    animationSpec: AnimationSpec<Float> = Motion.NumberSpring,
    initialText: String? = null,
    animateOnFirstAppear: Boolean = false,
) {
    val systemMotionEnabled = rememberSystemMotionEnabled()
    val tabularStyle = remember(style) { style.copy(fontFeatureSettings = "tnum") }

    val startFromInitial = remember {
        animateOnFirstAppear && systemMotionEnabled && initialText != null && initialText != text
    }
    var previousText by remember { mutableStateOf(if (startFromInitial) initialText!! else text) }
    var targetText by remember { mutableStateOf(text) }
    var activeDirection by remember { mutableStateOf(RollingDirection.NONE) }
    var startOffsetFraction by remember { mutableFloatStateOf(0f) }
    var prevChangedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var generation by remember { mutableIntStateOf(0) }
    val progressAnim = remember { Animatable(if (startFromInitial) 0f else 1f) }

    LaunchedEffect(text, trend, systemMotionEnabled) {
        val motionScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        val motionEnabled = systemMotionEnabled && motionScale > 0f
        if (!motionEnabled) {
            progressAnim.snapTo(1f)
            previousText = text
            targetText = text
            activeDirection = RollingDirection.NONE
            startOffsetFraction = 0f
            prevChangedKeys = emptySet()
            return@LaunchedEffect
        }

        if (text == targetText && progressAnim.value >= 1f) {
            return@LaunchedEffect
        }

        if (text != targetText) {
            val currentProgress = progressAnim.value.coerceIn(0f, 1f)
            val carriedVelocity = progressAnim.velocity
            // 打断续接：仅对上一轮正在滚动的槽位延续当前视觉 Y 偏移比例，避免跳回起点
            val isInterrupted = currentProgress < 0.995f && activeDirection != RollingDirection.NONE
            val carriedOffset = if (isInterrupted) {
                activeDirection.sign * (1f - currentProgress)
            } else {
                0f
            }
            val nextSlots = splitNumberSlots(targetText, text, trend)
            val carriedKeys = if (isInterrupted) prevChangedKeys else emptySet()
            val newChangedKeys = nextSlots.slots.asSequence()
                .filter { it.changed }
                .map { it.key }
                .toSet()
            // 先归零进度再切换文本，避免出现单帧闪现目标终值
            progressAnim.snapTo(0f)
            previousText = targetText
            targetText = text
            activeDirection = nextSlots.direction
            startOffsetFraction = carriedOffset
            prevChangedKeys = carriedKeys
            generation++
            progressAnim.animateTo(
                targetValue = 1f,
                animationSpec = animationSpec,
                initialVelocity = if (carriedOffset != 0f) carriedVelocity.coerceIn(-4f, 4f) else 0f,
            )
            previousText = targetText
            startOffsetFraction = 0f
            prevChangedKeys = newChangedKeys
            progressAnim.snapTo(1f)
        } else if (startFromInitial && progressAnim.value < 1f) {
            val initialSlots = splitNumberSlots(previousText, targetText, trend)
            activeDirection = initialSlots.direction
            startOffsetFraction = 0f
            prevChangedKeys = emptySet()
            progressAnim.animateTo(1f, animationSpec = animationSpec)
            previousText = targetText
            startOffsetFraction = 0f
            prevChangedKeys = initialSlots.slots.asSequence()
                .filter { it.changed }
                .map { it.key }
                .toSet()
            progressAnim.snapTo(1f)
        }
    }

    val model = remember(previousText, targetText, trend, generation) {
        splitNumberSlots(previousText, targetText, trend)
    }

    RollingSlotsContent(
        fullText = text,
        model = model,
        progressProvider = { progressAnim.value },
        startOffsetFraction = startOffsetFraction,
        carriedOffsetKeys = prevChangedKeys,
        style = tabularStyle,
        color = color,
        fontWeight = fontWeight,
        textAlign = textAlign,
        maxLines = maxLines,
        softWrap = softWrap,
        modifier = modifier,
    )
}

/**
 * 外部进度驱动的逐位滚动数字文本（用于与进度环/进度条共用单一动画源）。
 * [progressProvider] 仅在 `graphicsLayer` 阶段读取，零逐帧重组。
 */
@Composable
fun SyncedRollingNumberText(
    previousText: String,
    text: String,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    softWrap: Boolean = false,
    trend: RollingTrend = RollingTrend.AUTO,
) {
    val tabularStyle = remember(style) { style.copy(fontFeatureSettings = "tnum") }
    val model = remember(previousText, text, trend) {
        splitNumberSlots(previousText, text, trend)
    }

    RollingSlotsContent(
        fullText = text,
        model = model,
        progressProvider = progressProvider,
        startOffsetFraction = 0f,
        carriedOffsetKeys = emptySet(),
        style = tabularStyle,
        color = color,
        fontWeight = fontWeight,
        textAlign = textAlign,
        maxLines = maxLines,
        softWrap = softWrap,
        modifier = modifier,
    )
}

@Composable
private fun RollingSlotsContent(
    fullText: String,
    model: RollingNumberSlots,
    progressProvider: () -> Float,
    startOffsetFraction: Float,
    carriedOffsetKeys: Set<String>,
    style: TextStyle,
    color: Color,
    fontWeight: FontWeight?,
    textAlign: TextAlign?,
    maxLines: Int,
    softWrap: Boolean,
    modifier: Modifier,
) {
    val semanticsModifier = modifier.clearAndSetSemantics {
        contentDescription = fullText
    }

    if (model.structureChanged) {
        val dirSign = if (model.direction == RollingDirection.NONE) 1 else model.direction.sign
        AnimatedContent(
            targetState = model.prefix,
            transitionSpec = {
                (slideInVertically(tween(Motion.FADE_THROUGH_MS, easing = Motion.EmphasizedDecelerateEasing)) { h ->
                    (h * 0.45f * dirSign).roundToInt()
                } + fadeIn(tween(Motion.FADE_THROUGH_MS))) togetherWith
                    (slideOutVertically(tween(Motion.FADE_THROUGH_MS, easing = Motion.EmphasizedAccelerateEasing)) { h ->
                        (-h * 0.45f * dirSign).roundToInt()
                    } + fadeOut(tween(Motion.FADE_THROUGH_MS / 2)))
            },
            label = "rollingStructureSwap",
            modifier = semanticsModifier,
        ) { target ->
            Text(
                text = target,
                style = style,
                color = color,
                fontWeight = fontWeight,
                textAlign = textAlign,
                maxLines = maxLines,
                softWrap = softWrap,
            )
        }
        return
    }

    Row(
        modifier = semanticsModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (model.prefix.isNotEmpty()) {
            Text(
                text = model.prefix,
                style = style,
                color = color,
                fontWeight = fontWeight,
                maxLines = maxLines,
                softWrap = softWrap,
            )
        }

        model.slots.forEach { slot ->
            val currentChar = slot.current
            val prevChar = slot.previous
            if (!slot.changed) {
                if (currentChar != null) {
                    Text(
                        text = currentChar.toString(),
                        style = style,
                        color = color,
                        fontWeight = fontWeight,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else if (currentChar != null) {
                val slotDirSign = if (slot.direction == RollingDirection.NONE) {
                    if (model.direction == RollingDirection.NONE) 1 else model.direction.sign
                } else {
                    slot.direction.sign
                }
                val slotStartOffset = if (slot.key in carriedOffsetKeys) startOffsetFraction else 0f
                RollingDigitSlot(
                    previous = prevChar,
                    current = currentChar,
                    directionSign = slotDirSign,
                    progressProvider = progressProvider,
                    startOffsetFraction = slotStartOffset,
                    style = style,
                    color = color,
                    fontWeight = fontWeight,
                )
            }
        }

        if (model.suffix.isNotEmpty()) {
            Text(
                text = model.suffix,
                style = style,
                color = color,
                fontWeight = fontWeight,
                maxLines = maxLines,
                softWrap = softWrap,
            )
        }
    }
}

@Composable
private fun RollingDigitSlot(
    previous: Char?,
    current: Char?,
    directionSign: Int,
    progressProvider: () -> Float,
    startOffsetFraction: Float,
    style: TextStyle,
    color: Color,
    fontWeight: FontWeight?,
) {
    // 使用目标字符（减位时为 null 不占稳态宽度，避免留白）
    val sizingChar = current
    Box(
        modifier = Modifier.clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (sizingChar != null) {
            // 透明占位确定槽位宽与行高，避免滚动帧引发父容器抖动
            Text(
                text = sizingChar.toString(),
                style = style,
                color = Color.Transparent,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
            )
        }

        if (previous != null) {
            Text(
                text = previous.toString(),
                style = style,
                color = color,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    val p = progressProvider().coerceIn(0f, 1f)
                    val startY = startOffsetFraction * size.height
                    val endY = -directionSign * size.height
                    translationY = startY + (endY - startY) * p
                    alpha = (1f - p * 1.15f).coerceIn(0f, 1f)
                },
            )
        }

        if (current != null) {
            Text(
                text = current.toString(),
                style = style,
                color = color,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    val p = progressProvider().coerceIn(0f, 1f)
                    val startY = (startOffsetFraction + directionSign) * size.height
                    translationY = startY * (1f - p)
                    alpha = if (previous == null) {
                        (p * 1.25f).coerceIn(0f, 1f)
                    } else {
                        (0.15f + p * 0.85f).coerceIn(0f, 1f)
                    }
                },
            )
        }
    }
}

/**
 * 观看时长滚动文本（与 `formatWatchDurationMs` 完全一致）：
 * 小时与分钟分别独立逐位滚动，单位标签静止不晃。
 */
@Composable
fun RollingDurationText(
    ms: Long,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    animateFromZero: Boolean = false,
) {
    val parts = remember(ms) { splitWatchDurationParts(ms) }
    val showHours = parts.hours > 0L
    val showMinutes = parts.hours == 0L || parts.minutes > 0L
    val tabularStyle = remember(style) { style.copy(fontFeatureSettings = "tnum") }
    val fullDescription = remember(parts) {
        when {
            parts.hours <= 0L -> "${parts.minutes}分钟"
            parts.minutes <= 0L -> "${parts.hours}小时"
            else -> "${parts.hours}小时${parts.minutes}分钟"
        }
    }
    val initialHours = if (animateFromZero) "0小时" else null
    val initialMinutes = if (animateFromZero) "0分钟" else null

    Row(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = fullDescription
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = showHours,
            enter = fadeIn(tween(Motion.FADE_THROUGH_MS)) + expandHorizontally(Motion.layoutSpring()),
            exit = fadeOut(tween(Motion.OVERLAY_MS)) + shrinkHorizontally(Motion.layoutSpring()),
        ) {
            RollingNumberText(
                text = "${parts.hours}小时",
                style = tabularStyle,
                color = color,
                fontWeight = fontWeight,
                initialText = initialHours,
                animateOnFirstAppear = animateFromZero && showHours,
            )
        }
        AnimatedVisibility(
            visible = showMinutes,
            enter = fadeIn(tween(Motion.FADE_THROUGH_MS)) + expandHorizontally(Motion.layoutSpring()),
            exit = fadeOut(tween(Motion.OVERLAY_MS)) + shrinkHorizontally(Motion.layoutSpring()),
        ) {
            RollingNumberText(
                text = "${parts.minutes}分钟",
                style = tabularStyle,
                color = color,
                fontWeight = fontWeight,
                initialText = initialMinutes,
                animateOnFirstAppear = animateFromZero && showMinutes,
            )
        }
    }
}
