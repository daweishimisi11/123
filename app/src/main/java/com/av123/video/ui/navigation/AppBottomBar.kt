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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** 贴底满宽高度 / 悬浮胶囊高度与最大宽度 */
internal val DOCKED_BOTTOM_BAR_HEIGHT = 74.dp
internal val FLOATING_BOTTOM_BAR_HEIGHT = 62.dp
private val FLOATING_BOTTOM_BAR_MAX_WIDTH = 288.dp
private val FLOATING_BOTTOM_BAR_MIN_H_MARGIN = 24.dp
private val FLOATING_INDICATOR_MAX_WIDTH = 82.dp

/** 底部一级目的地（精简为 3 Tab：首页 / 关注 / 我的） */
enum class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(Routes.HOME, R.string.tab_home, AppIcons.Home, AppIcons.HomeOutline),
    FOLLOWED(Routes.FOLLOWED, R.string.tab_followed, AppIcons.Stars, AppIcons.StarsOutline),
    PROFILE(Routes.PROFILE, R.string.tab_profile, AppIcons.Person, AppIcons.PersonOutline);

    companion object {
        val topLevelRoutes = entries.map { it.route }.toSet()
    }
}

/**
 * 单一底栏：在“贴底满宽”和“悬浮胶囊”之间按 [morph] 形变。
 * - morph = 0 贴底（74dp、满宽、不透明、顶部细分割线）
 * - morph = 1 悬浮（62dp、居中胶囊最宽 288dp、31dp 圆角、Haze 模糊）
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
    val clampedMorph = morph.coerceIn(0f, 1f)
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
        val floatingWidth = (maxWidth - FLOATING_BOTTOM_BAR_MIN_H_MARGIN * 2)
            .coerceAtMost(FLOATING_BOTTOM_BAR_MAX_WIDTH)
            .coerceAtLeast(0.dp)
        val barWidth = lerp(maxWidth, floatingWidth, clampedMorph)

        Surface(
            modifier = Modifier
                .width(barWidth)
                .height(barHeight)
                .then(
                    if (clampedMorph > 0.01f) {
                        Modifier.border(
                            width = 0.8.dp,
                            color = scheme.outlineVariant.copy(alpha = 0.45f * clampedMorph),
                            shape = shape
                        )
                    } else {
                        Modifier
                    }
                ),
            shape = shape,
            color = scheme.surfaceContainerHigh.copy(alpha = 1f - clampedMorph),
            shadowElevation = 6.dp * clampedMorph
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (clampedMorph > 0.01f && hazeState != null) {
                            Modifier.hazeEffect(
                                state = hazeState,
                                style = HazeStyle(
                                    backgroundColor = scheme.surface,
                                    tints = listOf(
                                        HazeTint(
                                            scheme.surfaceContainerHigh.copy(alpha = 0.54f)
                                        )
                                    ),
                                    blurRadius = 24.dp,
                                    noiseFactor = 0.03f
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
                    val count = TopLevelDestination.entries.size
                    val itemWidth = maxWidth / count
                    val selectedIndex = TopLevelDestination.entries
                        .indexOfFirst { it.route == currentRoute }
                        .coerceAtLeast(0)
                    val indicatorWidth = (itemWidth - 12.dp)
                        .coerceAtMost(FLOATING_INDICATOR_MAX_WIDTH)
                        .coerceAtLeast(48.dp)
                    val indicatorVerticalPad = lerp(11.dp, 6.dp, clampedMorph)
                    val indicatorCorner = lerp(26.dp, 25.dp, clampedMorph)
                    val indicatorOffset by animateDpAsState(
                        targetValue = itemWidth * selectedIndex + (itemWidth - indicatorWidth) / 2,
                        animationSpec = Motion.pageEnter<Dp>(),
                        label = "tabIndicator"
                    )
                    // 选中胶囊居中于各槽位，比例收敛避免 3 Tab 显得宽扁
                    Box(
                        Modifier
                            .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                            .width(indicatorWidth)
                            .fillMaxHeight()
                            .padding(vertical = indicatorVerticalPad)
                            .clip(RoundedCornerShape(indicatorCorner))
                            .background(scheme.primaryContainer)
                    )
                    val haptics = rememberAppHaptics()
                    Row(Modifier.fillMaxSize()) {
                        TopLevelDestination.entries.forEach { destination ->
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
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tint,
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
