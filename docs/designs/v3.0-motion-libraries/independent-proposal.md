# v3.0 动效库借鉴方案（独立版）

> 撰写前提：本文在**未阅读**同目录 `motion-libraries-analysis.md` 的情况下独立完成，用于后续与既有方案做交叉比对。
>
> 调研范围：8 个开源 Web UI 动效库（liquid-glass-react / motion / number-flow / dnd-kit / animate-ui / react-bits / magic-ui / bezier-easing），以及本仓库当前动效实现现状（`release/v2.4.5-glass` 分支，代码基线 `3d70f9d`）。
>
> 方法：三个只读子任务并行完成——前 4 库调研、后 4 库调研、本仓库动效现状审计；本机验证结论均带 `路径:行号`，库侧结论来自各仓库 README / 官方文档 / 源码要点。

---

## 0. 一句话结论

这 8 个库**没有一个可以直接装进 Android 工程**，但它们恰好覆盖了本项目动效体系目前最薄弱的四块：**数字与进度的连续变化（number-flow / magic-ui）**、**拖拽重排的让位与落位（dnd-kit / motion）**、**状态切换的可中断微交互（animate-ui / motion）**、**玻璃表面的指针弹性与高光（liquid-glass-react）**。

按「体感收益 ÷ 成本 ÷ 性能代价」排序，真正值得做的只有 **9 项**，其中 4 项是低成本高感知的「低垂果实」；而 Web 端最炫的 **SVG 位移折射、WebGL/AGSL 背景、逐字标题动画、全屏动态底图** 在本项目里要么与 Haze 2.3.0 已有能力重复，要么触碰 120Hz 与毛玻璃页面的 GPU 预算，应当明确**不做**或仅做极克制的单点尝试。

---

## 1. 评估框架

### 1.1 四维评分

| 维度 | 说明 |
| --- | --- |
| 体感收益 | 用户是否能一眼感知、是否落在高频路径（切页、排序、看统计、点复制） |
| 视效/手感属性 | 偏「视效美化」还是偏「交互手感/信息表达」 |
| 移植成本 | 1=纯 Compose API 可复刻；3=需自建测量/布局逻辑；5=需 AGSL/离屏渲染或重写架构 |
| 性能代价 | 低=只动 `graphicsLayer`/绘制层；中=触发布局测量或单点模糊；高=常驻 rAF/着色器/全屏模糊 |

### 1.2 本项目的硬约束（先划红线）

1. **不引入新依赖**：Compose BOM 2026.09.00 + Haze 2.3.0 已够用，8 个库全部是 Web 生态，只借思想不借代码。
2. **动画值不进组合期**：`FloatingGlassDock.kt:92,243`、`AppModalOverlays.kt:742,787` 已确立「`Animatable` 只在布局/绘制/图层阶段读」的范式，新动效必须沿用，避免逐帧整树重组。
3. **毛玻璃页面零额外实时模糊**：`FollowedSplitContent.kt:140,176` 的 120Hz 零 GPU 负担约定；全屏/列表内不做 `Modifier.blur`。
4. **非活跃即停**：`VideoCards.kt:84-118` 的 shimmer 门控、`TopLevelTabHost.kt:171-174` 的过渡标志、`HomeScreen.kt:664` 的浮层暂停轮播都是既有护栏，无限循环动画必须照此办理。
5. **性能基线可量化**：`docs/baselines/v3.0.0-glass/benchmark-gfxinfo-baseline.md`——OnePlus PKG110 / Android 15 / 120Hz，`combined` ULTRA janky 3.66%（verify）/ 3.30%（speed），`chrome_interact` ULTRA janky 6.69% / p95 40ms 是全仓最热路径，任何新增动效都不能在它上面加常驻模糊或逐帧重组。
6. **统一 token**：`ui/theme/Motion.kt` 已定义 4 档时长 + 4 套弹簧，但仓库里仍有 42 处 `tween(`、12 处 `spring(` 与 6 处私有弹簧（`AppModalOverlays.kt:122-140`、`ElasticPress.kt:27-42`、`SwipeRevealRow.kt:77,89`、`DockPhysics.kt:11-67`），需要先收口再谈新增。
7. **无障碍与降级**：系统关闭动画/降低动态时，自写的 `Animatable` 循环与延迟必须降级为直接终态（Compose 动画协程会自动遵循 `MotionDurationScale`，但手写 `while(true)` 循环与 `LaunchedEffect` 延迟不会）。

### 1.3 现状速览（只列与本方案相关的缺口）

