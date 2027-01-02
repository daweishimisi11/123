# v3.0 动效评审结论与后续待实施汇总

> 来源：基于 `docs/designs/v3.0-motion-libraries/` 与 `docs/plans/v3.0-motion-rollout/` 的代码核查与可视化指南评审（2027-01-02）。
>
> 当前原则：**先记录并定稿，暂不改业务代码**；全部待确认项拍板后再按批次实施。
>
> 长期打磨池：[动效待做清单（backlog-effects.md）](backlog-effects.md)

---

## 1. 总览：是否引入新依赖与计算负担

- **新依赖**：以下**全部**项目（#2、#4、#6、#7、#8、#9、#12、#14、#15、#16、#17）均**不引入任何新依赖**，100% 基于现有 Jetpack Compose BOM `2026.09.00` + Material3 `1.5.0` + Haze `2.3.0` 实现。
- **计算负担**：绝大多数只在点击/切换/提示出现瞬间运行，且仅改绘制层或 `graphicsLayer`，**日常滚动与静止态几乎零开销**。需要额外注意的仅 3 处：
  - **#4 Border Beam（边框流光）**：属于循环动画，必须严格限定**单个徽章/入口**、仅在**页面可见且 `!LocalTabActive.current` 为假且系统动画开启**时运行，禁止放进 `hazeSource` 内部频繁重录或铺满列表。
  - **#9 `animateContentSize`**：仅在用户点击展开标题/标签行时触发局部测量，无常驻开销。
  - **#15 共享元素转场**：虽然无新库且运行时负担不高，但与 `Haze`、`WebView`、预测性返回及 `VideoHubNavGraph` 结构耦合较深，属于**工程风险与回归成本高**，而非单纯 CPU/GPU 负担高。

---

## 2. 已拍板（待定稿后一起实施）

| 演示编号 | 项目 | 结论与设计约束 | 精确作用位置 | 计算负担 / 新库 |
| :---: | :--- | :--- | :--- | :--- |
| **#2** | `AsyncActionButton` 扩面 | ✅ **要做**。**硬约束：空闲态绝不能把按钮初始设得过宽导致两侧大片空白**；采用自然紧凑宽度，点击进入 Loading/Success/Error 时**按当前文案/实测宽锁定**（或紧凑叠层切换），兼顾美观与不挤动相邻按钮。 | 备份导出/导入（`backup_export_confirm_action` / `backup_import_confirm_action`）、下载开始/暂停/恢复、站点探测、应用锁验证入口（已试点：`AboutScreen.kt:366`） | 极低（仅交互瞬态）/ 无新库 |
| **#4** | 强调边框（Border Beam） | ✅ **要做**。范围**严格限定为关于页 /「我的」页的新版本徽章**（有可用更新时才显示），不扩散到下载列表卡或其他卡片。 | `AboutScreen.kt`、「我的」页更新入口徽章 | 低（单点循环，须加可见性与省电/动画缩放门控）/ 无新库 |
| **#6** | `RollingNumber` 扩面 | ✅ **要做**。复用现有 `RollingNumberText`（与下载百分比同一套实现：仅变化位在裁剪框内上下滚轮滚动，升向上、降向下，配 `tnum` 等宽对齐）。 | `ProfileComponents.kt`（收藏/关注等计数）、`StorageComponents.kt`（配额/容量数值）、`VideoPagination.kt`（分页页码） | 极低（绘制层）/ 无新库 |
| **#7** | 分段控件共享滑动胶囊指示块 | ✅ **要做**。用弹性平移胶囊指示块替代各选项独立 `animateColorAsState`。 | `SettingsGlassPicker.kt`（「关闭 / 标准 / 极致」）、`SettingsBottomBarSheet.kt`、频道筛选胶囊 | 极低（仅切换时）/ 无新库 |
| **#8** | 多选栏 / 撤销条 / 联想面板退场统一 | ✅ **要做**。统一走 `AnimatedVisibility`（入场 ~220ms 轻抬淡入，退场 ~160ms 下沉轻缩淡出），**退场期间禁用点击防误触**。 | 收藏/下载批量选择操作栏、撤销条、搜索联想面板 | 极低（仅显隐切换）/ 无新库 |
| **#9** | `animateContentSize` 与私有弹簧收口 | ✅ **要做**（独立纯收口 commit，见 §2.1）。 | `DetailComponents.kt:522,560,856`（演员分组/信息行标签/可展开长标题 `…更多/收起`）；`AppModalOverlays.kt:122-137`（4 处私有弹簧）、`DetailContent.kt`（`RotationBoundsSpec`）、`SwipeRevealRow.kt`、`ActressCoverCropSheet.kt`、`StorageComponents.kt` | 零常驻开销（纯等价收口 + 统一弹簧手感）/ 无新库 |
| **#12** | `SwipeRevealRow` 速度 fling 与删除行高折叠 | ✅ **要做**。补齐快速短甩 fling 速度判定；观看历史页补删除时行高平滑折叠与补位动画。 | 全仓仅 2 处：① 收藏页单列 `FavoritesCards.kt:145`（已有 `animateItem`，补 fling）；② 观看历史页 `HistoryScreen.kt:558`（补 fling + 折叠补位） | 极低（仅拖拽/删除瞬间）/ 无新库 |
| **#14** | 长按复制行内图标 morph | ✅ **要做**。保留现有 Snackbar 或做轻提示配合，增加行内图标居中变对勾、约 1.8s 自动回落、宽度不变。 | `DetailScreen.kt:825-907`（标准编号复制）、`ChannelScreen.kt:192-197`（创作者名复制） | 极低（仅点击后 1.8s）/ 无新库 |
| **#17** | Snackbar 堆叠与横滑消除 | ✅ **要做**（参考 Sonner 交互模型）。连续触发时微缩堆叠露出，支持横向滑动/点击快速消除；保持现有液态玻璃样式。 | `AppSnackbar.kt`（注：`AppModalBottomSheet` 已支持随拖动渐进调整遮罩） | 极低（仅提示展示期）/ 无新库 |

