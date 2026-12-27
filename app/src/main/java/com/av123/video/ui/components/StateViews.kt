package com.av123.video.ui.components

import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.rememberAppHaptics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import com.av123.video.R
import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.net.AppError
import com.av123.video.data.net.AppErrorKind
import com.av123.video.data.playback.CoverUrlPolicy
import kotlinx.coroutines.delay

/** 骨架屏样式：列表页与详情页各一套，加载完成后不发生整页重排 */
enum class LoadingSkeleton { List, Detail }

@Composable
fun LoadingState(
    modifier: Modifier = Modifier,
    variant: LoadingSkeleton = LoadingSkeleton.List,
    /** 单列布局时骨架换成行形态，避免骨架与内容两套列数 */
    listLayout: Boolean = false,
    /** 封面骨架比例（默认 3:2，Guru 等站点可传 16:9） */
    coverAspectRatio: Float = CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO
) {
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (variant) {
            LoadingSkeleton.List -> if (listLayout) ListRowSkeleton(coverAspectRatio) else ListSkeleton(coverAspectRatio)
            LoadingSkeleton.Detail -> DetailSkeleton()
        }
    }
}

/** 列表骨架：轮播头部 + 胶囊行 + 两列卡片，与首页/分类页的真实布局一致 */
@Composable
private fun ListSkeleton(coverAspectRatio: Float = CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO) {
    SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(coverAspectRatio), 20)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(4) { SkeletonBlock(Modifier.width(64.dp).height(28.dp), 14) }
    }
    repeat(2) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(coverAspectRatio), 16)
                    SkeletonBlock(Modifier.fillMaxWidth(0.85f).height(14.dp), 4)
                    SkeletonBlock(Modifier.fillMaxWidth(0.5f).height(12.dp), 4)
                }
            }
        }
    }
}

/** 单列骨架：精选块 + 胶囊行 + 128dp 宽封面在左的行，与单列内容同高 */
@Composable
private fun ListRowSkeleton(coverAspectRatio: Float = CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO) {
    SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(coverAspectRatio), 20)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(4) { SkeletonBlock(Modifier.width(64.dp).height(28.dp), 14) }
    }
    repeat(4) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SkeletonBlock(Modifier.width(128.dp).aspectRatio(coverAspectRatio), 8)
            Column(
                modifier = Modifier.weight(1f).padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                SkeletonBlock(Modifier.fillMaxWidth(0.92f).height(13.dp), 4)
                SkeletonBlock(Modifier.fillMaxWidth(0.62f).height(13.dp), 4)
                SkeletonBlock(Modifier.fillMaxWidth(0.42f).height(11.dp), 4)
            }
        }
    }
}

/** 详情骨架：hero + 标题 + 信息胶囊 + 简介行 */
@Composable
private fun DetailSkeleton() {
    SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(16f / 9f), 20)
    SkeletonBlock(Modifier.fillMaxWidth(0.7f).height(26.dp), 8)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) { SkeletonBlock(Modifier.width(72.dp).height(28.dp), 14) }
    }
    repeat(3) { SkeletonBlock(Modifier.fillMaxWidth().height(14.dp), 7) }
}

/** 与封面同一套扫光语言，深色/浅色均取自主题 onSurface */
@Composable
private fun SkeletonBlock(modifier: Modifier, radius: Int) {
    Box(modifier.clip(RoundedCornerShape(radius.dp)).shimmerPlaceholder())
}

/**
 * 归一化错误 → 用户可读中文文案。整屏错误态与全局 Snackbar 共用同一套口径，
 * 数据层只给 [AppError]，文案统一在这里解析。
 */
fun appErrorText(context: Context, error: AppError): String = when (error.kind) {
    AppErrorKind.DNS -> context.getString(R.string.error_dns)
    AppErrorKind.TIMEOUT -> context.getString(R.string.error_timeout)
    AppErrorKind.SSL -> context.getString(R.string.error_ssl)
    AppErrorKind.NETWORK -> context.getString(R.string.error_network)
    AppErrorKind.HTTP_CLIENT -> {
        val code = error.httpCode ?: 0
        when (code) {
            401, 403 -> context.getString(R.string.error_http_forbidden, code)
            404, 410 -> context.getString(R.string.error_http_not_found)
            408 -> context.getString(R.string.error_timeout)
            429 -> context.getString(R.string.error_http_too_many, code)
            else -> context.getString(R.string.error_http_client, code)
        }
    }
    AppErrorKind.HTTP_SERVER ->
        context.getString(R.string.error_http_server, error.httpCode ?: 0)
    AppErrorKind.PARSE -> context.getString(R.string.error_parse)
    AppErrorKind.RESPONSE_TOO_LARGE -> context.getString(R.string.error_response_too_large)
    AppErrorKind.UNKNOWN -> context.getString(R.string.error_unknown)
}

