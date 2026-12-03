package com.av123.video.ui.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.av123.video.R

/**
 * 桌面自适应图标风格：后续扩展新图标时，只需在 AndroidManifest.xml
 * 补充对应的 `<activity-alias>` 并在此枚举追加一项即可。
 */
enum class LauncherIconStyle(
    val aliasClassName: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val descRes: Int,
    val bgStartColor: Color,
    val bgEndColor: Color,
    val isDefault: Boolean = false
) {
    BERRY(
        aliasClassName = "com.av123.video.LauncherIconBerry",
        labelRes = R.string.profile_launcher_icon_berry,
        descRes = R.string.profile_launcher_icon_berry_desc,
        bgStartColor = Color(0xFF6E1D3D),
        bgEndColor = Color(0xFF3E1023),
        isDefault = true
    ),
    SAKURA(
        aliasClassName = "com.av123.video.LauncherIconSakura",
        labelRes = R.string.profile_launcher_icon_sakura,
        descRes = R.string.profile_launcher_icon_sakura_desc,
        bgStartColor = Color(0xFFFFF4F7),
        bgEndColor = Color(0xFFFFD6E3),
        isDefault = false
    );

    companion object {
        val DEFAULT: LauncherIconStyle get() = entries.first { it.isDefault }
    }
}

/** 根据 PackageManager 组件启用状态解析当前生效的桌面图标。 */
internal fun resolveActiveLauncherIcon(
    stateProvider: (LauncherIconStyle) -> Int
): LauncherIconStyle {
    val explicitNonDefault = LauncherIconStyle.entries.firstOrNull {
        !it.isDefault && stateProvider(it) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }
    if (explicitNonDefault != null) return explicitNonDefault

    return LauncherIconStyle.entries.firstOrNull {
        stateProvider(it) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } ?: LauncherIconStyle.DEFAULT
}

/**
 * 生成切换桌面图标时的组件启用顺序：
 * 先启用目标 `<activity-alias>`，再禁用其他别名，避免出现短暂无桌面入口的空窗期。
 */
internal fun buildLauncherIconUpdates(
    target: LauncherIconStyle
): List<Pair<LauncherIconStyle, Int>> = buildList {
    add(target to PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
    LauncherIconStyle.entries.forEach { style ->
        if (style != target) {
            add(style to PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        }
    }
}

/** 读取并切换桌面图标（基于 AndroidManifest `<activity-alias>`）。 */
object LauncherIconManager {

    fun current(context: Context): LauncherIconStyle {
        val pm = context.packageManager
        val pkg = context.packageName
        return resolveActiveLauncherIcon { style ->
            pm.getComponentEnabledSetting(ComponentName(pkg, style.aliasClassName))
        }
    }

    /**
     * 切换到目标桌面图标风格；若已处于目标风格则不做变更并返回 `false`。
     */
    fun apply(context: Context, target: LauncherIconStyle): Boolean {
        if (current(context) == target) return false
        val pm = context.packageManager
        val pkg = context.packageName
        buildLauncherIconUpdates(target).forEach { (style, state) ->
            pm.setComponentEnabledSetting(
                ComponentName(pkg, style.aliasClassName),
                state,
                PackageManager.DONT_KILL_APP
            )
        }
        return true
    }
}
