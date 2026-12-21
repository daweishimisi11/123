package com.av123.video.data.crosssite

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * 跨站探测全局限流器与并发去重器：
 * - 并发上限默认为 2（避免与主站点常规列表请求抢占连接池）
 * - 令牌最小间隔约 350ms（~2.8 req/s，温和防限流）
 * - 相同 [key] 的并发探测复用同一后台任务，列表滚动取消单个协程不影响缓存落库
 *
 * 双轨过渡（P0 起）：
 * - [singleFlight]：仅做并发单飞合并（保留 scope.launch / inFlight 清理语义），不占并发许可、不取令牌；
 * - [pace]：每次实际 HTTP 请求调用（并发许可 + 最小间隔令牌）；
 * - 已迁移路径外层一律用 [singleFlight]、内部每个实际 HTTP 调用用 [pace]，
 *   严禁在 [pace] 内部再调用 [pace]/[dedup]，也严禁在带许可的旧 [dedup] 内部再调 [pace]（会嵌套许可死锁）；
 * - [dedup] 过渡保留给未迁移的存量调用点（如 CrossSiteActressResolver），等价于 `singleFlight { pace(block) }`。
 */
class CrossSiteRateLimiter(
    maxConcurrency: Int = 2,
    private val minIntervalMs: Long = 350L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    private val paceMutex = Mutex()
    private var nextAllowedAtMs: Long = 0L
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Any?>>()

    /**
     * 仅做并发单飞合并：相同 [key] 的并发调用共享同一后台任务结果。
     * 不占并发许可、不取令牌；供内部已接入 [pace] 的迁移路径作为外层使用。
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> singleFlight(key: String, block: suspend () -> T): T {
        while (true) {
            val existing = inFlight[key]
            if (existing != null) {
                return existing.await() as T
            }
            val created = CompletableDeferred<Any?>()
            val prev = inFlight.putIfAbsent(key, created)
            if (prev != null) {
                return prev.await() as T
            }
            val job = scope.launch {
                try {
                    val result = block()
                    // 必须在唤醒 created.await() 之前先摘除 inFlight，否则调用方紧接着发起的下一次重试/刷新会命中已完成的旧槽位
                    inFlight.remove(key, created)
                    created.complete(result)
                } catch (e: CancellationException) {
                    inFlight.remove(key, created)
                    created.cancel(e)
                } catch (t: Throwable) {
                    inFlight.remove(key, created)
                    created.completeExceptionally(t)
                } finally {
                    inFlight.remove(key, created)
                }
            }
            // 若 scope 在启动前已取消（或任务被取消且未进入协程体），launch 的协程体不会执行，
            // 必须兜底完成 created 并清理 inFlight，否则等待方会永久挂起。
            job.invokeOnCompletion { cause ->
                if (cause != null) {
                    inFlight.remove(key, created)
                    if (!created.isCompleted) {
                        created.completeExceptionally(cause)
                    }
                }
            }
            return created.await() as T
        }
    }

    /**
     * 每次实际 HTTP 请求调用：先取并发许可，再取最小间隔令牌，最后执行抓取。
     * 禁止在 [pace] 内部再调用 [pace]/[dedup]。
     */
    suspend fun <T> pace(block: suspend () -> T): T =
        semaphore.withPermit {
            awaitToken()
            block()
        }

    /**
     * 过渡保留（单飞 + 许可/令牌）：仅限未接入 [pace] 的存量链路使用；
     * P1/P2 全部迁移完成后移除或转为 [singleFlight] 别名。
     */
    suspend fun <T> dedup(key: String, block: suspend () -> T): T =
        singleFlight(key) { pace(block) }

    /** 兼容旧调用：等价于 [pace] */
    suspend fun <T> runWithPermit(block: suspend () -> T): T = pace(block)

    private suspend fun awaitToken() {
        if (minIntervalMs <= 0L) return
        val waitMs = paceMutex.withLock {
            val now = clockMs()
            val scheduled = maxOf(now, nextAllowedAtMs)
            nextAllowedAtMs = scheduled + minIntervalMs
            (scheduled - now).coerceAtLeast(0L)
        }
        if (waitMs > 0L) {
            delay(waitMs)
        }
    }
}
