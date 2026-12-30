# 开源 UI 动效库调研与项目借鉴分析

> 调研范围：用户指定的 8 个开源 UI 动效库（liquid-glass-react、Motion、NumberFlow、dnd-kit、Animate UI、React Bits、Magic UI、Bézier Easing），以及补充检索的 Compose 原生新能力与社区新库。
>
> 结论定位：**借机制与交互模型，不搬实现**。本项目是原生 Android + Jetpack Compose（minSdk 33 / Compose BOM 2026.09 / Material3 1.5.0 / Haze 2.3.0），上述库均为 Web/React 生态，但其弹簧参数模型、布局让位、数字滚轮、拖拽落位、微交互状态机可以直接映射为 Compose 方案。

---

## 1. 结论摘要

项目目前的动效底座已经明显强于一般 Compose 应用：液态玻璃光学（`GlassStyles.kt`）、悬浮底栏物理（`DockPhysics.kt` / `FloatingGlassDock.kt`）、按压回弹（`ElasticPress.kt`）、基础动效 token（`Motion.kt`）都已成型。8 个库中真正存在**能力空白**、值得优先补齐的是以下 4 类：

1. **布局让位与退场（Motion）**：项目目前几乎全是「单值属性动画」，缺少「相邻元素平滑让位 / 列表增删平滑重排 / 共享元素」。
2. **数字逐位滚动（NumberFlow）**：统计页完成度、下载百分比、存储配额仍是静态文本直接跳变，进度环也是静态 `drawArc`。
3. **微交互状态机（Animate UI + Magic UI）**：复制按钮、下载/备份/更新等异步按钮缺少「空闲 → 进行中 → 成功/失败」的图标 morph 与宽度稳定过渡。
4. **拖拽让位与落位（dnd-kit）**：`GroupSortSheet` 已实现把手拖拽、边缘自动滚动与无障碍上下移，但邻项是瞬间换位、松手无落位动画、拖起态缺少放大/阴影层次。

优先级总表：

| 优先级 | 借鉴来源 | 落点 | 预期收益 | 风险 |
| :---: | :--- | :--- | :--- | :--- |
| **P0** | Motion（布局让位 / 弹簧模型） | `Motion.kt`、`GroupSortSheet.kt`、收藏/关注/历史列表、设置底栏面板 | 消除生硬跳变，统一手感 | 低（纯 UI 层） |
| **P0** | NumberFlow（数字滚轮） | 统计页完成度环与百分比、累计数据、下载百分比、存储配额 | 数据变化可感知、专业感强 | 低（纯展示） |
| **P0** | Bézier Easing（缓动 token 化） | `Motion.kt` 收拢 `FloatingGlassHeader` / `TopLevelTabHost` / `SettingsGlassPicker` 散落曲线 | 节奏一致、可调可控 | 极低 |
| **P0** | Animate UI + Magic UI（复制/进度/按钮状态） | `DiagnosticLogDialog`、`DetailComponents`、`DownloadsScreen`、备份/更新按钮 | 反馈明确，减少误触与不确定感 | 低 |
| **P1** | dnd-kit（拖拽让位与落位） | `GroupSortSheet.kt`（或引入 `sh.calvin.reorderable`） | 排序手感从「能用」到「顺滑」 | 中（手势/滚动冲突） |
| **P1** | Animate UI（开关与图标切换） | `HapticSwitch`、下载/收藏/静音/锁定等图标状态 | 细节质感提升 | 低 |
| **P1** | React Bits（标题入场 / 低速背景） | 关于页、统计总览标题、空态；个人页弥散光晕 | 品牌感与首屏记忆点 | 中（易过度设计） |
| **P2** | Motion（共享元素 `layoutId`） | 封面卡片 → 详情封面 / 预览弹窗、头像 → 创作者页 | 空间连续性 | 中高（Haze/预测性返回/WebView） |
| **P2** | liquid-glass-react（位移折射原理） | 仅作 Haze 调参或 AGSL 实验参考 | 透镜边缘质感 | 高（勿替换现有 Haze 体系） |
| **不做** | React Bits 全屏背景 / Magic UI Dock | — | — | 与现有实现重复或性能不划算 |

---

## 2. 项目现状基线

