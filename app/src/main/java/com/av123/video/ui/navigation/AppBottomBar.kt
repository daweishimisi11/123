package com.av123.video.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.av123.video.R
import com.av123.video.data.prefs.BottomBarConfig
import com.av123.video.data.prefs.BottomBarMiddleItem
import com.av123.video.data.prefs.DEFAULT_BOTTOM_BAR_CONFIG
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/** 贴底满宽高度 / 悬浮胶囊高度与自适应最大宽度 */
internal val DOCKED_BOTTOM_BAR_HEIGHT = 74.dp
internal val FLOATING_BOTTOM_BAR_HEIGHT = 64.dp
internal val FLOATING_BOTTOM_BAR_3_TAB_MAX_WIDTH = 280.dp
internal val FLOATING_BOTTOM_BAR_4_TAB_MAX_WIDTH = 356.dp
private val FLOATING_BOTTOM_BAR_MIN_H_MARGIN_3 = 28.dp
private val FLOATING_BOTTOM_BAR_MIN_H_MARGIN_4 = 16.dp
private val FLOATING_INDICATOR_MAX_WIDTH = 80.dp

/** 底部一级目的地集合（实际展示槽位由用户 BottomBarConfig 决定） */
enum class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(Routes.HOME, R.string.tab_home, AppIcons.Home, AppIcons.HomeOutline),
    FOLLOWED(Routes.FOLLOWED, R.string.tab_followed, AppIcons.Stars, AppIcons.StarsOutline),
    HISTORY(Routes.TAB_HISTORY, R.string.tab_history, AppIcons.History, AppIcons.HistoryOutline),
    FAVORITES(Routes.TAB_FAVORITES, R.string.tab_favorites, AppIcons.Favorite, AppIcons.FavoriteBorder),
    PROFILE(Routes.PROFILE, R.string.tab_profile, AppIcons.Person, AppIcons.PersonOutline);

    companion object {
        val topLevelRoutes = entries.map { it.route }.toSet()
    }
}

/** 根据用户配置解析生效的底栏槽位序列（首尾固定为首页与我的） */
internal fun resolveBottomBarDestinations(config: BottomBarConfig): List<TopLevelDestination> =
    buildList {
        add(TopLevelDestination.HOME)
        config.middleItems.forEach { item ->
            add(
                when (item) {
                    BottomBarMiddleItem.FOLLOWED -> TopLevelDestination.FOLLOWED
                    BottomBarMiddleItem.HISTORY -> TopLevelDestination.HISTORY
                    BottomBarMiddleItem.FAVORITES -> TopLevelDestination.FAVORITES
                }
            )
        }
        add(TopLevelDestination.PROFILE)
    }

/** 悬浮毛玻璃胶囊的目标最大宽度：3 Tab 紧凑收敛，4 Tab 舒展均衡 */
internal fun resolveFloatingBarMaxWidth(tabCount: Int): Dp =
    if (tabCount >= 4) FLOATING_BOTTOM_BAR_4_TAB_MAX_WIDTH else FLOATING_BOTTOM_BAR_3_TAB_MAX_WIDTH

/**
 * 单一底栏：在“贴底满宽”和“悬浮毛玻璃胶囊”之间按 [morph] 形变。
 * - morph = 0 贴底（74dp、满宽、不透明、顶部细分割线）
 * - morph = 1 悬浮（64dp、居中胶囊按 3/4 槽位自适应宽度、32dp 全圆角、Haze 毛玻璃 + 顶部高光光学描边）
 */
