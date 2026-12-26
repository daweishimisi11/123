# 液态玻璃 UI 实测问题与整改方案（v2.4.0 探索性实测）

> 依据 2026-12-26 真机（b67bb66c，Android 15，1264×2780，560dpi，120Hz）实测结果与用户反馈编制。
> 证据截图：`docs/plans/v2.4.0-liquid-glass-explore/shots/`（原图与更多截图在 `.workbuddy-ai/glass-audit/shots/`，`gfx_*.txt` 为原始帧率数据）。
> 本轮仅做只读实测与方案沉淀，尚未改动业务代码。

---

## 1. 用户决策总表

| 编号 | 问题 | 决策 | 处理批次 |
|---|---|---|---|
| S1 | 详情页点播放崩溃（`NoSuchMethodError: Slider`），崩溃后系统切回后台浏览器页面 | **必修，最高优先级** | 第 1 批 |
| M1 | ULTRA 底栏抬起透镜内文字被上层玻璃冲淡 | **修（仅下移绘制顺序，保留该玻璃层与全部光学参数）** | 第 2 批 |
| M2 | ULTRA 底栏穿透偏高、标签可读性 | **保留穿透特性，仅文字颜色/投影增强（不改玻璃本体，见 §2.2）** | 第 2 批 |
| M3 | 收藏选择 BottomSheet 键盘遮挡「完成」 | **接受不改**（先 ✓ 提交，键盘收起后自然可点完成） | — |
| M4 | NONE 顶栏仍有 6% 残影 | **保留，不改**（设计即如此） | — |
| M5 | 创作者索引/频道筛选栏第二枚胶囊被硬裁切 | **改排列方式** | 第 2 批 |
| M6 | SiteSwitcherPill 改为底栏同款液态玻璃；胶囊太细长 | **改样式与比例** | 第 2 批 |
| M7 | 菜单/操作表对比度 + 菜单右侧空白过大 | **文字投影/描边 + 细边 + 收紧菜单宽度（不提高不透明度）** | 第 2 批 |
| M8 | 玻璃档位长列表滑动掉帧 | **必修，重点优化** | 第 3 批 |
| L1 | 浅色 ULTRA 抬起透镜边界/折射不可辨 | **仅增强边界（细边/高光，不降通透）** | 第 2 批 |
| L2 | FADE 切页中间帧叠加重影 | **预期行为，不改**（crossfade 本就叠加） | — |
| L3 | 搜索顶栏未适配液态玻璃；搜索实际可用 | **搜索输入框玻璃化 + 补测结果页** | 第 2 批 |
| N1 | 收藏/关注「编辑排序」面板每行纯黑底色 | **修**（用户新反馈） | 第 2 批 |

---

## 1.1 全局硬约束（2026-12-26 追加）

> **任何整改不得削弱液态玻璃观感**：不得通过降低透明度、降低模糊半径、去掉/减弱折射与色散、删除玻璃层、滚动期自动降级等方式换取可读性或性能。
> - 可读性问题（M1/M2/M6/M7/L1）优先用 **文字颜色/字重/文字投影或描边、细边/rim/specular 高光、绘制顺序调整** 解决，玻璃本体参数保持不变或增强；
> - 性能问题（M8）只做 **零视觉变化** 的实现层优化；若某项优化必然改变观感，必须附 A/B 截图与数据交用户决定，不默认实施；
> - 任何“看起来更实/更糊/更淡”的改动都视为不符合验收。

---

## 2. 逐项方案

### S1（严重 / 第 1 批）详情页播放崩溃

**现象**：首页（123）→ 视频详情 → 点击封面「播放」，1–2s 后进程崩溃；崩溃后系统切回后台 Via 浏览器原先正在浏览的页面（并非应用主动拉起浏览器），从该页面返回后回到应用首页。