| 模块 | 现状 | 缺口 |
| --- | --- | --- |
| 统计页进度环 | `StatsScreen.kt:766-790` 静态 `drawArc` + `"${roundToInt()}%"` 静态文本 | 无扫弧动画、无数字补间、无 `tnum` 等宽对齐 |
| 统计/个人页数字 | `StatsScreen.kt:480-535`、`ProfileComponents.kt:620-632` 静态 `Text`（后者已有 `tnum`） | 无逐位滚动、无变化过渡 |
| 拖拽排序 | `GroupSortSheet.kt:165-235,268-317` 把手拖拽，换位即刻改列表，仅 8dp 阴影 + tick | 无相邻项让位动画、无落位弹簧、无浮起缩放 |
| 布局切换 | `HomeScreen.kt:438-441` `Fixed(1/2)` 列数硬切；`VideoLayoutToggle.kt:33-52` 只写偏好 | 无 `animateContentSize`/`AnimatedContent`，卡片瞬移 |
| 列表 | 全仓无 `animateItem` | 增删/重排无过渡 |
| 复制反馈 | `DetailScreen.kt:802-810,878-891`、`ChannelScreen.kt:172-198`、`DownloadsScreen.kt:600-607` 剪贴板 + Snackbar；`StateViews.kt:212-218,280-300` 等 `copied` 状态 2s 后硬切图标 | 图标无 morph/缩放，反馈分散在 5+ 处 |
| 弹层退场 | `InWindowOverlayHost.kt:205-210` `entries.removeAt` 立即移除 | 无退场动画 |
| 玻璃微交互 | `ElasticPress.kt:51-114` 仅整体 scale 1.06 + 4dp 位移；`FloatingGlassDock.kt:461` 已有指尖径向高光 | 无方向性拉伸、按钮无指针高光 |
| 骨架/光晕 | `StateViews.kt` shimmer、`ProfileComponents.kt:290-336` Canvas 光晕、`BrandLogo.kt` 已较完善 | 基本无需新增 |

---

## 2. 逐库拆解

### 2.1 Liquid Glass React（rdev/liquid-glass-react）

**核心用法**：用 SVG filter（`feImage` + 3 组 `feDisplacementMap` + `feBlend screen` + `feGaussianBlur`）配合 `backdrop-filter` 做边缘折射、色散与霜化；`shader` 模式用 WebGL 离屏生成位移图。

**关键参数**：`displacementScale=70`、`blurAmount=0.0625`（模糊 4~12px + 0.0625×32）、`saturation=140`、`aberrationIntensity=2`、`elasticity=0.15`、`cornerRadius=999`、`mode=standard/polar/prominent/shader`、`overLight`。

**真正值得学的交互**：
1. **近距离弹性**：指针距边缘 200px 内才渐入，平移量 = (指针 − 中心) × `elasticity` × 0.1 × 衰减系数——越靠边越跟手，中心不抖。
2. **方向性缩放**：`scaleX = 1 + |nx|·s·0.3 − |ny|·s·0.15`（下限 0.8），沿指针方向拉伸、垂直轴压缩，按压再 `scale(0.96)`。
3. **边框高光跟随**：渐变角 `135° + mouseOffset.x × 1.2°`，亮度随横向偏移增强；色散只作用在边缘（RGB 位移 `sign / sign−0.05a / sign−0.1a`，边缘 mask 裁剪、中心还原）。

**性能与移植**：
- 完整视觉（位移 + 色散）在 Android 上无等价物，需要 AGSL `RuntimeShader`（minSdk 33 可用）或离屏渲染 + `RenderEffect`；而本项目 Haze 2.3.0 的 `GlassStyles.kt` 已经提供 `refractionStrength`（0.12~0.66）、`chromaticAberrationStrength`（0~0.20）、`specularIntensity` / `lightPosition` / `fresnel`，**再叠一层自研位移着色器属于重复建设且显著抬高 GPU 成本**。
- 交互层（近距离弹性、方向缩放、指针高光）是纯 `pointerInput + Animatable + graphicsLayer`，成本低。

**结论**：**学交互，不学滤镜**。落到 `ElasticPress.kt` 做「方向性拉伸 + 按压高光」，落到 `FloatingGlassDock.kt` 把已有的指尖高光泛化。完整折射/色散继续交给 Haze，不自研。

---

### 2.2 Motion（motiondivision/motion，原 Framer Motion）

**核心用法**：JS/React/Vue 动画引擎，四块能力——spring 物理、layout 动画（FLIP + `layoutId` 共享元素）、手势（`drag` / `whileDrag` / `dragConstraints` / `dragElastic` / `dragMomentum`）、`AnimatePresence` 退场。

