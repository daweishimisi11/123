package com.av123.video.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** 底部一级目的地：首页 / 关注 / 我的 */
enum class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(Routes.HOME, R.string.tab_home, AppIcons.Home, AppIcons.HomeOutline),
    FOLLOWED(Routes.FOLLOWED, R.string.tab_followed, AppIcons.Favorite, AppIcons.FavoriteBorder),
    PROFILE(Routes.PROFILE, R.string.tab_profile, AppIcons.Person, AppIcons.PersonOutline);

    companion object {
        val topLevelRoutes = entries.map { it.route }.toSet()
    }
}

/** 3 Tab 底栏的指示块几何：宽度不再按单格铺满，而是收敛为图标后的圆润胶囊 */
internal data class BottomBarTabMetrics(
    val itemWidth: Dp,
    val indicatorWidth: Dp,
    val indicatorHeight: Dp,
    val indicatorTop: Dp
)

/**
 * 按容器宽度、Tab 数量与贴底/悬浮形变进度计算选中指示块几何：
 * - 单格变宽时，指示块固定收敛在 64–68dp 的胶囊区间，避免宽扁呆板；
 * - 贴底态 68×32 居中于图标区，悬浮态收为 64×32，随 morph 平滑过渡。
 */
internal fun computeBottomBarTabMetrics(
    containerWidth: Dp,
    tabCount: Int,
    morph: Float
): BottomBarTabMetrics {
    val count = tabCount.coerceAtLeast(1)
    val progress = morph.coerceIn(0f, 1f)
    val itemWidth = containerWidth / count
    val preferredWidth = 68.dp - 4.dp * progress
    val indicatorWidth = minOf(preferredWidth, (itemWidth - 12.dp).coerceAtLeast(32.dp))
    return BottomBarTabMetrics(
        itemWidth = itemWidth,
        indicatorWidth = indicatorWidth,
        indicatorHeight = 32.dp,
        indicatorTop = 16.dp - 8.dp * progress
    )
}

/**
 * 单一底栏：在“贴底满宽”和“悬浮胶囊”之间按 [morph] 形变。
 * morph = 0 贴底（80dp、满宽、不透明），morph = 1 悬浮（64dp、28dp 边距、32dp 圆角、Haze 模糊）。
 */
@Composable
internal fun MorphingAppBottomBar(
    navController: NavHostController,
    currentRoute: String?,
    scrollToTopTicks: MutableMap<String, Int>,
    hazeState: HazeState? = null,
    morph: Float
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(32.dp * morph)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp * morph, vertical = 10.dp * morph)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp - 16.dp * morph)
                .border(
                    width = 1.dp,
                    color = scheme.outlineVariant.copy(alpha = 0.4f * morph),
                    shape = shape
                ),
            shape = shape,
            color = scheme.surfaceContainerHigh.copy(alpha = 1f - morph),
            shadowElevation = 8.dp * morph
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (morph > 0.01f && hazeState != null) {
                            Modifier.hazeEffect(
                                state = hazeState,
                                style = HazeStyle(
                                    backgroundColor = scheme.surface,
                                    tints = listOf(
                                        HazeTint(
                                            scheme.surfaceContainerHigh.copy(alpha = 0.45f)
                                        )
                                    ),
                                    blurRadius = 24.dp,
                                    noiseFactor = 0.04f
                                )
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val metrics = computeBottomBarTabMetrics(
                        containerWidth = maxWidth,
                        tabCount = TopLevelDestination.entries.size,
                        morph = morph
                    )
                    val selectedIndex = TopLevelDestination.entries
                        .indexOfFirst { it.route == currentRoute }
                        .coerceAtLeast(0)
                    val indicatorOffset by animateDpAsState(
                        targetValue = metrics.itemWidth * selectedIndex +
                            (metrics.itemWidth - metrics.indicatorWidth) / 2,
                        animationSpec = Motion.pageEnter<Dp>(),
                        label = "tabIndicator"
                    )
                    // 选中指示胶囊：固定在图标后方，随选中项滑动
                    Box(
                        Modifier
                            .offset {
                                IntOffset(
                                    indicatorOffset.roundToPx(),
                                    metrics.indicatorTop.roundToPx()
                                )
                            }
                            .width(metrics.indicatorWidth)
                            .height(metrics.indicatorHeight)
                            .clip(AppShapes.Pill)
                            .background(scheme.primaryContainer)
                    )
                    val haptics = rememberAppHaptics()
                    Row(Modifier.fillMaxSize()) {
                        TopLevelDestination.entries.forEach { destination ->
                            val selected = currentRoute == destination.route
                            val iconTint by animateColorAsState(
                                targetValue = if (selected) scheme.onPrimaryContainer
                                else scheme.onSurfaceVariant,
                                animationSpec = Motion.MorphColorSpring,
                                label = "tabIconTint"
                            )
                            val labelTint by animateColorAsState(
                                targetValue = if (selected) scheme.primary
                                else scheme.onSurfaceVariant,
                                animationSpec = Motion.MorphColorSpring,
                                label = "tabLabelTint"
                            )
                            val iconScale by animateFloatAsState(
                                targetValue = if (selected) 1f else 0.92f,
                                animationSpec = Motion.PressSpring,
                                label = "tabIconScale"
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .clickable {
                                        // 底栏属应用外壳：切换与重复点回顶都给一次轻反馈
                                        haptics.tick()
                                        if (selected) {
                                            scrollToTopTicks[destination.route] =
                                                (scrollToTopTicks[destination.route] ?: 0) + 1
                                        } else {
                                            navController.navigate(destination.route) {
                                                popUpTo(
                                                    navController.graph.findStartDestination().id
                                                ) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(64.dp)
                                            .height(32.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Crossfade(
                                            targetState = selected,
                                            animationSpec = Motion.FadeThrough,
                                            label = "tabIcon"
                                        ) { isSelected ->
                                            Icon(
                                                imageVector = if (isSelected) {
                                                    destination.selectedIcon
                                                } else {
                                                    destination.unselectedIcon
                                                },
                                                contentDescription = null,
                                                tint = iconTint,
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .graphicsLayer {
                                                        scaleX = iconScale
                                                        scaleY = iconScale
                                                    }
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(destination.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        },
                                        color = labelTint,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 底栏显隐动画（与紧凑/展开外壳保持一致的上下滑入滑出） */
@Composable
internal fun BottomBarWithAnimation(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(
            animationSpec = Motion.pageEnter<IntOffset>(),
            initialOffsetY = { it }
        ) + fadeIn(Motion.PageEnter),
        exit = slideOutVertically(
            animationSpec = Motion.pageExit<IntOffset>(),
            targetOffsetY = { it }
        ) + fadeOut(Motion.PageExit),
        content = content
    )
}
