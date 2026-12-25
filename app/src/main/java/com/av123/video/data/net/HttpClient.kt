package com.av123.video.data.net

import android.content.Context
import android.webkit.WebSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

/** 拿到响应但状态码非 2xx/3xx 时抛出，供 [AppError] 归类为站点侧错误 */
class HttpStatusException(
    val code: Int,
    val url: String = "",
    val responseSnippet: String = ""
) : IOException("HTTP $code")

/** HTTP 请求在重试耗尽后仍因底层 IO 失败，保留目标 [url] 供诊断日志排查 */
class HttpRequestException(
    val url: String,
    override val cause: IOException
) : IOException(cause.message ?: "网络请求失败", cause)

/** 响应体超过大小上限：非网络问题、重试无意义，单独归类供 UI 给出不劝重试的文案 */
class ResponseTooLargeException : IOException("响应体超过大小上限")

/** 一次 HTTP 调用的结果；4xx/5xx 不抛异常，由调用方决定语义（如站点探测） */
data class HttpResponse(
    val code: Int,
    val body: String,
    /** 响应头（保留原始大小写）；远程配置用 ETag 做条件请求 */
    val headers: Map<String, String> = emptyMap(),
    /** OkHttp 自动跟随重定向后的最终落地 URL */
    val finalUrl: String = "",
    /** 响应携带的全部 Set-Cookie 原始值（同名多 Cookie 时避免被 Map 去重） */
    val setCookies: List<String> = emptyList()
)

/** 一次返回原始字节的 HTTP 调用结果（用于需要自行解密/解析二进制响应体的接口） */
data class HttpBinaryResponse(
    val code: Int,
    val body: ByteArray,
    val contentType: String = "",
    val headers: Map<String, String> = emptyMap(),
    val finalUrl: String = "",
    val setCookies: List<String> = emptyList()
)

/** 成功 GET 的响应体与最终落地 URL（重定向检测用） */
data class HttpStringResult(
    val body: String,
    val finalUrl: String
)

/**
 * 应用统一网络层：
 * - 全 App 共享同一个 [OkHttpClient]（连接池/线程池复用），网页抓取、站点探测、
 *   Coil 图片加载均经此出口；
 * - 统一 UA / Accept-Language、合理的连接与读取超时、gzip（OkHttp 默认透明处理）；
 * - 网络错误（DNS、连接重置、读超时等可恢复 IO 异常）与 HTTP 429/5xx 自动重试
 *   至多 [MAX_ATTEMPTS] 次，指数退避 + 抖动；其余 4xx 不重试（重试无意义）。
 *
 * Jsoup 仅保留 HTML 解析职责（Jsoup.parse），不再由它发起连接。
 */
object HttpClient {

    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private const val UA_PREFS_NAME = "http_client_prefs"
    private const val KEY_CACHED_USER_AGENT = "cached_user_agent"
    private const val KEY_CACHED_USER_AGENT_AT_MS = "cached_user_agent_at_ms"
    internal const val USER_AGENT_CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000

    @Volatile
    private var runtimeUserAgent: String? = null

    /**
     * 当前生效的默认 User-Agent：优先使用启动时从系统 WebView 读取并缓存的真实 UA，
     * 使 OkHttp 与 WebView 保持完全一致（避免硬编码过时版本号及 Cookie/UA 不匹配）；
     * 未初始化或读取失败且无历史缓存时回退 [DEFAULT_USER_AGENT]。
     */
    val defaultUserAgent: String
        get() = runtimeUserAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT

