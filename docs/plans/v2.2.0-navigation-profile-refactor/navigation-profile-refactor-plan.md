# 导航结构、个人页与设置分层重构方案（问题定义与约束简报）

> 状态：需求与约束已确认，具体视觉与细节实现保持开放
> 规划版本：`v2.2.0`（相对当前最新发版 `v2.1.4`）
> 关联文件：[AppBottomBar.kt](../../../app/src/main/java/com/av123/video/ui/navigation/AppBottomBar.kt)、[VideoHubNavGraph.kt](../../../app/src/main/java/com/av123/video/ui/navigation/VideoHubNavGraph.kt)、[HomeScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/home/HomeScreen.kt)、[FollowedScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/followed/FollowedScreen.kt)、[FavoritesScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesScreen.kt)、[FavoritesOverview.kt](../../../app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesOverview.kt)、[ProfileScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/profile/ProfileScreen.kt)、[ProfileComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/profile/ProfileComponents.kt)
> 设计规范：[Color.kt](../../../app/src/main/java/com/av123/video/ui/theme/Color.kt)、[Shapes.kt](../../../app/src/main/java/com/av123/video/ui/theme/Shapes.kt)、[Type.kt](../../../app/src/main/java/com/av123/video/ui/theme/Type.kt)
> 大文件基线：[大文件拆分最终实施方案.md](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)

> **文档定位说明**：本文只明确**必须解决的问题、硬性约束、功能边界与验收标准**。视觉排布、具体尺寸、配色微调、动效节奏与组件拆法刻意留白，供不同实现方案自由发挥、横向对比效果。

---

## 1. 要解决的核心问题

1. **「我的」页信息过载**：原 `ProfileScreen.kt`（1282 行 / 62,771 B）把个人内容入口、数据工具、20 余项设置开关与版本/声明全部平铺在单一长列表中，高频内容与低频配置混排，缺少层次。
2. **底栏权重失衡**：原底栏 `首页 / 分栏 / 历史 / 我的` 中，「分栏」使用频次较低；「历史」同时占有一级 Tab 与「我的」头部统计入口，存在重复；而高频的「关注」与「收藏」却埋在「我的」内部。
3. **预留多空间扩展边界**：后续计划接入与现有站点集群（`123` + `LTX`）完全无关的新站点。此类新站点与现有站点不做跨站补全，历史/收藏/关注/备份均独立（首页顶栏胶囊与横滑可按需统一切换，底层仍按空间分库隔离）。本轮需要在 **不改动现有数据库表结构** 的前提下，先在信息架构与命名上留出干净边界。

---

## 2. 统一术语与命名约定

为避免将地域、内容分类或具体站点特征写死在架构、路由与持久化命名中，本文与后续实现统一使用中性、可扩展命名：

| 概念 | 推荐命名 | 说明 |
| --- | --- | --- |
| 顶层隔离单元 | **空间（`Workspace`）**，标识字段 `workspaceId` | 一组彼此关联、可共享数据的站点集合构成一个空间；不同空间之间数据完全隔离 |
| 现有站点集群（`123` + `LTX`） | **默认空间（`default`）** / 主空间 | 维持现有 `SiteSwitcherPill`（`123 \| LTX`）、跨站补全与统一关注逻辑不变 |
| 未来新增无关站点 | **独立空间（扩展空间）** | 示例占位 ID：`space_b`、`space_c`（正式接入时使用中性短代号），不与 `default` 共享业务数据 |
| 数据库文件命名 | 默认空间保留 **`videohub.db`**；新增空间使用 **`workspace_<workspaceId>.db`** | 现有库零迁移、零改名；新增空间按注册表打开对应独立 Room 库文件 |
| 缓存与导出命名 | `workspace_<workspaceId>` 命名空间/目录前缀 | 避免将地域词或内容分类词写入目录、缓存键或备份结构 |
| 空间内站点切换 | `SiteSwitcherPill` / `siteId` | 搜索页/分栏页仅在多站点耦合的同一空间内部使用（单站空间不显示）；首页可按需统一横滑切换并联动底层 `workspaceId` |

---

## 3. 硬性要求（Must-Have）

以下为结构性定论，所有实现分支均需满足：

