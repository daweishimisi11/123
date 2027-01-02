package com.av123.video.ui.screens.diagnostics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.diagnostics.DiagnosticsMetricsSnapshot
import com.av123.video.data.net.DataSourceProbeResult
import com.av123.video.data.net.NetworkEnvironment
import com.av123.video.data.net.SiteProbe
import com.av123.video.data.repository.CacheUsage
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.CopyMorphIcon
import com.av123.video.ui.components.DiagnosticLogDialog
import com.av123.video.ui.components.copyDiagnosticText
import com.av123.video.ui.components.rememberCopyFeedbackState
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.formatRelativeDayTimestamp
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

/** 诊断页一屏的数据快照 */
@Immutable
internal data class DiagnosticsData(
    val result: DataSourceProbeResult,
    val siteResults: List<DataSourceProbeResult>,
    val env: NetworkEnvironment,
    val cache: CacheUsage,
    val metrics: DiagnosticsMetricsSnapshot,
    val webViewProcesses: Int?
)

/**
 * 网络诊断完整页：站点连通性 + 分段耗时（DNS/TCP/TLS/TTFB）、公网信息与网络类型、
 * 设备环境（WebView 内核/App/Android/机型/语言）。
 * LaunchedEffect 以 epoch 为 key：快速重复刷新会自动取消上一轮未完成检测。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val configState by container.siteConfigStore.state.collectAsStateWithLifecycle()
    val logEntries by DiagnosticLogStore.entries.collectAsStateWithLifecycle()

    var epoch by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var data by remember { mutableStateOf<DiagnosticsData?>(null) }
    var inspectedEntry by remember { mutableStateOf<DiagnosticLogEntry?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedToastText = stringResource(R.string.common_log_copied)

    LaunchedEffect(epoch) {
        loading = true
        val snapshot = withContext(Dispatchers.IO) {
            val siteConfigs = container.siteRegistry.allConfigs()
            val siteResults = coroutineScope {
                siteConfigs.map { cfg ->
                    async { container.dataSourceProbeFor(cfg.id).probe() }
                }.awaitAll()
            }
            val primaryResult = siteResults.firstOrNull() ?: container.dataSourceProbe.probe()
            val env = NetworkEnvironment.collect(context.applicationContext)
            val cache = container.cacheManager.usage()
            val metrics = DiagnosticsMetrics.snapshot()
            val webViewProcesses = countWebViewProcesses(context.applicationContext)
            DiagnosticsData(primaryResult, siteResults, env, cache, metrics, webViewProcesses)
        }
        data = snapshot
        loading = false
    }

    val haptics = rememberAppHaptics()
    val pageHazeState = rememberHazeState()
    Box(modifier = Modifier.fillMaxSize()) {
        val snapshot = data
        if (loading && snapshot == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = pageHazeState, zIndex = 0f)
                    .padding(top = floatingHeaderTopInset()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.diagnostics_checking),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (snapshot != null) {
            val checkedAtText = diagnosticStamp(snapshot.result.checkedAt)

            val configVersionText = configState.bundle.sites
                .takeIf { it.isNotEmpty() }
                ?.joinToString(" · ") { "${it.id}@${it.version}" }
                ?: "${configState.config.id}@${configState.config.version}"
            val configUpdatedText = configState.cachedAt
                ?.let { diagnosticStamp(it) }
                ?: stringResource(R.string.diagnostics_dash)
            val configCheckedText = configState.lastCheckedAt
                ?.let { diagnosticStamp(it) }
                ?: stringResource(R.string.diagnostics_config_never)
            val configRemoteText = if (configState.config.remoteEnabled) {
                stringResource(
                    R.string.diagnostics_config_remote_on,
                    configState.config.remoteRefreshHours
                )
            } else {
                stringResource(R.string.diagnostics_config_remote_off)
            }
            val runtimeText = runtimeMetricText(snapshot)

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = pageHazeState, zIndex = 0f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = floatingHeaderTopInset() + 8.dp,
                    bottom = 28.dp + LocalBottomBarInset.current
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(snapshot.siteResults, key = { it.siteUrl }) { siteResult ->
                    SiteDiagnosticsCard(result = siteResult)
                }
                item {
                    SiteConfigCard(
                        source = configState.source,
                        version = configVersionText,
                        updatedText = configUpdatedText,
                        checkedText = configCheckedText,
                        remoteText = configRemoteText,
                        error = configState.lastError
                    )
                }
                item { RuntimeDiagnosticsCard(runtimeText) }
                item {
                    RecentLogsDiagnosticsCard(
                        entries = logEntries,
                        onCopyAll = {
                            copyDiagnosticText(context, DiagnosticLogStore.formatAllForCopy())
                            scope.launch { snackbarHostState.showAppSnackbar(copiedToastText) }
                        },
                        onCopyEntry = { entry ->
                            copyDiagnosticText(context, entry.formatForCopy())
                            scope.launch { snackbarHostState.showAppSnackbar(copiedToastText) }
                        },
                        onInspectEntry = { entry -> inspectedEntry = entry },
                        onClear = DiagnosticLogStore::clear
                    )
                }
                item { NetworkDiagnosticsCard(result = snapshot.result, env = snapshot.env) }
                item { DeviceEnvironmentCard(env = snapshot.env, checkedAtText = checkedAtText) }
            }
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            modifier = Modifier.align(Alignment.TopCenter),
            navigationIcon = {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onBack()
                    },
                    hazeState = pageHazeState
                ) {
                    Icon(
                        AppIcons.ArrowBack,
                        contentDescription = stringResource(R.string.diagnostics_back)
                    )
                }
            },
            title = {
                FloatingHeaderTitle(text = stringResource(R.string.diagnostics_title))
            },
            actions = {
                if (data != null) {
                    val copyReportFeedback = rememberCopyFeedbackState(resetKey = data)
                    GlassButtonGroup(hazeState = pageHazeState) {
                        GlassGroupIconButton(
                            onClick = {
                                haptics.tick()
                                val report = buildDiagnosticsReport(
                                    data!!,
                                    configState.bundle.sites.joinToString(" · ") { "${it.id}@${it.version}" }
                                )
                                copyDiagnosticText(context, report, "网络诊断报告")
                                copyReportFeedback.markCopied()
                                scope.launch { snackbarHostState.showAppSnackbar(copiedToastText) }
                            }
                        ) {
                            CopyMorphIcon(
                                copied = copyReportFeedback.copied,
                                size = 24.dp,
                                contentDescription = stringResource(R.string.diagnostics_logs_copy_report),
                                copiedContentDescription = stringResource(R.string.player_url_copied)
                            )
                        }
                        GlassGroupIconButton(
                            onClick = {
                                haptics.confirm()
                                epoch += 1
                            },
                            enabled = !loading
                        ) {
                            DiagnosticsRefreshMorphIcon(loading = loading)
                        }
                    }
                } else {
                    GlassIconButton(
                        onClick = {
                            haptics.confirm()
                            epoch += 1
                        },
                        hazeState = pageHazeState,
                        enabled = !loading
                    ) {
                        DiagnosticsRefreshMorphIcon(loading = loading)
                    }
                }
            }
        )

        AppSnackbarHost(
            snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
            hazeState = pageHazeState
        )
    }

    inspectedEntry?.let { entry ->
        DiagnosticLogDialog(
            logText = entry.formatForCopy(),
            onDismiss = { inspectedEntry = null }
        )
    }
}

private fun buildDiagnosticsReport(
    snapshot: DiagnosticsData,
    configVersionText: String
): String = buildString {
    appendLine("===== 网络与系统诊断报告 =====")
    appendLine("App 版本: ${snapshot.env.appVersionName} · Android ${snapshot.env.androidRelease} · ${snapshot.env.model}")
    appendLine("WebView: ${snapshot.env.webViewPackage}")
    appendLine("网络类型: ${snapshot.env.networkType} ${snapshot.env.cellularDownMbps?.let { "($it Mbps)" }.orEmpty()}")
    appendLine("站点配置: $configVersionText")
    appendLine("抓流统计: ${snapshot.metrics.captureSuccesses}/${snapshot.metrics.captureAttempts} · 加载失败=${snapshot.metrics.failureTotal}")
    snapshot.siteResults.forEach { result ->
        val status = when (val s = result.site) {
            is SiteProbe.Ok -> "OK HTTP ${s.httpCode} (${s.latencyMs}ms)"
            is SiteProbe.HttpError -> "HTTP_ERROR ${s.httpCode} (${s.latencyMs}ms)"
            is SiteProbe.Failed -> "FAILED ${s.kind}"
        }
        appendLine("站点探测: ${result.siteUrl} -> $status")
    }
    appendLine()
    append(DiagnosticLogStore.formatAllForCopy())
}.trimEnd()

/** 玻璃顶栏内固定 24dp 槽位的刷新/探测中形变图标，保持 Haze 质感且不跳宽。 */
@Composable
private fun DiagnosticsRefreshMorphIcon(loading: Boolean) {
    val motionEnabled = rememberSystemMotionEnabled()
    val checkingLabel = stringResource(R.string.diagnostics_checking)
    Box(
        modifier = Modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = loading,
            transitionSpec = {
                if (!motionEnabled) {
                    (EnterTransition.None togetherWith ExitTransition.None) using
                        SizeTransform(clip = false)
                } else {
                    (scaleIn(
                        initialScale = 0.72f,
                        animationSpec = tween(
                            durationMillis = Motion.OVERLAY_MS,
                            easing = Motion.StandardEasing
                        )
                    ) + fadeIn(
                        animationSpec = tween(
                            durationMillis = Motion.OVERLAY_MS,
                            easing = Motion.StandardEasing
                        )
                    )) togetherWith (scaleOut(
                        targetScale = 0.84f,
                        animationSpec = tween(
                            durationMillis = 110,
                            easing = Motion.EmphasizedAccelerateEasing
                        )
                    ) + fadeOut(
                        animationSpec = tween(
                            durationMillis = 110,
                            easing = Motion.EmphasizedAccelerateEasing
                        )
                    )) using SizeTransform(clip = false)
                }
            },
            contentAlignment = Alignment.Center,
            label = "diagnosticsRefreshMorph"
        ) { targetLoading ->
            if (targetLoading) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(18.dp)
                        .semantics { contentDescription = checkingLabel },
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current
                )
            } else {
                Icon(
                    AppIcons.Refresh,
                    contentDescription = stringResource(R.string.diagnostics_refresh)
                )
            }
        }
    }
}

/** 诊断页时间：今天 / 昨天只显示时分，更早显示月-日 时:分，与历史页同一套口径 */
@Composable
private fun diagnosticStamp(ms: Long): String = formatRelativeDayTimestamp(ms)

