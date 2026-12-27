# 液态玻璃性能后续优化待办与来龙去脉（暂不指定版本）

> 本文沉淀液态玻璃档位长列表/切页掉帧优化的现状、已做项、未做项与决策点，供后续任意版本继续推进；**不绑定具体版本号**。
> 前置文档：`docs/plans/v2.4.0-liquid-glass-explore/README.md`（M8 与 §1.1 硬约束）、`PROGRESS.md`（第 3 批交接）、`VERIFY.md`（第 3 批验证记录）。
> 已完成提交：`7172292` `perf(ui): 优化液态玻璃切页与浮层渲染路径降低掉帧`（基线 `60e9a16`）。
> 状态（2026-12-27）：零视觉实现层优化已落地并通过独立复核的硬约束/观感/构建/回归/设备恢复检查；**性能目标未达标**，独立复核整体 FAIL（仅指标项），后续需要先确认取舍路线再继续。

---

## 1. 目标、口径与当前结论

- 目标（第 3 批原定）：同一首页脚本（弹窗开合 + 3 次长滑 + 首页↔我的切页，深色 SLIDE，123 站）下，ULTRA/STANDARD 的 **p95 ≤ 30ms、Janky ≤ 6%**，p50 尽量接近 11–12ms；默认观感与优化前一致。
- 当前结论：**未达标**。独立复核首页脚本 ULTRA Janky 11.76% / p95 44ms，STANDARD Janky 8.38% / p95 42ms；p50 16–17ms。相对新基线 p95/p90/Missed Vsync 有改善，但 Janky 仍高，且差于批 0 旧样式参考（ULTRA 9.36%/42ms、STANDARD 8.17%/38ms）。
- 所有数据均为 **debug 包**（`com.av123.video.debug`）真机 `b67bb66c`（Android 15，1264×2780，560dpi，120Hz）测量；debug 构建的 JIT（`Compiling baseline` 与 JIT code cache 锁竞争）在切页/长滑期间有可测成本，与 release/AOT 不可直接对比。
- 红线（仍有效，不得默认违反）：不削弱液态玻璃观感、不做默认滚动期降级、不删层/降 blur/透明度/折射/色散/关闭 noise；`GlassStyles.kt` 中 `menuStyle`/`tintedGlassStyle` 必须保留 `depth = OpticalSizeValue.Fixed(1f)`；不得回退 `FLOATING_HEADER_OVERFLOW_HEIGHT = 48.dp`、内容上穿状态栏（`WindowInsets.navigationBars` + 顶栏渐进模糊）、关注二级页右侧上穿顶栏及浮动玻璃横条/彩色选站胶囊；若优化必然改变观感，必须附 A/B 截图与 gfxinfo 交用户确认后再实施。

---

## 2. 数据快照（深色 SLIDE，123 站，中位数）

格式：总帧 / Janky / p50 / p90 / p95 / p99 / Missed Vsync。

### 2.1 首页脚本（弹窗开合 + 3 次长滑 + 切页）

| 档位 | 批 0 参考（旧样式） | 本批新基线 `60e9a16` | 优化后自测 `7172292` | 独立复核 |
|---|---|---|---|---|
| ULTRA | 502 / 47(9.36%) / 17 / 32 / 42 / 97 / 17 | 462 / 53(12.55%) / 15 / 40 / 53 / 150 / 24 | 488 / 52(10.66%) / 16 / 34 / 44 / 150 / 15 | 493 / 58(11.76%) / 16 / 36 / 44 / 150 / 16 |
| STANDARD | 502 / 41(8.17%) / 16 / 29 / 38 / 105 / 16 | 476 / 49(10.29%) / 16 / 38 / 48 / 150 / 22 | 507 / 40(8.64%) / 17 / 32 / 48 / 150 / 9 | 501 / 42(8.38%) / 17 / 31 / 42 / 150 / 7 |
| NONE | 539 / 29(5.38%) / 11 / 16 / 24 / 53 / 2 | 540 / 32(6.39%) / 11 / 16 / 36 / 150 / 14 | 535 / 33(6.17%) / 11 / 18 / 30 / 129 / 4 | 541 / 33(6.1%) / p95 27 |

### 2.2 补充场景（优化前新基线 → 优化后自测；独立复核记录见 `VERIFY.md`）

