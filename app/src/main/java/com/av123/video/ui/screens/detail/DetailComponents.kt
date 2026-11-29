package com.av123.video.ui.screens.detail

import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.rememberAppHaptics

import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.ui.screens.storage.SegmentCoverageBar
import com.av123.video.ui.util.formatDuration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import android.content.res.Configuration
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.av123.video.LocalAppContainer
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.ui.components.player.AbLoopState
import com.av123.video.ui.components.player.FullscreenSystemUiSync
import com.av123.video.ui.components.player.VideoPlayer
import com.av123.video.R
import com.av123.video.ui.theme.Motion
import com.av123.video.data.model.Episode
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.prefs.DEFAULT_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.rememberTogglePopScale
import com.av123.video.ui.components.shimmerPlaceholder
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * 详情页底部“相关推荐”：titleMedium 标题 + 2 列卡片网格。
 * 用 Column + chunked(2) 的普通 Row 实现，行高 10dp、列距 8dp；
 * 加载中给 2×2 封面+文本骨架；数据到达后骨架消失。
 * 完整池超过一页时，网格下方显示“加载更多”，点击就地追加一页（纯本地展开）。
 */
@Composable
internal fun RelatedSection(
    videos: List<Video>,
    loading: Boolean,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
    onVideoClick: (String) -> Unit
) {
    val haptics = rememberAppHaptics()
    Text(
        text = stringResource(R.string.detail_related_title),
        style = MaterialTheme.typography.titleMedium
    )
    Spacer(Modifier.height(12.dp))

    if (videos.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            videos.chunked(2).forEach { rowItems ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { item ->
                        VideoGridCard(
                            video = item,
                            onClick = { onVideoClick(item.id) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    // 奇数个时第二格留空占位，保持两列宽度一致
                    if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (canLoadMore) {
            Spacer(Modifier.height(12.dp))
            // 整行描边按钮：向下箭头 + 文案，展开后剩余条数不足一页时隐藏
            TextButton(
                onClick = {
                    haptics.tick()
                    onLoadMore()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = AppIcons.KeyboardArrowDown,
                    contentDescription = null
                )
                Spacer(Modifier.width(6.dp))
                Text(text = stringResource(R.string.related_load_more))
            }
        }
    } else if (loading) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) {
                        RelatedCardSkeleton(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** 相关推荐卡片骨架：封面比例块 + 两行文字 */
@Composable
internal fun RelatedCardSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .shimmerPlaceholder()
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .height(14.dp)
                .clip(AppShapes.Small)
                .shimmerPlaceholder()
        )
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.5f)
                .height(11.dp)
                .clip(AppShapes.Small)
                .shimmerPlaceholder()
        )
    }
}

/**
 * 选集按钮组：“选集”标题下方一条横向滑动的圆角按钮带。
 * - 选中集主题色实心填充 + onPrimary 文字 SemiBold，未选集 surfaceVariant 底；
 *   颜色用 [animateColorAsState] 平滑过渡
 * - 切集（含进入详情自动恢复上次选集）时自动横向滚动到选中项，避免其停在视口外
 * - 集名为空时兜底“第N集”；LazyRow 嵌在竖屏 LazyColumn 单 item 内（仅横向滚动，
 *   与外层方向正交，无同方向嵌套冲突）
 */
@Composable
internal fun EpisodeSelector(
    episodes: List<Episode>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val haptics = rememberAppHaptics()
    val listState = rememberLazyListState()
    // 选中项变化（手动切集/历史续播恢复）时滚动到可见位置
    LaunchedEffect(selectedIndex, episodes.size) {
        if (selectedIndex in episodes.indices) listState.animateScrollToItem(selectedIndex)
    }
    Column {
        Text(
            text = stringResource(R.string.detail_episodes),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(episodes) { index, episode ->
                val selected = index == selectedIndex
                val accent = MaterialTheme.colorScheme.primary
                val container by animateColorAsState(
                    targetValue = if (selected) accent
                    else MaterialTheme.colorScheme.surfaceVariant,
                    animationSpec = Motion.MorphColorSpring,
                    label = "episodeContainer"
                )
                val contentColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = Motion.MorphColorSpring,
                    label = "episodeContent"
                )
                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .widthIn(min = 54.dp)
                        .clip(AppShapes.Medium)
                        .background(container)
                        .clickable {
                            haptics.tick()
                            onSelect(index)
                        }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = episode.name.ifBlank {
                            stringResource(R.string.detail_episode_n, index + 1)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold
                        else FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 详情标签按钮，对标网页 .chip：全圆角胶囊、表面色底、灰字、13px 中号字；
 * 按下时平滑切换为主题 primary 半透明底 + primary 文字
 *（动态取色跟随壁纸，关闭时为品牌粉）。
 */
@Composable
internal fun MetaChip(
    text: String,
    onClick: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = Motion.PressSpring,
        label = "chipScale"
    )
    val accent = MaterialTheme.colorScheme.primary
    val container by animateColorAsState(
        targetValue = if (pressed) accent.copy(alpha = 0.14f)
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f),
        animationSpec = Motion.MorphColorSpring,
        label = "chipContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = if (pressed) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = Motion.MorphColorSpring,
        label = "chipContent"
    )
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(50))
            .background(container)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = {
                    haptics.tick()
                    onClick()
                }
            )
            .padding(horizontal = 13.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = AppTypeScale.Body,
                fontWeight = FontWeight.Medium
            ),
            color = contentColor,
            maxLines = 1
        )
    }
}

