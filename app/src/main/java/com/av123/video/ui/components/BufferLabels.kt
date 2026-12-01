package com.av123.video.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize

@Composable
fun videoBufferSizeLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra)
}

@Composable
fun videoBufferSizeTierLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small_tier)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard_tier)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large_tier)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra_tier)
}

@Composable
fun videoBufferSizeDesc(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small_desc)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard_desc)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large_desc)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra_desc)
}

@Composable
fun videoBackBufferSizeLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s)
}

@Composable
fun videoBackBufferSizeTierLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off_tier)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s_tier)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s_tier)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s_tier)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s_tier)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s_tier)
}

@Composable
fun videoBackBufferSizeDesc(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off_desc)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s_desc)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s_desc)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s_desc)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s_desc)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s_desc)
}
