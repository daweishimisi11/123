package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import dev.chrisbanes.haze.glass.hazeGlass
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 下拉菜单 / 弹窗默认遮罩与尺寸常量 */
private val DIALOG_MIN_WIDTH = 280.dp
private val DIALOG_MAX_WIDTH = 560.dp
private val DIALOG_HORIZONTAL_MARGIN = 24.dp
private val DIALOG_VERTICAL_MARGIN = 16.dp
private val MENU_VERTICAL_PADDING = 8.dp
private val MENU_EDGE_MARGIN = 12.dp
private val SHEET_DISMISS_MAX_DISTANCE = 120.dp
private val SHEET_DISMISS_VELOCITY_DP = 900.dp

/** 浮层（菜单/操作表）深色文字轻投影：仅增强文字层可读性，不改变玻璃参数 */
@Composable
fun appOverlayTextShadow(): Shadow? {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    if (!isDark) return null
    val density = LocalDensity.current
    return Shadow(
        color = Color.Black.copy(alpha = 0.5f),
        offset = Offset(0f, with(density) { 0.5.dp.toPx() }),
        blurRadius = with(density) { 4.dp.toPx() }
    )
}

private val DialogEnterSpring = spring<Float>(
    dampingRatio = 0.80f,
    stiffness = 380f
)

private val MenuDropletScaleXSpring = spring<Float>(
    dampingRatio = 0.72f,
    stiffness = 460f
)

private val MenuDropletScaleYSpring = spring<Float>(
    dampingRatio = 0.76f,
    stiffness = 380f
)

private val SheetEnterSpring = spring<Float>(
    dampingRatio = 0.86f,
    stiffness = 360f
)

/**
 * 纯函数：计算下拉菜单在宿主内的定位（与按钮共享顶边/底边及左边/右边，形成液滴就地替换展开效果）。
 * - 水平方向：优先左缘对齐触发按钮左缘；右侧溢出时右缘对齐触发按钮右缘；最后钳制至安全边距内。
 * - 垂直方向：优先与触发按钮顶边齐平向下展开；下方放不下且上方空间更大时，与触发按钮底边齐平向上展开。
 */
internal fun calculateInWindowDropdownPosition(
    anchorBounds: IntRect,
    hostSize: IntSize,
    contentSize: IntSize,
    offsetPx: IntOffset,
    marginPx: Int,
    topSafePx: Int,
    bottomSafePx: Int,
    layoutDirection: LayoutDirection
): Pair<IntOffset, Boolean> {
    val minX = marginPx
    val directedOffsetX = if (layoutDirection == LayoutDirection.Ltr) offsetPx.x else -offsetPx.x
    val maxX = (hostSize.width - contentSize.width - marginPx).coerceAtLeast(minX)
    val rawLeft = if (layoutDirection == LayoutDirection.Ltr) {
        anchorBounds.left + directedOffsetX
    } else {
        anchorBounds.right - contentSize.width + directedOffsetX
    }
    // 右侧放不下时优先让菜单右缘对齐触发控件右缘（共享右边缘），再钳制到安全区
    val overflowRight = rawLeft + contentSize.width > hostSize.width - marginPx
    val alignedLeft = if (overflowRight) {
        if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - contentSize.width + offsetPx.x
        } else {
            anchorBounds.left + offsetPx.x
        }
    } else {
        rawLeft
    }
    val x = alignedLeft.coerceIn(minX, maxX)

    // 顶栏按钮可能位于 statusBar + 6dp（小于 marginPx）：共享锚点顶边时不额外向下推离，仍保证不侵入状态栏
    val anchorTopOffset = (anchorBounds.top + offsetPx.y - topSafePx).coerceAtLeast(0)
    val minY = topSafePx + minOf(marginPx, anchorTopOffset)
    val maxY = (hostSize.height - bottomSafePx - marginPx - contentSize.height).coerceAtLeast(minY)
    val belowTopY = anchorBounds.top + offsetPx.y
    val aboveBottomY = anchorBounds.bottom - contentSize.height - offsetPx.y

    val fitsBelow = belowTopY + contentSize.height <= hostSize.height - bottomSafePx - marginPx
    val fitsAbove = aboveBottomY >= minY
    val placedAbove = if (fitsBelow) {
        false
    } else if (fitsAbove) {
        true
    } else {
        val spaceBelow = hostSize.height - bottomSafePx - marginPx - anchorBounds.top
        val spaceAbove = anchorBounds.bottom - (topSafePx + marginPx)
        spaceAbove > spaceBelow
    }
    val y = if (placedAbove) {
        aboveBottomY.coerceIn(minY, maxY)
    } else {
        belowTopY.coerceIn(minY, maxY)
    }
    return IntOffset(x, y) to placedAbove
}

