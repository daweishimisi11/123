package com.av123.video.ui.screens.channels

import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.data.repository.FollowedActress
import com.av123.video.R
import com.av123.video.ui.theme.Motion
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.hasExactActressPrefix
import com.av123.video.data.source.matchesExactActressName
import com.av123.video.data.source.parseActressSearchQuery
import com.av123.video.data.source.toggleExactActressQuery
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.PaginationBar
import com.av123.video.ui.components.rememberTogglePopScale
import com.av123.video.ui.screens.detail.rememberDetailTextMetrics
import com.av123.video.ui.util.ScrollToTopOnChangeEffect
import com.av123.video.ui.util.canonicalFilterKey

/** 关注分组弹层操作目标：弹层状态提升到列表外层宿主，避免 Lazy item 回收后丢失弹层状态 */
internal data class ActressFollowPickerTarget(
    val path: String,
    val name: String,
    val avatarUrl: String,
    val meta: String,
    val siteId: String,
    val japaneseName: String
)

internal fun isGenresIndexPath(path: String): Boolean {
    val seg = path.substringBefore('?').trimEnd('/').substringAfterLast('/').lowercase()
    return seg == "genres" || seg == "categories" || seg == "tags"
}

/**
 * 是否为“女演员 / 创作者”索引页（如 `/cn/actresses`、`/idols`、`/models/`、`/models/title/`、`/models/2/`）。
 * 注意 `/cn/actresses/<name>` 与 `/models/<slug>/` 是某位创作者的视频流页，返回 false。
 */
internal fun isActressesIndexPath(path: String): Boolean {
    val clean = path.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
    val seg = clean.substringAfterLast('/')
    if (seg == "actresses" || seg == "idols") return true
    if (clean == "/models") return true
    if (clean.startsWith("/models/")) {
        val rest = clean.removePrefix("/models/")
        val first = rest.substringBefore('/')
        return rest.all { it.isDigit() } || first == "title" || first == "total-videos"
    }
    return false
}

/**
 * 是否为 Guru `/sites/` 厂牌索引页（含 `/sites/title-az/`、`/sites/title-za/`、`/sites/total-videos/`、`/sites/{n}/`）。
 * 这些条目带有缩略图但不是创作者，应以片商卡片而非带关注按钮的创作者卡片渲染。
 */
internal fun isSitesIndexPath(path: String): Boolean {
    val clean = path.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
    if (clean == "/sites") return true
    if (clean.startsWith("/sites/")) {
        val rest = clean.removePrefix("/sites/")
        val first = rest.substringBefore('/')
        return rest.all { it.isDigit() } ||
            first == "title-az" ||
            first == "title-za" ||
            first == "total-videos"
    }
    return false
}

/**
 * 索引聚合页：
 * - 女演员页：整行演员卡（筛选胶囊与排序按钮统一在顶栏玻璃区）；
 * - 类别页：本地“筛选条目”框 + 自适应多列小卡；
 * - 系列/制作商页：整行单列卡片。
 */
