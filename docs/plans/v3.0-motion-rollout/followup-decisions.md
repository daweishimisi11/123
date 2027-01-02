# v3.0 动效评审结论与后续待实施汇总

> 来源：基于 `docs/designs/v3.0-motion-libraries/` 与 `docs/plans/v3.0-motion-rollout/` 的代码核查与可视化指南评审（2027-01-02 ~ 01-03）。
>
> 当前状态：**全部 10 项已按 [followup-execution-spec.md](followup-execution-spec.md) Stage 0→1→2→3 实施完成并本地提交（未推送）**；Gradle 校验与弹窗裸调用自查均通过，待真机视觉与手感复核。
>
> 全项目待做清单：[docs/backlog/README.md](../../backlog/README.md)
>
> 多 Agent 执行规格书与一键提示词：[followup-execution-spec.md](followup-execution-spec.md) · [FOLLOWUP_PROMPTS.md](FOLLOWUP_PROMPTS.md)

---

## 1. 总览：是否引入新依赖与计算负担

- **新依赖**：以下**全部**已拍板与待做项目均**不引入任何新依赖**，100% 基于现有 Jetpack Compose BOM `2026.09.00` + Material3 `1.5.0` + Haze `2.3.0` 实现。
- **计算负担**：绝大多数只在点击/切换/提示出现瞬间运行，且仅改绘制层或 `graphicsLayer`，**日常滚动与静止态几乎零开销**。仅 2 处需特别注意：
  - **#4 Border Beam（边框流光）**：属于循环动画，严格限定关于页 /「我的」页**单个新版本徽章**、仅在**页面可见且非非活跃 Tab 且系统动画开启**时运行，禁止放进 `hazeSource` 内部频繁重录或铺满列表。
  - **#9 `animateContentSize`**：仅在用户点击展开标题/标签行时触发局部测量，无常驻开销。

---

## 2. 已拍板待实施（共 10 项）

| 演示编号 | 项目 | 结论与设计约束 | 精确作用位置 | 计算负担 / 新库 |
| :---: | :--- | :--- | :--- | :--- |
| **09C** | 播放器顶栏长标题跑马灯 | ✅ **已完成**（`00089b4`）。仅在全屏顶栏单行标题启用原生 `Modifier.basicMarquee()`，受 `rememberSystemMotionEnabled()` 与控件可见性（`AnimatedVisibility` 卸载即停）门控；列表卡片保持省略号。 | `PlayerControls.kt` | 极低（原生修饰符）/ 无新库 |
| **#2** | `AsyncActionButton` 扩面 | ✅ **已完成**（`7722d82`）。移除不可见最大宽占位层与 `104.dp` 固定最小宽，改为自然紧凑空闲态 + 点击后按实测宽锁定居中过渡。备份确认对话框（可选 `confirmState`）、应用锁解锁按钮接入 `AsyncActionButton`；下载卡 `32.dp` 图标按钮与诊断页玻璃刷新按钮保留原密度/玻璃材质，补齐等宽图标/转圈切换与缩放淡入过渡。 | `AsyncActionButton.kt`、`BackupDialogs.kt`、`DownloadsCards.kt`、`DiagnosticsScreen.kt`、`AppLockGate.kt` | 极低（仅交互瞬态）/ 无新库 |
| **#4** | 强调边框（Border Beam） | ✅ **已完成**（`f0b95d9`）。严格限定新版本徽章（仅 `availableUpdateVersion` 非空且新于当前版本时渲染），并加 `Lifecycle.RESUMED` + `LocalTabActive` + `rememberSystemMotionEnabled()` 门控（仅在绘制阶段读角度，门控不满足时不启动无限动画协程）。注：当前不新增启动后台检查；后续若在 `ProfileScreen.kt` 透传 `availableUpdateVersion`，需留意其外层 `LazyColumn` 的 `pageHazeState` 采样源。 | `AboutScreen.kt`、`ProfileComponents.kt` | 低（单点循环，已加多重门控）/ 无新库 |
| **#6** | `RollingNumber` 扩面 | ✅ **已完成**（`a52ab29`）。复用 `RollingNumberText` / `RollingDurationText`（内置 `tnum` 等宽、首帧/切 Tab 不重播、遵循系统减弱动态），覆盖个人页统计计数/今日时长/收藏夹计数、存储环形图中心容量数值与分页页码。 | `ProfileComponents.kt`、`StorageComponents.kt`、`VideoPagination.kt` | 极低（绘制层）/ 无新库 |
| **#7** | 分段控件共享滑动胶囊指示块 | ✅ **已完成**（`e1023bb`）。抽取 `SegmentedCapsuleSelector`，以单个弹性滑动胶囊指示块（`Motion.MorphSpring` / 减弱动态 `snap()`，仅在 `layout { placeRelativeWithLayer }` 读位移）替换独立背景色切换，接入玻璃档位/转场模式、底栏预览条及底栏数量分段；`ChannelFilterComponents.kt` 为多维独立筛选下拉按钮（非单选互斥胶囊），按语义保持原状。 | `SettingsGlassPicker.kt`、`SettingsBottomBarSheet.kt` | 极低（仅切换时）/ 无新库 |
| **#8** | 多选栏 / 撤销条 / 联想面板退场统一 | ✅ **已完成**（`39f0395`）。统一走 `AnimatedVisibility`（入场 `220ms` 轻抬淡入，退场 `160ms` 下沉轻缩淡出），退场期间禁用点击与滚动并快照上次有效内容防闪烁；系统减弱动态及应用锁锁定/待重锁时跳过退场延迟立即隐藏。 | `FavoritesScreen.kt`、`DownloadsScreen.kt`、`SearchScreen.kt` | 极低（仅显隐切换）/ 无新库 |
| **#9** | `animateContentSize` 与私有弹簧收口 | ✅ **已完成**（`d7e5c69`、`efab890` 清理重复导入）。等价收口 `AppModalOverlays.kt` 4 处私有弹簧、`SwipeRevealRow.kt`、`ActressCoverCropSheet.kt`、`StorageComponents.kt` 环形图弹簧、`DetailContent.kt` 的 `RotationBoundsSpec`，并将详情页 3 处 `animateContentSize()` 统一为 `Motion.layoutSpring()`。 | `Motion.kt`、`AppModalOverlays.kt`、`SwipeRevealRow.kt`、`DetailComponents.kt`、`DetailContent.kt`、`ActressCoverCropSheet.kt`、`StorageComponents.kt` | 零常驻开销（纯等价收口 + 统一弹簧手感）/ 无新库 |
| **#12** | `SwipeRevealRow` 速度 fling 与删除行高折叠 | ✅ **已完成**（`a166c90`）。新增 `VelocityTracker`（按累计位移防 `.offset` 反馈抵消）与纯函数 `resolveSwipeRevealTarget` + `SwipeRevealLogicTest`；收藏页收口多选切换时的展开态清理，观看历史页补充 `Modifier.animateItem` 平滑补位与无效 `openRowId` 自动清理。 | `SwipeRevealRow.kt`、`FavoritesCards.kt`、`HistoryScreen.kt`、`SwipeRevealLogicTest.kt` | 极低（仅拖拽/删除瞬间）/ 无新库 |
| **#14** | 长按复制行内图标 morph | ✅ **已完成**（`a04815c`）。复用 `rememberCopyFeedbackState`（约 `1900ms` 自动回落）与固定宽度 `CopyMorphIcon`，在详情顶栏标准编号与频道顶栏创作者名旁原地居中变形为对勾（零宽度跳动），保留原有轻触感与提示。 | `DetailScreen.kt`、`ChannelScreen.kt` | 极低（仅点击后 ~1.9s）/ 无新库 |
| **#17** | Snackbar 堆叠与横滑消除 | ✅ **已完成**（`ca453e5`）。保持 `showAppSnackbar` 队列抢占语义与液态玻璃外观，新增最多 3 层 Sonner 式微缩堆叠（仅队首启用实时 `AppGlassPill` 模糊，后排用轻量半透明胶囊避免多倍模糊开销）、横向拖拽/甩手消除与 `AppSnackbarStackLogicTest` 单测；动画值仅在 `graphicsLayer` 读取，支持减弱动态。 | `AppSnackbar.kt`、`AppSnackbarStackLogicTest.kt` | 极低（仅提示展示期）/ 无新库 |

