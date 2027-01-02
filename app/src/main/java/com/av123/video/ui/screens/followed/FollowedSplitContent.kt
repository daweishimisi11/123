package com.av123.video.ui.screens.followed

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.prefs.FollowedCardLayout
import com.av123.video.data.repository.FollowedActress
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.PressableCard
import com.av123.video.ui.components.VideoCover
import com.av123.video.ui.components.VideoListRow
import com.av123.video.ui.components.VideoMetaLine
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.components.shimmerPlaceholder
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.components.GlassSurfacePresets
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.components.appGlassSurface
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.SurfaceProfile
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** 关注二级页左侧栏选中项：「全部更新」或某一位创作者 */
internal sealed interface FollowedRailSelection {
    data object AllUpdates : FollowedRailSelection
    data class Actress(val path: String) : FollowedRailSelection
}

/**
 * 解析并修正当前选中项（纯函数，便于单测验证边界态）：
 * - 空列表返回 null；
 * - 存在未读更新且当前未初始化时默认选中 [FollowedRailSelection.AllUpdates]；
 * - 当前处于 [FollowedRailSelection.AllUpdates] 但已无任何未读更新时，自动回退到第一位创作者；
 * - 当前选中的创作者已被移除时，优先回退到 [FollowedRailSelection.AllUpdates]（若有未读），否则第一位创作者。
 */
internal fun resolveFollowedRailSelection(
    actresses: List<FollowedActress>,
    current: FollowedRailSelection?
): FollowedRailSelection? {
    if (actresses.isEmpty()) return null
    val hasUnread = actresses.any { it.hasUnreadUpdate }
    return when (current) {
        null -> if (hasUnread) FollowedRailSelection.AllUpdates else FollowedRailSelection.Actress(actresses.first().path)
        FollowedRailSelection.AllUpdates -> {
            if (hasUnread) FollowedRailSelection.AllUpdates
            else FollowedRailSelection.Actress(actresses.first().path)
        }
        is FollowedRailSelection.Actress -> {
            if (actresses.any { it.path == current.path }) current
            else if (hasUnread) FollowedRailSelection.AllUpdates
            else FollowedRailSelection.Actress(actresses.first().path)
        }
    }
}

private val RAIL_WIDTH = 78.dp
private val RAIL_AVATAR_SIZE = 46.dp
private val RAIL_ITEM_SHAPE = AppShapes.Medium
private val RAIL_HEADER_SHAPE = AppShapes.Large
private val STICKY_HEADER_TOP_GAP = 6.dp
private val STICKY_HEADER_BOTTOM_GAP = 8.dp
private val ALL_UPDATES_HEADER_DEFAULT_CLEARANCE = 52.dp
private val ACTRESS_HEADER_DEFAULT_CLEARANCE = 58.dp
private val RAIL_FONT_STEPS = listOf(11.sp, 10.sp, 9.5.sp)

/**
 * 轻量化光学玻璃描边（零实时模糊，120Hz 滚动零 GPU 负担）。
 */
private fun opticalGlassRimBrush(
    isDark: Boolean,
    accent: Color,
    outlineVariant: Color
): Brush = Brush.verticalGradient(
    colors = if (isDark) {
        listOf(
            Color.White.copy(alpha = 0.22f),
            accent.copy(alpha = 0.16f),
            Color.White.copy(alpha = 0.05f)
        )
    } else {
        listOf(
            Color.White.copy(alpha = 0.85f),
            outlineVariant.copy(alpha = 0.30f),
            Color.White.copy(alpha = 0.22f)
        )
    }
)

private fun railDividerBrush(isDark: Boolean, outlineVariant: Color): Brush =
    Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = if (isDark) 0.16f else 0.7f),
            outlineVariant.copy(alpha = if (isDark) 0.28f else 0.36f),
            outlineVariant.copy(alpha = 0.08f)
        )
    )

