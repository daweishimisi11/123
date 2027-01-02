package com.av123.video.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.av123.video.ui.lock.LocalAppLockState
import com.av123.video.ui.theme.Motion
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** 主 Window 内嵌浮层类型 */
enum class InWindowOverlayType {
    DIALOG,
    SHEET,
    MENU,
    POPUP
}

/** 浮层宿主根内容 Haze 采样源 zIndex（固定有限值） */
internal const val OVERLAY_BASE_SOURCE_Z_INDEX = 0f

/** 浮层宿主根内容 Haze 采样源 key */
internal const val OVERLAY_BASE_SOURCE_KEY = "in_window_overlay_base"

/** 站内浮层退场动画时长（与全局 [Motion.OVERLAY_MS] 一致，160ms） */
internal const val OVERLAY_EXIT_MS = Motion.OVERLAY_MS

/** 浮层退场时的轻缩比例（居中弹窗使用，避免锚点菜单漂移） */
private const val OVERLAY_EXIT_DIALOG_MIN_SCALE = 0.94f

/** 底部抽屉退场时的轻落位移 */
private val OVERLAY_EXIT_SHEET_OFFSET = 36.dp

/** 浮层退场绘制变换参数 */
internal data class OverlayExitTransform(
    val alpha: Float,
    val scale: Float,
    val translationY: Float
)

/**
 * 纯函数：根据浮层类型与退场进度 [progress]（`1f` 完全可见 → `0f` 完全隐藏）计算退场变换。
 * - `DIALOG`：轻缩淡出；
 * - `SHEET`：轻落下沉淡出；
 * - `MENU` / `POPUP`：原地淡出（不向屏幕中心偏移，避免脱离锚点）。
 */
internal fun computeOverlayExitTransform(
    type: InWindowOverlayType,
    progress: Float,
    sheetExitOffsetPx: Float
): OverlayExitTransform {
    val p = progress.coerceIn(0f, 1f)
    return when (type) {
        InWindowOverlayType.DIALOG -> OverlayExitTransform(
            alpha = p,
            scale = OVERLAY_EXIT_DIALOG_MIN_SCALE + (1f - OVERLAY_EXIT_DIALOG_MIN_SCALE) * p,
            translationY = 0f
        )

        InWindowOverlayType.SHEET -> OverlayExitTransform(
            alpha = p,
            scale = 1f,
            translationY = (1f - p) * sheetExitOffsetPx
        )

        InWindowOverlayType.MENU,
        InWindowOverlayType.POPUP -> OverlayExitTransform(
            alpha = p,
            scale = 1f,
            translationY = 0f
        )
    }
}

/** 退场期间仅在卡片自身矩形内拦截并丢弃指针事件，防止淡出尾帧重复触发按钮回调 */
internal fun Modifier.blockPointerEventsWhenExiting(isExiting: Boolean): Modifier =
    if (!isExiting) {
        this
    } else {
        pointerInput(Unit) {
            awaitEachGesture {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                    if (event.changes.none { it.pressed }) break
                }
            }
        }
    }

/** 有限递增 zIndex 分配器：避免使用 Float.POSITIVE_INFINITY / NaN */
internal object OverlayZIndexAllocator {
    const val BASE_Z_INDEX: Float = 0f
    const val STEP: Float = 1f
    const val MAX_Z_INDEX: Float = 1_000_000f

    fun nextZIndex(currentEntriesZIndices: List<Float>): Float {
        val maxFinite = currentEntriesZIndices
            .asSequence()
            .filter { it.isFinite() && it >= BASE_Z_INDEX }
            .maxOrNull() ?: BASE_Z_INDEX
        val candidate = maxFinite + STEP
        return if (candidate.isFinite() && candidate <= MAX_Z_INDEX) {
            candidate
        } else {
            // 极端兜底：回绕紧缩空间（实际 UI 栈深度远低于百万层）
            currentEntriesZIndices.size.toFloat() + STEP
        }
    }
}

/** 纯栈运算：获取按 LIFO 规则当前唯一应响应返回键的活跃条目 id（忽略退场中条目） */
internal fun resolveTopBackHandlerEntryId(
    entries: List<OverlayStackMeta>,
    isAppLocked: Boolean
): Long? {
    if (isAppLocked) return null
    val top = entries.lastOrNull { !it.isExiting } ?: return null
    return if (top.dismissOnBackPress) top.id else null
}

/** 纯栈运算：某索引层是否被其上方的任意条目遮盖（用于无障碍聚焦隔离） */
internal fun isLayerCoveredByOverlay(
    layerIndex: Int,
    totalEntries: Int
): Boolean = layerIndex < totalEntries - 1

