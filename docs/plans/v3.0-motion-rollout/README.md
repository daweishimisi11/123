# v3.0 动效优化分步实施计划

> 依据：[motion-libraries-analysis.md](../../designs/v3.0-motion-libraries/motion-libraries-analysis.md)、[independent-proposal.md](../../designs/v3.0-motion-libraries/independent-proposal.md) 与 [comparison-with-existing-analysis.md](../../designs/v3.0-motion-libraries/comparison-with-existing-analysis.md)（§7 独立复核补充）。
>
> 定位：将 8 个开源动效库的可借鉴特性，按「**先低风险高感知、再高频手感、最后低频点缀**」拆分为 **9 个适合单次对话独立完成与提交的步骤**。
>
> 提示词入口：见 [PROMPTS.md](PROMPTS.md)（每步均为 2~3 行简洁指令，复杂约束与视觉标准全部落在本目录文档中）。

---

## 1. 全局硬约束（每步必读）

1. **不引入新依赖**：不引入 Web/JS 动效库、不引入 `sh.calvin.reorderable`、不引入重型动画库，全部基于现有 Jetpack Compose BOM `2026.09.00` + Material3 `1.5.0` + Haze `2.3.0` 实现。
2. **不重写也不削弱液态玻璃**：保持 Haze `2.3.0` 渲染管线与 `GlassStyles.kt` 单一真源；未经明确要求，不削弱 `ULTRA` 档光学观感参数。深色 OLED 静止态玻璃保持 `edgeOutline` / `rimHighlight` / `specularIntensity` 清零与 `SurfaceProfile.Circle`。
3. **动画值不进组合期**：高频变化的浮点/位移值仅在 `graphicsLayer { }`、`offset { }` 或 `drawBehind` / `Canvas` 绘制阶段读取，禁止在组合体直读触发逐帧整树重组。
4. **守住热路径与非活跃即停**：
   - 参考基准：`docs/baselines/v3.0.0-glass/benchmark-gfxinfo-baseline.md`（OnePlus PKG110 / Android 15 / 120Hz，热路径 `chrome_interact` 与 `site_swipe`）。
   - 不把持续循环动画（如 shimmer / 流光）塞进新建 `hazeSource` 子树；非活跃 Tab（`!LocalTabActive.current`）必须暂停循环动画。
5. **系统减弱动态降级**：Compose 标准动画会自动响应 `MotionDurationScale`；任何手写循环/延迟逻辑须显式检查系统动画缩放，关闭动画时直接落终态。
6. **弹窗与安全边界**：新增或改动任何弹窗、抽屉、菜单、浮层，必须走 `AppModalOverlays.kt`（`AppDialog` / `AppAlertDialog` / `AppModalBottomSheet` / `AppDropdownMenu` / `AppPopup`）并确保 `AppLockGate` 与 `FLAG_SECURE` 覆盖；锁屏期不得延迟隐藏浮层。
7. **单一动效真源**：所有新增缓动曲线与弹簧预设统一收口在 `ui/theme/Motion.kt`，**不双轨接入 `MaterialTheme.motionScheme`**。
8. **触感克制一致**：统一复用 `rememberAppHaptics()`，尊重全局触感总开关；仅在状态切换/换位/复制成功/完成/错误节点触发一次。
9. **提交规范**：每完成一步按精确路径做独立本地 `git commit`（简体中文 Conventional Commits），**默认不自动推送、不打标签**；涉及弹窗/浮层改动后须自查无原生裸调用残留。

---

## 2. 9 步总表与执行顺序