/** 构造基于锚点共享边角的 TransformOrigin（使菜单从按钮重合角如液滴般就地展开） */
private fun computeAnchorTransformOrigin(
    anchorBounds: IntRect,
    popupPosition: IntOffset,
    contentSize: IntSize,
    placedAbove: Boolean
): TransformOrigin {
    if (contentSize.width <= 0 || contentSize.height <= 0) {
        return TransformOrigin(0.5f, if (placedAbove) 1f else 0f)
    }
    val leftDist = kotlin.math.abs(popupPosition.x - anchorBounds.left)
    val rightDist = kotlin.math.abs((popupPosition.x + contentSize.width) - anchorBounds.right)
    val pivotX = when {
        leftDist <= 4 -> 0f
        rightDist <= 4 -> 1f
        else -> {
            val anchorCenterX = (anchorBounds.left + anchorBounds.right) / 2f
            ((anchorCenterX - popupPosition.x) / contentSize.width.toFloat()).coerceIn(0f, 1f)
        }
    }
    val pivotY = if (placedAbove) 1f else 0f
    return TransformOrigin(pivotX, pivotY)
}

/** 受应用锁保护的主 Window 内嵌通用 Dialog（实时采样 hazeSource 折射） */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val isFullscreen = !properties.usePlatformDefaultWidth
    val targetScrimAlpha = if (isFullscreen) 0f else if (isDark) 0.48f else 0.36f
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val scrimAlpha = animateFloatAsState(
        targetValue = if (appeared) targetScrimAlpha else 0f,
        animationSpec = Motion.Overlay,
        label = "appDialogScrim"
    )
    val contentAlpha = animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = Motion.Overlay,
        label = "appDialogAlpha"
    )
    val contentScale = animateFloatAsState(
        targetValue = if (appeared) 1f else if (isFullscreen) 1f else 1.2f,
        animationSpec = DialogEnterSpring,
        label = "appDialogScale"
    )

    RegisterInWindowOverlay(
        type = InWindowOverlayType.DIALOG,
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        scrimColor = { Color.Black.copy(alpha = scrimAlpha.value) },
        hasScrim = targetScrimAlpha > 0f,
        consumeAllBackgroundInput = true,
        blocksBackgroundAccessibility = true,
        onDismissRequest = onDismissRequest
    ) { _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isFullscreen) {
                        Modifier
                    } else {
                        Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(
                                horizontal = DIALOG_HORIZONTAL_MARGIN,
                                vertical = DIALOG_VERTICAL_MARGIN
                            )
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        alpha = contentAlpha.value
                        scaleX = contentScale.value
                        scaleY = contentScale.value
                    }
                    .then(
                        if (isFullscreen) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { /* 拦截卡片内点击，防止透传至遮罩关闭 */ }
                        }
                    )
            ) {
                content()
            }
        }
    }
}

