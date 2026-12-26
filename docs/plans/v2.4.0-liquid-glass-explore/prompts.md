# 分批整改提示词（多对话 + 对话内独立测试子代理）

> 公共前提：均基于仓库 `C:/code/123_android`、分支 `main`、真机 `b67bb66c`、调试包 `com.av123.video.debug`。
> 每个新对话请先读 `AGENTS.md` → `docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md`（进度/交接）→ `README.md`（问题与方案）→（如存在）`VERIFY.md`（上批独立验证记录）。
> **每批结束必须更新 `PROGRESS.md` 对应小节与总览状态**（commit、改动文件、测试结果、截图/日志路径、偏差、设备恢复状态），下一批直接读它接手。
>
> **本模式工作流（每批一个新对话）**：
> 1. 主代理（本对话）读文档 → 实现本批 → 自测/提交 → 更新 `PROGRESS.md`；
> 2. 主代理按文末「对话内独立测试子代理」段派**一个全新上下文子代理**做独立复核（测试子代理不改业务代码，只验证并写 `VERIFY.md`）；
> 3. 若有 FAIL：主代理修复后重新派测试子代理复核，直到 PASS；
> 4. PASS 后主代理把结论写入 `PROGRESS.md` 并向用户汇报，**停下等待用户确认**，再开下一批新对话（不要自动跨批连跑）。

---

## 第 1 批（S1 必修复，最高优先级）

```text
请先阅读 AGENTS.md、docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md、README.md（重点 S1 与第 3 节）与（如存在）VERIFY.md。

任务：修复 S1——详情页点击播放触发崩溃 java.lang.NoSuchMethodError: No static method Slider(...) in SliderKt（栈顶 PlayerControlComponents.kt:388 PlayerProgressSlider）。已确认根因：debugCompileClasspath 解析 material3 1.4.0，而 debugRuntimeClasspath 因 Haze 2.3.0 传递的 org.jetbrains.compose.material3 1.13.0 / material3-ripple 冲突裁决解析为 1.5.0，编译/运行版本不一致。

要求：
1. 在 gradle/libs.versions.toml 与 app/build.gradle.kts 显式对齐 material3 到 1.5.0（优先升级约束而非降级 Haze 依赖），确保 debugCompileClasspath / debugRuntimeClasspath（以及 androidTest 相关配置）解析一致；用 ./gradlew --offline :app:dependencyInsight 双端核对并贴出结果。
2. 若 1.5.0 下 PlayerProgressSlider 仍有 API 差异，只做最小签名适配，不改播放器交互与视觉。
3. 跑 :app:compileDebugKotlin、:app:testDebugUnitTest；编译安装 debug 包到真机 b67bb66c（保留数据，不卸载正式包，不 push）。
4. 真机复测：详情页点播放正常起播/暂停/拖动进度条；PiP、横竖屏、全屏进出；确认 logcat -b crash 无新 NoSuchMethodError，且不再因崩溃切回后台浏览器页面（若仍切回，按 crash 日志定位崩溃点，先不扩大改动）。
5. 测试结束把设备恢复到 深色 + ULTRA + SLIDE + LTX + 原有常用设置；临时状态清理干净。
6. 只提交与 S1 相关的改动，简体中文 commit 信息（如 fix(player): 对齐 material3 版本修复播放控制层崩溃）；不要混入其他改动、不要 push。
7. 结束前更新 docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md 的「总览」第 1 批状态与「第 1 批交接」小节（commit、改动文件、依赖解析、验证结论、截图/日志路径、设备状态）。
8. 按本文件文末「对话内独立测试子代理」段派一个全新上下文的测试子代理复核本批（重点：依赖解析双端一致、播放/PiP/旋转/全屏、crash 日志、是否仍因崩溃切回后台浏览器）；FAIL 项修复后重新复核；复核结果写入 `VERIFY.md` 并在 `PROGRESS.md` 第 1 批交接中记录 PASS/FAIL 与证据路径；PASS 后停下向用户汇报，等待确认再开第 2 批新对话。

输出：改动文件、依赖解析前后对比、编译/单测结果、真机验证结论、独立测试子代理复核结论与任何残留风险。
```

---

## 第 2 批（视觉与组件整改）