/**
 * 详情信息行：左侧固定宽度字段名，右侧为纯文本值或可点击胶囊按钮组。
 * chips 为空（代码/发布日期等纯文本行）显示文本；
 * 有 chips（类型/演员/制作商/系列/类别/标签）显示胶囊，点击携带 href 路径跳转对应视频流。
 * 字段名与右侧内容整体垂直居中对齐，胶囊换行时标签在区块上下居中。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailInfoRow(
    row: VideoInfoRow,
    onChipClick: (InfoChip) -> Unit,
    /** 非 null 时该行的纯文本值支持长按（目前只有「代码」行传入） */
    onValueLongPress: ((String) -> Unit)? = null
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = row.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .width(72.dp)
                .align(Alignment.CenterVertically)
        )
        if (row.chips.isEmpty()) {
            Text(
                text = row.value,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .align(Alignment.CenterVertically)
                    .then(
                        if (onValueLongPress != null) {
                            Modifier.combinedClickable(
                                onClick = {},
                                onLongClick = { onValueLongPress(row.value) }
                            )
                        } else {
                            Modifier
                        }
                    )
            )
        } else {
            FlowRow(
                modifier = Modifier
                    .weight(1f)
                    .align(Alignment.CenterVertically),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
            ) {
                row.chips.forEach { chip ->
                    MetaChip(text = chip.displayText(), onClick = { onChipClick(chip) })
                }
            }
        }
    }
}

/**
 * 影片标题，交互对齐主流视频客户端（YouTube/NewPipe/B站）的通用做法：
 * - 折叠态最多两行并自然省略；确认溢出后第二行末尾内联主题色“…更多”，
 *   **整个标题区域可点**（带水波纹 + Button 语义），不再是只能点小箭头；
 * - 展开态显示全文，文末内联主题色“收起”，再次点整段折回；
 * - 短标题（两行内放得下）不渲染提示、整段不可点；
 * - 高度变化由 [animateContentSize] 平滑过渡。
 *
 * 截断点不做逐字符二分：先让 Text 用自然省略号渲染全文，onTextLayout 拿到
 * 第二行右端，再按“…更多”的[TextMeasurer]实测像素宽度用 getOffsetForHorizontal
 * 反查切点——对中英日文/全角半角混排都准确，且只测量一次。
 */
internal data class DetailTextMetrics(
    val headerCodeFontSp: Float,
    val headerCodeLineHeightSp: Float,
    val headerMaxLines: Int,
    val topBarHeightDp: Int,
    val videoTitleFontSp: Float,
    val videoTitleLineHeightSp: Float
)

/**
 * 详情页同片其他版本快捷跳转按钮（如 有码 <-> 无码流出）：
 * 仅在网页提供对应版本链接时渲染，未提供时不占用空间。
 */