@Composable
internal fun EntriesGrid(
    entries: List<IndexEntry>,
    isLoading: Boolean,
    currentPage: Int,
    totalPages: Int?,
    showLocalFilter: Boolean,
    actressLayout: Boolean,
    exactSearchTarget: String? = null,
    filterSelections: Map<String, String>,
    onPageSelected: (Int) -> Unit,
    onEntryClick: (String, String) -> Unit,
    followedActresses: List<FollowedActress>,
    onRequestFollowPicker: (ActressFollowPickerTarget) -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp
) {
    var query by rememberSaveable { mutableStateOf("") }
    // 与网页 x-show 过滤一致：条目名包含关键词即显示（忽略大小写），同时支持 `=` 前缀精准匹配；
    // 非类别页无本地筛选框，始终展示全部条目
    val filtered = remember(entries, query, showLocalFilter) {
        val q = query.trim()
        if (!showLocalFilter || q.isEmpty()) entries
        else {
            val parsed = parseActressSearchQuery(q)
            when {
                parsed.exactName != null ->
                    entries.filter { matchesExactActressName(it.name, parsed.exactName) }
                parsed.serverQuery.isEmpty() -> entries
                else -> entries.filter { it.name.contains(parsed.serverQuery, ignoreCase = true) }
            }
        }
    }
    // 四种条目形态：片商/站点=整行片商卡（不含关注按钮）；演员=整行演员卡；系列=排行行；类别/标签=自适应多列小卡
    val first = entries.firstOrNull()
    val sitesIndex = first != null && isSitesIndexPath(first.path.substringBeforeLast('/', "")) ||
        (first?.path?.startsWith("/sites/", ignoreCase = true) == true)
    val actresses = !sitesIndex && (actressLayout || first?.avatarUrl?.isNotBlank() == true)
    val ranked = !actresses && !sitesIndex && first?.rank != null
    val makers = sitesIndex || first?.logo?.isNotBlank() == true
    val singleColumn = ranked || actresses || makers
    val gridState = rememberLazyGridState()
    // 翻页或切换筛选条件后回到顶部；从详情页/子页返回时不重置滚动位置
    ScrollToTopOnChangeEffect(
        stateKey = "$currentPage|${canonicalFilterKey(filterSelections)}",
        onScrollToTop = { gridState.scrollToItem(0) }
    )

    LazyVerticalGrid(
        state = gridState,
        columns = if (singleColumn) GridCells.Fixed(1)
        else GridCells.Adaptive(minSize = 108.dp),
        modifier = modifier
            .fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topInset + 8.dp,
            bottom = 24.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(if (singleColumn) 0.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (showLocalFilter) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    placeholder = { Text(stringResource(R.string.channel_filter_hint)) },
                    leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = stringResource(R.string.search_clear)
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    shape = AppShapes.Medium
                )
            }
        }
        if (isLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                )
            }
        }
        // 类别页本地过滤无匹配
        if (showLocalFilter && query.isNotBlank() && filtered.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = stringResource(R.string.channel_filter_no_match),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp)
                )
            }
        }
        // 女演员等索引页服务端筛选 0 结果（非加载中）：保留顶栏筛选并提示无匹配
        if (!showLocalFilter && filtered.isEmpty() && !isLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val emptyText = exactSearchTarget?.let {
                    stringResource(R.string.channel_actress_exact_no_match, it)
                } ?: stringResource(R.string.channel_filter_no_match)
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp)
                )
            }
        }
        items(filtered, key = { it.path }) { entry ->
            when {
                ranked -> EntryRow(entry = entry, onClick = { onEntryClick(entry.name, entry.path) })
                actresses -> {
                    val followPath = entry.path.substringBefore('?')
                    val isFollowed = remember(
                        followedActresses,
                        followPath,
                        entry.japaneseName,
                        entry.name
                    ) {
                        followedActresses.any {
                            it.matches(followPath, entry.japaneseName, entry.name)
                        }
                    }
                    ActressCard(
                        entry = entry,
                        isFollowed = isFollowed,
                        onClick = {
                            onEntryClick(
                                entry.japaneseName.ifBlank { entry.name },
                                entry.path
                            )
                        },
                        onFollowClick = {
                            onRequestFollowPicker(
                                ActressFollowPickerTarget(
                                    path = followPath,
                                    name = entry.name,
                                    avatarUrl = entry.avatarUrl,
                                    meta = entry.meta,
                                    siteId = entry.siteId,
                                    japaneseName = entry.japaneseName
                                )
                            )
                        }
                    )
                }
                makers -> MakerCard(entry = entry, onClick = { onEntryClick(entry.name, entry.path) })
                else -> EntryCard(entry = entry, onClick = { onEntryClick(entry.name, entry.path) })
            }
        }
        if (totalPages != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                PaginationBar(
                    currentPage = currentPage,
                    totalPages = totalPages,
                    enabled = !isLoading,
                    onPageSelected = onPageSelected
                )
            }
        }
    }
}