**关键参数**：
- spring：`{stiffness:100, damping:10, mass:1}` 或 `{duration:800ms, bounce:0.3}`、`visualDuration`、`velocity`、`restDelta/restSpeed`；`bounce` 与阻尼比换算 `ζ = bounce<0 ? 1/max(1+bounce,.05) : max(1-bounce,.05)`。
- layout：`layout`、`layoutId`、`layout="position"`、`LayoutGroup`、`layoutScroll`、`layout.path:arc()`、`transition.layout`。
- 拖拽：`dragConstraints`、`dragElastic`、`dragMomentum`、`dragSnapToOrigin`、`dragTransition{bounceStiffness,bounceDamping}`、`dragDirectionLock`。

**真正值得学的交互**：
1. **弹簧可被中断并继承当前速度**：中途反向不会先跳回起点，这是「跟手」的核心来源。
2. **`layoutId` 共享元素**：列表项 → 详情、Tab 指示条跨容器连续变形。
3. **列表重排/增删自动 FLIP**：只动 `translate + scale`，并自动校正圆角与阴影；滚动容器需 `layoutScroll`。

**性能与移植**：
- Compose 的 `spring(dampingRatio, stiffness)` 没有 `mass` 参数，需按 `stiffness = k/m`、`dampingRatio = c/(2√(km))` 换算后写进 token；`bounce→ζ` 公式可直接借用。
- 速度续接：`Animatable.animateTo(target, initialVelocity = ...)` 或 `spring(..., visibilityThreshold)` 已支持；`AnimatedContent` 承担 `AnimatePresence` 的进出场；`Modifier.animateItem()` 承担 LazyList 重排。
- `layoutId` 级别的跨页面共享元素在 Compose 需 `SharedTransitionLayout`（Navigation 2.9.8 可用但需改造 NavHost 结构），成本高、回归面大。

**结论**：**借参数模型与动画语义，不借 API 形态**。优先做：Motion token 收口（含 `bounce→ζ` 换算与速度续接约定）、列表 `animateItem`、布局切换 FLIP；共享元素转场列为可选项。

---

### 2.3 NumberFlow（barvian/number-flow）

**核心用法**：跨框架数字滚动组件（custom element + shadow DOM），把数值变化渲染成「每位 0–9 整列滚轮」。

**关键参数**：`value`、`format`（`Intl.NumberFormatOptions`）、`locales`、`prefix/suffix`、`trend`（默认 `Math.sign(new-old)`，决定 9→0 走短路径环绕）、`transformTiming`（默认 900ms 弹簧采样 `linear()`）、`spinTiming`、`opacityTiming`（450ms ease-out）、`digits`、`respectMotionPreference`、`plugins`。

**真正值得学的交互**：
1. **按位滚轮 + 环绕**：不是整体数字补间，而是每位独立从旧数字滚到新数字，跨 9→0 走最短方向。
2. **宽度 FLIP**：位数变化（9→10）时整体宽度平滑过渡，不把中间假值（如 99）显示出来。
3. **可访问与降级**：`role=img` + `ariaLabel` 只读最终值；不可见/后台/减弱动态时跳过动画与测量；只动一个 CSS 变量，打断时 `composite:'accumulate'` 叠加。

**性能与移植**：
- Compose 几乎 1:1：每位一列 `Text`（0–9 竖排）放 `graphicsLayer { translationY = ... }`，外层 `clipToBounds()` + 上下渐隐遮罩（`BlendMode.DstIn` 或 `drawWithContent` 渐变）；`Animatable` 续速处理打断。
- 数值格式化用 `NumberFormat` / `DecimalFormat` 拆成「符号 + 整数位 + 小数点 + 小数位」，等宽用 `fontFeatureSettings = "tnum"`（项目已有先例 `ProfileComponents.kt:620-632`）。
- 纯绘制层动画，零布局重排（除位数变化时的一次宽度测量），性能成本极低。

**结论**：**最高优先级**。落点：`StatsScreen.kt:766-790` 环形进度（扫弧 + 逐位数字 + 百分号固定位）、`StatsScreen.kt:480-535` 计数卡片、分类百分比 `StatsScreen.kt:850-871`；`VideoPagination.kt` 页码切换可选。

---

### 2.4 dnd-kit（clauderic/dnd-kit）

**核心用法**：可访问拖放工具包，分层为 sensors（指针/键盘）→ modifiers（轴向/边界约束）→ collision（碰撞检测）→ sortable（排序策略与 transition）。

