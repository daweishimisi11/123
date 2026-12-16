# 02 · 我的关注：分组名长度 / 全部关注收起 / 头像直达 / 卡片瀑布流 / 胶囊对齐

覆盖问题 **#2 #3 #4 #5 #6**（#6 的渲染层改动在此包，数据来源修复见 `03-actress-name.md`）。

> **红线**：外层换 `LazyVerticalStaggeredGrid` 后，所有 `item(span = …)` 必须同步改成 `StaggeredGridItemSpan.FullLine`，否则全宽卡会被挤进单列。

## 边界决策（已拍板）

| 项 | 结论 |
| --- | --- |
| #2 分组名上限 | **30 字符**。DB 无硬约束，只改 Repository 常量 |
| #3 全部关注收起 | 默认 **3 行**，可展开/收起；**不做离开重置**（D9），状态持久化 |
| #4 头像直达 | 分组卡内的头像点击直接进演员页；点卡片其他区域仍进分组 |
| #5 列数（D5） | 分组卡内 **3 列**，最多 **4 行 = 12 个**，按人数收紧 1/2/3/4 行；外层分组卡 **2 列**（"双列"指分组，不是头像） |
| #5 排列 | 外层改 **瀑布流补位**（`LazyVerticalStaggeredGrid`），消除"矮卡留白" |
| #6 胶囊对齐 | 名字区固定 **2 行高 + 顶部对齐**，日/英各 1 行 |

## 涉及文件

| 文件 | 改动性质 |
| --- | --- |
| `app/src/main/java/com/av123/video/data/repository/FollowedActressRepository.kt` | 常量 12→30 |
| `app/src/main/java/com/av123/video/ui/screens/followed/FollowGroupPickerSheet.kt` | 截断点同步 + 标题省略 |
| `app/src/main/java/com/av123/video/ui/screens/followed/FollowedOverview.kt` | 主体：收起、瀑布流、动态行数、头像回调 |
| `app/src/main/java/com/av123/video/ui/screens/followed/FollowedScreen.kt` | 胶囊名字区固定高度 |
| `app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt` | 新增展开态 |
| `app/src/main/res/values/strings.xml` | 展开/收起文案、字数计数 |

## 修改要点

### #2 分组名 30 字符

1. `FollowedActressRepository.kt:46`：`MAX_FOLLOW_GROUP_NAME_LENGTH = 12` → `30`。
2. DB 侧确认**无需改动**：`FollowedActressGroupEntity.name` 为 `String`（TEXT NOT NULL + 唯一索引），无 CHECK 约束；`VideoHubDatabase.kt:315-325` 迁移同样无长度限制。
3. `FollowGroupPickerSheet.kt:153`、`:380` 两处 `take(MAX_...)` 自动跟随常量，无需改数字。
4. 新增字数计数器（可选但建议）：`OutlinedTextField` 的 `supportingText` 显示 `"${name.length}/30"`，仅在 `length > 20` 时显示，避免干扰。
5. 补省略：`FollowGroupPickerSheet.kt:280-286`（分组选项文字）、`:314-318`（操作弹层标题）加 `maxLines = 1, overflow = TextOverflow.Ellipsis`。卡片标题 `FollowedOverview.kt:298-303` 与顶栏 `FollowedScreen.kt:250-254` **已有**，不动。

### #3 全部关注默认收起 3 行

1. `FollowedOverview.kt:105`：`maxRows = null` → `maxRows = if (expanded) null else 3`。
2. 状态放 `FollowedViewModel`（不用 `rememberSaveable`）：`FollowedViewModel` 绑定 `FOLLOWED` 的 `NavBackStackEntry`，push 频道页/演员页再返回时实例存活 → 天然满足"不重置"（D9）。
   ```kotlin
   private val _allActressesExpanded = MutableStateFlow(false)
   val allActressesExpanded: StateFlow<Boolean> = _allActressesExpanded.asStateFlow()
   fun setAllActressesExpanded(expanded: Boolean) { _allActressesExpanded.value = expanded }
   ```
3. `FollowedScreen.kt` 读取后透传给 `FollowedOverview`，新增两个参数：`allExpanded: Boolean`、`onToggleAllExpanded: () -> Unit`。
4. 展开/收起入口：在「全部关注」卡片底部加一行文字按钮。收起态显示 `展开全部（共 N 位）`，展开态显示 `收起`。仅在 `allActresses.size > 3 行容量` 时显示（容量 = `列数 × 3`，见 #5 的列数计算）。
5. `ActressPreviewCard` 现有 `maxRows: Int?` 已支持截断，只需传入即可；展开/收起按钮需作为卡片内新增的 `Row`，在 `maxRows` 之后渲染。

### #4 分组卡头像直达

1. `FollowedOverview.kt:291-294`：`FollowGroupCard` 内 `AvatarGridRow(actresses, columns = GROUP_CARD_COLUMNS)` 补传 `onAvatarClick`。
2. `FollowGroupCard` 签名新增 `onAvatarClick: (FollowedActress) -> Unit`，由 `FollowedOverview` 传入：
   ```kotlin
   onAvatarClick = { actress -> onOpenActress(actress, FollowedFilter.Group(group)) }
   ```
   （`FollowedFilter.Group` 已存在，`onOpenActress` 现有签名已是 `(actress, filter)`，见 `:107`/`:117` 用法。）
3. `AvatarGridRow`（`:386-402`）已实现"仅当回调非空才 clickable"，内层 `clickable` 会消费点击，不会冒泡到卡片的 `combinedClickable`。**不需要额外处理事件冲突**。
4. 注意：`onOpenActress` 内部会清红点并走 `preferredSiteAndPath`（`FollowedScreen.kt:198-202`），复用即可，不要新写导航。

