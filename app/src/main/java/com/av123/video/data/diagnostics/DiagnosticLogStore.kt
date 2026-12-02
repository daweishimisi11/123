package com.av123.video.data.diagnostics

import android.content.Context
import android.os.Build
import com.av123.video.BuildConfig
import com.av123.video.data.net.AppError
import com.av123.video.data.net.AppErrorKind
import com.av123.video.data.net.NetworkEnvironment
import com.av123.video.data.net.NetworkType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 故障阶段分类，供排查日志展示与筛选。
 */
enum class DiagnosticStage(val label: String) {
    NETWORK_REQUEST("网络请求"),
    PLAYBACK_DIRECT_RESOLVE("直解播放地址"),
    PLAYBACK_WEBVIEW_CAPTURE("WebView 抓流"),
    PLAYBACK_PLAYER("播放器起播/解码"),
    OFFLINE_DOWNLOAD("离线缓存")
}

/**
 * 单条可复制的问题排查日志。
 * 同时用于 Release 与 Debug 构建，不依赖 logcat 权限即可在界面查看与一键复制。
 */
data class DiagnosticLogEntry(
    val id: Long,
    val timestampMs: Long,
    val stage: DiagnosticStage,
    val summary: String,
    val siteId: String = "",
    val videoId: String = "",
    val episodeIndex: Int? = null,
    val requestUrl: String = "",
    val pageUrl: String = "",
    val httpCode: Int? = null,
    val errorCodeName: String = "",
    val requestHeaders: Map<String, String> = emptyMap(),
    val responseSnippet: String = "",
    val stackTrace: String = "",
    val networkSummary: String = "",
    val deviceSummary: String = ""
) {
    /** 一行简短技术摘要，用于错误卡片/浮层的次级提示 */
    fun shortTechnicalLine(): String = buildList {
        if (errorCodeName.isNotBlank()) add(errorCodeName)
        if (httpCode != null) add("HTTP $httpCode")
        val host = extractHost(requestUrl)
        if (host.isNotBlank()) add(host)
    }.joinToString(" · ")

    /** 格式化为适合剪贴板复制的完整中文排查报告 */
    fun formatForCopy(): String = buildString {
        appendLine("===== 问题排查日志 =====")
        appendLine("时间: ${formatTimestamp(timestampMs)}")
        if (deviceSummary.isNotBlank()) appendLine("环境: $deviceSummary")
        if (networkSummary.isNotBlank()) appendLine("网络: $networkSummary")
        appendLine("阶段: ${stage.label}")
        appendLine("原因: $summary")
        if (siteId.isNotBlank() || videoId.isNotBlank() || episodeIndex != null) {
            val target = buildList {
                if (siteId.isNotBlank()) add("站点=$siteId")
                if (videoId.isNotBlank()) add("视频=$videoId")
                if (episodeIndex != null) add("第 ${episodeIndex + 1} 集")
            }.joinToString(" · ")
            appendLine("目标: $target")
        }
        if (errorCodeName.isNotBlank() || httpCode != null) {
            val codeText = buildList {
                if (errorCodeName.isNotBlank()) add(errorCodeName)
                if (httpCode != null) add("HTTP $httpCode")
            }.joinToString(" / ")
            appendLine("错误码: $codeText")
        }
        if (requestUrl.isNotBlank()) appendLine("请求URL: $requestUrl")
        if (pageUrl.isNotBlank() && pageUrl != requestUrl) appendLine("页面URL: $pageUrl")
        if (requestHeaders.isNotEmpty()) {
            appendLine("请求头:")
            requestHeaders.entries.sortedBy { it.key.lowercase(Locale.ROOT) }.forEach { (k, v) ->
                appendLine("  $k: $v")
            }
        }
        if (responseSnippet.isNotBlank()) {
            appendLine("响应片段:")
            appendLine(responseSnippet)
        }
        if (stackTrace.isNotBlank()) {
            appendLine("异常堆栈:")
            appendLine(stackTrace)
        }
    }.trimEnd()
}

/**
 * 进程内诊断日志环形缓冲区（保留最近 [MAX_ENTRIES] 条异常记录）。
 * 在 Release 构建中同样工作，供播放器失败浮层、页面错误态、抓流失败态与网络诊断页查看和复制。
 */
object DiagnosticLogStore {

    private const val MAX_ENTRIES = 30
    private const val MAX_SNIPPET_CHARS = 600
    private const val MAX_STACK_TRACE_CHARS = 2_400