/** Composable 场景下的文案解析（整屏错误态用） */
@Composable
fun appErrorText(error: AppError): String =
    appErrorText(LocalContext.current, error)

internal fun appErrorTechnicalSummary(error: AppError): String = buildList {
    error.exceptionName?.takeIf { it.isNotBlank() }?.let(::add)
    error.httpCode?.let { add("HTTP $it") }
    val host = error.requestUrl?.let { url ->
        runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")
    }.orEmpty()
    if (host.isNotBlank()) add(host)
}.joinToString(" · ")

internal fun appErrorLogText(context: Context, error: AppError): String {
    val matched = DiagnosticLogStore.entries.value.firstOrNull { entry ->
        (error.requestUrl != null && entry.requestUrl == error.requestUrl) ||
            (error.httpCode != null && entry.httpCode == error.httpCode)
    }
    if (matched != null) return matched.formatForCopy()
    return buildString {
        appendLine("===== 页面加载失败日志 =====")
        appendLine("原因: ${appErrorText(context, error)}")
        val tech = appErrorTechnicalSummary(error)
        if (tech.isNotBlank()) appendLine("摘要: $tech")
        if (!error.detailMessage.isNullOrBlank()) appendLine("详情: ${error.detailMessage}")
        if (!error.requestUrl.isNullOrBlank()) appendLine("请求URL: ${error.requestUrl}")
        if (!error.responseSnippet.isNullOrBlank()) {
            appendLine("响应片段:")
            appendLine(error.responseSnippet)
        }
        if (!error.stackTrace.isNullOrBlank()) {
            appendLine("异常堆栈:")
            appendLine(error.stackTrace)
        }
    }.trimEnd()
}

/** 错误态（错误图标 + 归一化文案 + 具体技术摘要 + 重试 + 查看/复制日志） */
@Composable
fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    error: AppError? = null
) {
    val context = LocalContext.current
    val logEntries by DiagnosticLogStore.entries.collectAsStateWithLifecycle()
    val hasDiagnosticInfo = error != null || logEntries.isNotEmpty()
    var showDetailDialog by remember { mutableStateOf(false) }
    var copied by remember(error, message) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000L)
            copied = false
        }
    }
    val technicalLine = remember(error) {
        error?.let { err ->
            val summary = appErrorTechnicalSummary(err)
            val detail = err.detailMessage?.trim().orEmpty()
            when {
                summary.isNotBlank() && detail.isNotBlank() && !summary.contains(detail) ->
                    "$summary · ${detail.take(80)}"
                summary.isNotBlank() -> summary
                detail.isNotBlank() -> detail.take(100)
                else -> ""
            }
        }.orEmpty()
    }
    val logText = remember(error, message, logEntries) {
        error?.let { appErrorLogText(context, it) }
            ?: logEntries.firstOrNull()?.formatForCopy()
            ?: message
    }

    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = AppIcons.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(56.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (technicalLine.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = technicalLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(16.dp))
        val haptics = rememberAppHaptics()
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    haptics.confirm()
                    onRetry()
                }
            ) { Text(stringResource(R.string.common_retry)) }
            if (hasDiagnosticInfo) {
                OutlinedButton(
                    onClick = {
                        haptics.tick()
                        copyDiagnosticText(context, logText)
                        copied = true
                    }
                ) {
                    if (copied) {
                        Icon(
                            imageVector = AppIcons.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        stringResource(
                            if (copied) R.string.common_log_copied else R.string.common_copy_log
                        )
                    )
                }
            }
        }
        if (hasDiagnosticInfo) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { showDetailDialog = true }) {
                Text(stringResource(R.string.common_view_details))
            }
        }
    }

    if (showDetailDialog) {
        DiagnosticLogDialog(
            logText = logText,
            onDismiss = { showDetailDialog = false }
        )
    }
}


/** 空态 */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(72.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            val haptics = rememberAppHaptics()
            TextButton(
                onClick = {
                    haptics.tick()
                    onAction()
                }
            ) { Text(actionText) }
        }
    }
}