/** 纯栈运算：某索引层是否被其上方任意**活跃且阻断无障碍**的条目遮盖（忽略退场中条目） */
internal fun isEntryCoveredByActiveOverlay(
    entries: List<OverlayStackMeta>,
    entryIndex: Int
): Boolean {
    if (entryIndex !in entries.indices) return false
    for (i in entryIndex + 1 until entries.size) {
        if (!entries[i].isExiting && entries[i].blocksBackgroundAccessibility) {
            return true
        }
    }
    return false
}

/** 纯栈运算：计算锚点在宿主坐标系中的矩形 */
internal fun translateBoundsToHost(
    anchorBoundsInRoot: IntRect,
    hostOriginInRoot: IntOffset
): IntRect = anchorBoundsInRoot.translate(-hostOriginInRoot.x, -hostOriginInRoot.y)

/** 供单测与栈决策使用的轻量元数据 */
internal data class OverlayStackMeta(
    val id: Long,
    val zIndex: Float,
    val type: InWindowOverlayType,
    val dismissOnBackPress: Boolean,
    val dismissOnClickOutside: Boolean,
    val blocksBackgroundAccessibility: Boolean = true,
    val isExiting: Boolean = false
)

/** 单个活跃浮层条目 */
@Stable
internal class OverlayEntry(
    val id: Long,
    val zIndex: Float,
    val type: InWindowOverlayType,
    dismissOnBackPress: Boolean,
    dismissOnClickOutside: Boolean,
    val hasScrim: Boolean,
    scrimColor: () -> Color,
    consumeAllBackgroundInput: Boolean,
    blocksBackgroundAccessibility: Boolean,
    onDismissRequest: (() -> Unit)?,
    content: @Composable (overlayZIndex: Float) -> Unit
) {
    var dismissOnBackPress by mutableStateOf(dismissOnBackPress)
    var dismissOnClickOutside by mutableStateOf(dismissOnClickOutside)
    // 遮罩颜色由绘制阶段按需读取（可安全读取动画 State），避免动画期间逐帧重组宿主
    var scrimColor: () -> Color = scrimColor
    var consumeAllBackgroundInput by mutableStateOf(consumeAllBackgroundInput)
    var blocksBackgroundAccessibility by mutableStateOf(blocksBackgroundAccessibility)
    var onDismissRequest by mutableStateOf(onDismissRequest)
    var content by mutableStateOf(content)
    /** 退场中标记：置为 true 后立即失去返回栈/焦点/遮罩拦截权，短动画结束再彻底移除 */
    var isExiting by mutableStateOf(false)

    fun toMeta(): OverlayStackMeta = OverlayStackMeta(
        id = id,
        zIndex = zIndex,
        type = type,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        blocksBackgroundAccessibility = blocksBackgroundAccessibility,
        isExiting = isExiting
    )
}

/**
 * 主 Window 内嵌浮层控制器：
 * - 维护有序 [entries] 栈，所有层均持有严格递增的有限 [OverlayEntry.zIndex]；
 * - 统一协调返回键 LIFO 顺序、多层折射采样源过滤与无障碍聚焦隔离。
 */
@Stable
class InWindowOverlayController {
    private val idCounter = AtomicLong(1L)
    internal val entries = mutableStateListOf<OverlayEntry>()
    internal var isAppLocked: Boolean = false

    /** 当前宿主尺寸（像素），供锚点浮层做边缘翻转定位 */
    var hostSize by mutableStateOf(IntSize.Zero)
        internal set

    /** 当前宿主在根视图坐标系中的左上角偏移（像素） */
    var hostOriginInRoot by mutableStateOf(IntOffset.Zero)
        internal set

    /** 当前是否存在活跃浮层（忽略退场中条目，供轮播/动效降载判断） */
    val hasOverlays: Boolean
        get() = entries.any { !it.isExiting }

    internal fun allocateEntry(
        type: InWindowOverlayType,
        dismissOnBackPress: Boolean,
        dismissOnClickOutside: Boolean,
        hasScrim: Boolean,
        scrimColor: () -> Color,
        consumeAllBackgroundInput: Boolean,
        blocksBackgroundAccessibility: Boolean,
        onDismissRequest: (() -> Unit)?,
        content: @Composable (overlayZIndex: Float) -> Unit
    ): OverlayEntry {
        val nextZ = OverlayZIndexAllocator.nextZIndex(entries.map { it.zIndex })
        return OverlayEntry(
            id = idCounter.getAndIncrement(),
            zIndex = nextZ,
            type = type,
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            hasScrim = hasScrim,
            scrimColor = scrimColor,
            consumeAllBackgroundInput = consumeAllBackgroundInput,
            blocksBackgroundAccessibility = blocksBackgroundAccessibility,
            onDismissRequest = onDismissRequest,
            content = content
        )
    }

