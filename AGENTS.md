# 仓库协作与提交规范

## 提交信息与发版日志语言

- 本仓库所有 `git commit` 提交信息（包括 Conventional Commits 的描述部分，例如 `ci(release): 新增 Telegram 频道发布与失败通知`）**必须使用简体中文**，禁止使用英文描述。
- 本仓库的 GitHub Release 更新日志、Telegram 频道发版通知文案及手动编写的更新日志，均**必须使用简体中文**输出（代码标识符、版本号、命令或专有名词除外）。
- 每次发布新版本前，应同步在 `app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 的 `APP_CHANGELOG` 中补充对应版本的简体中文更新日志条目。
- 每次发布新版本时，必须同步更新 `README.md`（包括顶部版本徽章、功能清单/特性说明、技术栈 Schema 版本及项目结构等与本版本相关的改动），并严格遵守下方「文档与提交用语规范」。

## 提交拆分与原子性规范

- **一笔提交只做一件事（原子提交）**：同一对话中若涉及多个不同目的的改动（如不同功能、互不相关的 Bug 修复、UI/图标微调、重构拆分、文档或配置更新），**必须按独立目的拆分为多笔 `git commit`**，禁止打包进同一提交，也避免在 scope 中堆积多个无关模块（如 `fix(a,b,c): ...`）。
- **精确暂存与克制分片**：提交前先用 `git status` 与 `git diff` 梳理全部变更并规划提交分组；**禁止直接 `git add -A` / `git add .`**，应优先按文件路径精确暂存。跨模块或可独立回滚的不同目的改动应分开提交；同一文件内若仅包含强相关或低风险小微调（如顺手修正的 1~2 行文案、间距或格式），可直接并入同笔提交并在正文简述，避免非必要的 `git apply --cached` 手工 hunk 分片（仅当同文件确实混杂两个需要单独回滚的独立逻辑时，交互环境用 `git add -p`，非交互环境用 `git apply --cached`）。
- **提交顺序与可读性**：存在依赖关系时按「前置重构 / 结构拆分 → 数据层 / 核心逻辑 → UI 接入 → 测试 / 文档收尾」顺序提交；每笔提交应有清晰单一的标题（必要时在 body 补充原因与验证范围），方便审阅、定位与单独回滚。
- **边界与校验**：同一目的的强耦合改动（如某功能及其配套单测、字符串资源、迁移文件）归入同一笔提交；每笔代码提交应尽量保持逻辑完整、可独立编译/回滚，**无需每笔提交单独跑校验**，统一在所有改动完成后再按需执行校验（纯文档/配置改动免跑 Gradle）。
- **完成即本地原子提交（默认不推送）**：每完成一个独立功能或问题修复后，**直接按精确文件路径执行本地 `git commit`**，不再停下来询问「是否需要提交」；若同一对话包含多个独立问题/任务，应每完成一个就立即提交一笔，再开始下一个，不必每个问题都单独跑校验。默认**仅做本地 `commit`，不自动 `git push` 或打标签**，提交后在回复末尾简短列出 commit hash、提交标题与「未推送」。以下情况暂不自动提交：
  - 用户明确要求先不提交，或仍处于方案/原型探索阶段；
  - 改动仍是半成品，或需用户真机确认效果后才定型；
  - 本次改动触及的文件中已混杂其他无关的未提交修改（此时应停下说明冲突范围，避免误提）。

## 文档与提交用语规范

- 仅针对**仓库公开文档与对外发版文案**（包括 `git commit` 提交信息、`README.md`、GitHub Release 更新日志及 Telegram 频道发版通知）要求保持中性、技术化表达：站点统一简称为 `123` 与 `LTX`，人物统一称为「创作者」，条目代码称为「编号」，多版本表述采用「主线版 / 特别版 / LTX」等中性区分，禁止出现敏感词汇、原始域名后缀或特定内容分类用语。
- **例外**：应用内更新日志（`app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 的 `APP_CHANGELOG`）仅在 App 内展示，**无需做中性化/替换处理**，可直接使用贴合实际功能与界面的自然表述。
- 调整文档或文案措辞时，对外提交信息与更新日志仅客观陈述变更本身（如 `更新 README`），不得在提交记录中体现字词替换或改写过程。