/**
 * 关注二级页分栏主体（左侧独立创作者竖栏 + 右侧独立视频流，无顶部横条）：
 * - 仅在当前分组存在未读更新时，于第一位创作者上方显示「全部更新」入口；
 * - 左侧与右侧各自独立上下滚动，均保留恰当的悬浮底栏留白；
 * - 单选创作者支持上拉加载第 2 页+，并支持「单列横卡 / 单列大图卡片」实时切换；
 * - 全程使用色阶半透明与光学渐变描边，不对滚动区域叠加实时模糊，确保 120Hz 流畅。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowedSplitContent(
    actresses: List<FollowedActress>,
    feeds: Map<String, ActressFeedState>,
    newVideosByPath: Map<String, List<Video>>,
    selection: FollowedRailSelection?,
    cardLayout: FollowedCardLayout,
    isPullRefreshing: Boolean,
    emptyTitle: String,
    emptySubtitle: String,
    onSelectAllUpdates: () -> Unit,
    onSelectActress: (FollowedActress) -> Unit,
    onRefreshSingle: (FollowedActress) -> Unit,
    onRefreshAll: () -> Unit,
    onClearAllUpdates: () -> Unit,
    onOpenActress: (FollowedActress) -> Unit,
    onManageActress: (FollowedActress) -> Unit,
    onRetry: (String) -> Unit,
    onLoadMore: (FollowedActress) -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    contentAlpha: () -> Float,
    contentAlphaActive: Boolean = true,
    topInset: Dp = 0.dp,
    scrollToTopTick: Int = 0
) {
    if (actresses.isEmpty()) {
        EmptyState(
            icon = AppIcons.PersonAddAltOutline,
            title = emptyTitle,
            subtitle = emptySubtitle,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInset)
        )
        return
    }

    val haptics = rememberAppHaptics()
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val bottomInset = LocalBottomBarInset.current + 12.dp

    val hasUnreadUpdates = remember(actresses) { actresses.any { it.hasUnreadUpdate } }
    val unreadActressCount = remember(actresses) { actresses.count { it.hasUnreadUpdate } }
    val allUpdatesVideos = remember(actresses, feeds, newVideosByPath, hasUnreadUpdates) {
        if (!hasUnreadUpdates) emptyList()
        else buildAllUpdatesFeed(actresses, feeds, newVideosByPath)
    }

    val effectiveSelection = remember(actresses, selection) {
        resolveFollowedRailSelection(actresses, selection)
    }
    val selectedActress = remember(actresses, effectiveSelection) {
        (effectiveSelection as? FollowedRailSelection.Actress)?.let { sel ->
            actresses.firstOrNull { it.path == sel.path }
        }
    }

    val railListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var rightScrollToTopNonce by remember { mutableStateOf(0) }

    ScrollToTopOnTickEffect(scrollToTopTick = scrollToTopTick) {
        railListState.scrollToItem(0)
        rightScrollToTopNonce += 1
    }

    val railBgColor = scheme.surfaceContainerLow.copy(alpha = if (isDark) 0.58f else 0.72f)

    Row(modifier = Modifier.fillMaxSize()) {
        // 左侧独立滚动创作者竖栏
        Box(
            modifier = Modifier
                .width(RAIL_WIDTH)
                .fillMaxHeight()
                .background(railBgColor)
        ) {
            LazyColumn(
                state = railListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = topInset + 6.dp, bottom = bottomInset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (hasUnreadUpdates) {
                    item(key = "all-updates-rail-item") {
                        AllUpdatesRailItem(
                            selected = effectiveSelection is FollowedRailSelection.AllUpdates,
                            isDark = isDark,
                            surfaceBase = railBgColor,
                            onClick = {
                                haptics.tick()
                                if (effectiveSelection is FollowedRailSelection.AllUpdates) {
                                    rightScrollToTopNonce += 1
                                } else {
                                    onSelectAllUpdates()
                                }
                            }
                        )
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp, start = 16.dp, end = 16.dp)
                                .fillMaxWidth()
                                .height(0.8.dp)
                                .background(scheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f))
                        )
                    }
                }
                items(actresses, key = { it.path }) { actress ->
                    val isSelected = selectedActress?.path == actress.path
                    FollowedRailActressItem(
                        actress = actress,
                        selected = isSelected,
                        isDark = isDark,
                        badgeBorderColor = if (isSelected) {
                            scheme.primaryContainer.copy(alpha = if (isDark) 0.5f else 0.75f)
                        } else {
                            scheme.surfaceContainerLow
                        },
                        onClick = {
                            haptics.tick()
                            if (isSelected) {
                                rightScrollToTopNonce += 1
                            } else {
                                onSelectActress(actress)
                            }
                        },
                        onLongClick = {
                            haptics.confirm()
                            onManageActress(actress)
                        },
                        modifier = Modifier.animateItem(
                            fadeInSpec = Motion.FadeThrough,
                            placementSpec = Motion.layoutSpring(),
                            fadeOutSpec = Motion.Overlay
                        )
                    )
                }
            }
            // 右侧光学细分隔线
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(railDividerBrush(isDark, scheme.outlineVariant))
            )
        }

        // 右侧独立内容区（铺满全高并上穿至顶栏/状态栏下方，顶部浮动液态玻璃横条采样右侧视频流）
        val rightPaneHazeState = rememberHazeState()
        val pullState = rememberPullToRefreshState()
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(
                    if (contentAlphaActive) {
                        Modifier.graphicsLayer { alpha = contentAlpha() }
                    } else {
                        Modifier
                    }
                )
        ) {
            when {
                effectiveSelection is FollowedRailSelection.AllUpdates -> {
                    var headerHeightPx by remember { mutableIntStateOf(0) }
                    val stickyClearance = if (headerHeightPx > 0) {
                        with(density) { headerHeightPx.toDp() } + STICKY_HEADER_BOTTOM_GAP
                    } else {
                        ALL_UPDATES_HEADER_DEFAULT_CLEARANCE
                    }
                    val contentTopPadding = topInset + STICKY_HEADER_TOP_GAP + stickyClearance

                    PullToRefreshBox(
                        isRefreshing = isPullRefreshing,
                        state = pullState,
                        onRefresh = {
                            haptics.confirm()
                            onRefreshAll()
                        },
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = pullState,
                                isRefreshing = isPullRefreshing,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = contentTopPadding)
                            )
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = rightPaneHazeState, zIndex = 0f)
                    ) {
                        key("pane-all-updates") {
                            val listState = rememberLazyListState()
                            LaunchedEffect(rightScrollToTopNonce) {
                                if (rightScrollToTopNonce > 0) {
                                    scope.launch { listState.animateScrollToItem(0) }
                                }
                            }
                            if (allUpdatesVideos.isEmpty()) {
                                EmptyState(
                                    icon = AppIcons.StarsOutline,
                                    title = stringResource(R.string.followed_all_updates_empty),
                                    subtitle = "",
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(top = contentTopPadding, bottom = bottomInset)
                                )
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = 10.dp,
                                        end = 10.dp,
                                        top = contentTopPadding,
                                        bottom = bottomInset
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(
                                        items = allUpdatesVideos,
                                        key = { "upd-${it.video.siteId}-${it.video.id}" }
                                    ) { item ->
                                        val attribution = remember(item.actress.name, item.actress.japaneseName) {
                                            resolveFollowedRailName(item.actress)
                                        }
                                        if (cardLayout == FollowedCardLayout.LARGE_CARD) {
                                            FollowedLargeVideoCard(
                                                video = item.video,
                                                attributionActress = item.actress,
                                                attributionName = attribution,
                                                onClick = { onVideoClick(item.video.siteId, item.video.id) },
                                                modifier = Modifier.animateItem(
                                                    fadeInSpec = Motion.FadeThrough,
                                                    placementSpec = Motion.layoutSpring(),
                                                    fadeOutSpec = Motion.Overlay
                                                )
                                            )
                                        } else {
                                            FollowedUpdateListRow(
                                                video = item.video,
                                                actress = item.actress,
                                                actressName = attribution,
                                                onClick = { onVideoClick(item.video.siteId, item.video.id) },
                                                modifier = Modifier.animateItem(
                                                    fadeInSpec = Motion.FadeThrough,
                                                    placementSpec = Motion.layoutSpring(),
                                                    fadeOutSpec = Motion.Overlay
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AllUpdatesStickyHeader(
                        unreadActressCount = unreadActressCount,
                        videoCount = allUpdatesVideos.size,
                        isDark = isDark,
                        hazeState = rightPaneHazeState,
                        onClearAll = {
                            haptics.confirm()
                            onClearAllUpdates()
                        },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = topInset + STICKY_HEADER_TOP_GAP)
                            .onSizeChanged { headerHeightPx = it.height }
                    )
                }

                selectedActress != null -> {
                    val feed = feeds[selectedActress.path]
                    var headerHeightPx by remember { mutableIntStateOf(0) }
                    val stickyClearance = if (headerHeightPx > 0) {
                        with(density) { headerHeightPx.toDp() } + STICKY_HEADER_BOTTOM_GAP
                    } else {
                        ACTRESS_HEADER_DEFAULT_CLEARANCE
                    }
                    val contentTopPadding = topInset + STICKY_HEADER_TOP_GAP + stickyClearance

                    PullToRefreshBox(
                        isRefreshing = isPullRefreshing,
                        state = pullState,
                        onRefresh = {
                            haptics.confirm()
                            onRefreshSingle(selectedActress)
                        },
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = pullState,
                                isRefreshing = isPullRefreshing,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = contentTopPadding)
                            )
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = rightPaneHazeState, zIndex = 0f)
                    ) {
                        key("pane-${selectedActress.path}") {
                            SingleActressVideoList(
                                actress = selectedActress,
                                feed = feed,
                                cardLayout = cardLayout,
                                topPadding = contentTopPadding,
                                bottomInset = bottomInset,
                                scrollToTopNonce = rightScrollToTopNonce,
                                onRetry = {
                                    haptics.tick()
                                    onRetry(selectedActress.path)
                                },
                                onLoadMore = { onLoadMore(selectedActress) },
                                onVideoClick = onVideoClick
                            )
                        }
                    }

                    ActressStickyHeader(
                        actress = selectedActress,
                        feed = feed,
                        isDark = isDark,
                        hazeState = rightPaneHazeState,
                        onClick = {
                            haptics.tick()
                            onOpenActress(selectedActress)
                        },
                        onLongClick = {
                            haptics.confirm()
                            onManageActress(selectedActress)
                        },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = topInset + STICKY_HEADER_TOP_GAP)
                            .onSizeChanged { headerHeightPx = it.height }
                    )
                }
            }
        }
    }
}

@Composable
private fun AllUpdatesRailItem(
    selected: Boolean,
    isDark: Boolean,
    surfaceBase: Color,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            scheme.primaryContainer.copy(alpha = if (isDark) 0.42f else 0.62f)
        } else {
            Color.Transparent
        },
        label = "railAllUpdatesBg"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .clip(RAIL_ITEM_SHAPE)
            .background(containerColor)
            .then(
                if (selected) {
                    Modifier.border(
                        width = 0.75.dp,
                        brush = opticalGlassRimBrush(isDark, scheme.primary, scheme.outlineVariant),
                        shape = RAIL_ITEM_SHAPE
                    )
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(28.dp)
                    .clip(CircleShape)
                    .background(scheme.primary)
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(modifier = Modifier.size(RAIL_AVATAR_SIZE)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(
                            if (selected) scheme.primary.copy(alpha = if (isDark) 0.28f else 0.16f)
                            else scheme.surfaceContainerHigh
                        )
                        .border(
                            width = 0.75.dp,
                            brush = opticalGlassRimBrush(isDark, scheme.primary, scheme.outlineVariant),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Stars,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                // 汇总更新红点
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(surfaceBase)
                        .padding(1.5.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF3B30))
                )
            }
            Spacer(Modifier.height(5.dp))
            AutoShrinkRailLabel(
                text = stringResource(R.string.followed_all_updates),
                selected = selected
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FollowedRailActressItem(
    actress: FollowedActress,
    selected: Boolean,
    isDark: Boolean,
    badgeBorderColor: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val displayName = remember(actress.name, actress.japaneseName) {
        resolveFollowedRailName(actress)
    }
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            scheme.primaryContainer.copy(alpha = if (isDark) 0.42f else 0.62f)
        } else {
            Color.Transparent
        },
        label = "railItemBg"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .clip(RAIL_ITEM_SHAPE)
            .background(containerColor)
            .then(
                if (selected) {
                    Modifier.border(
                        width = 0.75.dp,
                        brush = opticalGlassRimBrush(isDark, scheme.primary, scheme.outlineVariant),
                        shape = RAIL_ITEM_SHAPE
                    )
                } else {
                    Modifier
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 8.dp, horizontal = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(28.dp)
                    .clip(CircleShape)
                    .background(scheme.primary)
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            ActressAvatar(
                url = actress.avatarUrl,
                modifier = Modifier.size(RAIL_AVATAR_SIZE),
                iconSize = 20.dp,
                showUpdateBadge = actress.hasUnreadUpdate,
                badgeSize = 10.dp,
                badgeBorderColor = badgeBorderColor
            )
            Spacer(Modifier.height(5.dp))
            AutoShrinkRailLabel(
                text = displayName,
                selected = selected
            )
        }
    }
}

/**
 * 左侧竖栏日文名：默认 11sp 单行居中；仅当发生宽度溢出时才依次微缩至 10sp / 9.5sp，仍超长则省略。
 */