    private val idGenerator = AtomicLong(0L)
    private val lock = Any()
    private val _entries = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticLogEntry>> = _entries.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun record(
        stage: DiagnosticStage,
        summary: String,
        siteId: String = "",
        videoId: String = "",
        episodeIndex: Int? = null,
        requestUrl: String = "",
        pageUrl: String = "",
        httpCode: Int? = null,
        errorCodeName: String = "",
        requestHeaders: Map<String, String> = emptyMap(),
        responseSnippet: String = "",
        stackTrace: String = "",
        networkSummary: String = ""
    ): DiagnosticLogEntry {
        val (resolvedNet, resolvedDevice) = resolveEnvironmentSnapshot(networkSummary)
        val entry = DiagnosticLogEntry(
            id = idGenerator.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            stage = stage,
            summary = summary.trim().ifBlank { "未知错误" },
            siteId = siteId.trim(),
            videoId = videoId.trim(),
            episodeIndex = episodeIndex,
            requestUrl = requestUrl.trim(),
            pageUrl = pageUrl.trim(),
            httpCode = httpCode,
            errorCodeName = errorCodeName.trim(),
            requestHeaders = requestHeaders.toMap(),
            responseSnippet = sanitizeSnippet(responseSnippet),
            stackTrace = stackTrace.trim().take(MAX_STACK_TRACE_CHARS),
            networkSummary = resolvedNet,
            deviceSummary = resolvedDevice
        )
        synchronized(lock) {
            _entries.value = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
        }
        return entry
    }

    fun recordAppError(
        error: AppError,
        stage: DiagnosticStage = DiagnosticStage.NETWORK_REQUEST,
        siteId: String = "",
        videoId: String = "",
        summaryOverride: String? = null
    ): DiagnosticLogEntry {
        val summary = summaryOverride?.takeIf { it.isNotBlank() }
            ?: defaultAppErrorSummary(error)
        return record(
            stage = stage,
            summary = summary,
            siteId = siteId,
            videoId = videoId,
            requestUrl = error.requestUrl.orEmpty(),
            httpCode = error.httpCode,
            errorCodeName = error.exceptionName.orEmpty(),
            responseSnippet = error.responseSnippet.orEmpty(),
            stackTrace = error.stackTrace.orEmpty()
        )
    }

    fun latestFor(
        stage: DiagnosticStage? = null,
        videoId: String? = null
    ): DiagnosticLogEntry? = _entries.value.firstOrNull { entry ->
        (stage == null || entry.stage == stage) &&
            (videoId.isNullOrBlank() || entry.videoId == videoId)
    }

    fun formatAllForCopy(extraHeader: String = ""): String = buildString {
        if (extraHeader.isNotBlank()) {
            appendLine(extraHeader.trimEnd())
            appendLine()
        }
        val list = _entries.value
        if (list.isEmpty()) {
            append("暂无异常排查日志")
        } else {
            append(list.joinToString("\n\n") { it.formatForCopy() })
        }
    }.trimEnd()

    fun clear() {
        synchronized(lock) {
            _entries.value = emptyList()
        }
    }

    internal fun resetForTest() {
        clear()
        appContext = null
    }

    private fun resolveEnvironmentSnapshot(explicitNetwork: String): Pair<String, String> {
        val ctx = appContext
        if (ctx == null) {
            return explicitNetwork.trim() to "App ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        }
        val env = runCatching { NetworkEnvironment.collect(ctx) }.getOrNull()
        val net = explicitNetwork.trim().ifBlank {
            env?.let { formatNetworkType(it) }.orEmpty()
        }
        val device = buildString {
            append("App ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            if (!Build.MODEL.isNullOrBlank()) append(" · ${Build.MODEL}")
            if (!Build.VERSION.RELEASE.isNullOrBlank()) append(" · Android ${Build.VERSION.RELEASE}")
            if (env != null && env.webViewPackage.isNotBlank()) {
                append(" · WebView ${env.webViewPackage}")
            }
        }
        return net to device
    }

    private fun formatNetworkType(env: NetworkEnvironment): String = when (env.networkType) {
        NetworkType.WIFI -> "Wi-Fi"
        NetworkType.CELLULAR -> env.cellularDownMbps?.let { "蜂窝 ($it Mbps)" } ?: "蜂窝"
        NetworkType.ETHERNET -> "以太网"
        NetworkType.VPN -> "VPN"
        NetworkType.OTHER -> "其他网络"
        NetworkType.NONE -> "无网络"
    }

    private fun defaultAppErrorSummary(error: AppError): String = buildString {
        val base = when (error.kind) {
            AppErrorKind.DNS -> "DNS 域名解析失败"
            AppErrorKind.TIMEOUT -> "网络请求超时"
            AppErrorKind.SSL -> "HTTPS 安全连接 / 证书校验失败"
            AppErrorKind.NETWORK -> "网络连接异常"
            AppErrorKind.HTTP_CLIENT -> "请求被拒绝 (HTTP ${error.httpCode ?: 0})"
            AppErrorKind.HTTP_SERVER -> "服务器错误 (HTTP ${error.httpCode ?: 0})"
            AppErrorKind.PARSE -> "页面内容解析失败"
            AppErrorKind.RESPONSE_TOO_LARGE -> "响应体过大"
            AppErrorKind.UNKNOWN -> "未知异常"
        }
        append(base)
        val detail = error.detailMessage?.trim().orEmpty()
        if (detail.isNotBlank() && !base.contains(detail)) {
            append(": ").append(detail)
        }
    }

    private fun sanitizeSnippet(raw: String): String = raw
        .replace(Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F]"""), " ")
        .trim()
        .take(MAX_SNIPPET_CHARS)
}

private fun extractHost(url: String): String {
    if (url.isBlank()) return ""
    return runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")
}

private fun formatTimestamp(ms: Long): String = runCatching {
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(ms))
}.getOrDefault(ms.toString())