    internal fun show(entry: OverlayEntry) {
        if (entries.none { it.id == entry.id }) {
            entries.add(entry)
        }
    }

    /** 触发浮层退场：锁屏态立即移除；常态标记退场并由 [OverlayLayer] 完成短动画后移除 */
    internal fun dismiss(id: Long) {
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0) return
        val entry = entries[index]
        if (isAppLocked) {
            entries.removeAt(index)
        } else if (!entry.isExiting) {
            entry.isExiting = true
        }
    }

    internal fun removeImmediately(id: Long) {
        val index = entries.indexOfFirst { it.id == id }
        if (index >= 0) {
            entries.removeAt(index)
        }
    }

    internal fun removeExitingImmediately() {
        for (i in entries.lastIndex downTo 0) {
            if (entries[i].isExiting) {
                entries.removeAt(i)
            }
        }
    }

    internal fun indexOf(id: Long): Int = entries.indexOfFirst { it.id == id }
}

/** 宿主级控制器（由 [InWindowOverlayHost] 提供） */
val LocalInWindowOverlayController =
    staticCompositionLocalOf<InWindowOverlayController?> { null }

/** 宿主级根 HazeState（由 [InWindowOverlayHost] 提供，底页固定 zIndex = 0f） */
val LocalOverlayHazeState =
    staticCompositionLocalOf<HazeState?> { null }

/** 当前浮层自身的有限 zIndex（未在浮层内时为 0f） */
internal val LocalCurrentOverlayZIndex =
    compositionLocalOf { OVERLAY_BASE_SOURCE_Z_INDEX }

/** 当前浮层是否正处于退场动画阶段（供卡片表面禁收指针事件，避免尾帧误触） */
internal val LocalOverlayIsExiting =
    compositionLocalOf { false }

private const val MAX_CACHED_OVERLAY_SELECTIONS = 32
private val overlaySelectionCache = ConcurrentHashMap<Float, HazeSourceSelection>()

/** 按 layerZIndex 缓存 HazeSourceSelection，避免浮层每次重组新建 FilteredHazeSourceSelection 与 lambda */
internal fun overlaySourceSelectionFor(layerZIndex: Float): HazeSourceSelection {
    val key = if (layerZIndex == 0f) 0f else layerZIndex
    overlaySelectionCache[key]?.let { return it }
    val created = HazeSourceSelection.Behind.where { meta ->
        meta.zIndex.isFinite() && meta.zIndex < key
    }
    if (overlaySelectionCache.size < MAX_CACHED_OVERLAY_SELECTIONS) {
        return overlaySelectionCache.putIfAbsent(key, created) ?: created
    }
    return created
}

/** 构造仅采样严格低于 [layerZIndex] 的 HazeInput（确保多层浮层逐层精确折射且不自采样） */
internal fun overlayHazeInput(
    hazeState: HazeState,
    layerZIndex: Float
): HazeInput = HazeInput.Sources(
    state = hazeState,
    selection = overlaySourceSelectionFor(layerZIndex)
)

/**
 * 主 Window 内嵌浮层宿主：
 * 挂载在 `AppLockGate { ... }` 内部，使全部弹窗/抽屉/菜单/浮层与视频预览都在同一 Window 内
 * 实时采样 `hazeSource` 折射背后画面；应用锁锁定期间保留状态并冻结重绘、禁用返回与遮罩关闭。
 */