| 能力 | 现有实现 | 成熟度 | 缺口 |
| :--- | :--- | :---: | :--- |
| 液态玻璃 | `ui/theme/GlassStyles.kt`（Haze 2.3.0：折射、色散、模糊、边缘高光，三档强度） | ★★★★★ | 透镜边缘对**内容文字**的弯折感较弱；无指针跟随高光（底栏指尖径向高光已有） |
| 底栏物理 | `ui/navigation/DockPhysics.kt`、`FloatingGlassDock.kt`（抬起透镜、拖拽跟手、果冻形变、橡皮筋、速度预测、双层裁剪） | ★★★★★ | 无需再借鉴 Dock 类库 |
| 按压反馈 | `ui/components/ElasticPress.kt`（k=311、ζ=0.593、按下膨 1.06×、拖拽限幅） | ★★★★☆ | 缺少按压缩放的统一语义（开关 thumb 拉伸、卡片按压缩放） |
| 动效 token | `ui/theme/Motion.kt`（3 档 tween + 5 套弹簧，统一 `FastOutSlowInEasing`） | ★★★☆☆ | 未收拢散落的 `CubicBezierEasing`；无布局/让位/落位/错峰预设 |
| 拖拽排序 | `ui/components/GroupSortSheet.kt`（把手拖拽、边缘自动滚动、无障碍上移/下移、收起即保存） | ★★★☆☆ | 邻项瞬间换位、无拖起放大/阴影层次、无落位回弹、无整行长按拖拽 |
| 数字与进度 | 统计页 `drawArc` 静态环 + 静态 `%` 文本；下载页 `LinearProgressIndicator` + 整型百分比；时间文本已用 `tnum` | ★★☆☆☆ | 无逐位滚动、无进度扫入/完成态、环与数字未联动动画 |
| 复制与异步按钮 | 复制后仅文本替换「已复制」2 秒；按钮无 pending/success 形态 | ★★☆☆☆ | 无图标 morph、无宽度锁定、无失败态 |
| 列表增删 / 布局让位 | 多为 `Crossfade` 整体切换 | ★★☆☆☆ | 缺 `animateItem()` / `animateBounds` 级局部让位 |
| 首屏氛围 | `ProfileComponents.kt` 三团弥散光晕 + 滚动微视差；骨架 shimmer（`VideoCards.kt`） | ★★★★☆ | 仅个人页有，且为静态光晕，无缓慢漂移 |
| 共享元素 | 无 | ★☆☆☆☆ | 卡片进详情、头像进主页均为整页切换 |

---

## 3. 八个库逐一拆解

### 3.1 Liquid Glass React（rdev/liquid-glass-react）

**核心用法**

```jsx
<LiquidGlass
  displacementScale={70}      // 位移贴图强度
  blur={0.0625}               // 背景模糊量
  saturation={1.5}
  aberrationIntensity={2}     // RGB 通道色散强度
  elasticity={0.35}           // 鼠标跟随的弹性位移
  cornerRadius={999}
  overLight={false}
  mode="standard"             // standard / polar / prominent / shader
>
  ...
</LiquidGlass>
```

**交互特性**

- 背景内容通过 `backdrop-filter` 模糊 + SVG 滤镜链（位移贴图 `feDisplacementMap`、通道分离实现色散、亮度/饱和度矩阵）产生「透镜边缘弯折文字」的光学错觉。
- 位移强度在圆角矩形边缘最强、中心趋近于 0，因此文字经过边缘时被拉伸/弯折，中心内容保持清晰。
- 鼠标进入时整块玻璃按 `elasticity` 产生轻微弹性位移/倾斜，松手回落；`overLight` 自动切换明暗模式下的描边与高光。
- 组件自测量尺寸并支持任意子内容；点击事件可穿透到业务层。

**可迁移机制**

1. **边缘位移场**：位移量由「到圆角矩形边缘的距离」驱动，而非全表面均匀折射——这是「边缘弯折、中心清晰」的关键。
2. **通道色散与位移同源**：色散强度随边缘位移增大，中心为零，避免小字发虚。
3. **弹性跟随**：用弹簧而非缓动驱动整体位移/高光位置。
4. **光学层与内容层分离**：背景折射、内容排版互不干扰。

**项目落点与建议**

- 项目 `GlassStyles.kt` 已经覆盖了该库 80% 的视觉语义（折射 `refractionStrength`、色散 `chromaticAberrationStrength`、高光 `specularIntensity`、模糊半径、深浅色差异），**不要引入或重写玻璃渲染层**。
- 可借鉴的是参数化思路：
  - 为小尺寸胶囊（`switcherPillStyle` / `buttonStyle`）检查 `refractionHeightFraction` 是否只作用于边缘带，避免中心小字被整体缩放；
  - 指针跟随高光：底栏已有指尖径向高光，可低成本推广到 `GlassIconButton` 与大号玻璃卡片（仅在按下/拖动期间绘制，绘制阶段读取动画值）；
  - 若后续要做「文字穿透镜」的展示型效果（如关于页 Logo 或空态插画），用 AGSL `RuntimeShader` 按边缘距离采样 + RGB 偏移实现，单块局部使用，不做全屏。
- 该库的 SVG 滤镜与 CSS `backdrop-filter` 无法直接用于 Android，只能借原理。

---

### 3.2 Motion（motiondivision/motion，原 Framer Motion）

**核心用法**

```jsx
<motion.div
  layout
  transition={{ type: "spring", bounce: 0.25, duration: 0.45 }}
  whileTap={{ scale: 0.97 }}
/>
<AnimatePresence>{open && <motion.div exit={{ opacity: 0, y: 8 }} />}</AnimatePresence>
```

- 声明式状态：`initial` / `animate` / `exit` / `whileHover` / `whileTap` / `whileInView`。
- 弹簧参数采用**感知模型**：`bounce`（0–1 回弹量）+ `duration` / `visualDuration`（感知时长），而不是直接暴露 stiffness/damping；也支持传统 `stiffness / damping / mass`。
- `layout`：元素尺寸或位置变化时自动做 FLIP 动画，**相邻元素同步平滑让位**；`layoutId` 实现跨组件共享元素；`LayoutGroup` 协调一组布局动画。
- `AnimatePresence`：卸载前先播放 `exit`，支持 `mode="popLayout"` / `wait` / `sync`。
- 编排：`staggerChildren` / `delayChildren` / `when: "beforeChildren"`；手势拖拽 `drag` + `layout` 组合，松手自动吸附。

