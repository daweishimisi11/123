# 11 · 首页滑动冲突与误触切站

覆盖问题 **#10**。必须在 `04-haptics.md` 之后执行（共用 `SiteSwipeGesture.kt`）。

> **红线**：`siteHorizontalSwipe`（72dp）生产未挂载、仅测试使用，不要误删；本包只改 `excludeFromSiteSwipe` 与 guard。

## 目标

1. 首页轮播图、"继续观看"的左右滑**不再失灵**。
2. **不再误触发**全屏左右滑切站。

## 已确认的手势层级与根因

### 层级树

```
HomeScreen.kt:212  SiteHorizontalPager
└ HorizontalPager :229            ← 唯一生产级"全屏切站"手势（scrollable, Main）
  │  pageSpacing = 12.dp :233
  │  snapPositionalThreshold = 0.35f :234
  └ Box :242  guardParentPagerSwipe :253（pointerInput, Main）
    └ Crossfade → PullToRefreshBox :253（nestedScroll，仅竖直）
      └ LazyVerticalGrid :392（竖直 scrollable, Main）
        ├ item: FeaturedPager :691
        │   └ HorizontalPager :728（scrollable, Main）
        │       .excludeFromSiteSwipe :734（pointerInput, Initial）
        │       .pointerInput(Unit) :735（Main，记录 lastTouchAt）
        │       └ 指示点 Row :774   ← ❌ 未标记
        ├ item: ContinueWatchingSection :804
        │   ├ 标题 Row :811         ← ❌ 未标记
        │   └ LazyRow :812 .excludeFromSiteSwipe :813（Initial）
        ├ CategoryChips LazyRow :606 .excludeFromSiteSwipe :607
        └ PaginationBar :538 .excludeFromSiteSwipe :543
```

### 机制说明

- `excludeFromSiteSwipe`（`SiteSwipeGesture.kt:50`）在 **Initial** 阶段记录按下指针 id（`:53-54`），抬手清空（`:58-63`）。它本身**不消费**事件，只是"打标记"。
- `guardParentPagerSwipe`（`:130`）在 **Main** 阶段 `awaitFirstDown(requireUnconsumed = false)`（`:132`），若命中 `edgeBlocked`（36dp / 系统手势区，`:134-135`）或 `childBlocked`（`:136`）才继续；每帧 Main 轮询，仅当 `!isConsumed && |dx| > touchSlop*0.5 && |dx| > |dy|` 时 `consume()`（`:147-148`）。
- 由于 Main 阶段子先父后，内层 `Box` 的 guard 先于外层 `Pager` 执行 → 在 guard 里 `consume()` 能阻止切站。

### 明确结论（回答"是否父组件抢占"）

**不存在**"父组件在 Initial 就 consume"，也**不存在**"父组件抢在子组件之前"。guard 在 Main、子组件先执行。真正的问题是三点：

| # | 问题 | 后果 |
| --- | --- | --- |
| 1 | guard 是**节点 bounds 白名单**，覆盖不全：轮播指示点行（`:772-798`）、继续观看标题（`:811`）、栅格 10dp 间距、12dp `pageSpacing`（`:233`）全未标记 | 这些位置横滑被外层 Pager 接管 → **失灵** |
| 2 | 子组件**不可滚动时**（继续观看 ≤2 张、胶囊不满屏），guard 仍锁死外层，子组件又不消费 | 手势死区 → **失灵** |
| 3 | 外层 Pager **无位移下限**（`PagerSnapDistance` 默认 `atMost(1)`，超过 fling 速度即翻页），且 guard 只在 `\|dx\|>\|dy\|` 时消费，竖直主导的斜向滑动不消费 | 斜向滑动被 Pager 吃掉 → **误触** |

### 现有缓解与不足

已存在：指针标记白名单、36dp/系统手势边缘排除、0.5×slop 提前消费、多指退出（`:331`，仅 `siteHorizontalSwipe`）。

不足：guard 判"区域"而**不判"子级能否滚动"**；无速度门槛；**全仓无 `nestedScroll` 连接、无 `userScrollEnabled=false`**。

### 半死代码提醒