@Composable
fun InWindowOverlayHost(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val controller = remember { InWindowOverlayController() }
    val rootHazeState = rememberHazeState()
    val isAppLocked = LocalAppLockState.current?.unlocked == false
    SideEffect {
        controller.isAppLocked = isAppLocked
    }
    LaunchedEffect(controller, isAppLocked) {
        if (isAppLocked) {
            controller.removeExitingImmediately()
        }
    }

    val hasAnyOverlay by remember(controller) {
        derivedStateOf { controller.entries.any { !it.isExiting } }
    }
    val topCoversAccessibility by remember(controller) {
        derivedStateOf {
            controller.entries.lastOrNull { !it.isExiting }?.blocksBackgroundAccessibility == true
        }
    }
    val topActiveEntryId by remember(controller) {
        derivedStateOf {
            controller.entries.lastOrNull { !it.isExiting }?.id
        }
    }
    val topBackEntryId by remember(controller, isAppLocked) {
        derivedStateOf {
            resolveTopBackHandlerEntryId(
                entries = controller.entries.map { it.toMeta() },
                isAppLocked = isAppLocked
            )
        }
    }

    CompositionLocalProvider(
        LocalInWindowOverlayController provides controller,
        LocalOverlayHazeState provides rootHazeState
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    controller.hostSize = coords.size
                    val bounds = coords.boundsInRoot()
                    controller.hostOriginInRoot = IntOffset(
                        x = bounds.left.roundToInt(),
                        y = bounds.top.roundToInt()
                    )
                }
        ) {
            // 底层主内容：显式有限 zIndex = 0f；有模态浮层覆盖时隔离无障碍聚焦与键盘焦点
            val baseBlocked = hasAnyOverlay && topCoversAccessibility
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(OVERLAY_BASE_SOURCE_Z_INDEX)
                    .hazeSource(
                        state = rootHazeState,
                        zIndex = OVERLAY_BASE_SOURCE_Z_INDEX,
                        key = OVERLAY_BASE_SOURCE_KEY
                    )
                    .focusProperties { canFocus = !baseBlocked }
                    .then(
                        if (baseBlocked) {
                            Modifier.semantics { hideFromAccessibility() }
                        } else {
                            Modifier
                        }
                    )
            ) {
                content()
            }

            // 活跃浮层栈：严格按有限递增 zIndex 渲染；锁定期间冻结重绘且不销毁活跃浮层状态，退场中条目立即清除
            val entriesMeta = controller.entries.map { it.toMeta() }
            val totalEntries = entriesMeta.size
            controller.entries.forEachIndexed { index, entry ->
                key(entry.id) {
                    val isTop = !entry.isExiting && entry.id == topActiveEntryId
                    val hasOverlayAbove = index < totalEntries - 1
                    val isCoveredByTop = isEntryCoveredByActiveOverlay(entriesMeta, index)

                    OverlayLayer(
                        entry = entry,
                        controller = controller,
                        rootHazeState = rootHazeState,
                        isAppLocked = isAppLocked,
                        isTop = isTop,
                        hasOverlayAbove = hasOverlayAbove,
                        isCoveredByTop = isCoveredByTop,
                        isTopBackTarget = entry.id == topBackEntryId
                    )
                }
            }
        }
    }
}

