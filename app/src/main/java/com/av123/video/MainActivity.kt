package com.av123.video

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Bundle
import android.view.WindowManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Rational
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.data.prefs.DarkMode
import com.av123.video.data.prefs.StartupSettings
import com.av123.video.ui.components.InWindowOverlayHost
import com.av123.video.ui.lock.AppLockGate
import com.av123.video.ui.navigation.VideoHubApp
import com.av123.video.ui.theme.VideoHubTheme
import com.av123.video.ui.util.AppLog
import com.av123.video.ui.util.findActivity
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : FragmentActivity() {

    /** 点击后台下载通知后待消费的跳转下载页标记 */
    private var pendingOpenDownloads by mutableStateOf(false)

    /** 点击后台导入通知后待消费的跳转收藏页标记 */
    private var pendingOpenFavorites by mutableStateOf(false)

    /** 启动时同步读取的最小设置快照：决定启动屏/窗口底色与首帧防截屏 */
    private lateinit var startupSettings: StartupSettings

    /**
     * 播放器注册的画中画准入判断：仅全屏播放态才允许 Home 时进入 PiP。
     * 单 Activity 架构下同屏最多一个播放器，单槽注册即可。
     */
    @Volatile
    var pipEligibilityProvider: () -> Boolean = { false }

    /** 画中画模式可观察状态：供详情页在竖屏发起 PiP 时铺满小窗区域 */
    var isInPipMode by mutableStateOf(false)
        private set

    /** 正在进入 PiP：系统回调前预置，供布局/控件提前一帧切换形态，消除闪屏 */
    var isEnteringPipMode by mutableStateOf(false)
        private set

    /** PiP 关闭判定状态机：关闭必走 onStop、恢复回全屏不走 onStop */
    private val pipDismissDetector = PipDismissDetector()

    /** 进入 PiP 的系统回调兜底计时器 */
    private val pipEnterHandler = Handler(Looper.getMainLooper())

    private val pipEnterWatchdog = Runnable {
        if (!isInPictureInPictureMode && isEnteringPipMode) {
            AppLog.w(TAG_PIP, "进入画中画回调超时，复位 PiP 形态")
            isEnteringPipMode = false
            pipModeChangedListener?.invoke(false)
        }
    }

    /** 在 onStop 中判定为「PiP 被关闭」，供 AppLockGate 读取 */
    val pipDismissedOnStop: Boolean
        get() = pipDismissDetector.pipDismissedOnStop

    /** AppLockGate 在 ON_STOP 中调用：真正仍处于 PiP 且未被判定关闭时不标记后台 */
    fun shouldMarkBackgroundOnStop(): Boolean =
        pipDismissDetector.shouldMarkBackground(
            isCurrentlyInPip = isInPipMode || isInPictureInPictureMode
        )

    /** 防截屏设置缓存值：onResume 同步窗口标志时读取，不阻塞 DataStore */
    private var blockScreenshots = false

    /** AppLockGate 上报的锁定/待重锁状态，供 FLAG_SECURE 同步应用 */
    @Volatile
    private var appLockSecureProvider: (() -> Boolean)? = null

    /** 画中画模式变化监听器（播放器注册以隐藏控件、保持播放） */
    @Volatile
    var pipModeChangedListener: ((Boolean) -> Unit)? = null

    /** 播放画面在屏幕上的可见区域，供系统做进入/退出小窗的缩放动画（null 表示暂不可用） */
    @Volatile
    var pipSourceRectProvider: (() -> Rect?)? = null

    /** 当前视频真实宽高比（已钳制到系统 PiP 合法范围），缺省回退 16:9 */
    @Volatile
    var pipAspectRatioProvider: (() -> Rational?)? = null

    /** 当前是否正在播放，用于驱动画中画浮窗的播放/暂停按钮状态 */
    @Volatile
    var pipIsPlayingProvider: () -> Boolean = { false }

    /** 用户点击画中画浮窗上的播放/暂停按钮时回调 */
    @Volatile
    var pipTogglePlayListener: (() -> Unit)? = null

    /** 用户点击画中画浮窗上的快退/快进按钮时回调（正数快进、负数快退，单位毫秒） */
    @Volatile
    var pipSeekByListener: ((Long) -> Unit)? = null

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_TOGGLE_PLAY -> pipTogglePlayListener?.invoke()
                ACTION_PIP_SEEK_BACK -> pipSeekByListener?.invoke(-PIP_SEEK_STEP_MS)
                ACTION_PIP_SEEK_FORWARD -> pipSeekByListener?.invoke(PIP_SEEK_STEP_MS)
            }
        }
    }

    private var lastPipParamsSnapshot: PipParamsSnapshot? = null

    private data class PipParamsSnapshot(
        val eligible: Boolean,
        val isPlaying: Boolean,
        val includeActions: Boolean,
        val numerator: Int,
        val denominator: Int,
        val sourceRect: Rect?
    )

    private fun buildPipRemoteAction(
        @DrawableRes iconRes: Int,
        @StringRes labelRes: Int,
        requestCode: Int,
        action: String
    ): RemoteAction {
        val label = getString(labelRes)
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(action).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(
            Icon.createWithResource(this, iconRes),
            label,
            label,
            pendingIntent
        )
    }

    private fun buildPipActions(isPlaying: Boolean): List<RemoteAction> {
        val playPauseAction = buildPipRemoteAction(
            iconRes = if (isPlaying) R.drawable.ic_pip_pause else R.drawable.ic_pip_play,
            labelRes = if (isPlaying) R.string.common_pause else R.string.common_play,
            requestCode = PIP_REQUEST_CODE_TOGGLE_PLAY,
            action = ACTION_PIP_TOGGLE_PLAY
        )
        val maxActions = runCatching { maxNumPictureInPictureActions }.getOrDefault(3)
        if (maxActions < 3) return listOf(playPauseAction)
        val seekBackAction = buildPipRemoteAction(
            iconRes = R.drawable.ic_pip_replay_10,
            labelRes = R.string.player_seek_back,
            requestCode = PIP_REQUEST_CODE_SEEK_BACK,
            action = ACTION_PIP_SEEK_BACK
        )
        val seekForwardAction = buildPipRemoteAction(
            iconRes = R.drawable.ic_pip_forward_10,
            labelRes = R.string.player_seek_forward,
            requestCode = PIP_REQUEST_CODE_SEEK_FORWARD,
            action = ACTION_PIP_SEEK_FORWARD
        )
        return listOf(seekBackAction, playPauseAction, seekForwardAction)
    }

    private fun buildPipParams(
        eligible: Boolean,
        includeActions: Boolean = eligible || isInPictureInPictureMode || isEnteringPipMode
    ): Pair<PictureInPictureParams, PipParamsSnapshot> {
        val rawRatio = pipAspectRatioProvider?.invoke()
        val aspectRatio = if (rawRatio != null && rawRatio.numerator > 0 && rawRatio.denominator > 0) {
            val value = rawRatio.toFloat()
            when {
                value < 0.42f -> Rational(42, 100)
                value > 2.38f -> Rational(238, 100)
                else -> rawRatio
            }
        } else {
            Rational(16, 9)
        }
        // 已在 PiP 内或正在进入时复用进入前的全屏源矩形：
        // 窗口缩成小窗后 pipSourceRectProvider 会返回小窗自身的矩形，不能拿它覆盖退出动画的起点
        val sourceRect = if (isInPictureInPictureMode || isEnteringPipMode) {
            lastPipParamsSnapshot?.sourceRect?.let(::Rect)
        } else {
            pipSourceRectProvider?.invoke()?.let(::Rect)
        }
        val isPlaying = pipIsPlayingProvider()
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(aspectRatio)
            .setActions(if (includeActions) buildPipActions(isPlaying) else emptyList())
        // 源区域提示：无缝缩放动画的起点/终点
        sourceRect?.let { builder.setSourceRectHint(it) }
        builder.setAutoEnterEnabled(eligible)
        builder.setSeamlessResizeEnabled(true)
        val snapshot = PipParamsSnapshot(
            eligible = eligible,
            isPlaying = isPlaying,
            includeActions = includeActions,
            numerator = aspectRatio.numerator,
            denominator = aspectRatio.denominator,
            sourceRect = sourceRect
        )
        return builder.build() to snapshot
    }

    /** 检查当前设备是否支持画中画模式 */
    fun supportsPictureInPicture(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** 播放器内主动触发进入画中画（竖屏/全屏均可立即小窗） */
    fun enterPictureInPictureNow(): Boolean {
        if (!supportsPictureInPicture()) return false
        if (isInPictureInPictureMode) return true
        val eligible = runCatching { pipEligibilityProvider() }.getOrDefault(false)
        val (params, snapshot) = buildPipParams(eligible = eligible, includeActions = true)
        // 系统 onPictureInPictureModeChanged 比窗口 resize 晚至少一帧；先预置标记，
        // 让详情页与播放器在同一帧切到 PiP 形态，消除竖屏白边/横屏缓存秒数闪屏。
        notifyPipEntering()
        val entered = runCatching {
            lastPipParamsSnapshot = snapshot
            enterPictureInPictureMode(params)
        }.onFailure { AppLog.w(TAG_PIP, "手动进入画中画失败: ${it.message}") }
            // enterPictureInPictureMode 返回 false 表示系统拒绝（多窗口/权限/时机），
            // 不会抛异常，因此不能用 isSuccess 判定，否则会永久停在 PiP 形态。
            .getOrDefault(false)
        if (!entered) notifyPipEnterFailed()
        return entered
    }

    private fun notifyPipEntering() {
        isEnteringPipMode = true
        pipModeChangedListener?.invoke(true)
        // 兜底：系统回调丢失时复位，避免控件永久隐藏、布局卡在 PiP 形态
        pipEnterHandler.removeCallbacks(pipEnterWatchdog)
        pipEnterHandler.postDelayed(pipEnterWatchdog, PIP_ENTER_TIMEOUT_MS)
    }

    private fun notifyPipEnterFailed() {
        pipEnterHandler.removeCallbacks(pipEnterWatchdog)
        isEnteringPipMode = false
        pipModeChangedListener?.invoke(false)
    }

    /**
     * minSdk 已升至 33：手势 Home 自动进入画中画统一交给
     * [PictureInPictureParams.Builder.setAutoEnterEnabled] 由系统处理，
     * 不再在此处手动调用，避免分享/跳转浏览器时误触发小窗。
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        // 系统回调已到达，进入态标记由真实 PiP 状态接管（幂等）
        pipEnterHandler.removeCallbacks(pipEnterWatchdog)
        isEnteringPipMode = false
        pipDismissDetector.onPipModeChanged(isInPictureInPictureMode)
        pipModeChangedListener?.invoke(isInPictureInPictureMode)
    }

    override fun onStop() {
        // 必须在 super.onStop() 之前置位：Lifecycle ON_STOP 在 super 中派发，
        // AppLockGate / VideoPlayer 的观察者此时就要读到正确的 PiP 关闭判定。
        pipDismissDetector.onStop()
        super.onStop()
    }

    override fun onResume() {
        // FLAG_SECURE 必须在本帧绘制前同步完成，不能等 Compose SideEffect 的下一帧
        updateSecureScreenFlag()
        super.onResume()
        // 回全屏不会经过 onStop；清掉上次 PiP 关闭残留的标记，避免影响下次生命周期。
        // 必须在 super 之后：AppLockGate 的 ON_RESUME 求值在 super 中派发。
        if (!isInPictureInPictureMode) {
            pipDismissDetector.onResume(isCurrentlyInPip = false)
        }
    }

    /**
     * 播放器全屏状态、视频布局尺寸或播放/暂停状态变化时同步 PiP 参数。
     * - 进入 PiP 前刷新 [PictureInPictureParams.Builder.setAutoEnterEnabled] 与 `sourceRectHint`；
     * - 进入 PiP 后同步更新浮窗上的播放/暂停 `RemoteAction` 图标。
     */
    fun updatePipParams(eligible: Boolean) {
        val (params, snapshot) = buildPipParams(eligible)
        if (snapshot == lastPipParamsSnapshot) return
        if (runCatching { setPictureInPictureParams(params) }.isSuccess) {
            lastPipParamsSnapshot = snapshot
        }
    }

    /** 防截屏/录屏与最近任务预览：FLAG_SECURE 由设置页实时切换 */
    private fun applySecureScreenFlag(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /**
     * 按「用户防截屏设置 + 应用锁状态」同步 FLAG_SECURE。
     * 锁定/待重锁期间临时保护，阻止系统把 App 内容当作解锁过渡的起始快照。
     */
    internal fun updateSecureScreenFlag() {
        applySecureScreenFlag(
            shouldProtectScreen(
                blockScreenshots = blockScreenshots,
                lockedOrPendingRelock = appLockSecureProvider?.invoke() == true
            )
        )
    }

    /** AppLockGate 挂载/卸载时注册或撤销锁定态上报 */
    internal fun setAppLockSecureProvider(provider: (() -> Boolean)?) {
        appLockSecureProvider = provider
        updateSecureScreenFlag()
    }

    override fun attachBaseContext(newBase: Context) {
        // Application.onCreate 先于 Activity 创建，容器已就绪
        val app = newBase.applicationContext as VideoHubApp
        // 只读极小的 SharedPreferences 启动镜像，不阻塞等待 DataStore
        startupSettings = app.container.settingsStore.readStartupSettings()
        blockScreenshots = startupSettings.secureScreenEnabled

        val systemDark =
            (newBase.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val appNight = when (startupSettings.darkMode) {
            DarkMode.SYSTEM -> systemDark
            DarkMode.LIGHT -> false
            DarkMode.DARK -> true
        }

        // 覆盖 Context 的夜间配置，让启动屏背景、窗口背景等 DayNight 资源
        // 在 Compose 初始化之前就按用户设置解析，杜绝“先浅后深”的闪烁
        val config = Configuration(newBase.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (appNight) Configuration.UI_MODE_NIGHT_YES
                else Configuration.UI_MODE_NIGHT_NO
        }
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val container = (application as VideoHubApp).container

        // 启动屏保持到设置首帧就绪；超时兜底，避免 DataStore 异常时永久遮挡
        val splashStartedAt = SystemClock.uptimeMillis()
        installSplashScreen().setKeepOnScreenCondition {
            !container.appSettingsState.value.loaded &&
                SystemClock.uptimeMillis() - splashStartedAt < SPLASH_SETTINGS_TIMEOUT_MS
        }

        super.onCreate(savedInstanceState)
        consumeOpenDownloadsIntent(intent)
        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter().apply {
                addAction(ACTION_PIP_TOGGLE_PLAY)
                addAction(ACTION_PIP_SEEK_BACK)
                addAction(ACTION_PIP_SEEK_FORWARD)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // 边到边布局，MD3 推荐
        enableEdgeToEdge()
        // 冷启动首帧就应用防截屏，避免启动阶段最近任务预览泄露内容
        updateSecureScreenFlag()

        setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
                val settings = settingsState.settings
                val scope = rememberCoroutineScope()

                // 注意：attachBaseContext 为防启动闪烁强制覆盖了 Activity 的 uiMode，
                // 故 isSystemInDarkTheme() 读到的是被覆盖后的配置，不能用于“跟随系统”。
                // 这里直接观察未被包装的 Application Context 的真实系统配置。
                val systemDark = rememberSystemDarkMode()
                val darkTheme = when (settings.darkMode) {
                    DarkMode.SYSTEM -> systemDark
                    DarkMode.LIGHT -> false
                    DarkMode.DARK -> true
                }

                // 系统状态栏/导航栏图标外观跟随 App 实际明暗主题：
                // 暗色模式用浅色图标，浅色模式用深色图标；
                // App 内强制深色或运行时切换时也会即时生效，避免黑图标压在黑背景上
                val view = LocalView.current
                SideEffect {
                    val window = view.context.findActivity()?.window ?: return@SideEffect
                    blockScreenshots = settings.secureScreenEnabled
                    updateSecureScreenFlag()
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !darkTheme
                    controller.isAppearanceLightNavigationBars = !darkTheme
                }

                VideoHubTheme(
                    darkTheme = darkTheme,
                    dynamicColor = settings.dynamicColor,
                    liquidGlassMode = settings.liquidGlassMode
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        // 设置未加载完不渲染内容：应用锁开关未知时宁可保持空白
                        if (settingsState.loaded) {
                            // 响应运行时开关变化：开启或关闭应用锁立即生效，无需强杀进程重启
                            AppLockGate(
                                enabled = settings.appLockEnabled,
                                relockAfterMs = settings.appLockTimeout.millis,
                                onDisableAppLock = {
                                    scope.launch {
                                        container.settingsStore.setAppLockEnabled(false)
                                    }
                                }
                            ) {
                                InWindowOverlayHost {
                                    VideoHubApp(
                                        openDownloadsRequest = pendingOpenDownloads,
                                        onConsumeOpenDownloads = { pendingOpenDownloads = false },
                                        openFavoritesRequest = pendingOpenFavorites,
                                        onConsumeOpenFavorites = { pendingOpenFavorites = false }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 首页绘制完成后的空闲时机预热 WebView/Chromium：首次创建 WebView 会
        // 加载 native 库、启动浏览器进程（模拟器/部分机型会卡住主线程 1-2s）。
        // 提前完成后，详情页的无头 m3u8 拦截 WebView 创建时几乎零开销。
        Handler(Looper.getMainLooper()).postDelayed({
            WebViewWarmer.warmUp(applicationContext)
        }, WEBVIEW_WARM_UP_DELAY_MS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenDownloadsIntent(intent)
    }

    private fun consumeOpenDownloadsIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false) == true) {
            intent.removeExtra(EXTRA_OPEN_DOWNLOADS)
            pendingOpenDownloads = true
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_FAVORITES, false) == true) {
            intent.removeExtra(EXTRA_OPEN_FAVORITES)
            pendingOpenFavorites = true
        }
    }

    override fun onDestroy() {
        pipEnterHandler.removeCallbacks(pipEnterWatchdog)
        runCatching { unregisterReceiver(pipActionReceiver) }
        super.onDestroy()
    }
    companion object {
        const val EXTRA_OPEN_DOWNLOADS = "com.av123.video.extra.OPEN_DOWNLOADS"
        const val EXTRA_OPEN_FAVORITES = "com.av123.video.extra.OPEN_FAVORITES"
    }
}

/**
 * PiP 关闭判定（纯逻辑，便于单测覆盖生命周期事件序列）：
 * - 关闭 PiP 必走 onStop，恢复回全屏只走 PAUSED → RESUMED；
 * - 故只在 onStop 时依据「本次前台期间是否进过 PiP」判定，
 *   不依赖平台回调 [onPictureInPictureModeChanged] 与 onStop 的先后顺序。
 */
internal class PipDismissDetector {
    private var wasInPip = false

    @Volatile
    var pipDismissedOnStop: Boolean = false
        private set

    /** PiP 模式回调：进入时累计，退出不清（等待 onStop 判定） */
    fun onPipModeChanged(isInPip: Boolean) {
        if (isInPip) wasInPip = true
    }

    /** 必须在 Activity.onStop 的 super 之前调用 */
    fun onStop() {
        pipDismissedOnStop = wasInPip
        wasInPip = false
    }

    /** 必须在 Activity.onResume 的 super 之后调用 */
    fun onResume(isCurrentlyInPip: Boolean) {
        if (!isCurrentlyInPip) {
            pipDismissedOnStop = false
            // 已回到全屏：清掉本轮 PiP 进入记录，避免后续普通 Home onStop 被误判为 PiP 关闭
            wasInPip = false
        }
    }

    /** AppLockGate ON_STOP 的 guard：真正仍在 PiP 中不算离开应用 */
    fun shouldMarkBackground(isCurrentlyInPip: Boolean): Boolean =
        !isCurrentlyInPip || pipDismissedOnStop
}

/** 锁定/待重锁期间临时启用 FLAG_SECURE，消除解锁过渡闪现 App 内容 */
internal fun shouldProtectScreen(
    blockScreenshots: Boolean,
    lockedOrPendingRelock: Boolean
): Boolean = blockScreenshots || lockedOrPendingRelock

/**
 * WebView/Chromium 内核预热：启动 2s 后（首页已稳定显示）创建一个无头 WebView
 * 加载 about:blank，触发 native 库加载与浏览器进程启动，随后销毁。
 * 进程级初始化（浏览器进程、Chromium 运行时）在 WebView 销毁后仍然保留，
 * 后续详情页再创建 WebView 时无需重新初始化。
 */
object WebViewWarmer {
    private val warmedUp = AtomicBoolean(false)

    @SuppressLint("SetJavaScriptEnabled")
    fun warmUp(context: Context) {
        if (!warmedUp.compareAndSet(false, true)) return
        runCatching {
            val webView = WebView(context.applicationContext).apply {
                settings.javaScriptEnabled = true
                loadUrl("about:blank")
            }
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching {
                    webView.stopLoading()
                    webView.destroy()
                }
            }, 3_000)
        }
    }
}

/** 启动后延迟预热的时间，确保首页首帧/封面加载已完成，不与启动争抢资源 */
private const val WEBVIEW_WARM_UP_DELAY_MS = 2_000L

/** 设置首帧加载的启动屏兜底时长；超时后先撤启动屏，内容区继续等待 loaded */
private const val SPLASH_SETTINGS_TIMEOUT_MS = 800L

private const val TAG_PIP = "MainActivity"

/** 手动进入 PiP 后等待系统回调的上限；超时即认为进入失败并复位形态 */
private const val PIP_ENTER_TIMEOUT_MS = 600L
private const val ACTION_PIP_TOGGLE_PLAY = "com.av123.video.action.PIP_TOGGLE_PLAY"
private const val ACTION_PIP_SEEK_BACK = "com.av123.video.action.PIP_SEEK_BACK"
private const val ACTION_PIP_SEEK_FORWARD = "com.av123.video.action.PIP_SEEK_FORWARD"
private const val PIP_REQUEST_CODE_TOGGLE_PLAY = 1001
private const val PIP_REQUEST_CODE_SEEK_BACK = 1002
private const val PIP_REQUEST_CODE_SEEK_FORWARD = 1003
private const val PIP_SEEK_STEP_MS = 10_000L

/**
 * 读取真实系统的明暗模式。
 *
 * 不能使用 [androidx.compose.foundation.isSystemInDarkTheme]：本 Activity 在
 * attachBaseContext 中用 createConfigurationContext 强制覆盖了 uiMode（启动屏防闪烁），
 * 导致 Compose 的 LocalConfiguration 始终是被覆盖后的值，运行时从“强制深色”切回
 * “跟随系统”时无法还原。Application Context 未被包装，其配置反映真实系统状态。
 */
@androidx.compose.runtime.Composable
private fun rememberSystemDarkMode(): Boolean {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    fun Configuration.isNight(): Boolean =
        (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    var systemDark by remember(appContext) {
        mutableStateOf(appContext.resources.configuration.isNight())
    }
    DisposableEffect(appContext) {
        val callback = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                systemDark = newConfig.isNight()
            }

            override fun onLowMemory() = Unit
        }
        appContext.registerComponentCallbacks(callback)
        onDispose { appContext.unregisterComponentCallbacks(callback) }
    }
    return systemDark
}