`SiteSwipeGesture.kt:289` 的 `Modifier.siteHorizontalSwipe`（72dp 阈值，`:295`）**生产代码未挂载**，仅 `SiteSwitcherPillTest.kt:96` 使用。本包不改造它，但改动 `SiteSwipeGesture.kt` 时不要误删，否则测试编译失败。

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/ui/components/SiteSwipeGesture.kt` | `excludeFromSiteSwipe` 增加 `enabled` 参数；guard 增加竖直主导分支 |
| `app/src/main/java/com/av123/video/ui/screens/home/HomeScreen.kt` | 扩大标记覆盖、按可滚动性动态传入 `enabled` |
| `app/src/main/java/com/av123/video/ui/screens/channels/ChannelsScreen.kt` | 适配 guard 签名（`:187` 现用 `_` 丢弃） |

## 修改要点

### 1. `excludeFromSiteSwipe` 增加 `enabled`（`SiteSwipeGesture.kt:50`）

```kotlin
fun Modifier.excludeFromSiteSwipe(enabled: Boolean = true): Modifier = if (!enabled) this else
    this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            markChildBlocked(down.id)          // 现有实现
            // …现有抬手清空逻辑（:58-63）
        }
    }
```

关键：`enabled = false` 时**完全不挂 modifier**，让外层 Pager 正常接管。这解决"子组件不可滚动却锁死外层"的死区。

### 2. guard 增加竖直主导分支（`SiteSwipeGesture.kt:147`）

```kotlin
// 现状：仅水平主导时消费
if (!change.isConsumed && abs(dx) > touchSlop * 0.5f && abs(dx) > abs(dy)) change.consume()

// 改为：
val horizontalDominant = abs(dx) > abs(dy)
val verticalDominant = abs(dy) > abs(dx) * 1.2f
if (!change.isConsumed) {
    when {
        // 已锁定子级：横滑给子级，消费掉避免外层 Pager 抢
        childBlocked && horizontalDominant && abs(dx) > touchSlop * 0.5f -> change.consume()
        // 竖直主导：无论是否标记，都消费，避免斜向滑动被外层 Pager 误判
        verticalDominant && abs(dy) > touchSlop * 0.5f -> change.consume()
        else -> Unit
    }
}
```

`1.2f` 的滞回区间（`|dy|` 需明显大于 `|dx|`）避免纯水平滑动被误吃。

### 3. 扩大标记覆盖（`HomeScreen.kt`）

| 位置 | 现状 | 改为 |
| --- | --- | --- |
| 轮播指示点 Row `:774` | 未标记 | 给整个 `FeaturedPager` **外层容器**加标记（`:691` 的 item 内容根节点），而不是只给 `HorizontalPager` 本体（`:734`） |
| 继续观看标题 `:811` | 未标记 | 给 `ContinueWatchingSection` 整段（`:804`）的根容器加标记 |
| 12dp `pageSpacing` `:233` | 无归属 | 标记到每个 page 的内容根容器上；间距本身属 Pager，无法标记，靠第 2 条的竖直分支兜底 |
| 栅格 10dp 间距 | 未标记 | 不需要处理：间距区域点击无子级，横滑由 Pager 接管是**期望行为**（此处本就该切站） |

原则：**标记"语义区块"而非"可滚动组件"**。用户心理模型是"我在轮播图区域里滑"，不是"我在 Pager 组件上滑"。

### 4. 动态 `enabled`（解决死区）

```kotlin
// 继续观看
val canScroll = continueWatchingItems.size > 2   // 或更精确：估算总宽 > 容器宽
LazyRow(modifier = Modifier.excludeFromSiteSwipe(enabled = canScroll))

