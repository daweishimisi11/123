package com.av123.video.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import com.av123.video.LocalTabActive
import com.av123.video.data.prefs.TabAnimationMode
import com.av123.video.ui.components.LocalInWindowOverlayController
import com.av123.video.ui.theme.GlassStyleTokens

/** 一级 Tab 切换滑动方向 */
enum class TabSlideDirection {
    FORWARD,
    BACKWARD,
    NONE
}

/** 一级 Tab 切换图层角色 */
enum class TabLayerRole {
    EXITING,
    ENTERING
}

/** 纯 Kotlin 切换计划（跨页跳转仅挂载源页与目标页，跳过中间页） */
data class TabTransitionSpec(
    val fromRoute: String,
    val toRoute: String,
    val fromIndex: Int,
    val toIndex: Int,
    val direction: TabSlideDirection,
    val visibleRoutes: List<String>
)

/**
 * 解析从 [fromRoute] 切往 [toRoute] 的展示计划：
 * - 同页或无源页：仅挂载目标页，方向为 [TabSlideDirection.NONE]；
 * - 跨页跳转（例如 Tab 0 → Tab 3）：只返回 `[fromRoute, toRoute]`，跳过中间 Tab。
 */
fun resolveTabTransition(
    orderedRoutes: List<String>,
    fromRoute: String?,
    toRoute: String
): TabTransitionSpec {
    val toIdx = orderedRoutes.indexOf(toRoute).coerceAtLeast(0)
    if (fromRoute == null || fromRoute == toRoute) {
        return TabTransitionSpec(
            fromRoute = toRoute,
            toRoute = toRoute,
            fromIndex = toIdx,
            toIndex = toIdx,
            direction = TabSlideDirection.NONE,
            visibleRoutes = listOf(toRoute)
        )
    }
    val fromIdx = orderedRoutes.indexOf(fromRoute)
    if (fromIdx < 0) {
        return TabTransitionSpec(
            fromRoute = toRoute,
            toRoute = toRoute,
            fromIndex = toIdx,
            toIndex = toIdx,
            direction = TabSlideDirection.NONE,
            visibleRoutes = listOf(toRoute)
        )
    }
    val direction = if (toIdx > fromIdx) TabSlideDirection.FORWARD else TabSlideDirection.BACKWARD
    val visible = if (direction == TabSlideDirection.FORWARD) {
        listOf(fromRoute, toRoute)
    } else {
        listOf(toRoute, fromRoute)
    }
    return TabTransitionSpec(
        fromRoute = fromRoute,
        toRoute = toRoute,
        fromIndex = fromIdx,
        toIndex = toIdx,
        direction = direction,
        visibleRoutes = visible
    )
}

/**
 * 根据切换进度 [progress] ∈ [0, 1] 与屏幕宽度 [widthPx] 计算横向滑入/滑出像素位移。
 */
fun computeTabSlideOffsetPx(
    role: TabLayerRole,
    direction: TabSlideDirection,
    progress: Float,
    widthPx: Float
): Float {
    val p = progress.coerceIn(0f, 1f)
    return when (direction) {
        TabSlideDirection.NONE -> 0f
        TabSlideDirection.FORWARD -> when (role) {
            TabLayerRole.EXITING -> -widthPx * p
            TabLayerRole.ENTERING -> widthPx * (1f - p)
        }
        TabSlideDirection.BACKWARD -> when (role) {
            TabLayerRole.EXITING -> widthPx * p
            TabLayerRole.ENTERING -> -widthPx * (1f - p)
        }
    }
}

/**
 * 根据切换进度 [progress] ∈ [0, 1] 计算淡入淡出透明度。
 */
fun computeTabFadeAlpha(
    role: TabLayerRole,
    progress: Float
): Float {
    val p = progress.coerceIn(0f, 1f)
    return when (role) {
        TabLayerRole.EXITING -> 1f - p
        TabLayerRole.ENTERING -> p
    }
}

private val TabSlideEasing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

/**
 * 一级 Tab 常驻宿主：
 * - 禁止内容区左右滑手势切底栏（保留首页 `SiteHorizontalPager` 横滑切站）；
 * - 二级页仍留在 `NavHost` 中，继续享受 Navigation Compose 2.9.8 预测性返回；
 * - 支持 `SLIDE`（300ms easeOut，默认，顶栏随页滑、底栏固定折射两页）与 `FADE`（220ms easeInOut）；
 * - 跨页跳转跳过中间 Tab；切换期优先复用 [rememberGraphicsLayer] 快照合成，结束后切回实时树；
 * - 非活跃页通过 [LocalTabActive] 暂停轮播与非必要动画，保留滚动位置与 ViewModel 状态。
 */
