# 仓库协作与提交规范

## 提交语言与发版同步

- 所有 `git commit` 信息（含 Conventional Commits 描述）、GitHub Release 日志、Telegram 发版通知及手动更新日志**必须使用简体中文**（标识符、版本号、命令、专有名词除外）。
- 发版前必须同步更新：
  - `app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 的 `APP_CHANGELOG`（简体中文条目，仅 App 内展示，无需中性化）；
  - `README.md`（顶部版本徽章、特性说明、Schema 版本、项目结构等）。

## 原子提交与默认本地提交

- **一笔提交只做一件事**：按独立目的拆分为多笔 `git commit`，禁止打包无关改动或堆积无关 scope（如 `fix(a,b,c): ...`）；强耦合改动（功能 + 单测 + 字符串资源/迁移）归入同一笔。
- **精确暂存**：提交前先看 `git status` 与 `git diff`；禁止 `git add -A` / `git add .`，按文件路径精确暂存。仅在同一文件混杂需单独回滚的独立逻辑时再按 hunk 分片（`git add -p` / `git apply --cached`）；低风险小微调可并入同笔提交并在正文简述。
- **提交顺序与校验**：有依赖时按「前置重构/拆分 → 数据/核心逻辑 → UI 接入 → 测试/文档」提交；无需每笔单独跑校验，全部改动完成后按 `.agents/skills/android-ci-release/SKILL.md` 选择最小必要校验（纯文档/配置免跑 Gradle）。
- **完成即本地提交，默认不推送**：每完成一个独立功能或修复直接本地 `git commit`，不自动 `git push` 或打标签；回复末尾列出 commit hash、标题与「未推送」。以下情况暂不自动提交：用户明确要求暂不提交或仍在探索阶段；半成品或待真机确认；触及文件已混杂其他无关未提交修改（先说明冲突范围）。

## 公开文档与提交用语

- 对外文案（`git commit`、`README.md`、GitHub Release、Telegram 通知）须保持中性、技术化：站点简称 `123` / `LTX`，人物称「创作者」，条目代码称「编号」，多版本称「主线版 / 特别版 / LTX」，禁止敏感词、原始域名后缀或特定分类用语。
- 调整措辞时仅客观陈述变更本身（如 `更新 README`），不在提交记录中体现字词替换过程。

## Git 身份与推送边界

- 作者必须保持 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，严禁混用其他账号。
- 仅向 `origin`（`https://github.com/daweishimisi11/123.git`）推送分支或标签。

## 文档分类与存放

- 禁止将报告、计划或设计文档散落放在 `docs/` 根目录（仅保留 `README.md`、`app-icon.svg` 等全局静态资源）。
- 按类型放入：`docs/designs/<version>-<topic>/`（调研/设计）、`docs/plans/<version>-<topic>/`（实施计划）、`docs/audits/<version>-<topic>/`（审阅/审计/拆分评审）、`docs/baselines/<version>/`（性能基线）、`docs/release/`（长期发版运维清单）。目录与文件名遵守公开用语规范；移动既有文档须同步更新交叉引用。

## 应用锁与弹窗层级红线

- **受保护浮层组件**：业务弹窗/对话框/底部抽屉/下拉菜单/悬浮层必须使用 `app/src/main/java/com/av123/video/ui/components/AppModalOverlays.kt`（`AppDialog`、`AppAlertDialog`、`AppModalBottomSheet`、`AppDropdownMenu`、`AppPopup`），禁止直接调用 Compose/Material3 原生 `Dialog`、`Popup`、`AlertDialog`、`ModalBottomSheet`、`DropdownMenu`。
- **单 Activity 与渲染层**：业务界面统一在 `MainActivity` 根部 `AppLockGate` 内；禁止新增独立业务 `Activity`，播放器保持 `texture_view`（禁止 `zOrderOnTop` 的 `SurfaceView`）。
- **独立媒体组件**：持有独立 `ExoPlayer` 或画中画准入判断时，须读取 `LocalAppLockState.current`，锁定/待重锁期间暂停播放并禁止 PiP。
- **改动后自查**：运行 `git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`，除 `AppLockGate.kt` 与 `AppModalOverlays.kt` 外须无残留。

## 大文件增量拆分

- **禁止无需求硬拆，先判后问、先问后拆**：仅当有代码改动需求且触及大文件时，综合评估 5 项因素——职责混杂、变更热点、可测性/重组隔离、可读性（约 60 KiB+ / 1,500 行+，40 KiB 仅作早期筛查线）、回归风险与收益比；命中 2 项及以上（或单一严重因素且风险可控）才向用户提议拆分，同意后再拆。紧急热修暂不顺带拆分，仅拆本次触及的局部职责。
- **拆分与改行为分两笔提交**：第 1 笔为纯机械拆分（签名与行为 100% 不变，至少通过 `:app:testDebugUnitTest`，跨文件搬运 UI/AndroidTest/Release 时补跑 `:app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug`）；第 2 笔再实施功能/修复并补单测。
- **同步文档**：拆分或大幅改动已登记大文件后，同步更新 [大文件拆分最终实施方案](docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)（归档已完成项、刷新基线体量与行号）。

## UI 与 Haze 液态玻璃

- 界面注重层次与通透质感（优先合适位置的毛玻璃），同时避免无意义重绘和大面积高成本模糊，保障 120Hz 流畅体验。
- 所有 Haze 2.3.0 样式契约、深色 OLED 防伪影、容器合并、动画/状态读取与已知踩坑备忘统一见 `.agents/skills/haze-glass-guide/SKILL.md`。

## Debug 默认策略与真机测试包保护

- **默认安全策略**：所有构建包（`debug` / `benchmark` / `release`）默认 `DEFAULT_SECURE_SCREEN_ENABLED = false`、`DEFAULT_APP_LOCK_ENABLED = false`（应用锁锁定/待重锁期间仍临时启用 `FLAG_SECURE`）；若设备曾持久化 `secure_screen = true`，需在「设置 → 隐私与安全」关闭或清数据后生效。
- **禁止卸载/清数据**：测试结束后严禁卸载或 `pm clear` `com.av123.video.glass.debug` 与 `com.av123.video.glass.benchmark`（保留真实测试数据）。运行仪器测试必须指定模块前缀并附带 `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`（如 `:app:connectedDebugAndroidTest`）；如需清理辅助包，仅允许卸载 `*.test`。
- Windows Gradle 退出码 5 与 PowerShell/ADB 调试技巧见 `.agents/skills/android-ci-release/SKILL.md` 第 4 节。
