package com.av123.video.ui.screens.about

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.av123.video.LocalTabActive
import com.av123.video.R
import com.av123.video.data.net.UpdateChecker
import com.av123.video.ui.components.AppDialog
import com.av123.video.ui.components.AppGlassSheet
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.AsyncActionButton
import com.av123.video.ui.components.AsyncActionState
import com.av123.video.ui.components.BrandLogo
import com.av123.video.ui.components.GlassSurfacePresets
import com.av123.video.ui.components.LocalCurrentOverlayZIndex
import com.av123.video.ui.components.LocalOverlayHazeState
import com.av123.video.ui.components.onceTitleEntrance
import com.av123.video.ui.components.rememberAsyncActionState
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.icons.AppIconSize
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.appVersionName
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

private const val REPO_URL = "https://github.com/daweishimisi11/123"
private const val ISSUES_URL = "$REPO_URL/issues"
private const val RELEASES_URL = "$REPO_URL/releases/latest"
private const val ALL_RELEASES_URL = "$REPO_URL/releases"

private fun UriHandler.openUriSafely(uri: String) {
    runCatching { openUri(uri) }
}

/** 检查更新的结果弹窗；[link] 为空表示只有一句结论 */
private data class UpdateDialog(val title: String, val link: String?)

/**
 * 「关于」底部抽屉（和深色模式同一个形态）：
 * 图标 + 版本号 + 检查更新 + 更多链接。不放简介，避免把一块文字塞进抽屉。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val versionName = remember(context) { context.appVersionName() }
    val updateActionState = rememberAsyncActionState()
    var availableUpdateVersion by remember { mutableStateOf<String?>(null) }
    var availableUpdateUrl by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<UpdateDialog?>(null) }
    var showChangelog by remember { mutableStateOf(false) }

    fun checkUpdate() {
        if (!updateActionState.startLoading()) return
        haptics.tick()
        scope.launch {
            val result = UpdateChecker.check()
            result.onSuccess { release ->
                updateActionState.complete(success = true)
                val latest = release.tag.removePrefix("v")
                if (UpdateChecker.isNewer(latest, versionName)) {
                    val releaseUrl = release.pageUrl.ifBlank { RELEASES_URL }
                    availableUpdateVersion = latest
                    availableUpdateUrl = releaseUrl
                    dialog = UpdateDialog(
                        title = resources.getString(R.string.about_new_version, latest),
                        link = releaseUrl
                    )
                } else {
                    availableUpdateVersion = null
                    availableUpdateUrl = null
                    dialog = UpdateDialog(
                        title = resources.getString(R.string.about_up_to_date, "v$versionName"),
                        link = null
                    )
                }
            }.onFailure {
                updateActionState.complete(success = false)
                haptics.confirm()
                // 失败只给一句结论，不摆「去下载 / 稍后」——那不是一次可下载的结果
                dialog = UpdateDialog(
                    title = resources.getString(R.string.about_check_failed),
                    link = null
                )
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        AboutSheetContent(
            versionName = versionName,
            checking = updateActionState.state == AsyncActionState.Loading,
            updateState = updateActionState.state,
            availableUpdateVersion = availableUpdateVersion,
            onOpenUpdate = availableUpdateUrl?.let { url ->
                {
                    haptics.tick()
                    uriHandler.openUriSafely(url)
                }
            },
            onCheckUpdate = { checkUpdate() },
            onOpenChangelog = {
                haptics.tick()
                showChangelog = true
            },
            onOpenProject = {
                haptics.tick()
                uriHandler.openUriSafely(REPO_URL)
            },
            onOpenFeedback = {
                haptics.tick()
                uriHandler.openUriSafely(ISSUES_URL)
            }
        )
    }

    dialog?.let { current ->
        // 自己排的紧凑弹窗：AlertDialog 的标题/按钮下内边距对一句结论来说太空
        AppDialog(onDismissRequest = { dialog = null }) {
            val glassMode = LocalLiquidGlassMode.current
            val overlayHazeState = LocalOverlayHazeState.current
            val overlayZIndex = LocalCurrentOverlayZIndex.current
            val glassStyle = GlassStyles.alertStyle(mode = glassMode)
            AppGlassSheet(
                overlayHazeState = overlayHazeState,
                overlayZIndex = if (overlayZIndex > 0f) overlayZIndex else 1f,
                style = glassStyle,
                shape = AppShapes.ExtraLarge,
                elevation = GlassSurfacePresets.SheetOrDialog,
                fallbackColor = MaterialTheme.colorScheme.surface,
                fallbackTonalElevation = 6.dp,
                glassBorder = BorderStroke(
                    width = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(
                        start = 20.dp,
                        end = 12.dp,
                        top = 18.dp,
                        bottom = 6.dp
                    )
                ) {
                    Text(
                        text = current.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        if (current.link != null) {
                            TextButton(onClick = { dialog = null }) {
                                Text(stringResource(R.string.about_later))
                            }
                        }
                        TextButton(onClick = {
                            dialog = null
                            current.link?.let { uriHandler.openUriSafely(it) }
                        }) {
                            Text(
                                stringResource(
                                    if (current.link != null) R.string.about_download
                                    else R.string.profile_about_dialog_got_it
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    if (showChangelog) {
        ChangelogDialog(
            entries = APP_CHANGELOG,
            onOpenReleases = {
                showChangelog = false
                uriHandler.openUriSafely(ALL_RELEASES_URL)
            },
            onDismiss = { showChangelog = false }
        )
    }
}

@Composable
internal fun ChangelogDialog(
    entries: List<ChangelogEntry>,
    onOpenReleases: () -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(onDismissRequest = onDismiss) {
        val glassMode = LocalLiquidGlassMode.current
        val overlayHazeState = LocalOverlayHazeState.current
        val overlayZIndex = LocalCurrentOverlayZIndex.current
        val glassStyle = GlassStyles.alertStyle(mode = glassMode)
        AppGlassSheet(
            overlayHazeState = overlayHazeState,
            overlayZIndex = if (overlayZIndex > 0f) overlayZIndex else 1f,
            style = glassStyle,
            shape = AppShapes.ExtraLarge,
            elevation = GlassSurfacePresets.SheetOrDialog,
            fallbackColor = MaterialTheme.colorScheme.surface,
            fallbackTonalElevation = 6.dp,
            glassBorder = BorderStroke(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp, bottom = 10.dp)
            ) {
                Text(
                    text = stringResource(R.string.about_changelog),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    entries.forEachIndexed { index, entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AboutBadge(text = entry.version, accent = index == 0)
                                if (entry.date.isNotBlank()) {
                                    Text(
                                        text = entry.date,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            entry.highlights.forEach { item ->
                                Text(
                                    text = "• $item",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (index < entries.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onOpenReleases) {
                        Text(stringResource(R.string.about_changelog_releases))
                    }
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.common_close))
                    }
                }
            }
        }
    }
}

@Composable
internal fun AboutSheetContent(
    versionName: String,
    checking: Boolean,
    onCheckUpdate: () -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenProject: () -> Unit,
    onOpenFeedback: () -> Unit,
    updateState: AsyncActionState = if (checking) AsyncActionState.Loading else AsyncActionState.Idle,
    availableUpdateVersion: String? = null,
    onOpenUpdate: (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        // 横向紧凑头部：左侧 56dp 图标 + 中间品牌名与版本号 + 右侧检查更新按钮，
        // 把原本近 300dp 的纵向堆叠压缩为一行，抽屉弹出时所有功能入口一屏完整呈现
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 直接用启动器图标：自适应图标是 XML，Compose 的 painterResource 解不了，交给 ImageView 渲染
            AndroidView(
                factory = { ctx ->
                    android.widget.ImageView(ctx).apply {
                        setImageResource(R.mipmap.ic_launcher)
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    }
                },
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BrandLogo(
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.onceTitleEntrance(order = 0)
                )
                AboutBadge(
                    text = "v$versionName",
                    accent = true,
                    compact = true,
                    modifier = Modifier.onceTitleEntrance(order = 1)
                )
            }
            Spacer(Modifier.width(10.dp))
            AsyncActionButton(
                state = updateState,
                idleLabel = stringResource(R.string.about_check_update),
                loadingLabel = stringResource(R.string.about_checking),
                successLabel = stringResource(R.string.about_check_done),
                errorLabel = stringResource(R.string.common_retry),
                onClick = onCheckUpdate,
                textStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            )
        }
        if (!availableUpdateVersion.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 90.dp, end = 20.dp, top = 6.dp)
            ) {
                NewVersionBeamBadge(
                    version = availableUpdateVersion,
                    onClick = onOpenUpdate
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.about_more),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        Spacer(Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .clip(AppShapes.Large)
                .background(appCardContainerColor())
        ) {
            AboutLinkRow(
                icon = AppIcons.HistoryOutline,
                title = stringResource(R.string.about_changelog),
                subtitle = stringResource(R.string.about_changelog_subtitle),
                onClick = onOpenChangelog
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 62.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            )
            AboutLinkRow(
                icon = AppIcons.Public,
                title = stringResource(R.string.about_project),
                subtitle = stringResource(R.string.about_project_url),
                onClick = onOpenProject
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 62.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            )
            AboutLinkRow(
                icon = AppIcons.DescriptionOutline,
                title = stringResource(R.string.about_feedback),
                onClick = onOpenFeedback
            )
        }
    }
}

/**
 * 仅用于「发现新版本」徽章的低频描边光束（Border Beam）：
 * - 基于 [PathMeasure] 按真实弧长等速推进，保证宽胶囊直边与左右半圆弧线速度严格一致；
 * - 门控：`active` + `Lifecycle.State.RESUMED` + `LocalTabActive.current` + `rememberSystemMotionEnabled()`，
 *   任一不满足时**不创建** `rememberInfiniteTransition`，退回清晰静态描边；
 * - 仅在绘制阶段读取进度，避免任何重组开销；
 * - 禁止包裹在会触发全屏重录的 `hazeSource` 子树内。
 */