@Composable
internal fun TopLevelTabHost(
    destinations: List<TopLevelDestination>,
    activeRoute: String,
    animationMode: TabAnimationMode,
    modifier: Modifier = Modifier,
    content: @Composable (route: String) -> Unit
) {
    val orderedRoutes = remember(destinations) { destinations.map { it.route } }
    val saveableHolder = rememberSaveableStateHolder()
    val overlayController = LocalInWindowOverlayController.current
    val hasOverlay = overlayController?.hasOverlays == true

    // 记录已捕获过至少一帧的离屏快照层（普通集合，避免 draw 阶段写入 SnapshotState 触发额外重组）
    val recordedRoutes = remember { mutableSetOf<String>() }
    val progress = remember { Animatable(1f) }
    var currentSpec by remember {
        mutableStateOf(
            resolveTabTransition(
                orderedRoutes = orderedRoutes,
                fromRoute = null,
                toRoute = activeRoute
            )
        )
    }
    var lastStableRoute by remember { mutableStateOf(activeRoute) }

    LaunchedEffect(activeRoute, orderedRoutes, animationMode) {
        if (activeRoute == lastStableRoute) {
            currentSpec = resolveTabTransition(orderedRoutes, null, activeRoute)
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        val spec = resolveTabTransition(
            orderedRoutes = orderedRoutes,
            fromRoute = lastStableRoute,
            toRoute = activeRoute
        )
        progress.snapTo(0f)
        currentSpec = spec
        lastStableRoute = activeRoute
        if (spec.direction == TabSlideDirection.NONE) {
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        when (animationMode) {
            TabAnimationMode.SLIDE -> progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = GlassStyleTokens.TAB_SLIDE_MS,
                    easing = TabSlideEasing
                )
            )
            TabAnimationMode.FADE -> progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = GlassStyleTokens.TAB_FADE_MS,
                    easing = FastOutSlowInEasing
                )
            )
        }
    }

    // 同步推导当前帧过渡计划与进度，避免 activeRoute 变化首帧闪烁目标页
    val hasPendingTransition = activeRoute != lastStableRoute
    val effectiveSpec = if (hasPendingTransition) {
        resolveTabTransition(orderedRoutes, lastStableRoute, activeRoute)
    } else {
        currentSpec
    }
    val effectiveProgress = if (hasPendingTransition) 0f else progress.value
    val isTransitioning = effectiveSpec.direction != TabSlideDirection.NONE && effectiveProgress < 0.999f
    val routesToMount = if (isTransitioning) {
        if (animationMode == TabAnimationMode.FADE) {
            listOf(effectiveSpec.fromRoute, effectiveSpec.toRoute)
        } else {
            effectiveSpec.visibleRoutes
        }
    } else {
        listOf(activeRoute)
    }

    // 为当前活跃目的地集合预分配固定数量 GraphicsLayer（最多 4–5 个一级 Tab）
    val homeLayer = rememberGraphicsLayer()
    val followedLayer = rememberGraphicsLayer()
    val historyLayer = rememberGraphicsLayer()
    val favoritesLayer = rememberGraphicsLayer()
    val profileLayer = rememberGraphicsLayer()
    val layerForRoute: (String) -> GraphicsLayer = { route ->
        when (route) {
            Routes.HOME -> homeLayer
            Routes.FOLLOWED -> followedLayer
            Routes.TAB_HISTORY -> historyLayer
            Routes.TAB_FAVORITES -> favoritesLayer
            else -> profileLayer
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        routesToMount.forEach { route ->
            androidx.compose.runtime.key(route) {
                val isEntering = route == effectiveSpec.toRoute
                val role = if (isEntering) TabLayerRole.ENTERING else TabLayerRole.EXITING
                val layer = layerForRoute(route)
                val useSnapshot = isTransitioning && route in recordedRoutes
                val isTabActive = route == activeRoute && !hasOverlay

                val motionModifier = Modifier.graphicsLayer {
                    val p = if (hasPendingTransition) 0f else progress.value
                    when {
                        !isTransitioning -> {
                            translationX = 0f
                            alpha = 1f
                        }
                        animationMode == TabAnimationMode.SLIDE -> {
                            translationX = computeTabSlideOffsetPx(
                                role = role,
                                direction = effectiveSpec.direction,
                                progress = p,
                                widthPx = size.width
                            )
                            alpha = 1f
                        }
                        else -> {
                            translationX = 0f
                            alpha = computeTabFadeAlpha(role = role, progress = p)
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(motionModifier)
                        .drawWithContent {
                            if (useSnapshot) {
                                // 切换期：直接绘制已录制的离屏快照层，避免实时树重绘掉帧
                                drawLayer(layer)
                            } else {
                                layer.record {
                                    this@drawWithContent.drawContent()
                                }
                                recordedRoutes.add(route)
                                drawLayer(layer)
                            }
                        }
                ) {
                    saveableHolder.SaveableStateProvider(key = route) {
                        CompositionLocalProvider(LocalTabActive provides isTabActive) {
                            content(route)
                        }
                    }
                }
            }
        }
    }
}