/** 受应用锁保护的主 Window 内嵌 Material3 AlertDialog（实时液态玻璃折射） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties()
) {
    val glassMode = LocalLiquidGlassMode.current
    val overlayHazeState = LocalOverlayHazeState.current
    val glassStyle = GlassStyles.alertStyle(mode = glassMode)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val targetScrimAlpha = if (isDark) 0.48f else 0.34f

    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val scrimAlpha = animateFloatAsState(
        targetValue = if (appeared) targetScrimAlpha else 0f,
        animationSpec = Motion.Overlay,
        label = "alertScrim"
    )
    val contentAlpha = animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = Motion.Overlay,
        label = "alertAlpha"
    )
    val contentScale = animateFloatAsState(
        targetValue = if (appeared) 1f else 1.2f,
        animationSpec = DialogEnterSpring,
        label = "alertScale"
    )

    RegisterInWindowOverlay(
        type = InWindowOverlayType.DIALOG,
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        scrimColor = { Color.Black.copy(alpha = scrimAlpha.value) },
        hasScrim = true,
        consumeAllBackgroundInput = true,
        blocksBackgroundAccessibility = true,
        onDismissRequest = onDismissRequest
    ) { overlayZIndex ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(
                    horizontal = DIALOG_HORIZONTAL_MARGIN,
                    vertical = DIALOG_VERTICAL_MARGIN
                ),
            contentAlignment = Alignment.Center
        ) {
            val innerContent: @Composable () -> Unit = {
                Column(
                    modifier = Modifier
                        .padding(24.dp)
                ) {
                    if (icon != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CompositionLocalProvider(LocalContentColor provides iconContentColor) {
                                icon()
                            }
                        }
                    }
                    if (title != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 16.dp),
                            contentAlignment = if (icon != null) Alignment.Center else Alignment.CenterStart
                        ) {
                            CompositionLocalProvider(
                                LocalContentColor provides titleContentColor,
                                LocalTextStyle provides MaterialTheme.typography.headlineSmall
                            ) {
                                title()
                            }
                        }
                    }
                    if (text != null) {
                        Box(
                            modifier = Modifier
                                .weight(weight = 1f, fill = false)
                                .padding(bottom = 24.dp)
                        ) {
                            CompositionLocalProvider(
                                LocalContentColor provides textContentColor,
                                LocalTextStyle provides MaterialTheme.typography.bodyMedium
                            ) {
                                text()
                            }
                        }
                    }
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        CompositionLocalProvider(
                            LocalContentColor provides MaterialTheme.colorScheme.primary,
                            LocalTextStyle provides MaterialTheme.typography.labelLarge
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                dismissButton?.invoke()
                                confirmButton()
                            }
                        }
                    }
                }
            }

            val cardBaseModifier = modifier
                .widthIn(min = DIALOG_MIN_WIDTH, max = DIALOG_MAX_WIDTH)
                .graphicsLayer {
                    alpha = contentAlpha.value
                    scaleX = contentScale.value
                    scaleY = contentScale.value
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* 消费弹窗内点击 */ }

            if (glassMode != LiquidGlassMode.NONE && overlayHazeState != null) {
                Box(
                    modifier = cardBaseModifier
                        .shadow(
                            elevation = 16.dp,
                            shape = shape,
                            ambientColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.16f),
                            spotColor = Color.Black.copy(alpha = if (isDark) 0.65f else 0.22f)
                        )
                        .clip(shape)
                        .hazeGlass(
                            input = overlayHazeInput(overlayHazeState, overlayZIndex),
                            style = glassStyle
                        )
                        .border(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f),
                            shape = shape
                        )
                ) {
                    innerContent()
                }
            } else {
                Surface(
                    modifier = cardBaseModifier,
                    shape = shape,
                    color = containerColor,
                    tonalElevation = tonalElevation,
                    shadowElevation = 6.dp
                ) {
                    innerContent()
                }
            }
        }
    }
}

