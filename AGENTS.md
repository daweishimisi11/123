# 仓库协作与提交规范

## 提交信息与发版日志语言

- 本仓库所有 `git commit` 提交信息（包括 Conventional Commits 的描述部分，例如 `ci(release): 新增 Telegram 频道发布与失败通知`）**必须使用简体中文**，禁止使用英文描述。
- 本仓库的 GitHub Release 更新日志、Telegram 频道发版通知文案及手动编写的更新日志，均**必须使用简体中文**输出（代码标识符、版本号、命令或专有名词除外）。
- 每次发布新版本前，应同步在 `app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 的 `APP_CHANGELOG` 中补充对应版本的简体中文更新日志条目。
- 每次发布新版本时，必须同步更新 `README.md`（包括顶部版本徽章、功能清单/特性说明、技术栈 Schema 版本及项目结构等与本版本相关的改动），并严格遵守下方「文档与提交用语规范」。

## 文档与提交用语规范

- 仅针对**仓库公开文档与对外发版文案**（包括 `git commit` 提交信息、`README.md`、GitHub Release 更新日志及 Telegram 频道发版通知）要求保持中性、技术化表达：站点统一简称为 `123` 与 `LTX`，人物统一称为「创作者」，条目代码称为「编号」，多版本表述采用「主线版 / 特别版 / LTX」等中性区分，禁止出现敏感词汇、原始域名后缀或特定内容分类用语。
- **例外**：应用内更新日志（`app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 的 `APP_CHANGELOG`）仅在 App 内展示，**无需做中性化/替换处理**，可直接使用贴合实际功能与界面的自然表述。
- 调整文档或文案措辞时，对外提交信息与更新日志仅客观陈述变更本身（如 `更新 README`），不得在提交记录中体现字词替换或改写过程。

## Git 账号隔离与推送边界

- 本仓库提交作者必须保持为 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，严禁混用全局其他账号。
- 仅向 `origin`（`https://github.com/daweishimisi11/123.git`）推送分支或标签

## 应用锁与弹窗层级开发规范

- **统一使用受应用锁保护的弹窗/浮层组件**：业务代码中新增弹窗、对话框、底部抽屉、下拉菜单或悬浮层时，必须使用 `app/src/main/java/com/av123/video/ui/components/AppModalOverlays.kt` 提供的 `AppDialog`、`AppAlertDialog`、`AppModalBottomSheet`、`AppDropdownMenu`、`AppPopup`，禁止直接调用 `androidx.compose.ui.window.Dialog`、`androidx.compose.ui.window.Popup` 或 Material3 原生 `AlertDialog`、`ModalBottomSheet`、`DropdownMenu`。
- **保持单 Activity 架构与可控渲染层**：业务界面统一承载在 `MainActivity` 根部 `AppLockGate` 内；禁止绕开 `AppLockGate` 新增独立业务 `Activity`，禁止将播放器改回带 `zOrderOnTop` 的 `SurfaceView`（须保持 `texture_view`），确保 `AppLockDialog` 锁屏窗口与 `FLAG_SECURE` 同步覆盖所有界面。
- **独立媒体组件须联动 `LocalAppLockState`**：若组件内部持有独立 `ExoPlayer` 或画中画准入判断，必须读取 `LocalAppLockState.current`，在锁定或待重锁期间暂停播放并禁止进入画中画，解锁后再按需恢复。
- **自查无裸调用残留**：新增或重构弹窗类 UI 后，运行 `git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`，确认除 `AppLockGate.kt` 与 `AppModalOverlays.kt` 外无原生调用残留。