    /**
     * 初始化本机默认 UA：优先复用 7 天内有效的本地缓存（跳过 WebView 调用，减少冷启动开销）；
     * 缓存缺失或过期时再调用 `WebSettings.getDefaultUserAgent(context)` 刷新并落盘；
     * 若刷新失败则保留此前缓存的真实 UA，无历史缓存时回退 [DEFAULT_USER_AGENT]。
     */
    fun initUserAgent(context: Context) {
        val prefs = runCatching {
            context.applicationContext.getSharedPreferences(UA_PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()
        val cachedUa = prefs?.getString(KEY_CACHED_USER_AGENT, null)?.trim()?.takeIf { it.isNotEmpty() }
        val cachedAtMs = prefs?.getLong(KEY_CACHED_USER_AGENT_AT_MS, 0L) ?: 0L
        if (cachedUa != null) {
            runtimeUserAgent = cachedUa
        }

        val nowMs = System.currentTimeMillis()
        if (!shouldRefreshCachedUserAgent(cachedUa, cachedAtMs, nowMs)) {
            return
        }

        val freshUa = runCatching { WebSettings.getDefaultUserAgent(context) }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (freshUa != null) {
            runtimeUserAgent = freshUa
            prefs?.edit()
                ?.putString(KEY_CACHED_USER_AGENT, freshUa)
                ?.putLong(KEY_CACHED_USER_AGENT_AT_MS, nowMs)
                ?.apply()
        }
    }

    /** 判断本地缓存的系统 UA 是否需要重新读取（无缓存、超期或系统时间回拨时刷新） */
    internal fun shouldRefreshCachedUserAgent(
        cachedUa: String?,
        cachedAtMs: Long,
        nowMs: Long,
        ttlMs: Long = USER_AGENT_CACHE_TTL_MS
    ): Boolean {
        if (cachedUa.isNullOrBlank()) return true
        val elapsedMs = nowMs - cachedAtMs
        return elapsedMs < 0L || elapsedMs >= ttlMs
    }

    /** 网络错误最大尝试次数（首请求 + 2 次重试） */
    const val MAX_ATTEMPTS = 3

    /** 首次重试前等待基数，后续按次数倍增（400–600ms / 800–1200ms，含抖动） */
    const val RETRY_BACKOFF_BASE_MS = 400L

    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 20_000L
    private const val CALL_TIMEOUT_MS = 30_000L

    /** 单次响应体上限：异常大页面/错误页不应占满内存 */
    internal const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024

    /** Retry-After 上限：避免被站点要求超长等待 */
    internal const val MAX_RETRY_AFTER_MS = 5_000L

    /**
     * 可选域名请求头路由器：由 [com.av123.video.data.source.SiteRegistry] 在应用启动时注入，
     * 按目标 URL 域名决定是否注入站点 Referer/Origin；`ltxjav.com` 等无防盗链站点不注入多余干扰头。
     */
    @Volatile
    internal var siteHeaderRouter: ((url: String) -> Map<String, String>)? = null

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        // 系统级连接失败恢复（切网、连接复用 socket 失效等）
        .retryOnConnectionFailure(true)
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .addInterceptor { chain ->
            // 统一浏览器口径请求头；调用方已设置的头优先（如各站点自定义 UA）
            val original = chain.request()
            val builder = original.newBuilder()
            val routed = siteHeaderRouter?.invoke(original.url.toString()).orEmpty()
            if (original.header("User-Agent") == null) {
                builder.header("User-Agent", routed["User-Agent"] ?: defaultUserAgent)
            }
            if (original.header("Accept-Language") == null) {
                builder.header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            }
            routed.forEach { (key, value) ->
                if (!key.equals("User-Agent", ignoreCase = true) &&
                    !key.equals("Accept-Language", ignoreCase = true) &&
                    value.isNotBlank() &&
                    original.header(key) == null
                ) {
                    builder.header(key, value)
                }
            }
            chain.proceed(builder.build())
        }
        .build()

    /**
     * 发起 GET 并返回原始响应（不校验状态码）。网络错误抛 [IOException]；
     * 已拿到响应（含 4xx/5xx）即返回。瞬时 IO 错误与 429/5xx 自动重试。
     * 阻塞式 OkHttp 调用放在 [Dispatchers.IO]，重试等待使用可取消的 [delay]。
     *
     * @param timeoutMs 单次读取/连接超时覆盖值（站点选择器可自定义），null 用默认
     */
    suspend fun execute(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int? = null,
        /**
         * 可选事件监听工厂（网络诊断采集分段耗时时传入）；默认 null，
         * 既有抓取/图片等调用路径零改动。非 null 时走 per-call newBuilder，
         * 仍共享主 client 的连接池与 Dispatcher。
         */
        eventListenerFactory: EventListener.Factory? = null,
        /**
         * 诊断探测专用：不复用连接（空连接池 + HTTP/1.1），保证每轮都真的走
         * DNS → TCP → TLS。默认 false，其它调用路径不受影响。
         */
        freshConnection: Boolean = false
    ): HttpResponse = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder().url(url).get()
        headers.forEach { (key, value) -> requestBuilder.header(key, value) }
        val request = requestBuilder.build()

        // per-call 超时覆盖 / EventListener：newBuilder 共享连接池与 Dispatcher，成本很低
        val needsCustomClient = timeoutMs != null || eventListenerFactory != null ||
            freshConnection
        val httpClient = if (needsCustomClient) {
            client.newBuilder().apply {
                if (timeoutMs != null) {
                    connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                    readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                    callTimeout((timeoutMs * 2L), TimeUnit.MILLISECONDS)
                }
                if (eventListenerFactory != null) {
                    eventListenerFactory(eventListenerFactory)
                }
                if (freshConnection) {
                    // 空池 + 关掉失败重连换连接：每次都重新建连
                    connectionPool(ConnectionPool(0, 1, TimeUnit.NANOSECONDS))
                    protocols(listOf(Protocol.HTTP_1_1))
                    retryOnConnectionFailure(false)
                }
            }.build()
        } else {
            client
        }

        var lastError: IOException? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            currentCoroutineContext().ensureActive()

            val response = try {
                httpClient.newCall(request).awaitResponse()
            } catch (e: IOException) {
                lastError = e
                if (attempt < MAX_ATTEMPTS - 1) delay(retryDelayMs(attempt))
                continue
            }

            // 429/5xx 有限重试：丢弃本次响应体，退避后再试
            if (isRetryableStatus(response.code) && attempt < MAX_ATTEMPTS - 1) {
                val retryAfter = retryAfterDelayMs(response.header("Retry-After"))
                response.close()
                delay(retryAfter ?: retryDelayMs(attempt))
                continue
            }

            return@withContext response.use { r -> r.toHttpResponse() }
        }
        val error = lastError ?: IOException("网络请求失败")
        throw HttpRequestException(url, error)
    }

