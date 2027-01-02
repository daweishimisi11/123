package com.av123.video.ui.screens.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.R
import com.av123.video.ui.components.navigationBarBottomInset
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.tpdb.TpdbGender
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.CopyActionButton
import com.av123.video.ui.components.CopyButtonVariant
import com.av123.video.ui.components.player.PlayerUiCallbacks
import com.av123.video.ui.components.player.PlayerUiConfig
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion

/** 展开屏（平板/折叠屏）播放区 bounds 插值时长（与 Motion.FadeThrough 一致） */
private const val ROTATION_BOUNDS_MS = Motion.FADE_THROUGH_MS
private val RotationBoundsSpec = tween<Dp>(ROTATION_BOUNDS_MS, easing = FastOutSlowInEasing)

@Composable
internal fun DetailContent(
    video: Video,
    playbackUrl: String,
    playbackHeaders: Map<String, String>,
    playbackStarted: Boolean,
    playPending: Boolean,
    resolveFailed: Boolean,
    resolveError: DiagnosticLogEntry? = null,
    isFullscreen: Boolean,
    fillPlayerInContainer: Boolean = isFullscreen,
    /** 正文是否在场：PiP 进入时立刻退场，但播放区尺寸保持不变 */
    showBody: Boolean = !fillPlayerInContainer,
    fullscreenChrome: Boolean = isFullscreen,
    isRotationTransitioning: Boolean = false,
    animatePlayerBounds: Boolean = true,
    animatePaneTransitions: Boolean = false,
    isFavorite: Boolean,
    selectedEpisodeIndex: Int,
    startPositionMs: Long,
    onSelectEpisode: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
    onRetry: () -> Unit,
    onChipClick: (InfoChip) -> Unit,
    onCopyValue: (String) -> Unit,
    onTitleLongClick: () -> Unit = {},
    relatedVideos: List<Video>,
    relatedLoading: Boolean,
    relatedLoadingMore: Boolean = false,
    canLoadMoreRelated: Boolean,
    onLoadMoreRelated: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onSwitchVersion: (VideoVersionLink) -> Unit,
    modifier: Modifier = Modifier,
    playerUiConfig: PlayerUiConfig = PlayerUiConfig(),
    playerUiCallbacks: PlayerUiCallbacks = PlayerUiCallbacks(),
    episodeCoverage: EpisodeCoverageInfo = EpisodeCoverageInfo(),
    offlineTask: OfflineDownloadTask? = null,
    onTogglePinCache: () -> Unit = {},
    onOpenOfflineSheet: () -> Unit = {},
    supportsOfflineDownload: Boolean = true,
    onOfflineNotSupported: () -> Unit = {},
    onCreatorRowInteractingChange: ((Boolean) -> Unit)? = null,
    groupCreatorsByGender: Boolean = false,
    creatorGenders: Map<String, TpdbGender> = emptyMap(),
    creatorBirthdays: Map<String, String> = emptyMap(),
    showEpisodeSelector: Boolean = true,
    supportsPinCache: Boolean = true
) {
    // 列表状态提升在全屏分支之外：进入全屏 LazyColumn 退出组合后，
    // 回到竖屏仍保持原滚动位置
    val listState = rememberLazyListState()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val targetBounds = resolvePlayerBounds(maxWidth, maxHeight, fillPlayerInContainer)
        // 红线：四条边用同一时长、同一 easing 同时插值，绝不分别 animate width / height，
        // 否则中间态比例失真。PlayerView 的 resize_mode=fit 保证内容比例不变，只有黑边收放。
        // 紧凑屏的方向切换发生在窗口旋转那一帧，直接使用目标值：连 animateDpAsState(snap)
        // 都不挂——snap 仍要经 SideEffect→Channel→协程 调度，会多拖一帧才落位。
        val bounds = if (animatePlayerBounds) {
            val left by animateDpAsState(targetBounds.left, RotationBoundsSpec, label = "playerLeft")
            val top by animateDpAsState(targetBounds.top, RotationBoundsSpec, label = "playerTop")
            val right by animateDpAsState(targetBounds.right, RotationBoundsSpec, label = "playerRight")
            val bottom by animateDpAsState(targetBounds.bottom, RotationBoundsSpec, label = "playerBottom")
            PlayerBounds(left, top, right, bottom)
        } else {
            targetBounds
        }

        // 播放区永远是第一个子节点：全屏切换只改尺寸、不换组合树，
        // 保证 AndroidView(PlayerView) 调用位置稳定，避免重建黑帧。
        PlayerArea(
            video = video,
            playbackUrl = playbackUrl,
            playbackHeaders = playbackHeaders,
            playbackStarted = playbackStarted,
            playPending = playPending,
            resolveFailed = resolveFailed,
            resolveError = resolveError,
            isFullscreen = isFullscreen,
            fullscreenChrome = fullscreenChrome,
            isRotationTransitioning = isRotationTransitioning,
            selectedEpisodeIndex = selectedEpisodeIndex,
            startPositionMs = startPositionMs,
            onPlayClick = onPlay,
            onRetry = onRetry,
            playerUiConfig = playerUiConfig,
            playerUiCallbacks = playerUiCallbacks,
            modifier = Modifier
                .offset(bounds.left, bounds.top)
                .size(
                    width = bounds.width.coerceAtLeast(0.dp),
                    height = bounds.height.coerceAtLeast(0.dp)
                )
        )

        val renderDetailBody: @Composable () -> Unit = {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState
            ) {
                item {
                    DetailBody(
                        video = video,
                        isFavorite = isFavorite,
                        selectedEpisodeIndex = selectedEpisodeIndex,
                        onSelectEpisode = onSelectEpisode,
                        onToggleFavorite = onToggleFavorite,
                        onChipClick = onChipClick,
                        onCopyValue = onCopyValue,
                        onTitleLongClick = onTitleLongClick,
                        relatedVideos = relatedVideos,
                        relatedLoading = relatedLoading,
                        relatedLoadingMore = relatedLoadingMore,
                        canLoadMoreRelated = canLoadMoreRelated,
                        onLoadMoreRelated = onLoadMoreRelated,
                        onVideoClick = onVideoClick,
                        onSwitchVersion = onSwitchVersion,
                        isCachePinned = playerUiConfig.isCachePinned,
                        episodeCoverage = episodeCoverage,
                        offlineTask = offlineTask,
                        onTogglePinCache = onTogglePinCache,
                        onOpenOfflineSheet = onOpenOfflineSheet,
                        supportsOfflineDownload = supportsOfflineDownload,
                        onOfflineNotSupported = onOfflineNotSupported,
                        onCreatorRowInteractingChange = onCreatorRowInteractingChange,
                        groupCreatorsByGender = groupCreatorsByGender,
                        creatorGenders = creatorGenders,
                        creatorBirthdays = creatorBirthdays,
                        showEpisodeSelector = showEpisodeSelector,
                        supportsPinCache = supportsPinCache
                    )
                }
            }
        }

        val bodyModifier = Modifier
            .offset(y = bounds.bottom)
            .fillMaxWidth()
            .height((maxHeight - bounds.bottom).coerceAtLeast(0.dp))

        if (animatePaneTransitions) {
            // 展开屏没有方向切换：正文随 Scaffold 的收放动画让位
            AnimatedVisibility(
                visible = showBody,
                enter = fadeIn(Motion.Overlay) + expandVertically(Motion.fadeThrough<IntSize>()),
                exit = fadeOut(Motion.Overlay) + shrinkVertically(Motion.overlay<IntSize>()),
                modifier = bodyModifier
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    renderDetailBody()
                }
            }
        } else if (showBody) {
            // 紧凑屏：正文不挂退场动画，窗口转到横屏的那一帧直接退出组合。
            // 若保留退场动画，整个 LazyColumn 会在旋转期间继续组合并逐帧动画，
            // 拖慢新方向首帧；系统的旋转动画要等应用画出新方向首帧才开始，表现为点完按钮顿一下。
            Box(modifier = bodyModifier) {
                renderDetailBody()
            }
        }
    }
}

