package com.av123.video.data.net

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 归一化后的错误类别。数据层只产出类别，不直接拼用户文案，
 * 由 UI 层按 stringResource 解析为中文提示，
 * 避免把 "connect timed out"、"HTTP error fetching URL" 之类英文异常信息暴露给用户。
 */
enum class AppErrorKind {
    /** DNS 解析失败（断网/域名被墙最常见） */
    DNS,

    /** 请求/读取超时 */
    TIMEOUT,

    /** HTTPS 证书校验失败 */
    SSL,

    /** 连接被拒、网络中断等其它 IO 错误 */
    NETWORK,

    /** 4xx：请求侧错误 */
    HTTP_CLIENT,

    /** 5xx：服务端错误 */
    HTTP_SERVER,

    /** 响应已拿到但解析失败（站点结构变更等） */
    PARSE,

    /** 响应体超过大小上限（非网络问题，重试无意义） */
    RESPONSE_TOO_LARGE,

    /** 未归类错误 */
    UNKNOWN
}

/**
 * 全局统一错误描述。
 * [httpCode] 仅在 [kind] 为 [AppErrorKind.HTTP_CLIENT]/[AppErrorKind.HTTP_SERVER] 时存在。
 * 附加的诊断字段默认值为 null，用于页面错误态展示具体原因并一键复制问题日志。
 */
data class AppError(
    val kind: AppErrorKind,
    val httpCode: Int? = null,
    val detailMessage: String? = null,
    val requestUrl: String? = null,
    val exceptionName: String? = null,
    val responseSnippet: String? = null,
    val stackTrace: String? = null
) {
    companion object {
        fun from(throwable: Throwable): AppError {
            val requestUrl = (throwable as? HttpRequestException)?.url
                ?: (throwable as? HttpStatusException)?.url
                ?: generateSequence(throwable) { it.cause }
                    .filterIsInstance<HttpRequestException>()
                    .firstOrNull()
                    ?.url
            val actual = (throwable as? HttpRequestException)?.cause ?: throwable
            val kindAndCode = classify(actual)
            val detail = generateSequence(actual) { it.cause }
                .mapNotNull { it.message?.trim()?.takeIf(String::isNotBlank) }
                .lastOrNull()
                ?: actual.message
            val snippet = (actual as? HttpStatusException)?.responseSnippet?.takeIf { it.isNotBlank() }
            return AppError(
                kind = kindAndCode.first,
                httpCode = kindAndCode.second,
                detailMessage = detail,
                requestUrl = requestUrl?.takeIf { it.isNotBlank() },
                exceptionName = actual::class.java.simpleName.ifBlank { actual::class.java.name },
                responseSnippet = snippet,
                stackTrace = actual.stackTraceToString().take(2_400)
            )
        }

        private fun classify(throwable: Throwable): Pair<AppErrorKind, Int?> = when (throwable) {
            is HttpStatusException -> when (throwable.code) {
                in 400..499 -> AppErrorKind.HTTP_CLIENT to throwable.code
                else -> AppErrorKind.HTTP_SERVER to throwable.code
            }
            is UnknownHostException -> AppErrorKind.DNS to null
            is SocketTimeoutException -> AppErrorKind.TIMEOUT to null
            is SSLException -> AppErrorKind.SSL to null
            is ResponseTooLargeException -> AppErrorKind.RESPONSE_TOO_LARGE to null
            is IOException -> AppErrorKind.NETWORK to null
            else -> AppErrorKind.UNKNOWN to null
        }
    }
}