**关键参数**：
- `useSortable({ id, index, group, transition: { duration: 250, easing: 'cubic-bezier(0.25,1,0.5,1)', idle: false } })`
- `PointerSensor` 激活约束 `Distance(5px)` / `Delay(200ms, tolerance{x:10,y:5})`
- 碰撞：`pointerIntersection`、`shapeIntersection`、`closestCenter`、`directionBiased`
- 修饰：`restrictToVerticalAxis`、`restrictToWindowEdges`、`createSnapModifier`
- `OptimisticSortingPlugin`：拖拽中直接移动 DOM 并更新 index，其余项 transition 到新位，松手提交状态。

**真正值得学的交互**：
1. **激活阈值**：5px 位移或 200ms 长按才进入拖拽，区分点击与拖动。
2. **乐观重排**：被拖项跟手，其余项在拖拽过程中就用 250ms `cubic-bezier(0.25,1,0.5,1)` 平滑让位，而不是松手才换。
3. **键盘/读屏替代**：键盘拖拽 + live region 播报，排序不应只服务手指。

**性能与移植**：
- Compose 无现成 sortable：需自建「激活阈值 → 被拖项 `graphicsLayer` 跟随 → 用行高 + 间距计算目标位次 → 其余项 `animateItem()`/`offset` 让位 → 松手弹簧落位」。
- 本项目 `GroupSortSheet.kt` 已有正确的地基：`key(item.id)`、把手独占手势、边缘自动滚动、偏移按位次夹紧、`moveItemInList` 纯函数可单测（`FollowGroupSortSheetTest.kt`）。**缺的正是让位与落位动画**，属于在既有正确逻辑上补视觉层，回归面可控。
- 注意 `GroupSortSheet.kt` 用 `Column + verticalScroll` 而非 `LazyColumn`，`animateItem()` 不适用；需对每行 `graphicsLayer { translationY = animateFloatAsState(targetOffset) }` 或 `animateContentSize` 外的手写偏移弹簧。列表项数量少（分组/收藏夹通常 < 30），手写弹簧成本可接受。

**结论**：**值得做，中等成本**。落点：`GroupSortSheet.kt` 拖拽行加「浮起 scale 1.03 + 阴影加深 + 其余行让位 200~250ms + 松手落位弹簧」，复用 `ElasticPressDefaults` 之外的排序专用弹簧 token；`SwipeRevealRow.kt:73-94` 可顺带补速度 fling 与删除折叠（次要）。

---

### 2.5 Animate UI（imskyleen/animate-ui）

**核心用法**：给 Radix / Base UI / React Aria 原语加动画的 drop-in 层（基于 Motion），覆盖 Switch、Tabs、Progress、CopyButton、LiquidButton、RippleButton、Splitting/Rolling/Morphing/Typing Text、Counting/Sliding/Scrolling Number、AutoHeight、Magnetic、Tilt 等。

**关键参数**：
- Switch：Thumb 默认 `spring{300, 25}`，按下时向中间拉伸 3/16 宽度。
- CopyButton：`spring{550, 30, restSpeed:10}`、`tapScale 0.97`、`delay 3000ms`，图标以 `0.15s ease[.23,1,.32,1]` 缩半 + `blur(2px)` 交叉切换。
- Tabs：指示器 `spring{300, 30}`；Panel 高度 `0.45s ease[.4,0,.1,1]`，内容变高 `spring{660, 52}`。
- CountingNumber：`spring{90, 50}`，**直接写 DOM 不走 React 渲染**。
- SplittingText：`x:150→0` / `opacity 0→1`，`0.7s easeOut`，stagger 字 0.05 / 词 0.2 / 行 0.3。

**真正值得学的交互**：
1. **按下拉伸、中途反向无跳变**：状态切换本质是「可中断的 spring 重定向」，不是固定时长动画。
2. **复制按钮的图标 morph**：旧图标缩半 + 轻微模糊退场，新图标反向进场，3 秒后复位。
3. **数字直接写绘制层**：CountingNumber 绕开 React 渲染，与本项目「动画值不进组合期」的约束同构。

**性能与移植**：全部可在 Compose 复刻（`Animatable(spring)` 重定向、`AnimatedContent`、`graphicsLayer` 缩放、`Modifier.blur` 仅用于 16~20dp 小图标）。Switch 若用项目现有 `HapticSwitch`（`SettingsComponents.kt:148`）需评估是否自绘；M3 `Switch` 的 thumb 拉伸在 Material3 1.5 已有类似表达，优先级低。

**结论**：**复制按钮 morph 是低成本高感知项**，落点统一收口 `AppCopyButton` / `CopyIconButton`，替换 `StateViews.kt:212-218,280-300`、`DiagnosticLogDialog.kt:63-67,108-121`、`PlayerOverlays.kt:373-377,508-527`、`DetailComponents.kt:1001-1026` 的硬切图标；Switch 拉伸列为可选。