@Composable
private fun AutoShrinkRailLabel(
    text: String,
    selected: Boolean
) {
    val scheme = MaterialTheme.colorScheme
    var stepIndex by remember(text) { mutableStateOf(0) }
    val fontSize = RAIL_FONT_STEPS[stepIndex]
    Text(
        text = text,
        color = if (selected) scheme.onSurface else scheme.onSurfaceVariant,
        fontSize = fontSize,
        lineHeight = fontSize * 1.2f,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
        onTextLayout = { result ->
            if (result.didOverflowWidth && stepIndex < RAIL_FONT_STEPS.lastIndex) {
                stepIndex += 1
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
    )
}

@Composable
private fun AllUpdatesStickyHeader(
    unreadActressCount: Int,
    videoCount: Int,
    isDark: Boolean,
    hazeState: HazeState?,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val glassMode = LocalLiquidGlassMode.current
    val glassStyle = GlassStyles.tintedGlassStyle(
        containerColor = scheme.primaryContainer,
        accentColor = scheme.primary,
        mode = glassMode,
        surfaceProfile = SurfaceProfile.Squircle,
        ultraDarkAlpha = 0.48f,
        ultraLightAlpha = 0.62f,
        standardDarkAlpha = 0.64f,
        standardLightAlpha = 0.78f
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .appGlassSurface(
                hazeState = hazeState,
                style = glassStyle,
                shape = RAIL_HEADER_SHAPE,
                elevation = GlassSurfacePresets.RailHeader,
                fallbackColor = scheme.primaryContainer.copy(alpha = if (isDark) 0.78f else 0.88f),
            )
            .border(
                width = 0.75.dp,
                brush = opticalGlassRimBrush(isDark, scheme.primary, scheme.outlineVariant),
                shape = RAIL_HEADER_SHAPE
            )
            .padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(scheme.primaryContainer.copy(alpha = if (isDark) 0.90f else 0.70f))
        ) {
            Icon(
                imageVector = AppIcons.Stars,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(7.dp))
        Text(
            text = stringResource(R.string.followed_all_updates_summary, unreadActressCount, videoCount),
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.sp,
                shadow = appOverlayTextShadow()
            ),
            fontWeight = FontWeight.Medium,
            color = scheme.onPrimaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(6.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(scheme.primary.copy(alpha = if (isDark) 0.82f else 0.18f))
                .clickable(role = Role.Button, onClick = onClearAll)
        ) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = stringResource(R.string.followed_all_updates_clear),
                tint = if (isDark) scheme.onPrimary else scheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActressStickyHeader(
    actress: FollowedActress,
    feed: ActressFeedState?,
    isDark: Boolean,
    hazeState: HazeState?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val glassMode = LocalLiquidGlassMode.current
    val containerBase = if (isDark) {
        lerp(scheme.surfaceContainer, scheme.surfaceContainerHigh, 0.55f)
    } else {
        Color.White
    }
    val glassStyle = GlassStyles.tintedGlassStyle(
        containerColor = containerBase,
        accentColor = scheme.surfaceContainerHigh,
        mode = glassMode,
        surfaceProfile = SurfaceProfile.Squircle,
        ultraDarkAlpha = 0.56f,
        ultraLightAlpha = 0.72f,
        standardDarkAlpha = 0.70f,
        standardLightAlpha = 0.84f
    )
    val (primaryName, secondaryName) = remember(actress.name, actress.japaneseName) {
        resolveFeedSectionActressLines(actress)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .appGlassSurface(
                hazeState = hazeState,
                style = glassStyle,
                shape = RAIL_HEADER_SHAPE,
                elevation = GlassSurfacePresets.RailHeader,
                fallbackColor = scheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.86f else 0.92f),
            )
            .border(
                width = 0.75.dp,
                brush = opticalGlassRimBrush(isDark, scheme.primary, scheme.outlineVariant),
                shape = RAIL_HEADER_SHAPE
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        ActressAvatar(
            url = actress.avatarUrl,
            modifier = Modifier.size(30.dp),
            iconSize = 15.dp,
            showUpdateBadge = false
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primaryName,
                style = MaterialTheme.typography.titleSmall.copy(
                    shadow = appOverlayTextShadow()
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = buildString {
                if (secondaryName.isNotBlank()) append(secondaryName)
                val count = feed?.videos?.size ?: 0
                if (count > 0) {
                    if (isNotEmpty()) append(" · ")
                    append(
                        if (feed?.hasMore == true) stringResource(R.string.followed_video_count_more, count)
                        else stringResource(R.string.followed_video_count, count)
                    )
                }
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        shadow = appOverlayTextShadow()
                    ),
                    color = scheme.onSurface.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = stringResource(R.string.followed_open_profile),
            tint = scheme.primary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun SingleActressVideoList(
    actress: FollowedActress,
    feed: ActressFeedState?,
    cardLayout: FollowedCardLayout,
    topPadding: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0) {
            listState.animateScrollToItem(0)
        }
    }

    val videos = feed?.videos.orEmpty()
    // 上拉触底自动加载第 2 页+
    LaunchedEffect(listState, actress.path, feed?.hasMore, feed?.loading, feed?.loadingMore) {
        if (feed == null || !feed.hasMore || feed.loading || feed.loadingMore || feed.loadMoreError) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            total > 0 && lastVisible >= total - 3
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { onLoadMore() }
    }

    when {
        videos.isEmpty() && feed?.error == true -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomInset),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.followed_section_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
            }
        }

        videos.isEmpty() && (feed == null || feed.loading) -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 10.dp,
                    end = 10.dp,
                    top = topPadding,
                    bottom = bottomInset
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(if (cardLayout == FollowedCardLayout.LARGE_CARD) 3 else 6) {
                    if (cardLayout == FollowedCardLayout.LARGE_CARD) {
                        LargeCardSkeleton()
                    } else {
                        CompactRowSkeleton()
                    }
                }
            }
        }

        videos.isEmpty() -> {
            EmptyState(
                icon = AppIcons.VideoLibraryOutline,
                title = stringResource(R.string.followed_actress_empty_videos),
                subtitle = "",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topPadding, bottom = bottomInset)
            )
        }

        else -> {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 10.dp,
                    end = 10.dp,
                    top = topPadding,
                    bottom = bottomInset
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(videos, key = { "${it.siteId}_${it.id}" }) { video ->
                    if (cardLayout == FollowedCardLayout.LARGE_CARD) {
                        FollowedLargeVideoCard(
                            video = video,
                            onClick = { onVideoClick(video.siteId, video.id) }
                        )
                    } else {
                        VideoListRow(
                            video = video,
                            onClick = { onVideoClick(video.siteId, video.id) }
                        )
                    }
                }

                item(key = "load-more-footer") {
                    when {
                        feed?.loadingMore == true -> LoadMoreFooter()
                        feed?.loadMoreError == true -> LoadMoreErrorFooter(onRetry = onLoadMore)
                        feed?.hasMore == false && feed.page1FetchedLive -> NoMoreFooter()
                    }
                }
            }
        }
    }
}