@Composable
internal fun Modifier.borderBeam(
    active: Boolean,
    shape: Shape = AppShapes.Pill,
    strokeWidth: Dp = 1.5.dp,
    durationMillis: Int = 3600,
    beamPrimaryColor: Color = MaterialTheme.colorScheme.primary,
    beamAccentColor: Color = MaterialTheme.colorScheme.tertiary,
    trackColor: Color = beamPrimaryColor.copy(alpha = 0.28f),
    pausedTrackColor: Color = beamPrimaryColor.copy(alpha = 0.56f),
): Modifier {
    if (!active) return this

    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isTabActive = LocalTabActive.current
    val systemMotionEnabled = rememberSystemMotionEnabled()
    val shouldAnimate = isResumed && isTabActive && systemMotionEnabled

    val progressState = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "borderBeam")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = durationMillis, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "borderBeamProgress"
        )
    } else {
        null
    }

    val effectiveTrackColor = if (shouldAnimate) trackColor else pausedTrackColor

    return this.drawWithCache {
        val strokePx = strokeWidth.toPx()
        val halfStroke = strokePx / 2f
        val strokeSize = Size(
            width = (size.width - strokePx).coerceAtLeast(0f),
            height = (size.height - strokePx).coerceAtLeast(0f)
        )
        val outline = shape.createOutline(strokeSize, layoutDirection, this)
        val trackPath = Path().apply {
            addOutline(outline)
            translate(Offset(halfStroke, halfStroke))
        }
        val trackStroke = Stroke(width = strokePx)
        val beamStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
        val pathMeasure = PathMeasure().apply {
            setPath(trackPath, forceClosed = true)
        }
        val totalLength = pathMeasure.length
        val segmentPath = Path()
        val beamFraction = 0.28f
        val sliceCount = 16
        val sliceColors = Array(sliceCount) { idx ->
            val t = (idx + 1).toFloat() / sliceCount
            val baseColor = if (t < 0.72f) {
                lerp(beamPrimaryColor, beamAccentColor, (t / 0.72f).coerceIn(0f, 1f))
            } else {
                lerp(beamAccentColor, beamPrimaryColor, ((t - 0.72f) / 0.28f).coerceIn(0f, 1f))
            }
            val alpha = when {
                t < 0.75f -> (t / 0.75f) * (t / 0.75f) * 0.94f
                else -> (1f - (t - 0.75f) / 0.25f * 0.35f) * 0.94f
            }
            baseColor.copy(alpha = alpha)
        }

        fun DrawScope.drawWrappedSegment(startDist: Float, endDist: Float, color: Color) {
            if (totalLength <= 0f) return
            val s = ((startDist % totalLength) + totalLength) % totalLength
            val len = (endDist - startDist).coerceIn(0f, totalLength)
            if (len <= 0f) return
            segmentPath.reset()
            val e = s + len
            if (e <= totalLength) {
                pathMeasure.getSegment(s, e, segmentPath, startWithMoveTo = true)
            } else {
                pathMeasure.getSegment(s, totalLength, segmentPath, startWithMoveTo = true)
                pathMeasure.getSegment(0f, e - totalLength, segmentPath, startWithMoveTo = true)
            }
            drawPath(path = segmentPath, color = color, style = beamStroke)
        }

        onDrawWithContent {
            drawContent()
            drawPath(
                path = trackPath,
                color = effectiveTrackColor,
                style = trackStroke
            )
            val progress = progressState?.value
            if (progress != null && totalLength > 0f) {
                val head = progress * totalLength
                val beamLength = totalLength * beamFraction
                val tailStart = head - beamLength
                val sliceLength = beamLength / sliceCount
                for (i in 0 until sliceCount) {
                    val segStart = tailStart + i * sliceLength
                    // 略微重叠相邻分片，消除抗锯齿接缝
                    val segEnd = segStart + sliceLength * 1.15f
                    drawWrappedSegment(segStart, segEnd, sliceColors[i])
                }
            }
        }
    }
}

@Composable
internal fun NewVersionBeamBadge(
    version: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .clip(AppShapes.Pill)
            .background(scheme.primaryContainer.copy(alpha = 0.85f))
            .borderBeam(
                active = true,
                shape = AppShapes.Pill,
                strokeWidth = 1.5.dp,
                durationMillis = 3600
            )
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
            .padding(horizontal = 9.dp, vertical = 2.dp)
    ) {
        Text(
            text = stringResource(R.string.about_new_version, version),
            fontSize = 11.sp,
            color = scheme.onPrimaryContainer,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AboutBadge(
    text: String,
    accent: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .clip(AppShapes.Pill)
            .background(if (accent) scheme.primary else scheme.surfaceVariant)
            .padding(
                horizontal = if (compact) 10.dp else 14.dp,
                vertical = if (compact) 2.dp else 5.dp
            )
    ) {
        Text(
            text = text,
            fontSize = if (compact) 12.sp else 14.sp,
            color = if (accent) scheme.onPrimary else scheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun AboutLinkRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(AppShapes.Medium)
                .background(scheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(AppIconSize.Inline)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface
            )
            // 没有地址的行只显示标题（问题反馈就是这样）
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(AppIconSize.Inline)
        )
    }
}