**可迁移机制**

1. **布局动画（让位）**：Compose 对应 `LookaheadScope` + `Modifier.animateBounds`（当前缓存的 Compose 1.12.1 已包含 `androidx.compose.animation.animateBounds`）、Lazy 列表的 `Modifier.animateItem()`、`animateContentSize()`。
2. **弹簧的感知参数**：`bounce + duration` 更利于设计评审，可在 `Motion.kt` 里维护「视觉时长 / 回弹」到 Compose `spring(dampingRatio, stiffness)` 的映射表。
3. **退场语义**：Compose `AnimatedVisibility` / `AnimatedContent` 自带 exit，但自定义浮层（如撤销条、选择模式操作栏、搜索联想面板）需显式保留退出状态，不能直接从组合树删除。
4. **共享元素**：`SharedTransitionLayout` + `Modifier.sharedElement`（实验 API），对应 `layoutId`。

**项目落点与建议**

- **P0：`Motion.kt` 扩充预设**（不改现有调用语义，只新增）：
  - `LayoutSpring`（让位）：`dampingRatio = 0.85f, stiffness = 500f`（接近 Motion `bounce ≈ 0.15–0.2`）；
  - `SettleSpring`（落位）：`dampingRatio = 0.7f, stiffness = 420f`；
  - `Stagger` 常量：列表项 24–32ms、最多 6 项，总时长不超过 240ms。
- **P0：布局让位试点**
  - `GroupSortSheet.kt`：邻项换位改为弹簧位移（见 3.4）；
  - `SettingsBottomBarSheet.kt`：3 槽 ↔ 4 槽切换时，预览胶囊与选项块用 `animateBounds` 让位；
  - `FavoritesContent.kt` / `FollowedSplitContent.kt` / `SearchScreen.kt` 历史列表：条目增删使用 `animateItem()`，删除后撤销条退场用 `AnimatedVisibility`；
  - `DetailComponents.kt` 简介展开/操作行切换已有 `animateContentSize`，可统一到同一弹簧。
- **P1：退场完整性**：批量选择工具栏、撤销提示、搜索联想面板出现/消失统一「入场 220ms、退场 160ms」，退场期间禁用重复点击。
- **P2：共享元素**：先做「封面卡片 → 视频预览弹窗」小范围试点；详情页涉及 Haze、WebView、预测性返回与 `TopLevelTabHost` 快照，暂不碰。
- 风险：`animateBounds` 依赖 lookahead 测量，嵌套滚动容器内需避免与 `verticalScroll` / `LazyColumn` 测量冲突；动画值只在布局/绘制阶段读取，避免逐帧重组。

---

### 3.3 NumberFlow（barvian/number-flow）

**核心用法**

```jsx
<NumberFlow
  value={stats.finishedRatio}
  format={{ style: "percent", maximumFractionDigits: 0 }}
  trend={1}                 // 强制滚动方向（+1 向上 / -1 向下）
  continuous                // 中途值变化从当前位置继续，不跳回
  spinTiming={{ duration: 450, easing: "cubic-bezier(0.2, 0, 0, 1)" }}
  respectMotionPreference
/>
```

**交互特性**

- 基于 `Intl.NumberFormat` 拆分为「前缀 / 数字位 / 后缀」，每个数字位是一条 0–9 纵向滚轮；**只有变化的位滚动**，其余位静止。
- 位宽按最大数字宽度锁定（配合等宽数字），**百分号、单位、货币符号不参与动画、不产生横向抖动**。
- 方向由新旧值差值推断，可用 `trend` 覆盖；`continuous` 支持连续更新（如下载进度）时从当前滚动位置继续。
- 支持 `prefix` / `suffix`、自定义 `format`、插件（时间、紧凑单位等）、动画开始/结束回调、`respectMotionPreference`（减弱动态效果时直接切换）。

**可迁移机制**

1. **按位拆分 + 定宽列**：数字与符号分离，符号静态，数字位独立裁剪窗口。
2. **仅变化位滚动 + 方向推断**：旧值 → 新值取差，逐位计算滚动圈数与方向；相邻高位可做轻微错峰。
3. **可打断**：新目标到来时以当前动画值为起点，不重置。
4. **格式化与动画解耦**：先格式化出字符槽位，再驱动动画。

**项目落点与建议**

- **P0：新增 `ui/components/AnimatedNumber.kt`**（建议名 `RollingNumber` / `AnimatedPercent`），纯逻辑抽成 internal 纯函数便于单测：
  - `splitNumberSlots(prev: String, next: String)`：对齐字符位、标记变化位与滚动方向；
  - 每个数字位：`clipToBounds()` + `graphicsLayer { translationY }` 或 `Animatable` 读取，绘制阶段消费；数字用 `fontFeatureSettings = "tnum"` 锁定等宽；
  - 支持 `suffix` 固定、`trend`、`continuous`、`staggerMillis`、完成回调；
  - 尊重系统动画缩放（Compose 自动读取 `MotionDurationScale`），无动画时直接显示终值。
