package com.av123.video.ui.lock

import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.AppHaptics
import com.av123.video.ui.util.rememberAppHaptics

import com.av123.video.ui.theme.AppShapes

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import androidx.core.graphics.drawable.toDrawable
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.av123.video.MainActivity
import com.av123.video.R
import com.av123.video.ui.components.AsyncActionButton
import com.av123.video.ui.components.AsyncActionState
import com.av123.video.ui.components.BrandLogo
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.rememberRealLandscape
import kotlinx.coroutines.delay

/** 应用锁允许的认证方式：强生物识别，失败可回退设备凭据（PIN/图案/密码） */
private const val LOCK_AUTHENTICATORS =
    BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL

/**
 * 设备是否具备应用锁认证条件（已录入强生物识别或设置了屏幕锁）。
 * 开启应用锁开关前必须先过此判定，避免开启后无法解锁。
 */
fun canAuthenticateAppLock(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(LOCK_AUTHENTICATORS) ==
        BiometricManager.BIOMETRIC_SUCCESS

/** 设备已亮屏且系统锁屏已解开时才拉起指纹弹窗，避免在熄屏或系统锁屏界面背后误弹出 */
private fun isDeviceReadyForPrompt(context: Context): Boolean {
    val powerManager = context.getSystemService(PowerManager::class.java)
    if (powerManager?.isInteractive == false) return false
    val keyguardManager = context.getSystemService(KeyguardManager::class.java)
    if (keyguardManager?.isKeyguardLocked == true) return false
    return true
}

/**
 * 拉起系统生物识别 / 设备凭据验证。回调均在主线程：
 * - 成功：[onSuccess]；
 * - 错误（取消、负向按钮、锁定等终态）：[onError]；单次指纹失败由系统继续提示，不上抛。
 *
 * 注意：同时声明 DEVICE_CREDENTIAL 时禁止 setNegativeButtonText（系统会抛异常），
 * 取消/改用密码由系统弹窗自身承载。
 */
internal fun authenticateAppLock(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    onSuccess: () -> Unit,
    onError: (Int, String) -> Unit
): BiometricPrompt {
    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errorCode, errString.toString())
            }
        }
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(LOCK_AUTHENTICATORS)
        .build()
    prompt.authenticate(info)
    return prompt
}

internal enum class AppLockToggleAction {
    REQUIRE_AUTH,
    DISABLE_DIRECT,
    SHOW_UNAVAILABLE
}

/** 切换应用锁开关前的决策：开启/关闭均先走系统验证；无凭据时开启提示不可用、关闭允许兜底解除 */
internal fun resolveAppLockToggleAction(
    targetEnabled: Boolean,
    canAuthenticate: Boolean
): AppLockToggleAction = when {
    canAuthenticate -> AppLockToggleAction.REQUIRE_AUTH
    targetEnabled -> AppLockToggleAction.SHOW_UNAVAILABLE
    else -> AppLockToggleAction.DISABLE_DIRECT
}

internal enum class AppLockUnavailableAction {
    /** 未启用、已解锁或凭据可用：按正常流程处理 */
    NONE,
    /** 已启用、仍锁定且系统凭据不可用：展示凭据不可用兜底界面 */
    SHOW_FALLBACK,
    /** 凭据不可用但系统验证弹窗仍在展示：关闭弹窗标志并转入兜底界面 */
    DISMISS_PROMPT_AND_SHOW_FALLBACK
}

/**
 * 应用锁凭据不可用兜底决策：
 * - 仅当应用锁启用、当前仍锁定且系统凭据不可用时进入兜底，避免永久锁死；
 * - 已解锁时不打断内容使用，凭据恢复后回到正常解锁流程；
 * - 若此时仍有验证弹窗在展示，先标记关闭弹窗再展示兜底说明。
 */
