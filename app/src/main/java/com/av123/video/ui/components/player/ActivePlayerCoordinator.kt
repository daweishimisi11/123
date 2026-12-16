package com.av123.video.ui.components.player

/**
 * 全局单槽播放器协调器：确保整个 App 同一时刻至多只有一个页面持有活的 ExoPlayer 实例，
 * 避免在 `Detail A -> 相关推荐/演员 -> Detail B` 等多层导航栈中叠加硬件解码器或阻塞缓存自动清理。
 *
 * 与 ExoPlayer / Android ViewModel 解耦，便于单元测试覆盖抢占、幂等归还与空闲释放语义。
 */
class ActivePlayerCoordinator {

    private class Slot(
        val owner: Any,
        val isIdle: () -> Boolean,
        val onRelease: () -> Unit
    )

    private var activeSlot: Slot? = null

    /**
     * 登记/切换当前活跃播放器槽位：若此前由另一个 owner 持有活实例，先摘除旧槽位并触发释放回调，
     * 再将槽位交由 [owner]。同一个 [owner] 重复调用（如保活返回或原地换链）仅刷新回调，不会自杀。
     */
    fun acquire(
        owner: Any,
        isIdle: () -> Boolean = { false },
        onRelease: () -> Unit
    ) {
        val toEvict = synchronized(this) {
            val current = activeSlot
            if (current != null && current.owner === owner) {
                activeSlot = Slot(owner = owner, isIdle = isIdle, onRelease = onRelease)
                return
            }
            activeSlot = Slot(owner = owner, isIdle = isIdle, onRelease = onRelease)
            current?.onRelease
        }
        toEvict?.invoke()
    }

    /**
     * 主动归还槽位：仅当当前槽位仍属于 [owner] 时清空，
     * 避免已被新页面抢占的旧页面在晚到的 `onDispose` / `onCleared` 中误清掉新页面的槽位。
     */
    fun release(owner: Any) {
        synchronized(this) {
            if (activeSlot?.owner === owner) {
                activeSlot = null
            }
        }
    }

    /** 仅在当前登记的播放器处于空闲保活态（已 detach 且未播放）时释放，供低内存兜底使用 */
    fun releaseIfIdle() {
        val toRelease = synchronized(this) {
            val current = activeSlot ?: return
            if (!current.isIdle()) return
            activeSlot = null
            current.onRelease
        }
        toRelease.invoke()
    }

    /** 释放当前任意活跃实例并清空槽位 */
    fun releaseAll() {
        val toRelease = synchronized(this) {
            val current = activeSlot ?: return
            activeSlot = null
            current.onRelease
        }
        toRelease.invoke()
    }

    /** 查询当前槽位是否由 [owner] 持有 */
    fun isActiveOwner(owner: Any): Boolean = synchronized(this) {
        activeSlot?.owner === owner
    }
}
