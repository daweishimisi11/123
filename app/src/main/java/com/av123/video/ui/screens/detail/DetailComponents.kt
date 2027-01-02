package com.av123.video.ui.screens.detail

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.diagnostics.DiagnosticLogStore
import androidx.compose.material3.Surface
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.components.CopyActionContent
import com.av123.video.ui.components.DiagnosticLogDialog
import com.av123.video.ui.components.RollingNumberText
import com.av123.video.ui.components.copyDiagnosticText
import com.av123.video.ui.components.rememberCopyFeedbackState
import com.av123.video.ui.components.rememberThrottledValue
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.av123.video.data.tpdb.PerformanceAgeCalculator
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.av123.video.R
import com.av123.video.data.model.Episode
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.tpdb.TpdbGender
import com.av123.video.data.tpdb.WesternTpdbAutoEnricher
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.ZoomableCoverDialog
import com.av123.video.ui.components.player.FullscreenSystemUiSync
import com.av123.video.ui.components.player.PlayerUiCallbacks
import com.av123.video.ui.components.player.PlayerUiConfig
import com.av123.video.ui.components.player.VideoPlayer
import com.av123.video.ui.components.rememberTogglePopScale
import com.av123.video.ui.components.shimmerPlaceholder
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.storage.SegmentCoverageBar
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics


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
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    loadingMore: Boolean = false,
    coverAspectRatio: Float = CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO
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
                            onClick = { onVideoClick(item.siteId, item.id) },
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
            // 整行按钮：本地展开或拉取远端下一批相关推荐
            TextButton(
                onClick = {
                    haptics.tick()
                    onLoadMore()
                },
                enabled = !loadingMore,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (loadingMore) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.KeyboardArrowDown,
                        contentDescription = null
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(text = stringResource(R.string.related_load_more))
            }
        }
    } else if (loading) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) {
                        RelatedCardSkeleton(
                            modifier = Modifier.weight(1f),
                            coverAspectRatio = coverAspectRatio
                        )
                    }
                }
            }
        }
    }
}