| 阶段 | 步骤 | 主题 | 视觉/手感核心变化 | 主要落点 | 依赖 | 详细规格 |
| :---: | :---: | :--- | :--- | :--- | :---: | :--- |
| **P0** | 01 | 动效节奏与预览条弹簧化 | 全局滑动节奏统一；底栏 3↔4 格预览条从匀速变弹性收尾 | `Motion.kt`、`TopLevelTabHost.kt`、`SettingsGlassPicker.kt`、`SettingsBottomBarSheet.kt` | 无 | [01-motion-tokens.md](steps/01-motion-tokens.md) |
| **P0** | 02 | 遗漏开关触感收口 | 播放器/播放设置/存储页开关补齐轻震反馈并遵循总开关 | `PlayerSettingsSheet.kt`、`SettingsPlaybackSheets.kt`、`StorageScreen.kt` | 无 | [02-haptic-switch-unify.md](steps/02-haptic-switch-unify.md) |
| **P0** | 03 | 数字逐位滚动与进度平滑 | 统计页环扫弧+数字同步滚动（防抖）；下载进度条顺滑推进；清理容量滚数 | `RollingNumber.kt`（新增）、`StatsScreen.kt`、`DownloadsCards.kt`、`DetailOfflineComponents.kt`、`StorageScreen.kt` | 01 | [03-rolling-number-and-progress.md](steps/03-rolling-number-and-progress.md) |
| **P0** | 04 | 复制按钮微交互统一 | 6 处复制按钮改为图标居中变形 + 宽度锁定不晃 + 定时回落 | `CopyActionButton.kt`（新增）、`DiagnosticLogDialog.kt`、`StateViews.kt`、`StorageDetailScreen.kt`、`DetailScreen.kt`、`ChannelScreen.kt`、`FavoritesImportBanner.kt` | 01 | [04-copy-action-button.md](steps/04-copy-action-button.md) |
| **P0** | 05 | 拖拽排序让位与落位 | 拖起浮起缩放、底槽占位、邻项平滑让位、松手弹簧落位 | `GroupSortSheet.kt` | 01 | [05-group-sort-drag-motion.md](steps/05-group-sort-drag-motion.md) |
| **P1** | 06 | 列表增删补位与单双列切换 | 增删条目平滑淡出与补位；首页单双列切换告别硬切闪烁 | `HomeScreen.kt`、`SearchScreen.kt`、`FavoritesContent.kt`、`FollowedSplitContent.kt` | 01 | [06-list-animate-and-layout-switch.md](steps/06-list-animate-and-layout-switch.md) |
| **P1** | 07 | 浮层收起与异步按钮等待态 | 站内浮层关闭轻柔退场；检查更新等按钮居中转圈→完成对勾 | `InWindowOverlayHost.kt`、`AsyncActionButton.kt`（新增）、`AboutScreen.kt` | 01, 04 | [07-overlay-exit-and-async-button.md](steps/07-overlay-exit-and-async-button.md) |
| **P1** | 08 | 玻璃按压细节与透镜样式收口 | 玻璃按钮增加轻柔方向性弹性/微高光；选站透镜样式抽回统一样式工厂 | `ElasticPress.kt`、`GlassStyles.kt`、`SiteSwitcherPill.kt` | 01 | [08-glass-press-and-lens-style.md](steps/08-glass-press-and-lens-style.md) |
| **P2** | 09 | 低频点缀（按需单独立项） | 关于页/空态标题一次性轻入场；预览弹窗展开连续性；长标题跑马灯评估 | `AboutScreen.kt`、`StateViews.kt`、`VideoPreviewDialog.kt`（视范围） | 01~08 | [09-p2-optional-polish.md](steps/09-p2-optional-polish.md) |

---

## 3. 阶段闸门与验收

- **每步完成后**：
  - 跑该步指定的 Gradle 编译与单测（至少 `.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain` 中对应项；纯逻辑改动必补 JUnit）。
  - 检查无新增原生弹窗裸调用（见 `AGENTS.md`）。
  - 精确路径本地 `git commit`，不自动推送。
- **阶段 1（01~05）全部完成后**：
  - 在 `release` / `benchmark` 包上使用 `scripts/glass-gfx-bench.ps1` 复测三档，对比 `docs/baselines/v3.0.0-glass/benchmark-gfxinfo-baseline.md`，确认 `chrome_interact` 与 `site_swipe` 无明显回退；真机切换深浅色核验统计页、下载页、排序面板与复制弹窗。
- **阶段 2（06~08）每步独立验收**：
  - 重点关注 `home_scroll`（第 6 步）、`AppLockGate` 锁屏遮挡（第 7 步）与圆形小按钮深色 OLED 边缘无伪影（第 8 步）。

---

## 4. 明确不做清单

- 不重写 Haze `2.3.0` 液态玻璃引擎，不主线化自研 AGSL 位移/色散滤镜。
- 不加全屏动态渐变/粒子/网格背景，不给列表视频卡片加流光边框或常驻闪光。
- 不让个人页静态弥散光晕做持续漂移（避免逐帧重绘拖累毛玻璃采样）。
- 不给视频列表卡片和标题做逐字入场、跑马灯或重型视差。
- 不给播放器拖拽时间码加逐位滚动动画（保持即拖即变 + `tnum`）。
- 不重复造悬浮底栏 Dock 指针放大（现有 `FloatingGlassDock` 已覆盖）。