```text
请先阅读 AGENTS.md、docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md、README.md（§1 决策表、§2 的 M1/M2/M5/M6/M7/L1/L3/N1、§3 要求）与（如存在）VERIFY.md，并确认第 1 批已合入（若 PROGRESS.md 显示第 1 批未完成，先说明并按 S1 优先处理）。

本批只做视觉/交互组件整改，不改性能策略（M8 留到第 3 批）。
【全局硬约束】任何改动不得削弱液态玻璃观感：不得降低透明度/折射/模糊/色散、不得删除玻璃层、不得用背景遮罩/提高不透明度换可读性；可读性只用文字颜色/字重/文字投影或描边、细边/rim/specular 高光、绘制顺序调整；若某项取舍不可避免，先给 A/B 截图问用户，不默认实施。详见 README §1.1。
范围与既定决策：
- M1：不删除 ULTRA 的 lensContentGlassStyle 层；保持现有带 offset(lens bounds)/clip(lensShape)/graphicsLayer(alpha=lift×0.65) 的 Box 原样，只把它移到 FloatingGlassDock.kt 内层内容 Box 中 DockItemsRow 之前（仍在外层 ClipOp.Intersect 透镜裁剪内），保留全部光学参数（refraction 0.36/blur 1dp/detail 0.42/色散 0.10/whitePoint 0.08·0.02），确保文字在最上层；不要把 hazeGlass 改挂到整个胶囊容器上；对比修改前后 ULTRA 透镜背景质感无明显变化，且深/浅 ULTRA 按压/拖动/切页时文字与 STANDARD 一样清晰。
- M2：不改玻璃本体（不加局部遮罩、不改 alpha/blur/contentNormalBlend/折射）；仅未选中标签 onSurfaceVariant→onSurface + 极轻文字投影（深色黑 0.45/blur 3-4dp；浅色按实机定），必要时微调字重/图标投影；保留 ULTRA 穿透。
- M5：重排 VideoFilterBar（ChannelFilterComponents.kt）为一行 4 个等宽双行胶囊（身高/罩杯/年龄/排序，weight(1f)、间距 6dp、左右 16dp；上行维度名、下行当前值单行省略，非默认选中高亮），移除横向滚动与竖分隔线；下拉菜单仍锚定各自胶囊下方（筛选胶囊为实色 Surface，不改下拉菜单玻璃与任何玻璃参数）。女演员索引页与频道视频流页均验证。
- M6：SiteSwitcherPill 改为与底栏同源的液态玻璃风格（容器玻璃参数复用/抽取 GlassStyles 工厂；高度 34dp→38-40dp，单槽 42-44dp，总宽约 90-96dp，不再细长）；静止选中态用玻璃感主题胶囊，抬起/拖动过渡为透明液态透镜（外扩 3-4dp）；保留 selectionFraction 联动、果冻拉伸、两端橡皮筋、双层裁剪文字；容器玻璃参数不得低于现有胶囊（ULTRA：alpha 深 0.58/浅 0.74、折射 0.18、blur 12dp、色散 0.04），可向底栏 pillStyle 靠拢增强；深色抬起文字用高对比字色+轻投影，不要 lerp 成浅粉 primary，也不要靠降低玻璃参数换清晰；首页/分栏/搜索三处均验证。
- M7：不提高 menuStyle/alertStyle 的背景 alpha（保持现有 0.78/0.84 与 0.80/0.86），不降 blur/折射；改用深色文字轻投影（黑 0.5/blur 4dp）或 0.6dp 暗描边 + 选中项 primary/SemiBold + 浮层 0.5dp outlineVariant 细边提升可读性；FilterDropdown 菜单宽度收紧：单列按内容收缩（min 128dp、max 240dp，padding 12dp），多列按内容列宽（约 2×104dp，不再固定 264dp），消除右侧大片空白。
- L1：不提高 GlassStyles.lensStyle 浅色 ULTRA 的背景 alpha（保持 0.18）；仅加 0.5dp 细边或略提高 specular/edgeShadow 增强边界可辨；深色保持。
- L3：SearchScreen 顶栏搜索输入框从实色 surfaceVariant 改为玻璃胶囊（hazeGlass + pageHazeState，高度 42dp），保持输入/占位/清除按钮对比度；用「abp」「abp 159」在 123 站补测结果页滚动穿透、长按预览、GlassButtonGroup。
- N1：GroupSortSheet.kt:272 只替换行容器底色（不改面板 AppModalBottomSheet 玻璃本体）：深色 surfaceContainerHigh(alpha≈0.55)+0.5dp outlineVariant 细边、浅色 alpha≈0.78；若行内文字对比不足用文字投影/字重增强，不提高面板不透明度；不要逐行 hazeGlass；验证收藏夹与关注「编辑排序」深/浅色。
- 不修：M3（已接受）、M4（保留）、L2（预期行为）。

要求：
1. 按组件分笔提交（简体中文 commit），每笔只含对应改动；不要 push；不要做无关重构。
2. 跑 :app:testDebugUnitTest、:app:compileDebugAndroidTestKotlin、:app:compileReleaseKotlin、:app:lintDebug（涉及 UI 改动时）。
3. 真机 b67bb66c 编译安装 debug 包验证，逐项截图对比（深/浅色、NONE/STANDARD/ULTRA 按需）；覆盖：底栏按压/拖动/切页、站点胶囊拖拽与横滑、筛选栏 4 项与下拉、菜单宽度、排序面板、搜索输入与结果页。
4. 如触及大文件且符合 AGENTS 拆分判定，先说明再拆，拆分与行为改动分两笔提交；否则保持最小改动。
5. 测试结束恢复设备为 深色 + ULTRA + SLIDE + LTX + 原有设置。
6. 结束前更新 docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md 的「总览」第 2 批状态与「第 2 批交接」小节：完成清单打勾、每项对应 commit、验收截图路径（存 shots/batch2/ 或写仓库相对路径）、与方案的偏差及原因、遗留问题、设备状态。
7. 验收必须包含「玻璃观感未削弱」检查：每项改动前后同场景/同背景截图对比（M1 重点对比透镜背景折射/色散，M2/M7 对比胶囊/菜单通透度与模糊层次），如发现观感变实/变淡/折射减弱，立即回退该方案并改走不削弱效果的替代方案或先问用户。
8. 按本文件文末「对话内独立测试子代理」段派一个全新上下文的测试子代理复核本批（逐项验收 M1/M2/M5/M6/M7/L1/L3/N1 + 玻璃观感未削弱检查 + 回归项）；FAIL 项修复后重新复核；复核结果写入 `VERIFY.md` 并在 `PROGRESS.md` 第 2 批交接中记录 PASS/FAIL 与证据路径；PASS 后停下向用户汇报（附关键对比截图路径），等待确认再开第 3 批新对话。

输出：每项改动说明、提交列表、测试与截图路径、独立测试子代理复核结论、遗留问题。
```

