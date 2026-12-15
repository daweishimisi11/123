package com.av123.video.data.source

import java.net.URI
import java.net.URLDecoder

/**
 * 纯 JVM 的 URL 小工具：不依赖 android.net.Uri，
 * 使解析器逻辑可在本地单元测试（JVM）中直接运行。
 */
internal object SiteUrls {

    /** 读取查询参数值（自动百分号解码）；URL 非法或无此参数返回 null */
    fun queryParameter(url: String?, name: String): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val rawQuery = URI(url).rawQuery ?: return null
            rawQuery.split('&').firstNotNullOfOrNull { pair ->
                val idx = pair.indexOf('=')
                val key = if (idx >= 0) pair.substring(0, idx) else pair
                when {
                    key != name -> null
                    idx >= 0 -> URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                    else -> ""
                }
            }
        }.getOrNull()
    }

    /** URL 的 host（小写不做转换，由调用方自行忽略大小写比较）；非法返回 null */
    fun host(url: String): String? =
        runCatching { URI(url).host }.getOrNull()

    /** URL 的 origin（如 https://ltxjav.com）；非法或缺少 scheme/authority 返回空串 */
    fun origin(url: String): String = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme
        val authority = uri.authority
        if (!scheme.isNullOrBlank() && !authority.isNullOrBlank()) "$scheme://$authority" else ""
    }.getOrDefault("")

    /** 取 path + query（如 /cn/v/abc?page=2），用于同站链接规范化；非法 URL 返回空串 */
    fun pathAndQuery(url: String): String = runCatching {
        val uri = URI(url)
        uri.rawPath.orEmpty() + (uri.rawQuery?.let { "?$it" } ?: "")
    }.getOrDefault("")

    /** 将相对路径或协议相对地址解析为基于 [baseUrl] 的绝对 URL */
    fun resolve(baseUrl: String, pathOrUrl: String): String {
        val raw = pathOrUrl.trim()
        if (raw.isBlank()) return ""
        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            return raw
        }
        val cleanBase = baseUrl.trimEnd('/')
        if (raw.startsWith("//")) {
            val scheme = runCatching { URI(cleanBase).scheme }.getOrNull() ?: "https"
            return "$scheme:$raw"
        }
        return if (raw.startsWith("/")) "$cleanBase$raw" else "$cleanBase/$raw"
    }
}