| 场景 | 档位 | 新基线 | 优化后 |
|---|---|---|---|
| 关注二级页-全部更新 | ULTRA | 382 / 18(4.71%) / 15 / 23.5 / 28.5 / 44 / 2.5 | 362.5 / 24(6.62%) / 14.5 / 26.5 / 36 / 55 / 4（复核轮复测 18/364 4.95%、17/367 4.63%） |
| 关注二级页-全部更新 | STANDARD | 380 / 15(3.95%) / 16 / 22 / 28 / 48 / 0 | 371.5 / 17(4.58%) / 15.5 / 23.5 / 34 / 57 / 1 |
| 关注二级页-全部更新 | NONE | 390 / 16(4.21%) / 9 / 12 / 18 / 29 / 2 | 366.5 / 23.5(6.41%) / 10.5 / 16.5 / 27.5 / 45 / 1.5 |
| 关注二级页-单创作者 | ULTRA | 391 / 15(3.84%) / 15 / 23 / 29 / 40 / 1 | 370 / 20(5.41%) / 15 / 25.5 / 34.5 / 52.5 / 5.5（复核轮 3.6–6.4%） |
| 关注二级页-单创作者 | STANDARD | 388 / 13(3.35%) / 16 / 22 / 27 / 40 / 1 | 381.5 / 19(4.99%) / 16 / 22 / 30 / 48 / 5.5 |
| 关注二级页-单创作者 | NONE | 391 / 11.5(2.94%) / 10 / 12.5 / 17 / 24.5 / 1.5 | 376 / 18(4.79%) / 12 / 15 / 23 / 35 / 2.5 |
| 频道页-带玻璃筛选行 | ULTRA | 228 / 7(3.07%) / 14 / 21 / 25 / 65 / 0 | 226.5 / 6.5(2.87%) / 14 / 22 / 29 / 63 / 0 |
| 频道页-带玻璃筛选行 | STANDARD | 234 / 7(3.07%) / 16 / 21 / 27 / 69 / 1 | 229 / 6(2.62%) / 16 / 20 / 27 / 61 / 1 |
| 频道页-带玻璃筛选行 | NONE | 230 / 7(3.04%) / 12 / 16 / 17 / 53 / 0 | 233.5 / 6.5(2.79%) / 12.5 / 15 / 19 / 48.5 / 0.5 |

> 说明：真机存在明显热/负载/后台波动，关注二级页尤其明显（同脚本多次运行 Janky 可在 3.6%–6.6% 间摆动）；后续做 A/B 时应尽量同条件交替测量并记录多次运行。

---

## 3. 已完成的零视觉优化（`7172292`）

1. **`TopLevelTabHost` 切页重组与过渡**
   - 根因：组合期读取 `progress.value`，300ms 过渡期每帧重组 Tab 宿主并连带整页重组；返回首页时旧页被销毁后整页重建；页面 `graphicsLayer.translationX` 位移使两页共约 26 个 `HazeEffectNode` 每帧重算几何/重配（layout 阶段约 18–20ms/帧）。
   - 已改：`transitionRunning` 仅在开始/结束翻转；访问过的 Tab 常驻（隐藏页用 0 尺寸 `layout` 不放置，保留组合/列表状态，不绘制/不命中/不参与无障碍）；SLIDE 位移改为 `drawWithContent` 绘制期平移画布（页面布局坐标不变，Haze 几何稳定）；按 `visibleRoutes` 设 zIndex 保持原绘制顺序；FADE 分支保持原逻辑。
2. **`VideoHubNavGraph`**：一级页回调 `remember(navController)` 稳定化，避免 Tab 宿主重组触发整页重组。
3. **`ProfileScreen`**：缓存体积/离线数量统计磁盘 IO 移到 `Dispatchers.IO`，避免首次进入「我的」阻塞主线程。
4. **`AppModalOverlays` / `InWindowOverlayHost` / `VideoPreviewDialog`**：遮罩颜色改绘制阶段 `drawBehind` 读取 provider（`OverlayEntry.scrimColor: () -> Color` + 固定 `hasScrim`），不再每帧写状态导致宿主/弹窗重组；弹窗 `contentAlpha/contentScale` 延迟到图层阶段读取。
5. **`FloatingGlassDock`**：透镜几何/路径/阴影/底色/裁剪/内容缩放改为在布局·绘制·图层阶段读取 Animatable；透镜玻璃层存在性改 `produceState + snapshotFlow` 仅在阈值翻转时重组；阴影改 `graphicsLayer.shadowElevation`；目的地列表 `@Immutable DockDestinations` 包装使图标文字行可跳过重组。
6. **`SiteSwitcherPill`**：`@Immutable SwitcherSites` 包装稳定文字层参数。
7. **`HomeScreen` / `ChannelScreen` / `FollowedScreen` / `FollowedSplitContent`**：刷新压暗整页 alpha 图层改为仅刷新动画期间挂载（静止时移除常驻全屏图层）；关注右侧 `contentAlpha` 改 lambda 图层阶段读取。