**证据**：`shots/140_detail.jpg`（崩溃前详情页）、`shots/146_detail_playing.jpg`（崩溃后系统回到后台 Via 浏览器原页面的现场，并非应用打开浏览器）；crash 日志 15:40:05 PID 9536：
`java.lang.NoSuchMethodError: No static method Slider(...) in class Landroidx/compose/material3/SliderKt;`
栈顶 `PlayerControlComponentsKt.PlayerProgressSlider(PlayerControlComponents.kt:388) → PlayerControls → VideoPlayer`。

**根因（已用 `dependencyInsight --offline` 确认）**：
- `debugCompileClasspath` 解析 `androidx.compose.material3:material3:1.4.0`（Compose BOM 2026.09.00 约束）；
- `debugRuntimeClasspath` 解析 `androidx.compose.material3:material3:1.5.0`（Haze 2.3.0 传递的 `org.jetbrains.compose.material3:material3-android:1.13.0` 与 `material3-ripple-android:1.5.0` 冲突裁决抬高）；
- `ui` / `foundation` 编译与运行期均为 1.13.0，无差异，**仅 material3 版本分裂**；
- 源码按 1.4.0 的 `Slider(value, onValueChange, modifier, enabled, onValueChangeFinished, colors, interactionSource, steps, thumb, track, valueRange)` 编译，运行时 1.5.0 已无该签名 → 播放控制层一显示即崩。
- **现象补充**：崩溃后系统切回后台 Via 浏览器原页面，是应用进程死亡后返回后台任务栈的附带现象，**不是应用拉起浏览器或广告跳转**，与崩溃根因无关；无需排查 WebView/外链/浏览器兜底，修复目标只有消除 `Slider` 崩溃本身。

**修复方案**：
1. 在 `gradle/libs.versions.toml` 显式声明 material3 版本 `1.5.0`（或升级 `composeBom` 到映射 1.5.0 的版本），并在 `app/build.gradle.kts` 显式依赖/约束 `androidx.compose.material3:material3:1.5.0`，确保编译期与运行期一致；优先对齐到 1.5.0（与 Haze 传递的 JetBrains Compose 1.13.0 匹配），不建议强行降到 1.4.0（可能把同类缺方法风险转给 Haze 桥接库）。
2. 用 `./gradlew --offline :app:dependencyInsight --configuration debugCompileClasspath|debugRuntimeClasspath --dependency androidx.compose.material3:material3` 双端确认均为 `1.5.0`；检查 `debugAndroidTest` 配置同样一致。
3. 若 1.5.0 下 `PlayerProgressSlider` 仍有 API 变化（如参数弃用），按 1.5.0 实际签名最小调整 `PlayerControlComponents.kt:388`，不改交互与样式。
4. 编译安装 debug 包后真机复测：详情页点播放正常起播/暂停/拖动进度条；验证 PiP、横竖屏、全屏进出、预览弹窗；确认不再崩溃（崩溃消失后自然不再切回后台浏览器页面）；若仍崩溃，按 crash 日志定位崩溃点，不按外链/浏览器跳转排查。
5. 补一个编译期依赖一致性检查（CI 或 Gradle 校验任务），防止 BOM 与 Haze 再次把 material3 分裂。

**验收**：`logcat -b crash` 无新 `NoSuchMethodError`；播放控制层、PiP、旋转、全屏均可正常使用。

---

### M1（中等 / 第 2 批）ULTRA 底栏抬起透镜内文字被冲淡

**证据**：`shots/47_dock_press_home_dark_ultra.jpg`、`shots/crop_47_lens.png`（深色文字变暗灰粉）、`shots/crop_40_lens.png`（浅色变浅粉）；对照 `shots/crop_46_lens.png`（STANDARD 正常深洋红）。

**根因**：`FloatingGlassDock.kt:581-599` 仅 ULTRA 档在 `DockItemsRow` **之后**再叠一层 `lensContentGlassStyle` 的 `hazeGlass`（alpha = lift × 0.65），把采样的背景模糊画面盖到了图标/文字上。