---

### 2.6 React Bits（DavidHDev/react-bits）

**核心用法**：220+ 动画组件集（Text 33 / Animations 39 / Components 48 / Micro 34 / Backgrounds 67），每个组件提供 JS/TS × CSS/Tailwind 四变体；大量背景类基于 Canvas / WebGL shader 常驻 rAF。

**关键参数**：
- SplitText（GSAP）：`delay 50ms/字`、`duration 1.25s`、`staggerFrom start|center|end|edges|random`、`splitType chars|words|lines`、`effect rise|fade|blur|flip|pop|skew|wave`、`mask`、`trigger view|load|hover|click`、`hoverEffect lift|wave`。
- CountUp：`mode count|roll`、`easing easeOut|linear|expo|spring`、`duration 2s`、`format standard|compact`、`trigger view|load`、`replayOnHover`。
- ClickSpark：`sparkCount 8`、`sparkSize 14`、`sparkRadius 30`、`duration 500ms`、`gravity 0-2`、`spread 360`、`layer front|back`。
- AnimatedList：`animation pop|slide|fade`、`stagger .05`、`enableArrowNavigation`。

**真正值得学的交互**：
1. **`mask + staggerFrom` 参数化入场**：按字符/词/行、从中心/边缘/随机、带遮罩的 rise，是一套可复用的「文字入场参数表」。
2. **`layer=back` 的点击粒子**：火花从按钮边缘溢出（绘制在按钮下层），比全屏彩带克制。
3. **CountUp 的 `roll` 模式**：逐位里程表 + 动态模糊，与 number-flow 同思路。

**性能与移植**：
- 文字逐字入场：Compose 用 `AnimatedContent`/逐字 `Animatable` + `graphicsLayer` 即可；但**每个字一个动画节点**，在列表项或高频路径上会放大重组与测量，只适合首屏一次性标题。
- 点击粒子：`Canvas` + 8 个圆点、500ms 内结束，成本低；但需保证 `layer=back` 的绘制顺序与点击热区不冲突。
- 背景类（WebGL/Canvas 常驻 rAF）：Android 需 AGSL `RuntimeShader` 或 GL 线程，且常驻渲染直接违背 120Hz 与耗电约束。

**结论**：**只取「克制入场」与「点击粒子」两个小点，背景类全部不做**。落点：`AboutScreen`/空状态/统计页首屏标题的 BlurFade/SplitText 轻量版（一次播放、不循环）；其余列表、Tab、详情页禁止逐字动画。

---

### 2.7 Magic UI（magicuidesign/magicui）

**核心用法**：copy-paste 动画组件集（Next.js + shadcn + framer-motion），90+ 组件，涵盖 SVG / Canvas / WebGL。

**关键参数**：
- NumberTicker：`value`、`startValue`、`direction`、`delay`、`decimalPlaces`。
- BlurFade：`duration .4`、`offset 6`、`blur 6px`、`inView`；TextAnimate：`by line|text|word|character`、`duration .3`、`once`。
- BorderBeam：`size 50`、`duration 6`、`borderWidth 1`、`initialOffset`、`transition` 可传 `spring{60,20}`。
- MagicCard：`mode gradient|orb`、`gradientSize 200`、`glowSize 420`、`glowBlur 60`。
- Dock：`iconSize 40`、`iconMagnification 60`、`iconDistance 140`。
- ShimmerButton：`shimmerSize .05em`、`shimmerDuration 3s`；AnimatedShinyText：`shimmerWidth 100`；AnimatedCircularProgressBar：`value/min/max` 双色。

**真正值得学的交互**：
1. **Dock 指针距离驱动放大**：连续距离量 → 放大曲线 → spring，本项目 `FloatingGlassDock.kt` 已有按压抬起、拖拽切页、果冻形变，属于**已覆盖**，无需照搬。
2. **BlurFade 复合入场**：`offset 6px + blur 6px + opacity`，比单纯淡入更有质感，但 `blur` 只应作用于单个小元素。
3. **BorderBeam 沿边框巡游**：`PathMeasure` 取圆角矩形路径片段 + `Brush` 平移，适合「当前选中 / 加载中」的单个玻璃胶囊，不适合列表批量使用。
4. **AnimatedCircularProgressBar**：与 number-flow 组合正好补齐统计页进度环。

**性能与移植**：NumberTicker / BlurFade / TextAnimate / BorderBeam / ShinyText 均可复刻；WebGL 类（Globe / Dither / Particles / Floating3D）需 AGSL 或降级，**不采用**；`MagicCard` 光标聚光用 `drawBehind` 径向渐变即可，但项目卡片数量大，仅限详情页头图等单点。