**独立复核确认**：`GlassStyles.kt`/`FloatingGlassHeader.kt`/`VideoHubNavigation.kt` 未改动；`depth=Fixed(1f)`、`48.dp`/`0.08f`、上穿布局、关注右侧上穿与彩色横条/选站胶囊均保留；pre/post 静态顶栏/底栏/关注横条区像素级一致（mad 0.000–0.012）；浅色 ULTRA、深色 STANDARD/NONE 补测无残影/无硬边/无白屏闪烁；`logcat -b crash` 0 行；单测 132 类/831 用例、lint 98 条既有 0 新增。

---

## 4. 热点定位与未解决根因（供后续直接接手）

### 4.1 切页 SLIDE（当前最大瓶颈，约占首页脚本一半掉帧）
- 即使消除组合期重组、常驻保活、布局期 Haze 几何更新，SLIDE 期间两页仍需同时绘制各自 Haze 玻璃（顶栏渐进模糊 + 按钮组/站点胶囊/底栏等），每帧约 30ms；p50 仍 16–17ms。
- 已做过的诊断：
  - 临时关闭底栏切页脉冲：切页掉帧比例无改善（仍约 44%），主因不是底栏脉冲。
  - 退场页/双页 GraphicsLayer 快照试验：退场页快照 p95 300→150ms；双页快照 p50 仍约 29ms（玻璃输出纹理绘制 + 首帧录制/进入页组合成本仍在），且冻结进入页会冻结其加载状态，存在动画期观感差异，未保留。
  - 玻璃层开关（优化前测量版，首页 ULTRA 单次，mask0=342 帧/60 Janky 17.54%/p95 77）：关底栏玻璃 44(12.36%)、关弹窗浮层玻璃 43(12.08%)、关顶栏羽化 50(14.37%)、关按钮组玻璃 50(14.62%)、关全部首页玻璃 32(7.31%)/p95 48/gpu50 4。
- 未解决：Haze 玻璃在过渡期逐帧渲染成本属于观感本体；零视觉优化已基本到头。可选方案见 §5.1/§5.2。

### 4.2 长滑卡片组合尖峰
- 3 次长滑单独测量：优化后约 5.2% Janky、p95 40ms（NONE 也有约 6% Janky）。
- 根因：新卡片进入视口触发 LazyGrid 子组合/排版尖峰（优化前 trace 单帧 `AndroidOwner:measureAndLayout` 达 49ms），叠加 debug JIT（trace 中 564 次 `Compiling baseline` 共约 500ms、`Lock contention on Jit code cache`）、Coil `rememberAsyncImagePainter`/ImageRequest 构建、文本测量。
- 已排除：关闭 shimmer 动画（mask128）与移除 PressableCard 缩放图层（mask256）均无显著收益。
- 未做：卡片节点结构精简、ImageRequest LruCache、共享 shimmer 时钟（相位变化）、弹窗预捕获等（见 §5.3）。

### 4.3 弹窗开合
- 优化后单独测量：约 147 帧 / 10 Janky（6.8%）/ p95 36ms。
- 已改：消除 scrim 逐帧重组与宿主重组。
- 残留：首次弹出需根 `hazeSource` 捕获 + 弹窗玻璃首次准备，开/关各约 1–2 个尖峰帧。

### 4.4 关注二级页与频道页
- 频道页带玻璃筛选行长滑表现已较好（Janky ~2.6–2.9%、p95 27–29ms），筛选胶囊玻璃开关实测影响很小（6 vs 6 Janky）。
- 关注二级页横条/选站胶囊玻璃开关实测影响也很小（23 vs 19 Janky、p95 32 vs 32）；但页面存在外层 `pageHazeState` 与右侧 `rightPaneHazeState` 嵌套 `hazeSource`（右侧内容被内外两层源重复录制/采样），尚未做精确耗时拆分与合并尝试。