    /**
     * 发起单次 JSON POST 并返回原始响应（不校验状态码，不自动重试）。
     *
     * 不重试是有意设计：用于 LTX 取流令牌等一次性接口，服务端可能已消费令牌，
     * 盲目重试会得到空响应；失败由上层重新获取页面令牌后再试。
     */
    suspend fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap()
    ): HttpResponse = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
        headers.forEach { (key, value) -> requestBuilder.header(key, value) }
        client.newCall(requestBuilder.build()).awaitResponse().use { r -> r.toHttpResponse() }
    }

    /**
     * 发起单次 JSON POST 并返回原始字节响应（不校验状态码，不自动重试）。
     * 用于 LTX 新版加密取流令牌接口（`Content-Type: application/octet-stream`）。
     */
    suspend fun postJsonBytes(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap()
    ): HttpBinaryResponse = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
        headers.forEach { (key, value) -> requestBuilder.header(key, value) }
        client.newCall(requestBuilder.build()).awaitResponse().use { r ->
            val responseHeaders = buildMap {
                r.headers.names().forEach { name ->
                    put(name, r.header(name).orEmpty())
                }
            }
            HttpBinaryResponse(
                code = r.code,
                body = readBodyBytesCapped(r.body),
                contentType = r.body.contentType()?.toString().orEmpty(),
                headers = responseHeaders,
                finalUrl = r.request.url.toString(),
                setCookies = r.headers.values("Set-Cookie")
            )
        }
    }

    private fun Response.toHttpResponse(): HttpResponse {
        val responseHeaders = buildMap {
            headers.names().forEach { name ->
                put(name, header(name).orEmpty())
            }
        }
        return HttpResponse(
            code = code,
            body = readBodyCapped(body),
            headers = responseHeaders,
            finalUrl = request.url.toString(),
            setCookies = headers.values("Set-Cookie")
        )
    }

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private fun readBodyBytesCapped(body: ResponseBody?): ByteArray {
        if (body == null) return ByteArray(0)
        if (body.contentLength() > MAX_RESPONSE_BYTES) {
            throw ResponseTooLargeException()
        }
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_RESPONSE_BYTES) {
                    throw ResponseTooLargeException()
                }
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    private fun readBodyCapped(body: ResponseBody?): String {
        if (body == null) return ""
        // 尊重 Content-Type 声明的字符集，未声明时回退 UTF-8：网页常为 UTF-8，
        // 但换站（GBK 等）时固定按 UTF-8 解码会让标题/分类乱码，且 meta charset 也救不回。
        val charset = body.contentType()?.charset() ?: Charsets.UTF_8
        return String(readBodyBytesCapped(body), charset)
    }

    /** 仅解析秒数形式；超过 [MAX_RETRY_AFTER_MS] 按上限等待 */
    internal fun retryAfterDelayMs(header: String?): Long? =
        header?.trim()
            ?.toLongOrNull()
            ?.takeIf { it >= 0 }
            ?.let { (it * 1000L).coerceAtMost(MAX_RETRY_AFTER_MS) }

    /**
     * 期望成功（2xx/3xx）响应的 GET：返回响应体文本；
     * 状态码为 4xx/5xx 时抛 [HttpStatusException]，供错误归一化分类。
     */
    suspend fun getString(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int? = null
    ): String = getStringWithFinalUrl(url, headers, timeoutMs).body

    /** 同 [getString]，额外透出重定向后的最终落地 URL */
    suspend fun getStringWithFinalUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int? = null
    ): HttpStringResult {
        val response = execute(url, headers, timeoutMs)
        if (response.code !in 200..399) {
            throw HttpStatusException(
                code = response.code,
                url = url,
                responseSnippet = response.body.trim().take(400)
            )
        }
        return HttpStringResult(
            body = response.body,
            finalUrl = response.finalUrl.ifBlank { url }
        )
    }

    /** 429 与 5xx 可重试；其余 4xx（鉴权/不存在等）重试无意义 */
    internal fun isRetryableStatus(code: Int): Boolean =
        code == 429 || code in 500..599

    /** 指数退避 + 抖动：400–600ms、800–1200ms */
    internal fun retryDelayMs(attempt: Int): Long {
        val base = RETRY_BACKOFF_BASE_MS shl attempt
        return base + Random.nextLong(0L, base / 2 + 1L)
    }
}

/** 挂起等待 OkHttp [Call] 响应，并在协程取消时立即取消底层请求 */
internal suspend fun Call.awaitResponse(): Response =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, value, _ ->
                    runCatching { value.close() }
                }
            }

            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }
        })
    }