internal fun resolveAppLockUnavailableAction(
    enabled: Boolean,
    unlocked: Boolean,
    canAuthenticate: Boolean,
    isPromptShowing: Boolean
): AppLockUnavailableAction = when {
    !enabled || unlocked || canAuthenticate -> AppLockUnavailableAction.NONE
    isPromptShowing -> AppLockUnavailableAction.DISMISS_PROMPT_AND_SHOW_FALLBACK
    else -> AppLockUnavailableAction.SHOW_FALLBACK
}

internal enum class AppLockPromptErrorAction {
    MOVE_TASK_TO_BACK,
    SHOW_CREDENTIAL_UNAVAILABLE_FALLBACK
}

/**
 * 生物识别回调出错/取消时的决策：实时复检凭据可用性，避免用户刚在系统设置移除锁屏/生物识别后
 * 仍沿用旧状态把 App 退回后台一次才切到兜底界面。
 */
internal fun resolveAppLockPromptErrorAction(
    canAuthenticateNow: Boolean
): AppLockPromptErrorAction = if (canAuthenticateNow) {
    AppLockPromptErrorAction.MOVE_TASK_TO_BACK
} else {
    AppLockPromptErrorAction.SHOW_CREDENTIAL_UNAVAILABLE_FALLBACK
}

/** 计算离开后台时长是否达到重新锁定阈值 */
internal fun shouldRelockAfterBackground(awayMs: Long, relockAfterMs: Long): Boolean =
    relockAfterMs <= 0L || awayMs >= relockAfterMs

/**
 * 判断自动弹窗条件：仅在未解锁、前后台活跃、窗口已获焦、当前未弹框、
 * 未处于取消退后台防抖期内且设备已过系统锁屏时自动弹出指纹认证。
 */
internal fun shouldAutoLaunchAppLockPrompt(
    unlocked: Boolean,
    isResumed: Boolean,
    isWindowFocused: Boolean,
    isPromptShowing: Boolean,
    isSuppressedUntilBackground: Boolean,
    isDeviceReady: Boolean
): Boolean =
    !unlocked &&
        isResumed &&
        isWindowFocused &&
        !isPromptShowing &&
        !isSuppressedUntilBackground &&
        isDeviceReady

/**
 * 判断是否需要短暂等待系统从竖屏锁屏旋转回横屏后再弹指纹验证：
 * 全屏横屏播放期间锁屏，系统 Keyguard 解锁瞬间窗口可能仍处于竖屏过渡中，
 * 若立即弹出 BiometricPrompt 会被系统锁在竖屏，解锁后才发生竖转横。
 */
internal fun shouldDelayAutoPromptForLandscapeRestore(
    isFullscreenContentActive: Boolean,
    isLandscape: Boolean,
    landscapeWaitElapsed: Boolean
): Boolean = isFullscreenContentActive && !isLandscape && !landscapeWaitElapsed

/**
 * 同步应用锁遮罩期间的窗口状态：
 * - 若锁定前处于全屏横屏播放（[preserveLandscapeFullscreen] = true），保持横屏与全屏系统栏/刘海配置，
 *   确保指纹解锁后直接回到解锁前的横屏状态，消除竖转横切换；
 * - 非全屏场景恢复默认系统栏、默认刘海模式与常规方向。
 */
private fun applyAppLockWindowState(
    activity: Activity,
    preserveLandscapeFullscreen: Boolean
) {
    if (activity.isInPictureInPictureMode) return
    val window = activity.window
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (preserveLandscapeFullscreen) {
        window.setBackgroundDrawable(android.graphics.Color.BLACK.toDrawable())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        controller.show(WindowInsetsCompat.Type.systemBars())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            }
        }
        window.setBackgroundDrawableResource(R.color.window_background)
    }
}

/** 沿 View 父链查找所属独立弹窗的 [Window]（兼容 Dialog / AlertDialog / ModalBottomSheet） */
internal fun View.findDialogWindow(): Window? {
    var current: Any? = this
    while (current != null) {
        if (current is DialogWindowProvider) return current.window
        current = (current as? View)?.parent
    }
    return null
}