/** 受应用锁保护的主 Window 内嵌 Material3 ModalBottomSheet（支持拖拽关闭与实时玻璃折射） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER")
    sheetState: SheetState = rememberModalBottomSheetState(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = 0.dp,
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.windowInsets },
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
    content: @Composable ColumnScope.() -> Unit
) {
    val glassMode = LocalLiquidGlassMode.current
    val overlayHazeState = LocalOverlayHazeState.current
    val glassStyle = GlassStyles.alertStyle(mode = glassMode)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var sheetHeightPx by remember { mutableIntStateOf(0) }
    val maxDismissDistancePx = with(density) { SHEET_DISMISS_MAX_DISTANCE.toPx() }
    val dismissVelocityPx = with(density) { SHEET_DISMISS_VELOCITY_DP.toPx() }

    val enterProgress = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }
    var isDismissing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        enterProgress.animateTo(1f, SheetEnterSpring)
    }

    fun requestDismissByDrag() {
        if (isDismissing) return
        isDismissing = true
        scope.launch {
            val target = if (sheetHeightPx > 0) sheetHeightPx.toFloat() else maxDismissDistancePx * 2f
            dragOffsetY.animateTo(target, tween(durationMillis = Motion.OVERLAY_MS))
            onDismissRequest()
        }
    }

    fun settleOrDismiss(velocityY: Float) {
        val threshold = if (sheetHeightPx > 0) {
            minOf(sheetHeightPx * 0.25f, maxDismissDistancePx)
        } else {
            maxDismissDistancePx
        }
        if (dragOffsetY.value > threshold || velocityY > dismissVelocityPx) {
            requestDismissByDrag()
        } else {
            scope.launch {
                dragOffsetY.animateTo(0f, SheetEnterSpring)
            }
        }
    }

    val nestedScrollConnection = remember(sheetHeightPx, maxDismissDistancePx, dismissVelocityPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (isDismissing) return Offset.Zero
                val delta = available.y
                if (delta < 0f && dragOffsetY.value > 0f) {
                    val consumed = delta.coerceAtLeast(-dragOffsetY.value)
                    scope.launch { dragOffsetY.snapTo((dragOffsetY.value + consumed).coerceAtLeast(0f)) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (isDismissing) return Offset.Zero
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    scope.launch { dragOffsetY.snapTo((dragOffsetY.value + available.y).coerceAtLeast(0f)) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dragOffsetY.value > 0f && !isDismissing) {
                    settleOrDismiss(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val scrimColorProvider: () -> Color = {
        val effectiveScrimAlpha = (scrimColor.alpha * enterProgress.value *
            if (sheetHeightPx > 0) (1f - (dragOffsetY.value / sheetHeightPx.toFloat()).coerceIn(0f, 1f)) else 1f)
            .coerceIn(0f, 1f)
        scrimColor.copy(alpha = effectiveScrimAlpha)
    }

    val resolvedInsets = contentWindowInsets().union(WindowInsets.navigationBars).union(WindowInsets.ime)

    RegisterInWindowOverlay(
        type = InWindowOverlayType.SHEET,
        dismissOnBackPress = properties.shouldDismissOnBackPress,
        dismissOnClickOutside = true,
        scrimColor = scrimColorProvider,
        hasScrim = scrimColor.alpha > 0f,
        consumeAllBackgroundInput = true,
        blocksBackgroundAccessibility = true,
        onDismissRequest = onDismissRequest
    ) { overlayZIndex ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentAlignment = Alignment.BottomCenter
        ) {
            val sheetBody: @Composable () -> Unit = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(resolvedInsets)
                ) {
                    if (dragHandle != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .draggable(
                                    orientation = Orientation.Vertical,
                                    state = rememberDraggableState { delta ->
                                        if (!isDismissing) {
                                            val next = (dragOffsetY.value + delta).coerceAtLeast(0f)
                                            scope.launch { dragOffsetY.snapTo(next) }
                                        }
                                    },
                                    onDragStopped = { velocity -> settleOrDismiss(velocity) }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            dragHandle()
                        }
                    } else {
                        Spacer(Modifier.height(4.dp))
                    }
                    CompositionLocalProvider(LocalContentColor provides contentColor) {
                        content()
                    }
                }
            }

            val containerModifier = modifier
                .fillMaxWidth()
                .widthIn(max = sheetMaxWidth)
                .onSizeChanged { sheetHeightPx = it.height }
                .nestedScroll(nestedScrollConnection)
                .graphicsLayer {
                    val hiddenOffset = if (sheetHeightPx > 0) sheetHeightPx.toFloat() else 800f
                    translationY = hiddenOffset * (1f - enterProgress.value) + dragOffsetY.value
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* 消费面板内点击，防止误触遮罩关闭 */ }

            if (glassMode != LiquidGlassMode.NONE && overlayHazeState != null) {
                Box(
                    modifier = containerModifier
                        .shadow(
                            elevation = 16.dp,
                            shape = shape,
                            ambientColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.16f),
                            spotColor = Color.Black.copy(alpha = if (isDark) 0.65f else 0.22f)
                        )
                        .clip(shape)
                        .hazeGlass(
                            input = overlayHazeInput(overlayHazeState, overlayZIndex),
                            style = glassStyle
                        )
                        .border(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f),
                            shape = shape
                        )
                ) {
                    sheetBody()
                }
            } else {
                Surface(
                    modifier = containerModifier,
                    shape = shape,
                    color = containerColor,
                    contentColor = contentColor,
                    tonalElevation = tonalElevation,
                    shadowElevation = 8.dp
                ) {
                    sheetBody()
                }
            }
        }
    }
}

