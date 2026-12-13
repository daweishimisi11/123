package com.av123.video.ui.screens.detail

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.av123.video.ui.components.player.PlayerViewModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * 同页返回保活回归：离开只 detach 不 release，接回 surface 后自动续播且标记只消费一次。
 * 这里直接驱动真实 ExoPlayer + PlayerViewModel，避免依赖具体网络流。
 * ExoPlayer 强制要求在主线程访问，因此整个用例都在 instrumentation 主线程执行。
 */
@RunWith(AndroidJUnit4::class)
class PlayerKeepAliveTest {

    @Test
    fun detachDuringPlaybackKeepsInstanceAndAutoResumes() = runOnMainThread {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val playerViewModel = PlayerViewModel()
        val player: ExoPlayer = playerViewModel.initialize(
            context = context,
            url = "https://example.invalid/keep-alive.m3u8",
            headers = emptyMap()
        )
        try {
            player.playWhenReady = true

            assertTrue("在播状态 detach 应返回需要暂停", playerViewModel.markDetached(player))
            assertTrue(playerViewModel.detachState.detached)
            val field = PlayerViewModel::class.java.getDeclaredField("player")
            field.isAccessible = true
            assertSame("detach 不得释放播放器实例", player, field.get(playerViewModel))

            // 模拟 VideoPlayer 的 onDispose：暂停并保留续播意图
            player.playWhenReady = false
            assertTrue(playerViewModel.consumeResumeOnAttach())
            assertFalse("续播标记只能消费一次", playerViewModel.consumeResumeOnAttach())
            assertFalse(playerViewModel.detachState.detached)
        } finally {
            playerViewModel.releasePlayer()
        }
    }

    @Test
    fun pausedDetachDoesNotAutoResume() = runOnMainThread {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val playerViewModel = PlayerViewModel()
        val player: ExoPlayer = playerViewModel.initialize(
            context = context,
            url = "https://example.invalid/keep-alive-paused.m3u8",
            headers = emptyMap()
        )
        try {
            player.playWhenReady = false
            assertTrue(playerViewModel.markDetached(player))
            assertFalse(playerViewModel.consumeResumeOnAttach())
        } finally {
            playerViewModel.releasePlayer()
        }
    }

    private fun runOnMainThread(block: () -> Unit) {
        val failure = AtomicReference<Throwable>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                block()
            } catch (throwable: Throwable) {
                failure.set(throwable)
            }
        }
        failure.get()?.let { throw it }
    }
}