/**
 * 女演员页顶栏浮出的搜索框（点击搜索图标后替换整个 TopAppBar 标题区）：
 * 展开即自动聚焦弹键盘；占位文案提示支持 `=精准` 匹配；
 * 软键盘搜索/回车提交 q 参数；右侧提供「精准」快捷切换与 X 清空。
 * [committedQuery] 为服务端当前生效关键词，“重置筛选”后同步清空输入框。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActressSearchExpandedField(
    hint: String,
    committedQuery: String,
    onSubmit: (String) -> Unit
) {
    var input by rememberSaveable { mutableStateOf(committedQuery) }
    LaunchedEffect(committedQuery) {
        if (input != committedQuery) input = committedQuery
    }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptics = rememberAppHaptics()
    val exactActive = hasExactActressPrefix(input)
    val baseHint = hint.trim().trimEnd('…', '.').ifBlank {
        stringResource(R.string.channel_filter_hint)
    }
    val placeholderText = stringResource(R.string.actress_search_hint_exact, baseHint)
    val toggleCd = stringResource(R.string.actress_search_exact_toggle_cd)
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    TextField(
        value = input,
        onValueChange = { input = it },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
        textStyle = MaterialTheme.typography.bodyLarge,
        placeholder = {
            // TopAppBar 标题槽默认 titleLarge，会把输入文字放大加粗，这里显式用正文样式
            Text(
                text = placeholderText,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
        trailingIcon = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 4.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (exactActive) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .semantics { contentDescription = toggleCd }
                        .clickable {
                            haptics.tick()
                            val toggled = toggleExactActressQuery(input)
                            val sameCommittedTarget = committedQuery.isNotBlank() &&
                                parseActressSearchQuery(input).serverQuery.equals(
                                    parseActressSearchQuery(committedQuery).serverQuery,
                                    ignoreCase = true
                                )
                            input = toggled
                            if (sameCommittedTarget &&
                                parseActressSearchQuery(toggled).serverQuery.isNotEmpty()
                            ) {
                                onSubmit(toggled)
                                keyboardController?.hide()
                            }
                        }
                ) {
                    Text(
                        text = stringResource(R.string.actress_search_exact_chip),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (exactActive) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (exactActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                if (input.isNotEmpty()) {
                    IconButton(onClick = {
                        input = ""
                        onSubmit("")
                        keyboardController?.hide()
                    }) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = stringResource(R.string.search_clear)
                        )
                    }
                }
            }
        },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            onSubmit(input)
            keyboardController?.hide()
        }),
        colors = TextFieldDefaults.colors(
            // 填入 FloatingGlassHeader 标题槽，去掉默认下划线并使用克制半透底色
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f)
        )
    )
}

@Composable
internal fun EntryCard(entry: IndexEntry, onClick: () -> Unit) {
    Surface(
        shape = AppShapes.Medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2
            )
            if (entry.count.isNotBlank()) {
                Text(
                    text = stringResource(R.string.channel_entry_count, entry.count),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

/**
 * 制作商页整行卡片（对应网页 .mgrid > a.mcard，一行一个）：
 * 左侧 logo 徽标方块（.mcard__logo 文案，primaryContainer 底），
 * 中间制作商名称 + 视频数副文案（.mcard__meta，如“33,419个视频”），右侧跳转箭头。
 */
