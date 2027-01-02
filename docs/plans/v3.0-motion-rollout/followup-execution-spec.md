# v3.0 动效后续 10 项 · 多 Agent 并行/串行实施规格书

> 决策依据：[followup-decisions.md](followup-decisions.md)（全部 10 项已拍板定稿；`#3`、`#15`、`#16` 已迁至全项目待做清单 [docs/backlog/README.md](../../backlog/README.md)；`#5`、`#10`、`#11`、`#13`、`#18`、`#19` 已舍弃）。
>
> 简洁启动提示词见：[FOLLOWUP_PROMPTS.md](FOLLOWUP_PROMPTS.md)。

---

## 1. 全局硬约束（所有 Agent 必读）

1. **零新依赖**：全部基于现有 Jetpack Compose BOM `2026.09.00` + Material3 `1.5.0` + Haze `2.3.0`，禁止添加任何新依赖。
2. **禁止触碰已移出或舍弃项**：不要做 `#3` 下载流光/对勾、`#15` 跨页共享元素、`#16` ClickSpark、以及 `#5/#10/#11/#13/#18/#19`。
3. **动画性能红线**：
   - 高频动画值仅在 `graphicsLayer { }`、`offset { }` 或绘制阶段读取，禁止在组合体直读触发整树重组。
   - 任何循环动画（如 `#4` Border Beam）必须受**可见性 + `!LocalTabActive.current`（非活跃即停）+ 系统动画缩放**门控，禁止塞进 `hazeSource` 内部频繁重录。
   - 遵循 Haze `2.3.0` 与深色 OLED 规范（参考 `.agents/skills/haze-glass-guide/SKILL.md`），不得削弱 `ULTRA` 档光学参数。
4. **弹窗与安全边界**：新增或改动任何弹窗/抽屉/菜单/浮层必须走 `AppModalOverlays.kt`（`AppDialog` / `AppAlertDialog` / `AppModalBottomSheet` / `AppDropdownMenu` / `AppPopup`），锁屏期不得延迟隐藏浮层。
5. **单一动效真源**：统一收口在 `app/src/main/java/com/av123/video/ui/theme/Motion.kt`，**不双轨接入 `MaterialTheme.motionScheme`**。
6. **触感克制一致**：复用 `rememberAppHaptics()`，尊重全局触感总开关。
7. **禁止越权操作**：不 `git push`、不打标签、不卸载或 `pm clear` 真机 `com.av123.video.glass.debug` / `com.av123.video.glass.benchmark`。
8. **文件所有权铁律**：并行 Agent **只能编辑本任务显式分配的文件列表**；如发现需要额外修改他人归属文件或共享文件，立即停止该文件的编辑并回报主 Agent（由主 Agent 串行处理或合并所有权）。
9. **提交规范**：按独立目的拆分为原子本地 `git commit`（简体中文 Conventional Commits，精确暂存文件路径，禁止 `git add -A` / `git add .`），作者保持 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`。建议**由主 Agent 在集成阶段统一执行 `git commit` 与 Gradle 校验**，避免并行子代理争抢 `.git/index.lock` 与 Gradle Daemon。

---

## 2. 执行拓扑（串行屏障 + 并行分片）

```text
Stage 0 [严格串行 · 单 Agent]
  └─ #9 弹簧与 animateContentSize 纯等价收口（提交 commit #1）

Stage 1 [可并行 · 5 个文件零重叠子任务]
  ├─ Worker A：09C 播放器顶栏长标题跑马灯
  ├─ Worker B：#6  RollingNumber 扩面
  ├─ Worker C：#7  分段控件共享滑动胶囊指示块
  ├─ Worker D：#14 长按复制行内图标 morph
  └─ Worker E：#12 SwipeRevealRow 速度 fling 与删除行高折叠

Stage 2 [可并行 · 4 个子任务；主 Agent 派发前须复核无重叠文件]
  ├─ Worker F：#2  AsyncActionButton 扩面（紧凑空闲态 + 点击锁宽）
  ├─ Worker G：#8  多选栏 / 撤销条 / 搜索联想面板退场统一
  ├─ Worker H：#17 AppSnackbar 堆叠与横滑消除
  └─ Worker I：#4  关于页 / 「我的」页新版本徽章 Border Beam

Stage 3 [严格串行 · 主 Agent 集成收口]
  ├─ 合并检查（如使用分支/共享工作区）& 冲突核对
  ├─ 逐项原子本地 git commit（简体中文，不推送）
  ├─ 弹窗裸调用自查（git grep）
  └─ Gradle 统一校验（单测 + 编译 + lint）
