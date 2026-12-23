package com.av123.video.ui.screens.detail

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.av123.video.BuildConfig
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.diagnostics.DiagnosticStage
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.Video
import com.av123.video.data.source.HostAllowlist
import com.av123.video.ui.util.AppLog
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val M3U8_TAG = "M3U8Interceptor"
private const val WEB_MESSAGE_OBJECT = "M3U8Bridge"
private const val PAUSE_AFTER_CAPTURE_MS = 3_000L
private const val FALLBACK_DELAY_MS = 12_000L
private const val FAIL_AFTER_FALLBACK_MS = 12_000L

private const val PAUSE_VIDEO_JS = """
(function() {
  document.querySelectorAll('video').forEach(function(v) {
    try { v.muted = true; v.pause && v.pause(); } catch (e) {}
  });
})();
"""

private const val M3U8_HOOK_JS = """
(function() {
  if (window.__m3u8HookInstalled) return;
  window.__m3u8HookInstalled = true;
  function abs(u) {
    try { return new URL(u, location.href).href; } catch (e) { return u; }
  }
  function report(src, text, requestUrl) {
    try {
      if (!text) return;
      var s = String(text).replace(/\\\//g, '/').replace(/\\u0026/gi, '&');
      if (s.trim().indexOf('#EXTM3U') === 0) {
        var playlistUrl = requestUrl ? abs(requestUrl) : '';
        if (playlistUrl) {
          try {
            if (window.M3U8Bridge && window.M3U8Bridge.postMessage) {
              window.M3U8Bridge.postMessage(JSON.stringify({
                url: playlistUrl,
                source: src,
                requestUrl: playlistUrl,
                page: location.href,
                playlist: true
              }));
            }
          } catch (e) {}
        }
        return;
      }
      var re = /https?:[^\s"'<>()\\]*?\.m3u8[^\s"'<>()\\]*/gi;
      var m;
      while ((m = re.exec(s)) !== null) {
        var u = abs(m[0]);
        try {
          if (window.M3U8Bridge && window.M3U8Bridge.postMessage) {
            window.M3U8Bridge.postMessage(JSON.stringify({
              url: u,
              source: src,
              requestUrl: requestUrl ? abs(requestUrl) : '',
              page: location.href
            }));
          }
        } catch (e) {}
        console.log('[M3U8-JS] ' + src + ': ' + u);
      }
    } catch (e) {}
  }
  var origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url) {
    this.__m3u8Url = url;
    report('xhr-url', url, url);
    return origOpen.apply(this, arguments);
  };
  var origSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function() {
    var xhr = this;
    this.addEventListener('readystatechange', function() {
      if (xhr.readyState === 4) {
        report('xhr-resp(' + xhr.__m3u8Url + ')', xhr.responseText, xhr.__m3u8Url);
      }
    });
    return origSend.apply(this, arguments);
  };
  var origFetch = window.fetch;
  if (origFetch) {
    window.fetch = function() {
      var reqUrl = arguments[0] && (arguments[0].url || arguments[0]);
      report('fetch-url', reqUrl, reqUrl);
      return origFetch.apply(this, arguments).then(function(resp) {
        try {
          resp.clone().text().then(function(t) {
            report('fetch-resp(' + reqUrl + ')', t, reqUrl);
          });
        } catch (e) {}
        return resp;
      });
    };
  }
  function scanHtml() {
    report('html', document.documentElement ? document.documentElement.innerHTML : '', location.href);
  }
  scanHtml();
  setTimeout(scanHtml, 1500);
  setTimeout(scanHtml, 4000);
  setTimeout(scanHtml, 8000);
})();
"""

private val STRIP_REQUEST_HEADERS = setOf(
    "range", "accept-encoding", "connection", "content-length", "host"
)
private val M3U8_URL_REGEX = Regex("""https?://[^\s"'<>()\\]+""")
private val RESP_SOURCE_URL_REGEX = Regex("""^(?:xhr|fetch)-resp\((https?://.+)\)$""")

