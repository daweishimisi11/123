package com.av123.video.ui.screens.channels

import com.av123.video.ui.components.CopyMorphIcon
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.components.rememberCopyFeedbackState
import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.av123.video.ui.screens.followed.FollowGroupPickerSheet
import com.av123.video.ui.screens.followed.FollowedAliasManageSheet
import com.av123.video.ui.screens.followed.FollowedMergeTargetSheet
import com.av123.video.ui.screens.followed.buildFollowedAliasEntries
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.data.crosssite.CrossSiteActressMatch
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.repository.FollowedActress
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.theme.Motion
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.Video
import com.av123.video.data.repository.CategoryPageState
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.normalizeJapaneseKana
import com.av123.video.data.tpdb.astrologyToEmoji
import com.av123.video.data.tpdb.countryCodeToFlagEmoji
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.PaginationBar
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.rememberTogglePopScale
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.VideoListRow
import com.av123.video.ui.screens.detail.ExpandableInlineText
import com.av123.video.ui.screens.detail.rememberDetailTextMetrics
import com.av123.video.ui.util.ScrollToTopOnChangeEffect
import com.av123.video.ui.util.canonicalFilterKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map

/**
 * 女演员个人页头部（对应网页 .ahero）：
 * 圆形头像 + 姓名/属性行（年龄·身高·三围·罩杯），右侧关注数胶囊（对应 .ahero__follow），
 * 下方视频/观看/关注者/出道四项统计。
 *
 * 底部“关注/已关注”为纯本地关注（不依赖站点账号）：关注后可在“我的-我的关注”里
 * 聚合查看新片。[actressPath] 为演员个人页站点路径（关注身份主键），为空时不显示按钮。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActressHero(
    profile: ActressProfile,
    actressPath: String?,
    peerActress: CrossSiteActressMatch? = null,
    onSwitchPeerSite: ((CrossSiteActressMatch) -> Unit)? = null,
    tpdbEnabled: Boolean = false,
    targetPeerSiteLabel: String = "",
    onOpenCustomAvatar: (() -> Unit)? = null,
    onOpenCoverCrop: (() -> Unit)? = null,
    onRestoreDefaultAvatar: (() -> Unit)? = null,
    onOpenManualJapaneseName: (() -> Unit)? = null,
    onOpenInBrowser: (() -> Unit)? = null,
    onCopyName: ((String) -> Unit)? = null,
    onOpenBindPeer: (() -> Unit)? = null,
    onUnbindPeer: (() -> Unit)? = null,
    onOpenTpdbMatch: (() -> Unit)? = null,
    onOpenTpdbImageCrop: (() -> Unit)? = null,
    onClearTpdb: (() -> Unit)? = null,
    pageSiteId: String? = null,
    onOpenActressPath: ((siteId: String, path: String) -> Unit)? = null,
    onPromotePreferredSitePath: (suspend (FollowedActress, String, String) -> Boolean)? = null,
    onRemoveAliasPath: (suspend (FollowedActress, String, String) -> Boolean)? = null,
    onMergeFollowedActress: (suspend (String, String) -> Boolean)? = null,
    onFollowedActressMerged: ((String) -> Unit)? = null,
    onAliasFeedback: ((String, SnackbarTone) -> Unit)? = null
) {
    val container = LocalAppContainer.current
    val followScope = rememberCoroutineScope()
    val followPickerLoadJob = remember { arrayOfNulls<Job>(1) }
    val followPath = actressPath?.substringBefore('?')
    val resolvedSiteId = pageSiteId?.takeIf { it.isNotBlank() }
        ?: profile.siteId.ifBlank { DEFAULT_SITE_ID }
    val siteWorkspace = remember(resolvedSiteId) { container.workspaceForSite(resolvedSiteId) }
    val followedActresses by siteWorkspace.followedActressRepository.actresses
        .collectAsStateWithLifecycle()
    val followedMatch = remember(followedActresses, followPath, profile.japaneseName, profile.name) {
        followPath?.let { path ->
            followedActresses.firstOrNull { it.matches(path, profile.japaneseName, profile.name) }
        }
    }
    val isFollowed = followedMatch != null
    val aliasEntries = remember(followedMatch, resolvedSiteId, followPath) {
        followedMatch?.let { buildFollowedAliasEntries(it, resolvedSiteId, followPath) }.orEmpty()
    }
    val peerSiteLabel = peerActress?.let { container.siteRegistry.shortBadge(it.siteId) }
    var showGroupPicker by remember { mutableStateOf(false) }
    var pickerInitialGroups by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showAliasManageSheet by remember { mutableStateOf(false) }
    var showMergeTargetSheet by remember { mutableStateOf(false) }
    LaunchedEffect(followedMatch) {
        if (followedMatch == null) {
            showAliasManageSheet = false
            showMergeTargetSheet = false
        }
    }
    val onOpenAliasManage: (() -> Unit)? = if (isFollowed && aliasEntries.size >= 2) {
        { showAliasManageSheet = true }
    } else {
        null
    }
    val onOpenMergeTarget: (() -> Unit)? = if (isFollowed && followPath != null) {
        { showMergeTargetSheet = true }
    } else {
        null
    }
    val canEditManualJapaneseName = onOpenManualJapaneseName != null &&
        isDefaultClusterSite(resolvedSiteId) && (
        profile.hasCustomJapaneseName ||
            (!hasJapaneseScript(profile.japaneseName) &&
                !hasJapaneseScript(peerActress?.japaneseName.orEmpty()))
        )

    ActressHeroCard(
        profile = profile,
        isFollowed = isFollowed,
        followEnabled = !followPath.isNullOrBlank(),
        onToggleFollow = {
            val target = followPath ?: return@ActressHeroCard
            followPickerLoadJob[0]?.cancel()
            followPickerLoadJob[0] = followScope.launch {
                pickerInitialGroups = siteWorkspace.followedActressRepository
                    .groupIdsForActress(target, profile.japaneseName, profile.name)
                showGroupPicker = true
            }
        },
        peerSiteLabel = peerSiteLabel,
        onSwitchPeerSite = peerActress?.let { match ->
            { onSwitchPeerSite?.invoke(match) }
        },
        tpdbEnabled = tpdbEnabled,
        isManualPeerBinding = peerActress?.isManualBinding == true,
        targetPeerSiteLabel = targetPeerSiteLabel.ifBlank { peerSiteLabel.orEmpty() },
        canEditManualJapaneseName = canEditManualJapaneseName,
        onOpenCustomAvatar = onOpenCustomAvatar,
        onOpenCoverCrop = onOpenCoverCrop,
        onRestoreDefaultAvatar = onRestoreDefaultAvatar,
        onOpenManualJapaneseName = onOpenManualJapaneseName,
        onOpenInBrowser = onOpenInBrowser,
        onCopyName = onCopyName,
        onOpenBindPeer = onOpenBindPeer,
        onUnbindPeer = onUnbindPeer,
        onOpenTpdbMatch = onOpenTpdbMatch,
        onOpenTpdbImageCrop = onOpenTpdbImageCrop,
        onClearTpdb = onClearTpdb,
        aliasPathsCount = aliasEntries.size,
        onOpenAliasManage = onOpenAliasManage,
        onOpenMergeTarget = onOpenMergeTarget
    )

    if (showGroupPicker && !followPath.isNullOrBlank()) {
        val groups by siteWorkspace.followedActressRepository.groups
            .collectAsStateWithLifecycle(initialValue = emptyList())
        FollowGroupPickerSheet(
            groups = groups,
            initialGroupIds = pickerInitialGroups,
            isFollowed = isFollowed,
            createGroup = { name -> siteWorkspace.followedActressRepository.createGroup(name) },
            onConfirm = { targetGroupIds ->
                followScope.launch {
                    siteWorkspace.followedActressRepository.followWithGroups(
                        actress = FollowedActress(
                            path = followPath,
                            name = profile.name,
                            avatarUrl = profile.avatarUrl,
                            meta = profile.meta,
                            primarySiteId = resolvedSiteId,
                            japaneseName = profile.japaneseName,
                            sitePaths = buildMap {
                                put(resolvedSiteId, followPath)
                                peerActress?.let { put(it.siteId, it.path) }
                            }
                        ),
                        targetGroupIds = targetGroupIds
                    )
                }
            },
            onUnfollow = {
                followScope.launch {
                    siteWorkspace.followedActressRepository.unfollow(followPath, profile.japaneseName, profile.name)
                }
            },
            onDismiss = { showGroupPicker = false }
        )
    }

    if (showAliasManageSheet && followedMatch != null) {
        val current = followedMatch
        FollowedAliasManageSheet(
            actress = current,
            siteId = resolvedSiteId,
            siteLabel = container.siteRegistry.shortBadge(resolvedSiteId),
            currentPath = followPath,
            onOpenPath = { targetPath ->
                showAliasManageSheet = false
                onOpenActressPath?.invoke(resolvedSiteId, targetPath)
            },
            onPromotePreferred = onPromotePreferredSitePath ?: { actress, siteId, preferred ->
                siteWorkspace.followedActressRepository.promotePreferredSitePath(actress.path, siteId, preferred)
            },
            onRemoveAlias = onRemoveAliasPath ?: { actress, siteId, alias ->
                container.followedActressMergeService.removeAliasPath(actress.path, siteId, alias)
            },
            onChanged = { primaryPath -> onFollowedActressMerged?.invoke(primaryPath) },
            onFeedback = { message, tone -> onAliasFeedback?.invoke(message, tone) },
            onDismiss = { showAliasManageSheet = false }
        )
    }

    if (showMergeTargetSheet && followedMatch != null) {
        val current = followedMatch
        FollowedMergeTargetSheet(
            source = current,
            candidates = followedActresses,
            onMerge = onMergeFollowedActress ?: { primaryPath, duplicatePath ->
                container.followedActressMergeService.mergeFollowedActresses(primaryPath, duplicatePath)
            },
            onMerged = { primaryPath -> onFollowedActressMerged?.invoke(primaryPath) },
            onFeedback = { message, tone -> onAliasFeedback?.invoke(message, tone) },
            onDismiss = { showMergeTargetSheet = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun ActressHeroCard(
    profile: ActressProfile,
    isFollowed: Boolean,
    followEnabled: Boolean,
    onToggleFollow: () -> Unit,
    peerSiteLabel: String? = null,
    onSwitchPeerSite: (() -> Unit)? = null,
    tpdbEnabled: Boolean = false,
    isManualPeerBinding: Boolean = false,
    targetPeerSiteLabel: String = "",
    canEditManualJapaneseName: Boolean = false,
    onOpenCustomAvatar: (() -> Unit)? = null,
    onOpenCoverCrop: (() -> Unit)? = null,
    onRestoreDefaultAvatar: (() -> Unit)? = null,
    onOpenManualJapaneseName: (() -> Unit)? = null,
    onOpenInBrowser: (() -> Unit)? = null,
    onCopyName: ((String) -> Unit)? = null,
    onOpenBindPeer: (() -> Unit)? = null,
    onUnbindPeer: (() -> Unit)? = null,
    onOpenTpdbMatch: (() -> Unit)? = null,
    onOpenTpdbImageCrop: (() -> Unit)? = null,
    onClearTpdb: (() -> Unit)? = null,
    aliasPathsCount: Int = 0,
    onOpenAliasManage: (() -> Unit)? = null,
    onOpenMergeTarget: (() -> Unit)? = null
) {
    val haptics = rememberAppHaptics()
    var menuExpanded by remember { mutableStateOf(false) }
    var showAliasesDialog by remember { mutableStateOf(false) }
    val showMoreMenu = onOpenCoverCrop != null ||
        onOpenCustomAvatar != null ||
        (canEditManualJapaneseName && onOpenManualJapaneseName != null) ||
        onOpenInBrowser != null ||
        onOpenBindPeer != null ||
        onOpenMergeTarget != null ||
        (tpdbEnabled && onOpenTpdbMatch != null)
    val (primaryDisplayName, secondaryJapaneseName) = remember(profile.name, profile.japaneseName) {
        splitActressBilingualLines(profile.name, profile.japaneseName)
    }
    val attributeChips = remember(profile) {
        buildActressAttributeChips(profile)
    }
    val colorScheme = MaterialTheme.colorScheme

    // 按钮底色/内容色随关注态平滑过渡，而非瞬切
    val animatedContainerColor by animateColorAsState(
        targetValue = if (isFollowed) {
            colorScheme.primary
        } else {
            colorScheme.secondaryContainer
        },
        animationSpec = Motion.MorphColorSpring,
        label = "followButtonContainer"
    )
    val animatedContentColor by animateColorAsState(
        targetValue = if (isFollowed) {
            colorScheme.onPrimary
        } else {
            colorScheme.onSecondaryContainer
        },
        animationSpec = Motion.MorphColorSpring,
        label = "followButtonContent"
    )

    // 爱心“点赞弹出”缩放（关注瞬间收缩回弹；取关立即复位）
    val heartScale = rememberTogglePopScale(active = isFollowed)
    val detailTextMetrics = rememberDetailTextMetrics()

    Surface(
        shape = AppShapes.ExtraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ActressAvatar(
                    url = profile.avatarUrl,
                    modifier = Modifier
                        .size(84.dp)
                        .testTag("actress_hero_avatar"),
                    iconSize = 36.dp
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val primaryFontSp = (detailTextMetrics.videoTitleFontSp + 1f).coerceIn(16.5f, 17.5f)
                    val primaryLineHeightSp = (detailTextMetrics.videoTitleLineHeightSp + 1f).coerceIn(22f, 24f)
                    ActressCopyableNameLine(
                        text = primaryDisplayName,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = primaryFontSp.sp,
                            lineHeight = primaryLineHeightSp.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        onCopy = onCopyName
                    )
                    if (!secondaryJapaneseName.isNullOrBlank()) {
                        ActressCopyableNameLine(
                            text = secondaryJapaneseName,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                lineHeight = 22.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            onCopy = onCopyName
                        )
                    }
                    if (profile.aliases.isNotEmpty()) {
                        var aliasesOverflow by remember(profile.aliases) { mutableStateOf(false) }
                        Text(
                            text = "aka  ${profile.aliases.joinToString(" · ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { result ->
                                aliasesOverflow = result.hasVisualOverflow
                            },
                            modifier = Modifier
                                .clip(AppShapes.Small)
                                .clickable {
                                    haptics.tick()
                                    showAliasesDialog = true
                                }
                                .padding(vertical = 1.dp)
                        )
                        if (aliasesOverflow) {
                            Text(
                                text = "查看全部 ${profile.aliases.size} 个别名",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(AppShapes.Small)
                                    .clickable {
                                        haptics.tick()
                                        showAliasesDialog = true
                                    }
                            )
                        }
                    }
                }
                if (showMoreMenu) {
                    Box(modifier = Modifier.align(Alignment.Top)) {
                        IconButton(
                            onClick = {
                                haptics.tick()
                                menuExpanded = true
                            }
                        ) {
                            Icon(
                                imageVector = AppIcons.MoreVert,
                                contentDescription = stringResource(R.string.actress_more_actions),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        AppDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            onOpenCoverCrop?.let { openCrop ->
                                DropdownMenuItem(
                                    text = { MenuText(stringResource(R.string.actress_menu_crop_cover_avatar)) },
                                    onClick = {
                                        menuExpanded = false
                                        openCrop()
                                    }
                                )
                            }
                            onOpenCustomAvatar?.let { openAvatar ->
                                DropdownMenuItem(
                                    text = { MenuText(stringResource(R.string.actress_menu_custom_avatar)) },
                                    onClick = {
                                        menuExpanded = false
                                        openAvatar()
                                    }
                                )
                            }
                            if (profile.hasCustomAvatar && onRestoreDefaultAvatar != null) {
                                DropdownMenuItem(
                                    text = { MenuText(stringResource(R.string.actress_menu_restore_avatar)) },
                                    onClick = {
                                        menuExpanded = false
                                        onRestoreDefaultAvatar()
                                    }
                                )
                            }
                            if (canEditManualJapaneseName && onOpenManualJapaneseName != null) {
                                DropdownMenuItem(
                                    text = {
                                        MenuText(
                                            stringResource(
                                                if (profile.hasCustomJapaneseName) R.string.actress_menu_edit_japanese_name
                                                else R.string.actress_menu_manual_japanese_name
                                            )
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenManualJapaneseName()
                                    }
                                )
                            }
                            onOpenInBrowser?.let { openBrowser ->
                                DropdownMenuItem(
                                    text = { MenuText(stringResource(R.string.actress_menu_open_homepage)) },
                                    onClick = {
                                        menuExpanded = false
                                        openBrowser()
                                    }
                                )
                            }
                            if (onOpenBindPeer != null && targetPeerSiteLabel.isNotBlank()) {
                                DropdownMenuItem(
                                    text = {
                                        MenuText(
                                            stringResource(
                                                if (isManualPeerBinding) R.string.actress_menu_rebind_peer
                                                else R.string.actress_menu_bind_peer,
                                                targetPeerSiteLabel
                                            )
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenBindPeer()
                                    }
                                )
                            }
                            if (isManualPeerBinding && onUnbindPeer != null) {
                                DropdownMenuItem(
                                    text = { MenuText(stringResource(R.string.actress_menu_unbind_peer)) },
                                    onClick = {
                                        menuExpanded = false
                                        onUnbindPeer()
                                    }
                                )
                            }
                            if (onOpenMergeTarget != null) {
                                DropdownMenuItem(
                                    text = { MenuText(stringResource(R.string.actress_menu_merge_followed)) },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenMergeTarget()
                                    }
                                )
                            }
                            if (tpdbEnabled && onOpenTpdbMatch != null) {
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        MenuText(
                                            stringResource(
                                                if (profile.hasTpdbEnrichment) R.string.actress_menu_rematch_tpdb
                                                else R.string.actress_menu_fetch_tpdb
                                            )
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenTpdbMatch()
                                    }
                                )
                                onOpenTpdbImageCrop?.let { openTpdbCrop ->
                                    DropdownMenuItem(
                                        text = { MenuText(stringResource(R.string.actress_menu_crop_tpdb_avatar)) },
                                        onClick = {
                                            menuExpanded = false
                                            openTpdbCrop()
                                        }
                                    )
                                }
                                if (profile.hasTpdbEnrichment && onClearTpdb != null) {
                                    DropdownMenuItem(
                                        text = { MenuText(stringResource(R.string.actress_menu_clear_tpdb)) },
                                        onClick = {
                                            menuExpanded = false
                                            onClearTpdb()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // 三站统一结构化属性标签（去重、固定顺序、舍去血型、发色/瞳色带圆点色标、纹身/穿孔全文展示、长按可复制）
            if (attributeChips.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    attributeChips.forEach { chip ->
                        Surface(
                            shape = AppShapes.Small,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .clip(AppShapes.Small)
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = {
                                        if (onCopyName != null && chip.copyValue.isNotBlank()) {
                                            haptics.tick()
                                            onCopyName(chip.copyValue)
                                        }
                                    }
                                )
                        ) {
                            val hasLabeledSwatch = chip.swatchColors.isNotEmpty() && chip.label.isNotBlank()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(if (hasLabeledSwatch) 4.dp else 5.dp),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                if (hasLabeledSwatch) {
                                    Text(
                                        text = chip.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                if (chip.swatchColors.isNotEmpty()) {
                                    val dotModifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                    if (chip.swatchColors.size == 1) {
                                        Box(modifier = dotModifier.background(chip.swatchColors.first()))
                                    } else {
                                        Box(
                                            modifier = dotModifier.background(
                                                Brush.horizontalGradient(chip.swatchColors)
                                            )
                                        )
                                    }
                                }
                                Text(
                                    text = if (hasLabeledSwatch) chip.copyValue else chip.displayText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (chip.unlimitedLines) Int.MAX_VALUE else 2,
                                    overflow = if (chip.unlimitedLines) TextOverflow.Clip else TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 视频 / 观看 / 关注者 / 评分 / 出道（最多 4 项，有结束年份则切为「生涯」并展示 xxxx-xxxx）
            val showFollowersStat = profile.followers.isNotBlank() || profile.siteId == DEFAULT_SITE_ID
            val showCareerOrDebutStat = profile.debut.isNotBlank() ||
                profile.careerEndYear.isNotBlank() ||
                isDefaultClusterSite(profile.siteId)
            val careerValue = formatActressCareerValue(profile.debut, profile.careerEndYear)
            val hasCareerRange = profile.careerEndYear.isNotBlank() && careerValue.contains('-')
            val careerLabel = if (profile.careerEndYear.isNotBlank()) {
                stringResource(R.string.actress_stat_career)
            } else {
                stringResource(R.string.actress_stat_debut)
            }
            val stats = buildList {
                if (profile.videos.isNotBlank() || isDefaultClusterSite(profile.siteId)) {
                    add(profile.videos to stringResource(R.string.actress_stat_videos))
                }
                if (profile.views.isNotBlank() || isDefaultClusterSite(profile.siteId)) {
                    add(profile.views to stringResource(R.string.actress_stat_views))
                }
                if (showFollowersStat) {
                    add(profile.followers to stringResource(R.string.actress_stat_followers))
                }
                val reservedCareerSlot = if (showCareerOrDebutStat) 1 else 0
                if (profile.rating.isNotBlank() && size + reservedCareerSlot < 4) {
                    add("★ ${profile.rating}" to stringResource(R.string.actress_stat_rating))
                }
                if (showCareerOrDebutStat && size < 4) {
                    add(careerValue to careerLabel)
                }
            }
            val statWeights = resolveActressStatWeights(
                count = stats.size,
                hasCareerRange = hasCareerRange && stats.lastOrNull()?.second == careerLabel
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
            ) {
                stats.forEachIndexed { index, (value, label) ->
                    Column(
                        modifier = Modifier.weight(statWeights[index]),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = value,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
            if (showAliasesDialog && profile.aliases.isNotEmpty()) {
                val aliasCopyState = rememberCopyFeedbackState(resetKey = profile.aliases)
                var copiedAlias by remember(profile.aliases) { mutableStateOf<String?>(null) }
                AppAlertDialog(
                    onDismissRequest = { showAliasesDialog = false },
                    title = {
                        Text(
                            text = "别名（${profile.aliases.size}）",
                            style = MaterialTheme.typography.titleMedium
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            profile.aliases.forEach { alias ->
                                val isAliasCopied = aliasCopyState.copied && copiedAlias == alias
                                Surface(
                                    shape = AppShapes.Small,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(AppShapes.Small)
                                        .clickable {
                                            haptics.tick()
                                            onCopyName?.invoke(alias)
                                            copiedAlias = alias
                                            aliasCopyState.markCopied()
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = alias,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        CopyMorphIcon(
                                            copied = isAliasCopied,
                                            size = 16.dp,
                                            tint = if (isAliasCopied) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            contentDescription = "复制",
                                            copiedContentDescription = "已复制"
                                        )
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showAliasesDialog = false }) {
                            Text("关闭")
                        }
                    }
                )
            }
            if (aliasPathsCount >= 2 && onOpenAliasManage != null) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = AppShapes.Small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.Small)
                        .clickable {
                            haptics.tick()
                            onOpenAliasManage()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.DeviceHub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.actress_alias_manage_entry, aliasPathsCount),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (profile.bio.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                ExpandableInlineText(
                    text = profile.bio,
                    collapsedMaxLines = 2,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // 本地关注/已关注：资料写入本机，个人中心“我的关注”聚合新片。
            // 底色/文字/爱心均随关注态做动画：颜色平滑过渡、爱心弹出回弹、文案淡入切换。
            if (followEnabled) {
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(
                    onClick = {
                        haptics.tick()
                        onToggleFollow()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = animatedContainerColor,
                        contentColor = animatedContentColor
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (isFollowed) {
                            AppIcons.Favorite
                        } else {
                            AppIcons.FavoriteBorder
                        },
                        contentDescription = null,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer {
                                scaleX = heartScale
                                scaleY = heartScale
                            }
                    )
                    Spacer(Modifier.width(8.dp))
                    AnimatedContent(
                        targetState = isFollowed,
                        transitionSpec = {
                            fadeIn(animationSpec = Motion.FadeThrough) togetherWith
                                fadeOut(animationSpec = Motion.Overlay)
                        },
                        label = "followLabel"
                    ) { followed ->
                        Text(
                            stringResource(
                                if (followed) R.string.actress_followed
                                else R.string.actress_follow
                            )
                        )
                    }
                }
            }
            if (!peerSiteLabel.isNullOrBlank() && onSwitchPeerSite != null) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        haptics.tick()
                        onSwitchPeerSite()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("在 $peerSiteLabel 查看")
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(shadow = appOverlayTextShadow())
    )
}

@Composable
private fun ActressCopyableNameLine(
    text: String,
    style: TextStyle,
    color: Color,
    onCopy: ((String) -> Unit)?
) {
    val haptics = rememberAppHaptics()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Small)
            .then(
                if (onCopy != null && text.isNotBlank()) {
                    Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = {
                            haptics.tick()
                            onCopy(text)
                        }
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 4.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = style,
            color = color
        )
    }
}

/**
 * 将演员英文名与日文名拆分为「主行 + 次行」用于双行无括号展示；
 * 若两者相同或仅存在单一语种，则次行返回 null。
 */