**方案（已按「不得削弱玻璃效果」修订，不删除该层）**：
- **不删除** `lensContentGlassStyle`：保持现有那个带 `offset(lens bounds)`、`width/height`、`clip(lensShape)`、`graphicsLayer { alpha = lift × 0.65 }` 的 Box 原样不变，只把它**移到内层内容 Box 中 `DockItemsRow` 之前**（仍处于外层 `ClipOp.Intersect` 透镜裁剪内），绘制顺序改为「透镜玻璃 → ULTRA 微折射内容层 → 图标/文字」；不要把 `hazeGlass` 改挂到整个胶囊容器上（会改变作用范围）；
- 保留其全部光学参数（`refractionStrength 0.36`、`blurRadius 1.dp`、`refractionDetailIntensity 0.42`、`chromaticAberrationStrength 0.10`、`whitePoint 0.08/0.02`），透镜内部的二次折射、色散与白点提亮不变，只是不再盖住文字；
- 若仍想要额外的晶体高光，可在最外层透镜玻璃上通过 `specular`/`rim` 或极低 alpha 高光渐变实现，不得降低文字对比；
- `GlassStyles.lensContentStyle` 保留使用，不再作为死代码清理。

**验收**：同一背景/同一位置对比修改前后 ULTRA 透镜背景质感（折射/色散/亮度）无明显变化；ULTRA 深/浅按下、拖动、切页脉冲时透镜内图标/文字与 STANDARD 一致清晰；截图对比。

---

### M2（中等 / 第 2 批）ULTRA 底栏穿透与标签可读性

**用户意见**：穿透多一点就是 ULTRA，不想整体变实。

**建议方案（已按「不得削弱玻璃效果」修订：不改玻璃本体）**：
- **不动玻璃**：不加局部渐变遮罩，不修改 `backgroundColor`、`contentNormalBlend`、blur 半径、折射/色散等任何玻璃参数，保持 ULTRA 原有穿透与观感；
- **只增强文字层**：未选中标签由 `onSurfaceVariant` 改为 `onSurface`（深色更白、浅色更深），并加极轻文字投影（`TextStyle.shadow`：深色黑 alpha 0.45 / blur 3–4dp；浅色按对比选深色投影或白色微光，以实机截图定），必要时对标签字重做微调；图标可同样加轻投影；
- 文字投影/字色属于文字绘制层，不改变胶囊透明度与背景采样；
- 改完在 `shots/159_final_state.jpg` 同款亮字封面位置与浅色 `shots/crop_dock_light_ultra.png` 场景复测；若仍觉得不够，再提供 A/B 对比由用户决定是否接受更进一步的方案（不默认加不透明度）。

---

### M3 / M4 / L2（不改）

- M3：收藏选择弹层键盘遮挡底部「完成」——按用户意见接受现状（行内 ✓ 先提交，键盘收起后按钮可见）。
- M4：NONE 顶栏 6% 残影——用户要求保留该效果，不改。
- L2：FADE 中间帧叠加——crossfade 预期行为，不列为缺陷；仅保留 AGENTS 中「退场页 alpha=1、进场页 0→1 渐显，避免亮度凹陷」约束。

---

### M5（中等 / 第 2 批）筛选栏重排（身高/罩杯/年龄 + 排序）

**现状**：`VideoFilterBar`（`ChannelFilterComponents.kt`）左侧 `Row(weight(1f).horizontalScroll())` + 右侧固定排序 + 竖分隔线；361dp 屏宽下第二枚胶囊被硬裁切（`shots/121_actress_index_loaded.jpg` 只剩「罩」、`shots/128_channel_hot.jpg`「年份 :」被切）。

**方案（推荐 A，备选 B）**：
- **方案 A（一行四等分双行胶囊，推荐）**：去掉横滑与竖分隔线，`Row` 内 4 个 `weight(1f)` 等宽胶囊（间距 6dp，左右 16dp），每个胶囊两行：上行维度名（10–11sp，`onSurfaceVariant`），下行当前值（12sp，`onSurface`，单行省略，选中非默认时高亮 `primary` + `primaryContainer` 底）；顺序固定「身高 / 罩杯 / 年龄 / 排序」；`DropdownMenu` 仍从各自胶囊下方弹出。
  - 361dp 屏宽：可用 329dp，4 等分每枚约 78dp；「任意身高」「任意罩杯」「发布日期」均可在 12sp 下单行放下。
  - 高度由约 40dp 增至约 50–52dp，列表顶部多占约 10dp，可接受。
