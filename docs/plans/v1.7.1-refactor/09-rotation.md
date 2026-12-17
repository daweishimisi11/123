# 09 · 横竖屏切换动画（只动播放器区域）

覆盖问题 **#19**。必须在 `08-pip-applock.md` 之后执行（共用 `DetailScreen.kt` / `MainActivity.kt`）。

> **红线**：播放器四条边用同一时长、同一 easing 同时插值，绝不分别 animate width / height——那是"拉伸帧"的根因。

## 边界决策（D3 / D4）

| 项 | 结论 |
| --- | --- |
| 方案 | **A**：单 Compose 树 + 旋转前预淡出顶栏/正文 + 播放器 bounds 四边插值 |
| 渲染层 | **保持 `texture_view`**（D4）。接受 HDR 无法直通（tone-map 为 SDR），优先消除黑闪 |
| 不做 | 不新增全屏 Activity（违反 AGENTS.md 单 Activity 规范）、不改 `MainActivity` 生命周期结构 |

> **必须知晓的既存事实**：当前 `texture_view` 已经使 HDR 无法直通，即"不破坏 HDR"这条约束**现状本就不满足**。D4 选择保持 TextureView，意味着本包**不会改善** HDR。若后续要恢复 HDR，需另开包评估 SurfaceView 的黑闪风险。

## 已确认的时序与根因

### 切换时序（逐事件）

```
① 点全屏按钮
   PlayerControls → onToggleFullscreen → fullscreenChangeCallback(!isFullscreen)
   VideoPlayer.kt:754  →  DetailScreen.kt:676  requestedFullscreen = true

② 同帧 resolveEffectiveFullscreen 判定
   PlayerHelpers.kt:207-219：手机紧凑屏 + isLandscape=false → 仍返回 false
   （注释明确"等真正横屏再切"）→ UI 维持竖屏形态

③ 同帧 FullscreenSystemUiSync(requestedFullscreen)
   DetailComponents.kt:742 → setFullscreen(true)
   PlayerHelpers.kt:331-342：黑窗口底、隐藏系统栏、
   layoutInDisplayCutoutMode=SHORT_EDGES、requestedOrientation=SENSOR_LANDSCAPE

④ DetailScreen.kt:308-316 起 450ms 兜底计时；isRotationTransitioning=true（:327-330）
   VideoPlayer 内约 10 处 !isRotationTransitioning 门控隐藏控件
   （:869/882/901/926/965/994/1015/1041/1053）

⑤ 系统旋转整个 Window（configChanges 含 orientation|screenSize，Activity 不重建）
   此刻 Compose 仍按竖屏约束布局：播放区 = fillMaxWidth().aspectRatio(16/9)
   顶栏 renderTopAppBar() 仍在树中（DetailScreen.kt:611-623）
   → 现象 1：顶栏随整个窗口一起转

⑥ 新 Configuration 到达 → isLandscape=true → effectiveFullscreen=true
   播放区 modifier 在**一帧内**从 aspectRatio(16/9) 硬切到 fillMaxSize()
   （DetailScreen.kt:1120-1126）；顶栏同帧被 else if 移除（:611-623）
   → 现象 2：先变形再到位
```

### 拉伸帧的确切来源

`TextureView` 持有竖屏 16:9 的最后一帧缓冲。窗口已转横屏后，布局在一帧内把容器从 `aspectRatio(16/9)` 改为 `fillMaxSize()`，`TextureView` 在解码器输出新帧前会把**旧帧拉伸**铺满新 bounds。

代码中**没有任何** `setDefaultBufferSize` / `setFixedSize` / `onSurfaceTextureSizeChanged` 处理（grep 确认），也没有尺寸插值。

### 标题归属（用户特别要求核实）

| 场景 | 标题 Composable | 位置 | 数据来源 |
| --- | --- | --- | --- |
| 竖屏顶栏 | `TopAppBar.title` 内 `Text` | `DetailScreen.kt:519`、`524-553` | `video.detailHeaderTitle()` |
| 横屏播放器覆盖层 | `PlayerControls` 顶部 `Text` | `PlayerControls.kt:225-285`，`Text` 在 `262-270` | 入参 `title` = `playerTitle` = `video.detailHeaderTitle()`（`DetailComponents.kt:738/750`） |

**明确结论：两者不是同一 Composable、不是同一状态实例**，只共用同一个数据函数 `detailHeaderTitle()`。

顶栏"跟着转"的原因**不是**共享组件被旋转，而是 `configChanges` 下**整个 Activity 窗口作为一个 Surface 被系统整体旋转**，而顶栏恰好还在树里、尚未被 `displayAsFullscreen` 移除。