## Git 账号隔离与推送边界

- 本仓库提交作者必须保持为 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，严禁混用全局其他账号。
- 仅向 `origin`（`https://github.com/daweishimisi11/123.git`）推送分支或标签

## 文档分类与存放规范

- **禁止将报告、计划或设计文档散落放在 `docs/` 根目录**（`docs/` 根目录仅保留 `README.md` 与 `app-icon.svg` 等全局静态资源）。
- 后续新建或沉淀文档时，必须按**文档类型 + 对应版本/阶段**放入以下子目录（目录与文件名遵守「文档与提交用语规范」，不得包含敏感词）：
  - `docs/designs/<version>-<topic>/`：站点接入技术调研、脱敏样本与功能设计方案（如 `docs/designs/v1.0-ltx/`、`docs/designs/v1.5.3-actress-tpdb/`）。
  - `docs/plans/<version>-<topic>/`：阶段性改造、功能实现或重构实施计划包（如 `docs/plans/v1.7.1-refactor/`）。
  - `docs/audits/<version>-<topic>/`：版本改动审阅、深度代码审计、大文件拆分评审等报告（如 `docs/audits/v1.7.2-review/`、`docs/audits/v1.8.1-deep-audit/`）。
  - `docs/baselines/<version>/`：冷启动、内存、体积等性能与基准测试基线记录（如 `docs/baselines/v0.1/`）。
  - `docs/release/`：持续维护的发版检查、冒烟与回滚清单等长期运维文档。
- 若移动或归档既有文档，需同步检查并更新 `README.md`、代码注释及文档内部交叉引用链接。

## 应用锁与弹窗层级开发规范

- **统一使用受应用锁保护的弹窗/浮层组件**：业务代码中新增弹窗、对话框、底部抽屉、下拉菜单或悬浮层时，必须使用 `app/src/main/java/com/av123/video/ui/components/AppModalOverlays.kt` 提供的 `AppDialog`、`AppAlertDialog`、`AppModalBottomSheet`、`AppDropdownMenu`、`AppPopup`，禁止直接调用 `androidx.compose.ui.window.Dialog`、`androidx.compose.ui.window.Popup` 或 Material3 原生 `AlertDialog`、`ModalBottomSheet`、`DropdownMenu`。
- **保持单 Activity 架构与可控渲染层**：业务界面统一承载在 `MainActivity` 根部 `AppLockGate` 内；禁止绕开 `AppLockGate` 新增独立业务 `Activity`，禁止将播放器改回带 `zOrderOnTop` 的 `SurfaceView`（须保持 `texture_view`），确保 `AppLockDialog` 锁屏窗口与 `FLAG_SECURE` 同步覆盖所有界面。
- **独立媒体组件须联动 `LocalAppLockState`**：若组件内部持有独立 `ExoPlayer` 或画中画准入判断，必须读取 `LocalAppLockState.current`，在锁定或待重锁期间暂停播放并禁止进入画中画，解锁后再按需恢复。
- **自查无裸调用残留**：新增或重构弹窗类 UI 后，运行 `git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`，确认除 `AppLockGate.kt` 与 `AppModalOverlays.kt` 外无原生调用残留。

## 大文件增量拆分规范