internal fun splitActressBilingualLines(
    englishOrPrimary: String,
    japaneseName: String
): Pair<String, String?> {
    val primary = englishOrPrimary.trim()
    val ja = normalizeJapaneseKana(japaneseName)
    if (primary.isBlank()) return ja to null
    if (ja.isBlank() ||
        ja.equals(primary, ignoreCase = true) ||
        !hasJapaneseScript(ja) ||
        primary.contains(ja)
    ) {
        return primary to null
    }
    return primary to ja
}

/**
 * 女优详情页顶栏标题统一取日文名：优先页面资料的日文原名，
 * 其次从路由标题（如 `英文名 (日文名)`）括号中提取含日文假名/汉字的部分，
 * 再回退到资料英文名或原始标题，避免从关注页/视频详情页进入时标题形态不一致。
 */
internal fun resolveActressHeaderTitle(
    routeTitle: String,
    profileJapaneseName: String,
    profileName: String
): String {
    val ja = normalizeJapaneseKana(profileJapaneseName).trim()
    if (ja.isNotBlank() && hasJapaneseScript(ja)) return ja
    val inParen = Regex("""[（(]([^）)]+)[）)]""")
        .find(routeTitle)
        ?.groupValues
        ?.get(1)
        ?.trim()
    if (!inParen.isNullOrBlank() && hasJapaneseScript(inParen)) {
        return normalizeJapaneseKana(inParen)
    }
    if (ja.isNotBlank()) return ja
    val name = profileName.trim()
    if (name.isNotBlank() && hasJapaneseScript(name)) return normalizeJapaneseKana(name)
    return routeTitle.trim()
}