**这决定了方案边界**：窗口旋转无法被 Compose 局部抵消。要做到"顶栏不转"，只有两条路——旋转前先淡出（本包选择），或彻底不让窗口旋转（需独立窗口，违反单 Activity 规范）。

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt` | 顶栏淡出、播放区 bounds 插值、过渡标志覆盖 |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt` | `FullscreenSystemUiSync` 延后调用 |
| `app/src/main/java/com/av123/video/ui/components/player/PlayerHelpers.kt` | `resolveEffectiveFullscreen` 重写、`setFullscreen` 拆分为"预置"与"请求方向" |
| `app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt` | `isRotationTransitioning` 覆盖完整动画时长 |

## 修改要点

### 1. `resolveEffectiveFullscreen` 重写（`PlayerHelpers.kt:207-219`）

现状是"等真正横屏才切"，导致竖屏阶段 UI 不动、旋转瞬间硬切。改为**立即接受全屏请求**：

```kotlin
internal fun resolveEffectiveFullscreen(
    requestedFullscreen: Boolean,
    isLandscape: Boolean,
    isCompactWidth: Boolean
): Boolean = requestedFullscreen
```

即：点全屏 → 立刻进入"展开态"（播放器铺满当前竖屏、顶栏淡出、背景转黑），**再**请求横屏方向。这样旋转发生时，UI 已经处于全屏形态，没有"从带顶栏的竖屏布局突然变成横屏全屏"的跳变。

`isLandscape` / `isCompactWidth` 参数可保留但不再参与判定（或直接删除，同步改调用点）。

> 这会改变 `PlayerHelpersTest.resolveEffectiveFullscreen`（`:379-465`）的全部断言，必须同步重写。

### 2. 拆分"预置全屏样式"与"请求方向"

`PlayerHelpers.kt:331-342` 的 `setFullscreen(true)` 目前一次做完四件事（黑底、隐藏系统栏、cutout、requestedOrientation）。拆成两个阶段：

```kotlin
/** 阶段一：只做视觉预置，不请求方向 */
internal fun applyFullscreenChrome(activity: Activity, fullscreen: Boolean)

/** 阶段二：请求方向（必须在预淡出动画结束后调用） */
internal fun requestFullscreenOrientation(activity: Activity, landscape: Boolean)
```

`DetailComponents.kt:742` 的 `FullscreenSystemUiSync` 改为：
- 进入全屏：先 `applyFullscreenChrome(true)`，**不**请求方向。
- 退出全屏：`requestFullscreenOrientation(portrait)` 可立即调用（退出方向不需要淡出保护）。

### 3. 顶栏改为可动画（`DetailScreen.kt:611-623`）

```kotlin
// 现状：else if (!displayAsFullscreen) { renderTopAppBar() }  —— 硬切
// 改为：
AnimatedVisibility(
    visible = !displayAsFullscreen,
    enter = fadeIn(Motion.FadeThrough) + slideInVertically { -it / 6 },
    exit = fadeOut(Motion.Overlay) + slideOutVertically { -it / 6 }
) {
    renderTopAppBar()
}
```

正文区域同理包一层 `AnimatedVisibility`。这样旋转前顶栏与正文已经淡出，用户看到的是"内容退场 → 播放器铺满 → 旋转"。

### 4. 播放器 bounds 四边插值（`DetailScreen.kt:1120-1126`）

**核心：绝不要分别 animate width 与 height**，那正是"中间态比例失真"的来源。

改为对四条边同时插值：

```kotlin
val density = LocalDensity.current
val target = if (displayAsFullscreen) FullscreenBounds else InlineBounds
val left   by animateDpAsState(target.left,   tween(ROTATION_BOUNDS_MS, easing = FastOutSlowInEasing))
val top    by animateDpAsState(target.top,    tween(ROTATION_BOUNDS_MS, easing = FastOutSlowInEasing))
val right  by animateDpAsState(target.right,  tween(ROTATION_BOUNDS_MS, easing = FastOutSlowInEasing))
val bottom by animateDpAsState(target.bottom, tween(ROTATION_BOUNDS_MS, easing = FastOutSlowInEasing))

Box(
    Modifier
        .offset(left, top)
        .size(width = right - left, height = bottom - top)
) { PlayerArea() }
```

要点：
- 四条边用**同一时长、同一 easing**，保证中间态是"连续缩放"而不是"先宽后高"。
- `PlayerView` 的 `resize_mode=fit` 会在容器内保持视频宽高比并加黑边，因此容器比例变化**不会**拉伸画面——只会让黑边收放。这正是 YouTube 的观感。
- `ROTATION_BOUNDS_MS` 建议 **220ms**（与 `Motion.FadeThrough` 一致）。

### 5. 触发顺序（关键）