- **具体接入点**：
  - `StatsScreen.kt` `CompletionCard`：进度环 `drawArc` 的 `sweepAngle` 用 `animateFloatAsState(progress)` 从 0 扫入（约 600ms，`FastOutSlowIn` 或 `EmphasizedDecelerate`），中央 `%` 用 `RollingNumber` 同步滚动；数字与环使用同一进度源，避免「环到了数字没到」。
  - `StatsScreen.kt` 顶部累计时长、观看部数、连续天数：首次进入做一次 count-up（约 500ms，仅一次，重组不重播）。
  - `DownloadsScreen.kt`：任务卡百分比 `pct` 用 `RollingNumber`；注意字节进度更新频繁时用 `continuous` 且不逐帧触发重组，可 100ms 采样节流；时间文本保持 `tnum` 即可，不滚动（拖动进度条时逐帧滚动反而干扰阅读）。
  - 存储配额（`StorageComponents.kt` / `StorageDetailScreen.kt`）与个人页计数：同样适用。
- 反例：播放器时间码、进度条两侧时间**不要**做滚动动画，拖拽时需要即时反馈。

---

### 3.4 dnd-kit（clauderic/dnd-kit）

**核心用法**

```jsx
<DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={handleDragEnd}>
  <SortableContext items={ids} strategy={verticalListSortingStrategy}>
    <SortableItem id={id} />
  </SortableContext>
  <DragOverlay>{activeId ? <Item id={activeId} /> : null}</DragOverlay>
</DndContext>
```

- `useSortable` 返回 `transform` / `transition` / `isDragging` / `listeners` / `setNodeRef`；邻项在 `transform` 变化时靠 CSS `transition` 自动平滑让位。
- `DragOverlay` 把被拖项渲染到独立层（放大、阴影、轻微旋转），原位可降透明度或保持占位。
- 传感器支持激活约束：`activationConstraint: { distance: 8 }`、`{ delay: 250, tolerance: 5 }`，区分点击与拖拽。
- `KeyboardSensor`：空格提起、方向键移动、空格放下、Esc 取消；配合无障碍播报。
- 内置边缘自动滚动、多种碰撞检测策略（`closestCenter` / `closestCorners` / `rectIntersection`）、网格/多容器排序策略。

**可迁移机制**

1. **激活约束**：短按=点击，长按/超过阈值=拖拽，避免误触。
2. **邻项让位是独立动画**：列表顺序变化后，邻项用 transform + spring 平滑移动到新槽位，而不是瞬间跳。
3. **拖起层与列表层分离**：拖起项放大（约 1.03×）、阴影加深、轻微倾斜；原槽位可留空或降透明度。
4. **落位动画**：松手后拖起项弹簧回到目标槽位（或直接落位 + 邻项回弹），有明确「放下」的结束感。
5. **键盘与读屏可达**：不依赖拖拽也能完成排序。

**项目落点与建议**

- 现状：`GroupSortSheet.kt` 已具备把手拖拽、位次夹紧、边缘自动滚动、`customActions` 上下移、收起即保存，工程细节扎实；**缺口在视觉过渡**：
  - 邻项 `ordered` 变化后无过渡（`GroupSortRow` 仅按新顺序直接排布）；
  - 被拖行仅 `shadow(8.dp)`，无缩放/透明度/倾斜；
  - 松手 `dragOffset = 0f` 直接清零，无落位动画。
- **P1 改造方案 A（自研增量，改动可控）**：
  - 每行记录「逻辑位次 → 视觉偏移」：当 `ordered` 重排时，对受影响行用 `Animatable` 从旧位次偏移弹簧归零（`LayoutSpring`），实现邻项让位；
  - 被拖行 `graphicsLayer { scaleX = scaleY = 1.03f; rotationZ = ±1.2f; alpha = 1f }`，背景槽位保留 0.35 透明度占位；
  - 松手时 `dragOffset` 不再清零，而是 `animateTo(0f, SettleSpring)`，动画结束后再结束拖拽态；
  - 保留把手独占手势（避免与面板滚动冲突）；可选增加整行长按 250ms 激活拖拽。
- **P1 方案 B（引入 `sh.calvin.reorderable:reorderable`）**：Compose 原生可重排库，提供 `rememberReorderableLazyListState`、`ReorderableItem`、`draggableHandle` / `longPressDraggableHandle`，自带自动滚动与邻项动画，可直接替换 `GroupSortSheet` 的手写手势；代价是新增依赖并需重新验证与 `AppModalBottomSheet` 嵌套滚动、`ListAreaVerticalScrollBlocker` 的兼容性。建议先用方案 A 验证手感，若后续出现网格排序/多容器需求再评估方案 B。
- 可延伸：`SettingsBottomBarSheet` 目前只支持「交换中间两项」，若未来允许自由拖拽槽位，可直接复用同一套让位/落位组件。

---

### 3.5 Animate UI（imskyleen/animate-ui）

**核心用法**

- 基于 Motion + Radix 的 shadcn 式复制粘贴组件库，代表组件：`CopyButton`、`Switch`、`Tabs`、`Accordion`、`Progress`、`Counter`、`RollingText`、`Magnetic`、`Dock`、`Tooltip`、`DropdownMenu`、`AlertDialog`、`Checkbox`、`Slider`、`Toggle`、`ActionSearchBar`、`WheelPicker`、`CodeTabs`。

**交互特性**

