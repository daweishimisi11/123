package com.av123.video.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 紧凑双站切换胶囊 `[123av | LTX]`，用于首页顶栏、分栏页与搜索页就地切站。
 */
@Composable
fun SiteSwitcherPill(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    onSelectSite: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (sites.size <= 1) return
    val haptics = rememberAppHaptics()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            sites.forEach { site ->
                val selected = site.id == activeSiteId
                val bg = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val fg = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                val label = site.shortBadge.ifBlank { site.displayName.ifBlank { site.id } }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(bg)
                        .clickable(enabled = !selected) {
                            haptics.tick()
                            onSelectSite(site.id)
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = fg,
                        fontSize = AppTypeScale.Caption,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
