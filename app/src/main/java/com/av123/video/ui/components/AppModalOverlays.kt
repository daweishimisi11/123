package com.av123.video.ui.components

import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.av123.video.ui.lock.LocalAppLockState
import com.av123.video.ui.lock.findDialogWindow
import com.av123.video.ui.util.findActivity

internal class WindowLockGuardState {
    var isSuppressed: Boolean = false
    var savedDimAmount: Float = 0f
    var savedHadDimBehind: Boolean = false
    var savedHadNotFocusable: Boolean = false
    var savedHadNotTouchable: Boolean = false
}

internal fun syncDialogWindowForAppLock(
    window: Window,
    hostWindow: Window?,
    isAppLocked: Boolean,
    guardState: WindowLockGuardState
) {
    if (hostWindow != null) {
        val hostSecure =
            (hostWindow.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        val dialogSecure =
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (hostSecure != dialogSecure) {
            if (hostSecure) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    if (isAppLocked) {
        if (!guardState.isSuppressed) {
            val attrs = window.attributes
            guardState.savedDimAmount = attrs.dimAmount
            guardState.savedHadDimBehind =
                (attrs.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0
            guardState.savedHadNotFocusable =
                (attrs.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0
            guardState.savedHadNotTouchable =
                (attrs.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            guardState.isSuppressed = true
        }
        if (window.decorView.visibility != View.INVISIBLE) {
            window.decorView.visibility = View.INVISIBLE
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        if (window.attributes.dimAmount != 0f) {
            window.setDimAmount(0f)
        }
    } else if (guardState.isSuppressed) {
        guardState.isSuppressed = false
        if (!guardState.savedHadNotFocusable) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        if (!guardState.savedHadNotTouchable) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        }
        if (guardState.savedHadDimBehind) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        window.setDimAmount(guardState.savedDimAmount)
        if (window.decorView.visibility != View.VISIBLE) {
            window.decorView.visibility = View.VISIBLE
        }
    }
}

/**
 * 同步独立弹窗窗口（Dialog / AlertDialog / ModalBottomSheet）的防截屏与锁定隐身态：
 * 应用锁生效期间保留 Compose 组合树与内部状态，仅将底层窗口设为不可见、不可获焦、不可触控并撤去 dim，
 * 避免任何弹窗在锁屏期间遮挡应用锁、拦截返回键或抢占窗口焦点。
 */
@Composable
internal fun AppDialogWindowLockEffect(isAppLocked: Boolean) {
    val view = LocalView.current
    val dialogWindow = remember(view) { view.findDialogWindow() } ?: return
    val hostWindow = remember(view) { view.context.findActivity()?.window }
    val guardState = remember(dialogWindow) { WindowLockGuardState() }

    SideEffect {
        syncDialogWindowForAppLock(
            window = dialogWindow,
            hostWindow = hostWindow,
            isAppLocked = isAppLocked,
            guardState = guardState
        )
    }
    DisposableEffect(dialogWindow, hostWindow, isAppLocked) {
        syncDialogWindowForAppLock(
            window = dialogWindow,
            hostWindow = hostWindow,
            isAppLocked = isAppLocked,
            guardState = guardState
        )
        onDispose { }
    }
}

/** 同步独立浮层（DropdownMenu / Popup）窗口在应用锁期间的显隐，防止悬浮在锁屏上方或抢占触控 */
@Composable
internal fun AppPopupWindowLockEffect(isAppLocked: Boolean) {
    val view = LocalView.current
    val rootView = view.rootView
    SideEffect {
        val targetVisibility = if (isAppLocked) View.INVISIBLE else View.VISIBLE
        if (rootView.visibility != targetVisibility) {
            rootView.visibility = targetVisibility
        }
    }
    DisposableEffect(rootView, isAppLocked) {
        rootView.visibility = if (isAppLocked) View.INVISIBLE else View.VISIBLE
        onDispose {
            rootView.visibility = View.VISIBLE
        }
    }
}

private fun DialogProperties.withAppLockProtection(isAppLocked: Boolean): DialogProperties =
    if (!isAppLocked) {
        this
    } else {
        DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            securePolicy = securePolicy,
            usePlatformDefaultWidth = usePlatformDefaultWidth,
            decorFitsSystemWindows = decorFitsSystemWindows
        )
    }

private fun PopupProperties.withAppLockProtection(isAppLocked: Boolean): PopupProperties =
    if (!isAppLocked) {
        this
    } else {
        PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            securePolicy = securePolicy,
            excludeFromSystemGesture = excludeFromSystemGesture,
            clippingEnabled = clippingEnabled
        )
    }

@OptIn(ExperimentalMaterial3Api::class)
private fun ModalBottomSheetProperties.withAppLockProtection(
    isAppLocked: Boolean
): ModalBottomSheetProperties =
    if (!isAppLocked) {
        this
    } else {
        ModalBottomSheetProperties(
            securePolicy = securePolicy,
            shouldDismissOnBackPress = false
        )
    }

/** 受应用锁保护的通用 Dialog：锁定时自动隐藏其原生窗口并禁止返回/外部点击误关闭 */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit
) {
    val isAppLocked = LocalAppLockState.current?.unlocked == false
    val effectiveProperties = remember(properties, isAppLocked) {
        properties.withAppLockProtection(isAppLocked)
    }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = effectiveProperties
    ) {
        content()
        AppDialogWindowLockEffect(isAppLocked = isAppLocked)
    }
}

/** 受应用锁保护的 Material3 AlertDialog */
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties()
) {
    val isAppLocked = LocalAppLockState.current?.unlocked == false
    val effectiveProperties = remember(properties, isAppLocked) {
        properties.withAppLockProtection(isAppLocked)
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            confirmButton()
            AppDialogWindowLockEffect(isAppLocked = isAppLocked)
        },
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = containerColor,
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = effectiveProperties
    )
}

/** 受应用锁保护的 Material3 ModalBottomSheet */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = 0.dp,
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.windowInsets },
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
    content: @Composable ColumnScope.() -> Unit
) {
    val isAppLocked = LocalAppLockState.current?.unlocked == false
    val effectiveProperties = remember(properties, isAppLocked) {
        properties.withAppLockProtection(isAppLocked)
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        scrimColor = scrimColor,
        dragHandle = dragHandle,
        contentWindowInsets = contentWindowInsets,
        properties = effectiveProperties
    ) {
        content()
        AppDialogWindowLockEffect(isAppLocked = isAppLocked)
    }
}

/** 受应用锁保护的 Material3 DropdownMenu */
@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = MenuDefaults.shape,
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val isAppLocked = LocalAppLockState.current?.unlocked == false
    val effectiveProperties = remember(properties, isAppLocked) {
        properties.withAppLockProtection(isAppLocked)
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        scrollState = scrollState,
        properties = effectiveProperties,
        shape = shape,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border
    ) {
        content()
        AppPopupWindowLockEffect(isAppLocked = isAppLocked)
    }
}

/** 受应用锁保护的通用 Popup */
@Composable
fun AppPopup(
    popupPositionProvider: PopupPositionProvider,
    onDismissRequest: (() -> Unit)? = null,
    properties: PopupProperties = PopupProperties(),
    content: @Composable () -> Unit
) {
    val isAppLocked = LocalAppLockState.current?.unlocked == false
    val effectiveProperties = remember(properties, isAppLocked) {
        properties.withAppLockProtection(isAppLocked)
    }
    Popup(
        popupPositionProvider = popupPositionProvider,
        onDismissRequest = onDismissRequest,
        properties = effectiveProperties
    ) {
        content()
        AppPopupWindowLockEffect(isAppLocked = isAppLocked)
    }
}
