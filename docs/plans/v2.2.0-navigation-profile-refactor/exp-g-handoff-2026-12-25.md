# `exp/profile-refactor-g` 本轮工作落盘与接续说明

- **日期**：2026-12-25
- **分支**：`exp/profile-refactor-g`（基于 `main` 的 `15d2620` 分叉，本轮**未合并 `main`**）
- **预发布标签**：`v2.2.0-exp.g`（已推送至 `origin`，触发 GitHub Release Pre-release 自动构建 `123-v2.2.0-exp.g.apk`）
- **隔离安装配置**：`applicationId = "com.av123.video.expg"`（保留 `namespace = "com.av123.video"` 不变），桌面名称 `123 Exp G`（Debug 变体为 `com.av123.video.expg.debug` / `123 Exp G Debug`），可与正式版同机并存、互不覆盖。

---

## 一、本轮提交明细

| Commit | 类型 | 内容 |
| --- | --- | --- |
| `f462beb` | 纯机械拆分 | 将超 40 KiB 的 `SettingsCategoryScreen.kt`（原 43,377 B / 882 行 → 22,531 B / 534 行）拆出 `SettingsAppearanceSection.kt`、`SettingsPlaybackSection.kt`、`SettingsSecondarySections.kt`，并同步归档至 [大文件拆分最终实施方案.md](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md) |
| `6260b6a` | 功能与界面 | 重构「我的」页数据卡片与站点标签、设置总览与小分类标题样式、全局化备份与 TPDB、新增 3/4 栏可定制底栏与毛玻璃视觉优化，并补充对应单测 |
| `e154097` | 发版准备 | 配置实验分支独立包名与桌面名称，更新 `AppChangelog.kt`（`v2.2.0-exp.g`）与 `README.md` |

---

## 二、核心改动索引

1. **「我的」页（`ProfileScreen.kt` / `ProfileComponents.kt`）**
   - 「默认空间」标题旁迁入 `123` / `LTX` 站点标签；右侧今日观看时长读数增加箭头提示直达统计页。
   - 原 4 图标快捷行重构为 **2×2 醒目数据快捷卡片**（`ProfileMetricActionsGrid`，tabular 粗体数字 `tnum`），直接显示观看历史部数、我的关注人数、我的收藏部数、离线下载数量（含进行中 / 失败状态角标），不重复增加统计行。
   - 「我的收藏夹」横向叠层封面区保持不变。

2. **可定制底栏与毛玻璃视觉（`BottomBarConfig.kt` / `SettingsStore.kt` / `SettingsBottomBarSheet.kt` / `AppBottomBar.kt` / `VideoHubNavGraph.kt` / `VideoHubNavigation.kt` / `FavoritesScreen.kt` / `FavoritesComponents.kt`）**
   - 首尾固定「首页 / 我的」，支持切换 **3 栏**（1 个中间项，默认关注）或 **4 栏**（2 个不重复中间项，支持互换顺序），原子持久化于 DataStore 单键 `bottom_bar_config`（格式 `3:followed` / `4:followed,history`）。
   - 配置弹层 `SettingsBottomBarSheet` 基于 `AppModalBottomSheet`（受 `AppLockGate` 保护），带实时微缩预览。
   - 悬浮毛玻璃底栏按槽位动画自适应最大宽度（3 栏 `280dp`、4 栏 `356dp`），升级 28dp 模糊与浅/深色光学高光渐变描边；紧凑态与展开态左栏均已接入动态配置。
   - 新增独立路由 `Routes.TAB_HISTORY`、`Routes.TAB_FAVORITES`（一级 Tab，无返回箭头）与 `Routes.FOLLOWED_SUB`（二级页，带返回箭头且隐藏底栏），避免一级 Tab 与个人页下钻路由冲突。

3. **设置分层、标题样式与全局化（`SettingsComponents.kt` / `SettingsLayoutPicker.kt` / `SettingsModels.kt` / `SettingsScreen.kt` / `SettingsAppearanceSection.kt` / `SettingsPlaybackSection.kt` / `SettingsSecondarySections.kt` / `SettingsCategoryScreen.kt`）**
   - 分组小标题改为 `labelLarge`（SemiBold）+ `colorScheme.primary`，跟随 Material You 动态取色。
   - 移除 `SettingsScope.WORKSPACE`，所有分类统一为 `SettingsScope.GLOBAL`；设置总览页改为「通用设置 / 数据与接口 / 其他」三组。
   - 二级页面拆为小分组：外观（显示与外观 / 底部导航 / 交互与图标）、播放（播放行为 / 缓冲与网络 / 播放器界面）、隐私（应用锁 / 屏幕与手势）、备份（本地备份，说明面向全部空间统一导出）、高级（创作者资料补全 TPDB，说明跨数据源通用）、关于（软件信息）。

4. **测试覆盖**
   - 新增 `app/src/test/java/com/av123/video/data/prefs/BottomBarConfigTest.kt`。
   - 更新 `app/src/test/java/com/av123/video/ui/screens/settings/SettingsAndProfileLogicTest.kt`（校验全量 `GLOBAL` 作用域、外观摘要及 3/4 栏路由与宽度规则）。

---

## 三、校验结果

- 机械拆分笔 `f462beb`：`:app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug` 全部通过。
- 发版前全量门禁：`lintDebug testDebugUnitTest assembleDebug :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin` 全部通过。
- 弹窗合规扫描：仅 `AppModalOverlays.kt` 与 `AppLockGate.kt` 存在原生调用。
- 体量复核：本轮涉及的 `settings/`、`profile/`、`navigation/`、`data/prefs/` 文件均低于 40 KiB（`ProfileComponents.kt` 约 37.0 KiB，后续若继续扩展建议留意阈值）。

---

## 四、后续接续待办与注意事项

1. **真机冒烟确认（基于 `v2.2.0-exp.g` 预发布包）**
   - 「我的」页 2×2 卡片在窄屏与大字号下的排版、数字与角标对齐；`123` / `LTX` 标签与今日观看时长是否挤压。
   - 底栏切换 3 ↔ 4 栏、调整中间槽位与互换顺序后的动画过渡、毛玻璃宽度与高光描边观感（浅色 / 深色 / 动态取色）。
   - 底栏选为「历史 / 收藏」后，从「我的」页下钻「我的关注 / 观看历史 / 我的收藏」的返回键与底栏显隐行为。
   - 桌面图标切换（`LauncherIconManager`）在独立包名 `com.av123.video.expg` 下是否正常。
2. **合入 `main` 前必做还原**
   - 将 `app/build.gradle.kts` 的 `applicationId` 还原回 `"com.av123.video"`。
   - 将 `app/src/main/res/values/strings.xml` 的 `app_name` 还原为 `123`，`app/src/debug/res/values/strings.xml` 还原为 `123 Debug`。
   - 检查 `origin/main` 最新进展（拉取标签时已注意到远端 `main` 从 `15d2620` 前进至 `d83fe51`），评估 rebase 或 cherry-pick 冲突后再发正式版 tag。
3. **遗留小清理与后续扩展**
   - 清理 `app/src/main/res/values/strings.xml` 中已无引用的旧文案 `settings_group_workspace`（第 986 行）。
   - 后续接入多空间/其他数据源时：扩展 `BackupRepository` 支持跨库合并导出（并评估是否按需加入设置项导出）。