/** 计算下拉菜单液滴展开动画的初始 X/Y 缩放比（带安全夹取与零尺寸回退） */
internal fun computeMenuDropletStartScale(
    anchorSize: IntSize,
    contentSize: IntSize
): Pair<Float, Float> {
    val startScaleX = if (contentSize.width > 0 && anchorSize.width > 0) {
        (anchorSize.width.toFloat() / contentSize.width.toFloat()).coerceIn(0.32f, 0.96f)
    } else {
        0.72f
    }
    val startScaleY = if (contentSize.height > 0 && anchorSize.height > 0) {
        (anchorSize.height.toFloat() / contentSize.height.toFloat()).coerceIn(0.16f, 0.92f)
    } else {
        0.56f
    }
    return startScaleX to startScaleY
}

/** 受应用锁保护的主 Window 内嵌 DropdownMenu（共享锚点边缘液滴展开 + 实时统一玻璃折射） */
@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = MenuDefaults.shape,
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    var anchorBoundsInRoot by remember { mutableStateOf(IntRect.Zero) }
    // 零尺寸锚点测量节点始终挂载：测量父容器（包裹触发按钮的 Box）边界，与原生 Popup 行为一致
    Spacer(
        modifier = Modifier
            .size(0.dp)
            .onGloballyPositioned { coords ->
                val anchorCoords = coords.parentLayoutCoordinates ?: coords
                val bounds = anchorCoords.boundsInRoot()
                anchorBoundsInRoot = IntRect(
                    left = bounds.left.roundToInt(),
                    top = bounds.top.roundToInt(),
                    right = bounds.right.roundToInt(),
                    bottom = bounds.bottom.roundToInt()
                )
            }
    )

    if (!expanded) return

    val controller = LocalInWindowOverlayController.current ?: return
    val glassMode = LocalLiquidGlassMode.current
    val overlayHazeState = LocalOverlayHazeState.current
    val glassStyle = GlassStyles.menuStyle(mode = glassMode)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val offsetPx = with(density) { IntOffset(offset.x.roundToPx(), offset.y.roundToPx()) }
    val marginPx = with(density) { MENU_EDGE_MARGIN.roundToPx() }
    val topSafePx = WindowInsets.statusBars.getTop(density)
    val bottomSafePx = maxOf(
        WindowInsets.navigationBars.getBottom(density),
        WindowInsets.ime.getBottom(density)
    )

    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    val ready = contentSize != IntSize.Zero
    val animScaleX = remember { Animatable(0.72f) }
    val animScaleY = remember { Animatable(0.56f) }
    val animAlpha = remember { Animatable(0f) }

    // 液滴粘连展开：等到首次测量拿到真实 contentSize 后再以锚点宽高比为起点启动动画，
    // 避免首次组合 contentSize == IntSize.Zero 时锁死为回退值；同时在图层阶段读取动画值避免逐帧重组。
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        val (startScaleX, startScaleY) = computeMenuDropletStartScale(
            anchorSize = IntSize(anchorBoundsInRoot.width, anchorBoundsInRoot.height),
            contentSize = contentSize
        )
        animScaleX.snapTo(startScaleX)
        animScaleY.snapTo(startScaleY)
        animAlpha.snapTo(0f)
        launch { animScaleX.animateTo(1f, MenuDropletScaleXSpring) }
        launch { animScaleY.animateTo(1f, MenuDropletScaleYSpring) }
        launch { animAlpha.animateTo(1f, tween(durationMillis = 150)) }
    }

    RegisterInWindowOverlay(
        type = InWindowOverlayType.MENU,
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        scrimColor = { Color.Transparent },
        consumeAllBackgroundInput = properties.focusable,
        blocksBackgroundAccessibility = properties.focusable,
        onDismissRequest = onDismissRequest
    ) { overlayZIndex ->
        val anchorInHost = translateBoundsToHost(anchorBoundsInRoot, controller.hostOriginInRoot)
        val (position, placedAbove) = calculateInWindowDropdownPosition(
            anchorBounds = anchorInHost,
            hostSize = controller.hostSize,
            contentSize = contentSize,
            offsetPx = offsetPx,
            marginPx = marginPx,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx,
            layoutDirection = layoutDirection
        )
        val origin = computeAnchorTransformOrigin(
            anchorBounds = anchorInHost,
            popupPosition = position,
            contentSize = contentSize,
            placedAbove = placedAbove
        )

        val menuModifier = modifier
            .offset { position }
            .onSizeChanged { contentSize = it }
            .graphicsLayer {
                transformOrigin = origin
                scaleX = animScaleX.value
                scaleY = animScaleY.value
                alpha = if (ready) animAlpha.value else 0f
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* 消费菜单内空白区域点击 */ }

        val menuBody: @Composable () -> Unit = {
            val availableBelowPx = (
                controller.hostSize.height - bottomSafePx - marginPx -
                    (anchorInHost.top + offsetPx.y)
                ).coerceAtLeast(0)
            val availableAbovePx = (
                (anchorInHost.bottom - offsetPx.y) - (topSafePx + marginPx)
                ).coerceAtLeast(0)
            // 长菜单与按钮共享顶边/底边，高度限制在对应方向可用安全区内并内部滚动
            val maxMenuHeightPx = if (placedAbove) availableAbovePx else availableBelowPx
            val maxMenuHeightDp = with(density) {
                maxMenuHeightPx.coerceAtLeast(120.dp.roundToPx()).toDp()
            }
            Column(
                modifier = Modifier
                    .width(IntrinsicSize.Max)
                    .heightIn(max = maxMenuHeightDp)
                    .verticalScroll(scrollState)
                    .padding(vertical = MENU_VERTICAL_PADDING),
                content = content
            )
        }

        if (glassMode != LiquidGlassMode.NONE && overlayHazeState != null) {
            Box(
                modifier = menuModifier
                    .shadow(
                        elevation = shadowElevation.coerceAtLeast(8.dp),
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.50f else 0.14f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.60f else 0.20f)
                    )
                    .clip(shape)
                    .hazeGlass(
                        input = overlayHazeInput(overlayHazeState, overlayZIndex),
                        style = glassStyle
                    )
                    .then(
                        if (!isDark) {
                            Modifier.background(
                                MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.16f)
                            )
                        } else {
                            Modifier
                        }
                    )
                    .then(if (border != null) Modifier.border(border, shape) else Modifier)
            ) {
                menuBody()
            }
        } else {
            Surface(
                modifier = menuModifier,
                shape = shape,
                color = containerColor,
                tonalElevation = tonalElevation,
                shadowElevation = shadowElevation,
                border = border
            ) {
                menuBody()
            }
        }
    }
}