- **方案 B（两行）**：第一行 3 个等宽筛选胶囊，第二行通栏或右对齐排序胶囊；高度约 96dp，信息最舒展，但占屏更多。
- 无论 A/B：去掉横向滚动后不再有裁切与「横滑才能看到罩杯」的隐藏入口；保留 `enabled` 与重置逻辑。
- 说明：筛选胶囊本身是实色 `Surface`（非玻璃层），本次只改排列，不改下拉菜单玻璃与任何玻璃参数，不涉及削弱玻璃效果。

**验收**：女演员索引页、频道视频流页深/浅色下 4 个筛选完整可见、可点、下拉定位正确；长文本（发布日期/视频数量）不截断成半个字。

---

### M6（中等 / 第 2 批）SiteSwitcherPill 液态玻璃化 + 比例调整

**现状**：`SiteSwitcherPill.kt` 固定 34dp 高、`slotWidth≈48dp × 2 + 6dp`，视觉细长；容器是 `GlassStyle.regular` 低折射，选中态是实色 `primary` 胶囊，与底栏风格不统一；深色抬起时文字变浅粉对比不足（`shots/crop_71_pill.png`）。

**方案**：
1. **比例**：高度 34dp → **38–40dp**（接近顶栏 44dp 按钮组但更轻），单槽宽收窄到约 **42–44dp**，总宽约 90–96dp（+ 左右 4dp padding），整体更接近圆润小胶囊，不再细长；与左侧 `123.` Logo、右侧按钮组垂直居中。
2. **容器玻璃（只增强不减弱）**：改用与底栏同源的玻璃参数（复用/抽取 `GlassStyles` 的 pill/segment 样式工厂：高通透底 + 轻微折射 + 柔和 edgeShadow，去掉刺眼白边），保持 `hazeGlass(input = HazeInput.Sources(pageHazeState))`。**玻璃参数不得低于现有胶囊**（当前 ULTRA：背景 alpha 深 0.58 / 浅 0.74、折射 0.18、blur 12dp、色散 0.04），可向底栏 `pillStyle` 靠拢增强；不得为了小字清晰而降低透明度/折射/模糊。
3. **选中滑块**：静止态改为玻璃感半透明主题胶囊（primaryContainer + 轻 tint + 高光），或复用底栏静态指示器配色；抬起/拖动时过渡为透明液态透镜（外扩 3–4dp、柔和阴影），保留现有 `selectionFraction` 与 Pager 实时联动、果冻拉伸、两端橡皮筋、双层裁剪文字。
4. **可读性（不降玻璃参数）**：抬起透镜文字不要只 lerp 到 `primary` 浅粉；深色下用 `onSurface`/白色 + 轻投影（或 primary 提亮 + 轻投影），浅色用深色字/轻投影，避免 M6 旧对比问题；不要引入覆盖内容的上层玻璃（把玻璃采样层叠在文字之上），也不要用降低透镜透明度/折射来换清晰；选中态需保持清晰可辨。
5. **NONE 档**：保持实色兜底。

**验收**：深/浅 ULTRA 与 STANDARD 下首页、分栏页、搜索页三处胶囊比例协调；按压/拖拽/横滑联动正常；文字在亮色封面上可读；无白边。

---

### M7（中等 / 第 2 批）菜单/操作表对比度 + 菜单宽度