**结论**：**取进度环、BlurFade 小元素入场、可选 BorderBeam（单点）**；Dock 类已有、WebGL 类不做。

---

### 2.8 Bézier Easing（gre/bezier-easing）

**核心用法**：把 CSS `cubic-bezier(x1,y1,x2,y2)` 变成 `easing(x)` 的微库，被 React Native / Reanimated / Motion / lottie-web 内嵌。

**关键点**：要求 `x1,x2 ∈ [0,1]`；`x1==y1 && x2==y2` 时线性短路；越界 clamp；经典实现预计算 11 点采样表 + 牛顿迭代（≤4 次）/ 二分（10 次、1e-7），新版改为解析三次方程求根。

**性能与移植**：纯数值、无分配、开销可忽略；Compose 内置 `CubicBezierEasing` 已等价（同样要求 x ∈ [0,1]），**无需引入任何库**。项目已有 3 处手写 `CubicBezierEasing`（`FloatingGlassHeader.kt:80` 的 `(0.32,0,0.16,1)`、`TopLevelTabHost.kt:140` 与 `SettingsGlassPicker.kt:63` 的 `(0,0,0.2,1)`），应提取为 `Motion.Easing` 命名 token 并补端点/单调性单测。

**结论**：**只借「曲线即参数 + 数值鲁棒」的思想**，把散落的 `FastOutSlowInEasing` 与 3 处私有 bezier 收口到 `Motion.kt`，为后续所有动效提供统一曲线语言。

---

## 3. 综合评估矩阵

| # | 借鉴项 | 来源库 | 类型 | 体感收益 | 视效/手感 | 移植成本 | 性能代价 | 建议 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 逐位数字滚轮 + 环绕 + 宽度 FLIP | number-flow / react-bits / magic-ui | 信息表达 | 高 | 手感+视效 | 低（1-2） | 极低（绘制层） | **P0 必做** |
| 2 | 环形进度扫弧 + 百分比对齐 | magic-ui / number-flow | 信息表达 | 高 | 视效 | 低 | 极低 | **P0 必做** |
| 3 | 复制按钮图标 morph（缩半+模糊+3s 复位） | animate-ui / magic-ui | 微交互 | 中高 | 手感 | 低 | 极低（小图标） | **P0 必做** |
| 4 | 拖拽排序让位 + 浮起 + 落位弹簧 | dnd-kit / motion | 手感 | 高 | 手感 | 中（3） | 低（少量行） | **P0 必做** |
| 5 | Motion token 收口（easing/spring/速度续接） | motion / bezier-easing | 基建 | 间接 | — | 低 | 无 | **P0 必做** |
| 6 | 网格/单列布局切换 FLIP + 列表 `animateItem` | motion | 手感 | 中高 | 手感 | 中 | 中（布局测量） | **P1 建议** |
| 7 | 弹层退场动画（浮层/菜单/Sheet） | motion | 手感 | 中 | 手感 | 中 | 低 | **P1 建议** |
| 8 | ElasticPress 方向性拉伸 + 按压高光 | liquid-glass-react / magic-ui | 玻璃微交互 | 中 | 视效+手感 | 低 | 极低（graphicsLayer） | **P1 建议** |
| 9 | BlurFade / 轻量文字入场（仅首屏一次） | magic-ui / react-bits | 视效 | 中 | 视效 | 低 | 低（单元素模糊） | **P2 可选** |
| 10 | BorderBeam 选中/加载态巡游光边（单点） | magic-ui | 视效 | 中 | 视效 | 中 | 中（PathMeasure/绘制） | **P2 可选** |
| 11 | 点击粒子（ClickSpark，layer=back） | react-bits | 微交互 | 低中 | 视效 | 低 | 低（短时 Canvas） | **P2 可选** |
| 12 | 卡片→详情共享元素转场 | motion `layoutId` | 视效 | 中高 | 视效 | 高（5） | 中 | **暂缓** |
| 13 | Switch 按下拉伸 | animate-ui | 微交互 | 低 | 手感 | 低 | 极低 | **暂缓**（M3 已有近似） |
| 14 | 自研 SVG/AGSL 位移折射与色散 | liquid-glass-react | 视效 | 低（Haze 已有） | 视效 | 高（5） | 高（GPU） | **不做** |
| 15 | WebGL/AGSL 动态背景、常驻粒子 | react-bits / magic-ui | 视效 | 低 | 视效 | 高 | 高（耗电/掉帧） | **不做** |
| 16 | 列表/Tab 逐字入场 | react-bits / magic-ui | 视效 | 低 | 视效 | 低 | 中高（节点爆炸） | **不做** |
| 17 | Dock 指针距离放大 | magic-ui | 交互 | — | — | — | — | **已覆盖**（`FloatingGlassDock`） |
| 18 | 引入 bezier-easing 类库 | bezier-easing | 基建 | — | — | — | — | **不需要**（Compose 内置等价） |