/** 受应用锁保护的主 Window 内嵌通用 Popup（复用调用方 PopupPositionProvider） */
@Composable
fun AppPopup(
    popupPositionProvider: PopupPositionProvider,
    onDismissRequest: (() -> Unit)? = null,
    properties: PopupProperties = PopupProperties(),
    content: @Composable () -> Unit
) {
    var anchorBoundsInRoot by remember { mutableStateOf(IntRect.Zero) }
    Spacer(
        modifier = Modifier
            .size(0.dp)
            .onGloballyPositioned { coords ->
                val anchorCoords = coords.parentLayoutCoordinates ?: coords
                val bounds = anchorCoords.boundsInRoot()
                anchorBoundsInRoot = IntRect(
                    left = bounds.left.roundToInt(),
                    top = bounds.top.roundToInt(),
                    right = bounds.right.roundToInt(),
                    bottom = bounds.bottom.roundToInt()
                )
            }
    )

    val controller = LocalInWindowOverlayController.current ?: return
    val layoutDirection = LocalLayoutDirection.current
    var contentSize by remember { mutableStateOf(IntSize.Zero) }

    RegisterInWindowOverlay(
        type = InWindowOverlayType.POPUP,
        dismissOnBackPress = properties.dismissOnBackPress && onDismissRequest != null,
        dismissOnClickOutside = properties.dismissOnClickOutside && onDismissRequest != null,
        scrimColor = { Color.Transparent },
        consumeAllBackgroundInput = properties.focusable,
        blocksBackgroundAccessibility = properties.focusable,
        onDismissRequest = onDismissRequest
    ) { _ ->
        val anchorInHost = translateBoundsToHost(anchorBoundsInRoot, controller.hostOriginInRoot)
        val position = popupPositionProvider.calculatePosition(
            anchorBounds = anchorInHost,
            windowSize = controller.hostSize,
            layoutDirection = layoutDirection,
            popupContentSize = contentSize
        )
        val ready = contentSize != IntSize.Zero

        Box(
            modifier = Modifier
                .offset { position }
                .onSizeChanged { contentSize = it }
                .graphicsLayer { alpha = if (ready) 1f else 0f }
        ) {
            content()
        }
    }
}