### 4.5 其他实测结论
- 设备已处于 120Hz 模式（`peak_refresh_rate=120`，SurfaceFlinger 120Hz）；p50 16–17ms 是因为单帧超过 8.3ms 后落到 2 个 vsync，不是刷新率策略未开启；要接近 11–12ms 必须把单帧 UI+GPU 总耗时压到 8.3ms 以内，零视觉优化下较难。
- `HazePerformanceMode` 会改变 `glassQualityFraction`/采样分辨率（Balanced=0.5、Performance=0、Quality=1、Default=Balanced），属于观感变化，当前未启用；Haze 2.3.0 内部的 RenderEffect/PreparedRender 缓存已在其内部实现，未发现可无副作用再调的公开开关。
- `hazeGlassContainer` 目前只用于首页顶栏 `GlassButtonGroup`（内部只有一个 `hazeGlass` 节点）；单成员时容器合并可能带来额外聚类开销，但移除是否像素一致尚未验证（见 §5.3）。

---

## 5. 未做项与需确认的决策点

### 5.1 切页 300ms 过渡期玻璃降载（收益最大，需确认动画期观感取舍）
- 来龙去脉：切页 SLIDE 是剩余最大瓶颈；两页同时显示各自 Haze 玻璃，零视觉实现层已无法再压。
- 可选实现：
  - A1：过渡 300ms 内对 Haze 使用 `HazePerformanceMode.Balanced`（或 `Performance`），动画结束恢复原模式；
  - A2：过渡期冻结退场页玻璃（或双页快照，注意进入页加载状态被冻结的观感差异）；
  - A3：过渡期仅对进场页/退场页临时关闭部分玻璃，动画结束恢复（观感变化最明显，风险最高）。
- 影响：仅 300ms 动画期间模糊/折射细节变化，静止界面不变；需先做 A/B 截图 + gfxinfo 交用户确认，不得默认实施。
- 预期：若过渡帧降到 < 20ms，首页脚本 Janky/p95 可显著下降；具体数值需实测。

### 5.2 默认关闭的「滚动/切页期性能优化」开关
- 默认关闭，保持默认 ULTRA/STANDARD 观感完全不变；用户在设置中主动开启后，滚动/切页期启用 Haze Balanced 采样或过渡降载。
- 需要新增设置项（DataStore 偏好 + 设置 UI + 默认值测试 + 单测）；开启后的观感变化需 A/B 说明。适合作为“既不改默认观感、又给用户选择”的方案。

### 5.3 进一步零视觉优化（不改观感，收益有限/需逐项验证）
- 卡片组合：
  - `CoverCacheManager.buildCardImageRequest` 增加小容量 LruCache（同视频回滚/重复进入可复用请求，减少 URL 解析与 ImageRequest 构建）；需验证缓存命中不改变加载/占位首帧表现。
  - `VideoGridCard` / `VideoMetaLine` / `VideoCover` 节点精简（例如合并 meta 文本/减少 Spacer 节点/评估替换 `ElevatedCard` 为等价 Box）；每项必须像素对比，注意阴影/圆角/水波纹差异。
  - `shimmerPlaceholder` 共享时钟/改为无 Recomposer 帧回调实现：共享会改变多卡片闪烁相位（细微观感变化），需确认；当前实测关闭 shimmer 无显著收益，优先级低。
- 弹窗：首次弹出根 `hazeSource` 捕获/弹窗玻璃准备优化（预捕获或减少宿主重排），需验证不改变弹窗首帧观感。
- 关注二级页：评估合并/裁剪嵌套 `hazeSource`（外层 `pageHazeState` 是否必须包含右侧内容）；合并可能改变顶栏/横条采样范围与玻璃观感，需 A/B 截图与像素 diff 后才可实施。
- 频道筛选行多枚胶囊：各自独立 `hazeGlass` 采样；合并会改变圆角轮廓/折射融合，且实测收益很小，不建议。
- `GlassButtonGroup` 单成员 `hazeGlassContainer`：可做移除实验并做像素对比；若像素一致可省去聚类/合并开销。
- 底栏：若完全去掉布局期读取需固定最大尺寸 + `graphicsLayer` 缩放，会改变 Haze 节点边界/折射，不建议；当前布局期读取已做到像素级一致。
- 一级 Tab 保活副作用：隐藏页仍参与测量、后台动画/数据流可能继续运行（语义已验证无泄漏）；SLIDE 300ms 内触摸命中仍按布局坐标（绘制平移不改变触摸坐标）。若介意可改为“仅保留最近一个已访问页/延迟卸载”，但会牺牲部分返回速度。

