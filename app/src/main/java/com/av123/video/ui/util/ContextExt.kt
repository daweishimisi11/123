package com.av123.video.ui.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** 从 Context（可能被 ContextWrapper 层层包裹，如 Compose/Library wrapper）中向上找到 Activity */
fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** 获取当前应用版本号；读取失败时回退为 "0.1.0" */
fun Context.appVersionName(): String =
    runCatching { packageManager.getPackageInfo(packageName, 0).versionName }
        .getOrNull().orEmpty().ifBlank { "0.1.0" }