/** 单个浮层容器：将遮罩/输入拦截/返回栈与 [OverlayEntryContentHost] 分层隔离 */
@Composable
private fun OverlayLayer(
    entry: OverlayEntry,
    controller: InWindowOverlayController,
    rootHazeState: HazeState,
    isAppLocked: Boolean,
    isTop: Boolean,
    hasOverlayAbove: Boolean,
    isCoveredByTop: Boolean,
    isTopBackTarget: Boolean
) {
    val exitProgress = remember(entry.id) { Animatable(1f) }
    val sheetExitOffsetPx = with(LocalDensity.current) { OVERLAY_EXIT_SHEET_OFFSET.toPx() }
    val isExiting = entry.isExiting

    LaunchedEffect(entry.id, isExiting, isAppLocked) {
        if (!isExiting) return@LaunchedEffect
        if (isAppLocked) {
            controller.removeImmediately(entry.id)
            return@LaunchedEffect
        }
        exitProgress.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = OVERLAY_EXIT_MS,
                easing = Motion.EmphasizedAccelerateEasing
            )
        )
        controller.removeImmediately(entry.id)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(entry.zIndex)
            // 仅当上方还有其他浮层（含退场中）时才将本层登记为 Haze 采样源，避免单浮层多余离屏录制
            .then(
                if (hasOverlayAbove) {
                    Modifier.hazeSource(
                        state = rootHazeState,
                        zIndex = entry.zIndex,
                        key = entry.id
                    )
                } else {
                    Modifier
                }
            )
            // 应用锁生效期间不放置浮层内容：既不绘制也不接收输入与无障碍焦点，
            // 同时完整保留其组合树与输入/滚动/播放状态，解锁后原样恢复
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    if (!isAppLocked) {
                        placeable.place(0, 0)
                    }
                }
            }
            .focusProperties { canFocus = !isAppLocked && !isCoveredByTop && !isExiting }
            .then(
                if (isCoveredByTop || isAppLocked || isExiting) {
                    Modifier.semantics { hideFromAccessibility() }
                } else {
                    Modifier
                }
            )
    ) {
        // 遮罩层：拦截下层全部点击/拖拽事件，并按配置响应外部点击关闭；退场期立即放行全部手势
        val scrimModifier = Modifier
            .fillMaxSize()
            .then(
                if (entry.hasScrim) {
                    Modifier.drawBehind {
                        val scrim = entry.scrimColor()
                        val effectiveAlpha = if (isExiting) {
                            (scrim.alpha * exitProgress.value).coerceIn(0f, 1f)
                        } else {
                            scrim.alpha
                        }
                        if (effectiveAlpha > 0f) {
                            drawRect(color = scrim.copy(alpha = effectiveAlpha))
                        }
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (!isExiting && entry.consumeAllBackgroundInput) {
                    Modifier.pointerInput(
                        entry.id,
                        isAppLocked,
                        isTop,
                        entry.dismissOnClickOutside
                    ) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val slop = viewConfiguration.touchSlop
                            var canceledOrDragged = false
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { change ->
                                    if (change.id == down.id) {
                                        val moved = (change.position - down.position).getDistance()
                                        if (moved > slop) canceledOrDragged = true
                                    }
                                    change.consume()
                                }
                                val downChange = event.changes.firstOrNull { it.id == down.id }
                                if (downChange == null || !downChange.pressed) {
                                    break
                                }
                            }
                            if (!canceledOrDragged &&
                                !isAppLocked &&
                                isTop &&
                                entry.dismissOnClickOutside
                            ) {
                                entry.onDismissRequest?.invoke()
                            }
                        }
                    }
                } else if (!isExiting && entry.dismissOnClickOutside) {
                    Modifier.clickable(
                        interactionSource = remember(entry.id) {
                            MutableInteractionSource()
                        },
                        indication = null,
                        enabled = !isAppLocked && isTop
                    ) {
                        entry.onDismissRequest?.invoke()
                    }
                } else {
                    Modifier
                }
            )
            .clearAndSetSemantics {}

        if (entry.hasScrim || (!isExiting && (entry.consumeAllBackgroundInput || entry.dismissOnClickOutside))) {
            Box(modifier = scrimModifier)
        }

        // 严格 LIFO 返回栈：置于内容之前注册，使内容内自定义 BackHandler 仍可优先接管；退场期不占用返回键
        BackHandler(
            enabled = !isExiting && isTopBackTarget && entry.onDismissRequest != null
        ) {
            entry.onDismissRequest?.invoke()
        }

        CompositionLocalProvider(
            LocalCurrentOverlayZIndex provides entry.zIndex,
            LocalOverlayIsExiting provides isExiting
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isExiting) {
                            Modifier.graphicsLayer {
                                val transform = computeOverlayExitTransform(
                                    type = entry.type,
                                    progress = exitProgress.value,
                                    sheetExitOffsetPx = sheetExitOffsetPx
                                )
                                alpha = transform.alpha
                                scaleX = transform.scale
                                scaleY = transform.scale
                                translationY = transform.translationY
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                OverlayEntryContentHost(entry = entry)
            }
        }
    }
}

/** 独立重启边界：将 [OverlayEntry.content] 的快照读取限定在本层，更新时不会带动宿主与兄弟浮层重组 */
@Composable
private fun OverlayEntryContentHost(entry: OverlayEntry) {
    entry.content(entry.zIndex)
}

/**
 * 声明式把一条浮层注册进 [InWindowOverlayHost]：
 * 调用方重组时通过 [SideEffect] 实时刷新 content 与属性，退出组合时自动从栈中移除。
 */
@Composable
internal fun RegisterInWindowOverlay(
    type: InWindowOverlayType,
    dismissOnBackPress: Boolean,
    dismissOnClickOutside: Boolean,
    scrimColor: () -> Color,
    hasScrim: Boolean = false,
    consumeAllBackgroundInput: Boolean,
    blocksBackgroundAccessibility: Boolean = true,
    onDismissRequest: (() -> Unit)?,
    content: @Composable (overlayZIndex: Float) -> Unit
) {
    val controller = LocalInWindowOverlayController.current ?: return
    val entry = remember(controller) {
        controller.allocateEntry(
            type = type,
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            hasScrim = hasScrim,
            scrimColor = scrimColor,
            consumeAllBackgroundInput = consumeAllBackgroundInput,
            blocksBackgroundAccessibility = blocksBackgroundAccessibility,
            onDismissRequest = onDismissRequest,
            content = content
        )
    }

    SideEffect {
        entry.dismissOnBackPress = dismissOnBackPress
        entry.dismissOnClickOutside = dismissOnClickOutside
        entry.scrimColor = scrimColor
        entry.consumeAllBackgroundInput = consumeAllBackgroundInput
        entry.blocksBackgroundAccessibility = blocksBackgroundAccessibility
        entry.onDismissRequest = onDismissRequest
        entry.content = content
    }

    DisposableEffect(controller, entry.id) {
        controller.show(entry)
        onDispose {
            controller.dismiss(entry.id)
        }
    }
}