/**
 * 格式化演员出道/生涯区间文案：
 * 同时存在出道时间（兼容 `YYYY-MM` / `YYYY-MM-DD`）与结束年份（`YYYY`）时，
 * 提取 4 位起始年份拼成 `xxxx-xxxx`，避免出现 `2019-06-2023`。
 */
internal fun formatActressCareerValue(debut: String, careerEndYear: String): String {
    val cleanDebut = debut.trim()
    val cleanEnd = careerEndYear.trim()
    return when {
        cleanDebut.isNotBlank() && cleanEnd.isNotBlank() -> {
            val startYear = Regex("""^\d{4}""").find(cleanDebut)?.value ?: cleanDebut
            "$startYear-$cleanEnd"
        }
        cleanEnd.isNotBlank() -> cleanEnd
        else -> cleanDebut
    }
}

/**
 * 计算演员统计栏各列宽度权重：
 * - 普通情况（无生涯区间或不足 4 项）：全部等宽 `1f`；
 * - 末项为 `xxxx-xxxx` 生涯区间且为 4 项时：前三项严格等宽 `1f`，末项放宽为 `1.4f` 避免裁切。
 */
internal fun resolveActressStatWeights(count: Int, hasCareerRange: Boolean): List<Float> {
    if (count <= 0) return emptyList()
    if (!hasCareerRange || count < 4) return List(count) { 1f }
    return List(count) { index -> if (index == count - 1) 1.4f else 1f }
}