- **Switch**：thumb 位移用弹簧；按下/移动中 thumb 沿运动方向轻微拉长、落位回弹压扁（squash & stretch），轨道颜色与描边弹簧过渡。
- **CopyButton**：复制图标与对勾图标在同一固定尺寸盒内做缩放 + 旋转 + 透明度交叉过渡，文字/提示同步切换，成功态定时回落；不产生宽度跳动。
- **按钮状态**：Idle → Loading（spinner / 进度）→ Success（对勾弹出）/ Error，图标始终居中，按钮最小宽度锁定。
- **Tabs / Accordion**：共享 `layoutId` 指示条滑动；高度变化用 `animate` + `AnimatePresence` 平滑展开。
- 全部组件尊重 `prefers-reduced-motion`。

**项目落点与建议**

- **P0：统一 `CopyActionButton` / 复制反馈**
  - 现有复制点：`DiagnosticLogDialog.kt`、`DetailComponents.kt`（日志复制）、`DetailScreen.kt`（编号长按复制）、`DownloadsScreen.kt`（链接复制）、`ChannelScreen.kt`（创作者名复制）。
  - 目前均为「改文案 2 秒」或仅 Snackbar。建议统一为：图标 `ContentCopy → Check`（`AnimatedContent` + 缩放/旋转，固定 20dp 盒）、文案 crossfade、按钮宽度锁定、成功态 1600ms 后回落、触感 `haptics.tick()`。
  - 对长按复制场景（详情页编号）保留 Snackbar 作为补充，但图标本身给一次对勾反馈。
- **P0：异步按钮状态机**
  - 适用：备份导出/导入、检查更新、下载开始/暂停/恢复、站点探测、应用锁验证入口。
  - 建议抽 `AsyncActionButton`：`state: Idle | Loading | Success | Error`，内部 `AnimatedContent` 切换图标/文案，固定最小宽度与高度，禁用重复点击；错误态短暂抖动 1 次（约 200ms）并保留可重试。
- **P1：开关**
  - `SettingsComponents.kt` 的 `HapticSwitch` 当前直接用 Material3 `Switch`，无障碍与主题一致性最好。可保留 M3 Switch，仅在 `onCheckedChange` 时叠加一次 `graphicsLayer` 弹性缩放；若追求 Animate UI 的 thumb 拉伸，需自绘 `AppSwitch`（Canvas + 弹簧），并完整复刻语义角色（`Role.Switch`、`stateDescription`、最小 48dp 触控区），收益中等、回归面较大，列为可选。
- **P1：分段控件与筛选胶囊**
  - `SettingsGlassPicker.kt` 的玻璃档位选项、底栏槽位数选择、频道页筛选胶囊：选中指示块用 `animateBounds` / 弹簧位移滑动，而不是颜色硬切。

---

### 3.6 React Bits（DavidHDev/react-bits）

**核心用法**

- 100+ 复制粘贴组件，分四类：
  - 文字动画：Split Text、Blur Text、Shiny Text、Gradient Text、Count Up、Decrypted Text、Rotating Text、Scroll Reveal 等；
  - 交互动画：Animated Content / List、Spotlight Card、Tilted Card、Magnet、Glare Hover、Click Spark 等；
  - 组件：Animated Card、Pill Nav、Carousel、Count Up、Staggered Menu 等；
  - 背景：Aurora、Silk、Waves、Particles、Grid Motion、Iridescence、Liquid Chrome 等。

**交互特性**

- 文字类：按字符/单词拆分，逐项错峰做透明度 + 位移 + 模糊入场；或背景渐变位移（Shiny/Gradient）；或数字缓动递增（Count Up）。
- 卡片类：指针位置驱动高光（Spotlight）、3D 倾斜（Tilted Card）、磁性吸附（Magnet）。
- 背景类：WebGL/Shader 或 Canvas 绘制的低速流动渐变、粒子、网格，强调「低对比、慢速、不抢内容」。
- 普遍提供 `prefers-reduced-motion` 降级。

**项目落点与建议**

- 项目是内容消费型视频客户端，列表与播放器应保持「快速扫读、零延迟」，**不适合**在视频卡片、标题列表上做逐字入场或滚动视差。
- 可少量借鉴的场景：
  - **P1 标题入场**：关于页版本标题、统计页总览大标题、空态主标题，首次进入做一次「模糊 + 上移 + 逐字错峰」（总时长 ≤ 320ms，最多 8–12 字，只跑一次，重组/返回不重播）；
  - **P1 低速背景**：`ProfileComponents.kt` 已有三团弥散光晕 + 滚动微视差，可增加极慢（周期 12–20s）的呼吸/漂移；仅在页面可见且非省电模式时运行，`drawWithCache` + 绘制阶段读取；不要在 Haze 玻璃下方再叠加全屏 shader；
  - **P2 聚光/倾斜卡片**：仅用于「关于页」「空态插画卡」等展示型卡片，不用于可点击视频卡片（避免与按压反馈、长按预览冲突）。
- 不建议：Aurora/Silk 等全屏动态背景（与 Haze 多层模糊叠加开销大、且与项目玻璃主题的克制风格不符）。

---

### 3.7 Magic UI（magicuidesign/magicui）

**核心用法**

- 同样为复制粘贴组件库，代表：Copy Button、Progress Bar、Number Ticker、Blur Fade、Shine Border、Border Beam、Shimmer Button、Ripple Button、Pulsating Button、Dock、Marquee、Typing Animation、Animated Shiny Text、Magic Card、Lens、Progressive Blur、Scroll Progress、Confetti、Animated List、Text Animate、Word Rotate 等。