- **改代码时顺带评估拆分，先判后问、先问后拆**：当有**代码改动需求**（如新增功能、修复 Bug、接入新站点等）且触及体量偏大或结构复杂的文件时，AI 应先按下方多因素综合判定是否**真的值得**顺带拆分；**仅当综合判定值得拆时**，才向用户说明命中的判定因素、拟拆分范围与收益并提问确认，用户同意后再连带着一起拆。仅刚越过某个字节数（如 40 KiB）且无其他信号时，**不要硬拆，也不必反复提醒打扰**。
  - **多因素综合判定（体量仅作参考信号，职责混杂亦非唯一因素）**：
    1. **职责混杂**：是否把不同关注点硬揉在一起（如 UI、ViewModel/状态机、网络解析、纯算法或无关站点分支混居）；
    2. **变更热点与协作冲突**：是否属于高频改动文件，改一处常牵连无关区块或引发审阅/合并困难；
    3. **可测性与重组隔离**：纯逻辑是否被 UI/框架依赖裹住导致难以单测，或存在可隔离的 Compose 高频重组子树；
    4. **可读性与读写成本**：体量是否已明显影响单次阅读、定位和 diff（如约 60 KiB+ 或 1,500 行+，40 KiB 仅作早期筛查线而非硬限制；纯资源/图标/更新日志类文件除外）；
    5. **回归风险与收益比**：拆分是否会触及并发锁、生命周期或安全敏感边界（如核心缓存池、播放器主体、应用锁门禁），确保收益明显大于风险。
    - *参考结论*：命中 **2 项及以上**（或单一严重因素如「核心纯逻辑完全无法单测 / 高频热点持续膨胀」且风险可控）时，才建议向用户提议拆分；若仅体量略超 40 KiB 且职责内聚、改动低频，默认不拆。
  - **禁止无需求硬拆**：没有代码改动需求时，不要单纯“为了拆而拆”去主动重排核心播放、缓存、应用锁等大文件，避免无收益的回归风险与真机验证成本。
  - **控制边界与热修例外**：仅拆本次改动触及的局部职责，不借机全文件大改；遇到线上崩溃或发版前紧急热修时，优先最小改动止血，暂不顺带拆分。
  - **拆分与改行为分两笔提交**：用户同意顺带拆分后，必须拆分为两笔独立 `git commit`，严禁混在同一提交中：
    1. **第一笔 commit（纯机械拆分）**：仅做代码搬运、可见性调整与结构提取，保持公开签名与运行时行为 100% 不变，并通过对应范围的编译与测试验证（至少跑通 `:app:testDebugUnitTest`，涉及 UI/AndroidTest/Release 跨文件搬运时补跑 `:app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug`）；
    2. **第二笔 commit（功能或修复）**：在已拆出的独立模块或纯逻辑上实施本次需求/修复，并补充对应单元测试。
  - **拆分或大文件变更后同步更新文档**：每次完成大文件拆分或对已登记大文件进行较大幅度改动后，须同步更新 [大文件拆分最终实施方案](docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)：
    1. 已完成拆分的条目须从待办表中移出并单独归档至「已完成拆分归档」节（写明完成版本、commit、拆分后各文件体量/行数及验证范围），并在实测基线表更新最新体量与完成状态，避免后续改动重复排查；
    2. 若对尚未拆分的登记大文件做了较大增删导致行号/体量明显变化，或新增了需持续跟踪的大文件（仍沿用方案中的登记口径，不强制以 40 KiB 为硬限制），须同步刷新实测基线与对应待办条目行号。

## UI 审美与毛玻璃原则

- 设计与修改界面时应重视整体美感、层次与比例协调，合适的位置优先考虑毛玻璃等通透质感（结合实际视觉效果自由发挥，不拘泥于固定做法）。
- 同时注意控制渲染开销，避免无意义的持续重绘或大面积叠加高成本模糊效果，确保 120Hz 流畅体验。

## Debug 默认配置与真机调试经验

- **默认安全策略**：所有构建包（`debug` / `benchmark` / `release`）默认关闭防截屏（`DEFAULT_SECURE_SCREEN_ENABLED = false`），由用户在「设置 → 隐私与安全」中按需开启，便于真机调试、自动化截图与 release 冒烟测试；应用锁锁定/待重锁期间仍临时启用 `FLAG_SECURE`。应用锁默认关闭（`DEFAULT_APP_LOCK_ENABLED = false`）。若设备上曾持久化过 `secure_screen = true`，需在「设置 → 隐私与安全」中关闭或清数据后生效。
- **保留真机测试包及其数据**：测试结束后**禁止卸载** `debug`（`com.av123.video.glass.debug`）和 `benchmark`（`com.av123.video.glass.benchmark`）包，也禁止未经用户明确要求对其执行 `adb uninstall` / `pm clear`——包内已有应用数据（历史、缓存、订阅/站点状态等）用于后续真机复测，卸载或清数据会退回空白新装 App、丧失真实测试场景。
  - 运行仪器测试时**必须**指定模块前缀（如 `:app:connectedDebugAndroidTest`，避免顺带触发 `:benchmark:connectedDebugAndroidTest`），并**必须**附带 `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`，防止 AGP 在测试结束后自动连带卸载已安装的被测包并清空数据。
  - 若测试后需清理无桌面图标的测试辅助包，只允许单独卸载 `*.test`（如 `adb uninstall com.av123.video.glass.debug.test`），保留主包 `debug` 与 `benchmark` 不动。