### 2.1 关于 #9 的价值评估

- **肉眼手感上（小幅但明确更好）**：`DetailComponents.kt:522,560,856` 目前用的是默认 `animateContentSize()`（固定阻尼/弹性），统一换成 `Motion.layoutSpring()` 后，详情页点「`…更多` / 收起」长标题、切换演员/标签分组的展开回弹节奏会与底栏预览条、分组排序面板完全一致。
- **工程维护上（明显更好）**：把 `AppModalOverlays.kt` 里的 4 处私有弹簧、`DetailContent.kt` 的 `RotationBoundsSpec` 以及 `SwipeRevealRow.kt` 等零散 `spring(` 收口进 `Motion.kt`，以后微调全局手感只需要改一个文件；且保持参数等价收口，回归风险极低。

---

## 3. 已移入全项目待做清单 / 已明确舍弃

### 移入全项目待做清单 [docs/backlog/README.md](../../backlog/README.md)
- **#16** 按钮动画（不再限定为 spark 效果，待后续打磨具体形态）
- **#3** 下载进度条缓冲流光 & 完成态对勾弹出
- **#15** 视频详情页进入转场（封面放大衔接；另可延伸创作者头像）

### 本次明确舍弃（不做）
- **#5** 统计页分类占比条错峰生长
- **#10** `GroupSortSheet` 拖起微倾斜 `±1.2°` / 整行长按 / 底栏自由拖拽
- **#11** 标题入场增强（`BlurFade` / 逐字错峰，保持现有 `EntranceMotion.kt` 轻入场）
- **#13** 指针跟随微高光推广到大号玻璃卡片
- **#18** Switch 圆点运动拉伸（保持现有 `HapticSwitch` / M3 实现）
- **#19** 展示型 3D 微倾卡、局部 AGSL 透镜实验（及外部库评估）

---

## 4. 建议实施批次

1. **批次 1（零风险基建与小微交互）**：#9 弹簧收口、`09C` 播放器顶栏长标题跑马灯、`#6` `RollingNumber` 扩面、`#14` 行内复制对勾 morph、`#7` 分段滑动指示块；
2. **批次 2（交互手感、状态机与浮层）**：#12 `SwipeRevealRow` fling 与折叠补位、`#2` `AsyncActionButton` 扩面（紧凑空闲态 + 点击锁宽）、#8 多选栏/撤销条/联想面板退场、#17 `AppSnackbar` 堆叠与横滑消除；
3. **批次 3（单点视觉强调）**：#4 关于页/「我的」页新版本徽章 `Border Beam`（附加可见性与省电门控真机复核）。