**交互特性**

- **Copy Button**：点击后图标切换对勾并弹出，Tooltip 文案变「Copied!」，定时复位。
- **Progress Bar**：确定进度条平滑填充；不确定态用流光/条纹循环；可配百分比滚动数字与完成态颜色变化。
- **Shine Border / Border Beam**：沿圆角边框循环移动的高光/光束，用 `conic-gradient` + 旋转遮罩实现，适合「进行中」或「有新内容」的强调。
- **Blur Fade**：滚动进入视口时从模糊+下移淡入。
- **Dock**：按指针距离放大图标；项目底栏已实现更完整的液态透镜物理，无需借鉴。
- **Progressive Blur**：边缘渐进模糊/渐隐遮罩（项目首页分类胶囊右缘渐隐已类似）。
- **Marquee**：无限横向滚动，适合超长文本或公告（项目标题采用单行省略 + 长按查看，不建议改为跑马灯）。

**项目落点与建议**

- **P0 进度条/进度环质感**：
  - `DownloadsScreen.kt` 任务卡：进度填充改为弹簧跟随（`animateFloatAsState(progress, MorphSpring)`）；连接/缓冲态叠加低对比流光（仅绘制阶段，1.2s 循环，类似现有骨架 shimmer 的写法）；完成瞬间对勾弹出 + 进度条变主题色；失败态变 `error` 色。
  - `StatsScreen.kt` 完成度环：扫入动画 + 数字滚动（与 NumberFlow 同一组件配合）；分类占比条支持首次入场错峰生长。
  - 存储配额条：统一复用同一 `GlowProgressBar`。
- **P1 强调边框**：检查更新有新版本时，「我的」页更新入口或关于页版本徽章可加低频 Shine Border；下载进行中的任务卡可加极轻边框流光。避免大面积、避免常驻。
- **P1 Blur Fade**：统计页卡片、空态内容首次进入做一次轻量模糊淡入（不超过 6 项，单次 240ms）。
- 不借鉴：Dock（已有更优实现）、Marquee（与省略号交互冲突）、Confetti（与工具型视频客户端气质不符，下载完成用对勾即可）。

---

### 3.8 Bézier Easing（gre/bezier-easing）

**核心用法**

```js
const easing = bezierEasing(0.2, 0, 0, 1)
easing(0.5) // => 0.802...
```

- 实现一维三次贝塞尔曲线 `P0=(0,0)`、`P3=(1,1)`、`P1=(x1,y1)`、`P2=(x2,y2)`，`x1/x2` 限定在 `[0,1]`，`y` 可超出 `[0,1]`（过冲）；通过 Newton-Raphson 迭代求解 `x(t)=给定 x`，失败时退化为二分法，精度约 `1e-6`。
- 对应 CSS `cubic-bezier()`；优点是曲线直观、可精确描述「起步快、收尾慢」等节奏，且不依赖弹簧物理。

**项目现状**

- Compose 已内置 `androidx.compose.animation.core.CubicBezierEasing(x1, y1, x2, y2)`，无需引入任何依赖。
- 项目已在三处手写曲线，但未收拢：
  - `FloatingGlassHeader.kt:79`：`CubicBezierEasing(0.32f, 0f, 0.16f, 1f)`（顶栏长尾渐隐）；
  - `TopLevelTabHost.kt:139`：`CubicBezierEasing(0f, 0f, 0.2f, 1f)`（Tab 滑动）；
  - `SettingsGlassPicker.kt:63`：同款 `CubicBezierEasing(0f, 0f, 0.2f, 1f)`（微缩预览）。

**建议（P0，极低成本）**

- 在 `Motion.kt` 增加命名缓动 token，并替换上述散落常量：
  - `EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)`：进场、展开、进度扫入；
  - `EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)`：退场、收起；
  - `Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)`：原地换内容；
  - `SwiftOut = CubicBezierEasing(0.55f, 0f, 0.1f, 1f)`：长距离位移（顶栏渐隐可保留现有 0.32/0/0.16/1）；
  - `Overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)`：非弹簧场景（Canvas 重绘、ValueAnimator、颜色矩阵）的过冲回弹。
- 现有 `FastOutSlowInEasing` 可保留为默认 `Motion.PageEnter/PageExit`，新老页面逐步切换，避免一次性全量改动的视觉回归。
- 与 Material3 `MotionScheme`（见 4.1）二选一为主：若采用 `MaterialTheme.motionScheme`，`Motion.kt` 负责把常用 spec 暴露为 `Motion.*` 常量，业务层不直接引用两套体系。

---

## 4. 补充：更值得关注的新能力与新库

### 4.1 Compose 原生（零新增依赖，最优先）

当前缓存中的 Compose Foundation/Animation 1.12.1 与 Material3 1.4+ 已包含：