/** 销毁前替换用的安全空客户端：必须自行处理渲染进程崩溃，避免销毁阶段触发应用崩溃 */
private val NOOP_WEB_VIEW_CLIENT = object : WebViewClient() {
    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean = true
}

/**
 * P3.1 播放抓流服务：拥有无头 WebView 与完整状态机，Composable 只负责
 * 在进入/离开详情或重试时调用 [start] / [dispose]，不再持有任何 WebView 逻辑。
 */
@SuppressLint("SetJavaScriptEnabled")
internal class PlaybackResolver(
    private val context: Context,
    private val video: Video,
    private val epoch: Int,
    private val onCaptured: (url: String, headers: Map<String, String>, epoch: Int) -> Unit,
    private val onFailed: (entry: DiagnosticLogEntry?, epoch: Int) -> Unit,
    private val allowlist: HostAllowlist,
    private val targetUrl: String? = null,
    private val sendSiteReferer: Boolean = true
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private var webView: WebView? = null
    private var webMessageSupported = false

    private val embedUrl = video.embedUrl
    private val detailUrl = video.sourcePageUrl
    private val primaryUrl = targetUrl?.takeIf { it.isNotBlank() }
        ?: embedUrl.ifBlank { detailUrl }
    private val allowDetailFallback = targetUrl == null
    private val allowedOrigins = listOf(primaryUrl, detailUrl)
        .mapNotNull { originOf(it) }
        .filter { allowlist.isAllowedNavigation(it) }
        .toSet()

    @Volatile
    private var lastHttpStatus: Int? = null
    @Volatile
    private var lastHttpErrorUrl: String = ""
    @Volatile
    private var lastNetworkErrorDetail: String = ""
    private val pageTrace = Collections.synchronizedList(mutableListOf<String>())

    fun start() {
        if (!started.compareAndSet(false, true)) return
        if (primaryUrl.isBlank()) {
            AppLog.w(M3U8_TAG, "抓流目标地址为空，无法解析: video=${video.id}")
            val entry = DiagnosticLogStore.record(
                stage = DiagnosticStage.PLAYBACK_WEBVIEW_CAPTURE,
                summary = "抓流目标地址为空，无法解析",
                siteId = video.siteId,
                videoId = video.id,
                pageUrl = detailUrl
            )
            onFailed(entry, epoch)
            return
        }
        val primaryAllowed = if (targetUrl != null) {
            allowlist.isAllowedEmbedOrMedia(primaryUrl)
        } else {
            allowlist.isAllowedEmbed(primaryUrl)
        }
        if (!primaryAllowed) {
            AppLog.w(M3U8_TAG, "抓流目标不在白名单: $primaryUrl")
            val entry = DiagnosticLogStore.record(
                stage = DiagnosticStage.PLAYBACK_WEBVIEW_CAPTURE,
                summary = "抓流目标域名不在站点白名单内",
                siteId = video.siteId,
                videoId = video.id,
                requestUrl = primaryUrl,
                pageUrl = detailUrl
            )
            onFailed(entry, epoch)
            return
        }
        DiagnosticsMetrics.recordCaptureAttempt()

        val seenM3U8 = Collections.synchronizedSet(HashSet<String>())
        val captured = AtomicBoolean(false)
        val pauseScheduled = AtomicBoolean(false)
        val reported = AtomicBoolean(false)
        val fallbackDone = AtomicBoolean(false)
        val failureReported = AtomicBoolean(false)

        fun postCallback(block: () -> Unit) {
            mainHandler.post { if (!disposed.get()) block() }
        }

        fun reportFailed(reason: String) {
            if (!captured.get() && failureReported.compareAndSet(false, true)) {
                AppLog.w(M3U8_TAG, "播放地址解析失败: $reason")
                val detailedSummary = buildString {
                    append(reason)
                    if (lastNetworkErrorDetail.isNotBlank() && !reason.contains(lastNetworkErrorDetail)) {
                        append("（$lastNetworkErrorDetail）")
                    } else if (lastHttpStatus != null) {
                        append("（HTTP $lastHttpStatus）")
                    }
                }
                val entry = DiagnosticLogStore.record(
                    stage = DiagnosticStage.PLAYBACK_WEBVIEW_CAPTURE,
                    summary = detailedSummary,
                    siteId = video.siteId,
                    videoId = video.id,
                    requestUrl = lastHttpErrorUrl.ifBlank { primaryUrl },
                    pageUrl = detailUrl,
                    httpCode = lastHttpStatus,
                    responseSnippet = pageTrace.joinToString("\n")
                )
                postCallback { onFailed(entry, epoch) }
            }
        }

        val userAgent = WebSettings.getDefaultUserAgent(context)
        webMessageSupported =
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

        val view = WebView(context).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                hardenForHeadlessWebView()
            }
            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

            fun markCaptured() {
                if (captured.compareAndSet(false, true) &&
                    pauseScheduled.compareAndSet(false, true)
                ) {
                    DiagnosticsMetrics.recordCaptureSuccess()
                    mainHandler.postDelayed({
                        if (disposed.get()) return@postDelayed
                        AppLog.d(M3U8_TAG, "已抓到 m3u8，暂停隐藏播放页的自动播放")
                        evaluateJavascript(PAUSE_VIDEO_JS, null)
                    }, PAUSE_AFTER_CAPTURE_MS)
                }
            }

            fun trustedRequestOrigin(request: WebResourceRequest?): String? {
                val headers = request?.requestHeaders ?: return null
                return listOf("Referer", "Origin")
                    .mapNotNull { name ->
                        headers.entries.firstOrNull {
                            it.key.equals(name, ignoreCase = true)
                        }?.value
                    }
                    .mapNotNull(::originOf)
                    .firstOrNull { allowlist.isAllowedEmbed(it) }
            }

            fun reportCapturedFromJs(
                url: String,
                source: String,
                trustedPageOrigin: String?,
                requestUrl: String = "",
                attachCookie: Boolean = false
            ) {
                val message = CapturedMediaMessage(
                    url = url,
                    source = source,
                    requestUrl = requestUrl
                )
                if (!isAllowedCapturedMedia(allowlist, message, trustedPageOrigin)) {
                    AppLog.w(
                        M3U8_TAG,
                        "忽略非媒体白名单地址或不可信来源: $url " +
                            "(source=${source.ifBlank { "legacy" }})"
                    )
                    return
                }
                if (!allowlist.isAllowedConfiguredMedia(url)) {
                    AppLog.i(M3U8_TAG, "来源信任放行动态媒体 host: $url (source=$source)")
                }
                if (!reported.compareAndSet(false, true)) return
                markCaptured()
                val capturedHeaders = buildCapturedHeaders(userAgent, null).toMutableMap()
                if (attachCookie) {
                    val cookie = runCatching { CookieManager.getInstance().getCookie(url) }
                        .getOrNull()
                        .orEmpty()
                    if (cookie.isNotBlank()) {
                        capturedHeaders["Cookie"] = cookie
                    }
                }
                AppLog.i(
                    M3U8_TAG,
                    "JS hook 抓到的播放地址回调 Media3/ExoPlayer: $url\n请求头: $capturedHeaders"
                )
                postCallback { onCaptured(url, capturedHeaders, epoch) }
            }

            fun fallbackToDetailPage(reason: String) {
                if (captured.get()) return
                val canFallback = allowDetailFallback &&
                    embedUrl.isNotBlank() &&
                    detailUrl.isNotBlank() &&
                    detailUrl != embedUrl &&
                    allowlist.isAllowedEmbed(detailUrl)
                if (canFallback && fallbackDone.compareAndSet(false, true)) {
                    AppLog.w(M3U8_TAG, "$reason，回退加载详情页整页: $detailUrl")
                    loadUrl(detailUrl)
                } else if (!canFallback || fallbackDone.get()) {
                    reportFailed(reason)
                }
            }

            if (webMessageSupported && allowedOrigins.isNotEmpty()) {
                WebViewCompat.addWebMessageListener(
                    this,
                    WEB_MESSAGE_OBJECT,
                    allowedOrigins,
                    object : WebViewCompat.WebMessageListener {
                        override fun onPostMessage(
                            webView: WebView,
                            message: WebMessageCompat,
                            sourceOrigin: Uri,
                            isMainFrame: Boolean,
                            replyProxy: JavaScriptReplyProxy
                        ) {
                            if (!isMainFrame) return
                            val payload = parseCapturedMediaMessage(message.data) ?: return
                            if (!payload.url.contains(".m3u8", ignoreCase = true) && !payload.playlist) return
                            val pageOrigin = sourceOrigin.toString()
                            AppLog.d(
                                M3U8_TAG,
                                "WebMessage 收到播放地址: ${payload.url} " +
                                    "(source=${payload.source.ifBlank { "legacy" }})"
                            )
                            postCallback {
                                reportCapturedFromJs(
                                    url = payload.url,
                                    source = payload.source,
                                    trustedPageOrigin = pageOrigin,
                                    requestUrl = payload.requestUrl,
                                    attachCookie = payload.playlist
                                )
                            }
                        }
                    }
                )
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                    val msg = consoleMessage.message()
                    if (msg.contains("[M3U8-JS]")) {
                        AppLog.i(M3U8_TAG, "===== JS hook 发现 m3u8 =====\n$msg")
                        if (!webMessageSupported) {
                            val m3u8Url = M3U8_URL_REGEX
                                .findAll(msg)
                                .map { it.value }
                                .firstOrNull { it.contains(".m3u8", ignoreCase = true) }
                            if (m3u8Url != null) {
                                val source = msg.removePrefix("[M3U8-JS]")
                                    .trim()
                                    .substringBefore(": ")
                                    .trim()
                                val requestUrl = RESP_SOURCE_URL_REGEX
                                    .find(source)?.groupValues?.get(1).orEmpty()
                                reportCapturedFromJs(
                                    url = m3u8Url,
                                    source = source,
                                    trustedPageOrigin = consoleMessage.sourceId()
                                        ?.let(::originOf),
                                    requestUrl = requestUrl
                                )
                            }
                        }
                    } else {
                        AppLog.d(
                            M3U8_TAG,
                            "[console] $msg @${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}"
                        )
                    }
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    AppLog.w(M3U8_TAG, "WebView 渲染进程异常退出，降级为解析失败")
                    reportFailed("WebView 渲染进程异常退出")
                    // 先让 reportFailed 的失败回调入队，再销毁 WebView，避免回调被清理掉
                    mainHandler.post { dispose() }
                    return true
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    if (request?.isForMainFrame != true) return false
                    val url = request.url.toString()
                    if (!allowlist.isAllowedNavigation(url)) {
                        AppLog.w(M3U8_TAG, "阻止跳转到非白名单页面: $url")
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    AppLog.d(M3U8_TAG, "页面开始加载: $url")
                    view?.evaluateJavascript(M3U8_HOOK_JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    AppLog.d(M3U8_TAG, "页面加载完成: $url")
                    view?.evaluateJavascript(M3U8_HOOK_JS, null)
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    val status = errorResponse?.statusCode
                    val reqUrl = request?.url?.toString().orEmpty()
                    if (status != null && (request?.isForMainFrame == true || reqUrl.contains(".m3u8", ignoreCase = true))) {
                        lastHttpStatus = status
                        lastHttpErrorUrl = reqUrl
                    }
                    if (pageTrace.size < 12) {
                        pageTrace.add("HTTP $status ${errorResponse?.reasonPhrase.orEmpty()} -> $reqUrl")
                    }
                    AppLog.w(
                        M3U8_TAG,
                        "HTTP $status ${errorResponse?.reasonPhrase} -> $reqUrl"
                    )
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    lastNetworkErrorDetail = "SSL 校验失败 (${error?.primaryError})"
                    lastHttpErrorUrl = error?.url.orEmpty()
                    if (pageTrace.size < 12) {
                        pageTrace.add("SSL error=${error?.primaryError} -> ${error?.url}")
                    }
                    AppLog.w(M3U8_TAG, "SSL 校验失败，拒绝加载: ${error?.url}")
                    handler?.cancel()
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        val desc = "${error?.errorCode} ${error?.description}".trim()
                        lastNetworkErrorDetail = desc
                        lastHttpErrorUrl = request.url.toString()
                        if (pageTrace.size < 12) {
                            pageTrace.add("MainFrameError $desc -> ${request.url}")
                        }
                        AppLog.w(
                            M3U8_TAG,
                            "主帧加载失败: $desc -> ${request.url}"
                        )
                        fallbackToDetailPage("播放页主帧加载失败(${error?.description})")
                    }
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val url = request?.url?.toString().orEmpty()
                    if (url.contains(".m3u8", ignoreCase = true) &&
                        allowlist.isAllowedMedia(url, trustedRequestOrigin(request)) &&
                        seenM3U8.add(url)
                    ) {
                        markCaptured()
                        AppLog.i(M3U8_TAG, "===== 拦截到 m3u8 播放链接 =====\n$url")
                        if (reported.compareAndSet(false, true)) {
                            val capturedHeaders = buildCapturedHeaders(userAgent, request?.requestHeaders)
                            AppLog.i(M3U8_TAG, "播放地址回调 Media3/ExoPlayer，请求头: $capturedHeaders")
                            postCallback { onCaptured(url, capturedHeaders, epoch) }
                        }
                    }
                    return null
                }
            }

            val headers = mutableMapOf<String, String>()
            if (sendSiteReferer && detailUrl.isNotBlank() && primaryUrl != detailUrl) {
                headers["Referer"] = detailUrl
            }
            val targetDesc = if (allowDetailFallback) "首集" else "选集直连(禁回退)"
            AppLog.i(
                M3U8_TAG,
                "启动 m3u8 拦截：video=${video.id} epoch=$epoch 模式=$targetDesc\n目标页: $primaryUrl"
            )
            loadUrl(primaryUrl, headers)

            val canFallback = allowDetailFallback &&
                embedUrl.isNotBlank() &&
                detailUrl.isNotBlank() &&
                detailUrl != embedUrl
            if (canFallback) {
                mainHandler.postDelayed({
                    if (!captured.get()) {
                        fallbackToDetailPage("嵌入页 ${FALLBACK_DELAY_MS}ms 内未抓到 m3u8")
                    }
                }, FALLBACK_DELAY_MS)
            }

            val failAt = if (canFallback) FALLBACK_DELAY_MS + FAIL_AFTER_FALLBACK_MS
            else FAIL_AFTER_FALLBACK_MS
            mainHandler.postDelayed({
                if (!captured.get()) {
                    reportFailed("超时未拦截到 m3u8（嵌入页与详情页均已尝试）")
                }
            }, failAt)
        }
        webView = view
    }

    private fun buildCapturedHeaders(
        userAgent: String,
        rawRequestHeaders: Map<String, String>?
    ): Map<String, String> = buildMap {
        rawRequestHeaders?.forEach { (k, v) ->
            val lower = k.lowercase(Locale.ROOT)
            val skipReferer = !sendSiteReferer && (lower == "referer" || lower == "origin")
            if (lower !in STRIP_REQUEST_HEADERS && !skipReferer) put(k, v)
        }
        if (sendSiteReferer && primaryUrl.isNotBlank()) {
            if (keys.none { it.equals("Referer", ignoreCase = true) }) {
                put("Referer", primaryUrl)
            }
            if (keys.none { it.equals("Origin", ignoreCase = true) }) {
                originOf(primaryUrl)?.let { put("Origin", it) }
            }
        }
        put("User-Agent", userAgent)
    }

    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        mainHandler.removeCallbacksAndMessages(null)
        webView?.let { view ->
            if (webMessageSupported) {
                runCatching { WebViewCompat.removeWebMessageListener(view, WEB_MESSAGE_OBJECT) }
            }
            view.stopLoading()
            view.onPause()
            view.webChromeClient = null
            view.webViewClient = NOOP_WEB_VIEW_CLIENT
            view.destroy()
        }
        webView = null
    }
}