### 3.1 导航与路由
- **底栏精简为 3 Tab**：**`首页 / 关注 / 我的`**。
- **「分栏」收束到首页顶栏**：`Routes.CHANNELS` 保留为二级页；首页顶栏右侧保留 **`搜索` + `分栏`**，原首页顶栏的 `VideoLayoutToggle`（网格/单列切换）移入「设置 → 外观与交互」（`ChannelScreen`、`FavoritesScreen`、`SearchScreen` 内现有快捷切换按钮保留）。
- **消除「历史」重复入口**：去掉冗余的 `Routes.PROFILE_HISTORY`，统一走 `Routes.HISTORY`（二级页形态，带返回箭头）。
- **「关注」一级 Tab 最小适配**：本轮不改 `FollowedScreen` 内部双层业务布局（为后续竖条头像栏改造留白），仅完成根层去返回箭头、`LocalBottomBarInset` 留白与双击回顶适配。
- **收藏夹直达**：为 `Routes.FAVORITES` 补充可选参数（如 `filter` / `groupId`），支持从「我的」点击某个收藏夹直接进入对应内容页。

### 3.2 「我的」页面内容边界
- **顶栏右上角仅保留 `⚙️ 设置`**（不放深色模式快捷按钮）。
- 保持本地无账号定位，**不引入**等级、经验条、硬币、粉丝数、动态数等社区元素。
- 页面核心构成：
  1. **空间概览区**（抽离为独立组件，如 `WorkspaceOverviewCard`）：展示当前空间信息与今日观看时长；本轮 **不露出空按钮或占位提示**，仅预留未来多空间切换挂点。
  2. **一行 4 快捷入口**：`观看历史` / `我的收藏` / `离线下载` / `观看统计`。
  3. **「我的收藏夹」横向封面区**：展示入口与现有 `favorite_groups` 收藏夹封面，点击可进入全部收藏或指定收藏夹。
  4. **轻量「数据与状态」区**：`存储空间`（内部含缓存上限设置）与 `数据源诊断`。

### 3.3 「设置」二级分类导航（零遗漏核对表）
点击 `⚙️` 进入设置总览页，按二级分类进入独立子页（支持横向滑入与预测性返回），全量覆盖原 `ProfileScreen.kt` 的全部设置项与迁入项：

| 分类 | 作用域 | 必须包含的项目 |
| --- | --- | --- |
| **外观与交互** | 全局 | 列表布局（网格/单列，自首页迁入）、深色模式、动态取色、悬浮底栏、触感反馈、桌面图标 |
| **播放设置** | 全局 | 画中画、自动连播、横向滑动手势灵敏度、视频缓冲大小、显示缓冲健康度、全屏显示网速、播放器按钮、倍速选项、进度条头像 |
| **隐私与安全** | 全局 | 应用锁、重锁时长（仅应用锁开启时显示）、防截屏/防录屏、翻转退出 |
| **数据与备份** | 空间专属 | 导出数据、导入数据 |
| **高级与接口** | 空间专属 | TPDB 补全开关、TPDB Token |
| **关于** | 全局 | 免责声明、版本信息 |

> 其余 2 项原「内容与数据」工具入口（`存储空间`、`数据源诊断`）已提级至「我的 → 数据与状态」，`我的关注` 已升为底栏一级 Tab。

### 3.4 多空间预留边界
- **不改现有数据库表结构**：不修改 `videohub.db` 的任何表、字段或迁移脚本。
- **未来扩展方式**：新增独立空间时采用分库（`workspace_<workspaceId>.db`），使历史、收藏、收藏夹、关注、搜索、备份与空间专属接口自然隔离；统计页未来可通过聚合各库 `watch_daily` 同时支持**全应用总览**与**单空间明细**。
- **全局偏好保留在 `SettingsStore`**：外观、交互、安全、播放偏好等跨空间共用。

### 3.5 仓库工程规范
- **弹窗封装**：所有弹窗、对话框与底部抽屉必须使用 `AppModalOverlays.kt` 提供的封装组件，严禁直接调用 Material3/Compose 原生 `Dialog`、`AlertDialog`、`ModalBottomSheet`、`DropdownMenu`、`Popup`。
- **Design Tokens**：复用 `AppShapes`、`AppTypography` / `AppTypeScale` 与 `MaterialTheme.colorScheme`，避免随意硬编码散乱圆角、字号与色值。
- **大文件拆分与两笔提交**：将原 `ProfileScreen.kt` 与 `ProfileComponents.kt` 中的设置逻辑、通用设置组件、8 个 BottomSheet 与对话框拆迁至独立目录（如 `ui/screens/settings/`），并按仓库规范拆为两笔提交：
  1. 第一笔：纯机械拆分（零行为变化）；
  2. 第二笔：导航、布局与新交互改造（并补充纯函数单测，同步更新 [大文件拆分最终实施方案.md](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)）。
- **提交与文档语言**：`git commit` 与对外文案使用简体中文并保持中性表述。