- **`LookaheadScope` + `Modifier.animateBounds`**（`androidx.compose.animation`）：对应 Motion 的 `layout` 让位，适合面板宽度变化、相邻元素让位、展开收起；
- **`SharedTransitionLayout` / `Modifier.sharedElement`**（实验）：对应 Motion `layoutId`，用于封面 → 详情/预览、头像 → 主页；
- **`LazyItemScope.animateItem()`**：列表增删与重排的位移/淡入淡出，适合历史、收藏、搜索历史、下载任务列表；
- **`MaterialTheme.motionScheme`**（Material3 Expressive）：提供 `defaultSpatialSpec` / `fastSpatialSpec` / `slowSpatialSpec` / `defaultEffectsSpec` / `fastEffectsSpec` / `slowEffectsSpec`，空间位移与颜色/透明度分属不同曲线；项目已锁定 Material3 1.5.0，可直接消费。建议先在 `Motion.kt` 做薄封装，再逐步替换页面级动画。

### 4.2 sh.calvin.reorderable（Compose 拖拽排序）

- 专为 Compose 设计的可重排库，覆盖 `LazyColumn` / `LazyRow` / 普通 `Column` / `Row`，提供 `rememberReorderableLazyListState`、`ReorderableItem`、`draggableHandle`、`longPressDraggableHandle`，内置边缘自动滚动、邻项位移动画、长按触感。
- 是本项目 `GroupSortSheet` 最直接的「dnd-kit 等价物」，可作为 3.4 方案 B 的候选；引入前需验证与 `AppModalBottomSheet` 嵌套滚动及 `ListAreaVerticalScrollBlocker` 的兼容性。

### 4.3 Kyant Backdrop（Compose 液态玻璃备选路线）

- 社区另一套 Compose 液态玻璃/透镜实现，强调模糊、边缘折射、高光与噪点，风格接近系统级玻璃材质。
- 项目已深度绑定 Haze 2.3.0（多档样式、内嵌浮层宿主、微缩预览、真机调参），**不建议中途更换**；可作为参数与观感对照，用于校准 `GlassStyles.kt` 的折射/色散/高光强度。

### 4.4 其他可按需引入的库

| 库 | 用途 | 项目落点 | 建议 |
| :--- | :--- | :--- | :--- |
| **Lottie Compose** / **Compottie** | JSON 矢量动画播放 | 空态插画、下载完成、备份成功、关于页 Logo | P2；注意包体与首帧，优先替代一次性复杂动效，不做常驻背景 |
| **Telephoto** | Compose 可缩放图片（双指缩放、双击、惯性滑动、子采样） | `ZoomableCoverDialog`、`VideoPreviewDialog` | P2；现有自绘缩放已可用，若需大图手势惯性再评估 |
| **Vico** | Compose 图表库（柱状/折线/热力，带动画） | `StatsScreen` 近 7 天柱状图、分类占比 | P2；当前 Canvas 自绘已满足，仅当图表交互变复杂时考虑 |
| **AGSL `RuntimeShader`**（平台 API 33+） | 自定义着色器 | 局部液态透镜实验、弥散背景、流光边框 | P2；minSdk 33 可直接用，务必限制区域与帧率 |
| **Sonner / Vaul / AutoAnimate**（Web 设计参考） | Toast 堆叠与滑动消除、抽屉吸附点与背景缩放、零配置列表动画 | `AppSnackbar.kt`、`AppModalOverlays.kt` | 借交互模型：Snackbar 队列堆叠/横滑消除、BottomSheet 背景随拖动渐进压暗；不引入依赖 |

---

## 5. 建议落地路线

### 阶段 A（P0，低风险，建议优先）

| 改动 | 文件 | 借鉴来源 | 验收要点 |
| :--- | :--- | :--- | :--- |
| 缓动 token 收拢 | `ui/theme/Motion.kt`、`FloatingGlassHeader.kt`、`TopLevelTabHost.kt`、`SettingsGlassPicker.kt` | Bézier Easing | 行为不变、三处常量改为引用 token、单测覆盖曲线端点与单调性 |
| 弹簧预设扩充 | `ui/theme/Motion.kt` | Motion | 新增 `LayoutSpring` / `SettleSpring` / 错峰常量，不改旧预设 |
| 数字滚动组件 | 新增 `ui/components/RollingNumber.kt` | NumberFlow | 位宽锁定、仅变化位滚动、方向正确、连续更新不跳、无动画时直显；纯函数单测 |
| 统计页接入 | `StatsScreen.kt` | NumberFlow + Magic UI | 完成度环扫入与百分比同步；累计数据首次 count-up；分类条错峰生长 |
| 下载/存储接入 | `DownloadsScreen.kt`、`StorageComponents.kt` | NumberFlow + Magic UI | 百分比滚动、字节文本保持 `tnum`、完成态对勾、失败态 error 色 |
| 复制按钮统一 | 新增 `ui/components/CopyActionButton.kt`；接入 `DiagnosticLogDialog`、`DetailComponents`、`DetailScreen`、`DownloadsScreen`、`ChannelScreen` | Animate UI + Magic UI | 图标 morph、文案 crossfade、宽度稳定、1.6s 回落、触感一次 |
| 异步按钮状态机 | 新增 `ui/components/AsyncActionButton.kt`；接入备份/更新/下载操作 | Animate UI | Idle/Loading/Success/Error 四态、防重复点击、错误可重试 |

### 阶段 B（P1，中等改动，需真机验收）