/** 「全部更新」单列横卡：在常规横卡右侧顶部标注来源创作者小头像与日文名 */
@Composable
private fun FollowedUpdateListRow(
    video: Video,
    actress: FollowedActress,
    actressName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    PressableCard(onClick = onClick, modifier = modifier) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                ActressAvatar(
                    url = actress.avatarUrl,
                    modifier = Modifier.size(18.dp),
                    iconSize = 10.dp
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = actressName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
                        .clip(RoundedCornerShape(8.dp))
                ) {
                    VideoCover(video = video, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = video.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    VideoMetaLine(video)
                }
            }
        }
    }
}

/** 单列大图卡片（支持单选创作者与「全部更新」可选来源标注） */
@Composable
private fun FollowedLargeVideoCard(
    video: Video,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    attributionActress: FollowedActress? = null,
    attributionName: String = ""
) {
    PressableCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth()
    ) {
        VideoCover(video = video, modifier = Modifier.fillMaxWidth())
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (attributionActress != null && attributionName.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    ActressAvatar(
                        url = attributionActress.avatarUrl,
                        modifier = Modifier.size(18.dp),
                        iconSize = 10.dp
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = attributionName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            VideoMetaLine(video)
        }
    }
}

@Composable
private fun CompactRowSkeleton() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Compact)
            .background(appCardContainerColor())
            .padding(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(128.dp)
                .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
                .clip(RoundedCornerShape(8.dp))
                .shimmerPlaceholder()
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmerPlaceholder()
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.6f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmerPlaceholder()
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmerPlaceholder()
            )
        }
    }
}

@Composable
private fun LargeCardSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Compact)
            .background(appCardContainerColor())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
                .shimmerPlaceholder()
        )
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmerPlaceholder()
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.42f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .shimmerPlaceholder()
            )
        }
    }
}

@Composable
private fun LoadMoreFooter() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.followed_load_more),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LoadMoreErrorFooter(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.followed_load_more_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.common_retry))
        }
    }
}

@Composable
private fun NoMoreFooter() {
    Text(
        text = stringResource(R.string.followed_no_more),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
    )
}