/**
 * 播放区下方的详情正文（标题/元信息/收藏/简介/信息行/剧集），
 * 作为 LazyColumn 的单个 item 随页面滚动。
 */
@Composable
internal fun DetailBody(
    video: Video,
    isFavorite: Boolean,
    selectedEpisodeIndex: Int,
    onSelectEpisode: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onChipClick: (InfoChip) -> Unit,
    onCopyValue: (String) -> Unit,
    onTitleLongClick: () -> Unit = {},
    relatedVideos: List<Video>,
    relatedLoading: Boolean,
    relatedLoadingMore: Boolean = false,
    canLoadMoreRelated: Boolean,
    onLoadMoreRelated: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onSwitchVersion: (VideoVersionLink) -> Unit = {},
    isCachePinned: Boolean = false,
    episodeCoverage: EpisodeCoverageInfo = EpisodeCoverageInfo(
        totalSegments = 0,
        cachedSegments = 0,
        totalDurationMs = 0L,
        slots = emptyList(),
        isPinned = false,
        segmentDurationsMs = emptyList()
    ),
    offlineTask: OfflineDownloadTask? = null,
    onTogglePinCache: () -> Unit = {},
    onOpenOfflineSheet: () -> Unit = {},
    supportsOfflineDownload: Boolean = true,
    onOfflineNotSupported: () -> Unit = {},
    onCreatorRowInteractingChange: ((Boolean) -> Unit)? = null,
    groupCreatorsByGender: Boolean = false,
    creatorGenders: Map<String, TpdbGender> = emptyMap(),
    creatorBirthdays: Map<String, String> = emptyMap(),
    showEpisodeSelector: Boolean = true,
    supportsPinCache: Boolean = true
) {
    val detailTextMetrics = rememberDetailTextMetrics()
    Column(
        Modifier.padding(
            start = 16.dp,
            end = 16.dp,
            top = 16.dp,
            bottom = 16.dp + navigationBarBottomInset()
        )
    ) {
        ExpandableTitle(
            text = video.title,
            titleStyle = MaterialTheme.typography.titleMedium.copy(
                fontSize = detailTextMetrics.videoTitleFontSp.sp,
                lineHeight = detailTextMetrics.videoTitleLineHeightSp.sp,
                fontWeight = FontWeight.SemiBold
            ),
            onLongClick = onTitleLongClick
        )
        Spacer(Modifier.height(10.dp))

        // 元信息：时长 / 小眼睛观看数 / 时钟发布时间（三站统一图标语言，去除冗余「次观看」文字）。
        // 编号与分类在下方「详情」表里已有对应行，顶栏也显示编号，这里不再重复
        val durationMeta = video.durationText.trim()
        val viewsMeta = video.viewsCompactDisplay
        val timeMeta = video.publishedAgo.ifBlank {
            if (video.year > 0) video.year.toString() else ""
        }
        if (durationMeta.isNotBlank() || viewsMeta.isNotBlank() || timeMeta.isNotBlank()) {
            val metaColor = MaterialTheme.colorScheme.onSurfaceVariant
            val metaStyle = MaterialTheme.typography.bodySmall
            Row(verticalAlignment = Alignment.CenterVertically) {
                var needSeparator = false
                if (durationMeta.isNotBlank()) {
                    Text(text = durationMeta, style = metaStyle, color = metaColor)
                    needSeparator = true
                }
                if (viewsMeta.isNotBlank()) {
                    if (needSeparator) {
                        Spacer(Modifier.width(6.dp))
                        Text(text = "·", style = metaStyle, color = metaColor)
                        Spacer(Modifier.width(6.dp))
                    }
                    Icon(
                        imageVector = AppIcons.VisibilityOutline,
                        contentDescription = null,
                        tint = metaColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(text = viewsMeta, style = metaStyle, color = metaColor)
                    needSeparator = true
                }
                if (timeMeta.isNotBlank()) {
                    if (needSeparator) {
                        Spacer(Modifier.width(6.dp))
                        Text(text = "·", style = metaStyle, color = metaColor)
                        Spacer(Modifier.width(6.dp))
                    }
                    Icon(
                        imageVector = AppIcons.ScheduleOutline,
                        contentDescription = null,
                        tint = metaColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(text = timeMeta, style = metaStyle, color = metaColor)
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        DetailCacheActionRow(
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            isPinned = isCachePinned,
            coverage = episodeCoverage,
            offlineTask = offlineTask,
            onTogglePin = onTogglePinCache,
            onOpenOfflineSheet = onOpenOfflineSheet,
            alternateVersions = video.alternateVersions,
            onSwitchVersion = onSwitchVersion,
            supportsOfflineDownload = supportsOfflineDownload,
            onOfflineNotSupported = onOfflineNotSupported,
            supportsPinCache = supportsPinCache
        )

        Spacer(Modifier.height(20.dp))

        // 选集紧贴收藏按钮下方：横向滑动的圆角按钮组，
        // 选中集主题色填充；放在按钮区便于播放前快速选源（MP4 清晰度切换站点不展示此栏）
        if (showEpisodeSelector && video.episodes.size > 1) {
            EpisodeSelector(
                episodes = video.episodes,
                selectedIndex = selectedEpisodeIndex,
                onSelect = onSelectEpisode
            )
            Spacer(Modifier.height(20.dp))
        }

        if (video.synopsis.isNotBlank()) {
            Text(
                text = stringResource(R.string.detail_synopsis),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(6.dp))
            ExpandableSynopsis(text = video.synopsis)
            Spacer(Modifier.height(20.dp))
        }

        if (video.infoRows.isNotEmpty()) {
            Text(
                text = stringResource(R.string.detail_info),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(10.dp))
            // 详情信息逐行排列：代码/日期等为纯文本，
            // 类型/演员/片商/系列/类别/标签为可点击胶囊，点击进入对应视频流；
            // 缺失的行网页中不存在，自然不渲染
            val releaseDateRaw = remember(video.infoRows) {
                com.av123.video.data.tpdb.PerformanceAgeCalculator.extractVideoDateRaw(video)
            }
            Column(
                modifier = Modifier.padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                video.infoRows.forEach { row ->
                    DetailInfoRow(
                        row = row,
                        onChipClick = onChipClick,
                        // 只有「代码」这一行支持长按复制
                        onValueLongPress = if (isCodeInfoRowLabel(row.label)) onCopyValue else null,
                        onCreatorRowInteractingChange = onCreatorRowInteractingChange,
                        groupCreatorsByGender = groupCreatorsByGender,
                        creatorGenders = creatorGenders,
                        creatorBirthdays = creatorBirthdays,
                        releaseDateRaw = releaseDateRaw,
                        preferJapaneseCreatorName = video.siteId == LTXJAV_SITE_ID
                    )
                }
            }
        }

        // 相关推荐：非懒加载 2 列网格（整体作为 LazyColumn 的单个 item，
        // 禁止 LazyVerticalGrid 嵌套造成同方向滚动冲突）；
        // 提取中显示骨架，空结果整区不渲染
        if (relatedVideos.isNotEmpty() || relatedLoading) {
            Spacer(Modifier.height(24.dp))
            RelatedSection(
                videos = relatedVideos,
                loading = relatedLoading,
                loadingMore = relatedLoadingMore,
                canLoadMore = canLoadMoreRelated,
                onLoadMore = onLoadMoreRelated,
                onVideoClick = onVideoClick,
                coverAspectRatio = com.av123.video.data.playback.CoverUrlPolicy.aspectRatioForSite(video.siteId)
            )
        }
    }
}

@Composable
internal fun DetailCopyTitleDialog(
    video: Video,
    loadingLocale: String?,
    failedLocales: Set<String>,
    supportsMultilingualTitle: Boolean = true,
    onRequestLocaleTitle: (String) -> Unit,
    onCopyAll: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedLocale by remember(video.id, video.siteId) {
        mutableStateOf(
            when {
                video.englishTitle.isNotBlank() -> "en"
                video.japaneseTitle.isNotBlank() -> "ja"
                else -> "en"
            }
        )
    }
    LaunchedEffect(supportsMultilingualTitle, selectedLocale, video.englishTitle, video.japaneseTitle) {
        if (!supportsMultilingualTitle) return@LaunchedEffect
        val missing = when (selectedLocale) {
            "en" -> video.englishTitle.isBlank()
            "ja" -> video.japaneseTitle.isBlank()
            else -> false
        }
        if (missing && selectedLocale !in failedLocales) {
            onRequestLocaleTitle(selectedLocale)
        }
    }

    val activeTitle = if (supportsMultilingualTitle) {
        when (selectedLocale) {
            "en" -> video.englishTitle.trim()
            "ja" -> video.japaneseTitle.trim()
            else -> video.title.trim()
        }
    } else {
        video.title.trim()
    }
    val isLoading = supportsMultilingualTitle && loadingLocale == selectedLocale
    val fallbackTitle = video.title.trim()

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_copy_title_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (supportsMultilingualTitle) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedLocale == "en",
                            onClick = { selectedLocale = "en" },
                            label = { Text(stringResource(R.string.detail_copy_title_tab_english)) }
                        )
                        FilterChip(
                            selected = selectedLocale == "ja",
                            onClick = { selectedLocale = "ja" },
                            label = { Text(stringResource(R.string.detail_copy_title_tab_japanese)) }
                        )
                    }
                }

                when {
                    isLoading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.detail_copy_title_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    activeTitle.isNotBlank() -> {
                        Text(
                            text = stringResource(R.string.detail_copy_title_select_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = AppShapes.Medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SelectionContainer {
                                Text(
                                    text = activeTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.detail_copy_title_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (fallbackTitle.isNotBlank()) {
                            Surface(
                                shape = AppShapes.Medium,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = fallbackTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .verticalScroll(rememberScrollState())
                                            .padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val copyCandidate = activeTitle.ifBlank { fallbackTitle }
            CopyActionButton(
                label = stringResource(R.string.detail_copy_all),
                copiedLabel = stringResource(R.string.player_url_copied),
                onCopy = { onCopyAll(copyCandidate) },
                variant = CopyButtonVariant.Text,
                enabled = !isLoading && copyCandidate.isNotBlank(),
                resetKey = copyCandidate,
                iconSize = 16.dp,
                iconSpacing = 6.dp
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}
