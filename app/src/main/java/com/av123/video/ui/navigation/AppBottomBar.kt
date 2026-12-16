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

/** 底部一级目的地 */
enum class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(Routes.HOME, R.string.tab_home, AppIcons.Home, AppIcons.HomeOutline),
    CHANNELS(Routes.CHANNELS, R.string.tab_channels, AppIcons.Category, AppIcons.CategoryOutline),
    HISTORY(Routes.HISTORY, R.string.tab_history, AppIcons.History, AppIcons.HistoryOutline),
    PROFILE(Routes.PROFILE, R.string.tab_profile, AppIcons.Person, AppIcons.PersonOutline);

    companion object {
        val topLevelRoutes = entries.map { it.route }.toSet()
    }
}

/**
 * 单一底栏：在“贴底满宽”和“悬浮胶囊”之间按 [morph] 形变。
 * morph = 0 贴底（80dp、满宽、不透明），morph = 1 悬浮（64dp、24dp 边距、32dp 圆角、Haze 模糊）。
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
            .padding(horizontal = 24.dp * morph, vertical = 10.dp * morph)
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
                    val itemWidth = maxWidth / TopLevelDestination.entries.size
                    val selectedIndex = TopLevelDestination.entries
                        .indexOfFirst { it.route == currentRoute }
                        .coerceAtLeast(0)
                    val indicatorOffset by animateDpAsState(
                        targetValue = itemWidth * selectedIndex,
                        animationSpec = Motion.pageEnter<Dp>(),
                        label = "tabIndicator"
                    )
                    // 选中胶囊铺满条目，并在条目之间滑动
                    Box(
                        Modifier
                            .offset { IntOffset((indicatorOffset + 4.dp).roundToPx(), 0) }
                            .width(itemWidth - 8.dp)
                            .fillMaxHeight()
                            .padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(24.dp))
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
