package com.av123.video.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.rememberAppHaptics

/** 设置二级子页宿主：统一顶栏、横向滑入（由路由转场提供）与返回、Snackbar 挂载，按分类分发内容 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsCategoryScreen(
    category: SettingsCategory,
    onBack: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val snackbarHostState = remember { SnackbarHostState() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(category.titleRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        }
                    ) {
                        Icon(
                            imageVector = AppIcons.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        snackbarHost = {
            AppSnackbarHost(
                snackbarHostState,
                modifier = Modifier.navigationBarsPaddingSafe()
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(padding)
        when (category) {
            SettingsCategory.APPEARANCE ->
                AppearanceSettingsContent(contentModifier, snackbarHostState)
            SettingsCategory.PLAYBACK ->
                PlaybackSettingsContent(contentModifier)
            SettingsCategory.PRIVACY ->
                PrivacySecuritySettingsContent(contentModifier)
            SettingsCategory.DATA_BACKUP ->
                DataBackupSettingsContent(contentModifier, snackbarHostState)
            SettingsCategory.ADVANCED ->
                AdvancedSettingsContent(contentModifier, snackbarHostState)
            SettingsCategory.ABOUT ->
                AboutSettingsContent(contentModifier)
        }
    }
}

@Composable
private fun Modifier.navigationBarsPaddingSafe(): Modifier =
    padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())

/** 子页纵向滚动容器：统一左右边距、顶部与底部安全留白 */
@Composable
internal fun SettingsPageColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = navBarBottom + 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content
    )
}

/** 设置行尾部箭头 */
@Composable
internal fun SettingsChevron() {
    Icon(
        imageVector = AppIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp)
    )
}

/** 设置行尾部「当前值 + 箭头」（无值时仅显示箭头） */
@Composable
internal fun SettingsValueTrailing(value: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
            Spacer(Modifier.width(4.dp))
        }
        SettingsChevron()
    }
}

/** 二级子页图标配色：统一的浅主题底 + 主题色图标，克制不杂乱 */
@Composable
internal fun settingsItemIconColors(): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> {
    val scheme = MaterialTheme.colorScheme
    return scheme.primary.copy(alpha = 0.10f) to scheme.primary
}