**对比度（已按「不得削弱玻璃效果」修订：不提高不透明度）**：
- 不提高 `menuStyle` / `alertStyle` 的背景 alpha（保持现有 0.78/0.84 与 0.80/0.86），不降低 blur 与折射，不改变任何玻璃光学参数；
- 改用文字层增强：深色浮层文字加轻投影（`Shadow(Color.Black alpha 0.5, blur 4dp)`）或 0.6dp 暗描边；浅色保持 `onSurface` 深色字（必要时极轻白晕）；选中项用 `primary` + SemiBold；
- 浮层可加 0.5dp `outlineVariant alpha 0.18` 细边强化边界（只加轮廓，不降低通透）；
- 改完在 `shots/122_filter_dropdown.jpg`、`shots/129_filter_year_multi.jpg`、`shots/106_favorites_menu.jpg` 同场景复测，另测浅色高对比封面；若文字增强后仍不满足，再提供 A/B 方案（含提高不透明度）由用户确认后才可实施，不默认实施。

**菜单右侧空白**（`ChannelFilterComponents.kt:180-190`）：
- 单列：`Modifier.widthIn(min = 168.dp)` → 改为按内容收缩（`wrapContentWidth()` + `widthIn(min = 128.dp, max = 240.dp)`），选项行 `padding(horizontal = 12.dp)`，勾选图标紧跟文本或保留 8dp 间距；
- 多列：固定 `Modifier.width(264.dp)` → 按内容计算列宽（如 `Modifier.width(IntrinsicSize.Max)` 或固定 2 列各 ~104dp、总宽 ~208–216dp），列内文本左对齐、勾选在列右；末行空位不额外撑宽；
- 目标：菜单宽度贴合最长选项 + 勾选图标 + 内边距，右侧不再出现大片空白。

**验收**：单列/多列菜单深/浅色下文字对比清晰，宽度贴合内容；下拉定位仍锚定触发胶囊下方。

---

### M8（中等 / 第 3 批）掉帧优化

**基线（同一脚本：弹窗开合 + 3 次长滑 + 切页；深色 SLIDE）**：

| 档位 | 总帧 | Janky | p50 | p90 | p95 | p99 | Missed Vsync | Slow draw |
|---|---|---|---|---|---|---|---|---|
| ULTRA | 502 | 47 (9.36%) | 17ms | 32ms | 42ms | 97ms | 17 | 47 |
| STANDARD | 502 | 41 (8.17%) | 16ms | 29ms | 38ms | 105ms | 16 | 41 |
| NONE | 539 | 29 (5.38%) | 11ms | 16ms | 24ms | 53ms | 2 | 21 |

**优化方向（已按「不得削弱玻璃效果」修订：取消滚动期降级，只做零视觉变化优化）**：
> 明确禁止默认实施：滚动时降低 blur 半径、关闭 noise/色散/细节折射、降低透明度、删减玻璃层等任何会改变观感的做法。

1. **先定位热点**：临时开关各玻璃层（仅用于测量，不作为交付形态：Header 渐进模糊 / GlassButtonGroup / SiteSwitcherPill / Dock）分别跑同一脚本 `gfxinfo`，同时用 Perfetto/系统 trace 或 `dumpsys gfxinfo` 细分，确认掉帧来自 Haze 采样、Compose 重组、列表项绘制还是帧率策略。
2. **零视觉变化优化（优先，必须逐项用截图/像素对比证明观感不变）**：
   - **减少无效重组/状态读取**：检查首页滚动期间是否触发 HomeScreen/Header/SiteSwitcherPill/Dock 整树重组（滚动进度、回顶按钮、站点 selectionFraction、Dock 动画状态等）；改用 `derivedStateOf`、lambda 状态读取、`remember` 稳定对象，避免每帧重组；检查 `LazyColumn` item key/稳定性与图片加载是否造成额外抖动。
   - **消除重复/重叠采样**：检查同一区域是否有多层玻璃对同一 `HazeState` 重复采样（如 `GlassButtonGroup` 的 `hazeGlassContainer` + `hazeGlass`、Header 与按钮组/胶囊重叠区）；若能在**保持融合轮廓与观感完全一致**的前提下合并为等效单层，则采用；若合并会削弱融合玻璃轮廓/高光则放弃。
   - **合成与绘制层优化**：减少 `graphicsLayer`/离屏合成、`clipPath` 每帧重建（已有 remember 的保持）、`drawWithContent` 全层裁剪开销（仅在不改变观感、像素对比通过时采用）；确认 `hazeSource` 仅包裹内容层而非整棵树、zIndex 最小化；不删除 noise/色散等 shader 效果本身。
   - **Haze API/渲染路径**：调研 Haze 2.3.0 是否提供不改变光学结果的缓存/采样优化（如 RenderEffect 复用、采样区域裁剪、blur 分辨率策略），实测验证后再用。
   - **帧率策略**：确认设备 120Hz 下应用实际刷新率与 SurfaceFlinger 调度（p50 16–17ms 可能未跑满 120Hz）；排查是否可请求 120Hz 而不改视觉。
