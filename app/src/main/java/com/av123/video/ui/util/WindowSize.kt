package com.av123.video.ui.util

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/** 双栏布局展开的最小屏幕宽度阈值（dp）：840 及以上且为大屏设备时走左列表 + 右详情双栏 */
const val EXPANDED_MIN_WIDTH_DP = 840

/** 展开态双栏所需的最小屏幕短边（dp）：防止手机全屏横屏时误切入双栏壳层重建导航树 */
const val EXPANDED_MIN_SMALLEST_WIDTH_DP = 600

/** 双栏布局左栏（列表侧）固定宽度（dp） */
const val EXPANDED_LIST_PANE_WIDTH_DP = 420

/**
 * 当前是否为展开屏（平板横屏/折叠屏展开态等）。
 * 必须同时满足可用宽度 ≥ [EXPANDED_MIN_WIDTH_DP] 且设备短边 ≥ [EXPANDED_MIN_SMALLEST_WIDTH_DP]，
 * 避免普通手机旋转到横屏全屏播放时 `screenWidthDp` 超过 840dp 导致壳层被重建。
 */
@Composable
@ReadOnlyComposable
fun rememberIsExpandedScreen(): Boolean {
    val config = LocalConfiguration.current
    return config.screenWidthDp >= EXPANDED_MIN_WIDTH_DP &&
        config.smallestScreenWidthDp >= EXPANDED_MIN_SMALLEST_WIDTH_DP
}

/**
 * 观察窗口是否真的处于横屏（宽 > 高）。
 *
 * 不能读 [LocalConfiguration]：MainActivity 在 attachBaseContext 中用
 * `createConfigurationContext` 覆盖了启动瞬间的整份配置，orientation / screenWidthDp
 * 等字段被钉死在启动时的方向，窗口旋转后不会更新（uiMode 也是同理，见
 * rememberSystemDarkMode 的注释）。这里改为监听未被包装的 Application Context
 * 的系统配置变化，拿到的是真实方向，旋转落地时触发重组。
 */
@Composable
fun rememberRealLandscape(): Boolean {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    var isLandscape by remember(appContext) {
        mutableStateOf(appContext.isLandscape())
    }
    DisposableEffect(appContext) {
        val callback = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            }

            override fun onLowMemory() = Unit
        }
        appContext.registerComponentCallbacks(callback)
        onDispose { appContext.unregisterComponentCallbacks(callback) }
    }
    return isLandscape
}

private fun Context.isLandscape(): Boolean =
    resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