### 5.4 验证口径：补测 release 包
- 当前所有数据来自 debug 包，JIT 在切页/长滑期间有可测成本；建议后续另测 release/AOT 包作为参考或验收口径（需先与用户确认是否以 release 作为验收标准，不能与 debug 基线混比）。

---

## 6. 后续开工前检查清单

1. 先确认路线：§5.1（过渡期降载）/ §5.2（默认关闭开关）/ §5.3（零视觉细项）/ §5.4（release 验证）。
2. 任何涉及观感变化的方案：先出同场景同背景 A/B 截图 + 同脚本 gfxinfo，交用户确认后再合入；不得默认实施。
3. 严格遵守红线（见 §1）；改完跑 `:app:testDebugUnitTest`、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug`。
4. 真机验证：无白屏/闪烁/玻璃质感回归；显式核对菜单/关注横条/彩色选站胶囊无残影、顶栏状态栏渐变无硬边、关注右侧上穿正常、浅色与 STANDARD/NONE 补测；结束后恢复设备 深色 + ULTRA + SLIDE + LTX。
5. 性能对比必须同条件（同脚本、同包、同站点/档位/动画模式），并注意设备热/负载波动；建议多次运行取中位数并保留原始 gfxinfo 与 trace。
6. 测量脚本与设备注意事项：
   - 基准脚本：`.workbuddy-ai/glass-audit/batch3/bench.py`（`--scenarios home,followed_all,followed_actress,channel --modes NONE,STANDARD,ULTRA --runs N --tag <tag>`），汇总 `summarize.py`，截图 `shots.py`，玻璃层开关测量模板 `mask_bench.py`/`apply_mask.py`（仅测量用，不得带入交付）。
   - 设备 USB 偶发断连（`adb reconnect offline` / 等待 30–90 秒恢复）；测试期间保持屏幕解锁亮屏（`stay_on_while_plugged_in=7`），结束后恢复 0。
   - 偏好写入注意：`batch3/prefs.py` 的 `adb shell cat >` 二进制写入偶发被截断为 1 字节，且**不能**用字符串值覆盖布尔键（会令 DataStore 重置）。可靠恢复方式：`adb push` 到 `/data/local/tmp` 后 `run-as <pkg> sh -c 'cp /data/local/tmp/x /data/user/0/<pkg>/files/datastore/app_settings.preferences_pb'`，并优先从已验证备份（如 `.workbuddy-ai/glass-audit/batch2/verify3/recheck/pb_final.bin`）恢复。
   - 慢放抓切页中间帧：临时 `settings put global animator_duration_scale 10`，测后恢复 1。
7. 证据目录建议：`.workbuddy-ai/glass-audit/batch3/`（基线/优化/复核原始数据与截图）及后续新建子目录；复核记录写入对应 `VERIFY.md` 小节，交接写入 `PROGRESS.md`。

---

## 7. 相关文件与证据索引

- 方案与交接：`docs/plans/v2.4.0-liquid-glass-explore/README.md`、`PROGRESS.md`、`VERIFY.md`（第 3 批小节）、`prompts.md`。
- 代码提交：`7172292`（改动 12 文件：`AppModalOverlays.kt`、`InWindowOverlayHost.kt`、`SiteSwitcherPill.kt`、`VideoPreviewDialog.kt`、`FloatingGlassDock.kt`、`TopLevelTabHost.kt`、`VideoHubNavGraph.kt`、`ChannelScreen.kt`、`FollowedScreen.kt`、`FollowedSplitContent.kt`、`HomeScreen.kt`、`ProfileScreen.kt`）。
- 原始数据：`.workbuddy-ai/glass-audit/batch3/raw/{baseline,opt_final,recheck,mask}*`、`atrace_*.txt`；脚本 `batch3/{bench.py,prefs.py,summarize.py,shots.py,mask_bench.py,apply_mask.py}`。
- 观感截图：`.workbuddy-ai/glass-audit/batch3/shots_pre/`、`shots_post/`、`verify/shots/`（含慢放中间帧、浅色/STANDARD/NONE 补测）。
- 独立复核证据：`.workbuddy-ai/glass-audit/batch3/verify/logs/{bench_home.log,bench_other.log,verify_summary.txt,psnr_pre_post.txt,crash_final2.txt,prefs_restore_check.txt,final_device_check.txt}`。
