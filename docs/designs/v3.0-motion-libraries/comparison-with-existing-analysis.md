# 独立方案与既有方案对比报告

> 对比对象：
> - 既有方案：`docs/designs/v3.0-motion-libraries/motion-libraries-analysis.md`（下称「既有」）
> - 独立方案：`docs/designs/v3.0-motion-libraries/independent-proposal.md`（下称「独立」）
>
> 流程说明：独立方案由三个并行子任务（前 4 库调研 / 后 4 库调研 / 本仓库动效审计）产出后、在**未读**既有文档的前提下写成；随后才读取既有文档做逐条比对，并对存疑的技术点用本机 Gradle 缓存与上游 README 做了复核。
>
> 修订说明：2027-01-01 完成新一轮**先独立调研、后交叉比对**复核，修正了当前代码基线中已变更的事实（如 `FloatingGlassHeader` 已切至 smootherstep、`CubicBezierEasing` 仅剩 2 处等）并补充了若干漏检落点，详见文末 [§7 独立复核补充（2027-01-01）](#7-独立复核补充2027-01-01)。

---

## 0. 总体判断

两份方案在**方向、边界与红线层面高度一致**（约 70% 重合）：都认为 8 个库只能「借机制不搬实现」、都锁定了同一批核心空白（数字滚动、复制/异步按钮状态、排序让位、布局让位、缓动收口）、都明确不重写 Haze 玻璃层、不做全屏 WebGL 背景、不给列表加逐字动画、不重复造 Dock。

差异主要在**范围与颗粒度**：
- **既有方案更宽**：除 8 个库外补充了 Compose 新 API（`animateBounds` / `SharedTransitionLayout` / `motionScheme`）、第三方库（`sh.calvin.reorderable` / Lottie / Vico / Telephoto / Kyant Backdrop）与 Web 设计参考（Sonner / Vaul / AutoAnimate），并给出了可直接施工的缓动曲线、弹簧参数与验收表。
- **独立方案更窄更深**：把范围收敛到 9 项可落地借鉴、并额外补了「量化性能基线 + 热路径约束」「明确不做清单」「按代价分级的性能分析」。

两者合并后的结论比任何一份单独都更稳：**取既有方案的具体参数与接入点，取独立方案的优先级收敛与性能红线**。

---

## 1. 一致性对照

| 议题 | 独立方案 | 既有方案 | 判定 |
| --- | --- | --- | --- |
| 总体策略 | 借机制与参数，不引入 Web 库 | 同 | ✅ 完全一致 |
| 核心空白 1：数字逐位滚动 | P0 必做（统计页进度环优先） | P0（统计页 + 下载 + 存储） | ✅ 一致，范围既有更广 |
| 核心空白 2：复制按钮图标 morph | P0 必做 | P0（+ 异步按钮状态机） | ✅ 一致，既有更广 |
| 核心空白 3：排序让位与落位 | P0 必做（自研增量） | P1（自研方案 A 优先，方案 B 引库备选） | ⚠️ 方向一致，优先级有分歧 |
| 核心空白 4：布局让位 / 列表 `animateItem` | P1 建议 | P0（Motion 布局让位） | ⚠️ 方向一致，优先级有分歧 |
| 缓动 token 收口 | P0，把 3 处私有 `CubicBezierEasing` 收进 `Motion.kt` | P0，同 3 处 + 具体曲线命名 | ✅ 一致，既有更具体 |
| 弹簧参数模型 | 借 Motion 的 `bounce → ζ` 换算与速度续接 | 借 Motion 的感知参数，给 `LayoutSpring` / `SettleSpring` | ✅ 一致 |
| Liquid Glass 处理 | 学交互（近距离弹性/方向缩放/指针高光），不重写玻璃 | 同；Haze 已覆盖 80%，只做参数核查与指针高光推广 | ✅ 完全一致 |
| 共享元素 `layoutId` | 高成本高回归，暂缓 | P2，仅「封面卡片 → 预览弹窗」小范围试点 | ✅ 实质一致（都放最后） |
| 开关（Switch） | 暂缓，M3 已有近似 | P1 可选，保留 M3 或自绘需完整复刻语义 | ✅ 实质一致 |
| Dock 指针放大 | 已覆盖，不做 | 已覆盖，不做 | ✅ 完全一致 |
| 全屏 WebGL / AGSL 背景 | 不做 | 不做 | ✅ 完全一致 |
| 列表/卡片逐字入场 | 不做（仅首屏标题一次性） | 不做（仅首屏标题一次性） | ✅ 完全一致 |
| 不引入 JS 库或其移植包 | 明确列出 | 同（仅 `sh.calvin.reorderable` 作为备选） | ✅ 基本一致 |
| 性能红线：动画值不进组合期 | 明确 | 明确 | ✅ 完全一致 |
| 非活跃/不可见即停 | 明确 | 明确 | ✅ 完全一致 |
| 系统动画缩放/减弱动态 | 明确 | 明确 | ✅ 完全一致 |
| 弹窗规范（必须走 `AppModalOverlays`） | 未显式提 | 明确写入「不绕开弹窗规范」 | ✅ 既有更完整，应采纳 |

---

## 2. 分歧点逐条剖析

### D1 排序让位的优先级：P0 还是 P1？

- **既有**：P1（阶段 B，中等改动，需真机验收），理由是手势/滚动冲突风险。
- **独立**：P0，理由是 `GroupSortSheet.kt` 的地基（`key(item.id)`、把手独占手势、边缘自动滚动、偏移夹紧、`moveItemInList` 纯函数 + 单测）已经正确，缺的只是视觉层，回归面可控且是高频操作里手感差距最大的一处。
- **判定**：**采纳独立方案的 P0 定位，但按既有方案的风险口径验收**。排序面板的手势冲突确实存在（`ListAreaVerticalScrollBlocker` 与 `AppModalBottomSheet` 嵌套滚动），所以「先补纯函数单测（位次 → 视觉偏移映射），再改视觉」；一旦真机出现滚动抢手势，立即回退为纯 `animateItem` 级过渡。两方案在实现路径上一致（都选自研增量，不引库）。

### D2 是否引入 `sh.calvin.reorderable`？

- **既有**：列为 3.4 方案 B，可替换手写手势；同时承认需重验与 `AppModalBottomSheet` / `ListAreaVerticalScrollBlocker` 的兼容性，建议先 A 后 B。
- **独立**：明确「不引入新依赖」，只做自研增量。
- **判定**：**以独立方案为准——本期不引库**。理由：① 现有 `GroupSortSheet` 已解决线上回归过的手势与滚动阻断问题，换库等于把已付的调试成本重付一遍；② 排序场景只有「把手拖拽 + 单列 + 少量条目」，自研让位/落位约 100~150 行；③ 项目当前分支处于 `v3.0.0-glass` 发版收尾，新增依赖需要额外过包体与回归。既有方案保留「未来出现网格/多容器排序再评估」的表述是合理的。

### D3 范围：是否纳入异步按钮状态机、下载/存储数字滚动、进度条流光、对勾完成态？

- **既有**：纳入 `AsyncActionButton`（Idle/Loading/Success/Error，覆盖备份导出/导入、检查更新、下载、站点探测、应用锁入口）、下载百分比滚动（建议 100ms 节流）、进度条流光 + 完成对勾 + 失败 error 色、存储配额条。
- **独立**：只做统计页进度环与计数，下载/存储未纳入，未提异步按钮状态机。
- **判定**：**既有方案更完整，建议采纳，但拆成独立批次**。
  - 下载/存储的数字滚动属于同一 `RollingNumber` 组件的复用，增量成本很低，应纳入 P0；既有指出的「字节进度高频更新需 `continuous` + 采样节流」「播放器时间码不做滚动」两条反例很关键，应写进组件约束。
  - `AsyncActionButton` 价值真实（备份/更新/下载按钮目前确实没有 pending/success 形态），但它会触及业务状态机与多个调用点，**不宜与纯展示组件混在同一批次**；建议列为 P1 独立任务，先在 1~2 个低风险入口（检查更新、日志导出）试点。
  - 进度条流光属于常驻循环动画，必须套用 `VideoCards.kt` 的「非活跃即停」门控与低对比度约束，否则与 120Hz 约束冲突；可做但放 P1。

### D4 缓动 token：既有给出了具体曲线，独立只给原则——采哪套？

- **既有**：`EmphasizedDecelerate(0.05,0.7,0.1,1)`、`EmphasizedAccelerate(0.3,0,0.8,0.15)`、`Standard(0.2,0,0,1)`、`SwiftOut(0.55,0,0.1,1)`、`Overshoot(0.34,1.56,0.64,1)`，并保留 `FastOutSlowInEasing` 为默认。
- **独立**：只要求把 3 处私有 `CubicBezierEasing` 与散落 `FastOutSlowInEasing` 收口，未指定曲线值。
- **核查**：本机反编译 `animation-core`（Compose 1.12.1/1.13.0 缓存）确认——`CubicBezierEasing` 构造器**只校验四个参数非 NaN**，不限制 `y ∈ [0,1]`，因此 `Overshoot(0.34, 1.56, 0.64, 1)` 可正常构造；但 `transform()` 在曲线无解时会抛 `IllegalArgumentException`。既有方案的 `x` 值均在 `[0,1]` 内，安全。
- **判定**：**采纳既有的具体曲线表**，但补两条护栏（来自独立方案与核查）：① 每个 token 加单测，遍历 `transform(0f..1f)` 不得抛异常且端点近似 0/1；② 新老页面不要一次性全量替换，保留 `FastOutSlowIn` 默认值逐步迁移，避免全仓视觉回归。

### D5 Material3 `motionScheme` 要不要用？

- **既有**：建议在 `Motion.kt` 做薄封装后逐步替换页面级动画，与自建 token「二选一为主」。
- **独立**：未提及；主张 `Motion.kt` 作为单一 token 源。
- **核查**：本机确认 `material3-android:1.5.0`（以及 1.4.0）确实包含 `MotionScheme` / `ExpressiveMotionSchemeImpl`，技术上可用。
- **判定**：**倾向独立方案的单一 token 源，`motionScheme` 仅作参考不接入**。理由：项目已有 `Motion.kt` 且 26 个文件在引用，同时引入第二套节奏体系会让「页面 300ms / 浮层 160ms」这类既有约定出现双轨；`motionScheme` 的 spatial/effects 二分法值得学，但可以只把对应曲线值抄进 `Motion.kt` 的命名 token，不必把 `MaterialTheme.motionScheme` 变成业务层依赖。既有方案自己也写了「二选一为主」，两条并不冲突，最终按此收敛。

### D6 个人页光晕「缓慢呼吸/漂移」：做还是不做？

- **既有**：P1，给 `ProfileComponents.kt` 三团弥散光晕加 12~20s 周期漂移，仅在可见且非省电时运行。
- **独立**：归入「背景类不做」，未单独讨论个人页光晕。
- **核查**：`ProfileComponents.kt:290-336` 的光晕是 Canvas 读 `scrollProgressProvider` 绘制，且 `ProfileScreen.kt:215` 用 `derivedStateOf` 钳位就是为了**避免滚动时重复重绘 Canvas / 重录 Haze**。若加入持续漂移，等于让该 Canvas 在页面停留期间持续逐帧重绘，并可能让上方 Haze 玻璃每帧重采样，直接冲击 `chrome_interact` 这条全仓最热路径（当前 ULTRA janky 6.69%、p95 40ms）。
- **判定**：**采纳独立方案的保守立场——本期不做**。如果后续要做，必须满足：仅 `NONE` 档（无 Haze 采样）启用、仅页面可见且非省电、帧率上限 30fps、并在 `chrome_interact` 场景复测无回退。既有方案低估了「持续重绘 + Haze 重录」的联动成本。

### D7 共享元素试点范围

- **既有**：P2，先做「封面卡片 → 视频预览弹窗」，不碰详情页（Haze / WebView / 预测性返回 / `TopLevelTabHost` 快照）。
- **独立**：暂缓，因需 `SharedTransitionLayout` 改造 NavHost，回归面大。
- **判定**：**两者可合并为「P2 且限定预览弹窗单点试点」**。既有方案把范围缩到预览弹窗是合理的降险做法；补充一条：预览弹窗走 `InWindowOverlayHost`（`zIndex` 栈 + 锁屏冻结），共享元素必须保证锁屏/解锁期间不残留过渡状态。

### D8 Liquid Glass：是否保留 AGSL 局部实验？

- **既有**：不重写 Haze；可对小胶囊检查 `refractionHeightFraction`；指针高光推广到 `GlassIconButton` 与大号卡片；如做「文字穿透镜」展示型效果，用 AGSL `RuntimeShader` 局部实现（关于页 Logo/空态插画）。
- **独立**：学交互不学滤镜；AGSL 完整位移/色散明确「不做」。
- **判定**：**主线一致，AGSL 仅作为「不做清单之外的离线实验」**。既有方案对 Haze 参数（`refractionHeightFraction` 是否只作用边缘带）的核查建议是独立方案漏掉的有价值项，应采纳为 P1 小任务；指针高光两方案都同意，且独立方案补充了具体落点（`ElasticPress.kt` 方向性拉伸 + 按压高光）。

### D9 超出 8 库范围的补充内容（Lottie / Vico / Telephoto / Kyant / Sonner / Vaul / AutoAnimate）

- **既有**：作为「补充检索」单列一节，标注 P2 或仅设计参考，并明确 Kyant 不替换 Haze。
- **独立**：未涉及，认为超出本次 8 库评估范围。
- **判定**：**保留为附录参考，不进入本期路线图**。其中 `Sonner / Vaul / AutoAnimate` 的交互模型（Snackbar 堆叠/横滑消除、Sheet 背景随拖动渐进压暗）成本低、与现有 `AppSnackbar.kt` / `AppModalOverlays.kt` 契合，可作为 P2 微调；Lottie/Vico/Telephoto 均涉及新增依赖，与「本期不引库」原则冲突，留待独立立项。

### D10 性能论证：既有偏「红线清单」，独立偏「量化基线」

- **既有**：给出 7 条性能与规范红线（动画值不进组合期、优先 `animateItem`/`animateBounds`/`graphicsLayer`、时长克制、可见性、系统设置、触感、Haze 注意），但未引用本仓库已有基线数据。
- **独立**：引用了 `docs/baselines/v3.0.0-glass/benchmark-gfxinfo-baseline.md` 的实测值，并点名 `chrome_interact` / `site_swipe` 两条热路径与「任何新动效不得在其上加常驻模糊/逐帧重组」的硬约束，且按代价分级（极低 / 低中 / 高）。
- **判定**：**两者互补，应合并**：既有给施工红线，独立给验收基线与风险排序。后续每个批次完成后统一用 `scripts/glass-gfx-bench.ps1` 复测三档。

### D11 事实性细节差异（不影响结论，但建议修订文档）

| 项 | 既有写法 | 核查结果 | 建议 |
| --- | --- | --- | --- |
| liquid-glass-react 参数 | 示例写 `saturation={1.5}`、`elasticity={0.35}` | 上游 README Props 表：默认 `saturation=140`、`elasticity=0.15`；`elasticity=0.35` 仅出现在按钮示例 | 标注为「示例值/默认值」，避免被当成默认值引用 |
| dnd-kit API 版本 | 使用 v0 写法（`DndContext` / `SortableContext` / `DragOverlay`、`distance: 8`、`delay: 250`） | 当前 v1（`@dnd-kit/react`）为 `DragDropProvider` / `useSortable({transition})` / `PointerSensor` 的 `Distance(5px)` / `Delay(200ms, tolerance)` / `OptimisticSortingPlugin` | 标注版本；数值以机制参考即可，不必照抄 |
| Motion `bounce` 默认值 | 写 `bounce: 0.25` | 文档页 0.25，源码默认 0.3 | 注明「文档值」，不影响机制 |
| `FloatingGlassHeader` 行号 | 写 `:79` | 实际 `:80` | 顺手修正 |
| Compose 版本 | 写「缓存的 Compose 1.12.1」 | 本机缓存同时有 `animation 1.12.1` 与 `1.13.0`，`material3-android 1.4.0/1.5.0` | 以 `libs.versions.toml` 锁定值（BOM 2026.09.00 / material3 1.5.0）表述更稳 |

### D12 排序动画的具体参数

- **既有**：给出 `LayoutSpring(ζ0.85, k500)`、`SettleSpring(ζ0.7, k420)`、错峰 24~32ms、拖起 `scale 1.03`、倾斜 `±1.2°`、占位 0.35 透明度。
- **独立**：只给「200~250ms 让位 + 松手弹簧落位」，未定数值。
- **判定**：**直接采纳既有参数**并纳入 `Motion.kt` token；补一条单测（位次变化 → 视觉偏移映射为纯函数，独立方案也强调）。倾斜 `±1.2°` 建议做成可选（部分用户对倾斜敏感，且与把手竖向拖拽的轴对齐感冲突），默认只做缩放 + 阴影。

---

## 3. 合并后的最终建议清单

### P0（低风险、高感知，优先落地）

| 项 | 来源 | 说明 |
| --- | --- | --- |
| 缓动 token 收口 + 可解性单测 | 共识（既有给曲线，独立加护栏） | `Motion.kt` 新增命名曲线；替换 3 处私有 `CubicBezierEasing`；单测遍历 `transform(0..1)` 不抛异常、端点正确 |
| 弹簧预设扩充 | 既有为主 | `LayoutSpring` / `SettleSpring` / 错峰常量 / `bounce→ζ` 换算；不改旧预设 |
| `RollingNumber` 逐位滚轮组件 | 共识 | 位宽锁定、`tnum`、仅变化位滚动、`trend` 环绕、`continuous` 续滚、无障碍只读最终值、无动画直显终值；纯函数单测（槽位拆分/方向/环绕） |
| 统计页进度环 + 数字同步 | 共识 | `StatsScreen.kt:766-790` 扫弧与 `%` 同一进度源；累计数据首次 count-up（仅一次） |
| 下载/存储数字与进度条 | 既有为主 | 复用 `RollingNumber`；高频字节进度 `continuous` + 100ms 节流；时间码不滚动；进度条流光需非活跃门控 |
| 复制按钮统一 `CopyActionButton` | 共识 | 图标 morph（缩半+轻微模糊交叉）、文案 crossfade、宽度锁定、1.6~3s 回落、触感一次；替换 5+ 处硬切 |
| 排序面板让位与落位（自研，不引库） | 共识（优先级从独立） | 邻项弹簧让位、拖起放大/阴影/占位、松手落位；保留把手独占手势与 `key(item.id)`；纯函数单测先行 |

### P1（中等改动，需真机与基线复测）

| 项 | 来源 | 说明 |
| --- | --- | --- |
| 列表增删 `animateItem()` | 共识 | 历史/收藏/关注/搜索历史；仅可增删列表启用 |
| 设置底栏 3↔4 槽让位 | 既有独有 | `SettingsBottomBarSheet.kt` 用 `animateBounds` / 弹簧位移 |
| 布局切换（网格↔单列）过渡 | 独立独有 | `HomeScreen.kt:438-441` 列数硬切；需复测 `home_scroll` |
| 弹层退场动画 | 独立独有 | `InWindowOverlayHost.kt:205-210` 立即移除；须兼容 `AppLockGate` 锁屏冻结 |
| 异步按钮状态机 `AsyncActionButton` | 既有独有 | 先在检查更新/日志导出试点，再推广 |
| 排序分段/筛选胶囊指示块滑动 | 既有独有 | `SettingsGlassPicker.kt`、频道筛选胶囊；与既有 `animateBounds` 能力一致 |
| ElasticPress 方向性拉伸 + 按压高光 | 独立为主 | `ElasticPress.kt:51-114`，仅 `graphicsLayer`/`drawBehind` |
| Haze 参数核查（`refractionHeightFraction` 边缘带） | 既有独有 | 只调参不重写渲染层 |
| 首屏标题轻量入场（BlurFade/SplitText 精简版） | 共识 | 关于页/统计总览/空态，≤320ms，仅一次 |
| 进行中任务/版本徽章的低频边框流光 | 既有为主 | 单点、低对比、仅可见运行 |

### P2（探索，单独评审）

- 封面卡片 → 预览弹窗共享元素试点（限定 `InWindowOverlayHost`，既有 + 独立合并口径）。
- AGSL 局部透镜实验（仅关于页/空态展示型单点，不进主线）。
- 点击粒子（ClickSpark，`layer=back`，500ms 内结束）。
- Snackbar 堆叠/横滑消除与 Sheet 拖动渐进压暗（参考 Sonner/Vaul 交互模型）。
- Lottie / Vico / Telephoto / Kyant 等外部库评估（均需独立立项，本期不引入）。

### 明确不做（两方案合并）

1. 用 SVG filter / CSS `backdrop-filter` 思路重写玻璃层，或主线化自研位移/色散着色器。
2. 全屏 WebGL/AGSL 动态背景、常驻粒子/网格。
3. 列表/视频卡片/标题的逐字入场、跑马灯、滚动视差。
4. 重复造 Dock 指针放大。
5. 引入 JS 库或算法移植包（含 `bezier-easing`）；本期不引 `sh.calvin.reorderable`。
6. 个人页光晕持续漂移（独立方案新增的否决项，理由见 D6）。
7. 接入 `MaterialTheme.motionScheme` 形成第二套节奏体系（独立方案新增的收敛项，理由见 D5）。
8. 为动效绕开 `AppModalOverlays` / `AppLockGate` / `FLAG_SECURE` 规范（既有方案的正确补充）。

---

## 4. 性能影响 vs 视效收益

### 4.1 对性能影响最大的项（需要重点监控）

| 项 | 性能风险 | 原因 | 处置 |
| --- | --- | --- | --- |
| 个人页光晕持续漂移 | **高** | Canvas 逐帧重绘 + 可能触发上方 Haze 重采样 | 否决/仅 NONE 档 30fps 实验 |
| 共享元素转场 | 高 | 需改造 NavHost、Haze/WebView/预测性返回叠加 | P2 限定预览弹窗 |
| AGSL 位移/色散 | 高 | 每帧着色器采样，全屏不可接受 | 仅离线实验、局部单点 |
| 布局切换 FLIP / `animateBounds` | 中 | 触发布局测量，与玻璃卡片叠加放大 SlowUI | 复测 `home_scroll` |
| 进度条流光 / 边框流光 | 中 | 常驻循环动画 | 非活跃即停、低对比、单点 |
| 弹层退场 | 中 | 浮层存续期变长，影响锁屏冻结与 zIndex 栈 | 只动绘制层、状态机不延迟清理 |
| 列表 `animateItem` / 排序让位 | 低中 | 行数少、绘制层位移 | 只在 `graphicsLayer` 读动画值 |
| 数字滚动 / 进度环 / 图标 morph | **极低** | 纯绘制层、面积小 | 可直接做 |

### 4.2 对视觉/手感提升最大的项

| 项 | 属性 | 感知强度 |
| --- | --- | --- |
| 统计页进度环扫入 + 逐位数字滚动 | 视效 + 信息表达 | ★★★★★（从静态到有生命，成本最低） |
| 排序拖拽让位 + 落位 | 手感 | ★★★★★（高频操作，差距最明显） |
| 复制按钮 / 异步按钮状态 morph | 微交互手感 | ★★★★（反馈明确，减少不确定感） |
| 布局切换与列表增删过渡 | 手感 | ★★★★（消除生硬跳变） |
| 下载进度条流光 + 完成对勾 | 视效 | ★★★（需克制） |
| 首屏标题轻量入场 | 视效 | ★★★（仅一次，过犹不及） |
| 边框流光 / 指针高光 / 方向拉伸 | 视效 + 玻璃质感 | ★★☆（点缀，不扩散） |
| 共享元素转场 | 视效 | ★★★★（但成本/风险最高） |

**一句话**：性能代价最小的几项（数字滚动、进度环、图标 morph）恰好视觉收益最高；性能风险最高的几项（光晕漂移、AGSL、共享元素）视觉收益反而不成正比——这正是两份方案都把它们放到最后或否决的原因。

---

## 5. 对既有文档的修订建议（可直接照改）

1. **§1 优先级表**：把「dnd-kit 拖拽让位」从 P1 提到 P0（与独立方案对齐），把「Motion 布局让位」拆为 P0（`Motion.kt` token）与 P1（`animateBounds` 布局试点），避免 P0 行承载过宽。
2. **§2 现状基线**：补 `docs/baselines/v3.0.0-glass/benchmark-gfxinfo-baseline.md` 的实测值（combined ULTRA 3.66%/3.30%，chrome_interact ULTRA 6.69%/p95 40ms），并把「不得在热路径加常驻模糊/逐帧重组」写进红线。
3. **§3.1**：修正 liquid-glass-react 参数示例（`saturation` 默认 140、`elasticity` 默认 0.15，0.35 为示例值）；保留 AGSL 仅实验的定位。
4. **§3.2**：补充 `CubicBezierEasing` 在当前 Compose 版本仅校验非 NaN、`transform` 无解会抛异常，因此每个 easing token 需单测覆盖；`Motion.kt` 与 `motionScheme` 明确「不双轨」。
5. **§3.4**：标注 dnd-kit v0/v1 API 差异；把「不引 `sh.calvin.reorderable`、先自研增量」写成默认决策而非并列选项。
6. **§3.6**：个人页光晕漂移降级为「仅 NONE 档实验」，并写明 Haze 重采样风险。
7. **§3.5**：`AsyncActionButton` 从 P0 移到 P1，先在 1~2 个入口试点，避免与展示组件同批。
8. **§5 路线图**：补「每批次后跑 `scripts/glass-gfx-bench.ps1` 三档复测」作为统一验收门禁；补弹层退场（`InWindowOverlayHost`）与布局切换（`HomeScreen` 列数硬切）两个独立方案发现的具体缺口。
9. **§7 红线**：补「手写 `while(true)`/延迟循环需显式检查系统动画关闭，不能只依赖 Compose 协程的 `MotionDurationScale`」。

---

## 6. 结论

两份方案没有方向性冲突，分歧集中在「优先级」与「范围」：既有方案胜在**具体可施工**（曲线值、弹簧参数、接入点、验收表、补充生态），独立方案胜在**收敛与量化**（9 项借鉴清单、明确不做清单、性能基线与热路径约束）。合并执行时按本文第 3 节清单推进：**先做 P0 的 7 项（数字滚动、进度环、复制按钮、排序让位、token 收口与弹簧预设）**，每批用 gfxinfo 基线复测；P1 中优先补「弹层退场、布局切换、异步按钮试点」；P2 与外部库评估一律独立立项。

---

## 7. 独立复核补充（2027-01-01）

> 本节在**完全未预先阅读**本目录三份既有文档的前提下，独立完成 8 库特性调研与当前代码仓核查后补写，重点记录：① 与既有三份文档相比**已过时或需修正的事实**；② **新发现的低成本落点**；③ 对既有分歧判定的复核表态与**收敛后的施工顺序微调**。

### 7.1 代码基线事实刷新（已逐行核验）

| 项 | 前三份文档口径 | 当前代码仓实测结果 | 影响 |
| --- | --- | --- | --- |
| 散落 `CubicBezierEasing` | 写「3 处」，含 `FloatingGlassHeader.kt:79/80` 的 `(0.32, 0, 0.16, 1)` | 全仓仅剩 **2 处**，且完全相同：`TopLevelTabHost.kt:140`（`TabSlideEasing`）与 `SettingsGlassPicker.kt:63`（`PreviewSlideEasing`），均为 `CubicBezierEasing(0f, 0f, 0.2f, 1f)`；`FloatingGlassHeader.kt:80-83` 已改为五次平滑函数 `headerFadeSmootherstep` | P0 缓动收口工作量更小，仅合并 2 处重复常量到 `Motion.kt` |
| `setPrimaryClip` 复制入口 | 列举 5 处，部分漏列 | 全仓实测 **6 处**：`DiagnosticLogDialog.kt:50`（弹窗 `copied` 图标于 `:111` 硬切）、`ChannelScreen.kt:197`、`DetailScreen.kt:820,896`、`FavoritesImportBanner.kt:466`、`StorageDetailScreen.kt:752` | 抽统一 `CopyActionButton` / 复制反馈辅助时需覆盖新增的 `FavoritesImportBanner` 与 `StorageDetailScreen` |
| `StatsScreen.kt` 实际行号 | 写 `CompletionCard` 为 `:766-790` | `HeroCard` 起始 `:453`、`CompletionCard` 起始 `:727`（`drawArc` `:751-769`，静态 `%` 文本 `:771`）、`CategoryCard` 的 `LinearProgressIndicator` 在 `:855` | 方便后续精准定位施工 |
| `tnum` 等宽数字覆盖面 | 笼统写「时间文本已用 `tnum`」 | **已用**：播放器时间/倍速、`DownloadsCards.kt:1151,1172`、`DetailOfflineComponents.kt:155,380`、`DetailOfflineSheet.kt:421`、`ProfileComponents.kt:469,627,1086`；**仍缺**：`StatsScreen.kt`（`HeroCard`、`CompletionCard`、`CategoryCard`）与 `StorageScreen.kt` 清理按钮字节数 | `StatsScreen` 应先补 `tnum` 再接数字滚动，否则位数切换仍会抖动 |
| `Modifier.basicMarquee` | 未核查 | 全仓 **0 处**使用；Compose 原生已内置 | 如仅对播放器长标题做按需跑马灯，无需自研；列表卡片继续保持单行省略 |

### 7.2 新发现的低成本落点（前三份文档未点名）

1. **`Switch` 未统一走 `HapticSwitch`（Animate UI 相关，极低成本）**：
   - 全仓除 `SettingsComponents.kt:155`（`HapticSwitch` 内部）外，仍有 **3 处裸调 `Switch(...)`**：`PlayerSettingsSheet.kt:136`、`SettingsPlaybackSheets.kt:386`、`StorageScreen.kt:681`。
   - 相比自绘 thumb 拉伸的高回归成本，**先把这 3 处收口到 `HapticSwitch`**（统一触感开关语义），收益更实在、风险接近零；若后续确实想增强按压弹性，可在 `HapticSwitch` 内部统一叠加轻微按压回弹或等待 M3 自身演进。
2. **`BottomBarPreviewBox` 预览宽度用了 tween 而非弹簧（Motion 相关，极低成本）**：
   - `SettingsBottomBarSheet.kt:283-292` 的 `previewWidth` 使用 `animateDpAsState(animationSpec = Motion.pageEnter<Dp>())`（`FastOutSlowInEasing` 线性时长）。切换 `3 ↔ 4` 槽位时改为 `Motion.MorphSpring`（或新建 `LayoutSpring`）即可获得自然的邻项让位手感，且无需引入 `animateBounds`。
3. **`SiteSwitcherPill` 内联自建了 `liftedLensStyle`（Liquid Glass React 相关，风格收口）**：
   - `SiteSwitcherPill.kt:202-238` 内联调用 `GlassStyle.clear.material3(...)` 自建抬起透镜样式，而未复用 `GlassStyles.lensStyle()`。这本身是小字可读性调优的结果（`blurRadius = 1.5.dp` 略低于底栏透镜的 `3.dp`），后续核查 `refractionHeightFraction` 边缘带时建议**同步抽回 `GlassStyles.kt` 作为命名工厂（如 `switcherLensStyle`）**，维持 `GlassStyles` 单一真源规范，同时**不削弱 `ULTRA` 档光学观感**。
4. **离线下载进度条缺乏平滑跟随（Magic UI 相关，高感知低成本）**：
   - `DownloadsCards.kt:1157-1166` 与 `DetailOfflineComponents.kt:385-395` 的 `LinearProgressIndicator` 直接绑定离散 `task.progress`，分片完成时会生硬跳格；先补 `animateFloatAsState(task.progress, Motion.MorphSpring)` 平滑过渡，再配合节流后的整型百分比 `RollingNumber`，即可覆盖大部分用户对「流畅下载进度」的体感期待，而**不必急于上常驻流光动画**。
5. **`GroupSortSheet` 的拖拽浮起态硬切（dnd-kit 相关）**：
   - `GroupSortSheet.kt:274` 拖起时直接 `if (isDragging) Modifier.shadow(8.dp) else Modifier`，且松手立即 `draggingId = null; dragOffset = 0f`。在「邻项让位 + 松手落位弹簧」之外，顺手给拖起态加 `scale`（约 `1.02f~1.03f`）与阴影平滑进出（默认不加倾斜角，保持竖向轴对齐），体感会提升一个台阶。

### 7.3 对既有分歧判定（D1~D10）的独立复核意见

- **完全赞同的判定**：
  - **D2 不引 `sh.calvin.reorderable`**：`GroupSortSheet` 已沉淀了 `key(item.id)`、把手独占手势、`ListAreaVerticalScrollBlocker`、边缘自动滚动、位次夹紧与 TalkBack `customActions`，自研增量补视觉层是 ROI 最高的选择。
  - **D5 不双轨接入 `MaterialTheme.motionScheme`**：`Motion.kt` 保持全仓单一真源，仅把 M3 Expressive 的 `EmphasizedDecelerate/Accelerate` 曲线值吸纳为命名 token。
  - **D6 否决个人页光晕持续漂移**：与 `ProfileScreen` 用 `derivedStateOf` 避免无意义 Canvas 重绘 / Haze 重录的设计初衷一致，守住 `chrome_interact` 最热路径。
  - **D8 主线不自研 AGSL 滤镜**：Haze `2.3.0` 已具备完整 GPU 折射、色散、菲涅尔与 `ambientResponse`，后续仅做参数核查与 `GlassStyles` 工厂收口。
  - **D9 外部生态库留作附录、不进本期主线**：避免依赖膨胀。
- **补充微调的意见**：
  - **D1 / D3 批内拆细**：虽然 P0 合计 7 项都很合理，但建议按**独立可回滚的原子提交**拆分推进：
    1. `Motion.kt` 缓动/弹簧 token 收口 + 2 处重复 `CubicBezierEasing` 替换 + `SettingsBottomBarSheet` 预览宽度换弹簧 + 曲线单测（零风险基建）；
    2. 3 处裸 `Switch` 收口为 `HapticSwitch`（顺手修复触感不一致）；
    3. `RollingNumber` 纯 Compose 组件 + 槽位拆分/方向/环绕单测 + `StatsScreen` 进度环扫弧 & `tnum` 补齐 + `DownloadsCards` / `DetailOfflineComponents` 进度条平滑；
    4. `CopyActionButton` 统一图标 morph，覆盖实测的 6 处复制入口；
    5. `GroupSortSheet` 自研拖拽让位/浮起/落位弹簧（纯函数偏移映射单测先行）。
  - **进度条流光与 BorderBeam 进一步降温**：这两项都涉及 `rememberInfiniteTransition`，在本项目「非活跃即停 + 不塞进 `hazeSource` + OLED 克制观感」约束下，**优先做确定性平滑进度 + 完成对勾 morph**；流光与边框光束仅在完成上述 P0 并确认真机收益后再单点评估。