/**
 * 同步独立锁屏弹窗窗口的全屏尺寸、无动画切换、防截屏标志、系统栏外观与刘海策略：
 * 保证锁屏窗口瞬间铺满屏幕且位于所有 Dialog / BottomSheet / Popup 之上。
 */
@Suppress("DEPRECATION")
private fun applyAppLockDialogWindowState(
    dialogWindow: Window,
    hostWindow: Window?,
    isDarkTheme: Boolean,
    backgroundColorArgb: Int,
    preserveLandscapeFullscreen: Boolean
) {
    dialogWindow.setLayout(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )
    dialogWindow.setWindowAnimations(0)
    dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    dialogWindow.setDimAmount(0f)
    dialogWindow.setBackgroundDrawable(backgroundColorArgb.toDrawable())

    val hostSecure = hostWindow != null &&
        (hostWindow.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
    if (hostSecure) {
        dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
        dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    dialogWindow.statusBarColor = android.graphics.Color.TRANSPARENT
    dialogWindow.navigationBarColor = android.graphics.Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        dialogWindow.isStatusBarContrastEnforced = false
        dialogWindow.isNavigationBarContrastEnforced = false
    }
    WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
    val controller = WindowCompat.getInsetsController(dialogWindow, dialogWindow.decorView)
    controller.isAppearanceLightStatusBars = !isDarkTheme
    controller.isAppearanceLightNavigationBars = !isDarkTheme

    if (preserveLandscapeFullscreen) {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            dialogWindow.attributes = dialogWindow.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    } else {
        controller.show(WindowInsetsCompat.Type.systemBars())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            dialogWindow.attributes = dialogWindow.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            }
        }
    }
}

/** 进程内应用锁状态；供播放器等子组件感知锁定态并暂停恢复，避免锁屏下误续播 */
internal val LocalAppLockState = staticCompositionLocalOf<AppLockState?> { null }

/**
 * 进程内应用锁状态容器：
 * - [unlocked] 控制锁屏遮罩显隐；
 * - [hasUnlockedOnce] 记录本次进程是否已解锁进入过内容区：超时重新锁定时保持底层内容树挂载，
 *   解锁后可直接回到锁定前的页面与滚动/播放位置，不会重建 NavHost 退回首页；
 * - [isFullscreenContentActive] 记录底层播放器是否处于业务全屏态，解锁后由播放器直接接管横屏，
 *   避免先切回 `UNSPECIFIED` 再切横屏造成闪烁。
 */
@Stable
class AppLockState internal constructor(
    initialUnlocked: Boolean,
    relockAfterMs: Long
) {
    var unlocked by mutableStateOf(initialUnlocked)
        internal set

    var hasUnlockedOnce by mutableStateOf(initialUnlocked)
        internal set

    internal var backgroundedAt: Long = 0L
    internal var relockAfterMs: Long = relockAfterMs
    internal var isFullscreenContentActive: Boolean = false

    fun markBackgrounded(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (unlocked) {
            backgroundedAt = nowMs
        }
    }

    /** 手机熄屏/锁屏时立即上锁（无视离开超时时间），保留 [hasUnlockedOnce] 以维持底层导航状态 */
    fun lockImmediately() {
        unlocked = false
        backgroundedAt = 0L
    }

    /** 回到前台时评估是否应重新上锁；返回 true 表示当前处于锁定态需要弹出验证 */
    fun evaluateOnResume(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        if (!unlocked) return true
        if (backgroundedAt > 0L) {
            val awayMs = nowMs - backgroundedAt
            backgroundedAt = 0L
            if (shouldRelockAfterBackground(awayMs, relockAfterMs)) {
                unlocked = false
                return true
            }
        }
        return false
    }

    /** 供子组件在 ON_RESUME 同帧内同步判断是否已锁定或即将触发超时重锁 */
    fun isLockedOrPendingRelock(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        if (!unlocked) return true
        val bg = backgroundedAt
        return bg > 0L && shouldRelockAfterBackground(nowMs - bg, relockAfterMs)
    }

    fun unlock() {
        unlocked = true
        hasUnlockedOnce = true
        backgroundedAt = 0L
    }
}

