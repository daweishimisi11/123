package com.av123.video.ui.screens.detail

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.data.model.Video
import com.av123.video.data.source.VideoCodeNormalizer

/** 播放区四边目标值：竖屏 16:9，全屏铺满当前窗口 */
internal data class PlayerBounds(
    val left: Dp,
    val top: Dp,
    val right: Dp,
    val bottom: Dp
) {
    val width: Dp get() = right - left
    val height: Dp get() = bottom - top
}

internal fun resolvePlayerBounds(
    containerWidth: Dp,
    containerHeight: Dp,
    fullscreen: Boolean
): PlayerBounds = if (fullscreen) {
    PlayerBounds(0.dp, 0.dp, containerWidth, containerHeight)
} else {
    PlayerBounds(0.dp, 0.dp, containerWidth, containerWidth * 9f / 16f)
}

/**
 * PiP 小窗宽高上限：手机 PiP 窗口约 180~340dp、平板约 300~500dp；
 * 而整窗（竖屏高 ≥ 640dp / 横屏宽 ≥ 640dp）至少有一边超过该值，可据此区分「窗口已缩成小窗」
 * 与「点了 PiP 按钮但系统还没开始缩窗」的整窗状态。
 */
private val PIP_WINDOW_MAX_DP = 600.dp

/**
 * 窗口是否已经缩成 PiP 小窗尺寸（宽高同时小于阈值）。
 * 尺寸直接取自真实布局约束，系统 resize 同帧生效。
 */
internal fun isPipSizedWindow(width: Dp, height: Dp): Boolean =
    width < PIP_WINDOW_MAX_DP && height < PIP_WINDOW_MAX_DP

/**
 * 是否按 PiP 小窗布局渲染（播放区铺满窗口、隐藏顶栏与正文）。
 *
 * 必须同时满足「处于/正在进入 PiP」与「窗口约束已缩成小窗」：
 * - 点了 PiP 按钮但系统还没缩窗（整窗尺寸）→ false：保持正常页面，系统过渡从整页裁剪到视频区；
 * - 已退出 PiP 但状态回调未到（窗口已恢复整窗尺寸）→ false：立即恢复内嵌布局，不出现上下黑边；
 * - 分屏等普通多窗口（标记为 false）→ false：不会被小窗尺寸误判。
 */
internal fun resolvePipWindowLayout(
    inPipMode: Boolean,
    enteringPip: Boolean,
    width: Dp,
    height: Dp
): Boolean = (inPipMode || enteringPip) && isPipSizedWindow(width, height)

internal fun isCodeInfoRowLabel(label: String): Boolean =
    label.contains("代码", ignoreCase = true) ||
        label.contains("代碼", ignoreCase = true) ||
        label.contains("code", ignoreCase = true)

internal fun Video.detailCodeFromInfoRows(): String = infoRows
    .firstOrNull { row -> isCodeInfoRowLabel(row.label) }
    ?.value
    ?.trim()
    .orEmpty()

/** 详情页顶栏与全屏播放器标题：优先取信息行代码，缺失时依次回退 code 与影片标题 */
internal fun Video.detailHeaderTitle(): String =
    detailCodeFromInfoRows()
        .ifBlank { code.trim() }
        .ifBlank { title.trim() }

/** 顶栏长按复制的标准番号：剥离 `-L` / `-U` / `-uncensored` 等后缀并转为大写；无番号时回退原顶栏文本 */
internal fun Video.detailStandardCodeForCopy(): String {
    val rawCode = detailCodeFromInfoRows().ifBlank { code.trim() }
    val normalized = if (rawCode.isNotBlank()) VideoCodeNormalizer.normalizeCode(rawCode) else ""
    return normalized.ifBlank {
        VideoCodeNormalizer.normalizeCode(id).takeIf { rawCode.isNotBlank() }.orEmpty()
    }.ifBlank { detailHeaderTitle() }
}

internal enum class DetailPlayClickAction {
    START_NOW,
    QUEUE_PENDING,
    RETRY_RESOLVE
}

internal fun resolveDetailPlayAction(
    hasPlayback: Boolean,
    resolveFailed: Boolean
): DetailPlayClickAction = when {
    hasPlayback -> DetailPlayClickAction.START_NOW
    resolveFailed -> DetailPlayClickAction.RETRY_RESOLVE
    else -> DetailPlayClickAction.QUEUE_PENDING
}