### #5 动态高度 + 瀑布流补位

1. 行数动态化：`FollowedOverview.kt:280-296` 的 `repeat(GROUP_CARD_ROWS)` 改为
   ```kotlin
   val rows = ((previews.size + GROUP_CARD_COLUMNS - 1) / GROUP_CARD_COLUMNS).coerceIn(1, 4)
   repeat(rows) { rowIndex -> … }
   ```
   删除 `GROUP_CARD_ROWS` 常量（`:52`）。
2. 数量上限：`previews = members.take(6)`（`:143`）→ `members.take(12)`。
3. 空行处理：**保留行内空位占位**（`AvatarGridRow` 内 `columns` 个格子固定宽度，保证 3 列对齐），**但不再渲染尾部空行**（`rows` 已按实际人数收紧，1 人 = 1 行）。
4. 外层容器换瀑布流：`FollowedOverview.kt:93-99` 的 `LazyVerticalGrid(columns = GridCells.Fixed(2))` → `LazyVerticalStaggeredGrid(columns = StaggeredGridCells.Fixed(2))`。
   - 全宽 item 的 `GridItemSpan(maxLineSpan)` → `StaggeredGridItemSpan.FullLine`（涉及「全部关注」卡、未分组卡、新建卡、分区标题等所有 `item(span = …)`）。
   - 这样矮的分组卡（1 行头像）下方不再留白，下一张卡会补位。
5. 卡片高度自然跟随 `rows`（`Column` 包裹内容），无需 `heightIn`。
6. `OVERVIEW_AVATAR_SIZE` 保持 42dp；不要改成 `aspectRatio`，避免与瀑布流测量冲突。

### #6 胶囊名字区固定 2 行 + 顶部对齐

1. `FollowedScreen.kt:627-699` `FollowedActressChip`：把两个名字 `Text` 包进一个固定高度 `Column`。
   ```kotlin
   val nameLineHeight = 14.sp            // 与现有 lineHeight 一致
   val nameBlockHeight = with(LocalDensity.current) { (nameLineHeight * 2).toDp() }

   Column(
       modifier = Modifier.fillMaxWidth().height(nameBlockHeight),
       verticalArrangement = Arrangement.Top,
       horizontalAlignment = Alignment.CenterHorizontally
   ) {
       Text(japanese, maxLines = 1, overflow = Ellipsis, lineHeight = nameLineHeight)
       Text(english,  maxLines = 1, overflow = Ellipsis, lineHeight = nameLineHeight)
   }
   ```
2. 日文 `maxLines` 从 **2 改为 1**（要求"英日各一行"）；英文保持 1。
3. 只显示单语时，第二行留空 → 胶囊下缘与双语情况**严格齐平**（这是本项的核心验收标准）。
4. 不要用 `heightIn(min=…)`，必须是固定 `height`，否则单语仍会收缩。

## 受影响测试

| 测试 | 影响 |
| --- | --- |
| `app/src/test/java/com/av123/video/data/repository/FollowedActressRepositoryTest.kt:146-147`（建组/重名）、`:207-214`（`linkSitePath`） | 无长度断言，12→30 安全 |
| `app/src/test/java/com/av123/video/ui/screens/followed/FollowedViewModelTest.kt` | 新增 `allActressesExpanded` 后需补断言，现有用例不受影响 |
| `app/src/androidTest/.../ActressHeroCardTest.kt` | 与 `FollowedActressChip` 无关（那是频道页 Hero 卡），不受影响 |

## 需新增测试

**单元测试**（`app/src/test/java/com/av123/video/ui/screens/followed/`）：

1. `FollowedGroupCardLayoutTest`（纯函数抽离后测）：给定 `memberCount` → 断言 `rows` 为 1/2/3/4 且 `min(ceil(n/3),4)`；`n=1→1`、`n=3→1`、`n=4→2`、`n=5→2`、`n=12→4`、`n=20→4`（且 `take(12)` 生效）。
2. `FollowedViewModelTest` 补：`setAllActressesExpanded(true)` → `allActressesExpanded.value == true`；初始为 `false`。
3. 分组名长度：`FollowedActressRepositoryTest` 补 `createGroup("x".repeat(31))` 断言被截断为 30，`renameGroup` 同理。

**仪器测试**（`app/src/androidTest/.../followed/`）：

4. `FollowedChipAlignmentTest`：同一屏内渲染一个单语胶囊 + 一个双语胶囊，用 `onNodeWithTag` 取两者根节点，断言 `bottom` 坐标相等（±1px）。
5. `FollowedOverviewCollapseTest`：给 20 个关注 → 断言首屏只渲染 3 行头像；点"展开全部" → 断言第 4 行出现；点"收起" → 回到 3 行。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*Followed*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.ui.screens.followed.FollowedChipAlignmentTest
```

## 风险

- **`LazyVerticalGrid` → `LazyVerticalStaggeredGrid` 是本包最大改动面**：所有 `item(span = …)` 需换类型，`contentPadding`/`verticalItemSpacing` 参数名不同（`verticalItemSpacing` 而非 `verticalArrangement`）。改完必须滚动整页确认无错位。
- 瀑布流下"新建分组"虚线卡与"分区标题"必须保持 `FullLine`，否则会被挤进单列。
- 固定 2 行高会让长名字更早省略，属预期（"有括号默认截断"）。

## 前置依赖

无。Wave 1 可并行。

## 与后续包的接口约定

- `FollowedScreen.kt` 的 `FollowedActressChip` 在本包改**布局**；`03-actress-name.md` 只改**数据来源**（`japaneseName` 字段语义），两者不冲突，但必须**本包先落地**，否则 03 会改到同一段代码。