/**
 * 应用锁门禁：
 * - 响应运行时 [enabled] 开关变化：运行期刚在设置页开启时不二次弹窗，离开超时后即生效；
 * - 离开超过 [relockAfterMs] 后回前台重新验证（0 表示立即）；
 * - 冷启动未首次解锁前不组合 [content]，超时重新锁定时保留已组合的导航树并在上方覆盖全屏锁屏遮罩，
 *   拦截触摸与返回键，指纹解锁后直接回到锁定前所在页面；
 * - 取消/报错切到后台，回前台自动重弹。
 */
@Composable
fun AppLockGate(
    enabled: Boolean,
    relockAfterMs: Long,
    onDisableAppLock: () -> Unit = {},
    lockState: AppLockState = remember {
        AppLockState(initialUnlocked = !enabled, relockAfterMs = relockAfterMs)
    },
    content: @Composable () -> Unit
) {
    // 曾处于关闭状态说明是运行期刚通过设置页认证开启，本次进程保持已解锁直到下次切后台超时
    var unlockedByRuntimeEnable by remember { mutableStateOf(false) }
    SideEffect {
        lockState.relockAfterMs = relockAfterMs
    }
    LaunchedEffect(enabled) {
        if (!enabled) {
            unlockedByRuntimeEnable = true
            lockState.unlock()
        } else if (unlockedByRuntimeEnable && !lockState.hasUnlockedOnce) {
            lockState.unlock()
        }
    }

    if (!enabled) {
        CompositionLocalProvider(LocalAppLockState provides null) {
            content()
        }
        return
    }

    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val hostActivity = remember(context) { context.findActivity() }
    val activity = hostActivity as? FragmentActivity
    val mainActivity = hostActivity as? MainActivity
    val isInPipMode = mainActivity?.isInPipMode
        ?: (hostActivity?.isInPictureInPictureMode == true)

    // 锁定/待重锁期间临时启用 FLAG_SECURE，阻止系统用 App 内容作解锁过渡快照（#16）
    DisposableEffect(mainActivity) {
        mainActivity?.setAppLockSecureProvider { lockState.isLockedOrPendingRelock() }
        onDispose { mainActivity?.setAppLockSecureProvider(null) }
    }
    SideEffect { mainActivity?.updateSecureScreenFlag() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val isHostWindowFocused = LocalWindowInfo.current.isWindowFocused
    var isDialogWindowFocused by remember { mutableStateOf(false) }
    val isWindowFocused = if (!lockState.unlocked && !isInPipMode) {
        isDialogWindowFocused
    } else {
        isHostWindowFocused
    }
    // 必须读取未包装的 Application Context 真实方向（LocalConfiguration 在 MainActivity 中被钉死在启动方向）
    val isLandscape = rememberRealLandscape()
    // 认证触发计数：进入即 1（首次 ON_RESUME 可能已过），之后每次需要验证/解锁屏时 +1
    var promptTick by remember { mutableIntStateOf(1) }
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var isPromptShowing by remember { mutableStateOf(false) }
    var suppressAutoPromptUntilBackground by remember { mutableStateOf(false) }
    var appliedLockWindowState by remember { mutableStateOf(false) }
    var landscapeWaitElapsed by remember { mutableStateOf(false) }
    // 系统凭据可用性：冷启动时检测，并在每次 ON_RESUME 复检（用户可能去系统设置移除/恢复锁屏或生物识别）
    var credentialAvailable by remember(appContext) {
        mutableStateOf(canAuthenticateAppLock(appContext))
    }
    var activePrompt by remember { mutableStateOf<BiometricPrompt?>(null) }

    val isLocked = !lockState.unlocked
    LaunchedEffect(isLocked, lockState.isFullscreenContentActive, isLandscape) {
        if (isLocked && lockState.isFullscreenContentActive && !isLandscape) {
            landscapeWaitElapsed = false
            delay(350L)
            landscapeWaitElapsed = true
        } else {
            landscapeWaitElapsed = false
        }
    }
    LaunchedEffect(activity, isLocked, lockState.isFullscreenContentActive) {
        val act = activity ?: return@LaunchedEffect
        if (isLocked) {
            appliedLockWindowState = true
            applyAppLockWindowState(
                activity = act,
                preserveLandscapeFullscreen = lockState.isFullscreenContentActive
            )
        } else {
            suppressAutoPromptUntilBackground = false
            if (appliedLockWindowState) {
                appliedLockWindowState = false
                if (!lockState.isFullscreenContentActive && !act.isInPictureInPictureMode) {
                    act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }
    }
    DisposableEffect(activity) {
        onDispose {
            val act = activity ?: return@onDispose
            if (appliedLockWindowState &&
                !act.isChangingConfigurations &&
                !lockState.isFullscreenContentActive &&
                !act.isInPictureInPictureMode
            ) {
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    DisposableEffect(lifecycleOwner, lockState) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                }

                Lifecycle.Event.ON_STOP -> {
                    isPromptShowing = false
                    suppressAutoPromptUntilBackground = false
                    // 仅「真正仍在 PiP 中」才算前台可见播放；
                    // 关闭 PiP 虽然平台回调可能仍报告 PiP 态，但 onStop 已判定为关闭，必须标记后台。
                    if (mainActivity?.shouldMarkBackgroundOnStop()
                        ?: (activity?.isInPictureInPictureMode != true)
                    ) {
                        lockState.markBackgrounded()
                    }
                }

                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    credentialAvailable = canAuthenticateAppLock(appContext)
                    if (lockState.evaluateOnResume()) {
                        suppressAutoPromptUntilBackground = false
                        if (credentialAvailable) promptTick++
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(appContext, activity, mainActivity, lockState) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // 前台锁屏/熄屏：无视离开超时阈值立即上锁、立即同步 FLAG_SECURE、
                        // 保持既有全屏横屏或恢复常规窗口态，并复位弹窗标志等待解锁后重弹
                        isPromptShowing = false
                        suppressAutoPromptUntilBackground = false
                        lockState.lockImmediately()
                        mainActivity?.updateSecureScreenFlag()
                        activity?.let { act ->
                            if (act.isInPictureInPictureMode || mainActivity?.isInPipMode == true) {
                                // PiP 小窗下系统拦截触控且无窗口焦点，锁屏后直接收起小窗回到后台，
                                // 避免解锁手机后桌面残留无法点击解锁的锁定小窗；下次打开 App 直接全屏解锁。
                                lockState.markBackgrounded()
                                act.moveTaskToBack(true)
                            } else {
                                appliedLockWindowState = true
                                applyAppLockWindowState(
                                    activity = act,
                                    preserveLandscapeFullscreen = lockState.isFullscreenContentActive
                                )
                            }
                        }
                    }

                    Intent.ACTION_USER_PRESENT,
                    Intent.ACTION_SCREEN_ON -> {
                        if (!lockState.unlocked && isResumed && isDeviceReadyForPrompt(appContext)) {
                            suppressAutoPromptUntilBackground = false
                            promptTick++
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        onDispose { runCatching { appContext.unregisterReceiver(receiver) } }
    }

    val title = stringResource(R.string.app_lock_prompt_title)
    val subtitle = stringResource(R.string.app_lock_unlock)
    val unavailableAction = resolveAppLockUnavailableAction(
        enabled = enabled,
        unlocked = lockState.unlocked,
        canAuthenticate = credentialAvailable,
        isPromptShowing = isPromptShowing
    )
    val credentialUnavailable = unavailableAction != AppLockUnavailableAction.NONE
    val launchPrompt: (Boolean) -> Unit = { manual ->
        val act = activity
        if (manual) {
            suppressAutoPromptUntilBackground = false
        }
        val allowed = if (manual) {
            act != null &&
                credentialAvailable &&
                !lockState.unlocked &&
                !isPromptShowing &&
                isDeviceReadyForPrompt(act)
        } else {
            act != null &&
                credentialAvailable &&
                !shouldDelayAutoPromptForLandscapeRestore(
                    isFullscreenContentActive = lockState.isFullscreenContentActive,
                    isLandscape = isLandscape,
                    landscapeWaitElapsed = landscapeWaitElapsed
                ) &&
                shouldAutoLaunchAppLockPrompt(
                    unlocked = lockState.unlocked,
                    isResumed = isResumed,
                    isWindowFocused = isWindowFocused,
                    isPromptShowing = isPromptShowing,
                    isSuppressedUntilBackground = suppressAutoPromptUntilBackground,
                    isDeviceReady = isDeviceReadyForPrompt(act)
                )
        }
        if (allowed && act != null) {
            isPromptShowing = true
            activePrompt = authenticateAppLock(
                activity = act,
                title = title,
                subtitle = subtitle,
                onSuccess = {
                    isPromptShowing = false
                    activePrompt = null
                    suppressAutoPromptUntilBackground = false
                    lockState.unlock()
                },
                onError = { _, _ ->
                    isPromptShowing = false
                    activePrompt = null
                    // 实时复检系统凭据可用性：若验证期间用户在系统设置移除凭据，
                    // 立即停留兜底界面而不是误调用 moveTaskToBack(true) 退后台一次
                    val canAuthNow = canAuthenticateAppLock(appContext)
                    credentialAvailable = canAuthNow
                    when (resolveAppLockPromptErrorAction(canAuthNow)) {
                        AppLockPromptErrorAction.MOVE_TASK_TO_BACK -> {
                            suppressAutoPromptUntilBackground = true
                            act.moveTaskToBack(true)
                        }
                        AppLockPromptErrorAction.SHOW_CREDENTIAL_UNAVAILABLE_FALLBACK -> {
                            suppressAutoPromptUntilBackground = false
                        }
                    }
                }
            )
        }
    }

    // 凭据在验证弹窗展示期间被移除：取消系统弹窗并切到凭据不可用兜底态
    LaunchedEffect(unavailableAction) {
        if (unavailableAction == AppLockUnavailableAction.DISMISS_PROMPT_AND_SHOW_FALLBACK) {
            activePrompt?.cancelAuthentication()
            activePrompt = null
            isPromptShowing = false
            suppressAutoPromptUntilBackground = false
        }
    }

    val openSystemSettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext.startActivity(intent) }
            .recoverCatching {
                appContext.startActivity(
                    Intent(Settings.ACTION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
    }
    val disableAppLock: () -> Unit = {
        isPromptShowing = false
        suppressAutoPromptUntilBackground = false
        activePrompt?.cancelAuthentication()
        activePrompt = null
        lockState.unlock()
        onDisableAppLock()
    }

    // 计数变化、窗口重新获焦或横屏恢复就绪（冷启动、超时回前台、锁屏后再解锁）自动弹系统验证
    LaunchedEffect(
        promptTick,
        activity,
        lockState.unlocked,
        isResumed,
        isWindowFocused,
        isLandscape,
        landscapeWaitElapsed,
        credentialAvailable
    ) {
        if (isResumed && isWindowFocused && credentialAvailable) launchPrompt(false)
    }

    CompositionLocalProvider(LocalAppLockState provides lockState) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (lockState.hasUnlockedOnce) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (!lockState.unlocked) {
                                Modifier
                                    .clearAndSetSemantics {}
                                    .focusProperties {
                                        canFocus = false
                                        onEnter = { cancelFocusChange() }
                                    }
                            } else {
                                Modifier
                            }
                        )
                ) {
                    content()
                }
            }
            if (!lockState.unlocked) {
                val handleBack: () -> Unit = {
                    if (lockState.hasUnlockedOnce) {
                        hostActivity?.moveTaskToBack(true)
                    } else {
                        hostActivity?.finish()
                    }
                }
                val blockTouchModifier = Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            // Main 阶段发生在子按钮之后，只消费未被按钮处理的触控事件，防止穿透到底层页面
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
                if (isInPipMode) {
                    // 画中画缩窗下保持宿主内直接渲染，避免在小窗外再弹独立 Dialog
                    BackHandler(enabled = true, onBack = handleBack)
                    AppLockOverlay(
                        onUnlockClick = { launchPrompt(true) },
                        modifier = blockTouchModifier,
                        isPromptShowing = isPromptShowing,
                        credentialUnavailable = credentialUnavailable,
                        onOpenSystemSettings = openSystemSettings,
                        onDisableAppLock = disableAppLock
                    )
                } else {
                    // 宿主窗口首帧即铺满不透明遮罩并吞掉触控，随后由独立全屏 Dialog 窗口压在所有 Dialog / Sheet / Popup 之上
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .then(blockTouchModifier)
                    )
                    AppLockDialog(
                        hostWindow = hostActivity?.window,
                        preserveLandscapeFullscreen = lockState.isFullscreenContentActive,
                        onWindowFocusChanged = { isDialogWindowFocused = it },
                        onBack = handleBack,
                        onUnlockClick = { launchPrompt(true) },
                        isPromptShowing = isPromptShowing,
                        credentialUnavailable = credentialUnavailable,
                        onOpenSystemSettings = openSystemSettings,
                        onDisableAppLock = disableAppLock
                    )
                }
            }
        }
    }
}

/**
 * 独立全屏应用锁弹窗窗口：
 * - 位于宿主 Activity 与所有已有 Dialog / ModalBottomSheet / DropdownMenu / Popup 之上；
 * - 禁掉弹窗默认入退场动画与暗角 dim，锁定瞬间无缝遮蔽，同时从窗口内部上报焦点状态以触发系统验证。
 */
@Composable
private fun AppLockDialog(
    hostWindow: Window?,
    preserveLandscapeFullscreen: Boolean,
    onWindowFocusChanged: (Boolean) -> Unit,
    onBack: () -> Unit,
    onUnlockClick: () -> Unit,
    isPromptShowing: Boolean,
    credentialUnavailable: Boolean,
    onOpenSystemSettings: () -> Unit,
    onDisableAppLock: () -> Unit
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        val dialogView = LocalView.current
        val dialogWindow = remember(dialogView) { dialogView.findDialogWindow() }
        val backgroundColor = MaterialTheme.colorScheme.background
        val backgroundArgb = backgroundColor.toArgb()
        val isDarkTheme = backgroundColor.luminance() < 0.5f
        val dialogFocused = LocalWindowInfo.current.isWindowFocused

        SideEffect {
            onWindowFocusChanged(dialogFocused)
            if (dialogWindow != null && hostWindow != null) {
                val hostSecure =
                    (hostWindow.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
                val dialogSecure =
                    (dialogWindow.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
                if (hostSecure != dialogSecure) {
                    if (hostSecure) {
                        dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }
        DisposableEffect(Unit) {
            onDispose { onWindowFocusChanged(false) }
        }
        DisposableEffect(
            dialogWindow,
            hostWindow,
            isDarkTheme,
            backgroundArgb,
            preserveLandscapeFullscreen
        ) {
            dialogWindow?.let { win ->
                applyAppLockDialogWindowState(
                    dialogWindow = win,
                    hostWindow = hostWindow,
                    isDarkTheme = isDarkTheme,
                    backgroundColorArgb = backgroundArgb,
                    preserveLandscapeFullscreen = preserveLandscapeFullscreen
                )
            }
            onDispose {}
        }

        BackHandler(enabled = true, onBack = onBack)

        AppLockOverlay(
            onUnlockClick = onUnlockClick,
            modifier = Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        event.changes.forEach { it.consume() }
                    }
                }
            },
            credentialUnavailable = credentialUnavailable,
            isPromptShowing = isPromptShowing,
            onOpenSystemSettings = onOpenSystemSettings,
            onDisableAppLock = onDisableAppLock
        )
    }
}

/** 品牌锁屏：渐变图标 + 标题 + 手动解锁按钮（自适应竖屏与横屏紧凑高度）；凭据不可用时展示兜底说明与出口 */
@Composable
private fun AppLockOverlay(
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPromptShowing: Boolean = false,
    credentialUnavailable: Boolean = false,
    onOpenSystemSettings: () -> Unit = {},
    onDisableAppLock: () -> Unit = {}
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        val haptics = rememberAppHaptics()
        val titleText = stringResource(
            if (credentialUnavailable) R.string.app_lock_credential_unavailable_title
            else R.string.app_lock_title
        )
        val subtitleText = stringResource(
            if (credentialUnavailable) R.string.app_lock_credential_unavailable_msg
            else R.string.app_lock_unlock
        )
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (maxHeight < 480.dp) {
                Row(
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(AppShapes.Hero)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    Spacer(Modifier.width(28.dp))
                    Column(horizontalAlignment = Alignment.Start) {
                        BrandLogo(style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(16.dp))
                        AppLockActionButtons(
                            credentialUnavailable = credentialUnavailable,
                            isPromptShowing = isPromptShowing,
                            onUnlockClick = onUnlockClick,
                            onOpenSystemSettings = onOpenSystemSettings,
                            onDisableAppLock = onDisableAppLock,
                            vertical = false,
                            haptics = haptics
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    BrandLogo(style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(40.dp))
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .clip(AppShapes.Hero)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = if (credentialUnavailable) TextAlign.Center else TextAlign.Start
                    )
                    Spacer(Modifier.height(28.dp))
                    AppLockActionButtons(
                        credentialUnavailable = credentialUnavailable,
                        isPromptShowing = isPromptShowing,
                        onUnlockClick = onUnlockClick,
                        onOpenSystemSettings = onOpenSystemSettings,
                        onDisableAppLock = onDisableAppLock,
                        vertical = true,
                        haptics = haptics
                    )
                }
            }
        }
    }
}

@Composable
private fun AppLockActionButtons(
    credentialUnavailable: Boolean,
    isPromptShowing: Boolean,
    onUnlockClick: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onDisableAppLock: () -> Unit,
    vertical: Boolean,
    haptics: AppHaptics
) {
    if (!credentialUnavailable) {
        val unlockLabel = stringResource(R.string.app_lock_unlock_button)
        AsyncActionButton(
            state = if (isPromptShowing) AsyncActionState.Loading else AsyncActionState.Idle,
            idleLabel = unlockLabel,
            loadingLabel = stringResource(R.string.app_lock_unlock),
            successLabel = unlockLabel,
            errorLabel = unlockLabel,
            onClick = {
                haptics.confirm()
                onUnlockClick()
            },
            idleIcon = null,
            height = 40.dp,
            contentPadding = ButtonDefaults.ContentPadding,
            textStyle = MaterialTheme.typography.labelLarge
        )
        return
    }
    if (vertical) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Button(
                onClick = {
                    haptics.confirm()
                    onOpenSystemSettings()
                }
            ) {
                Text(stringResource(R.string.app_lock_open_settings))
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = {
                    haptics.confirm()
                    onDisableAppLock()
                }
            ) {
                Text(stringResource(R.string.app_lock_disable_button))
            }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    haptics.confirm()
                    onOpenSystemSettings()
                }
            ) {
                Text(stringResource(R.string.app_lock_open_settings))
            }
            Spacer(Modifier.width(12.dp))
            TextButton(
                onClick = {
                    haptics.confirm()
                    onDisableAppLock()
                }
            ) {
                Text(stringResource(R.string.app_lock_disable_button))
            }
        }
    }
}
