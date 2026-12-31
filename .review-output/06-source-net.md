# 模块 06：源站解析与网络层审查报告

统计：P0 = 0，P1 = 0，P2 = 1

### [M06-01] `Retry-After` 秒数乘 1000 溢出为负数导致退避失效立即重试
- 级别：P2（边界隐患）
- 位置：`app/src/main/java/com/av123/video/data/net/HttpClient.kt:377`（调用点 `HttpClient.kt:269-271`）
- 触发时序：
  1. 目标源站或中间代理返回 HTTP 429/5xx，并携带超大秒数响应头 `Retry-After: 9223372036854776`（该值未超 Long 上限，`toLongOrNull()` 可解析且 `>= 0`）。
  2. `retryAfterDelayMs` 计算 `(it * 1000L)` 发生 Long 有符号溢出变为负数，`coerceAtMost(MAX_RETRY_AFTER_MS)` 对负数无效。
  3. `execute` 执行 `delay(retryAfter)` 时传入负值，kotlinx.coroutines 对 `<= 0` 立即返回，导致不等待直接重试，连续快速打满 3 次重试请求。
- 证据代码（≤8 行）：
  ```kotlin
  internal fun retryAfterDelayMs(header: String?): Long? =
      header?.trim()
          ?.toLongOrNull()
          ?.takeIf { it >= 0 }
          ?.let { (it * 1000L).coerceAtMost(MAX_RETRY_AFTER_MS) }
  // execute 内：
  val retryAfter = retryAfterDelayMs(response.header("Retry-After"))
  response.close()
  delay(retryAfter ?: retryDelayMs(attempt))
  ```
- 最小侵入式修复建议：乘法前先按 `MAX_RETRY_AFTER_MS / 1000L` 封顶秒数，即 `?.let { (it.coerceAtMost(MAX_RETRY_AFTER_MS / 1000L)) * 1000L }`，避免乘法溢出；并补一条超大 `Retry-After` 的单测断言结果等于 `MAX_RETRY_AFTER_MS`。
- 是否已有现有测试覆盖：已有 `app/src/test/java/com/av123/video/data/net/HttpClientTest.kt` 测试类，未确认包含该 Long 溢出边界用例（建议补测）。

## 已核实防护点（不误报）
1. **协程取消传播**：`HttpClient.kt:257` 每次重试前 `currentCoroutineContext().ensureActive()`；仅捕获 `IOException`（`CancellationException` 非其子类，不被吞）；`awaitResponse()`（`HttpClient.kt:425-440`）通过 `cont.invokeOnCancellation { cancel() }` 取消底层 OkHttp Call，`onFailure` 检查 `cont.isActive`，迟到响应在 `cont.resume` 回调中关闭。
2. **响应体与流安全**：`byteStream()` 均 `.use`，响应整体 `response.use`；`readBodyBytesCapped` 流式累计超过 `MAX_RESPONSE_BYTES` 即抛 `ResponseTooLargeException`，防 OOM；`getStringWithFinalUrl` 非 2xx/3xx 抛 `HttpStatusException` 并截断 snippet 至 400 字符。
3. **源站解析健壮性**：`data/source` 下无 `catch (Exception)` 吞取消问题（grep 0 命中），无裸 `!!`；数值解析统一用 `toIntOrNull()` 并做范围 `takeIf` 保护（如 `GuruParsers.kt` 分页/相关视频参数）；`GuruParsers.parseJsonLd`/`parseSearchSuggestions` 的 `runCatching` 为纯非挂起 JSON 解析兜底，不吞协程取消。
4. **`UpdateChecker.kt`**：网络重试显式 `catch (ce: CancellationException) { throw ce }` 后再 `catch (t: Throwable)`，且重试间隔 `delay(400)` 在 catch 块外抛出取消；`sufA!!/sufB!!` 前置 `when` 分支已穷尽 null 判断，无 NPE。
5. **网络诊断**：`DataSourceProbe.kt` 的挂起网络与解析调用均使用 `runCatchingCancellable`，仅非挂起 `URI` 解析与 `InetAddress.getAllByName` 使用普通 `runCatching`。
