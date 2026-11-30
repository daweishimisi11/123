package com.av123.video.ui.screens.about

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.av123.video.R
import com.av123.video.data.net.UpdateChecker
import com.av123.video.ui.components.BrandLogo
import com.av123.video.ui.icons.AppIconSize
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REPO_URL = "https://github.com/daweishimisi11/123"
private const val ISSUES_URL = "$REPO_URL/issues"
private const val RELEASES_URL = "$REPO_URL/releases/latest"
private const val ALL_RELEASES_URL = "$REPO_URL/releases"

/** 版本更新日志条目 */
internal data class ChangelogEntry(
    val version: String,
    val date: String = "",
    val highlights: List<String>
)

internal val APP_CHANGELOG: List<ChangelogEntry> = listOf(
    ChangelogEntry(
        version = "v0.4.1",
        date = "2026-11-30 19:38",
        highlights = listOf(
            "优化「存储空间 → 视频分片」列表排版：放大封面缩略图、标题增至最多 3 行显示，并将「已播百分比」与缓存大小调整到整行下方展示，修复播放百分比被截断的问题",
            "新增缓存列表长按交互：长按标题区域可弹出完整标题并支持一键复制或直接播放；长按封面缩略图可全屏查看高清大图",
            "收紧「清理已看完」判定标准：从原先 90% 进度调整为视频播到还剩不到 10 秒才算看完，避免长片或未看完片尾被误清理",
            "多选集视频缓存与进度全面拆分：同一影片的不同选集分别统计缓存占用、分别支持锁定保护与单独删除，并各自独立保存播放进度，不再互相覆盖或误清其他选集"
        )
    ),
    ChangelogEntry(
        version = "v0.4.0",
        date = "2026-11-30 17:10",
        highlights = listOf(
            "应用包名（applicationId）统一调整为 com.av123.video（与源码命名空间保持一致）",
            "首页「热门排行」改为并发抓取站点 /cn/hot 榜单并支持点击「查看全部」直达完整热门列表",
            "首页「最新上架」改为与「热门排行」一致的双列网格 / 单列行自适应布局，并支持长按预览",
            "应用锁新增前台锁屏/熄屏即时上锁：手机锁屏后无视离开超时时间，解锁手机回到应用立即要求身份验证"
        )
    ),
    ChangelogEntry(
        version = "v0.3.1",
        date = "2026-11-30 16:00",
        highlights = listOf(
            "修复断网环境下视频封面不显示问题：忽略 CDN 缓存头限制，并为已锁定/手动离线影片持久化封面副本（filesDir/offline-covers）",
            "新增未达真实观看门槛前的 48 MB 内存临时缓冲池：详情页预加载与刚起播试看仅存内存，有效播放满 60 秒后再零流量转存闪存；未播放或试看退出不写盘也不显示在缓存列表",
            "观看历史与首页「继续观看」新增 10 秒真实播放门槛，支持首页「继续观看」长按弹出确认删除，历史页左滑/批量/清空均联动清理未锁定自动缓存（保留锁定缓存与观看时长统计）",
            "优化「存储空间 → 视频分片」排版：精简番号格式（如 ABC-123-U、FC2-123456）并增大标题区空间，新增播放百分比展示，同时支持本地清单回填以修复部分影片覆盖率条不显示的问题"
        )
    ),
    ChangelogEntry(
        version = "v0.3.0",
        date = "2026-11-30 02:23",
        highlights = listOf(
            "新增独立离线与锁定存储池（offline-media），支持在详情页或全屏设置「锁定已看缓存」，锁存分片不受自动 LRU 淘汰影响且不占自动缓存上限",
            "新增详情页手动离线缓存面板，支持整集缓存、仅锁定已看分片、指定时间段（可一键填入 A-B 循环区间）缓存与实时暂停/继续/取消",
            "新增无网离线播放兜底：已锁存清单与完整影片快照支持在断网环境下免抓流直接进详情起播",
            "「我的 → 存储空间」新增自动缓存总预算切换（512 MB / 1 GB / 2 GB / 4 GB / 8 GB）、仅 Wi-Fi 离线开关、一键清理已看完（≥90% 且未锁定）视频缓存，以及基于动态取色的分段覆盖率条（并修复长番号挤占大小显示的问题）",
            "播放器进度条新增磁盘已缓存 / 离线锁定分片分段可视化提示"
        )
    ),
    ChangelogEntry(
        version = "v0.2.10",
        date = "2026-11-29 23:45",
        highlights = listOf(
            "新增可调内存回退缓冲（关闭 / 15s / 30s / 60s / 120s / 180s，默认 30s），往回拖动进度条或短距 A-B 循环直接命中内存",
            "新增 HLS 开播前与 Wi-Fi 下自动连播下一集预加载，并优化分片缓存键以兼容轮换 CDN 域名，提升跨次播放命中率；磁盘写缓冲提升至 64 KB",
            "「我的 → 存储空间 → 视频分片」支持按影片查看占用明细、点击直接跳转播放及按单个影片单独清理缓存",
            "演员检索支持「=姓名」精准匹配（跨分页并发聚合同名结果）"
        )
    ),
    ChangelogEntry(
        version = "v0.2.9",
        date = "2026-11-28 04:15",
        highlights = listOf(
            "统一播放器底栏「倍速」「清晰度」「选集」浮层为竖向紧凑排列，收窄清晰度弹窗与「播放详情」浮层宽度，比例更协调",
            "新增「A-B 重复」片段循环功能，支持设置 A/B 点并在进度条高亮显示循环区间",
            "「我的 → 播放」与全屏设置内新增底栏三按钮独立显示开关及自定义倍速选项列表"
        )
    ),
    ChangelogEntry(
        version = "v0.2.8",
        date = "2026-11-28 02:08",
        highlights = listOf(
            "视频详情页演员栏与演员详情页标题新增日文原名展示（英文名后附「(日文名)」）",
            "同步抓取站点 `/ja/` 语种页面并将半角片假名及浊音/半浊音自动规范化为标准全角假名"
        )
    ),
    ChangelogEntry(
        version = "v0.2.7",
        date = "2026-11-28 01:45",
        highlights = listOf(
            "修复应用锁超时重新锁定后指纹解锁回到首页的问题，解锁后直接恢复到锁定前所在页面与播放状态",
            "统一全屏底栏「倍速」「选集」「清晰度」为按钮正上方浮动毛玻璃选项卡，高亮按钮激活态并防遮挡",
            "移除播放器右上角设置中冗余的「画面比例」切换项，固定采用「适应」模式"
        )
    ),
    ChangelogEntry(
        version = "v0.2.6",
        date = "2026-11-27 19:51",
        highlights = listOf(
            "新增视频播放缓冲大小调节功能（「我的 → 播放」及全屏设置内可配置）",
            "支持分别为 Wi-Fi 与数据流量设置预缓冲时长（15 秒 / 30 秒 / 60 秒 / 120 秒），播放时按网络自动切换并即时生效"
        )
    ),
    ChangelogEntry(
        version = "v0.2.5",
        date = "2026-11-27 10:23",
        highlights = listOf(
            "重设计「我的 → 版本」抽屉比例：改为紧凑横向头部与全展开布局，打开即可同时看到检查更新与全部入口"
        )
    ),
    ChangelogEntry(
        version = "v0.2.4",
        date = "2026-11-27 01:54",
        highlights = listOf(
            "全屏左上角缓冲秒数胶囊移至最左侧边缘留白区并精简文字，避免遮挡视频画面",
            "在「我的 → 版本」内新增更新日志入口，随时查看各版本变更记录"
        )
    ),
    ChangelogEntry(
        version = "v0.2.3",
        date = "2026-11-27 01:28",
        highlights = listOf(
            "新增全屏左上角常驻显示缓冲健康秒数的开关（「我的 → 播放」及全屏设置内可切换）"
        )
    ),
    ChangelogEntry(
        version = "v0.2.2",
        date = "2026-11-27 01:06",
        highlights = listOf(
            "拆分全屏「选集」与「设置」抽屉，点击选集仅打开剧集选择、设置内移除选集项",
            "清晰度处于「自动」档时直接显示当前播放分辨率（如 480p / 720p / 1080p）"
        )
    ),
    ChangelogEntry(
        version = "v0.2.1",
        date = "2026-11-27 00:13",
        highlights = listOf(
            "详情页简介支持直接点击文字区域展开与收起",
            "移除演员详情页姓名右侧重复的心形关注数胶囊，防止遮挡长姓名"
        )
    ),
    ChangelogEntry(
        version = "v0.2.0",
        date = "2026-11-26 23:18",
        highlights = listOf(
            "详情页支持有码与无码版本快捷跳转按钮",
            "自适应调小竖屏详情页顶栏番号与下方标题字号",
            "统一清理安装包产物与应用界面中的 AV 标识"
        )
    )
)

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
    val versionName = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty().ifBlank { "0.1.0" }
    }
    var checking by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<UpdateDialog?>(null) }
    var showChangelog by remember { mutableStateOf(false) }

    fun checkUpdate() {
        if (checking) return
        haptics.tick()
        checking = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { UpdateChecker.check() }
            checking = false
            result.onSuccess { release ->
                val latest = release.tag.removePrefix("v")
                dialog = if (UpdateChecker.isNewer(latest, versionName)) {
                    UpdateDialog(
                        title = resources.getString(R.string.about_new_version, latest),
                        link = release.pageUrl.ifBlank { RELEASES_URL }
                    )
                } else {
                    UpdateDialog(
                        title = resources.getString(R.string.about_up_to_date, "v$versionName"),
                        link = null
                    )
                }
            }.onFailure {
                // 失败只给一句结论，不摆「去下载 / 稍后」——那不是一次可下载的结果
                dialog = UpdateDialog(
                    title = resources.getString(R.string.about_check_failed),
                    link = null
                )
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        AboutSheetContent(
            versionName = versionName,
            checking = checking,
            onCheckUpdate = { checkUpdate() },
            onOpenChangelog = {
                haptics.tick()
                showChangelog = true
            },
            onOpenProject = {
                haptics.tick()
                uriHandler.openUri(REPO_URL)
            },
            onOpenFeedback = {
                haptics.tick()
                uriHandler.openUri(ISSUES_URL)
            }
        )
    }

    dialog?.let { current ->
        // 自己排的紧凑弹窗：AlertDialog 的标题/按钮下内边距对一句结论来说太空
        Dialog(onDismissRequest = { dialog = null }) {
            Surface(
                shape = AppShapes.ExtraLarge,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp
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
                            current.link?.let { uriHandler.openUri(it) }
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
                uriHandler.openUri(ALL_RELEASES_URL)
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
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AppShapes.ExtraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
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
    onOpenFeedback: () -> Unit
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
                BrandLogo(style = MaterialTheme.typography.titleLarge)
                AboutBadge(
                    text = "v$versionName",
                    accent = true,
                    compact = true
                )
            }
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = onCheckUpdate,
                enabled = !checking,
                shape = AppShapes.Pill,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(38.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(
                        if (checking) R.string.about_checking else R.string.about_check_update
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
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
