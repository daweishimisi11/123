package com.av123.video.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration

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