### 2.1 关于 #9「做完了会更好吗？」的评估

- **肉眼手感上（小幅但明确更好）**：`DetailComponents.kt:522,560,856` 目前用的是默认 `animateContentSize()`（固定阻尼/弹性），统一换成 `Motion.layoutSpring()` 后，详情页点「`…更多` / 收起」长标题、切换演员/标签分组的展开回弹节奏会与底栏预览条、分组排序面板完全一致。
- **工程维护上（明显更好）**：把 `AppModalOverlays.kt` 里的 4 处私有弹簧、`DetailContent.kt` 的 `RotationBoundsSpec` 以及 `SwipeRevealRow.kt` 等零散 `spring(` 收口进 `Motion.kt`，以后微调全局手感只需要改一个文件；且保持参数等价收口，不改变弹窗既定行为、回归风险极低。
- **结论**：**值得顺手做，且放在实施批次中作为独立的纯收口 commit**（先收口弹簧，不混杂业务改动）。

---

## 3. 待确认项

| 演示编号 | 项目 | 现状说明与待确认点 |
| :---: | :--- | :--- |
| **#15** | 跨页面共享元素转场（`SharedTransitionLayout`） | **如何解决卡片位置不固定**：不是写死起点，而是在**点击瞬间实时读取被点封面卡片在屏幕窗口内的矩形坐标 `Rect`**（与已落地的 `VideoPreviewDialog` 封面锚点展开 `432c692` 原理相同），再将该矩形插值过渡到详情页头图槽位；返回时重新读取该卡片当前可见位置，若已滚出屏幕或数据变化则自动回退为淡出/微缩。<br>**现状对比与风险**：目前 `VideoHubNavGraph.kt:99-109` 使用 `horizontalEnter()`（整页右滑入）；改为共享元素需改造 `VideoHubNavGraph` 并处理 `Haze`、`WebView` 与预测性返回耦合。待确认：**暂缓 / 舍弃 / 放进待做清单**。 |
| **09C** | 播放器顶栏长标题跑马灯（`basicMarquee`） | 上轮未单独勾选，暂不排入本批；请确认是**保留待做**还是**一并舍弃**。 |

---

## 4. 已移入独立待做清单 / 已明确舍弃

### 移入 [backlog-effects.md](backlog-effects.md)（以后慢慢打磨）
- **#16 ClickSpark（点击微粒子，layer=back）**
- **#3 下载进度条缓冲流光 & 完成态对勾弹出**（含 `DetailOfflineComponents` 右侧文案按需评估）

### 本次明确舍弃（不做）
- **#5** 统计页分类占比条错峰生长
- **#10** `GroupSortSheet` 拖起微倾斜 `±1.2°` / 整行长按 / 底栏自由拖拽
- **#11** 标题入场增强（`BlurFade` / 逐字错峰，保持现有 `EntranceMotion.kt` 轻入场）
- **#13** 指针跟随微高光推广到大号玻璃卡片
- **#18** Switch 圆点运动拉伸（保持现有 `HapticSwitch` / M3 实现）
- **#19** 展示型 3D 微倾卡、局部 AGSL 透镜实验（及外部库评估）

---

## 5. 建议实施批次（待 §3 定稿后执行）

1. **批次 1（零风险基建与小微交互）**：#9 弹簧收口、`#6` `RollingNumber` 扩面、`#14` 行内复制对勾 morph、`#7` 分段滑动指示块；
2. **批次 2（交互手感、状态机与浮层）**：#12 `SwipeRevealRow` fling 与折叠补位、`#2` `AsyncActionButton` 扩面（紧凑空闲态 + 点击锁宽）、#8 多选栏/撤销条/联想面板退场、#17 `AppSnackbar` 堆叠与横滑消除；
3. **批次 3（单点视觉强调）**：#4 关于页/「我的」页新版本徽章 `Border Beam`（附加可见性与省电门控真机复核）。