```kotlin
// DetailScreen 内
LaunchedEffect(requestedFullscreen) {
    if (requestedFullscreen) {
        isRotationTransitioning = true
        delay(CHROME_FADE_MS)                 // 160ms，等顶栏/正文淡出完成
        activity.requestFullscreenOrientation(landscape = true)
    } else {
        activity.requestFullscreenOrientation(landscape = false)
        // 退出全屏可立即恢复 chrome
    }
}
```

**不要**在点击瞬间就请求方向——那会让系统旋转与 Compose 淡出同时发生，顶栏在旋转过程中仍然可见。

### 6. `isRotationTransitioning` 覆盖完整动画

现状 `DetailScreen.kt:308-316` 的 450ms 兜底偏短且与动画无关。改为：

```kotlin
isRotationTransitioning = true
// 覆盖：chrome 淡出 160ms + 方向切换 + bounds 插值 220ms + 余量
delay(CHROME_FADE_MS + ROTATION_BOUNDS_MS + 120)
isRotationTransitioning = false
```

`VideoPlayer` 内约 10 处 `!isRotationTransitioning` 门控依赖此标志；若提前置 false，控件会在动画中途闪现。

### 7. 黑闪防控（不换 SurfaceView 的前提下）

- `PlayerView` 始终是 `PlayerArea` 的首个子节点，**不换树**（`DetailScreen.kt:1099-1101` 现状已满足），保持。
- `Scaffold` 背景动画到黑（`:505-516` 已有）保留，确保旋转期间窗口底色为黑，避免白底穿帮。
- 若仍有黑帧，可在 `PlayerArea` 上叠一层"最后一帧快照"（`TextureView.bitmap` 缓存 → `Image`），旋转期间显示、新帧到达后淡出。**仅在实测有黑帧时再做**，不要提前引入。

## 受影响测试

| 测试 | 影响 |
| --- | --- |
| `app/src/test/.../PlayerHelpersTest.kt:379-465` | `resolveEffectiveFullscreen` 全部断言需重写（语义从"等横屏"变为"立即生效"） |
| `app/src/test/.../DetailFullscreenBackTest.kt` | 依赖 `FullscreenBackFallback`；`isRotationTransitioning` 时长变化可能影响返回时序 → 需回归 |
| `app/src/test/.../PlayerControlsTest.kt` / `PlayerOverlaysTest.kt` | 若重构顶部标题栏容器 → 需回归 |
| `app/src/test/.../DetailVersionSwitchTest.kt` | 依赖播放器节点稳定；bounds 插值不改变节点结构 → 应通过 |

## 需新增测试

**单元测试**：

1. `ResolveEffectiveFullscreenTest`（替换旧断言）：
   - `requested=true, landscape=false` → **true**（新语义）
   - `requested=true, landscape=true` → true
   - `requested=false` → false（无论方向）
2. `FullscreenChromeSplitTest`：`applyFullscreenChrome(true)` 不改变 `requestedOrientation`；`requestFullscreenOrientation(landscape=true)` 才设为 `SENSOR_LANDSCAPE`。

**仪器测试**：

3. `RotationTopBarFadeTest`：点全屏后 **0–160ms 内**截图，断言顶栏透明度 < 0.3（已淡出）；旋转完成后断言顶栏不存在。
4. `RotationNoStretchTest`：在 bounds 插值期间（220ms 窗口内）连续采样播放器容器宽高比，断言视频内容区宽高比始终 ≈ 源宽高比（±2%），即无拉伸。
5. `RotationBackTest`：横屏按返回 → 断言先回竖屏、顶栏恢复、播放位置不丢。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*ResolveEffectiveFullscreen*" --tests "*DetailFullscreen*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.ui.screens.detail.RotationNoStretchTest
```

## 风险

- **`configChanges` 下窗口旋转不可局部抵消**是硬约束。本包通过"先淡出"让顶栏视觉上不参与旋转，但**物理上窗口仍在转**。若用户期望"顶栏完全不动"，只能走独立窗口方案（违反单 Activity 规范，本包不做）。
- **`resolveEffectiveFullscreen` 语义变更**影响面最大：竖屏点全屏会立即铺满并隐藏顶栏，再旋转。若用户觉得"竖屏先铺满"这一步多余，可把 `CHROME_FADE_MS` 压到 80ms 让过渡更快。
- **HDR 不回退**（D4 已确认接受）。本包不改善 HDR，也不使其更差。
- `TextureView` 在部分机型上连续 resize 会掉帧；若实测 bounds 插值不流畅，退化方案是"仅对 top/bottom 插值、宽度保持填满"，仍比硬切好。

## 前置依赖

**必须**在 `08-pip-applock.md` 之后（`DetailScreen` 的 PiP 布局分支与全屏分支共用 `displayAsFullscreen`，顺序反了会互相覆盖）。