// 分类胶囊
val chipsCanScroll = chipsTotalWidthDp > containerWidthDp
LazyRow(modifier = Modifier.excludeFromSiteSwipe(enabled = chipsCanScroll))
```

若无法精确测量宽度，退化为按数量阈值（≥3 个即认为可滚动），并在注释中说明。

**注意**：`enabled` 变化会导致 modifier 重挂 → `pointerInput(Unit)` 的 key 建议改为 `pointerInput(enabled)`，否则状态可能残留。

### 5. `ChannelsScreen.kt:187` 适配

该处 `SiteHorizontalPager(...) { _ -> … }` 用 `_` 丢弃了 guard 回调。若 guard 签名变化（新增参数），需同步适配。**这是本包唯一需要碰的非首页文件**，改动应仅限编译适配，不改行为。

### 6. 不采用的方案（记录理由）

- **`nestedScroll` 协商**：`HorizontalPager` 不参与 nested scroll，接不上。
- **`userScrollEnabled = false` 动态切换**：需要在手势开始前就知道方向，而 Compose 无法在 down 时判定；切换会导致 Pager 状态重置。
- **改 `PagerSnapDistance`**：`atMost(1)` 已是默认，调小会让"快速一甩"失效，与"更跟手"目标冲突。

## 受影响测试

| 测试 | 影响 |
| --- | --- |
| `app/src/test/.../SiteSwitcherPillTest.kt:127-158` | 断言子区/边缘/非循环行为。`excludeFromSiteSwipe` 加 `enabled` 后默认 `true` → 应通过；新增竖直分支后需补用例 |
| `app/src/test/.../SiteNavigationComponentsTest.kt:32-55` | 以 72f px 断言 `-71` 不触发，针对 `siteHorizontalSwipe`（测试专用），本包不改该函数 → 通过 |
| `app/src/androidTest/.../SiteSwitcherPillTest.kt:190` | 使用 `SiteHorizontalPager`，签名不变 → 通过 |

## 需新增测试

**单元测试**（手势判定逻辑建议抽成纯函数便于测）：

1. `SiteSwipeGuardDecisionTest`：给定 `(dx, dy, touchSlop, childBlocked)` → 断言是否 `consume`

| dx | dy | childBlocked | 期望 consume |
| --- | --- | --- | --- |
| 60 | 5 | true | **true**（子级横滑，锁住外层） |
| 60 | 5 | false | false（让 Pager 切站） |
| 10 | 60 | false | **true**（竖直主导，防误触） |
| 50 | 50 | false | false（滞回区间，不干预） |
| 3 | 3 | true | false（未过 slop） |

2. `ExcludeFromSiteSwipeEnabledTest`：`enabled = false` 时不记录 childBlocked。

**仪器测试**：

3. `HomeBannerSwipeTest`：在轮播图上从左向右滑 200dp → 断言轮播页变化且**站点未切换**。
4. `HomeContinueWatchingSwipeTest`：在"继续观看"标题行上横滑 → 断言不切站。
5. `HomeDiagonalSwipeTest`：在竖直列表上做 `dx=40, dy=200` 的斜向滑动 → 断言**不切站**。
6. `HomeDeadZoneTest`：继续观看只有 1 个条目时横滑 → 断言**切站生效**（不再死区）。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*SiteSwipe*" --tests "*SiteNavigation*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.ui.screens.home.HomeDiagonalSwipeTest
```

## 风险

- **`SiteSwipeGesture.kt` 是跨页面共享组件**：`HomeScreen.kt:212`、`ChannelsScreen.kt:187` 都在用。改 guard 逻辑会影响频道页的切站手感，必须在两个页面都回归。
- **竖直主导分支可能吃掉"斜着滑切站"**：用户快速斜滑时可能觉得切站变迟钝。`1.2f` 滞回与 `touchSlop*0.5` 门槛需要实机调；若过严，降到 `1.1f`。
- **`enabled` 动态切换导致 modifier 重挂**：如果切换发生在手势进行中，可能丢事件。必须保证 `enabled` 只依赖内容数量（不在手势中途变化）。
- 标记"语义区块"后，轮播图区域的横滑**完全**由内层 Pager 处理；若内层 Pager 只有 1 页（单张 banner），横滑会无响应（既不给内层也不给外层）。这是**预期取舍**：单张 banner 区域横滑不切站，比"误切站"好。若用户不接受，需为 `FeaturedPager` 也加 `enabled = pageCount > 1`。

## 前置依赖

**必须**在 `04-haptics.md` 之后（04 会删除 `SiteSwipeGesture.kt:222` / `:342` 的 `haptics.tick()`，并可能删除 `:181` / `:297` 的 `val haptics`）。若顺序反了，本包改完的文件会被 04 再次覆盖。