---

## 4. 视觉与体验待解问题（开放设计空间）

以下是在审阅现有主题与组件代码时发现的典型美观隐患。**本文不限定具体数值或唯一解法**，各分支可结合自身审美自由探索：

1. **3 Tab 悬浮胶囊底栏的比例失衡风险**：[AppBottomBar.kt](../../../app/src/main/java/com/av123/video/ui/navigation/AppBottomBar.kt) 原按 4 Tab 设定边距与选中块宽度（`itemWidth - 8.dp`）。改为 3 Tab 后单格显著变宽，若不重新考虑胶囊总宽/边距或指示器比例，选中块容易显得宽扁呆板（同时需兼顾贴底态与悬浮态之间的形变过渡）。
2. **「空间概览区」去除了三格计数后的视觉重量**：原 `ProfileHeader` 靠大头像与三格计数撑起大面积 `primaryContainer` 粉底；简化内容后，需要思考如何在 **浅色与深色模式**（注意深色下 `primaryContainer` 较浓郁）下都保持精致、紧凑且有呼吸感，不显空荡或闷重。
3. **「一行 4 快捷入口」的视觉克制**：避免堆叠过多厚重彩色底块或满屏角标而显杂乱/工具箱化；需权衡图标风格、文案字重、以及仅在必要时（如存在进行中/失败下载）呈现状态提示的克制感。
4. **「我的收藏夹」横向区在极端数据量下的表现**：需优雅处理 **0 收藏 / 只有 1 个收藏夹 / 多个收藏夹** 三种情况，避免右侧大片留白或下半屏空洞；封面比例应贴合视频缩略图，并在视觉上能一眼区分「收藏夹」与「单条视频」（可考虑复用 [FavoritesOverview.kt](../../../app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesOverview.kt) 的既有封面拼贴或叠层语言）。
5. **整页容器层次（避免卡片套卡片）**：本应用采用偏柔的粉调底色，若多个相邻区块全部堆叠带阴影的卡片，容易显得碎且重。如何在背景色、无框留白与 tonal 卡片之间建立「主次分明、松弛耐看」的节奏，交由实现者自由设计。
6. **设置总览页的分组呼吸感与信息密度**：6 个分类入口如何体现「全局 / 当前空间 / 其他」的逻辑分组？如何在图标色彩克制的前提下，利用动态摘要（展示真实当前值而非泛泛说明）让总览页既直观又有高级感？
7. **细节控件质感**：例如「列表布局（网格/单列）」迁入「外观与交互」后，采用何种控件更直观美观；首页顶栏在 `BrandLogo + SiteSwitcherPill` 与右侧 `搜索 + 分栏` 并排时，窄屏下如何保证间距与对齐舒适。

---

## 5. 自查与验证清单

- [ ] 核对 3.3 表中全部 24 项设置与「我的」页 4 快捷入口 + 收藏夹 + 数据与状态入口无遗漏。
- [ ] 运行弹窗裸调用扫描，确认除 `AppLockGate.kt` 与 `AppModalOverlays.kt` 外无残留：
  ```powershell
  git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java
  ```
- [ ] 检查展开屏（`ExpandedShell`）双栏模式：3 Tab 底栏、左栏进入 `Settings` / `Channels` / `History` / `Favorites` 及右栏详情播放正常。
- [ ] 检查悬浮胶囊与贴底两种底栏形态：指示滑块比例、`LocalBottomBarInset` 留白、Snackbar 偏移均正常。
- [ ] 检查 `FollowedScreen` 一级 Tab：双击底栏回顶、内部进入分组再返回总览的返回栈正常。
- [ ] 检查浅色模式与深色模式、以及收藏夹 0 / 1 / 多个数据状态下的真实观感。
- [ ] 通过 Gradle 验证（`:app:testDebugUnitTest`、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug`）。

---

## 6. 多分支横向对比建议维度

后续用不同实现分支对比效果时，可重点观察：

1. **第一眼观感与完成度**：3 Tab 悬浮胶囊比例、浅/深色模式通透度、容器层次是否清爽高级。
2. **边界态用心程度**：0 收藏 / 1 个收藏夹 / 进行中下载 / 窄屏顶栏 / 折叠屏双栏等细节是否自然不尴尬。
3. **交互流畅度与一致性**：形变过渡、预测性返回、双击回顶、动态设置摘要、布局控件交互是否顺手。
4. **架构与代码克制**：是否严格遵守零 DB 改动、两笔拆分提交、Design Tokens 与弹窗封装规范，代码是否易读好维护。