---

## 4. 性能影响分析

### 4.1 按代价分级

**几乎无代价（推荐优先做）**
- 逐位数字滚轮：`graphicsLayer.translationY` + 裁剪，纯绘制层，不触发布局；相比现状的静态 `Text`，只多一个 `Animatable` 与每帧图层位移。
- 环形进度：`drawArc` 的 `sweepAngle` 动画，Canvas 重绘范围仅 72dp 圆环。
- 复制图标 morph：16~20dp 图标内 `scale + alpha`，`blur(2px)` 作用面积极小。
- ElasticPress 拉伸/高光：仍在 `graphicsLayer` 与 `drawBehind` 内，无布局影响。

**低~中代价（需按页评估）**
- 排序让位：行数少（<30），手写偏移弹簧；避免在 `verticalScroll` 中每帧读 `State` 触发整列重组，沿用「只在 `graphicsLayer` lambda 读值」范式。
- 布局切换 FLIP：`animateContentSize` 会触发布局测量，且与 Haze 玻璃卡片叠加时可能放大 `SlowUI`；需在 `home_scroll` / `chrome_interact` 场景用 gfxinfo 复测。
- 弹层退场：仅存在于浮层期间，注意 `InWindowOverlayHost` 的 `zIndex` 栈与 `AppLockGate` 锁屏冻结逻辑，退场动画不得延迟移除导致锁屏期仍绘制。
- BlurFade：仅对单个小元素；`Modifier.blur` 在 Android 12+ 走 RenderEffect，但叠在 Haze 上仍应避免。

**高代价（明确限制）**
- 全屏/大面积 `Modifier.blur`、AGSL `RuntimeShader` 背景、常驻 rAF 循环、列表项逐字动画：直接抬升 `chrome_interact`（当前 ULTRA janky 6.69%、p95 40ms）与 `site_swipe`（ULTRA janky 5.26%）的帧耗时，且增加耗电。

### 4.2 既有护栏必须继承

- 动画值不进组合期（`FloatingGlassDock.kt:243`、`AppModalOverlays.kt:787`）。
- 非活跃 Tab 暂停循环（`VideoCards.kt:87-93`）、浮层期间暂停轮播（`HomeScreen.kt:664`）。
- 新动效不得改变 `GlassStyles.kt` 的 Haze 光学参数与档位语义。
- 系统关闭动画时直接落终态：新组件统一在 `LocalMotionDurationScale`/`MotionDurationScale` 为 0 或 `ANIMATOR_DURATION_SCALE == 0` 时跳过 `Animatable`，不要手写 `while(true)` 无限循环。

---

## 5. 落地路线图

### 批次 A：数字与反馈（P0，低成本，建议 v3.1 首个迭代）

| 任务 | 落点 | 验收 |
| --- | --- | --- |
| `RollingNumber` 组件（按位滚轮、trend 环绕、`tnum`、无障碍只读最终值） | 新增 `ui/components/RollingNumber.kt` | 9→10 位数变化不显示假值；系统关动画直接终态；单测覆盖拆分/环绕纯逻辑 |
| 统计页进度环动画（扫弧 + 数字滚动 + 百分号固定位） | `StatsScreen.kt:766-790` | 进入页面一次扫弧；切 Tab 返回不重复播放；`chrome_interact` gfxinfo 无回退 |
| 复制按钮统一 morph（缩半+模糊交叉+2~3s 复位） | 新增 `AppCopyButton`，替换 `StateViews.kt`、`DiagnosticLogDialog.kt`、`PlayerOverlays.kt`、`DetailComponents.kt` 等 5+ 处 | 图标不抖动、点击热区不变、`copied` 状态与 Snackbar 去重 |
| `Motion.kt` token 收口：新增 `Easing` 命名曲线、`SortSpring`、`NumberSpring`、`bounce→ζ` 工具函数；迁移 3 处私有 bezier 与 6 处私有弹簧 | `ui/theme/Motion.kt` 及引用文件 | 全仓 `CubicBezierEasing` 仅出现在 `Motion.kt`；单测验证端点与单调 |

### 批次 B：拖拽与布局（P0/P1）