/** 视频流页：双列卡片网格 + 顶部女演员资料头（仅演员页）+ 分页进度条 + 页脚换页 */
@Composable
internal fun VideosGrid(
    state: CategoryPageState,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onPreview: (Video) -> Unit,
    onPageSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    actressPath: String? = null,
    peerActress: CrossSiteActressMatch? = null,
    onSwitchPeerSite: ((CrossSiteActressMatch) -> Unit)? = null,
    listLayout: Boolean = false,
    filterSelections: Map<String, String> = emptyMap(),
    tpdbEnabled: Boolean = false,
    targetPeerSiteLabel: String = "",
    onOpenCustomAvatar: (() -> Unit)? = null,
    onOpenCoverCrop: (() -> Unit)? = null,
    onRestoreDefaultAvatar: (() -> Unit)? = null,
    onOpenManualJapaneseName: (() -> Unit)? = null,
    onOpenInBrowser: (() -> Unit)? = null,
    onCopyName: ((String) -> Unit)? = null,
    onOpenBindPeer: (() -> Unit)? = null,
    onUnbindPeer: (() -> Unit)? = null,
    onOpenTpdbMatch: (() -> Unit)? = null,
    onOpenTpdbImageCrop: (() -> Unit)? = null,
    onClearTpdb: (() -> Unit)? = null,
    siteId: String? = null,
    onOpenActressPath: ((siteId: String, path: String) -> Unit)? = null,
    onPromotePreferredSitePath: (suspend (FollowedActress, String, String) -> Boolean)? = null,
    onRemoveAliasPath: (suspend (FollowedActress, String, String) -> Boolean)? = null,
    onMergeFollowedActress: (suspend (String, String) -> Boolean)? = null,
    onFollowedActressMerged: ((String) -> Unit)? = null,
    onAliasFeedback: ((String, SnackbarTone) -> Unit)? = null,
    topInset: Dp = 0.dp
) {
    val gridState = rememberLazyGridState()
    // 翻页或切换筛选条件后回到列表顶部；从详情页返回时保持原滚动位置
    ScrollToTopOnChangeEffect(
        stateKey = "${state.page}|${canonicalFilterKey(filterSelections)}",
        onScrollToTop = { gridState.scrollToItem(0) }
    )
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(if (listLayout) 1 else 2),
        modifier = modifier,
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topInset + 8.dp,
            bottom = 24.dp + LocalBottomBarInset.current
        ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(if (listLayout) 8.dp else 10.dp)
    ) {
        // 女演员个人页头部资料（.ahero）：始终置顶，翻页加载时也不消失
        state.actressProfile?.let { profile ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                ActressHero(
                    profile = profile,
                    actressPath = actressPath,
                    peerActress = peerActress,
                    onSwitchPeerSite = onSwitchPeerSite,
                    tpdbEnabled = tpdbEnabled,
                    targetPeerSiteLabel = targetPeerSiteLabel,
                    onOpenCustomAvatar = onOpenCustomAvatar,
                    onOpenCoverCrop = onOpenCoverCrop,
                    onRestoreDefaultAvatar = onRestoreDefaultAvatar,
                    onOpenManualJapaneseName = onOpenManualJapaneseName,
                    onOpenInBrowser = onOpenInBrowser,
                    onCopyName = onCopyName,
                    onOpenBindPeer = onOpenBindPeer,
                    onUnbindPeer = onUnbindPeer,
                    onOpenTpdbMatch = onOpenTpdbMatch,
                    onOpenTpdbImageCrop = onOpenTpdbImageCrop,
                    onClearTpdb = onClearTpdb,
                    pageSiteId = siteId,
                    onOpenActressPath = onOpenActressPath,
                    onPromotePreferredSitePath = onPromotePreferredSitePath,
                    onRemoveAliasPath = onRemoveAliasPath,
                    onMergeFollowedActress = onMergeFollowedActress,
                    onFollowedActressMerged = onFollowedActressMerged,
                    onAliasFeedback = onAliasFeedback
                )
            }
        }
        items(state.videos, key = { "${it.siteId}_${it.id}" }) { video ->
            val onLongClick = { if (video.previewUrl.isNotBlank()) onPreview(video) }
            if (listLayout) {
                VideoListRow(
                    video = video,
                    onClick = { onVideoClick(video.siteId, video.id) },
                    onLongClick = onLongClick
                )
            } else {
                VideoGridCard(
                    video = video,
                    onClick = { onVideoClick(video.siteId, video.id) },
                    onLongClick = onLongClick
                )
            }
        }
        // 仅当网页页脚解析到 .pager 结构时显示换页组件
        state.pagination?.let { pager ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                PaginationBar(
                    currentPage = state.page,
                    totalPages = pager.totalPages,
                    enabled = !state.isLoading,
                    onPageSelected = onPageSelected
                )
            }
        }
    }
}