@Composable
internal fun DetailVersionSwitchButton(
    version: VideoVersionLink,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    FilledTonalButton(
        onClick = {
            haptics.tick()
            onClick()
        },
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
    ) {
        Icon(
            imageVector = AppIcons.SwapHoriz,
            contentDescription = stringResource(R.string.detail_switch_version_cd, version.label),
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = version.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 详情页自适应字号：竖屏紧凑屏上把顶栏番号和片名调小到「略大于简介（14sp）」的区间，
 * 既释放纵向空间，也避免大字重排导致内容显示不全。
 */
internal fun resolveDetailTextMetrics(
    screenWidthDp: Int,
    isPortrait: Boolean
): DetailTextMetrics = when {
    isPortrait && screenWidthDp < 380 -> DetailTextMetrics(
        headerCodeFontSp = 15f,
        headerCodeLineHeightSp = 19f,
        headerMaxLines = 2,
        topBarHeightDp = 48,
        videoTitleFontSp = 15.5f,
        videoTitleLineHeightSp = 21f
    )
    isPortrait && screenWidthDp < 600 -> DetailTextMetrics(
        headerCodeFontSp = 15.5f,
        headerCodeLineHeightSp = 20f,
        headerMaxLines = 2,
        topBarHeightDp = 52,
        videoTitleFontSp = 16f,
        videoTitleLineHeightSp = 22f
    )
    isPortrait -> DetailTextMetrics(
        headerCodeFontSp = 17f,
        headerCodeLineHeightSp = 22f,
        headerMaxLines = 2,
        topBarHeightDp = 56,
        videoTitleFontSp = 17.5f,
        videoTitleLineHeightSp = 24f
    )
    screenWidthDp < 840 -> DetailTextMetrics(
        headerCodeFontSp = 16f,
        headerCodeLineHeightSp = 21f,
        headerMaxLines = 1,
        topBarHeightDp = 56,
        videoTitleFontSp = 17f,
        videoTitleLineHeightSp = 23f
    )
    else -> DetailTextMetrics(
        headerCodeFontSp = 18f,
        headerCodeLineHeightSp = 24f,
        headerMaxLines = 1,
        topBarHeightDp = 64,
        videoTitleFontSp = 18f,
        videoTitleLineHeightSp = 25f
    )
}

@Composable
internal fun rememberDetailTextMetrics(): DetailTextMetrics {
    val configuration = LocalConfiguration.current
    val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    return remember(configuration.screenWidthDp, isPortrait) {
        resolveDetailTextMetrics(configuration.screenWidthDp, isPortrait)
    }
}

@Composable
internal fun ExpandableTitle(
    text: String,
    titleStyle: TextStyle = MaterialTheme.typography.titleMedium.copy(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold
    )
) {
    ExpandableInlineText(
        text = text,
        collapsedMaxLines = 2,
        style = titleStyle
    )
}

/**
 * 影片简介：默认折叠为 3 行，内容超出时行尾内联主题色“…更多”，
 * 直接点击简介文字区域即可展开全文（行尾显示“收起”），再次点击收起。
 */
@Composable
internal fun ExpandableSynopsis(text: String) {
    ExpandableInlineText(
        text = text,
        collapsedMaxLines = 3,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * 可点击文字区域展开/收起的内联文本组件，供标题（2 行）与简介（3 行）复用：
 * 折叠态在最后一行右端实测扣掉“…更多”像素宽度并内联追加，点击整段切换展开与收起。
 */
@Composable
private fun ExpandableInlineText(
    text: String,
    collapsedMaxLines: Int,
    style: TextStyle,
    color: Color = Color.Unspecified
) {
    val haptics = rememberAppHaptics()
    // 详情从缓存补全为完整文本或切换影片时全部重置，避免沿用上一条目的展开状态
    var expanded by remember(text) { mutableStateOf(false) }
    var overflowing by remember(text) { mutableStateOf(false) }
    // 折叠态保留的正文字符数；-1 = 尚未测量，首帧先渲染全文参与溢出检测
    var cutIndex by remember(text) { mutableIntStateOf(-1) }

    val primaryColor = MaterialTheme.colorScheme.primary
    val expandLabel = stringResource(R.string.title_expand)
    val collapseLabel = stringResource(R.string.detail_collapse)
    val toggleStyle = SpanStyle(color = primaryColor, fontWeight = FontWeight.SemiBold)
    val textMeasurer = rememberTextMeasurer()

    val suffix = "…$expandLabel"
    val suffixWidthPx = remember(textMeasurer, style, suffix) {
        textMeasurer.measure(text = AnnotatedString(suffix), style = style).size.width
    }

    val displayText = buildAnnotatedString {
        when {
            expanded -> {
                append(text)
                append(' ')
                withStyle(toggleStyle) { append(collapseLabel) }
            }
            cutIndex >= 0 -> {
                append(text, 0, cutIndex.coerceIn(0, text.length))
                withStyle(toggleStyle) { append(suffix) }
            }
            else -> append(text)
        }
    }

    Text(
        text = displayText,
        style = style,
        color = color,
        maxLines = if (expanded) Int.MAX_VALUE else collapsedMaxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { result ->
            if (expanded || overflowing || result.lineCount <= 0) return@Text
            if (!result.hasVisualOverflow) return@Text
            overflowing = true
            val targetLine = (collapsedMaxLines - 1).coerceIn(0, result.lineCount - 1)
            val targetX = (result.size.width - suffixWidthPx).toFloat()
            val centerY = (result.getLineTop(targetLine) + result.getLineBottom(targetLine)) / 2f
            var cut = result.getOffsetForPosition(Offset(targetX, centerY))
            // getOffsetForPosition 对 CJK 可能向上取整到下一字符，逐字符回退到
            // “切点实际水平位置 + 提示宽度 <= 行宽”为止，既贴满行尾又不溢出
            while (cut > 0 &&
                result.getHorizontalPosition(cut, true) + suffixWidthPx > result.size.width
            ) {
                cut--
            }
            cutIndex = cut.coerceIn(0, text.length)
        },
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable(
                enabled = overflowing,
                role = Role.Button,
                onClickLabel = if (expanded) collapseLabel else expandLabel
            ) {
                haptics.tick()
                expanded = !expanded
            }
    )
}

/**
 * 播放区（item 内容）：
 * - 已开始播放且存在播放地址时，用自定义 Media3/ExoPlayer 播放器接管渲染与控制
 * - 未开始播放时显示占位封面，中央圆形按钮随解析状态切换：
 *   解析中=加载转圈、解析失败=重试图标+重试入口、已就绪=播放三角
 */
@Composable
internal fun PlayerArea(
    video: Video,
    playbackUrl: String,
    playbackHeaders: Map<String, String>,
    playbackStarted: Boolean,
    playPending: Boolean = false,
    resolveFailed: Boolean,
    isFullscreen: Boolean,
    selectedEpisodeIndex: Int,
    onFullscreenChange: (Boolean) -> Unit,
    onPlayClick: () -> Unit,
    onRetry: () -> Unit,
    onPlaybackReady: () -> Unit,
    onPlaybackError: () -> Unit,
    startPositionMs: Long,
    onPlaybackProgress: (Int, Long, Long) -> Unit,
    modifier: Modifier = Modifier,
    onPlayingElapsed: (Long) -> Unit = {},
    pipEnabled: Boolean = true,
    autoPlayNext: Boolean = true,
    onAutoPlayNextChange: (Boolean) -> Unit = {},
    flipToExitEnabled: Boolean = false,
    onFlipToExitChange: (Boolean) -> Unit = {},
    showBufferHealth: Boolean = false,
    onShowBufferHealthChange: (Boolean) -> Unit = {},
    wifiBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_WIFI,
    onWifiBufferSizeChange: (VideoBufferSize) -> Unit = {},
    cellularBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_CELLULAR,
    onCellularBufferSizeChange: (VideoBufferSize) -> Unit = {},
    backBufferSize: VideoBackBufferSize = VideoBackBufferSize.DEFAULT,
    onBackBufferSizeChange: (VideoBackBufferSize) -> Unit = {},
    seekGestureSensitivity: SeekGestureSensitivity = SeekGestureSensitivity.STANDARD,
    showSpeedButton: Boolean = true,
    onShowSpeedButtonChange: (Boolean) -> Unit = {},
    showEpisodeButton: Boolean = true,
    onShowEpisodeButtonChange: (Boolean) -> Unit = {},
    showTrackButton: Boolean = true,
    onShowTrackButtonChange: (Boolean) -> Unit = {},
    speedOptions: List<Float> = DEFAULT_PLAYBACK_SPEEDS,
    onSpeedOptionsChange: (List<Float>) -> Unit = {},
    onEpisodeEnded: () -> Unit = {},
    episodes: List<Episode> = emptyList(),
    onSelectEpisode: (Int) -> Unit = {},
    cachedSlots: List<SegmentCacheState> = emptyList(),
    isCachePinned: Boolean = false,
    onTogglePinCache: () -> Unit = {},
    onAbLoopChanged: (AbLoopState) -> Unit = {}
) {
    val playerTitle = video.detailHeaderTitle()

    // 方向与系统栏同步挂在这一层：换集会清空 playbackUrl、VideoPlayer 会短暂离开组合，
    // 若同步写在 VideoPlayer 里，onDispose 会把全屏还原成竖屏，解析完再切回来
    FullscreenSystemUiSync(isFullscreen)

    if (playbackStarted && playbackUrl.isNotBlank()) {
        // 尺寸（竖屏 16:9 / 全屏 fillMaxSize）由调用方通过 modifier 显式给定，
        // 内部不再叠加，保证全屏切换时 PlayerView 只做同一节点的尺寸变化
        VideoPlayer(
            url = playbackUrl,
            headers = playbackHeaders,
            title = playerTitle,
            isFullscreen = isFullscreen,
            onFullscreenChange = onFullscreenChange,
            onPlaybackReady = onPlaybackReady,
            onPlaybackError = onPlaybackError,
            onReResolve = onRetry,
            startPositionMs = startPositionMs,
            episodeIndex = selectedEpisodeIndex,
            videoId = video.id,
            videoTitle = video.title,
            videoCode = video.code,
            videoCoverUrl = video.coverUrl,
            episodes = episodes,
            onSelectEpisode = onSelectEpisode,
            onPlaybackProgress = onPlaybackProgress,
            onPlayingElapsed = onPlayingElapsed,
            pipEnabled = pipEnabled,
            autoPlayNext = autoPlayNext,
            onAutoPlayNextChange = onAutoPlayNextChange,
            flipToExitEnabled = flipToExitEnabled,
            onFlipToExitChange = onFlipToExitChange,
            showBufferHealth = showBufferHealth,
            onShowBufferHealthChange = onShowBufferHealthChange,
            wifiBufferSize = wifiBufferSize,
            onWifiBufferSizeChange = onWifiBufferSizeChange,
            cellularBufferSize = cellularBufferSize,
            onCellularBufferSizeChange = onCellularBufferSizeChange,
            backBufferSize = backBufferSize,
            onBackBufferSizeChange = onBackBufferSizeChange,
            seekGestureSensitivity = seekGestureSensitivity,
            showSpeedButton = showSpeedButton,
            onShowSpeedButtonChange = onShowSpeedButtonChange,
            showEpisodeButton = showEpisodeButton,
            onShowEpisodeButtonChange = onShowEpisodeButtonChange,
            showTrackButton = showTrackButton,
            onShowTrackButtonChange = onShowTrackButtonChange,
            speedOptions = speedOptions,
            onSpeedOptionsChange = onSpeedOptionsChange,
            cachedSlots = cachedSlots,
            isCachePinned = isCachePinned,
            onTogglePinCache = onTogglePinCache,
            onAbLoopChanged = onAbLoopChanged,
            onEpisodeEnded = onEpisodeEnded,
            modifier = modifier.background(Color.Black)
        )
    } else {
        // 解析三态：解析中（转圈）/ 解析失败（重试）/ 已就绪（播放三角）
        val isResolving = playbackUrl.isBlank() && !resolveFailed
        val haptics = rememberAppHaptics()
        Box(
            modifier = modifier
                // 全屏换集时会短暂回到这一层：铺黑底而不是整屏封面，避免画面闪一下
                .then(
                    if (isFullscreen) Modifier.background(Color.Black)
                    else Modifier.shimmerPlaceholder()
                )
                // 解析中点击记录待播意图；失败态点击任意处重试，就绪态点击播放
                .clickable {
                    // 起播与解析失败重试都属于有后果的操作
                    haptics.confirm()
                    if (resolveFailed) onRetry() else onPlayClick()
                },
            contentAlignment = Alignment.Center
        ) {
            // 与首页列表流一致的封面图；加载中/无封面时显示波纹空白占位。
            // 全屏换集只铺黑底，不铺封面——整屏封面会和上一集画面割裂
            if (!isFullscreen && video.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = video.coverUrl,
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            }
            // 底部暗色渐变遮罩，保证播放按钮与提示文字可读
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.35f to Color.Black.copy(alpha = 0.15f),
                            1f to Color.Black.copy(alpha = 0.55f)
                        )
                    )
            )
            // 中央圆形按钮：独立居中，位置不随下方提示出现/消失而移动，
            // 避免“正在解析”提示消失时按钮突然下坠的跳动
            // 流行播放按钮样式：半透明深色圆底 + 白色描边 + 柔光；
            // 内部图标随解析状态切换为 转圈/重试/播放三角
            Box(contentAlignment = Alignment.Center) {
                // 柔光用径向渐变手绘，不用 shadowElevation：
                // Android 硬件阴影对圆形 Outline 只做凸多边形近似，投影会呈八边形，
                // 按钮半透明、叠在明亮封面上时该八边形阴影隐约可见
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.5f),
                                        Color.Black.copy(alpha = 0f)
                                    )
                                )
                            )
                        }
                )
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.45f),
                    border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.75f)),
                    modifier = Modifier.size(76.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        when {
                            isResolving -> CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(40.dp)
                            )

                            resolveFailed -> Icon(
                                imageVector = AppIcons.Replay,
                                contentDescription = stringResource(R.string.detail_retry),
                                tint = Color.White,
                                modifier = Modifier.size(38.dp)
                            )

                            else -> Icon(
                                imageVector = AppIcons.PlayArrow,
                                contentDescription = stringResource(R.string.detail_play),
                                tint = Color.White,
                                modifier = Modifier
                                    .size(46.dp)
                                    // 三角形视觉重心偏左，右移 2dp 做光学居中
                                    .offset(x = 2.dp)
                            )
                        }
                    }
                }
            }

            // 状态提示：锚定在播放区底部，与居中按钮解耦，
            // 出现/消失只在底部区域变化，不会推动中央按钮
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    // 解析中：半透明胶囊提示，弱化干扰；已点击排队时明确提示将自动播放
                    isResolving -> Text(
                        text = stringResource(
                            if (playPending) R.string.detail_resolving_autoplay
                            else R.string.detail_resolving
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.92f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.35f))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                    // 失败：只留一行原因说明。重试入口就是中央的 Replay 圆钮（整块封面点击也重试），
                    // 不再叠第二个文字按钮——16:9 卡片只有 202dp 高，两层按钮会压到中间的圆钮上
                    resolveFailed -> Text(
                        text = stringResource(R.string.detail_resolve_failed),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.92f),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.35f))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

