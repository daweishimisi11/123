# 模块 05：跨站增强与 TPDB（crosssite / tpdb / DetailCrossSiteEnricher）审查报告

- 审查方式：子代理静态代码审查 + 主代理逐条源码与协程取消状态机复核
- 最终统计：**P0 = 0，P1 = 0，P2 = 2**

> 主代理复核修订说明：子代理原始报告为 `P1=1, P2=1`。经主代理回读调用链（第 110–147、190–225 行）核验，`M05-01` 的 `catch(Throwable)` 吞异常代码属实，但原报告“取消后继续后续循环、DAO 持久化与 `onBatchReady` 回调”的后果链路不成立，**由 P1 降级为 P2**（修订依据见该条「主代理复核说明」），故不进入 `FIX_QUEUE.json`（队列仅含复核通过的 P0/P1）。

## P0

无

## P1

无

## P2

### [M05-01] `WesternTpdbAutoEnricher` 捕获 `Throwable` 吞掉 `CancellationException`（由 P1 降级，已修正影响描述）
- **级别**：P2（结构化并发破坏 / 异常吞噬边界隐患；原为子代理自评 P1，主代理核验降级）
- **位置**：`app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt:207-208`（上层调用与守卫见 `:110-146`）
- **触发时序**：
  1. 调用 `enrichMissingCreators` 批量补全，`coroutineScope` 内通过 `uncachedChips.map { async { ... } }` 为所有未缓存创作者并行启动子协程（第 110–144 行，非串行循环），子协程在 `executeWithBackoff` 内挂起调用 `searcher`（第 197 行）。
  2. 取消信号触发时，`searcher` 抛出 `CancellationException`，被第 207 行 `catch (_: Throwable)` 捕获并返回 `null`，未重新抛出；同理若 `searcher` 内部抛出 `TimeoutCancellationException` 或其他非取消 `Error`（如 `OutOfMemoryError`），也一并被静默吞掉。
  3. **实际下游行为（主代理核实）**：`executeWithBackoff` 返回 `null` 后回到第 112–113 行，`?: return@async` 使该子协程**立即返回**，不会执行第 117–122 行的负/正缓存写入、`persistToWorkspaceOverrideDao` 和第 142 行的 `onBatchReady`；且外层 Job 已处于取消态，`coroutineScope` 的 `tasks.awaitAll()`（第 146 行）仍会抛出 `CancellationException` 阻断第 149–162 行的最终批次回调。
- **证据代码**（≤8 行）：
  ```kotlin
  val result = try {
      searcher(creatorName, token)
  } catch (rateLimited: TpdbApiException.RateLimited) { ... }
    catch (_: TpdbApiException.Unauthorized) {
      return null
  } catch (_: Throwable) { // 第 207-208 行：未重抛 CancellationException / Error
      return null
  }
  ```
- **主代理复核说明（降级原因）**：原 P1 描述称“取消后继续执行后续芯片循环、DAO 持久化及 `onBatchReady` 回调”，与第 113 行 `?: return@async` 提前返回及 kotlinx.coroutines 的 Job 取消状态机矛盾，属后果夸大。残留真实风险为违反结构化并发取消契约、混淆内部 `TimeoutCancellationException` 与普通业务失败语义、并吞噬 `OutOfMemoryError` 等致命 `Error`，定 P2 合适，不纳入高危修复队列。
- **最小侵入式修复建议**：在第 205 行前补 `catch (ce: CancellationException) { throw ce }`，并将最后的 `catch (_: Throwable)` 收窄为 `catch (_: Exception)`（避免吞噬 `OutOfMemoryError` 等 `Error`），与项目 `runCatchingCancellable` 语义保持一致。
- **现有测试覆盖**：`app/src/test/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricherTest.kt` 已核实存在 5 个用例（精确匹配与 429 降级退避、`computeBackoffMs`、缓存 TTL、性别分类），无取消异常传播断言。

### [M05-02] 触发 429 后 `forceSerial` 永久锁存且 `serialMutex` 锁内执行长退避 `delay`
- 级别：P2（边界隐患：降级状态不可恢复 + 锁内挂起导致整批补全串行饥饿）
- 位置：`app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt:177-186`（锁内执行 `runBlock`）与 `:199-203`（`forceSerial.set(true)` 及 `delayFn`）、`:212-214`
- 触发时序：
  1. 任一请求遇到 429 或 `rateLimitRemaining <= 阈值` 时执行 `forceSerial.set(true)`。主代理已 Grep 全文件确认 `forceSerial` 仅有 `AtomicBoolean(false)` 初值与两处 `set(true)`，**无任何复位为 `false` 的路径**，后续整个实例生命周期所有批次永久走串行分支。
  2. 串行分支 `serialMutex.withLock { runBlock() }` 把 `executeWithBackoff` 整体包在锁内；重试遇到 429 时在**持有 `serialMutex`** 的情况下调用 `delayFn(waitMs)`（默认 5s/10s/20s）。
  3. 其余补全子协程全部阻塞在 `serialMutex` 门外（注意外层 `parallelSemaphore` 许可已在串行分支绕开，或嵌套 `withPermit` 内持信号量再进 `serialMutex`），单创作者多次 429 可将整批补全拖延至数十秒以上。
- 证据代码（≤8 行）：
  ```kotlin
  return if (forceSerial.get()) {
      serialMutex.withLock { runBlock() }
  } else {
      parallelSemaphore.withPermit {
          if (forceSerial.get()) serialMutex.withLock { runBlock() } else runBlock()
      }
  }
  // executeWithBackoff: forceSerial.set(true); ...; delayFn(waitMs); continue
  ```
- 最小侵入式修复建议：缩小 `serialMutex` 粒度至单次 `searcher` 请求，将退避 `delayFn` 放到锁外执行；在请求成功且配额恢复或批次作用域结束时复位 `forceSerial`（或将降级标记收敛到单次 `enrichMissingCreators` 调用内局部变量，而非实例级永久字段）。
- 现有测试覆盖：部分覆盖。`WesternTpdbAutoEnricherTest.kt` 的 `enrichMissingCreators matches exact names, backs off on 429, and drops to serial on low remaining` 仅断言降级与退避结果，未验证并发恢复与锁外退避。

## 已核实防护点（非缺陷）
- `CrossSiteRateLimiter.singleFlight`：完成前先摘除 `inFlight` 再唤醒等待方，`job.invokeOnCompletion` 兜底 scope 预取消永久挂起，已有 `CrossSiteRateLimiterTest` 覆盖。
- `PeerDetailFetchCoordinator`、`CrossSiteCoverResolver`、`CrossSiteVersionResolver`、`CrossSiteActressResolver` 均显式 rethrow `CancellationException`。
- `TpdbClient` 显式重抛 `CancellationException` 并映射网络异常，复用全局 `HttpClient`，Token 为空直接返回。
- `WesternTpdbCacheStore` 读写 `@Synchronized`、JSON 解析有异常兜底。
