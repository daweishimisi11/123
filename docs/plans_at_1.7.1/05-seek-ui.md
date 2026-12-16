# 05 · 横竖屏进度条与时间胶囊几何/文案重构

覆盖问题 **#9**。必须在 `04-haptics.md` 之后执行（共用 `VideoPlayer.kt`）。

> **红线**：呼出态若拿不到拖动起点的 delta，就隐藏胶囊，不要回退显示绝对时间（底栏已有同步时间）。

## 目标

1. 时间胶囊水平中心**严格绑定轨道内滑块圆心**，两端防裁切。
2. 垂直间距按 `max(默认圆点半径, 头像半径) + 固定安全间距` **动态计算**，消除与头像干涉。
3. 分场景文案：呼出 UI（横/竖）与未呼出-横屏，胶囊**只显示 `+/- 秒数`**；未呼出-竖屏保持现状。
4. 未呼出-横屏：进度条适当缩短，左右两侧分别显示**当前目标时间**与**总时间**，用等宽数字 `tnum`。

## 已确认的几何事实（错位原因已定位到行）

```
PlayerControls Column(BottomCenter, padding top=36dp / bottom=8dp)   PlayerControls.kt:302-324
└ PlayerProgressSlider                                                :335
  └ Layout(自定义)                                                    PlayerControlComponents.kt:369
    ├ Box(height = max(28dp, avatarSizeDp))     ← 轨道+滑块         :362-375
    └ AnimatedVisibility(isDragging)
       └ SeekTimeBubble(timeText = 绝对时间)    ← 只有绝对时间      :491
```

| 事实 | 位置 | 数值 |
| --- | --- | --- |
| 呼出态胶囊水平中心 | `PlayerControlComponents.kt:503-504` | `radiusPx + value*(w-2*radiusPx)` **正确** |
| 呼出态胶囊垂直 | `PlayerControlComponents.kt:508-510` | `-h - bubbleGap(6dp) - thumbOverflowTopPx` **正确** |
| 未呼出态胶囊水平中心 | `VideoPlayer.kt:1165` | `constraints.maxWidth * fraction` ← **错**，未扣滑块半径 |
| 未呼出态胶囊底距 | `PlayerHelpers.kt:864-873` | 写死 `84 / 46 / 4` dp |
| MiniSeekOverlay 高度 | `VideoPlayer.kt:1186-1189` | `max(54dp, avatarSize*1.25 + 16dp)`；头像 42dp 时 = **68.5dp** |
| MiniSeekOverlay 内边距 | `VideoPlayer.kt:1191-1197` | `horizontal=12dp, vertical=8dp` |
| 默认圆点直径 | `PlayerControlComponents.kt:133-134` | 14dp，拖动缩放 1.25 |
| `tnum` 使用范围 | 全项目**仅** `PlayerOverlays.kt:605` | 其余时间文本均未用 |

**垂直干涉的确切数值证据**：未呼出-横屏时胶囊底距 **46dp**，而 MiniSeekOverlay 高 **68.5dp** → 胶囊落进头像区，重叠 **22.5dp**。

**水平错位的确切原因**：`VideoPlayer.kt:1165` 用整宽百分比当圆心，正确应为 `r + fraction*(w-2r)`；两端虽被 `coerceIn` 夹住，但中段最多偏 ±r（头像 42dp 时 ±21dp）。

## 边界决策

| 场景 | 进度条 | 头像圆点 | 胶囊内容 | 左右时间文本 |
| --- | --- | --- | --- | --- |
| 呼出 UI - 竖屏 | 保持 | 保持 | **只显示 `+/- 秒数`** | 底部已有同步时间，不加 |
| 呼出 UI - 横屏 | 保持 | 保持 | **只显示 `+/- 秒数`** | 底部已有同步时间，不加 |
| 未呼出 - 竖屏 | **无（保持现状）** | 无 | **保持现状**（绝对 + delta） | 无 |
| 未呼出 - 横屏 | **缩短**（左右留出时间文本） | 有 | **只显示 `+/- 秒数`** | **左=当前目标时间，右=总时间，`tnum`** |

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/ui/components/player/PlayerHelpers.kt` | 重写底距函数为动态几何 |
| `app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt` | 未呼出胶囊水平中心 + MiniSeekOverlay 缩短与左右时间 |
| `app/src/main/java/com/av123/video/ui/components/player/PlayerControlComponents.kt` | 胶囊文案模式 + `tnum` |
| `app/src/main/java/com/av123/video/ui/components/player/PlayerOverlays.kt` | `SeekTimeBubble` 支持 delta-only |
| `app/src/main/java/com/av123/video/ui/components/player/PlayerControls.kt` | 呼出态底距改用动态值 |

## 修改要点

### 1. 统一几何常量与动态底距（`PlayerHelpers.kt`）

把 `resolveHorizontalSeekBubbleBottomPaddingDp(isControllerVisible, isFullscreen)` 重写为按几何计算：

```kotlin
/** 胶囊与滑块/头像之间固定安全间距 */
internal const val SEEK_BUBBLE_SAFE_GAP_DP = 10

