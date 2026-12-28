package com.av123.video.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.data.source.DEFAULT_WORKSPACE_ID
import com.av123.video.data.source.GURU_WORKSPACE_ID

/** 空间显示名统一映射：默认空间 / Guru 空间，未知空间回退为原始 workspaceId */
@Composable
fun workspaceDisplayName(workspaceId: String): String = when (workspaceId) {
    DEFAULT_WORKSPACE_ID -> stringResource(R.string.workspace_default_name)
    GURU_WORKSPACE_ID -> stringResource(R.string.workspace_guru_name)
    else -> workspaceId
}
