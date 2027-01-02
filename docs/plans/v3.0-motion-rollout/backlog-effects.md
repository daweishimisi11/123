# 动效待做清单（长期打磨池）

> 定位：存放**思路认可、但视觉形态/手感尚未对齐**的动效创意，不与当前批次捆绑实施，留待后续单独设计稿或真机调参打磨。
>
> 上级记录：[v3.0 动效评审结论与待实施汇总](followup-decisions.md)

---

## 1. ClickSpark 点击微粒子（原演示 #16）

- **状态**：🧊 暂存待打磨（不进当前批次）
- **借鉴来源**：React Bits `ClickSpark`（`layer=back`）
- **当前顾虑**：现有 HTML 演示里的「8 颗等距圆点径向炸开」偏简单/生硬，与预期效果存在较大差距；暂不急于落入代码。
- **拟作用位置**（待定）：仅限低频正向单点动作，例如详情页收藏按钮、备份导出/导入完成态（绝不铺满列表或常规导航按钮）。
- **后续打磨方向（下次设计前先确认）**：
  1. **形态**：圆点 vs 细短射线（stroke）vs 空心圆环扩散 vs 混合微粒；
  2. **颜色**：纯主题色单色 vs 主题色 + 浅粉双色渐变；
  3. **物理与节奏**：是否有轻微重力下坠、错峰延迟、速度衰减曲线，以及总时长（建议 `350~520ms`）；
  4. **层级与位置**：严格置于按钮底层（`layer=back`），不遮挡文案与图标，也不改变按钮热区尺寸。
- **依赖与性能预期**：纯 Compose `Canvas` 短时一次性绘制，**无新依赖**；点击瞬间启动、结束即停，**几乎无常驻计算负担**（遵循系统动画缩放降级与 `!LocalTabActive.current` / 离屏自动销毁）。

---

## 2. 下载进度条缓冲流光 & 完成态对勾弹出（原演示 #3）

- **状态**：🧊 暂存待打磨（不进当前批次）
- **借鉴来源**：Magic UI `Progress Bar`
- **拟作用位置**：
  - `app/src/main/java/com/av123/video/ui/screens/downloads/DownloadsCards.kt`（L1144-L1204）
  - `app/src/main/java/com/av123/video/ui/screens/detail/DetailOfflineComponents.kt`（L381-L405）
- **当前已完成部分**：两处进度条已接入 `animateFloatAsState` 平滑推进与失败 `error` 色；`DownloadsCards` 已接入 `RollingNumberText`。
- **待补充 / 打磨点**：
  1. 连接/缓冲阶段的低对比度横向流光（须严格受 `!LocalTabActive.current` 与系统动画缩放门控，切走 Tab 立即停播）；
  2. 下载完成瞬间封面/状态位的对勾弹出（pop-in）微交互；
  3. 视效果决定 `DetailOfflineComponents` 右侧百分比是否一并改用 `RollingNumberText`。
- **依赖与性能预期**：纯 Compose 绘制，**无新依赖**；流光属循环绘制，后续落地须在下载页核验帧率与功耗。