3. **若零视觉优化后仍未达标**：整理每项视觉取舍的 A/B 截图与 `gfxinfo` 数据交用户确认；可考虑提供**默认关闭**的「滚动期性能优化」设置项（由用户主动开启），不得改变默认 ULTRA/STANDARD 观感。
4. **验收指标**：同一脚本下目标 ULTRA/STANDARD 的 p95 ≤ 30ms、Janky ≤ 6%，p50 尽量接近 11–12ms；且默认观感与优化前一致（同场景截图/像素对比无明显差异）；无白屏、无闪烁。若无法在不削弱观感下达标，如实报告并给出可选方案，不擅自降级。

---

### L1（轻微 / 第 2 批）浅色 ULTRA 抬起透镜边界不可辨

- **不提高** `lensStyle` 浅色 ULTRA 的 `backgroundColor` alpha（保持 0.18，不削弱通透/折射）；
- 只增强边缘定义：浅色 ULTRA 透镜加 0.5dp 细边（`outlineVariant`/`primary alpha 0.12`）或略提高 `specularIntensity`/`edgeShadow`，让抬起透镜在白胶囊上可辨；深色保持现状；改完截图确认透镜内部折射与透明度未变。

---

### L3（第 2 批）搜索顶栏玻璃适配 + 结果页补测

- 搜索功能实际可用（用户确认 123 搜索「abp 159」「abp」均可搜到），本轮无结果属环境/接口偶发；不再列为缺陷。
- **新问题**：`SearchScreen.kt:284-296` 搜索输入框仍是实色 `.background(MaterialTheme.colorScheme.surfaceVariant)`，与同页 `FloatingGlassHeader` + `GlassIconButton`/`GlassButtonGroup` 的玻璃风格不统一（`shots/90_search_open.jpg`）。
- **方案**：输入框改为玻璃胶囊（复用 `GlassStyles` 的 pill/button 样式 + `hazeGlass(HazeInput.Sources(pageHazeState))`，高度 42dp、圆角 50%，内部保持 `BasicTextField` 与清除按钮；确保输入文字/占位/光标对比度，浅色/深色均测）。
- **补测**：用「abp」「abp 159」搜索，验证结果页滚动穿过玻璃顶栏、长按预览弹窗、`GlassButtonGroup`、清空与返回。

---

### N1（第 2 批，用户新反馈）收藏/关注「编辑排序」面板行纯黑底色

**现状**：`GroupSortSheet.kt:272` 每行 `.background(appCardContainerColor())`，`appCardContainerColor()` = `surface` 混 5% primary，深色下接近纯黑，与玻璃面板不协调（用户反馈「每个排序选项卡是纯黑底色，不是很好看」）。
证据：`shots/162_group_sort_dark.jpg`（深色下每行近纯黑）；浅色下为浅粉白卡（正常，无需处理）。

**方案**：
- **只替换行容器底色，不改面板玻璃本体**：深色行底色 `surfaceContainerHigh.copy(alpha = 0.55f)`、浅色 `0.78f`，加 0.5dp `outlineVariant alpha 0.18` 细边（行变为半透明后能透出面板玻璃模糊层，观感更统一；面板本身 `AppModalBottomSheet` 玻璃不变）；
- 拖拽中行可叠 `primaryContainer` 轻 tint 或提高阴影；保持行高 58dp、圆角 `AppShapes.Medium` 与拖拽逻辑不变；
- 若行内文字在亮背景上对比不足，用文字投影/字重增强，**不通过提高面板不透明度解决**；
- 评估面板底部「完成」按钮是否使用主题 primary（当前默认 Button 即可），必要时统一圆角；
- 不引入逐行 `hazeGlass`（性能考虑）。