/** 相关推荐卡片骨架：封面比例块 + 两行文字 */
@Composable
internal fun RelatedCardSkeleton(
    modifier: Modifier = Modifier,
    coverAspectRatio: Float = CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO
) {
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(coverAspectRatio)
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
    avatarUrl: String = "",
    secondarySuffix: String = "",
    onClick: () -> Unit,
    modifier: Modifier = Modifier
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
    var avatarLoadFailed by remember(avatarUrl) { mutableStateOf(false) }
    val showAvatar = !avatarLoadFailed && isUsableAvatarUrl(avatarUrl)
    val displayAnnotated = remember(text, secondarySuffix, contentColor) {
        buildAnnotatedString {
            append(text)
            if (secondarySuffix.isNotBlank()) {
                withStyle(SpanStyle(color = contentColor.copy(alpha = 0.68f))) {
                    append(secondarySuffix)
                }
            }
        }
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(if (showAvatar) Modifier.height(38.dp) else Modifier)
            .clip(CircleShape)
            .background(container)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = {
                    haptics.tick()
                    onClick()
                }
            )
            .padding(
                start = if (showAvatar) 2.dp else 13.dp,
                end = if (showAvatar) 12.dp else 13.dp,
                top = if (showAvatar) 2.dp else 5.dp,
                bottom = if (showAvatar) 2.dp else 5.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        if (showAvatar) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AsyncImage(
                    model = avatarUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { avatarLoadFailed = true },
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                )
                Text(
                    text = displayAnnotated,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = AppTypeScale.Body,
                        fontWeight = FontWeight.Medium
                    ),
                    color = contentColor,
                    maxLines = 1
                )
            }
        } else {
            Text(
                text = displayAnnotated,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = AppTypeScale.Body,
                    fontWeight = FontWeight.Medium
                ),
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

private const val DETAIL_INFO_LABEL_TWO_CHAR_DP = 28.5f
private const val DETAIL_INFO_LABEL_GAP_DP = 16f
private const val DETAIL_INFO_LABEL_LINE_HEIGHT_SP = 20f
private const val DETAIL_INFO_CHIP_LINE_HEIGHT_SP = 16f
private const val DETAIL_INFO_TEXT_CHIP_VERTICAL_PADDING_DP = 10f
private const val DETAIL_INFO_AVATAR_CHIP_HEIGHT_DP = 38f

/**
 * 详情信息行：左侧按双字表头留出固定宽度（含约 16dp 右间距），右侧为纯文本值或可点击胶囊按钮组。
 * chips 为空（代码/日期等纯文本行）显示文本；
 * 有 chips（类型/演员/片商/系列/类别/标签）显示胶囊，点击携带 href 路径跳转对应视频流。
 * 单行纯文本垂直居中对齐；胶囊行表头与首行胶囊（文字/头像）垂直居中对齐。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailInfoRow(
    row: VideoInfoRow,
    onChipClick: (InfoChip) -> Unit,
    /** 非 null 时该行的纯文本值支持长按（目前只有「代码」行传入） */
    onValueLongPress: ((String) -> Unit)? = null,
    /** 创作者行交互状态变化回调：滑动/拖拽期间延后重排防误触 */
    onCreatorRowInteractingChange: ((Boolean) -> Unit)? = null,
    /** 欧美/WESTERN 模式创作者行按性别分组横向换行，而非每人独占一行 */
    groupCreatorsByGender: Boolean = false,
    /** 创作者性别表（path -> TpdbGender），供分组换行使用 */
    creatorGenders: Map<String, TpdbGender> = emptyMap(),
    /** 创作者出生日期表（path -> yyyy-MM-dd），结合 [releaseDateRaw] 实时计算演出时年龄 */
    creatorBirthdays: Map<String, String> = emptyMap(),
    /** 当前影片发行/上传日期原文，用于计算演员演出时年龄 */
    releaseDateRaw: String = "",
    /** 创作者胶囊有日文名时仅展示日文名（缺失则回退原名），用于 LTX 等原名带别名的站点 */
    preferJapaneseCreatorName: Boolean = false
) {
    val isCreatorRow = remember(row.label, row.chips) {
        WesternTpdbAutoEnricher.isCreatorRow(row)
    }
    val isGenderGroupedCreators = isCreatorRow && groupCreatorsByGender && row.chips.isNotEmpty()
    val isStackedCreators = isCreatorRow && !groupCreatorsByGender && row.chips.size in 1..8
    val isWrappedChips = row.chips.isNotEmpty() && !isStackedCreators && !isGenderGroupedCreators
    val alignLabelTop = isStackedCreators || isWrappedChips || isGenderGroupedCreators
    val genderGroups = remember(isGenderGroupedCreators, row.chips, creatorGenders) {
        if (isGenderGroupedCreators) groupCreatorsByGenderLines(row.chips, creatorGenders) else emptyList()
    }
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val labelColumnWidth = (DETAIL_INFO_LABEL_TWO_CHAR_DP * fontScale + DETAIL_INFO_LABEL_GAP_DP).dp
    val firstRowHasAvatar = when {
        isGenderGroupedCreators -> genderGroups.firstOrNull()?.any { isUsableAvatarUrl(it.avatarUrl) } == true
        isStackedCreators -> isUsableAvatarUrl(row.chips.firstOrNull()?.avatarUrl.orEmpty())
        else -> isCreatorRow && row.chips.any { isUsableAvatarUrl(it.avatarUrl) }
    }
    val labelTopPadding = if (firstRowHasAvatar) {
        ((DETAIL_INFO_AVATAR_CHIP_HEIGHT_DP - DETAIL_INFO_LABEL_LINE_HEIGHT_SP * fontScale) / 2f)
            .coerceAtLeast(0f).dp
    } else {
        ((DETAIL_INFO_CHIP_LINE_HEIGHT_SP * fontScale + DETAIL_INFO_TEXT_CHIP_VERTICAL_PADDING_DP -
            DETAIL_INFO_LABEL_LINE_HEIGHT_SP * fontScale) / 2f)
            .coerceAtLeast(0f).dp
    }
    Row(verticalAlignment = if (alignLabelTop) Alignment.Top else Alignment.CenterVertically) {
        Text(
            text = row.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .width(labelColumnWidth)
                .then(
                    if (alignLabelTop) {
                        Modifier.padding(top = labelTopPadding)
                    } else {
                        Modifier.align(Alignment.CenterVertically)
                    }
                )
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
        } else if (isGenderGroupedCreators) {
            LaunchedEffect(onCreatorRowInteractingChange) {
                onCreatorRowInteractingChange?.invoke(false)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .animateContentSize(Motion.layoutSpring()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                genderGroups.forEachIndexed { groupIdx, groupChips ->
                    androidx.compose.runtime.key(groupIdx) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
                        ) {
                            groupChips.forEach { chip ->
                                androidx.compose.runtime.key(chip.path.ifBlank { chip.text }) {
                                    val ageSuffix = remember(isCreatorRow, creatorBirthdays, chip.path, releaseDateRaw) {
                                        if (!isCreatorRow) ""
                                        else PerformanceAgeCalculator.computeAgeLabel(
                                            creatorBirthdays[chip.path].orEmpty(),
                                            releaseDateRaw
                                        ).let { if (it.isNotBlank()) " · $it" else "" }
                                    }
                                    MetaChip(
                                        text = chip.displayText(preferJapaneseOnly = preferJapaneseCreatorName && isCreatorRow),
                                        avatarUrl = chip.avatarUrl,
                                        secondarySuffix = ageSuffix,
                                        onClick = { onChipClick(chip) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (isStackedCreators) {
            LaunchedEffect(onCreatorRowInteractingChange) {
                onCreatorRowInteractingChange?.invoke(false)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .animateContentSize(Motion.layoutSpring()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                row.chips.forEach { chip ->
                    androidx.compose.runtime.key(chip.path.ifBlank { chip.text }) {
                        val ageSuffix = remember(isCreatorRow, creatorBirthdays, chip.path, releaseDateRaw) {
                            if (!isCreatorRow) ""
                            else PerformanceAgeCalculator.computeAgeLabel(
                                creatorBirthdays[chip.path].orEmpty(),
                                releaseDateRaw
                            ).let { if (it.isNotBlank()) " · $it" else "" }
                        }
                        MetaChip(
                            text = chip.displayText(preferJapaneseOnly = preferJapaneseCreatorName && isCreatorRow),
                            avatarUrl = chip.avatarUrl,
                            secondarySuffix = ageSuffix,
                            onClick = { onChipClick(chip) }
                        )
                    }
                }
            }
        } else {
            FlowRow(
                modifier = Modifier
                    .weight(1f)
                    .align(Alignment.CenterVertically),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
            ) {
                row.chips.forEach { chip ->
                    val ageSuffix = remember(isCreatorRow, creatorBirthdays, chip.path, releaseDateRaw) {
                        if (!isCreatorRow) ""
                        else PerformanceAgeCalculator.computeAgeLabel(
                            creatorBirthdays[chip.path].orEmpty(),
                            releaseDateRaw
                        ).let { if (it.isNotBlank()) " · $it" else "" }
                    }
                    MetaChip(
                        text = chip.displayText(preferJapaneseOnly = preferJapaneseCreatorName && isCreatorRow),
                        avatarUrl = chip.avatarUrl,
                        secondarySuffix = ageSuffix,
                        onClick = { onChipClick(chip) }
                    )
                }
            }
        }
    }
}

/**
 * 将欧美创作者列表按性别拆分为独立换行分组（非男性 / 未知 / 男性），
 * 组内保持原有顺序并交由 `FlowRow` 自然横向排布，避免每个演员单独占一行。
 */
internal fun groupCreatorsByGenderLines(
    chips: List<InfoChip>,
    gendersByPath: Map<String, TpdbGender>
): List<List<InfoChip>> {
    if (chips.isEmpty()) return emptyList()
    val nonMale = mutableListOf<InfoChip>()
    val unknown = mutableListOf<InfoChip>()
    val male = mutableListOf<InfoChip>()
    for (chip in chips) {
        when (gendersByPath[chip.path] ?: TpdbGender.UNKNOWN) {
            TpdbGender.NON_MALE -> nonMale += chip
            TpdbGender.UNKNOWN -> unknown += chip
            TpdbGender.MALE -> male += chip
        }
    }
    return buildList {
        if (nonMale.isNotEmpty()) add(nonMale)
        if (unknown.isNotEmpty()) add(unknown)
        if (male.isNotEmpty()) add(male)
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
 * 详情页同片其他版本快捷跳转按钮（如 123有码 / 123无码 / LTX）：
 * 仅在网页或跨站探测存在对应版本链接时渲染，未提供时不占用空间。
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
        modifier = modifier.height(DETAIL_ACTION_BUTTON_HEIGHT),
        shape = AppShapes.Medium,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
    ) {
        Icon(
            imageVector = AppIcons.SwapHoriz,
            contentDescription = stringResource(R.string.detail_switch_version_cd, version.label),
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = version.label,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private val DETAIL_ACTION_BUTTON_HEIGHT = 42.dp
private val DETAIL_ACTION_BUTTON_PADDING = PaddingValues(horizontal = 8.dp, vertical = 0.dp)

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
    ),
    onLongClick: (() -> Unit)? = null
) {
    ExpandableInlineText(
        text = text,
        collapsedMaxLines = 2,
        style = titleStyle,
        onLongClick = onLongClick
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
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ExpandableInlineText(
    text: String,
    collapsedMaxLines: Int,
    style: TextStyle,
    color: Color = Color.Unspecified,
    onLongClick: (() -> Unit)? = null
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
            .animateContentSize(Motion.layoutSpring())
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        enabled = overflowing || true,
                        role = Role.Button,
                        onClickLabel = if (overflowing) {
                            if (expanded) collapseLabel else expandLabel
                        } else null,
                        onClick = {
                            if (overflowing) {
                                haptics.tick()
                                expanded = !expanded
                            }
                        },
                        onLongClick = {
                            haptics.tick()
                            onLongClick()
                        }
                    )
                } else {
                    Modifier.clickable(
                        enabled = overflowing,
                        role = Role.Button,
                        onClickLabel = if (expanded) collapseLabel else expandLabel
                    ) {
                        haptics.tick()
                        expanded = !expanded
                    }
                }
            )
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
    resolveError: DiagnosticLogEntry? = null,
    isFullscreen: Boolean,
    /** 是否保持全屏窗口样式（黑底 / 隐藏系统栏）：与「播放区铺满」同帧切换，退出时等窗口转回竖屏才恢复 */
    fullscreenChrome: Boolean = isFullscreen,
    isRotationTransitioning: Boolean = false,
    selectedEpisodeIndex: Int,
    startPositionMs: Long,
    onPlayClick: () -> Unit,
    onRetry: () -> Unit,
    playerUiConfig: PlayerUiConfig = PlayerUiConfig(),
    playerUiCallbacks: PlayerUiCallbacks = PlayerUiCallbacks(),
    modifier: Modifier = Modifier
) {
    val playerTitle = video.detailHeaderTitle()

    // 方向与系统栏同步挂在这一层：换集会清空 playbackUrl、VideoPlayer 会短暂离开组合，
    // 若同步写在 VideoPlayer 里，onDispose 会把全屏还原成竖屏，解析完再切回来
    FullscreenSystemUiSync(fullscreenChrome)

    if (playbackStarted && playbackUrl.isNotBlank()) {
        // 尺寸（竖屏 16:9 / 全屏 fillMaxSize）由调用方通过 modifier 显式给定，
        // 内部不再叠加，保证全屏切换时 PlayerView 只做同一节点的尺寸变化
        VideoPlayer(
            url = playbackUrl,
            headers = playbackHeaders,
            title = playerTitle,
            isFullscreen = isFullscreen,
            isRotationTransitioning = isRotationTransitioning,
            startPositionMs = startPositionMs,
            episodeIndex = selectedEpisodeIndex,
            videoId = MediaStorageKeys.storageKey(video.siteId, video.id),
            videoTitle = video.title,
            videoCode = video.code,
            videoCoverUrl = video.coverUrl,
            episodes = video.episodes,
            uiConfig = playerUiConfig,
            uiCallbacks = playerUiCallbacks,
            modifier = modifier.background(Color.Black)
        )
    } else {
        // 解析三态：解析中（转圈）/ 解析失败（重试）/ 已就绪（播放三角）
        val isResolving = playbackUrl.isBlank() && !resolveFailed
        val haptics = rememberAppHaptics()
        val context = LocalContext.current
        var showZoomableCover by remember { mutableStateOf(false) }
        var useFallbackCover by remember(video.coverUrl, video.fallbackCoverUrl) { mutableStateOf(false) }
        val activeCoverUrl = when {
            useFallbackCover && video.fallbackCoverUrl.isNotBlank() -> video.fallbackCoverUrl
            video.coverUrl.isNotBlank() -> video.coverUrl
            else -> video.fallbackCoverUrl
        }
        val isStd123 = CoverCacheManager.isStandard123Cover(video) && !useFallbackCover
        val codeOrId = video.code.ifBlank { video.id }
        val cardUrl = remember(activeCoverUrl) { CoverUrlPolicy.toCardResolutionUrl(activeCoverUrl) }
        val highResUrl = remember(activeCoverUrl) { CoverUrlPolicy.toHighResolutionUrl(activeCoverUrl) }
        val needsUpgrade = activeCoverUrl.isNotBlank() && highResUrl != cardUrl
        var highResReady by remember(highResUrl) { mutableStateOf(!needsUpgrade) }
        var cardLoaded by remember(cardUrl) { mutableStateOf(false) }

        Box(
            modifier = modifier
                .background(Color.Black)
                // 解析中点击记录待播意图；失败态点击任意处重试，就绪态点击播放；长按非全屏封面查看大图
                .combinedClickable(
                    onClick = {
                        // 起播与解析失败重试都属于有后果的操作
                        haptics.confirm()
                        if (resolveFailed) onRetry() else onPlayClick()
                    },
                    onLongClick = if (!isFullscreen && activeCoverUrl.isNotBlank()) {
                        {
                            haptics.confirm()
                            showZoomableCover = true
                        }
                    } else {
                        null
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            // 全屏换集只铺黑底，不铺封面——整屏封面会和上一集画面割裂
            // 非全屏时直接以 Fit 居中显示原封面：先渲染本地已缓存的卡片分辨率图作无缝占位，s800 就绪后无缝替换
            if (!isFullscreen && activeCoverUrl.isNotBlank()) {
                if (needsUpgrade && !highResReady) {
                    val cardModel = remember(cardUrl, codeOrId, isStd123, video.isManualCover, useFallbackCover) {
                        CoverCacheManager.buildCardImageRequest(
                            context = context,
                            rawCoverUrl = cardUrl,
                            fallbackCoverUrl = if (useFallbackCover) "" else video.fallbackCoverUrl,
                            codeOrId = codeOrId,
                            isStandard123 = isStd123,
                            localCacheOnly = true,
                            isManualCover = video.isManualCover
                        )
                    }
                    AsyncImage(
                        model = cardModel,
                        contentDescription = video.title,
                        contentScale = ContentScale.Fit,
                        onSuccess = { cardLoaded = true },
                        modifier = Modifier.matchParentSize()
                    )
                }
                val highResModel = remember(activeCoverUrl, highResUrl, cardUrl, codeOrId, isStd123, video.isManualCover, useFallbackCover) {
                    CoverCacheManager.buildHighResImageRequest(
                        context = context,
                        rawCoverUrl = activeCoverUrl,
                        fallbackCoverUrl = if (useFallbackCover) "" else video.fallbackCoverUrl,
                        codeOrId = codeOrId,
                        isStandard123 = isStd123,
                        placeholderCardUrl = if (needsUpgrade) cardUrl else "",
                        crossfadeMs = 0,
                        isManualCover = video.isManualCover
                    )
                }
                AsyncImage(
                    model = highResModel,
                    contentDescription = video.title,
                    contentScale = ContentScale.Fit,
                    onSuccess = { highResReady = true },
                    onError = {
                        if (!cardLoaded &&
                            !useFallbackCover &&
                            video.fallbackCoverUrl.isNotBlank() &&
                            video.fallbackCoverUrl != activeCoverUrl
                        ) {
                            useFallbackCover = true
                        }
                    },
                    modifier = Modifier.matchParentSize()
                )
            }
            if (showZoomableCover && activeCoverUrl.isNotBlank()) {
                ZoomableCoverDialog(
                    coverUrl = activeCoverUrl,
                    fallbackCoverUrl = video.fallbackCoverUrl,
                    codeOrId = codeOrId,
                    isStandard123 = isStd123,
                    isManualCover = video.isManualCover,
                    caption = playerTitle,
                    onDismiss = { showZoomableCover = false }
                )
            }
            // 中央状态图标：独立居中，位置不随下方提示出现/消失而移动，
            // 避免“正在解析”提示消失时按钮突然下坠的跳动。
            // 保持封面原图亮度，不叠加暗色遮罩、黑圈底或阴影圈
            Box(
                modifier = Modifier.size(56.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isResolving -> CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(30.dp)
                    )

                    resolveFailed -> Icon(
                        imageVector = AppIcons.Replay,
                        contentDescription = stringResource(R.string.detail_retry),
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )

                    else -> Icon(
                        imageVector = AppIcons.PlayArrow,
                        contentDescription = stringResource(R.string.detail_play),
                        tint = Color.White,
                        modifier = Modifier
                            .size(36.dp)
                            // 三角形视觉重心偏左，右移 1.dp 做光学居中
                            .offset(x = 1.dp)
                    )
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
                    // 失败：底部留紧凑原因说明，右上角提供「复制日志 / 查看详情」小胶囊（不压中央圆钮）
                    resolveFailed -> {
                        val resolveLogEntry = resolveError ?: DiagnosticLogStore.latestFor(videoId = video.id)
                        Text(
                            text = resolveLogEntry?.summary?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.detail_resolve_failed),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.92f),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(horizontal = 16.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.45f))
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (resolveFailed) {
                val context = LocalContext.current
                val fallbackReason = stringResource(R.string.detail_resolve_failed)
                val resolveLogEntry = resolveError ?: DiagnosticLogStore.latestFor(videoId = video.id)
                val logText = remember(resolveLogEntry, video.siteId, video.id, selectedEpisodeIndex, fallbackReason) {
                    resolveLogEntry?.formatForCopy() ?: buildString {
                        appendLine("===== 播放地址解析失败日志 =====")
                        appendLine("站点/视频: ${video.siteId} / ${video.id} (第 ${selectedEpisodeIndex + 1} 集)")
                        appendLine("嵌入地址: ${video.embedUrl}")
                        appendLine("详情地址: ${video.sourcePageUrl}")
                        append("原因: $fallbackReason")
                    }
                }
                var showLogDialog by remember { mutableStateOf(false) }
                val copiedLogState = rememberCopyFeedbackState(resetKey = logText)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.58f),
                        contentColor = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                haptics.tick()
                                copyDiagnosticText(context, logText)
                                copiedLogState.markCopied()
                            }
                    ) {
                        CopyActionContent(
                            copied = copiedLogState.copied,
                            label = stringResource(R.string.common_copy_log),
                            copiedLabel = stringResource(R.string.common_log_copied),
                            iconSize = 14.dp,
                            iconSpacing = 4.dp,
                            textStyle = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.common_view_details),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.58f))
                            .clickable {
                                haptics.tick()
                                showLogDialog = true
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                if (showLogDialog) {
                    DiagnosticLogDialog(
                        logText = logText,
                        onDismiss = { showLogDialog = false }
                    )
                }
            }
        }
    }
}

/** 详情页当前选集离线缓存状态机的归一化状态 */
internal enum class DetailOfflineUiState {
    NOT_STARTED,
    DOWNLOADING,
    PAUSED,
    FAILED,
    PARTIAL_OFFLINE,
    COMPLETED_FULL
}

internal fun resolveDetailOfflineUiState(
    coverage: EpisodeCoverageInfo,
    isPinned: Boolean,
    offlineTask: OfflineDownloadTask?
): DetailOfflineUiState = when {
    offlineTask?.status == OfflineDownloadStatus.DOWNLOADING -> DetailOfflineUiState.DOWNLOADING
    offlineTask?.status == OfflineDownloadStatus.PAUSED -> DetailOfflineUiState.PAUSED
    offlineTask?.status == OfflineDownloadStatus.FAILED -> DetailOfflineUiState.FAILED
    coverage.isFullyOffline || (coverage.isFullyCached && isPinned) ->
        DetailOfflineUiState.COMPLETED_FULL
    offlineTask?.status == OfflineDownloadStatus.COMPLETED &&
        offlineTask.isByteProgress -> DetailOfflineUiState.COMPLETED_FULL
    offlineTask?.status == OfflineDownloadStatus.COMPLETED &&
        offlineTask.mode == OfflineDownloadMode.FULL_EPISODE &&
        coverage.totalSegments == 0 -> DetailOfflineUiState.COMPLETED_FULL
    (isPinned && coverage.cachedSegments > 0) ||
        offlineTask?.status == OfflineDownloadStatus.COMPLETED -> DetailOfflineUiState.PARTIAL_OFFLINE
    else -> DetailOfflineUiState.NOT_STARTED
}

/**
 * 详情页操作按钮区：
 * - 第一行等宽等高（42.dp）固定放置「收藏」「锁定」「离线」三键；
 * - 第二行仅在存在可切换版本时出现，放置等高（42.dp）版本切换按钮（不显示“切换版本”标题）；
 * - 若当前集已有可计算的分片覆盖信息，则紧贴下方显示与存储页一致的覆盖率进度条。
 */
@Composable
internal fun DetailCacheActionRow(
    isFavorite: Boolean = false,
    onToggleFavorite: () -> Unit = {},
    isPinned: Boolean,
    coverage: EpisodeCoverageInfo,
    offlineTask: OfflineDownloadTask?,
    onTogglePin: () -> Unit,
    onOpenOfflineSheet: () -> Unit,
    alternateVersions: List<VideoVersionLink> = emptyList(),
    onSwitchVersion: (VideoVersionLink) -> Unit = {},
    supportsOfflineDownload: Boolean = true,
    onOfflineNotSupported: () -> Unit = {},
    supportsPinCache: Boolean = true
) {
    val uiState = remember(coverage, isPinned, offlineTask) {
        resolveDetailOfflineUiState(coverage, isPinned, offlineTask)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DetailFavoriteActionButton(
                isFavorite = isFavorite,
                onToggleFavorite = onToggleFavorite,
                modifier = Modifier.weight(1f)
            )
            if (supportsPinCache) {
                DetailPinCacheActionButton(
                    uiState = uiState,
                    isPinned = isPinned,
                    onTogglePin = onTogglePin,
                    supportsOfflineDownload = supportsOfflineDownload,
                    onOfflineNotSupported = onOfflineNotSupported,
                    modifier = Modifier.weight(1f)
                )
            }
            DetailOfflineActionButton(
                uiState = uiState,
                coverage = coverage,
                offlineTask = offlineTask,
                onOpenOfflineSheet = onOpenOfflineSheet,
                supportsOfflineDownload = supportsOfflineDownload,
                onOfflineNotSupported = onOfflineNotSupported,
                modifier = Modifier.weight(1f)
            )
        }

        if (alternateVersions.isNotEmpty()) {
            if (alternateVersions.size <= 3) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    alternateVersions.forEach { targetVersion ->
                        DetailVersionSwitchButton(
                            version = targetVersion,
                            onClick = { onSwitchVersion(targetVersion) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    alternateVersions.forEach { targetVersion ->
                        DetailVersionSwitchButton(
                            version = targetVersion,
                            onClick = { onSwitchVersion(targetVersion) }
                        )
                    }
                }
            }
        }

        if (coverage.totalSegments > 0 && coverage.slots.isNotEmpty() && (coverage.cachedSegments > 0 || isPinned)) {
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

@Composable
private fun DetailFavoriteActionButton(
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    val favoriteContainer by animateColorAsState(
        targetValue = if (isFavorite) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.primary
        },
        animationSpec = Motion.MorphColorSpring,
        label = "favoriteButtonContainer"
    )
    val favoriteContent by animateColorAsState(
        targetValue = if (isFavorite) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onPrimary
        },
        animationSpec = Motion.MorphColorSpring,
        label = "favoriteButtonContent"
    )
    val favoriteHeartScale = rememberTogglePopScale(active = isFavorite)
    Button(
        onClick = {
            haptics.tick()
            onToggleFavorite()
        },
        modifier = modifier.height(DETAIL_ACTION_BUTTON_HEIGHT),
        shape = AppShapes.Medium,
        contentPadding = DETAIL_ACTION_BUTTON_PADDING,
        colors = ButtonDefaults.buttonColors(
            containerColor = favoriteContainer,
            contentColor = favoriteContent
        )
    ) {
        Icon(
            imageVector = if (isFavorite) AppIcons.Favorite else AppIcons.FavoriteBorder,
            contentDescription = null,
            modifier = Modifier
                .size(17.dp)
                .graphicsLayer {
                    scaleX = favoriteHeartScale
                    scaleY = favoriteHeartScale
                }
        )
        Spacer(Modifier.width(5.dp))
        AnimatedContent(
            targetState = isFavorite,
            transitionSpec = {
                fadeIn(animationSpec = Motion.FadeThrough) togetherWith
                    fadeOut(animationSpec = Motion.Overlay)
            },
            contentAlignment = Alignment.Center,
            label = "favoriteLabel"
        ) { favorited ->
            Text(
                text = stringResource(
                    if (favorited) R.string.detail_favorited
                    else R.string.detail_favorite
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DetailPinCacheActionButton(
    uiState: DetailOfflineUiState,
    isPinned: Boolean,
    onTogglePin: () -> Unit,
    supportsOfflineDownload: Boolean = true,
    onOfflineNotSupported: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    val buttonModifier = modifier.height(DETAIL_ACTION_BUTTON_HEIGHT)
    when {
        !supportsOfflineDownload -> {
            OutlinedButton(
                onClick = {
                    haptics.tick()
                    onOfflineNotSupported()
                },
                modifier = buttonModifier,
                shape = AppShapes.Medium,
                contentPadding = DETAIL_ACTION_BUTTON_PADDING,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                )
            ) {
                DetailActionButtonLabel(
                    icon = AppIcons.LockOpen,
                    text = stringResource(R.string.detail_pin_cache)
                )
            }
        }
        uiState == DetailOfflineUiState.COMPLETED_FULL -> {
            OutlinedButton(
                onClick = {},
                enabled = false,
                modifier = buttonModifier,
                shape = AppShapes.Medium,
                contentPadding = DETAIL_ACTION_BUTTON_PADDING,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = 0.65f
                    )
                )
            ) {
                DetailActionButtonLabel(
                    icon = AppIcons.Lock,
                    text = stringResource(R.string.detail_pin_cache_offline_locked)
                )
            }
        }
        isPinned -> {
            FilledTonalButton(
                onClick = {
                    haptics.tick()
                    onTogglePin()
                },
                modifier = buttonModifier,
                shape = AppShapes.Medium,
                contentPadding = DETAIL_ACTION_BUTTON_PADDING
            ) {
                DetailActionButtonLabel(
                    icon = AppIcons.Lock,
                    text = stringResource(R.string.detail_pin_cache_active)
                )
            }
        }
        else -> {
            OutlinedButton(
                onClick = {
                    haptics.tick()
                    onTogglePin()
                },
                modifier = buttonModifier,
                shape = AppShapes.Medium,
                contentPadding = DETAIL_ACTION_BUTTON_PADDING
            ) {
                DetailActionButtonLabel(
                    icon = AppIcons.LockOpen,
                    text = stringResource(R.string.detail_pin_cache)
                )
            }
        }
    }
}

@Composable
private fun DetailOfflineActionButton(
    uiState: DetailOfflineUiState,
    coverage: EpisodeCoverageInfo,
    offlineTask: OfflineDownloadTask?,
    onOpenOfflineSheet: () -> Unit,
    supportsOfflineDownload: Boolean = true,
    onOfflineNotSupported: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    val pct = (offlineTask?.progress?.times(100f)?.toInt() ?: 0).coerceIn(0, 100)
    val buttonModifier = modifier.height(DETAIL_ACTION_BUTTON_HEIGHT)
    if (!supportsOfflineDownload) {
        OutlinedButton(
            onClick = {
                haptics.tick()
                onOfflineNotSupported()
            },
            modifier = buttonModifier,
            shape = AppShapes.Medium,
            contentPadding = DETAIL_ACTION_BUTTON_PADDING,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            )
        ) {
            DetailActionButtonLabel(
                icon = AppIcons.FileDownload,
                text = stringResource(R.string.detail_offline_cache)
            )
        }
        return
    }
    val onClick = {
        haptics.tick()
        onOpenOfflineSheet()
    }

    if (uiState == DetailOfflineUiState.NOT_STARTED) {
        OutlinedButton(
            onClick = onClick,
            modifier = buttonModifier,
            shape = AppShapes.Medium,
            contentPadding = DETAIL_ACTION_BUTTON_PADDING
        ) {
            DetailActionButtonLabel(
                icon = AppIcons.FileDownload,
                text = stringResource(R.string.detail_offline_cache)
            )
        }
        return
    }

    val (icon, text, colors) = when (uiState) {
        DetailOfflineUiState.DOWNLOADING -> Triple(
            AppIcons.FileDownload,
            stringResource(R.string.detail_offline_caching, pct),
            ButtonDefaults.filledTonalButtonColors()
        )
        DetailOfflineUiState.PAUSED -> Triple(
            AppIcons.Pause,
            stringResource(R.string.detail_offline_paused, pct),
            ButtonDefaults.filledTonalButtonColors()
        )
        DetailOfflineUiState.FAILED -> Triple(
            AppIcons.Error,
            stringResource(R.string.detail_offline_failed_btn),
            ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        )
        DetailOfflineUiState.COMPLETED_FULL -> Triple(
            AppIcons.CloudDone,
            stringResource(R.string.detail_offline_completed_btn),
            ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        )
        DetailOfflineUiState.PARTIAL_OFFLINE -> Triple(
            AppIcons.CloudDone,
            stringResource(R.string.detail_offline_partial_btn, coverage.coveragePercent),
            ButtonDefaults.filledTonalButtonColors()
        )
        DetailOfflineUiState.NOT_STARTED -> error("Handled above")
    }
    val useRollingPct = uiState == DetailOfflineUiState.DOWNLOADING ||
        uiState == DetailOfflineUiState.PAUSED
    val throttledPct = rememberThrottledValue(
        value = pct,
        minIntervalMs = 120L,
        immediateWhen = { it == 0 || it == 100 }
    )
    FilledTonalButton(
        onClick = onClick,
        colors = colors,
        modifier = buttonModifier,
        shape = AppShapes.Medium,
        contentPadding = DETAIL_ACTION_BUTTON_PADDING
    ) {
        if (useRollingPct) {
            val templateRes = if (uiState == DetailOfflineUiState.DOWNLOADING) {
                R.string.detail_offline_caching
            } else {
                R.string.detail_offline_paused
            }
            val template = stringResource(templateRes, -1)
            val prefix = template.substringBefore("-1%")
            val suffix = template.substringAfter("-1%", "")
            DetailActionButtonRollingLabel(
                icon = icon,
                prefix = prefix,
                rollingValue = "$throttledPct%",
                suffix = suffix
            )
        } else {
            DetailActionButtonLabel(icon = icon, text = text)
        }
    }
}

@Composable
private fun DetailActionButtonRollingLabel(
    icon: ImageVector,
    prefix: String,
    rollingValue: String,
    suffix: String
) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(17.dp)
    )
    Spacer(Modifier.width(5.dp))
    if (prefix.isNotEmpty()) {
        Text(
            text = prefix,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
    RollingNumberText(
        text = rollingValue,
        maxLines = 1,
        softWrap = false
    )
    if (suffix.isNotEmpty()) {
        Text(
            text = suffix,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DetailActionButtonLabel(
    icon: ImageVector,
    text: String
) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(17.dp)
    )
    Spacer(Modifier.width(5.dp))
    Text(
        text = text,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
    )
}