```

> **重要**：Stage 1 的 `Worker B` 会改 `ProfileComponents.kt`，Stage 2 的 `Worker I` 也可能改 `ProfileComponents.kt`，因此两者**分置不同 Stage 严格串行**。同理，Stage 0 的 `#9` 会改 `Motion.kt`、`SwipeRevealRow.kt`、`StorageComponents.kt`、`DetailComponents.kt` 等基础文件，必须最先完成并提交后再进入 Stage 1。

---

## 3. 各任务精确规格与文件所有权

### Stage 0 · `#9` 弹簧与 `animateContentSize` 纯等价收口（串行）
- **允许编辑**：
  - `app/src/main/java/com/av123/video/ui/theme/Motion.kt`
  - `app/src/main/java/com/av123/video/ui/components/AppModalOverlays.kt`（L122-L137 4 处私有弹簧收口，数值严格等价不改行为）
  - `app/src/main/java/com/av123/video/ui/components/SwipeRevealRow.kt`（内联 `spring(` 收口）
  - `app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt`（L522 演员分组、L560 信息标签行、L856 可展开标题 `animateContentSize(Motion.layoutSpring())`）
  - `app/src/main/java/com/av123/video/ui/screens/detail/DetailContent.kt`（`RotationBoundsSpec` 收口）
  - `app/src/main/java/com/av123/video/ui/screens/channels/ActressCoverCropSheet.kt`（内联 `spring(` 收口）
  - `app/src/main/java/com/av123/video/ui/screens/storage/StorageComponents.kt`（内联 `spring(` 收口）
- **要求**：纯重构收口，不改业务逻辑与既有弹窗物理参数。
- **建议提交**：`refactor(motion): 收口私有弹簧与详情展开动画至 Motion 真源`

### Stage 1 · Worker A · `09C` 播放器顶栏长标题跑马灯
- **允许编辑**：`app/src/main/java/com/av123/video/ui/components/player/` 下播放器顶栏标题组件文件（定位后再改，不动其他模块）。
- **要求**：仅对真正会被截断且需完整阅读的单行播放器顶栏标题启用 Compose 原生 `Modifier.basicMarquee()`；遵循系统减弱动态；禁止改视频列表卡片。
- **建议提交**：`feat(player): 为播放器顶栏超长单行标题启用跑马灯`

### Stage 1 · Worker B · `#6` `RollingNumber` 扩面
- **允许编辑**：
  - `app/src/main/java/com/av123/video/ui/screens/profile/ProfileComponents.kt`
  - `app/src/main/java/com/av123/video/ui/screens/storage/StorageComponents.kt`
  - `app/src/main/java/com/av123/video/ui/components/VideoPagination.kt`
- **要求**：复用既有 `RollingNumberText`（不重复造组件），保留 `tnum` 等宽对齐；仅在变化时滚轮，切 Tab/重组不无故重播；播放器时间码不碰。
- **建议提交**：`feat(ui): 扩展逐位滚动数字至个人页计数、存储配额与分页页码`

### Stage 1 · Worker C · `#7` 分段控件共享滑动胶囊指示块
- **允许编辑**：
  - `app/src/main/java/com/av123/video/ui/screens/settings/SettingsGlassPicker.kt`
  - `app/src/main/java/com/av123/video/ui/screens/settings/SettingsBottomBarSheet.kt`
  - `app/src/main/java/com/av123/video/ui/screens/channels/ChannelFilterComponents.kt`
- **要求**：为「关闭 / 标准 / 极致」玻璃档位选择、底栏数量分段与频道筛选胶囊引入弹性滑动选中胶囊指示块（动画值仅在 `offset { }` / `graphicsLayer` / 绘制层读取）；**禁止碰 `ChannelScreen.kt`**（留给 Worker D）。
- **建议提交**：`feat(ui): 为分段控件与筛选胶囊补充共享滑动选中指示块`

### Stage 1 · Worker D · `#14` 长按复制行内图标 morph
- **允许编辑**：
  - `app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt`（L825-L907 标准编号复制触发处）
  - `app/src/main/java/com/av123/video/ui/screens/channels/ChannelScreen.kt`（L192-L197 创作者名复制触发处）
- **要求**：复用既有 `rememberCopyFeedbackState` / `CopyActionButton` 体系，行内图标原地居中变对勾、约 `1800ms` 自动回落、宽度不变、保留原有轻触感与提示逻辑。
- **建议提交**：`feat(ui): 为详情编号与创作者名复制补充行内对勾变形反馈`

### Stage 1 · Worker E · `#12` `SwipeRevealRow` 速度 fling 与删除行高折叠
- **允许编辑**：
  - `app/src/main/java/com/av123/video/ui/components/SwipeRevealRow.kt`
  - `app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesCards.kt`（L145）
  - `app/src/main/java/com/av123/video/ui/screens/history/HistoryScreen.kt`（L558）
