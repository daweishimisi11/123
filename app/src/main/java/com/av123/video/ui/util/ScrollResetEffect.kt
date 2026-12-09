package com.av123.video.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * 仅当 [stateKey] 相对上次已生效状态真正变化时触发 [onScrollToTop]。
 * 使用 `rememberSaveable` 记录已生效键，避免从详情页等二级页面返回重组时误把列表重置到页首。
 */
@Composable
internal fun ScrollToTopOnChangeEffect(
    stateKey: String,
    onScrollToTop: suspend () -> Unit
) {
    var settledKey by rememberSaveable { mutableStateOf(stateKey) }
    LaunchedEffect(stateKey) {
        if (stateKey != settledKey) {
            settledKey = stateKey
            onScrollToTop()
        }
    }
}

/**
 * 仅当 [scrollToTopTick] 严格大于上次已处理 tick 时触发 [onScrollToTop]，
 * 避免从详情页/二级页返回重组时因旧 tick > 0 而误触回顶。
 */
@Composable
internal fun ScrollToTopOnTickEffect(
    scrollToTopTick: Int,
    enabled: Boolean = true,
    onScrollToTop: suspend () -> Unit
) {
    var handledTick by rememberSaveable { mutableIntStateOf(scrollToTopTick) }
    LaunchedEffect(scrollToTopTick) {
        if (scrollToTopTick > handledTick) {
            handledTick = scrollToTopTick
            if (enabled) onScrollToTop()
        } else if (scrollToTopTick < handledTick) {
            handledTick = scrollToTopTick
        }
    }
}

/** 将筛选键值对规范化为稳定的字符串键，供 [ScrollToTopOnChangeEffect] 比对 */
internal fun canonicalFilterKey(selections: Map<String, String>): String =
    selections.entries
        .sortedBy { it.key }
        .joinToString("&") { "${it.key}=${it.value}" }