/** 默认圆点半径（未启用头像时的滑块半径） */
internal const val DEFAULT_PROGRESS_THUMB_RADIUS_DP = 7f

/**
 * 横滑 Seek 胶囊底距（dp）：胶囊底边 = 滑块圆心 + max(圆点半径, 头像半径) + 安全间距。
 * - 呼出态：锚点 = 控制栏底部内边距 + 进度条容器高度 + 半径 + gap
 * - 未呼出-横屏：锚点 = MiniSeekOverlay 整体高度 + gap
 * - 未呼出-竖屏：保持 4dp 贴底
 */
internal fun resolveHorizontalSeekBubbleBottomPaddingDp(
    isControllerVisible: Boolean,
    isFullscreen: Boolean,
    avatarSizeDp: Int,
    sliderContainerHeightDp: Float,
    controlsBottomInsetDp: Float = 8f,
    miniOverlayHeightDp: Float = 0f
): Int
```

计算规则：

- `thumbRadius = max(DEFAULT_PROGRESS_THUMB_RADIUS_DP, avatarSizeDp / 2f)`
- 呼出态：`controlsBottomInsetDp + sliderContainerHeightDp + thumbRadius + SEEK_BUBBLE_SAFE_GAP_DP`
- 未呼出-横屏：`miniOverlayHeightDp + SEEK_BUBBLE_SAFE_GAP_DP`
- 未呼出-竖屏：`4`

> 呼出态当前等效 84dp。按新公式（8 + 42 + 21 + 10 = 81dp）会略微下移，属预期微调；若与底部按钮行重叠，则把 `controlsBottomInsetDp` 改为实测的「按钮行高度 + 8dp」，不要退回写死值。

`miniOverlayHeightDp` 必须由**同一函数**产出，供 `VideoPlayer` 与底距计算共用，避免两处各算一遍再次漂移：

```kotlin
internal fun resolveMiniSeekOverlayHeightDp(useActressAvatar: Boolean, avatarSizeDp: Int): Float =
    if (useActressAvatar) maxOf(54f, avatarSizeDp * 1.25f + 16f) else 54f
```

### 2. 未呼出胶囊水平中心（`VideoPlayer.kt:1150-1172`）

```kotlin
// 现状（错）
val centerX = (constraints.maxWidth * fraction).roundToInt()

// 改为
val thumbRadiusPx = resolveThumbRadiusDp(avatarSizeDp, useActressAvatar).dp.roundToPx()
val centerX = (thumbRadiusPx + fraction.coerceIn(0f, 1f) *
        (constraints.maxWidth - thumbRadiusPx * 2)).roundToInt()