- **要求**：
  - `SwipeRevealRow` 补充水平拖拽速度追踪（fling 甩手判定），避免快速短甩仍弹回；将判定逻辑抽为可单测纯函数并补 JUnit；
  - `FavoritesCards.kt`（单列）已具备 `animateItem` 补位，仅补 fling 衔接；
  - `HistoryScreen.kt` 补充删除时平滑折叠/补位过渡（无闪烁、无残留幽灵项）。
- **建议提交**：`feat(ui): 为左滑删除行补充速度 fling 判定与历史项折叠补位`

### Stage 2 · Worker F · `#2` `AsyncActionButton` 扩面（紧凑空闲态 + 点击锁宽）
- **允许编辑**：
  - `app/src/main/java/com/av123/video/ui/components/AsyncActionButton.kt`
  - 备份导出/导入、下载控制、站点探测、应用锁验证入口（**派发前由主 Agent 先 `git grep` 锁定具体文件，若与 Worker G 触及同文件如 `Downloads*` / `Favorites*`，则合并给同一 Agent 串行处理！**）
- **硬约束**：
  - **空闲态严禁把按钮初始设得过宽导致两侧大片空白**；
  - 空闲态保持自然紧凑宽度，点击进入 `Loading` / `Success` / `Error` 时按实测渲染宽度锁定（或紧凑居中叠层），结束后释放或保持无抖动，绝不挤动相邻按钮。
- **建议提交**：`feat(ui): 扩展异步操作按钮状态机并改为紧凑态触发锁宽`

### Stage 2 · Worker G · `#8` 多选栏 / 撤销条 / 搜索联想面板退场统一
- **允许编辑**：收藏/下载批量选择操作栏、撤销条、搜索联想面板对应文件（先核查归属不与 Worker F 重叠；如 `Favorites*` / `Downloads*` 有重叠则串行执行）。
- **要求**：统一走 `AnimatedVisibility`（入场约 `220ms` 轻抬淡入，退场约 `160ms` 下沉轻缩淡出），**退场期间禁用点击防误触**；锁屏期不得延迟隐藏。
- **建议提交**：`feat(ui): 统一多选操作栏、撤销条与搜索联想面板退场过渡`

### Stage 2 · Worker H · `#17` `AppSnackbar` 堆叠与横滑消除
- **允许编辑**：`app/src/main/java/com/av123/video/ui/components/AppSnackbar.kt`（及必要的单测文件）。
- **要求**：参考 Sonner 交互模型，保持现有液态玻璃外观与 `AppModalOverlays` 安全边界；连续触发提示时微缩堆叠露出，支持横向滑动快速消除；尊重系统动画缩放降级；可抽纯逻辑补单测。
- **建议提交**：`feat(ui): 为玻璃 Snackbar 补充微缩堆叠与横滑消除交互`

### Stage 2 · Worker I · `#4` 新版本徽章 Border Beam（仅关于页 / 「我的」页）
- **允许编辑**：
  - `app/src/main/java/com/av123/video/ui/screens/about/AboutScreen.kt`
  - `app/src/main/java/com/av123/video/ui/screens/profile/ProfileComponents.kt`（Stage 1 Worker B 已释放）
- **硬约束**：
  - **仅在存在可用新版本时渲染**，严格限定上述两处徽章/更新入口，不扩散至下载卡或其他列表卡；
  - 必须加**页面可见性 + 非活跃 Tab 即停（`!LocalTabActive.current`）+ 系统动画缩放**门控；禁止放进 `hazeSource` 内部频繁重录。
- **建议提交**：`feat(ui): 为关于页与我的页新版本徽章补充低频边框流光`

---

## 4. Stage 3 · 统一验证与收口清单（主 Agent 执行）

1. **弹窗裸调用自查**（除 `AppLockGate.kt` 与 `AppModalOverlays.kt` 外须无残留）：
   ```powershell
   git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java
   ```
2. **Gradle 校验**（按 `.agents/skills/android-ci-release/SKILL.md`，PowerShell 下运行；如遇 Daemon 退出码 5 加 `--no-daemon`）：
   ```powershell
   .\gradlew.bat :app:testDebugUnitTest :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug --console=plain
   ```
3. **文档与 Git 核查**：
   - 更新 [followup-decisions.md](followup-decisions.md)（标记已完成项与 commit hash）；
   - 核查 `git status` 干净、`git log` 每笔提交均使用简体中文且作者为 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，**未执行 `git push` 或打标签**。
