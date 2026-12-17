package com.av123.video.ui.screens.followed

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.ui.components.GroupSortItem
import com.av123.video.ui.components.GroupSortSheet

/** 关注分组顺序编辑面板：委托给通用拖拽排序面板 */
@Composable
internal fun FollowGroupSortSheet(
    groups: List<FollowedActressGroup>,
    onConfirm: (List<Long>) -> Unit,
    onDismiss: () -> Unit
) {
    GroupSortSheet(
        items = groups.map { GroupSortItem(id = it.id, name = it.name) },
        title = stringResource(R.string.followed_group_sort_title),
        hint = stringResource(R.string.followed_group_sort_hint),
        doneText = stringResource(R.string.followed_group_sort_done),
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}