@Composable
internal fun MorphingAppBottomBar(
    navController: NavHostController,
    currentRoute: String?,
    scrollToTopTicks: MutableMap<String, Int>,
    destinations: List<TopLevelDestination> = resolveBottomBarDestinations(DEFAULT_BOTTOM_BAR_CONFIG),
    hazeState: HazeState? = null,
    morph: Float
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val clampedMorph = morph.coerceIn(0f, 1f)
    val tabCount = destinations.size.coerceAtLeast(1)
    val targetFloatingMaxWidth by animateDpAsState(
        targetValue = resolveFloatingBarMaxWidth(tabCount),
        animationSpec = Motion.pageEnter<Dp>(),
        label = "floatingBarMaxWidth"
    )
    val targetFloatingMargin by animateDpAsState(
        targetValue = if (tabCount >= 4) FLOATING_BOTTOM_BAR_MIN_H_MARGIN_4 else FLOATING_BOTTOM_BAR_MIN_H_MARGIN_3,
        animationSpec = Motion.pageEnter<Dp>(),
        label = "floatingBarMargin"
    )
    val barHeight = lerp(DOCKED_BOTTOM_BAR_HEIGHT, FLOATING_BOTTOM_BAR_HEIGHT, clampedMorph)
    val cornerRadius = (FLOATING_BOTTOM_BAR_HEIGHT / 2) * clampedMorph
    val shape = RoundedCornerShape(cornerRadius)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(vertical = 10.dp * clampedMorph),
        contentAlignment = Alignment.Center
    ) {
        val floatingWidth = (maxWidth - targetFloatingMargin * 2)
            .coerceAtMost(targetFloatingMaxWidth)
            .coerceAtLeast(0.dp)
        val barWidth = lerp(maxWidth, floatingWidth, clampedMorph)

        // 光学玻璃描边：顶部更亮模拟环境光高光，底部柔和收边
        val glassBorderBrush = Brush.verticalGradient(
            colors = if (isDark) {
                listOf(
                    Color.White.copy(alpha = 0.24f * clampedMorph),
                    scheme.outlineVariant.copy(alpha = 0.36f * clampedMorph),
                    Color.White.copy(alpha = 0.08f * clampedMorph)
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.88f * clampedMorph),
                    scheme.outlineVariant.copy(alpha = 0.34f * clampedMorph),
                    scheme.outlineVariant.copy(alpha = 0.20f * clampedMorph)
                )
            }
        )

        Surface(
            modifier = Modifier
                .width(barWidth)
                .height(barHeight)
                .then(
                    if (clampedMorph > 0.01f) {
                        Modifier.border(
                            width = 0.9.dp,
                            brush = glassBorderBrush,
                            shape = shape
                        )
                    } else {
                        Modifier
                    }
                ),
            shape = shape,
            color = scheme.surfaceContainerHigh.copy(alpha = 1f - clampedMorph),
            shadowElevation = (if (isDark) 8.dp else 10.dp) * clampedMorph
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (clampedMorph > 0.01f && hazeState != null) {
                            Modifier.hazeBlur(
                                input = HazeInput.Sources(hazeState),
                                style = HazeBlurStyle {
                                    backgroundColor(scheme.surface)
                                    colorEffects(
                                        listOf(
                                            HazeColorEffect.tint(
                                                scheme.surfaceContainerHigh.copy(
                                                    alpha = if (isDark) 0.56f else 0.68f
                                                )
                                            )
                                        )
                                    )
                                    blurRadius(28.dp)
                                    noiseFactor(0.03f)
                                }
                            )
                        } else if (clampedMorph > 0.01f) {
                            Modifier.background(
                                scheme.surfaceContainerHigh.copy(
                                    alpha = if (isDark) 0.86f else 0.92f
                                )
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                if (clampedMorph < 0.99f) {
                    HorizontalDivider(
                        modifier = Modifier.align(Alignment.TopCenter),
                        thickness = 0.6.dp,
                        color = scheme.outlineVariant.copy(alpha = 0.4f * (1f - clampedMorph))
                    )
                }

                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val itemWidth = maxWidth / tabCount
                    val selectedIndex = destinations
                        .indexOfFirst { it.route == currentRoute }
                        .coerceAtLeast(0)
                    val indicatorWidth = (itemWidth - 10.dp)
                        .coerceAtMost(FLOATING_INDICATOR_MAX_WIDTH)
                        .coerceAtLeast(48.dp)
                    val indicatorVerticalPad = lerp(11.dp, 6.dp, clampedMorph)
                    val indicatorCorner = lerp(26.dp, 26.dp, clampedMorph)
                    val indicatorOffset by animateDpAsState(
                        targetValue = itemWidth * selectedIndex + (itemWidth - indicatorWidth) / 2,
                        animationSpec = Motion.pageEnter<Dp>(),
                        label = "tabIndicator"
                    )
                    val indicatorAlpha = if (clampedMorph > 0.01f) {
                        if (isDark) 0.86f else 0.90f
                    } else {
                        1f
                    }
                    // 选中胶囊居中于各槽位，随毛玻璃模式微透增强层级
                    Box(
                        Modifier
                            .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                            .width(indicatorWidth)
                            .fillMaxHeight()
                            .padding(vertical = indicatorVerticalPad)
                            .clip(RoundedCornerShape(indicatorCorner))
                            .background(scheme.primaryContainer.copy(alpha = indicatorAlpha))
                    )
                    val haptics = rememberAppHaptics()
                    Row(Modifier.fillMaxSize()) {
                        destinations.forEach { destination ->
                            val selected = currentRoute == destination.route
                            val tint by animateColorAsState(
                                targetValue = if (selected) scheme.onPrimaryContainer
                                else scheme.onSurfaceVariant,
                                animationSpec = Motion.MorphColorSpring,
                                label = "tabTint"
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(horizontal = 4.dp, vertical = 6.dp)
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
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
                                            tint = tint,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(destination.labelRes),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                        ),
                                        color = tint,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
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