@Composable
internal fun MakerCard(entry: IndexEntry, onClick: () -> Unit) {
    Surface(
        shape = AppShapes.ExtraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.ExtraLarge)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // logo 徽标：站点缩略图优先用图渲染，否则回退文字 wordmark（超长尾部省略）
            val hasThumbnail = entry.logo.isBlank() && isUsableAvatarUrl(entry.avatarUrl)
            Box(
                modifier = Modifier
                    .size(width = if (hasThumbnail) 84.dp else 56.dp, height = if (hasThumbnail) 48.dp else 56.dp)
                    .clip(AppShapes.Medium)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                if (hasThumbnail) {
                    AsyncImage(
                        model = entry.avatarUrl,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = entry.logo.ifBlank { entry.name },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp)
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = entry.meta.ifBlank {
                    entry.count.takeIf { it.isNotBlank() }
                        ?.let { stringResource(R.string.channel_entry_count, it) }
                        .orEmpty()
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 演员页整行卡片（对应网页 .actress，一行一个）：
 * 左侧圆形头像，中间名字 + 视频/观看图标统计，右侧紧凑关注数胶囊。
 *
 * 右侧胶囊同时是“本地关注/已关注”开关（纯本机，不依赖站点账号）：
 * 点击关注或取关，已关注时显示实心爱心与主题色底；点击胶囊不会触发卡片跳转。
 */
@Composable
internal fun ActressCard(
    entry: IndexEntry,
    isFollowed: Boolean,
    onClick: () -> Unit,
    onFollowClick: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val followLabel = stringResource(
        if (isFollowed) R.string.actress_followed
        else R.string.actress_follow
    )

    // 胶囊底色 / 爱心色随关注态平滑过渡（与演员详情页关注按钮保持一致）
    val capsuleColor by animateColorAsState(
        targetValue = if (isFollowed) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        animationSpec = Motion.MorphColorSpring,
        label = "actressCapsule"
    )
    val heartColor by animateColorAsState(
        targetValue = if (isFollowed) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
        animationSpec = Motion.MorphColorSpring,
        label = "actressCapsuleHeart"
    )
    val heartScale = rememberTogglePopScale(active = isFollowed)
    val (primaryName, secondaryJapaneseName) = remember(entry.name, entry.japaneseName) {
        splitActressBilingualLines(entry.name, entry.japaneseName)
    }

    Surface(
        shape = AppShapes.ExtraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.ExtraLarge)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActressAvatar(
                url = entry.avatarUrl,
                modifier = Modifier.size(84.dp),
                iconSize = 36.dp
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = primaryName,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!secondaryJapaneseName.isNullOrBlank()) {
                            Text(
                                text = secondaryJapaneseName,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = capsuleColor,
                        // 内层点击消费事件，不会冒泡触发整卡跳转
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(
                                onClickLabel = followLabel
                            ) {
                                haptics.tick()
                                onFollowClick()
                            }
                    ) {
                        val hasFollowersText = entry.followersLabel.isNotBlank()
                        Row(
                            modifier = Modifier.padding(
                                horizontal = if (hasFollowersText) 12.dp else 11.dp,
                                vertical = 8.dp
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (isFollowed) {
                                    AppIcons.Favorite
                                } else {
                                    AppIcons.FavoriteBorder
                                },
                                contentDescription = followLabel,
                                tint = heartColor,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer {
                                        scaleX = heartScale
                                        scaleY = heartScale
                                    }
                            )
                            if (hasFollowersText) {
                                Text(
                                    text = entry.followersLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = heartColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                if (entry.videos.isNotBlank() || entry.views.isNotBlank()) {
                    // 下移到关注胶囊下方并独占头像右侧整行宽度，避免与右侧胶囊横向挤占导致数字截断
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ActressStat(AppIcons.VideocamOutline, entry.videos)
                        ActressStat(AppIcons.VisibilityOutline, entry.views)
                    }
                }
            }
        }
    }

}

/** 演员统计项：小图标 + 数值，等宽分布，数值过长省略 */
@Composable
internal fun ActressStat(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    modifier: Modifier = Modifier
) {
    if (value.isBlank()) return
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 系列页排行行：序号 + 名称/副文案 + 右箭头（对应网页 .srow） */
@Composable
internal fun EntryRow(entry: IndexEntry, onClick: () -> Unit) {
    Surface(
        shape = AppShapes.Medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!entry.rank.isNullOrBlank()) {
                Text(
                    text = entry.rank,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    // 宽度随位数自适应（最小 34dp），避免大序号如 25123 被挤成两行
                    modifier = Modifier.widthIn(min = 34.dp)
                )
                // 序号与名称之间的固定间隔，避免“02项目122”贴在一起
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                if (entry.meta.isNotBlank()) {
                    Text(
                        text = entry.meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = AppIcons.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

internal fun extractDeduplicatedPageCodeVideos(videos: List<Video>): List<Pair<String, Video>> {
    val seen = LinkedHashSet<String>()
    return videos.mapNotNull { video ->
        val code = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        if (code.isBlank() || !seen.add(code)) null else code to video
    }.take(6)
}