**验收**：收藏夹「编辑排序」与关注「编辑排序」深/浅色下不再出现纯黑块，与面板玻璃层次协调。

---

## 3. 分批与验证要求

- **第 1 批（S1）**：独立提交，`fix(build/player)` 中文提交信息；只改依赖对齐与必要的 Slider 签名适配；跑 `:app:compileDebugKotlin`、相关单测；重装 debug 包真机验证播放/PiP/旋转/全屏；完成后由独立测试子代理复核并写入 `VERIFY.md`。
- **第 2 批（视觉整改：M1/M2/M5/M6/M7/L1/L3/N1）**：按组件拆 commit（GlassStyles/底栏、SiteSwitcherPill、ChannelFilterComponents、GroupSortSheet、SearchScreen 可分别提交）；每步补对应单测/截图对比；跑 `:app:testDebugUnitTest`、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug`（涉及 UI 改动时）；完成后由独立测试子代理逐项复核（含玻璃观感未削弱对比）并写入 `VERIFY.md`。
- **第 3 批（M8 性能）**：独立提交，先记录优化前 `gfxinfo`，逐项优化后对比数据；只做零视觉变化优化，每项改后补截图/像素对比证明观感一致；完成后由独立测试子代理独立复跑 `gfxinfo` 与观感对比并写入 `VERIFY.md`；如触及 `FloatingGlassDock.kt` 等大文件按 AGENTS 判定是否顺带拆分（先判后问）。
- 全程遵守 `AGENTS.md`：中文提交信息、不 push、真机操作先备份/不卸载正式包、保留 `texture_view` 与单 Activity、弹窗统一走 `AppModalOverlays.kt`；发版前同步 `AppChangelog.kt` 与 `README.md`。

---

## 4. 对话与提示词建议（已确定执行模式）

- **已选定模式：多对话 + 对话内独立测试子代理**。理由：批次间上下文彻底隔离、token 最省、失败只影响单批；每批内再由全新上下文的测试子代理独立复核（避免“自己改自己说通过”），同时串行使用单台真机不抢 adb。
- **执行方式：每批一个新对话（共 3 个）**：
  1. 第 1 批 S1（最小且阻塞后续真机播放类验证，优先完成）；
  2. 第 2 批视觉整改（组件多、需逐项截图对比）；
  3. 第 3 批性能优化（依赖前两批最终样式，单独测 `gfxinfo`）。
- **每批内部流程**：主代理读 `AGENTS.md` → `PROGRESS.md` → `README.md` →（如存在）`VERIFY.md` → 实现/自测/提交 → 更新 `PROGRESS.md` → 按 `prompts.md` 文末模板派**独立测试子代理**（全新上下文、只写 `VERIFY.md`、不改业务代码）→ FAIL 修复重测 → PASS 后更新 `PROGRESS.md` 并向用户汇报，**停下等确认**再开下一批新对话（不自动跨批连跑）。
- **每批结束必须做工作交接**：更新 `PROGRESS.md` 的「总览」与对应批次交接小节（commit、改动文件、测试结果、截图/日志路径、独立验证 PASS/FAIL 与 `VERIFY.md` 路径、方案偏差、设备恢复状态）；验收截图建议复制到 `shots/batchN/` 或写入可访问路径。下一批新对话先读 `AGENTS.md` → `PROGRESS.md` → `README.md` → `VERIFY.md`，无需依赖上一段聊天记录。
- M2 已定为「不改玻璃本体、仅文字颜色/投影增强」，无需再选方案；若实现后仍不满足，再给 A/B 由用户决定。
- 提示词模板见 `docs/plans/v2.4.0-liquid-glass-explore/prompts.md`（含三批主提示词、文末「对话内独立测试子代理」模板与主代理速查）；验证记录模板见同目录 `VERIFY.md`。