---

## 第 3 批（M8 性能优化）

```text
请先阅读 AGENTS.md、docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md、README.md（重点 M8、§1.1、§3）与 VERIFY.md（前两批及批 2–3 间修改记录）。

前置确认：以 PROGRESS.md 与 git log 为准，确认第 2 批视觉整改及批 2–3 间追加修复（含 38802a2、4a919eb、6d4be87、eba1479）均已合入；若其中浅色或 STANDARD/NONE 档尚未经独立复核，请在本批验证/复核时一并补测，但不要擅自改动已定稿的视觉样式。

任务：优化液态玻璃档位长列表滑动掉帧。
历史参考基线（批 0，旧样式；同一脚本：弹窗开合 + 3 次长滑 + 切页；深色 SLIDE，原始数据：.workbuddy-ai/glass-audit/gfx_*.txt）：
ULTRA 502 帧 / Janky 47 (9.36%) / p50 17ms / p90 32ms / p95 42ms / p99 97ms / Missed Vsync 17；
STANDARD 502 / 41 (8.17%) / 16 / 29 / 38 / 105 / 16；
NONE 539 / 29 (5.38%) / 11 / 16 / 24 / 53 / 2。
因批 2 至今新增了顶栏 48.dp 羽化溢出、内容上穿状态栏、玻璃筛选胶囊、菜单/彩色横条 Fixed(1f) 深度、关注二级页嵌套 hazeSource 与浮动横条，必须先在当前 HEAD 上重测一轮「本批优化前新基线」再做对比。

【全局硬约束与不得回退红线】不得削弱液态玻璃观感：
- 禁止默认实施滚动期降级（降低 blur/透明度、关闭 noise/色散/细节折射）、删减玻璃层等改变观感的做法；只做零视觉变化的实现层优化；
- 不得移除或改回 menuStyle 与 tintedGlassStyle 的 depth = OpticalSizeValue.Fixed(1f)（否则 Haze 2.3.0 默认 Responsive(64dp→0.65) 会重新漏出清晰背景文字残影）；
- 不得缩回 FLOATING_HEADER_OVERFLOW_HEIGHT（48.dp）或回退内容上穿状态栏布局（WindowInsets.navigationBars + 状态栏渐进模糊）；
- 不得删减关注二级页右侧上穿顶栏及浮动玻璃横条/彩色选站胶囊；
- 若某优化必然改变观感，必须附 A/B 截图与 gfxinfo 数据交用户确认，不默认实施。

要求：
1. 先建立新基线并定位热点：
   - 在当前 HEAD 上按原首页脚本（弹窗开合 + 3 次长滑 + 切页，深色 SLIDE）采集 NONE/STANDARD/ULTRA 的「优化前新基线」，并补充两个高负载场景的 gfxinfo：关注二级页长滑（含「全部更新」与单创作者）与频道页带玻璃筛选行长滑；
   - 临时开关各玻璃层（仅用于测量，不作为交付形态）分别跑同一脚本，并用 trace/gfxinfo 细分，记录各层耗时占比，重点覆盖：
     * FloatingGlassHeader（延伸至状态栏 y=0 + 48.dp 溢出渐变 + 频道/创作者页第二行 bottomContent）；
     * GlassButtonGroup 与 SiteSwitcherPill；
     * FilterDropdown 玻璃筛选胶囊（多枚独立 hazeGlass 采样 pageHazeState）；
     * AppDropdownMenu 液滴展开与 menuStyle（depth=Fixed(1f)、MENU_BLUR_ULTRA=15.dp）；
     * FollowedSplitContent 的嵌套 hazeSource(rightPaneHazeState)（位于外层 pageHazeState 子树内）、AllUpdatesStickyHeader / ActressStickyHeader 及 FollowedSitePreferenceToggle 的 tintedGlassStyle；
     * FloatingGlassDock。
2. 实施零视觉变化优化（逐项用同场景截图/像素对比证明观感不变）：
   - 减少无效重组/状态读取：检查首页/频道/关注二级页滚动期间是否触发整树重组（Header、SiteSwitcherPill、Dock、筛选胶囊、浮动横条测高），改用 derivedStateOf、lambda 状态读取、remember 稳定对象；检查 Lazy 列表 item 稳定性与图片加载；
   - 消除重复/重叠采样：重点检查 GlassButtonGroup 的 hazeGlassContainer+hazeGlass、Header 与按钮组/胶囊重叠区、频道筛选行多枚胶囊重复采样、以及关注二级页 nested hazeSource(rightPaneHazeState) 与外层 pageHazeState 的双重采样开销；仅在观感与轮廓完全一致时合并/调整；
   - 合成与绘制优化：减少 graphicsLayer/离屏合成、clipPath 每帧重建、drawWithContent 全层裁剪（仅在像素对比通过时采用）；确认 hazeSource 仅包裹内容层、zIndex 最小化；不删除 shader 效果本身；
   - 调研 Haze 2.3.0 是否有不改变光学结果的缓存/采样优化并实测；确认 120Hz 下实际刷新率与帧率策略（p50 16-17ms 可能未跑满 120Hz），排查能否请求 120Hz 而不改视觉。
3. 同一脚本重新采集 NONE/STANDARD/ULTRA 的 gfxinfo（含首页原脚本 + 关注二级页 + 频道带筛选行两个补测场景），对比「本批优化前新基线」（并附批 0 历史基线作参考），目标首页脚本 ULTRA/STANDARD p95 ≤ 30ms、Janky ≤ 6%，p50 尽量接近 11-12ms；且默认观感与优化前一致（截图/像素对比无明显差异）。若零视觉优化后仍未达标：整理每项视觉取舍的 A/B 截图与数据交用户确认；可考虑提供默认关闭的「滚动期性能优化」开关，不得改变默认 ULTRA/STANDARD 观感，不擅自降级。
4. 跑 :app:testDebugUnitTest、:app:compileDebugAndroidTestKotlin、:app:compileReleaseKotlin、:app:lintDebug；真机验证无白屏/闪烁/玻璃质感回归（显式核对：菜单与关注二级页横条/选站胶囊仍无清晰残影、顶栏状态栏渐变无硬边、关注页右侧仍正常上穿顶栏；如前序未覆盖，补测浅色与 STANDARD/NONE）；测试结束恢复设备 深色 + ULTRA + SLIDE + LTX。
5. 独立提交，简体中文 commit（如 perf(ui): 优化液态玻璃渲染路径降低滑动掉帧）；不要 push；如涉及大文件拆分按 AGENTS 规则先问后拆。
6. 结束前更新 docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md 的「总览」第 3 批状态与「第 3 批交接」小节：热点结论、优化项/commit、新旧基线与优化后 gfxinfo 表、观感对比截图路径、残留瓶颈、设备状态。
7. 按本文件文末「对话内独立测试子代理」段派一个全新上下文的测试子代理复核本批（重点：独立复跑同一 gfxinfo 脚本对比新基线与目标、同场景截图/像素 diff 确认观感一致、未回退 depth=Fixed(1f)/48dp 溢出/上穿布局、无白屏闪烁）；FAIL 项修复后重新复核；复核结果写入 VERIFY.md 并在 PROGRESS.md 第 3 批交接中记录 PASS/FAIL 与证据路径；PASS 后停下向用户汇报并确认最终设备恢复状态。

输出：热点定位结论、优化项、优化前后 gfxinfo 对比表（含批 0 历史参考及关注二级页/频道页补测）、截图/日志路径、独立测试子代理复核结论、残留瓶颈；如未达标请明确说明并给出需用户决策的选项。
```