| 任务 | 落点 | 验收 |
| --- | --- | --- |
| 排序让位/浮起/落位 | `GroupSortSheet.kt:165-235,268-317` | 拖动时其余行 200~250ms 让位、松手弹簧落位；`key(item.id)` 与把手手势不被破坏；`FollowGroupSortSheetTest` 通过 |
| 网格/单列切换过渡 | `HomeScreen.kt:438-441`、`VideoLayoutToggle.kt` | 切换时卡片位置连续；不触发整页闪烁；`home_scroll` 基线复测 |
| 列表 `animateItem()` | 历史/收藏/频道等 `LazyColumn/LazyGrid` 增删入口 | 仅对可增删列表启用；滚动中不产生额外测量 |

### 批次 C：玻璃微交互与退场（P1）

| 任务 | 落点 | 验收 |
| --- | --- | --- |
| ElasticPress 方向性拉伸 + 按压高光 | `ElasticPress.kt:51-114` | 只读 `PointerEventPass.Initial` 语义不变；不拦截点击；120Hz 下无掉帧 |
| 浮层/菜单退场动画 | `InWindowOverlayHost.kt:205-210`、`AppModalOverlays.kt` | 锁屏/解锁期不延迟清理；`AppLockGate` 行为不变 |
| 玻璃按钮指针高光泛化（可选） | `FloatingGlassDock.kt:461` 已有实现抽象 | 仅悬浮底栏与少量玻璃按钮启用，不扩散到列表 |

### 批次 D：可选视效（P2，单独评估后再做）

- BlurFade/轻量标题入场（仅 `AboutScreen`/空状态首屏，一次播放）。
- BorderBeam 选中态巡游光边（单点）。
- 点击粒子 ClickSpark（`layer=back`，500ms 内结束）。
- 卡片→详情共享元素（需 `SharedTransitionLayout` 改造 NavHost，风险高，暂缓）。

---

## 6. 明确不做清单

1. **自研位移/色散滤镜**（liquid-glass-react 的 SVG filter 路线）：Haze 2.3.0 已提供折射、色散、specular、fresnel；自研 AGSL 重复且 GPU 成本高。
2. **WebGL/AGSL 动态背景、常驻粒子/网格**（react-bits Backgrounds、magic-ui Globe/Dither 等）：常驻渲染与 120Hz/省电约束冲突。
3. **列表/高频区域逐字入场**（SplitText、TextAnimate）：节点与重组成本高，收益低。
4. **引入任何 JS 库或其算法移植包**（bezier-easing 等）：Compose 内置 `CubicBezierEasing` 等价。
5. **全屏 `Modifier.blur` 叠加 Haze**：与毛玻璃页面零实时模糊约定冲突。
6. **Dock 指针放大重做**：`FloatingGlassDock` 已有按压抬起、拖拽切页、果冻形变，重复建设无收益。

---

## 7. 风险与护栏

| 风险 | 缓解 |
| --- | --- |
| 新动效导致 `chrome_interact` 掉帧 | 每批次后用 `scripts/glass-gfx-bench.ps1` 复测三档；新增动画只在绘制层，不在该路径加 blur/循环 |
| 排序动画破坏既有拖拽正确性 | 保留 `key(item.id)`、把手独占手势、边缘自动滚动与偏移夹紧；先补单测再改视觉 |
| 浮层退场与 `AppLockGate`/锁屏冻结冲突 | 退场动画只改绘制 alpha/scale，条目移除时机仍由原状态机决定；锁屏期直接跳过 |
| 系统关闭动画时仍循环 | 统一走 `MotionDurationScale` 检查；手写循环加门控 |
| Token 收口引发大面积 UI 回归 | 收口只做等价替换（相同数值/曲线），单独提交，不动行为；先跑 `:app:testDebugUnitTest` 与 lint |
| 视效膨胀 | 所有 P2 项单独立项、单独评审，默认不进入主线 |

---

## 8. 总结（给决策者的 6 行）

1. **最值得做且最便宜**：number-flow 式逐位数字滚轮 + 统计页进度环动画（P0，纯绘制层）。
2. **第二便宜**：animate-ui 式复制按钮图标 morph，顺手统一 5+ 处分散反馈（P0）。
3. **手感提升最大**：dnd-kit 式排序让位/落位（P0，中成本，地基已具备）。
4. **体系性收益**：motion 的 spring 参数模型与 bezier-easing 的曲线收口，统一进 `Motion.kt`（P0，零行为变化）。
5. **谨慎做**：布局切换 FLIP、列表 `animateItem`、弹层退场、ElasticPress 方向拉伸（P1，需复测基线）。
6. **不做**：自研折射/色散滤镜、WebGL 背景、列表逐字动画、任何 Web 库移植（与 Haze 重复或触碰性能红线）。
