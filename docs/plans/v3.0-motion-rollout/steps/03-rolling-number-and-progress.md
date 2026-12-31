# 第 03 步（P0）：数字逐位滚动与进度条/环顺滑推进

> 前置依赖：[第 01 步](01-motion-tokens.md)。请先阅读上级 [README.md](../README.md) 的全局硬约束。

## 视觉与手感变化

- **观看统计页**：
  - 现在：进入页面或切换「全部空间 / 当前空间」时，顶部累计时长、连续/活跃天数、完成度圆形进度环与中间 `%`、分类偏好 Top 3 横条全部瞬间跳变，且缺少等宽数字防抖，位数变化时文字会轻微左右晃动。
  - 改完：进度环从 0° 顺滑扫到目标角度，**中间的数字与环同步逐位向上滚动**，百分号稳稳钉在原地不晃；切换统计范围时，**只有真正变化的数字位会滚动**（增加向上、减少向下）；分类偏好横条顺滑生长到目标比例。
- **离线与下载页 / 详情页离线抽屉**：
  - 现在：任务进度条和右侧百分比在分片完成时一格一格生硬蹦跳。
  - 改完：进度条像水流一样平滑滑向新位置，整型百分比顺滑翻滚（高频更新做节流，避免花眼）。
- **存储管理页**：
  - 勾选/取消勾选不同缓存分类时，底部「清理所选（XXX MB）」里的容量数字顺滑滚动到新总额，单位后缀稳稳对齐。
- **明确不做**：播放器拖拽进度条时的时间码**不做滚动**，保持即拖即变 + `tnum` 等宽对齐；本步不加常驻流光动画。

## 改动范围

1. **新增** `app/src/main/java/com/av123/video/ui/components/RollingNumber.kt`
   - 抽离可单测的纯函数：`splitNumberSlots(...)`（将前/后格式化文本拆分为前缀、等宽数字位与后缀，标记变化位、环绕方向，处理位数增减避免显示中间假值）。
   - 组件 `RollingNumberText`：
     - 固定 `fontFeatureSettings = "tnum"`，前/后缀静态固定不参与滚动。
     - 仅变化位在裁剪框内做竖向滚动（动画值在 `graphicsLayer { translationY }` 读取，避免逐帧重组）。
     - 支持 `trend`（自动按数值升降决定方向，或显式覆盖）与打断续接（不跳回起点）。
     - 读屏无障碍仅播报完整最终文案，不逐位乱读。
     - 系统关闭动画 / 减弱动态时直接显示终值。
2. **观看统计页** `app/src/main/java/com/av123/video/ui/screens/stats/StatsScreen.kt`
   - `HeroCard`（L453 起）：补齐 `tnum`；累计/连续/活跃天数在首次进入或切换 `scope` 时平滑滚数（重组不重复播放）。
   - `CompletionCard`（L727 起，`drawArc` L751-L769，百分比文本 L771）：用同一进度动画源驱动圆弧 `sweepAngle` 与 `RollingNumberText`（`%` 固定不晃，补 `tnum`）。
   - `CategoryCard`（L855 附近）：`LinearProgressIndicator` 改为平滑过渡到目标占比并补 `tnum`。
3. **离线与下载卡片**
   - `app/src/main/java/com/av123/video/ui/screens/downloads/DownloadsCards.kt`（L1147-L1166）：`LinearProgressIndicator` 使用 `animateFloatAsState(task.progress, Motion.NumberSpring)`；`$pct%` 接入 `RollingNumberText`（对连续更新做适当节流，仅整数变化时滚）。
   - `app/src/main/java/com/av123/video/ui/screens/detail/DetailOfflineComponents.kt`（L375-L395）：`LinearProgressIndicator` 接入平滑跟随；`${task.completedSegments}/${task.totalSegments} · $pct%` 保持 `tnum` 防抖。
4. **存储管理页** `app/src/main/java/com/av123/video/ui/screens/storage/StorageScreen.kt`（底部清理按钮）
   - 勾选分类变化时，按钮内字节数值使用 `RollingNumberText` + `tnum` 平滑更新，单位后缀不晃。
5. **单元测试**：新增 `RollingNumberLogicTest.kt`，覆盖 Slot 拆分、仅变化位标记、9→10 增位、10→9 减位、0→100 与升降方向判断。

## 验收标准

- 9% → 10% 或 99% → 100% 变化时，百分号与相邻文案不横向抖动。
- `StatsScreen` 进页动画只播一次，切 Tab 返回不无故重播；切换「全部/当前空间」能平滑滚动。
- 系统关闭动画后，所有数字与进度环直接显示终值。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`。
- 建议提交：`feat(ui): 新增逐位滚动数字组件并平滑统计与下载进度`（仅本地提交，不推送）。