| 改动 | 文件 | 借鉴来源 | 验收要点 |
| :--- | :--- | :--- | :--- |
| 排序面板让位与落位 | `GroupSortSheet.kt`（方案 A，或评估 `sh.calvin.reorderable`） | dnd-kit | 邻项弹簧让位、拖起放大/阴影/占位、松手落位回弹；不破坏滚动阻断、边缘自动滚动、无障碍动作；120Hz 跟手 |
| 列表增删动画 | `FavoritesContent.kt`、`FollowedSplitContent.kt`、`SearchScreen.kt` 历史 | Motion（`animateItem`） | 删除/插入/撤销平滑，无闪烁与错位 |
| 设置底栏面板让位 | `SettingsBottomBarSheet.kt` | Motion + Animate UI | 3↔4 槽切换预览与选项平滑让位，选中块滑动 |
| 异步图标状态统一 | 下载/收藏/静音/锁定/切站图标 | Animate UI | 状态切换不跳位、图标居中、触感节奏一致 |
| 首屏标题与轻量入场 | 关于页、统计总览、空态；`ProfileComponents.kt` 光晕 | React Bits | 仅首次进入播放一次、总时长 ≤ 320ms、不可见/省电停止、无逐帧重组 |
| 更新/下载强调边框 | 关于页版本徽章、进行中下载卡 | Magic UI | 低对比低频、仅可见时运行、不叠加 Haze 多层模糊 |

### 阶段 C（P2，探索）

- 封面卡片 → 预览弹窗的共享元素试点（`SharedTransitionLayout`）；
- 局部 AGSL 透镜实验（文字弯折/指针高光），对照 Haze 调参；
- Lottie/Compottie 空态与完成态动画；
- Telephoto / Vico 按需求评估。

---

## 6. 明确不建议照搬

1. **不用 SVG 滤镜 / CSS `backdrop-filter` 思路重写玻璃层**：Haze 2.3.0 已覆盖折射、色散、模糊与深浅色档位，且与内嵌浮层、应用锁联动；重写会破坏现有 `GlassStyles` 体系。
2. **不做全屏 WebGL/Shader 动态背景**：视频客户端以内容为主，全屏 shader 与 Haze 多层模糊叠加会拖累 120Hz 与续航。
3. **不给视频卡片/列表标题加逐字入场、跑马灯、滚动视差**：影响扫读效率，与长按预览、快速滑动冲突。
4. **不重复造 Dock 放大**：现有悬浮底栏物理（抬起透镜、果冻、橡皮筋、双层裁剪）已超出 Magic UI Dock。
5. **不为动效绕开弹窗规范**：任何新增浮层/菜单/抽屉仍须使用 `AppModalOverlays.kt` 的组件，保证 `AppLockGate` 与 `FLAG_SECURE` 覆盖。
6. **不盲目新增依赖**：Motion/NumberFlow/Animate UI/Magic UI 的思想均可直接用 Compose 原生 API 实现；仅 `sh.calvin.reorderable` 这类补齐核心能力的库值得评估引入。

---

## 7. 性能与规范红线

- **动画值只在布局/绘制/`graphicsLayer` 阶段读取**，不在组合期读取 `Animatable.value`（参考 `FloatingGlassDock.kt` 的 `computeLensGeometry()` 做法），避免动画帧整树重组。
- **优先 `Modifier.animateItem()` / `animateBounds` / `graphicsLayer`**，避免每帧 `offset` 触发重新布局；Canvas 用 `drawWithCache` 缓存画刷与路径。
- **时长克制**：微交互 120–220ms，列表让位 200–260ms，页面 250–300ms，数字滚动 350–500ms；所有动画可被新状态打断。
- **可见性与省电**：常驻循环动画（流光、背景漂移）仅在页面可见且非省电/减弱动画时运行；离开页面立即停止。
- **尊重系统设置**：Compose 动画自动遵循系统动画缩放；额外自绘循环需读取 `Settings.Global.ANIMATOR_DURATION_SCALE` 或提供应用内降级。
- **触感**：仅在关键节点（换位、复制成功、完成、错误）触发一次，复用 `rememberAppHaptics()` 并尊重全局触感开关。
- **Haze 页面**：不要在含 `hazeSource` / `hazeGlass` 的页面手写 `layer.record` 跳过 `drawContent()`；淡入淡出保持退场页 `alpha = 1f` 在底层、进场页 `0f → 1f` 覆盖。
- **测试**：可测逻辑抽为纯函数并补 JUnit（数字位拆分与方向、缓动端点/单调性、排序让位映射、按钮状态机）；UI 改动跑 `:app:testDebugUnitTest`，涉及跨文件搬运补 `:app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug`。
- **文档**：本文件属设计调研文档，新增或调整仍遵循 `docs/designs/<version>-<topic>/` 归档约定与仓库文档用语规范。

---

## 8. 参考链接

- Liquid Glass React: https://github.com/rdev/liquid-glass-react
- Motion: https://github.com/motiondivision/motion
- NumberFlow: https://github.com/barvian/number-flow
- dnd-kit: https://github.com/clauderic/dnd-kit
- Animate UI: https://github.com/imskyleen/animate-ui
- React Bits: https://github.com/DavidHDev/react-bits
- Magic UI: https://github.com/magicuidesign/magicui
- Bézier Easing: https://github.com/gre/bezier-easing
- sh.calvin.reorderable: https://github.com/Calvin-LL/Reorderable
- Haze（项目已用）: https://github.com/chrisbanes/haze
- Lottie Compose: https://github.com/airbnb/lottie-android
- Vico: https://github.com/patrykandpatrick/vico
