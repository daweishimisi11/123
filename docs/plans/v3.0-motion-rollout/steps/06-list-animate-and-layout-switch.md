# 第 06 步（P1）：列表增删平滑补位与单双列切换过渡

> 前置依赖：[第 01 步](01-motion-tokens.md)（建议在完成阶段 1 基准复测后执行）。请先阅读上级 [README.md](../README.md) 的全局硬约束。

## 视觉与手感变化

- **搜索历史 / 收藏 / 关注列表**：
  - 现在：删除一条历史或收藏条目后，下方条目瞬间往上顶，像画面跳帧。
  - 改完：被删条目柔和淡出，下方内容平滑上移补位；新增条目自然腾出空间。
- **首页「单列 ↔ 双列」布局切换**：
  - 现在：切换时 `GridCells.Fixed(if (listLayout) 1 else 2)`（`HomeScreen.kt:440`）直接硬切，整屏内容闪烁重排。
  - 改完：切换时使用轻柔的淡入淡出/位置过渡，避免生硬闪烁与突然跳动（注意控制成本，避免在含 `hazeSource` 页面手写 `layer.record` 跳过 `drawContent()`）。

## 改动范围

1. 对支持增删的列表条目补充 `Modifier.animateItem(...)`（使用 `Motion.LayoutSpring` 位移与淡入淡出曲线）：
   - `app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt`（搜索历史项）
   - `app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesContent.kt`
   - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedSplitContent.kt`
   - 仅在稳定 `key` 且确实会增删的 `items(...)` 上启用，不对超长静态翻页瀑布流做额外重排开销。
2. `app/src/main/java/com/av123/video/ui/screens/home/HomeScreen.kt`（L440 附近）
   - 为单双列切换补充轻量过渡（如 `AnimatedContent` 仅包裹网格且保留滚动位置/状态映射正确，或评估 `animateItem`；**切勿**触发 `FloatingGlassHeader` / `hazeSource` 双份重录或白屏）。

## 验收标准

- 删除/撤销搜索历史与收藏条目平滑无错位。
- 首页切单列/双列流畅无白屏闪烁；`hazeSource` 顶底栏折射正常。
- 真机验证快速滑动列表无明显卡顿；如有条件用 `scripts/glass-gfx-bench.ps1` 核查 `home_scroll` 无明显回退。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`。
- 建议提交：`feat(ui): 为可增删列表补充补位动效并优化单双列切换过渡`（仅本地提交，不推送）。