---

## 对话内独立测试子代理（每批实现完成后由主代理派发，全新上下文）

> 用法：主代理在本对话内用 Agent 工具派发一个 `general-purpose` 子代理（全新上下文，不继承本对话历史），把下面模板中的 `<...>` 替换为本批实际信息。**测试子代理不得修改业务代码**，只允许写 `VERIFY.md`、截图与测试日志；FAIL 项返回主代理修复后重新派发复核（建议重新派发全新上下文，避免沿用旧结论）。

```text
你是独立测试子代理，只做验证，不修改业务代码（只允许写入 docs/plans/v2.4.0-liquid-glass-explore/VERIFY.md、截图/日志与测试产物）。请保持怀疑、只以实测证据下结论。

先阅读：AGENTS.md、docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md、README.md（重点 §1.1 全局硬约束与本批相关条目）、docs/plans/v2.4.0-liquid-glass-explore/VERIFY.md（模板）。

本批：<第 1/2/3 批>；实现 commit：<hash 或范围>；改动文件：<列表或让子代理自行 git show --stat>；基线 commit：<hash>。
先执行 git log --oneline <基线>..HEAD 与 git diff --stat <基线>..HEAD，确认改动范围与主代理声称一致，再按以下清单独立验证：

【通用约束】
- 真机 b67bb66c、调试包 com.av123.video.debug；保留数据、不卸载正式包、不清数据、不运行 connectedAndroidTest、不 push、不改业务代码。
- debug 包默认关闭防截屏与应用锁；如截图全黑先检查是否被持久化的 secure_screen=true 或锁屏阻挡，不要擅自改用户设置（可记录为 BLOCKED）。
- 测试期间手机不要被其他应用占用；结束后恢复设备为 深色 + ULTRA + SLIDE + LTX + 原有常用设置；临时状态清理（应用锁保持关闭、动画倍率 1、竖屏、stayon 0）。
- 玻璃观感硬约束（README §1.1）：任何“更实/更模糊/更淡/折射减弱”都判 FAIL；每项改动必须有改前/改后同场景同背景对比证据（截图或像素 diff）。

【第 1 批（S1）验证清单】
1. ./gradlew --offline :app:dependencyInsight --configuration debugCompileClasspath|debugRuntimeClasspath --dependency androidx.compose.material3:material3 双端均为 1.5.0（或主代理声明的统一版本）；检查 androidTest 配置一致。
2. 重新编译/安装 debug 包（保留数据）；详情页点播放能起播/暂停/拖动进度条；PiP、横竖屏、全屏进出正常；logcat -b crash 无新 NoSuchMethodError；不再因崩溃切回后台浏览器页面（如仍切回，给出 crash 日志与复现步骤）。
3. 回归：首页/我的/搜索/收藏基础页面可用，无新增崩溃。
4. 输出每项 PASS/FAIL 与证据（命令、日志摘录、截图路径）。

【第 2 批（视觉整改）验证清单】
1. 逐项核对 README 方案与验收：M1（ULTRA 透镜文字清晰且透镜背景折射/色散改前改后一致）、M2（未加背景遮罩/玻璃参数未变，仅文字颜色/投影）、M5（女演员索引与频道页 4 个筛选完整可点无裁切）、M6（三处 SiteSwitcherPill 比例与玻璃风格，深/浅色按压拖拽横滑联动，文字可读，玻璃参数不低于原值）、M7（菜单不透明度未提高、文字可读、菜单宽度收紧无大片空白）、L1（浅色 ULTRA 透镜背景 alpha 未提高，仅边缘更可辨）、L3（搜索输入框为玻璃胶囊，用 abp / abp 159 验证结果页滚动穿透/长按预览/按钮组）、N1（收藏与关注编辑排序面板深/浅色行不再纯黑，面板玻璃未变，行内文字可读）。
2. 对照 README §1.1 逐项判定是否削弱玻璃观感；对 M1/M2/M6/M7/L1 必须有同场景改前/改后截图或像素对比，发现观感变弱直接 FAIL。
3. 回归：深/浅色 × 相关档位下底栏按压/拖动/切页、站点胶囊、筛选下拉、排序面板、搜索；检查 logcat -b crash 无新崩溃。
4. 输出逐项 PASS/FAIL、截图/日志路径、与主代理自测结论不一致之处。

【第 3 批（M8 性能）验证清单】
1. 核对实现是否违反全局硬约束与红线：默认观感/光学参数不得改变（不得滚动期降级/降 blur/关 noise·色散·折射/删层）；不得移除/改回 menuStyle 与 tintedGlassStyle 的 depth = OpticalSizeValue.Fixed(1f)；不得缩回 FLOATING_HEADER_OVERFLOW_HEIGHT（48.dp）或回退内容上穿状态栏与关注二级页右侧上穿布局；如有视觉取舍是否附 A/B 并经用户确认。
2. 独立复跑与基线相同的 gfxinfo 脚本（弹窗开合 + 3 次长滑 + 切页；深色 SLIDE；分别 NONE/STANDARD/ULTRA），并补跑关注二级页长滑（含「全部更新」与单创作者）及频道页带玻璃筛选行长滑；记录总帧/Janky/p50/p90/p95/p99/Missed Vsync，对比「本批优化前 HEAD 新基线」及批 0 历史参考（ULTRA 47/502 9.36% p95 42ms；STANDARD 41/502 8.17% p95 38ms；NONE 29/539 5.38% p95 24ms）与目标（首页脚本 ULTRA/STANDARD p95 ≤30ms、Janky ≤6%）。
3. 同场景改前/改后截图或像素 diff 证明观感一致，并显式核对：菜单与关注二级页横条/彩色选站胶囊仍无清晰背景文字残影、顶栏状态栏渐变无硬边、关注页右侧仍正常上穿顶栏（如前序未覆盖，一并补测浅色与 STANDARD/NONE）；检查白屏/闪烁；logcat -b crash 无新崩溃。
4. 输出指标表、观感一致性结论、是否达标（未达标必须 FAIL 并说明）。

【输出要求】
把完整记录写入 docs/plans/v2.4.0-liquid-glass-explore/VERIFY.md 的对应批次小节：环境、commit/diff 范围、逐项 PASS/FAIL 表、命令与关键输出、截图/日志路径、未覆盖/阻塞项、设备恢复状态。回复主代理时只给结论摘要 + FAIL 项证据 + 文件路径，不要贴大段日志。
```

---

## 给主代理的批内执行顺序（速查）

1. 读 `AGENTS.md` → `PROGRESS.md` → `README.md` →（如存在）`VERIFY.md`。
2. 实现本批 → 自测/提交 → 更新 `PROGRESS.md` 本批小节（先写主代理自测结果）。
3. 派独立测试子代理（上文模板）→ 读取 `VERIFY.md` 结论。
4. FAIL：修复 → 重新提交 → 重新派发全新测试子代理，直到 PASS。
5. PASS：更新 `PROGRESS.md`（记录独立验证 PASS + `VERIFY.md` 路径）→ 向用户汇报并停下，等待确认后再开下一批新对话。