- **Windows PowerShell 5.1 + ADB 常用技巧**：
  - `adb` 守护进程偶发重连时，命令前先执行 `adb start-server; adb wait-for-device`。
  - 截屏请使用 `adb shell screencap -p /sdcard/x.png` 后 `adb pull`，**禁止**使用 PowerShell `>` 重定向（会损坏 PNG 二进制字节）。
  - 截屏若仅约 20KB（纯黑/锁屏）先检查屏幕是否熄灭；读取 `uiautomator dump` XML 时必须加 `-Encoding UTF8`，否则中文属性乱码导致匹配不到控件坐标。
  - 快速切换深浅色复测可使用 `adb shell cmd uimode night yes` / `no`；排查 44dp 小按钮边缘伪影时可用 PowerShell `System.Drawing.Bitmap.Clone` 裁切放大特写核验。
  - 异常排查优先同时查看 `dumpsys window | Select-String mCurrentFocus` 与 `logcat -b crash -d -t 50`。
- **Gradle 单测退出码 5（Windows）**：常驻 Gradle Daemon 偶发触发测试执行器 `finished with non-zero exit value 5` / `管道正在被关闭`，执行 `.\gradlew.bat --stop` 或改加 `--no-daemon` 即可恢复；保存完整日志排查时用 `cmd /c "... > log 2>&1"` 避免 PowerShell 混淆 stderr。
- **Compose / Haze 2.3.0 常见踩坑备忘**：
  - `GlassStyleScope` 运行时校验范围：`whitePoint` 与 `contrast` 为 **`-1f..1f`** 有符号偏移（0f 为中性），`edgeOutline.topAndBottomStrength` 为 **`0f..1f`**；`HazeProgressive.verticalGradient` 在 2.3.0 已无 `preferPerformance` 参数。
  - 深色 OLED 模式下，即使低透明度 `edgeOutline` + `rimHighlight` + `specularIntensity` + `SurfaceProfile.Squircle`，仍会在圆形按钮的 12/3/6/9 点切点产生四段断开白线；静止态玻璃样式应显式清零（`edgeOutline(Color.Transparent, 0.dp, 0f)`、`rimHighlight(0f, 0.dp, 0f)`、`specularIntensity(0f)`）并对圆角/圆形组件使用 `SurfaceProfile.Circle`。
  - 使用 `FloatingGlassHeader` 搭配 `PullToRefreshBox` 时，除内容区 `topInset` 外须同步给 `PullToRefreshDefaults.Indicator` 加 `.padding(top = headerBarHeight)`，防止刷新圆圈被顶栏遮挡。
  - `NavHost` 的 `composable { ... }` 构建闭包仅执行一次：向其传入会变化的导航状态时须用 `rememberUpdatedState` 传递 `State<T>` 并在闭包内读取 `.value`，避免状态过期。
  - 主窗口内嵌 `AppDropdownMenu` / `AppPopup` 必须通过 `parentLayoutCoordinates?.boundsInRoot()` 测量父容器边界，且调用处须将触发按钮与菜单包在同一 `Box` 中（禁止裸放在 `Row` / `TopAppBar.actions` 内）。
  - 切换期不要对含 `hazeSource` / `hazeGlass` 的页面手写 `layer.record` 缓存跳过 `drawContent()`，易导致首帧/过渡白屏；淡入淡出切换时应保持退场页 `alpha = 1f` 置于底层、进场页覆盖其上从 `0f → 1f` 渐显，避免亮度凹陷透出底色。