```

两端仍保留 `coerceIn(0, maxWidth - bubbleWidth)` 防裁切。外层 12dp `horizontal` padding 保持不变（与 MiniSeekOverlay 的 12dp 内边距对齐，改任一处都必须同步）。

### 3. 未呼出-横屏：缩短进度条 + 左右时间（`VideoPlayer.kt` MiniSeekOverlay）

1. 高度改用 `resolveMiniSeekOverlayHeightDp(...)`。
2. 轨道左右各留出时间文本宽度：把现有 `.padding(horizontal = 12.dp, vertical = 8.dp)` 改为
   `.padding(start = 12.dp + SIDE_TIME_WIDTH, end = 12.dp + SIDE_TIME_WIDTH, vertical = 8.dp)`
   `SIDE_TIME_WIDTH` 建议 44dp（容纳 `99:59` 级别文本），需实机确认。
3. 新增左右两个时间 `Text`，绝对定位在轨道两侧、与轨道垂直居中：

```kotlin
Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(
        text = formatDuration(seekTargetMs),
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = Color.White.copy(alpha = 0.9f)
    )
    Text(
        text = formatDuration(progressState.durationMs),
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = Color.White.copy(alpha = 0.6f)
    )
}
```

`fontFeatureSettings = "tnum"` 是本项硬要求：否则拖动时数字宽度变化会让进度条抖动。

### 4. 胶囊文案模式（`PlayerOverlays.kt` `SeekTimeBubble`）

现有签名 `SeekTimeBubble(timeText: String, deltaText: String? = null)` 扩展为：

```kotlin
SeekTimeBubble(
    timeText: String? = null,      // null = 不显示绝对时间
    deltaText: String? = null
)
```

规则：两者皆空时不渲染；只有 `deltaText` 时只显示 `+12s` / `-8s`（沿用 `formatSeekDeltaSeconds`）。同时给时间文本加 `fontFeatureSettings = "tnum"`。

### 5. 分场景接线

| 调用点 | 改动 |
| --- | --- |
| `PlayerControlComponents.kt:491`（呼出态拖动胶囊） | 改为 `SeekTimeBubble(timeText = null, deltaText = formatSeekDeltaSeconds(...))`；**注意拖动场景的 delta 需相对拖动起点计算**，若当前只有 `previewPositionMs` 无起点，则退化为只显示 `deltaText = null` 的空胶囊（宁可不显示，也不要显示重复的绝对时间） |
| `VideoPlayer.kt:1150`（未呼出横滑胶囊） | 按 `isFullscreen` 分支：横屏 → 只传 `deltaText`；竖屏 → 保持 `timeText + deltaText` |
| `PlayerControls.kt:302-324` | 底距改调新函数，传入 `avatarSizeDp` / `containerHeight` |

> 呼出态「底部已有同步时间」指的是底栏的 `"pos / dur"`（`PlayerControlComponents.kt:108-131`），因此胶囊不再重复绝对时间是合理的。若拖动时无法得到 delta，则**隐藏胶囊**而不是回退到绝对时间，避免与底栏信息重复。

### 6. 全局 `tnum`

`PlaybackTimeText`（`PlayerControlComponents.kt:108-131`）、`SeekTimeBubble`、新增左右时间文本，全部加 `fontFeatureSettings = "tnum"`。这是"拖动时进度条不抖"的关键。

## 受影响测试

| 测试 | 影响 |
| --- | --- |
| `app/src/test/.../PlayerHelpersTest.kt:593-611` | **硬断言 84 / 46 / 4**，函数签名变更后必须重写为按新公式断言 |
| `app/src/test/.../PlayerHelpersTest.kt:586-591` | 断言竖屏头像尺寸 `ceil(9/16)`，**不变** |
| `app/src/test/.../PlayerControlsTest.kt` | 只断言按钮/文案存在性，未断言胶囊位置 → 大概率通过 |
| `app/src/test/.../PlayerOverlaysTest.kt` | `SeekTimeBubble` 签名变更（`timeText` 可空）→ 需补 null 分支用例 |

## 需新增测试

**单元测试**（`PlayerHelpersTest`）：

1. `resolveHorizontalSeekBubbleBottomPaddingDp`：
   - 呼出态 + 头像 42dp + 容器 42dp → `8 + 42 + 21 + 10 = 81`
   - 未呼出-横屏 + 头像 42dp + overlay 68.5dp → `68.5 + 10 = 78.5`（取整 79）
   - 未呼出-竖屏 → `4`
   - 头像 16dp（最小值）→ `thumbRadius = max(7, 8) = 8`，验证 `max()` 生效
2. `resolveMiniSeekOverlayHeightDp`：`useActressAvatar=false` → 54；`=true, avatar=42` → 68.5；`=true, avatar=16` → 54（下限生效）
3. `resolveThumbRadiusDp`：头像关闭 → 7；头像 42 → 21；头像 16 → 8

**仪器测试**：

4. `SeekBubbleAlignmentTest`：未呼出-横屏，把进度拖到 0% / 50% / 100%，断言胶囊水平中心与滑块中心偏差 ≤ 1dp，且胶囊完整在屏内（左右不裁切）。
5. `SeekBubbleNoOverlapTest`：未呼出-横屏，断言胶囊底边 ≥ MiniSeekOverlay 顶边 + 安全间距（用 `getUnclippedBoundsInRoot` 比对）。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*PlayerHelpers*" --tests "*PlayerOverlays*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.ui.components.player.SeekBubbleAlignmentTest
```

## 风险

- **`resolveHorizontalSeekBubbleBottomPaddingDp` 签名变更**会波及 `PlayerControls.kt` 与 `VideoPlayer.kt` 全部调用点，编译期即可暴露，无隐藏风险。
- 未呼出-横屏缩短轨道后，缓存分片着色条（`SegmentCacheState`）的宽度映射必须同步用新的可用宽度，否则缓存条会错位。实施时确认 `cachedSlots` 的绘制也基于同一 `constraints.maxWidth`。
- `SIDE_TIME_WIDTH` 若偏小，`99:59` 以上时长会被截断；偏大则轨道过短。建议 44dp 起步，实机按最长时间文本调。

## 前置依赖

**必须**在 `04-haptics.md` 之后（`VideoPlayer.kt` 的裸调用行与本节改动区不重叠，但按文件串行规则处理）。