/**
 * 详情页操作区次行：左「锁定已看 / 已锁定」，右「离线缓存（实时进度）」；
 * 若当前集已有可计算的分片覆盖信息，则紧贴按钮下方显示与存储页一致的覆盖率进度条。
 */
@Composable
internal fun DetailCacheActionRow(
    isPinned: Boolean,
    coverage: EpisodeCoverageInfo,
    offlineTask: OfflineDownloadTask?,
    onTogglePin: () -> Unit,
    onOpenOfflineSheet: () -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPinned) {
                FilledTonalButton(
                    onClick = {
                        haptics.tick()
                        onTogglePin()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = AppIcons.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.detail_pin_cache_active), maxLines = 1)
                }
            } else {
                OutlinedButton(
                    onClick = {
                        haptics.tick()
                        onTogglePin()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = AppIcons.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.detail_pin_cache), maxLines = 1)
                }
            }

            val offlineLabel = when (offlineTask?.status) {
                OfflineDownloadStatus.DOWNLOADING -> stringResource(
                    R.string.detail_offline_caching,
                    (offlineTask.progress * 100f).toInt().coerceIn(0, 100)
                )
                OfflineDownloadStatus.PAUSED -> stringResource(
                    R.string.detail_offline_paused,
                    (offlineTask.progress * 100f).toInt().coerceIn(0, 100)
                )
                else -> stringResource(R.string.detail_offline_cache)
            }
            val offlineActive = offlineTask?.status == OfflineDownloadStatus.DOWNLOADING ||
                offlineTask?.status == OfflineDownloadStatus.PAUSED
            if (offlineActive) {
                FilledTonalButton(
                    onClick = {
                        haptics.tick()
                        onOpenOfflineSheet()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = AppIcons.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(offlineLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                OutlinedButton(
                    onClick = {
                        haptics.tick()
                        onOpenOfflineSheet()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = AppIcons.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(offlineLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        if (coverage.totalSegments > 0 && (coverage.cachedSegments > 0 || isPinned)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SegmentCoverageBar(
                    slots = coverage.slots,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${coverage.coveragePercent}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private enum class DetailOfflineOption {
    FULL_EPISODE,
    PIN_WATCHED,
    TIME_RANGE
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineCacheSheet(
    coverage: EpisodeCoverageInfo,
    isPinned: Boolean,
    hasPlaybackSource: Boolean,
    offlineTask: OfflineDownloadTask?,
    abLoopState: AbLoopState,
    onDismiss: () -> Unit,
    onTogglePinWatched: () -> Unit,
    onStartDownload: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    onPauseTask: () -> Unit,
    onResumeTask: (mode: OfflineDownloadMode, rangeStartMs: Long?, rangeEndMs: Long?) -> Unit,
    onCancelTask: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = rememberAppHaptics()
    var selectedOption by remember { mutableStateOf(DetailOfflineOption.FULL_EPISODE) }

    val durationMs = coverage.totalDurationMs.coerceAtLeast(0L)
    var rangeStartFraction by remember(durationMs) { mutableFloatStateOf(0f) }
    var rangeEndFraction by remember(durationMs) { mutableFloatStateOf(1f) }
    LaunchedEffect(abLoopState, durationMs) {
        if (durationMs > 0L && abLoopState.pointAMs != null && abLoopState.pointBMs != null) {
            val a = abLoopState.pointAMs.coerceIn(0L, durationMs)
            val b = abLoopState.pointBMs.coerceIn(0L, durationMs)
            val low = minOf(a, b)
            val high = maxOf(a, b)
            if (high > low) {
                rangeStartFraction = (low.toFloat() / durationMs).coerceIn(0f, 1f)
                rangeEndFraction = (high.toFloat() / durationMs).coerceIn(0f, 1f)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.detail_offline_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = AppShapes.Medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (coverage.totalSegments > 0) {
                        Text(
                            text = stringResource(
                                R.string.detail_offline_coverage_summary,
                                coverage.coveragePercent,
                                coverage.cachedSegments,
                                coverage.totalSegments
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SegmentCoverageBar(slots = coverage.slots)
                    } else {
                        Text(
                            text = stringResource(R.string.detail_offline_no_manifest),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (offlineTask != null && offlineTask.status != OfflineDownloadStatus.CANCELLED) {
                val statusLabel = when (offlineTask.status) {
                    OfflineDownloadStatus.DOWNLOADING ->
                        stringResource(R.string.detail_offline_status_downloading)
                    OfflineDownloadStatus.PAUSED ->
                        stringResource(R.string.detail_offline_status_paused)
                    OfflineDownloadStatus.COMPLETED ->
                        stringResource(R.string.detail_offline_status_completed)
                    OfflineDownloadStatus.FAILED ->
                        stringResource(R.string.detail_offline_status_failed)
                    OfflineDownloadStatus.CANCELLED -> ""
                }
                val pct = (offlineTask.progress * 100f).toInt().coerceIn(0, 100)
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = AppShapes.Medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.detail_offline_progress_line,
                                    statusLabel,
                                    offlineTask.completedSegments,
                                    offlineTask.totalSegments,
                                    pct
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = formatCacheSize(offlineTask.bytesDownloaded),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LinearProgressIndicator(
                            progress = { offlineTask.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!offlineTask.errorMessage.isNullOrBlank()) {
                            Text(
                                text = offlineTask.errorMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            when (offlineTask.status) {
                                OfflineDownloadStatus.DOWNLOADING -> OutlinedButton(
                                    onClick = {
                                        haptics.tick()
                                        onPauseTask()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.detail_offline_pause))
                                }
                                OfflineDownloadStatus.PAUSED,
                                OfflineDownloadStatus.FAILED -> FilledTonalButton(
                                    onClick = {
                                        haptics.tick()
                                        onResumeTask(
                                            offlineTask.mode,
                                            offlineTask.rangeStartMs,
                                            offlineTask.rangeEndMs
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                    enabled = hasPlaybackSource
                                ) {
                                    Text(stringResource(R.string.detail_offline_resume))
                                }
                                else -> {}
                            }
                            if (offlineTask.status == OfflineDownloadStatus.DOWNLOADING ||
                                offlineTask.status == OfflineDownloadStatus.PAUSED ||
                                offlineTask.status == OfflineDownloadStatus.FAILED
                            ) {
                                TextButton(onClick = {
                                    haptics.tick()
                                    onCancelTask()
                                }) {
                                    Text(stringResource(R.string.detail_offline_cancel))
                                }
                            }
                        }
                    }
                }
            }

            OfflineModeOptionCard(
                title = stringResource(R.string.detail_offline_mode_full),
                description = stringResource(R.string.detail_offline_mode_full_desc),
                selected = selectedOption == DetailOfflineOption.FULL_EPISODE,
                onClick = {
                    haptics.tick()
                    selectedOption = DetailOfflineOption.FULL_EPISODE
                }
            )
            OfflineModeOptionCard(
                title = stringResource(R.string.detail_offline_mode_pin_watched),
                description = stringResource(R.string.detail_offline_mode_pin_watched_desc),
                selected = selectedOption == DetailOfflineOption.PIN_WATCHED,
                onClick = {
                    haptics.tick()
                    selectedOption = DetailOfflineOption.PIN_WATCHED
                }
            )
            OfflineModeOptionCard(
                title = stringResource(R.string.detail_offline_mode_range),
                description = stringResource(R.string.detail_offline_mode_range_desc),
                selected = selectedOption == DetailOfflineOption.TIME_RANGE,
                enabled = durationMs > 0L,
                onClick = {
                    if (durationMs > 0L) {
                        haptics.tick()
                        selectedOption = DetailOfflineOption.TIME_RANGE
                    }
                }
            )

            if (selectedOption == DetailOfflineOption.TIME_RANGE && durationMs > 0L) {
                val startMs = (rangeStartFraction * durationMs).toLong().coerceIn(0L, durationMs)
                val endMs = (rangeEndFraction * durationMs).toLong().coerceIn(startMs, durationMs)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(
                            R.string.detail_offline_range_label,
                            formatDuration(startMs),
                            formatDuration(endMs)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    RangeSlider(
                        value = rangeStartFraction..rangeEndFraction,
                        onValueChange = { range ->
                            rangeStartFraction = range.start.coerceIn(0f, 1f)
                            rangeEndFraction = range.endInclusive.coerceIn(rangeStartFraction, 1f)
                        },
                        valueRange = 0f..1f
                    )
                    if (abLoopState.pointAMs != null && abLoopState.pointBMs != null) {
                        val a = abLoopState.pointAMs.coerceIn(0L, durationMs)
                        val b = abLoopState.pointBMs.coerceIn(0L, durationMs)
                        val low = minOf(a, b)
                        val high = maxOf(a, b)
                        if (high > low) {
                            TextButton(
                                onClick = {
                                    haptics.tick()
                                    rangeStartFraction = (low.toFloat() / durationMs).coerceIn(0f, 1f)
                                    rangeEndFraction = (high.toFloat() / durationMs).coerceIn(0f, 1f)
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    stringResource(
                                        R.string.detail_offline_range_use_ab,
                                        formatDuration(low),
                                        formatDuration(high)
                                    )
                                )
                            }
                        }
                    }
                }
            }

            when (selectedOption) {
                DetailOfflineOption.FULL_EPISODE -> {
                    Button(
                        onClick = {
                            haptics.confirm()
                            onStartDownload(OfflineDownloadMode.FULL_EPISODE, null, null)
                        },
                        enabled = hasPlaybackSource,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.detail_offline_start_download))
                    }
                }
                DetailOfflineOption.PIN_WATCHED -> {
                    Button(
                        onClick = {
                            haptics.confirm()
                            onTogglePinWatched()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(
                                if (isPinned) R.string.detail_offline_unpin_action
                                else R.string.detail_offline_pin_action
                            )
                        )
                    }
                }
                DetailOfflineOption.TIME_RANGE -> {
                    val startMs = (rangeStartFraction * durationMs).toLong().coerceIn(0L, durationMs)
                    val endMs = (rangeEndFraction * durationMs).toLong().coerceIn(startMs, durationMs)
                    Button(
                        onClick = {
                            haptics.confirm()
                            onStartDownload(OfflineDownloadMode.TIME_RANGE, startMs, endMs)
                        },
                        enabled = hasPlaybackSource && durationMs > 0L && endMs > startMs,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.detail_offline_start_download))
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineModeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val container = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
    Surface(
        color = container,
        shape = AppShapes.Medium,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                }
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (enabled) 1f else 0.5f
                )
            )
        }
    }
}
