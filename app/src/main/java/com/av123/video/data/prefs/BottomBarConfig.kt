package com.av123.video.data.prefs

/** 底栏可自定义中间槽位（首尾固定为「首页」与「我的」） */
enum class BottomBarMiddleItem(val routeKey: String) {
    FOLLOWED("followed"),
    HISTORY("history"),
    FAVORITES("favorites");

    companion object {
        fun fromRouteKey(raw: String?): BottomBarMiddleItem? =
            entries.firstOrNull { it.routeKey.equals(raw?.trim(), ignoreCase = true) }
    }
}

const val MIN_BOTTOM_BAR_TABS: Int = 3
const val MAX_BOTTOM_BAR_TABS: Int = 4
const val DEFAULT_BOTTOM_BAR_TAB_COUNT: Int = 3

/**
 * 底栏槽位配置：
 * - 3 个 Tab：首页 + [primaryMiddle] + 我的
 * - 4 个 Tab：首页 + [primaryMiddle] + [secondaryMiddle] + 我的（两项不重复，支持互换顺序）
 */
data class BottomBarConfig(
    val tabCount: Int = DEFAULT_BOTTOM_BAR_TAB_COUNT,
    val primaryMiddle: BottomBarMiddleItem = BottomBarMiddleItem.FOLLOWED,
    val secondaryMiddle: BottomBarMiddleItem = BottomBarMiddleItem.HISTORY
) {
    /** 生效的中间槽位列表（保持顺序，长度严格等于 tabCount - 2） */
    val middleItems: List<BottomBarMiddleItem>
        get() = normalize().let { normalized ->
            if (normalized.tabCount == MAX_BOTTOM_BAR_TABS) {
                listOf(normalized.primaryMiddle, normalized.secondaryMiddle)
            } else {
                listOf(normalized.primaryMiddle)
            }
        }

    /** 规范化槽位数量与去重，确保始终合法 */
    fun normalize(): BottomBarConfig {
        val count = if (tabCount == MAX_BOTTOM_BAR_TABS) MAX_BOTTOM_BAR_TABS else MIN_BOTTOM_BAR_TABS
        val second = if (secondaryMiddle == primaryMiddle) {
            BottomBarMiddleItem.entries.first { it != primaryMiddle }
        } else {
            secondaryMiddle
        }
        return BottomBarConfig(
            tabCount = count,
            primaryMiddle = primaryMiddle,
            secondaryMiddle = second
        )
    }

    /** 切换底栏总数（3 或 4） */
    fun withTabCount(targetCount: Int): BottomBarConfig =
        copy(tabCount = if (targetCount == MAX_BOTTOM_BAR_TABS) MAX_BOTTOM_BAR_TABS else MIN_BOTTOM_BAR_TABS)
            .normalize()

    /** 设置第 1 个中间槽位（4 Tab 下若与第 2 个重复则自动互换顺序） */
    fun withPrimaryMiddle(item: BottomBarMiddleItem): BottomBarConfig =
        if (tabCount == MAX_BOTTOM_BAR_TABS && item == secondaryMiddle) {
            swapMiddleItems()
        } else {
            copy(primaryMiddle = item).normalize()
        }

    /** 设置第 2 个中间槽位（若与第 1 个重复则自动互换顺序） */
    fun withSecondaryMiddle(item: BottomBarMiddleItem): BottomBarConfig =
        if (item == primaryMiddle) {
            swapMiddleItems()
        } else {
            copy(secondaryMiddle = item).normalize()
        }

    /** 交换两个中间槽位顺序 */
    fun swapMiddleItems(): BottomBarConfig =
        copy(primaryMiddle = secondaryMiddle, secondaryMiddle = primaryMiddle).normalize()
}

val DEFAULT_BOTTOM_BAR_CONFIG = BottomBarConfig()

/** 解析 DataStore 字符串（格式：`3:followed` 或 `4:followed,history`）；异常值回退默认配置 */
fun parseBottomBarConfig(raw: String?): BottomBarConfig {
    if (raw.isNullOrBlank()) return DEFAULT_BOTTOM_BAR_CONFIG
    val parts = raw.trim().split(':', limit = 2)
    if (parts.size != 2) return DEFAULT_BOTTOM_BAR_CONFIG
    val count = when (parts[0].trim().toIntOrNull()) {
        MAX_BOTTOM_BAR_TABS -> MAX_BOTTOM_BAR_TABS
        MIN_BOTTOM_BAR_TABS -> MIN_BOTTOM_BAR_TABS
        else -> return DEFAULT_BOTTOM_BAR_CONFIG
    }
    val parsedItems = parts[1]
        .split(',')
        .mapNotNull { BottomBarMiddleItem.fromRouteKey(it) }
        .distinct()
    val primary = parsedItems.firstOrNull() ?: BottomBarMiddleItem.FOLLOWED
    val secondary = parsedItems.drop(1).firstOrNull()
        ?: BottomBarMiddleItem.entries.first { it != primary }
    return BottomBarConfig(
        tabCount = count,
        primaryMiddle = primary,
        secondaryMiddle = secondary
    ).normalize()
}

/** 序列化为紧凑原子字符串，避免跨键不一致 */
fun serializeBottomBarConfig(config: BottomBarConfig): String {
    val normalized = config.normalize()
    val items = if (normalized.tabCount == MAX_BOTTOM_BAR_TABS) {
        "${normalized.primaryMiddle.routeKey},${normalized.secondaryMiddle.routeKey}"
    } else {
        normalized.primaryMiddle.routeKey
    }
    return "${normalized.tabCount}:$items"
}
