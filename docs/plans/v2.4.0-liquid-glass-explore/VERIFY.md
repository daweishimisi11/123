# 独立测试子代理验证记录（VERIFY）

> 由**对话内独立测试子代理**填写（每批实现完成后派发，全新上下文；只验证不改业务代码）。
> 每个批次一节；主代理只在 `PROGRESS.md` 引用本文件结论与路径，不重复粘贴大段日志。
> 结论只用 `PASS` / `FAIL` / `BLOCKED` / `NOT COVERED`；FAIL 必须附证据与复现步骤。

## 通用记录格式

- 批次 / 日期：
- 验证 commit / diff 范围（`git log --oneline <base>..HEAD`、`git diff --stat`）：
- 真机与包名：`b67bb66c` / `com.av123.video.debug`
- 环境与设备恢复状态（测试结束）：
- 证据目录（截图/日志/`gfxinfo` 文本）：建议 `docs/plans/v2.4.0-liquid-glass-explore/shots/batchN/` 或写明仓库相对路径：

---

## 第 1 批（S1）验证

- 状态：PASS（独立测试子代理复核完成，2026-12-26）
- 验证人/方式：独立测试子代理，仅只读检查 + 真机实测 + 安装调试包，未改任何业务代码、未 git commit/push、未运行 connectedAndroidTest/am instrument、未卸载或清数据。
- 验证 commit / diff 范围：
  - `git rev-parse HEAD` = `39a2d701269e59effc04b4e486efedc3bbbc7b05`（与给定实现 commit 一致）。
  - `git log --oneline 0630ff1..HEAD` 仅 1 条：`39a2d70 fix(player): 对齐 material3 版本修复播放控制层崩溃`。
  - `git diff --stat 0630ff1..HEAD` 恰为 4 个文件（27 insertions / 9 deletions），与主代理声称完全一致：`gradle/libs.versions.toml`、`app/build.gradle.kts`、`app/src/main/java/com/av123/video/ui/components/player/PlayerControlComponents.kt`、`app/src/main/java/com/av123/video/ui/screens/detail/DetailOfflineSheet.kt`。
  - 代码审阅：仅新增 `material3 = "1.5.0"` 与 dependencies constraints（覆盖 BOM 1.4.0），并将 `Slider` / `RangeSlider` 最小桥接到 1.5.0 的 `rememberSliderState` / `rememberRangeSliderState` 重载；未动玻璃样式/参数、未改业务交互逻辑。审阅证据：`git_diff_full.patch`。
- 真机与包名：`b67bb66c`（PKG110，Android 15，物理 1264×2780，560dpi，横屏逻辑坐标 2780×1264）/ `com.av123.video.debug`（1.2.0-debug，versionCode=2）。
- 编译/单测/安装（保留数据）：
  - 执行 `./gradlew.bat --offline :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest :app:installDebug`：`BUILD SUCCESSFUL`（57 tasks，主代理同 commit 已构建故多数 UP-TO-DATE；installDebug 输出 `Installed on 1 device`）。日志：`build_test_install.txt`。
  - 本地 JUnit XML 实测汇总：`app/build/test-results/testDebugUnitTest/TEST-*.xml` 共 **130 类 / 823 用例，0 failures / 0 errors / 0 skipped**。
  - 覆盖安装后 `lastUpdateTime` 变为 `2026-12-26 20:20:48`，`firstInstallTime` 仍为 `2026-12-26 00:44:02`（数据保留）；正式包 `com.av123.video`（2.3.1 / 78）与 `com.av123.video.expg`（2.2.2-exp.g / 76）版本与安装时间均未变。
  - 环境备注：Git Bash 调 POSIX `./gradlew` 时 stderr 首行出现环境性 `assertion "bc_ctl.arg_max >= LINE_MAX" failed`（超大环境变量触发 xargs 断言），Gradle 本身退出码为 0；改用 `./gradlew.bat` 后无该噪声。
- 证据目录（仓库相对路径）：`.workbuddy-ai/glass-audit/batch1/verify/`（下文截图/日志/XML 均位于该目录内）。
- 依赖解析（compile/runtime material3、androidTest）：
  - `./gradlew --offline :app:dependencyInsight --configuration debugCompileClasspath --dependency androidx.compose.material3:material3` → `androidx.compose.material3:material3:1.5.0` 与 `material3-android:1.5.0`（BOM 请求 1.4.0 被提升为 `1.4.0 -> 1.5.0`），日志 `dep_debugCompileClasspath.txt`。
  - `--configuration debugRuntimeClasspath` 同上，`material3` 与 `material3-android` 均为 **1.5.0**，日志 `dep_debugRuntimeClasspath.txt`。
  - `--configuration debugAndroidTestCompileClasspath` → `material3` 与 `material3-android` 均为 **1.5.0**，日志 `dep_debugAndroidTestCompileClasspath.txt`；另 `:app:compileDebugAndroidTestKotlin` 编译通过。
  - **实测与 PROGRESS 描述不一致处（非版本分裂）**：`debugAndroidTestRuntimeClasspath` 下无论 `--dependency androidx.compose.material3:material3`、`--dependency material3-android` 还是 `--dependency androidx.compose.material3:material3-android`，均返回 `No dependencies matching given input were found`（退出码 0）；完整树 `dependencies --configuration debugAndroidTestRuntimeClasspath`（692 行，文件 `deps_at_runtime_tree.txt`）中**不含任何 material3 / material3-android 节点**（该测试运行配置本身不带 material3，而非解析成了其他版本）。证据：`dep_debugAndroidTestRuntimeClasspath.txt`、`dep_debugAndroidTestRuntime_material3-android.txt`、`dep_at_runtime_m3_android_full.txt`。因此 PROGRESS 第 41 行「其直接解析的 `androidx.compose.material3:material3-android` 亦为 1.5.0」与实际输出不符，建议主代理更正该句表述；因 androidTestCompile 已为 1.5.0 且 androidTestRuntime 无 material3 参与，不存在 1.4.0/1.5.0 双端分裂风险。
- 播放（起播/暂停/拖动进度条）：
  - LTX 实测：在 LTX 首页点 `SDMU-472-L` 进详情点封面 `播放`，起播成功并正常出画面，时间推进至 `00:21`、`00:48 / 2:10:20`（XML 含 `SeekBar` 与 `暂停`/`画中画`/`全屏`），未遇 403、未崩溃；证据 `03_ltx_play_6s.png`、`04_ltx_tap_wake.xml`、`05_ltx_pause_A.xml`。
  - 123 实测（主链路）：首页切到 123 站（截图 `08_site123_home.png`），点热门 `FC2-PPV-5028578` 进详情点封面 `播放`（bounds 中心 636,664），2.5s 截图 `10_123_playing_controls.png` 显示已播至 `55:33 / 1:14:57`，白色圆点、粉色已播轨道、`720p`/静音/PiP/全屏按钮完整渲染，无 `NoSuchMethodError`。
  - 暂停：点击 XML 中 `暂停`（bounds `[46,911][123,988]`）→ `11_pause_A.xml` 与 3 秒后重新唤醒读取的 `11_pause_B` 时间均为 **`56:05`**（完全冻结），desc 变为 `播放`；截图 `11_pause_A.png` 可见 `▶ 56:05 / 1:14:57` 与圆点位置。
  - 恢复：点击 `播放`（中心 84,949）→ 3 秒后读到时间推进至 **`56:22`**（文件 `playback_controls_result.txt`）。
  - 拖动：在 `SeekBar` bounds `(0,823,1264,879)` 内从圆点估算位置 `(935,851)` `input swipe` 到 `(783,851)`（1000ms）→ 跳转至 **`49:09 / 1:14:57`**（`13_after_seek.xml` 文本 `49:09`；截图 `13_after_seek.png` 显示 `49:08` 及加载圈、粉色轨道与圆点同步移动）。
  - 附加验证（本批改动文件 `DetailOfflineSheet.kt`）：详情点 `离线` 打开「离线与缓存管理」底部弹层（玻璃弹层正常），选 `指定时间段缓存` 后 `rememberRangeSliderState` 渲染出两个 RangeSlider 滑块（SeekBar bounds `[35,2262][119,2416]` 与 `[1145,2262][1229,2416]`）及「时间段：00:00 — 1:14:57」，无崩溃；未点「开始离线缓存」，随后返回关闭弹层。证据 `14_offline_sheet.png`、`15_offline_range_picker.png`、`offline_rangeslider_result.txt`。
- PiP：
  - 在横屏全屏唤醒控制层后点击 `画中画`（desc 存在，bounds `[2547,65][2617,135]`）：第一次点击后控制层隐藏、未进入 pinned（播放继续、无崩溃）；唤醒后第二次点击立即成功进入系统 PiP。
  - 成功时 `dumpsys activity activities` 输出 `* Task{bb01426 #41459 ... com.av123.video.debug ... mode=pinned ...}`、`rootPinnedTask=Task=41459`，日志含 `mWindowingMode=pinned`、`mBounds=Rect(517, 2279 - 1208, 2668)`；截图 `21_pip_retry.png` 清晰显示桌面右下悬浮视频小窗（画面正常）。日志 `landscape_pip_result.txt`、`pip_retry_log.txt`。
  - 退出 PiP：执行 `am start -n com.av123.video.debug/com.av123.video.LauncherIconBerry` 拉回应用，任务恢复 `mode=fullscreen`，`mCurrentFocus` 与 `topResumedActivity` 均为 `com.av123.video.debug/com.av123.video.LauncherIconBerry`（`exit_pip_fs_result.txt`）。注：首次点击未生效现象已如实记录，二次点击即稳定成功，判 PiP 功能 PASS。
- 横竖屏 / 全屏进出：
  - 内嵌点 `全屏`（中心 1180,949）→ 进入横屏全屏（逻辑 2780×1264），截图 `16_fullscreen_portrait_or_land.png` 显示完整横屏控制层、`50:08 / 1:14:57`、粉色进度条与白色圆点，无崩溃。
  - 全屏内点 `退出全屏`（右侧按钮中心 2675,1163）→ 退出全屏并回竖屏内嵌（截图 `22_back_inline_portrait.png` 为 1264×2780 竖屏详情+内嵌播放器；本次未出现残留横屏内嵌）。
  - 显式旋转：临时 `settings put system user_rotation 1` → 根布局 bounds `[0,0][2780,1264]`（`23_user_rotation1.png`），`user_rotation` 恢复 `0` 后回到 `[0,0][1264,2780]`；全程 `mCurrentFocus` / `topResumedActivity` 保持 `com.av123.video.debug`。
  - 旋转恢复后再点画面唤醒控制层，`25_post_rotation_controls.xml` 含 `暂停`/`全屏`/`画中画` 与 SeekBar `(0,823,1264,879)`，确认旋转重组后 Slider 渲染正常。
- `logcat -b crash` 新 `NoSuchMethodError`：
  - 测试前完整备份 crash 缓冲到 `logcat_crash_before.txt`（原本即 0 行），随后 `logcat -b crash -c` 清基线（时间记录 `crash_clear_time.txt`）。
  - 全部测试结束后导出 `logcat -b crash -d`：`logcat_crash_final.txt` 为 **0 行**（无新 crash，更无 `NoSuchMethodError`）。
  - 主缓冲尾部 8000 行（`logcat_main_tail8k.txt`）grep `NoSuchMethodError|FATAL EXCEPTION` 命中 **0** 条（`fatal_or_nsm_matches.txt` 为空）。
  - 覆盖安装后应用进程 PID 始终为 **`497`**（从 20:23 首次记录到 20:32 收尾检查未变），证明整个实测过程无进程重启/崩溃。
- 是否仍因崩溃切回后台浏览器页面：否。每次导航、起播、暂停、拖动、旋转、进出全屏、PiP 进出后的 `mCurrentFocus` / `topResumedActivity` 检查均为 `com.av123.video.debug/com.av123.video.LauncherIconBerry`（仅进入 PiP 后系统标准行为使 `topResumedActivity` 暂时落在底层 Launcher，任务本身处于 `mode=pinned` 悬浮播放）。全程未出现 Via 或任何浏览器成为焦点。
- 基础回归（首页/我的/搜索/收藏）：
  - 首页：LTX 首页卡片与底栏正常（`28_home_restored_ltx.png`、`29_reg_home.xml`）；123 首页卡片与底栏正常（`08_site123_home.png`）。
  - 我的：底部「我的」页正常显示历史 142 / 关注 107 / 收藏 129 与「我的收藏夹」（`30_reg_mine.png`、`30_reg_mine.xml`）。
  - 收藏：点击「收藏」进入「我的收藏(129)」，显示「全部视频 129 个视频」「未分组 38 个视频」及 4 个收藏夹（`31_reg_favorites.png`）。
  - 搜索：顶部 `搜索` 图标进入搜索页，EditText 输入 `abp` 并点搜索按钮后成功提交并出结果，页面顶部文本为 **`“abp” 的搜索结果（985）`**（结果含 `ABP-198`、`ABP-503` 等，证据 `38_search_results_985.png` 与 `final_home_ui.xml`）。注意：执行 `abp` 搜索会自动把 `active_site_id` 切到 `123av`（搜索后读 pb 确认），测后已手动点击顶部 `LTX` 胶囊恢复并确认 pb 为 `ltxjav`。基础回归全程无新增崩溃。
- 玻璃观感硬约束（README §1.1）：**不适用（未改玻璃样式）**。diff 未触及任何玻璃层/光学参数；实测中 ULTRA 底栏抬起透镜（`01_launch_home.png`、`28_home_restored_ltx.png`）与「离线与缓存管理」毛玻璃底部弹层（`15_offline_range_picker.png`）均保持通透、模糊与玻璃质感，未发现“更实/更模糊/更淡/折射减弱”的削弱现象。
- 逐项判定表：

| 项 | 结果 | 证据（命令/日志/截图路径） | 备注 |
|---|---|---|---|
| 依赖版本一致 | PASS | `dependencyInsight --offline`（日志 `dep_debugCompileClasspath.txt`、`dep_debugRuntimeClasspath.txt`、`dep_debugAndroidTestCompileClasspath.txt`、`deps_at_runtime_tree.txt`）；`build_test_install.txt` | compile/runtime/androidTestCompile 的 material3 与 material3-android 均为 1.5.0；**更正**：androidTestRuntime 配置本身不含 material3/material3-android（`--dependency material3-android` 也是 No dependencies matching），与 PROGRESS 第 41 行描述不符，但不构成版本分裂 |
| 播放与进度条 | PASS | `10_123_playing_controls.png`（55:33 起播+轨道圆点）、`11_pause_A.png`/`11_pause_A.xml`（56:05 冻结 3s）、`12_resumed.png`（恢复推进至 56:22）、`13_after_seek.png`/`13_after_seek.xml`（拖动跳至 49:09）、`playback_controls_result.txt`；LTX 起播 `04_ltx_tap_wake.xml`；RangeSlider `15_offline_range_picker.png` | LTX 与 123 均正常起播；暂停/恢复/拖动全通过；附加离线区间滑块渲染通过 |
| PiP/旋转/全屏 | PASS | `mode=pinned` 与 `rootPinnedTask`（`pip_retry_log.txt`）、悬浮小窗 `21_pip_retry.png`、横屏全屏控制层 `16_fullscreen_portrait_or_land.png`、回竖屏内嵌 `22_back_inline_portrait.png`、`user_rotation` 1/0 测试 `user_rotation_test.txt` 与 `23_user_rotation1.png`、`25_post_rotation_controls.xml` | PiP 第一次点击未生效（仅隐藏控制层），唤醒后第二次点击成功进入 pinned，退出回应用正常；横竖屏与全屏进出均无异常 |
| crash 日志 | PASS | `logcat_crash_before.txt`（0 行）→ 清缓冲 → `logcat_crash_final.txt`（0 行）；`fatal_or_nsm_matches.txt`（0 条）；`final_device_state.txt` | 无新 `NoSuchMethodError` / `FATAL EXCEPTION`；PID 全程保持 497；`mCurrentFocus`/`topResumedActivity` 始终为 debug 包，未切回 Via/浏览器 |
| 基础回归 | PASS | 首页 `28_home_restored_ltx.png`；我的 `30_reg_mine.png`；收藏 `31_reg_favorites.png`（我的收藏 129）；搜索 `38_search_results_985.png` 与 `final_home_ui.xml`（`“abp” 的搜索结果（985）`） | 搜索 `abp` 会把站点自动切到 `123av`，测后已切回 `LTX` 并读 pb 复核为 `ltxjav` |

- FAIL 项与复现：无 FAIL 项。两条非阻塞偏差如实记录：① `debugAndroidTestRuntimeClasspath` 实际不含 material3（非 PROGRESS 所述的 1.5.0 直接解析），属交接文档表述误差，无版本冲突；② 横屏全屏首次点 `画中画` 仅隐藏控制层未进 PiP，唤醒后第二次点击成功，原因未深入定位（非崩溃），不影响 PiP 功能通过结论。
- 未覆盖 / 阻塞：无测试阻塞项（截图均正常非全黑，未开应用锁）。已知范围外未实施项：README S1 方案第 5 点「CI/Gradle 依赖一致性校验任务」按主代理交接说明保持最小改动未加入本批，留作后续可选加固。`RangeSlider` 仅验证渲染与滑块节点生成，未启动真实分段下载以避免改动用户缓存。
- 设备恢复状态（测试结束实测，记录于 `final_device_state.txt` 与收尾 pb 读取输出）：
  - 应用偏好 DataStore（`files/datastore/app_settings.preferences_pb` 二进制直接核对）：`dark_mode=DARK`、`liquid_glass_mode=ULTRA`、`tab_animation_mode=SLIDE`、`active_site_id=ltxjav`（LTX）、`app_lock_enabled=false`（`08 00`）、`secure_screen=false`（`08 00`）。未改动其他原有常用设置；播放拖动/收藏查看未写入破坏性数据（仅「继续观看」进度自然推进，属正常播放行为；搜索提交未新增关键词，`abp` 原本就在历史首位）。注意点：搜索 `abp` 一度自动把站点切到 `123av`，最终已显式恢复为 `ltxjav`。
  - 系统设置：`cmd uimode night` = `Night mode: no`、`user_rotation=0`、`accelerometer_rotation=0`、`animator_duration_scale=1`、`stay_on_while_plugged_in`（global）= `0`。
  - 前台与包状态：应用在前台首页（`mCurrentFocus` 与 `topResumedActivity` 均为 `com.av123.video.debug/com.av123.video.LauncherIconBerry`），debug 进程 PID=497 无重启；`com.av123.video`（2.3.1/78）与 `com.av123.video.expg`（2.2.2-exp.g/76）未动，debug 包数据保留。
  - 临时文件清理：本代理推送到 `/sdcard/verify_uia.xml` 与 `/data/local/tmp/vf.xml` 的临时 XML 均已删除（ls 复核不存在）；设备 `/sdcard` 上历史遗留的其他测试文件非本代理产物，未擅自删动。Git 工作区除主代理既有的 `PROGRESS.md` 未提交更新外，本代理仅修改了 `VERIFY.md` 本小节。

---

## 第 2 批（视觉整改）验证

- 状态：**FAIL**（1 项验收未达标：M7 多列筛选菜单右侧仍留大片空白；其余 M1/M2/M5/M6/L1/L3/N1 及 M7 其余子项 PASS；全程无崩溃、无用户数据破坏）
- 验证人/方式：独立测试子代理（全新上下文，2026-12-26）；只读代码审阅 + 独立重跑构建/单测/lint + 独立 `installDebug`（保留数据）+ 真机独立实测（深/浅 ULTRA、深色 STANDARD，123/LTX 站点）+ 对照主代理 before/after 与裁切证据；未改业务代码、未 git commit/push、未运行 connectedAndroidTest/am instrument、未卸载/清数据。
- 验证 commit / diff 范围：
  - `git rev-parse HEAD` = `bb52ac9499cf05b078cd0aa873da29cfc3fb88a3`；`git log --oneline 39a2d70..HEAD` 恰 7 笔：`a17f1bf`、`44a749b`、`c25f645`、`6c6ecfe`、`854e7ba`、`d994f3b`、`bb52ac9`，作者均为 `daweishimisi11`、提交信息为简体中文、未 push（存档 `verify/commits.txt`）。
  - `git diff --stat 39a2d70..HEAD` 恰 11 文件（356 insertions / 199 deletions），与主代理声称完全一致：`AppModalOverlays.kt`、`GroupSortSheet.kt`、`SiteSwitcherPill.kt`、`FloatingGlassDock.kt`、`ChannelFilterComponents.kt`、`ChannelVideoComponents.kt`、`DetailScreen.kt`、`FavoritesSheets.kt`、`FollowedScreen.kt`、`SearchScreen.kt`、`GlassStyles.kt`（存档 `verify/diff_stat.txt`、`verify/full_diff.patch`）。
  - 工作区业务代码干净：`git status --short` 仅 `docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md` 与 `VERIFY.md`（交接文档），与主代理交接说明一致；`.workbuddy-ai/` 为忽略目录，未污染工作区。
- 真机与包名：`b67bb66c`（Android 15，1264×2780，560dpi）/ `com.av123.video.debug`（1.2.0-debug，versionCode=2）。
- 证据目录（仓库相对路径）：独立证据 `.workbuddy-ai/glass-audit/batch2/verify/`（`shots/` 独立真机截图 103 张、`measurements.txt` 像素/尺寸量化、`gradle_build.log`、`gradle_rerun_tests2.log`、`install_debug.log`、`crash_baseline.txt`/`crash_final.txt`、`pb_*.bin`、`full_diff.patch`、`vui.py`/`pngutil.py` 辅助脚本）；主代理证据复用/抽查 `.workbuddy-ai/glass-audit/batch2/{before,after,crops,logs}/`。
- 逐项判定表（含「玻璃观感未削弱」改前/改后证据）：

| 项 | 结果 | 关键验证点 | 改前/改后证据路径 |
|---|---|---|---|
| M1 | PASS | 代码审阅：`FloatingGlassDock.kt:561-610` 内层 `ClipOp.Intersect` 裁剪中，ULTRA `lensContentGlassStyle` 层（offset/clip/`graphicsLayer alpha = lift×0.65`/`hazeGlass(lensContentGlassStyle)` 原样）仅移到 `DockItemsRow` 之前；`GlassStyles.lensContentStyle` ULTRA 参数未改（折射 0.36、blur 1dp、detail 0.42、色散 0.10、whitePoint 0.08/0.02；`git diff` 未触及该函数）。真机深/浅 ULTRA 按压/拖动/切页：透镜内图标/文字恢复清晰 primary 粉，未再被灰粉冲淡；透镜背景折射/色散区域与改前同场景一致。 | 主代理同场景 A/B 裁切：`crops/before_61_ab_dock_press_dark_ultra.png` vs `crops/after_65_ab_dock_press_dark_ultra.png`、`crops/before_66_ab_dock_press_light_ultra.png` vs `crops/after_61_ab_dock_press_light_ultra.png`（已逐张查看）；独立复测：`verify/shots/03_dock_press_dark_ultra.png`（+`03_dock_crop.png`）、`04_dock_drag_dark_ultra.png`（+`04_dock_crop.png`）、`11_dock_press_light_ultra.png`（+`11_dock_crop.png`）、`12_dock_drag_light_ultra.png`（+`12_dock_crop.png`） |
| M2 | PASS | 代码审阅：diff 未改任何玻璃参数/未加遮罩；仅外层未选中标签 `onSurfaceVariant → onSurface` + 轻投影（深色黑 0.45/blur 3.5dp、浅色黑 0.24/blur 3dp、偏移 0.5dp），内层选中不变。真机深/浅 ULTRA 底栏未选中标签为高对比白/深色字，ULTRA 穿透保持（透镜内可见背景模糊内容）。 | 同上 M1 A/B 裁切 + 独立 `verify/shots/03_dock_press_dark_ultra.png`、`11_dock_press_light_ultra.png`、`60_home_dark_scrolled_top.png`；主代理 STANDARD 对照 `before/05_dock_press_home_dark_standard.png` vs `after/50_dock_press_home_dark_standard.png`（已抽查） |
| M5 | PASS（附 2 项非阻塞观察） | 123 分栏→热门 与 123 分栏→女演员索引深/浅色下 4 个等宽双行胶囊均完整可见、可点、无硬裁切（浅色：类型/年份/女演员/排序 + 身高/罩杯/年龄/排序；深色：热门 4 项；女演员深色见主代理 `after/29`）；`发布日期`/`视频数量` 完整显示不截断；类型/排序单列、年份多列下拉均锚定各自胶囊下方；选择年份 2024 / 罩杯 B 罩杯后胶囊高亮、列表过滤，重置按钮出现且点击后恢复默认（重置后排序回第一项「发布日期」、重置图标消失）。观察：①LTX 频道页为 5 维（版本类型/分类/片商/标签/排序），5 等分后标签省略为「版...」「MA...」「全部...」（见新发现问题）；②女演员页「罩杯」14+ 项超长菜单按既有 `AppDropdownMenu` 高度不足逻辑贴顶显示并覆盖筛选栏（非本批引入，见新发现问题）。 | 主代理对照：`before/30_channel_hot_dark_ultra.png` vs `after/26_channel_hot_dark_ultra.png`、`before/33_actress_index_dark.png` vs `after/29_actress_index_dark_ultra.png`、`before/45/48` vs `after/09/12`（已查看）；独立浅色：`verify/shots/30_channels_hot_light_ultra.png`（+`30_top.png`）、`31_filter_type_light.png`（+`31_top.png`）、`33_filter_year_light.png`（+`33_top.png`）、`34_filter_year_selected_light.png`、`35_filter_reset_light.png`、`36_actress_index_light_ultra.png`（+`36_top.png`）、`37_actress_cup_light.png`、`38_actress_cup_selected_light.png`、`39_actress_reset_light.png`；独立深色：`50_channels_hot_dark_ultra.png`、`65_actress_index_dark_ultra.png` 失败未取到（误入片商页，深色女演员以主代理 `after/29_actress_index_dark_ultra.png` 复核）、`66_top.png`（LTX 5 维截断现场） |
| M6 | PASS | 代码审阅：`GlassStyles.switcherPillStyle` ULTRA 背景 alpha 深 0.58/浅 0.74（与原值相同）、折射 0.40/0.32（≥0.18）、blur 14dp（≥12dp）、色散 0.08/0.05（≥0.04）、detail 0.48、新增 `contentNormalBlend` 0.28/0.20；STANDARD alpha 0.58/0.80（较原 0.68/0.84 更通透）、折射 0.24、blur 10dp。`SiteSwitcherPill` 高度 34→38dp、单槽 43dp、总宽 92dp（独立实测深色胶囊横向跨度 321px ≈ 91.7dp）；静止选中态 `primaryContainer` 玻璃胶囊（深 0.62/浅 0.78），抬起透镜透明化（深 0.08/浅 0.20）+ 外扩 4dp/果冻/橡皮筋/双层裁剪保留；未选中 `onSurface`+轻投影，内层抬起 `lerp(primary, onSurface, lift)` + 随 lift 渐显投影。真机首页深/浅 ULTRA 与深色 STANDARD 按压/拖拽/释放切站（123↔LTX）正常，文字高对比、无浅粉冲淡、无刺眼白边；滚动后胶囊内可见清晰模糊背景（比改前更通透）。分栏页/搜索页胶囊见主代理 `after/46-48`、`after/37-39` 与独立 `verify/shots/57_search_results_abp159_dark.png`。 | A/B 裁切：`crops/before_63/64_ab_pill_*_dark_ultra.png` vs `crops/after_67/68_ab_pill_*_dark_ultra.png`、`crops/before_67/68_ab_pill_*_light_ultra.png` vs `crops/after_62/63_ab_pill_*_light_ultra.png`（已查看）；滚动后内容 A/B：`before/60_ab_dark_ultra_scrolled.png` vs `after/64_ab_dark_ultra_scrolled.png`、`before/65_ab_light_ultra_scrolled.png` vs `after/60_ab_light_ultra_scrolled.png`（裁切 `verify/top_*_scrolled_*.png`，已查看）；独立：`verify/shots/02_home_check.png`、`18_home_light_scrolled_top.png`、`19_pill_press_light_ultra_top.png`、`20_pill_drag_light_ultra_top.png`、`21_pill_released_light_top.png`、`60-63_*_dark_*_top.png`、`70-72_*_standard*`（`71_dock_crop.png`、`72_top.png`） |
| M7 | **FAIL**（多列菜单宽度子项未达标；其余子项 PASS） | 通过部分：`GlassStyles.menuStyle`/`alertStyle` 全部参数未改（alpha 仍 0.78/0.84、0.80/0.86；blur 18/22dp；折射 0.20/0.18 等，`git diff` 未触及这两函数）；深色筛选下拉/收藏夹操作表文字轻投影生效、选中项 primary+SemiBold、`AppDropdownMenu`/`AppAlertDialog`/`AppModalBottomSheet` 玻璃容器加 0.5dp `outlineVariant alpha 0.18` 细边（`AppModalOverlays.kt:434-441/638-645/794-808`）；单列菜单按内容收缩到 min 128dp、padding 12dp、无大片空白；多列菜单外框宽 207dp（=2×104dp）符合清单。**FAIL 部分**：多列菜单内部列宽并未撑满 208dp——`AppDropdownMenu` 内部 `Column(width(IntrinsicSize.Max))` 使带 `weight(1f)` 的 Row 收缩到固有宽度（两列各约 67dp），导致玻璃菜单右侧仍留大片空白（浅色约 99dp/48%，深色约 94dp/46%；改前 264dp 空白约 135dp/51%，占比几乎未改善）。 | 单列：`before/31_filter_dropdown_type_dark.png` vs `after/27_filter_type_dark.png`、`before/46_filter_type_light.png` vs `after/10_filter_type_light.png`、独立 `verify/shots/31_top.png`；多列：`before/32_filter_dropdown_year_multi_dark.png` vs `after/28_filter_year_multi_dark.png`、`before/47` vs `after/11`、独立 `verify/shots/33_filter_year_light.png`（+`33_top.png`，实测菜单 x=320..1044，文字列 x=345../580..，末字止于约 698，右侧空白约 346px≈99dp）、`verify/shots/52_filter_year_dark.png`（+`52_top.png`，菜单 x=355..1080，文字止于约 750，空白约 330px≈94dp）；操作表：`before/38_favorites_folder_menu_dark.png` vs `after/33_favorites_folder_menu_dark.png`（裁切 `verify/before38_menu2.png`/`after33_menu2.png`，已查看）；量化见 `verify/measurements.txt` |
| L1 | PASS | 代码审阅：`GlassStyles.lensStyle` ULTRA 浅色背景 alpha 仍 0.18、折射 0.66/色散 0.20/blur 3dp 未改；仅浅色 `edgeOutline` 由透明改为 0.5dp `outlineVariant alpha 0.40`（strength 0.7）、specular 0.18→0.22、edgeShadow 0.14→0.18；深色分支逐项未改。真机浅色 ULTRA 按压透镜边界可辨、内部折射/通透与改前一致。 | A/B 裁切：`crops/before_66_ab_dock_press_light_ultra.png` vs `crops/after_61_ab_dock_press_light_ultra.png`（已查看）；独立 `verify/shots/11_dock_crop.png`、`12_dock_crop.png` |
| L3 | PASS（长按预览确认为既有未接入） | 代码审阅：搜索输入框 42dp 胶囊改用 `GlassStyles.buttonStyle` + `hazeGlass(HazeInput.Sources(pageHazeState))`（NONE 回退 `surfaceVariant`），清除按钮 tint 改 `onSurface`；`pageHazeState` 挂在内容层 `hazeSource`，搜索结果页站点胶囊传入同一 `hazeState`。真机深/浅：输入框为通透玻璃胶囊（深色输入中心像素由改前实色 (82,67,71) 变为玻璃 (31,23,26)/背景 (18,13,15)；浅色由 (243,221,226) 变为 (254,252,252)），占位/输入文字/清除按钮对比度正常；浅色 `abp` 985 条、`abp 159` 940 条；深色 `abp 159` 940 条、`abp159` 2 条；滚动结果内容穿透模糊顶栏（输入框/按钮透出下方封面）；`GlassButtonGroup` 搜索/布局按钮正常；清空按钮回到历史；返回正常。长按预览：在浅色结果页长按卡片（900ms）**未弹出预览，而是触发点击进入详情页**（`ECB-159-U` 详情开始解析播放地址，未点播放），证实 `VideoGridCard` 未接入 `onLongClick` 属既有行为。另：在 LTX 站点搜索 `abp` 返回 `HTTP 403 · ltxjav.com`（站点/环境问题，非本批回归；切回 123 后正常）。 | 主代理：`before/20_search_input_dark_ultra.png` vs `after/34_search_input_dark_ultra.png`、`before/42_search_input_light_ultra.png` vs `after/17_search_input_light_ultra.png`、`after/36/40/44/19`；独立：`verify/shots/43_search_open_light.png`（+`43_top.png`）、`44_search_results_abp159_light.png`（+`44_top.png`）、`45_search_scrolled_light.png`（+`45_top.png`）、`46_search_longpress_light.png`、`47_search_cleared_light.png`、`48_search_typed_abp_light.png`（+`48_top.png`）、`49_search_results_abp_light.png`（+`49_top.png`）、`55_search_open_dark.png`（+`55_top.png`）、`57_search_results_abp159_dark.png`（+`57_top.png`）、`58_search_scrolled_dark.png`（+`58_top.png`）、`64_search_results_abp_dark.png`（LTX 403 现场） |
| N1 | PASS | 代码审阅：`GroupSortSheet` 行容器仅由 `appCardContainerColor()` 改为 `surfaceContainerHigh.copy(alpha = 深 0.55/浅 0.78)` + 0.5dp `outlineVariant alpha 0.18` 细边；行高 58dp/圆角/拖拽逻辑未改；面板 `AppModalBottomSheet` 玻璃参数未改（仅统一加 0.5dp 细边）；未引入逐行 `hazeGlass`。真机深色收藏夹/关注行底色由近纯黑 (27,20,22) 变为半透明 (64,45,45)/(50,37,41)，透出面板玻璃模糊层；浅色行透出模糊内容、文字可读；与主代理 after 截图采样一致。 | 主代理：`before/36/37` vs `after/31/32`（深）、`before/50/51` vs `after/14/15`（浅）；独立：`verify/shots/53_group_sort_favorites_dark.png`、`54_group_sort_followed_dark.png`、`41_group_sort_favorites_light.png`、`42_group_sort_followed_light.png`；量化 `verify/measurements.txt` |

- 玻璃观感硬约束（README §1.1）逐项判定：
  - 代码层核对（`git diff 39a2d70..HEAD -- .../GlassStyles.kt`）：`lensStyle` 浅色 ULTRA 背景 alpha 仍 0.18；`lensContentStyle` 全部参数未变；`menuStyle`/`alertStyle` alpha 与 blur/折射未变；`pillStyle` 参数未变（抽取为 `pillStyleInternal` 后逐项相同）；仅新增 `switcherPillStyle`（alpha 不低于原站点胶囊，折射/blur/色散提升）与 L1 的浅色边界增强。**未发现任何降低透明度/模糊/折射/色散、删除玻璃层或提高不透明度的改动**。
  - 视觉层核对：M1/M2 底栏 A/B（深/浅）文字变清晰而透镜背景折射/色散保持；M6 胶囊滚动后比改前更通透（浅色 `before/65`→`after/60`、深色 `before/60`→`after/64`，以及独立 `verify/shots/18_home_light_scrolled_top.png`、`60_home_dark_scrolled_top.png`）；M7 菜单/操作表玻璃本体未变，仅加文字投影与细边；L1 浅色透镜仅边界增强；N1 行底色变半透明更贴合面板玻璃。**无“更实/更糊/更淡/折射减弱”现象**。
  - 证据局限（如实记录）：主代理 A/B 全图并非像素级同背景——同一信息流/同一卡片场景，但前后滚动位置约差 10px（`before/61` vs `after/65` 垂直偏移最佳对齐 dy=+10，`verify/measurements.txt`）且状态栏时间不同，因此像素 diff 非零；本代理结论基于同场景目视对照 + 代码参数核对 + 独立真机复测。
- 独立构建/单测/lint/安装：
  - `./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug` → `BUILD SUCCESSFUL`（`verify/gradle_build.log`；其中 `lintDebug` 实际执行，compile 任务 UP-TO-DATE）。
  - 为独立复跑用例：`./gradlew.bat --offline :app:testDebugUnitTest --rerun` → `BUILD SUCCESSFUL in 29s`，`:app:testDebugUnitTest` 实际执行（`verify/gradle_rerun_tests2.log`）；本地 JUnit XML 实测 **130 类 / 823 用例，0 failures / 0 errors / 0 skipped**（结果目录时间戳 2026-12-26 22:43）。
  - Lint 报告 `app/build/reports/lint-results-debug.xml`：共 **98** 条既有问题；本次 11 个改动文件逐文件检索均为 **0** 条。
  - `./gradlew.bat --offline :app:installDebug` → `BUILD SUCCESSFUL`（`verify/install_debug.log`）；覆盖安装后 `lastUpdateTime=2026-12-26 22:08:46`、`firstInstallTime=2026-12-26 00:44:02`（数据保留）；正式包 `com.av123.video`（2.3.1 / 更新 2026-12-25 22:01:01）与 `com.av123.video.expg`（2.2.2-exp.g / 2026-12-25 17:38:41）未动。
- 真机独立实测摘要：
  - 深色 ULTRA：底栏按压/拖动/释放切到「关注」再回首页正常（`verify/shots/03-05`）；滚动后站点胶囊按压/拖拽/切站（123→LTX）正常（`verify/shots/60-63`）；123 热门筛选栏与单/多列下拉正常（`50-52`）；收藏夹/关注「编辑排序」面板正常（`53/54`）；搜索输入/结果（`abp 159` 940 条）/滚动穿透正常（`55-58`）；深色女演员索引未独立取到（误入片商页，见上表），以主代理 `after/29` 复核。
  - 浅色 ULTRA：首页/底栏按压拖动正常（`verify/shots/10-12`）；滚动后站点胶囊按压/拖拽/释放切到 123 正常（`17-21`）；123 热门 4 胶囊/类型单列/年份多列/选 2024/重置正常（`30-35`）；女演员索引 4 胶囊/罩杯选择/重置正常（`36-39`）；收藏夹/关注编辑排序正常（`41/42`）；搜索输入/`abp 159` 940 条/`abp` 985 条/滚动穿透/长按/清空正常（`43-49`）。
  - 深色 STANDARD：底栏按压（`71`）与站点胶囊按压（`72`）正常、文字可读；测后已恢复 ULTRA。
  - 切换深浅色经应用内「设置→外观与交互→深色模式」完成并已恢复 `DARK`；切换玻璃档位经同一入口完成并已恢复 `ULTRA`。
  - 用户数据：女演员列表「关注/已关注」按钮未点；收藏夹未删除/重命名；我的页计数保持 历史 142 / 关注 107 / 收藏 129。**需如实披露**：本代理在搜索历史页误点「abp」词条的删除图标（原意点词条），随后通过依次搜索 `abp`、`abp159`、`abp 159` 恢复原历史内容与顺序（最终历史为 `abp 159`、`abp159`、`abp`、`ssni`、`rio`、`abp-159`、`abp-158`、`abp158`、`GANA-2226`…，与测试开始前一致）；另长按搜索结果误入 `ECB-159-U` 详情页并自动解析地址，未点击播放，未产生观看记录。
- `logcat -b crash`：测试前备份 0 行（`verify/crash_baseline.txt`）并清缓冲；全部测试结束导出 `verify/crash_final.txt` 为 **0 行**；主缓冲未见异常，`mCurrentFocus` 始终为 `com.av123.video.debug/com.av123.video.LauncherIconBerry`。
- FAIL 项与复现：
  - **M7 多列筛选菜单右侧大片空白**：复现：123 分栏→热门→点「年份」胶囊。实测菜单玻璃宽 207dp（2×104dp 外框），但两列文字仅占约 134dp（列间距 67dp），右侧空白约 94–99dp（占菜单宽约 46–48%）；深/浅色一致（`verify/shots/33_top.png`、`52_top.png`、`after/28_filter_year_multi_dark.png`；改前空白约 135dp/51%，占比几乎未改善）。根因：`AppModalOverlays.kt:765-771` 的 `Column(modifier = Modifier.padding(...).width(IntrinsicSize.Max))` 使带 `weight(1f)` 的 Row 收缩为内容固有宽度，未撑满外框 208dp。建议：让内层 Column/Row 填满外框宽度（使两列各约 104dp），或改为按内容宽度收缩菜单外框并保留列内左对齐/勾选在列右。
- 与主代理自测不一致处：
  1. 主代理结论「M7 多列菜单收紧无大片空白」不成立：仅外框 264→208dp，菜单右侧仍有约 46–48% 空白（见 FAIL 项）。
  2. 主代理称 A/B 为「严格同背景」：实际为同场景/同卡片但前后垂直滚动偏移约 10px、状态栏时间不同，非像素级一致（不影响玻璃观感未削弱的定性结论）。
  3. 主代理 PROGRESS 未提及 LTX 频道页 5 维筛选的标签截断与女演员页超长「罩杯」菜单贴顶问题（见新发现问题）。
  4. 主代理称搜索结果页长按预览「未接入」：实测长按会触发点击并进入详情页（而非无响应），属同一既有原因（`VideoGridCard` 未传 `onLongClick`）。
  5. 主代理称搜索 `abp` 会切到 123：本次在 LTX 站直接搜索返回 `HTTP 403 · ltxjav.com`，未自动切站；在 123 站搜索正常（985/940 条），与第 1 批记录略有差异（环境/站点行为）。
- 未覆盖 / 阻塞：无阻塞项（截图均正常非全黑，未触发 secure_screen/应用锁）。未独立覆盖：深色女演员索引页截图（以主代理 `after/29` + 浅色独立实测 + 代码主题无关性复核）；详情页/女演员页/关注偏好菜单的深色文字投影仅做代码审阅（筛选下拉与收藏夹操作表已目视验证）；M5/M7 的拖动排序行拖拽手势未实际操作（避免改动用户收藏夹/分组顺序，仅打开面板目视 + 代码审阅）；深色 `abp` 985 条结果页以浅色独立 + 深色 `abp 159` 940 条 + 主代理 `after/36/40` 交叉覆盖；`GlassButtonGroup` 布局切换按钮未点击（避免改动用户 `video_layout=GRID` 设置），仅目视按钮渲染正常。
- 设备恢复状态（测试结束实测，2026-12-26 22:41–22:45）：
  - 应用偏好（`verify/pb_final.bin`）：`active_site_id=ltxjav`（LTX）、`dark_mode=DARK`、`liquid_glass_mode=ULTRA`、`tab_animation_mode=SLIDE`、`video_layout=GRID`、`app_lock_enabled=false`（`08 00`）、`secure_screen=false`（`08 00`）；其他常用设置未改。
  - 系统：`cmd uimode night`=no、`user_rotation=0`、`accelerometer_rotation=0`、`animator_duration_scale=1`、`stay_on_while_plugged_in=0`、`screen_off_timeout=1800000`；竖屏。
  - 前台：`com.av123.video.debug/com.av123.video.LauncherIconBerry` 首页（深色 ULTRA + LTX，见 `verify/shots/99_final_state.png`）；`logcat -b crash` 0 行；正式包 `com.av123.video`、`com.av123.video.expg` 未动，debug 包数据保留。
  - 临时文件：`/sdcard/vshot.png`、`/sdcard/vui.xml` 已删除（`ls` 复核不存在）。Git 工作区仅 `PROGRESS.md`（主代理既有未提交更新）与本代理更新的 `VERIFY.md`；业务代码 0 修改。

### 第二次独立复核（4256a0a，2026-12-26）

- 结论：**第二次独立复核（4256a0a）结论：PASS**（M1/M2/M5/M6/M7/L1/L3/N1 全部通过；首次 M7 FAIL 已修复；玻璃观感未削弱；无新 FAIL 项）
- 验证人/方式：全新上下文独立测试子代理（2026-12-26）；不沿用首次结论，全部项重新做代码审阅 + 独立重跑构建/单测/lint + 独立 `installDebug`（保留数据）+ 真机独立实测（深/浅 ULTRA、深色 STANDARD，123/LTX）+ 主代理 before/after A/B 对照；未改业务代码、未 git commit/push、未运行 connectedAndroidTest/am instrument、未卸载/清数据。
- 验证 commit / diff 范围：
  - `git rev-parse HEAD` = `4256a0af2a9b1c9c691c2a5e79f496cb4232a9fe`；`git log --oneline 39a2d70..HEAD` 恰 8 笔：`a17f1bf`、`44a749b`、`c25f645`、`6c6ecfe`、`854e7ba`、`d994f3b`、`bb52ac9`、`4256a0a`（均简体中文、作者 `daweishimisi11`、未 push；存档 `verify2/commits.txt`）。
  - `git diff --stat 39a2d70..HEAD` 恰 11 文件（363 insertions / 202 deletions），与主代理声称一致（`verify2/diff_stat.txt`、`verify2/full_diff.patch`）；`4256a0a` 仅改 `ChannelFilterComponents.kt`（+21/-17）。
  - 工作区业务代码干净：`git status --short` 仅 `PROGRESS.md` 与 `VERIFY.md`。
- 证据目录（仓库相对路径）：独立证据 `.workbuddy-ai/glass-audit/batch2/verify2/`（`shots/` 独立真机截图、`shots/crop_*` 裁切、`measurements.txt` 像素/尺寸量化、`logs/gradle_build.log`、`logs/gradle_rerun_tests.log`、`logs/install_debug.log`、`logs/crash_before.txt`/`crash_final.txt`、`logs/logcat_main_tail.txt`、`logs/pb_*.bin`、`commits.txt`、`diff_stat.txt`、`full_diff.patch`、`ui.py`/`pngutil.py`）；主代理 A/B 与裁切复用抽查 `.workbuddy-ai/glass-audit/batch2/{before,after,crops}/`。
- 独立构建/单测/lint/安装：
  - `./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug` → `BUILD SUCCESSFUL in 5s`（55 tasks，1 executed=lintDebug；`verify2/logs/gradle_build.log`）。
  - 强制重跑 `./gradlew.bat --offline :app:testDebugUnitTest --rerun` → `BUILD SUCCESSFUL in 24s`；本地 JUnit XML 实测 **130 类 / 823 用例，0 failures / 0 errors / 0 skipped**（结果时间戳 22:56:13；`verify2/logs/gradle_rerun_tests.log`）。
  - Lint 报告 `app/build/reports/lint-results-debug.xml`：共 **98** 条既有问题（`<issue` 计数 98，`<issues>` 根节点不计）；本次 11 个改动文件逐文件检索均为 **0** 条。
  - `./gradlew.bat --offline :app:installDebug` → `Installed on 1 device`；`lastUpdateTime=2026-12-26 22:56:16`、`firstInstallTime=2026-12-26 00:44:02`（数据保留）；正式包 `com.av123.video`（2.3.1 / 更新 2026-12-25 22:01:01）与 `com.av123.video.expg`（2.2.2-exp.g / 2026-12-25 17:38:41）未动（`verify2/logs/install_debug.log`）。
- 逐项判定表（含「玻璃观感未削弱」改前/改后证据）：

| 项 | 结果 | 关键验证点 | 改前/改后证据路径 |
|---|---|---|---|
| M1 | PASS | 代码审阅：`FloatingGlassDock.kt:569-610` 内层 `ClipOp.Intersect` 裁剪 Box 中，ULTRA `lensContentGlassStyle` 层（offset/width/height/clip(lensShape)/`graphicsLayer alpha = lift×0.65`/`hazeGlass(lensContentStyle)`）原样保留并仅移到 `DockItemsRow` 之前；`GlassStyles.lensContentStyle` 全部参数未改（折射 0.36、blur 1dp、detail 0.42、色散 0.10、whitePoint 0.08/0.02）。真机深/浅 ULTRA 按压/拖动：透镜内图标/文字为清晰 primary 粉，不再灰粉冲淡；透镜背景折射/色散区域与改前同场景一致。 | A/B 裁切 `crops/before_61_ab_dock_press_dark_ultra.png` vs `crops/after_65_ab_dock_press_dark_ultra.png`、`crops/before_66_ab_dock_press_light_ultra.png` vs `crops/after_61_ab_dock_press_light_ultra.png`（已查看）；独立 `verify2/shots/01_dock_press_dark_ultra.png`（+`crop_01`）、`02_dock_drag_dark_ultra.png`（+`crop_02`）、`11_dock_press_light_ultra.png`（+`crop_11`）、`12_dock_drag_light_ultra.png`（+`crop_12`） |
| M2 | PASS | 代码审阅：未加背景遮罩、未改任何玻璃参数；仅外层未选中标签 `onSurfaceVariant → onSurface` + 轻投影（深黑 0.45/blur 3.5dp、浅黑 0.24/blur 3dp、offset 0.5dp），选中内层不变。真机深/浅 ULTRA 底栏未选中标签高对比白/深色字，透镜内可见背景穿透与模糊，ULTRA 穿透保留。 | 同上 M1 A/B 与独立 `verify2/shots/crop_00_home_dark_ultra_static.png`、`crop_11/12`、`verify2/shots/83_dock_press_dark_standard.png`（+`crop_83_dock.png`） |
| M5 | PASS | 123 频道热门页（4 维：类型/年份/女演员/排序）深/浅色与女演员索引页（4 维：身高/罩杯/年龄/排序）深/浅色下 4 胶囊均完整可见、可点、无裁切（`发布日期`/`视频数量`/`任意罩杯` 不截断）；LTX「全部视频」频道页（5 维：版本类型/分类/片商/标签/排序）经 `4256a0a` 后 9.5sp/5dp dense 布局完整显示标签与当前值（全部/全部/全部片商/全部标签/最新），箭头隐藏符合设计；单列/多列下拉均锚定各自胶囊下方（右缘胶囊按既有边缘夹紧左移，长菜单贴底时按既有逻辑上移约 36px）；选择 2024 生效、列表刷新、重置按钮出现，点击重置恢复默认（年份=全部、排序=发布日期、重置图标消失）。 | 独立：`verify2/shots/30_channel_hot_dark_ultra.png`、`40_channel_hot_light_ultra.png`、`73_actress_index_dark_ultra.png`、`42_actress_index_light_ultra.png`、`43_actress_height_light.png`（+`crop_43_top.png`）、`70_channel_ltx_5filters_dark.png`（+`crop_70_top.png`）、`71_ltx_sort_menu_dark.png`、`32/33`（多列选择与重置）；主代理 `before/30` vs `after/26`、`before/45` vs `after/09`、`crops/after_71_filters_top.png`（已查看） |
| M6 | PASS | 代码审阅：`GlassStyles.switcherPillStyle` ULTRA 背景 alpha 深 0.58/浅 0.74（与原值相同）、折射 0.40/0.32（≥0.18）、blur 14dp（≥12dp）、色散 0.08/0.05（≥0.04）、detail 0.48、`contentNormalBlend` 0.28/0.20；STANDARD alpha 0.58/0.80（较原 0.68/0.84 更通透）；`pillStyle` 抽取后参数逐项不变。`SiteSwitcherPill` 高度 34→38dp、单槽 43dp、总宽 92dp（代码+截图实测约 322px≈92dp）；静止选中态 `primaryContainer` 玻璃胶囊（深 0.62/浅 0.78），抬起透镜透明化（深 0.08/浅 0.20）+ 外扩 4dp/果冻/橡皮筋/双层裁剪保留；未选中 `onSurface`+轻投影，内层抬起 `lerp(primary,onSurface,lift)` + 渐显投影。真机首页/分栏/搜索三处深/浅 ULTRA 与深色 STANDARD 按压/拖拽正常、文字清晰无浅粉冲淡、无白边；搜索页胶囊传入 `pageHazeState`。 | A/B 裁切 `crops/before_63/64_ab_pill_*_dark_ultra.png` vs `crops/after_67/68_ab_pill_*_dark_ultra.png`、`crops/before_67/68_ab_pill_*_light_ultra.png` vs `crops/after_62/63_ab_pill_*_light_ultra.png`（已查看）；独立首页深/浅：`verify2/shots/13-16`（+`crop_13-15`）、`20-22`（+`crop_20-22`）；分栏：`34-36`（+`crop_35/36`）；搜索：`52/53`（+`crop_52/53_pill`）、`64/65`（+`crop_64/65_pill`）；STANDARD：`80-82`（+`crop_81/82`）、`83`（+`crop_83_dock`） |
| M7 | **PASS**（首次 FAIL 已修复） | 通过部分：`GlassStyles.menuStyle`/`alertStyle` 全部参数未改（alpha 仍 0.78/0.84、0.80/0.86；blur 18/22dp；折射 0.20/0.18 等，`git diff` 未触及这两函数）；文字轻投影、选中 primary+SemiBold、`AppDropdownMenu`/`AppAlertDialog`/`AppModalBottomSheet` 0.5dp `outlineVariant alpha 0.18` 细边生效（筛选下拉与收藏夹操作表目视 + 代码）；单列 `widthIn(min=128,max=240)`、padding 12dp，实测 128dp；**多列修复复验**：深/浅色外框均 208dp（728px），两列 clickable 选项行各固定 104dp（364px）并铺满外框到右缘，无首次复核中「内层列宽仅 134dp + 右侧 94–99dp 不可用空白条」问题；第 2 列文字墨迹到外框右边 62.6dp（占 30.1%，位于 104dp 列内，属 README「固定 2 列各 ~104dp、文本左对齐、勾选在列右」的既定列宽余量）；下拉锚定触发胶囊下方。 | 单列独立：`verify2/shots/31_filter_type_dark.png`、`43_actress_height_light.png`（+`crop_43_top.png`）；多列独立：`32_filter_year_multi_dark.png`（+`crop_32_menu_top.png`）、`41_filter_year_multi_light.png`（+`crop_41_menu_top.png`）、`33_filter_year_selected_dark.png`；操作表：`72_favorites_folder_menu_dark.png`（+`crop_72_sheet.png`）；主代理对照 `before/31/32/46/47` vs `after/27/28/10/11/70`、`before/38/52` vs `after/33/16`（已查看）；量化见 `verify2/measurements.txt` |
| L1 | PASS | 代码审阅：`lensStyle` ULTRA 浅色背景 alpha 仍 0.18、折射 0.66/色散 0.20/blur 3dp 未改；仅浅色 `edgeOutline` 改 0.5dp `outlineVariant alpha 0.40`（strength 0.7）、specular 0.18→0.22、edgeShadow 0.14→0.18；深色分支逐项未改。真机浅色 ULTRA 按压/拖动透镜边界可辨、内部折射/通透与改前一致。 | A/B 裁切 `crops/before_66_ab_dock_press_light_ultra.png` vs `crops/after_61_ab_dock_press_light_ultra.png`（已查看）；独立 `verify2/shots/crop_11_dock_press_light_ultra.png`、`crop_12_dock_drag_light_ultra.png` |
| L3 | PASS（长按预览确认为既有行为） | 代码审阅：搜索输入框 42dp 胶囊改用 `GlassStyles.buttonStyle` + `hazeGlass(HazeInput.Sources(pageHazeState))`（NONE 回退 `surfaceVariant`），清除按钮 tint 改 `onSurface`。真机深/浅：输入框由实色变为玻璃胶囊（深色胶囊像素 (82,67,71)→(31,23,25)、背景 (18,13,15)；浅色 (243,221,226)→(254,252,252)、背景 (255,248,247)）；占位/输入文字/清除图标对比度正常；123 站 `abp 159` 940 条、`abp` 985 条；清空按钮回到搜索历史；GlassButtonGroup 搜索/布局按钮正常渲染；长按搜索结果（900ms）直接进入该条目详情页（`GS-2087-U`，非预览弹窗），证实 `VideoGridCard` 未接入 `onLongClick` 属既有行为。滚动观察：结果在顶栏下方区域正常滚动、顶栏玻璃胶囊保持固定且未出现实色遮罩；代码 `.padding(top = FLOATING_HEADER_BAR_HEIGHT)` 在 `.hazeSource(pageHazeState)` 之前，内容实际未穿到顶栏后方（属既有布局，本批未改；见「与主代理/首次复核表述不一致处」）。 | 主代理 `before/20` vs `after/34`、`before/42` vs `after/17`、`after/36/40/44/19`（已抽查）；独立浅色：`verify2/shots/50_search_open_light_ultra.png`（+`crop_50_top.png`）、`51_search_results_abp159_light.png`、`54_search_scrolled_light.png`（+`crop_54_top3.png`）、`55_search_longpress_light.png`、`56_search_cleared_light.png`；深色：`62_search_open_dark.png`（+`crop_62_top.png`）、`63_search_results_abp_dark.png`、`66_search_scrolled_dark.png`（+`crop_66_top.png`）；像素量化 `verify2/measurements.txt` |
| N1 | PASS | 代码审阅：`GroupSortSheet` 行容器仅由 `appCardContainerColor()` 改为 `surfaceContainerHigh.copy(alpha = 深 0.55/浅 0.78)` + 0.5dp `outlineVariant alpha 0.18` 细边；行高 58dp/圆角/拖拽逻辑未改；面板 `AppModalBottomSheet` 玻璃参数未改；无逐行 `hazeGlass`。真机深色收藏夹/关注行底色由近纯黑 (27,20,22) 变为半透明 (73,60,60)/(50,37,39) 等，透出面板玻璃模糊层；浅色行半透明透出模糊层、文字可读。 | 主代理 `before/36/37` vs `after/31/32`、`before/50/51` vs `after/14/15`（已查看）；独立 `verify2/shots/60_group_sort_favorites_dark.png`、`61_group_sort_followed_dark.png`、`44_group_sort_favorites_light.png`、`45_group_sort_followed_light.png`；量化 `verify2/measurements.txt` |

- 玻璃观感硬约束（README §1.1）复核：
  - 代码层（`git diff 39a2d70..HEAD -- .../GlassStyles.kt`）：`lensStyle` 浅色 ULTRA 背景 alpha 仍 0.18、深色分支未改；`lensContentStyle` 全部参数未改；`menuStyle`/`alertStyle` alpha（0.78/0.84、0.80/0.86）与 blur/折射未改；`pillStyle` 抽取为 `pillStyleInternal` 后逐项参数相同；新增 `switcherPillStyle` alpha 不低于原站点胶囊、折射/blur/色散提升；**未发现降低透明度/模糊/折射/色散、删除玻璃层或提高不透明度**。
  - 视觉层：M1/M2 深/浅底栏 A/B（文字清晰、透镜折射/色散保持）；M6 站点胶囊滚动后背景模糊/通透可见、按压拖拽透镜无变实变淡；M7 菜单/操作表玻璃本体未变仅加文字投影与 0.5dp 细边；L1 浅色透镜仅边界增强；N1 行底色变半透明更贴合面板玻璃。**无“更实/更糊/更淡/折射减弱”现象**。
- 真机独立实测摘要（深色 ULTRA 为主，切换深浅色/档位均经应用内设置并已恢复）：
  - 深色 ULTRA：首页底栏按压/拖动（`01/02`）；首页滚动后站点胶囊按压/拖拽（`21/22`）；分栏根页胶囊按压/拖拽（`35/36`）；123 热门 4 胶囊/类型单列/年份多列/选 2024/重置（`30-33`）；女演员索引 4 胶囊（`73`）；收藏夹/关注编辑排序（`60/61`）；收藏夹长按操作表（`72`）；搜索输入/`abp` 985 条/滚动/胶囊按压拖拽（`62-66`）。
  - 浅色 ULTRA：首页底栏按压/拖动（`11/12`）；首页滚动后胶囊按压/拖拽（`14/15`）；123 热门 4 胶囊/年份多列（`40/41`）；女演员索引 4 胶囊/身高单列（`42/43`）；收藏夹/关注编辑排序（`44/45`）；搜索输入/`abp 159` 940 条/滚动/胶囊按压拖拽/长按/清空（`50-56`）。
  - 深色 STANDARD：底栏按压（`83`）、站点胶囊按压/拖拽（`81/82`）正常、文字可读；测后已恢复 ULTRA。
  - 用户数据：女演员列表「关注/已关注」按钮未点；收藏夹未删除/重命名（仅长按查看操作表后返回）；搜索历史未删除任何词条；搜索 `abp` 使历史顺序一度变为 `abp` 置顶，已通过依次搜索 `abp159`、`abp 159` 恢复为原顺序（`abp 159`、`abp159`、`abp`、`ssni`、`rio`、`abp-159`、`abp-158`、`abp158`、`GANA-2226`…，与测试前一致）；我的页计数保持 历史 142 / 关注 107 / 收藏 129。
  - `logcat -b crash`：安装后清空缓冲（`verify2/logs/crash_before.txt` 0 行），全部测试结束 `verify2/logs/crash_final.txt` 为 **0 行**；主日志尾部 4000 行无 `FATAL EXCEPTION`（仅 uiautomator 工具自身 `AndroidRuntime: RuntimeInit` 日志）；`mCurrentFocus` 始终为 `com.av123.video.debug/com.av123.video.LauncherIconBerry`，PID 安装后为 15496 全程稳定。
- 与主代理 / 首次复核表述不一致处（非阻塞，如实记录）：
  1. 搜索结果页「滚动穿透玻璃顶栏」：实测代码 `SearchScreen.kt:173-179` 将内容 Box 先 `.padding(top = FLOATING_HEADER_BAR_HEIGHT)` 再 `.hazeSource(pageHazeState)`，滚动时卡片被顶栏下沿留白隔开、不会进入顶栏后方；浅色滚动前后顶栏胶囊像素恒为 (254,252,252)。顶栏玻璃样式本身正常（无实色遮挡），但内容并未“穿透”到顶栏后方；属既有布局，非本批回归，首次复核「透出下方封面」的描述与实测像素不符。
  2. 搜索结果长按（900ms）实测会进入该条目详情页（`GS-2087-U`，显示播放/收藏/锁定/离线），而非无响应或预览弹窗，与首次复核「误触进入详情」一致、与主代理「未接入」为同一既有原因。
  3. 多列菜单第 2 列文字墨迹右侧仍有 62.6dp 固定列宽余量（外框 208dp 内），较首次复核的 94–99dp 明显收敛，且两列 clickable 行已铺满 208dp 外框（无不可点击空白条），符合 README 固定 104dp 列方案。
- FAIL 项与复现：无 FAIL 项。首次 M7 FAIL（多列菜单右侧大片空白）复验已修复：深/浅外框 208dp = 2×104dp 列宽，内层铺满外框。
- 未覆盖 / 阻塞：无阻塞项（截图均非全黑，未触发应用锁/防截屏）。未独立覆盖：深色 STANDARD 下的搜索页/分栏页胶囊（已覆盖深色 STANDARD 首页与底栏 + 深/浅 ULTRA 三处）；`GlassButtonGroup` 布局切换按钮未点击（避免改动用户 `video_layout=GRID` 设置），仅目视渲染正常；编辑排序行拖拽手势未实际操作（避免改动用户排序，仅打开面板目视 + 代码审阅）；详情页/女演员页/关注偏好菜单文字投影仅代码审阅（筛选下拉与收藏夹操作表已目视验证）；NONE 档未测（本批不涉及）。
- 设备恢复状态（测试结束实测，2026-12-26 23:25 前后）：
  - 应用偏好（`verify2/logs/pb_final.bin`）：`active_site_id=ltxjav`（LTX）、`dark_mode=DARK`、`liquid_glass_mode=ULTRA`、`tab_animation_mode=SLIDE`、`video_layout=GRID`、`app_lock_enabled=false`、`secure_screen=false`；其他常用设置未改。
  - 系统：`cmd uimode night`=no、`user_rotation=0`、`accelerometer_rotation=0`（测试中发现曾为 1，已恢复 0）、`animator_duration_scale`=null（默认 1）、`stay_on_while_plugged_in`（global）=0；竖屏。
  - 前台：`com.av123.video.debug/com.av123.video.LauncherIconBerry` 首页（深色 ULTRA + LTX，见 `verify2/shots/99_final_state_dark_ultra_ltx.png`）；`logcat -b crash` 0 行；正式包 `com.av123.video`（2.3.1）与 `com.av123.video.expg` 未动，debug 包数据保留。
  - 临时文件：`/sdcard/b2shot.png`、`/sdcard/ui.xml` 已删除（`ls` 复核不存在）。Git 工作区仅 `PROGRESS.md`（主代理既有未提交更新）与本代理更新的 `VERIFY.md`；业务代码 0 修改。

### 第 2 批追加整改复核（4256a0a..3909234）

- 结论：**FAIL**（2 项子项未达标：① 单列/双列弹出菜单模糊强度观感不一致；② 长菜单（年份 / LTX 片商 / LTX 标签）被上移钳制后覆盖筛选胶囊与顶栏。其余切站横滑透镜、M5 重做、菜单列数/宽度/边框/折射、女优标题、移除布局切换、L3 搜索、构建/单测/lint/安装与首轮关键项回归均 PASS）
- 验证人/方式：全新上下文独立测试子代理（2026-12-27）；只读代码审阅 + 独立重跑构建/单测/lint + 独立 `installDebug`（保留数据）+ 真机独立实测（深/浅 ULTRA、深色 STANDARD、NONE，123/LTX）+ 主代理证据抽查；未改业务代码、未 git commit/push、未运行 connectedAndroidTest/am instrument、未卸载/清数据。
- 验证 commit / diff 范围：
  - `git rev-parse HEAD` = `3909234ebeb256dfcefd11d63a440bec2d7d1c15`；`git log --oneline 4256a0a..HEAD` 恰 8 笔：`61dfd61`、`f8be1e3`、`8534046`、`df852fc`、`adfa5da`、`8ebaea4`、`646a5d8`、`3909234`（作者均 `daweishimisi11`、简体中文、未 push；`verify3/recheck/logs/commits.txt`）。
  - `git diff --stat 4256a0a..HEAD` 恰 19 文件（953 insertions / 528 deletions），与给定清单一致（`verify3/recheck/logs/diff_stat.txt`）：`SiteSwitcherPill.kt`、`FloatingGlassHeader.kt`、`ChannelScreen.kt`、`ChannelFilterComponents.kt`、`ChannelComponents.kt`、`ChannelViewModel.kt`、`ChannelVideoComponents.kt`、`DetailScreen.kt`、`FollowedScreen.kt`、`LtxJavParsers.kt`、`SearchScreen.kt`、`FavoritesComponents.kt`、`GlassStyles.kt`、`AppModalOverlays.kt` 及 5 个测试文件。
  - 工作区业务代码干净：`git status --short` 仅 `PROGRESS.md`、`VERIFY.md`。
- 真机与包名：`b67bb66c`（Android 15，1264×2780，560dpi）/ `com.av123.video.debug`（1.2.0-debug）。
- 证据目录（仓库相对路径）：独立证据 `.workbuddy-ai/glass-audit/batch2/verify3/recheck/`（下文 `shots/`、`logs/` 均相对该目录；含 `logs/measurements.txt`、`logs/gradle_build.log`、`logs/gradle_rerun_tests.log`、`logs/install_debug.log`、`logs/lint-results-debug.xml`、`logs/crash_before.txt`/`crash_final.txt`、`logs/commits.txt`、`logs/diff_stat.txt`、`pb_*.bin`）；主代理证据抽查 `.workbuddy-ai/glass-audit/batch2/{after,crops}/`。
- 独立构建/单测/lint/安装：
  - `./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug` → `BUILD SUCCESSFUL`（`logs/gradle_build.log`）；强制重跑 `./gradlew.bat --offline :app:testDebugUnitTest --rerun` → `BUILD SUCCESSFUL in 26s`，本地 JUnit XML 实测 **132 类 / 830 用例，0 failures / 0 errors / 0 skipped**（`logs/gradle_rerun_tests.log`；新增/改动测试类均实际执行：`ActressHeaderTitleTest` 4、`ChannelFilterResetTest` 2、`SiteNavigationComponentsTest` 7、`InWindowOverlayStackTest` 7、`LtxJavParsersTest` 18）。
  - Lint 报告 `app/build/reports/lint-results-debug.xml`（`logs/lint-results-debug.xml`）：共 **98** 条既有问题；本次 14 个业务改动文件仅命中 2 条既有 `ModifierParameter`（`ChannelComponents.kt:127`、`FavoritesComponents.kt:38`），与交接一致、无新增。
  - `./gradlew.bat --offline :app:installDebug` → `BUILD SUCCESSFUL`（`logs/install_debug.log`）；覆盖安装后 `lastUpdateTime=2026-12-27 02:10:11`、`firstInstallTime=2026-12-26 00:44:02`（数据保留）；正式包 `com.av123.video`（2.3.1 / 更新 2026-12-25 22:01:01）未动。
- 逐项判定表：

| 项 | 结果 | 关键验证点 | 证据路径 |
|---|---|---|---|
| 1. 切站横滑外扩透镜 | PASS | 代码审阅：`SiteSwitcherPill.kt:103-107` `switcherSwipeLift`（离开整槽位 `deviation×4` 钳制 0..1）+ `isPressing/isDragging` 排除 + `effectiveLift = max(lift, swipeLift)` 同时驱动 `lensBounds` 与 `liftFraction`；单测 `switcherSwipeLift_liftsOnlyBetweenSlots` 通过。真机深/浅 ULTRA 首页横向 `motionevent DOWN/MOVE` 拖到中途：选中胶囊抬起为外扩、透明透镜（深色裁切见半透明外扩胶囊；浅色透镜明显超出静态胶囊上下边界并透出背景），松手完成切站（LTX→123、123→LTX）后落回实色选中胶囊。 | `shots/010_home_swipe_mid_dark.png`（+`shots/crop_010_pill.png`）、`012_home_swipe_mid2_dark.png`（+`crop_012_pill.png`）、`013_home_after_switch_123_dark.png`、`071_home_swipe_mid_light.png`（+`crop_071_pill.png`）、`072_home_after_swipe_light.png`（+`crop_072_pill.png`）；对照静态 `shots/crop_001_pill.png` |
| 2. M5 重做 | PASS | ① 123 热门（类型/年份/女演员/排序）与女演员索引（身高/罩杯/年龄/排序）深/浅：筛选胶囊固定 88dp 等宽左对齐（左缘 56/392/728px，间距 28px=8dp，第三枚右缘约 1036px 不拉伸）；排序 82dp 玻璃按钮固定顶栏标题右侧；默认无重置按钮（热门为非首项未误判激活；女演员索引默认「视频数量」亦无重置）。② 选「类型=有码」→ 重置图标出现在顶栏（`[813,197,897,281]`），胶囊位置逐项不变，排序仍「热门」；选排序「发布日期」+类型有码 → 点重置 → 筛选回全部、排序保留「发布日期」、重置消失、胶囊位置不变。③ 女演员索引搜索关键词 `a`（19,328 位）→ 收起搜索后重置出现，点击重置恢复 36,951 位且排序保留。④ 筛选胶囊为玻璃胶囊（深/浅滚动时背后封面模糊/折射透出，非实色 Surface）；NONE 档回退实色 `surfaceContainerHigh`（`shots/081`/`crop_081_header.png`）。⑤ 筛选行嵌入 `FloatingGlassHeader` 第二行（`bottomHeight=46dp`），内容滚动穿过顶栏与筛选行下方；女优详情页（123 女演员卡片进入）筛选同样在顶栏第二行。⑥ LTX 全部女优：无大横条筛选栏，仅顶栏排序「热门」；LTX 全部视频：仅片商/标签 + 排序，无「版本类型」「分类」。⑦ 罩杯菜单 19 项（任意+A~Q+Z）两列 208dp、顶部距胶囊底约 8.9dp、完整位于筛选行下方不覆盖顶栏/筛选栏（深/浅）。 | `shots/021_channel_hot_dark.png`、`031_type_censored_dark.png`、`032_after_reset_dark.png`、`033_filter_with_sort_dark.png`、`034_reset_keeps_sort_dark.png`、`036_channel_scrolled_dark.png`（+`crop_036_header.png`）、`040_actress_index_dark.png`、`041_cup_menu_dark.png`、`042_cup_B_selected_dark.png`、`043_cup_reset_dark.png`、`044_actress_index_scrolled_dark.png`、`048_actress_search_collapsed_dark.png`、`049_actress_search_reset_dark.png`、`050_actress_detail_dark.png`、`051_actress_detail_scrolled_dark.png`（+`crop_051_header.png`）、`054_ltx_idol_index.png`、`055_ltx_videos.png`、`073_channel_hot_light.png`、`074_channel_hot_scrolled_light.png`（+`crop_074_header.png`）、`078_actress_index_light.png`、`079_cup_menu_light.png`、`081_channel_hot_none.png`（+`crop_081_header.png`） |
| 3a. 菜单列数与宽度 | PASS | 代码审阅：`ChannelFilterComponents.kt:104-127` `effectiveColumns`（`group.columns>1` 保持；否则选项 >12 自动两列，否则单列）与 `filterMenuWidth`（多列 `104dp×列数`，单列 `widthIn(128dp,240dp)`）；`menuBlurOverride` 多列显式基础模糊、单列传 null 走 `AppDropdownMenu` 默认增强。实测：类型 4 项/排序 9 项/女演员 3 项/LTX 排序 4 项均为单列，内容宽 448px=128dp（含阴影 bbox 约 136dp，位于 128–240dp）；年份 28 项、罩杯 19 项、LTX 片商、LTX 标签均为两列 208dp（728px，如年份左缘 392 右缘 1120）。 | `shots/022_type_menu_dark.png`、`023_year_menu_dark.png`、`028_sort_menu_dark.png`、`030_actress_menu_dark2.png`、`041_cup_menu_dark.png`、`056_ltx_studio_menu.png`、`057_ltx_sort_menu.png`、`058_ltx_tag_menu.png`、`076_type_menu_light.png`、`077_year_menu_light.png`、`079_cup_menu_light.png`；量化 `logs/measurements.txt` |
| 3b. 菜单模糊强度一致性 | **FAIL** | 同屏同背景、同页面状态下对比单列（类型/排序，名义 ULTRA 30dp）与双列（年份/罩杯/标签，18dp），**双列明显比单列更磨砂、单列背景残影更清晰**，两者观感不一致（且与「增强单列以对齐双列」的预期方向相反）：① 深色 123 热门同一无文字带（x410..520,y660..691，背景均值同源）：无菜单梯度 14.69 → 单列类型 6.97（max 113.6）→ 双列年份 0.81（max 1.9）；② 浅色同带：15.07 → 单列 6.81 → 双列 0.72；③ 深色 LTX 视频页同状态（x800..1080,y640..710）：无菜单 49.67 → 单列排序 3.16（max 14.5）→ 双列标签 1.14（max 2.9）；④ 背景高对比文字残影（x=460, y920..1010）：单列仍有幅度约 16.5 的残影峰（29.5→46.3），双列几乎完全平滑（29.5→34.6）；主代理自有证据 `after/120_type_menu_single_blur30.png` 亦可见背景文字残影、`after/121_year_menu_2col.png` 为纯色团，差异一致。玻璃折射/色散参数已按代码增强（`menuStyle` ULTRA 折射 0.34、detail 0.38、fold 0.18、色散 0.06、底色 alpha 0.72/0.80；STANDARD 折射 0.20、detail 0.24），深/浅色菜单外围均无 0.5dp 细边框线（边缘像素无亮线）。 | `shots/021_channel_hot_dark.png`、`022_type_menu_dark.png`、`023_year_menu_dark.png`、`075_hot_top_light.png`、`076_type_menu_light.png`、`077_year_menu_light.png`、`055_ltx_videos.png`、`057_ltx_sort_menu.png`、`058_ltx_tag_menu.png`（+`059/060_*_2s.png` 延长等待复测一致）、`shots/crop_022_menu_full.png`、`crop_023_menu_full.png`、`crop_022_blur.png`、`crop_023_blur.png`；量化 `logs/measurements.txt`；主代理 `after/120_type_menu_single_blur30.png` vs `after/121_year_menu_2col.png` |
| 3c. 菜单定位 | **FAIL** | 通过部分：类型/女演员菜单顶缘 y=517，距胶囊底 y=487 为 30px≈8.6dp，左缘对齐各自胶囊左缘（56/728）；罩杯菜单顶缘 518（8.9dp）；排序菜单右缘对齐排序按钮右缘（x=1208，内容 760..1208=128dp），顶缘 y=494 位于筛选胶囊底（487）下方 7px（≈2dp）未遮挡胶囊（但与顶栏底缘 497.5 约重叠 1dp、间距非 8dp）；`calculateInWindowDropdownPosition` 右侧溢出右对齐用例 `assertEquals(200, pos.x)` 通过。**FAIL 部分**：长菜单超出屏高被 `AppDropdownMenu` 既有 `maxY` 钳制上移，未满足「约 8dp 间距、不与胶囊/顶栏重叠」——① 年份菜单（28 项/14 行）顶缘 y=470（深）/463（浅），覆盖筛选胶囊底部 17px（4.9dp）/24px（6.9dp），裁切可见年份/女演员胶囊底边被菜单顶边切掉；② LTX 片商、标签菜单（长列表）顶缘均被钳制到 y=223，覆盖整个筛选行（胶囊 y=348..487 被完全遮住）并侵入标题行下半部（标题行 140.5..336.5）。 | `shots/022_type_menu_dark.png`、`030_actress_menu_dark2.png`、`041_cup_menu_dark.png`、`028_sort_menu_dark.png`、`023_year_menu_dark.png`（+`crop_023_menu_top.png`）、`076_type_menu_light.png`（+`crop_022_menu_top.png`）、`077_year_menu_light.png`、`056_ltx_studio_menu.png`、`058_ltx_tag_menu.png`、`057_ltx_sort_menu.png`（+`crop_028_sort_top.png`、`crop_030_actress_top.png`）；量化 `logs/measurements.txt` |
| 4. 女优详情页标题 | PASS | 代码审阅：`ChannelVideoComponents.kt:810-831` `resolveActressHeaderTitle`（资料日文名 → 路由 `(日文)` → 资料名 → 路由标题），`DetailScreen` 女优胶囊传 `japaneseName.ifBlank{text}`、`FollowedScreen` 传 `japaneseName.ifBlank{name}`、女演员索引卡片传 `japaneseName.ifBlank{name}`；`ChannelScreen` 女优详情 `countSubtitle=null`。单测 `ActressHeaderTitleTest` 4 例全过。真机三入口：关注页头像 → 标题「天使もえ」；视频详情女优胶囊「Yui Hatano (波多野結衣)」→ 标题「波多野結衣」；女演员索引卡片 → 标题「波多野結衣」；均无「x 个视频」副标题，资料卡保留英文名+日文名双语；前两入口的 123 女优详情筛选在顶栏第二行。 | `shots/085_actress_detail_from_followed_dark.png`、`086_video_detail_dark.png`、`087_actress_detail_from_video_dark.png`、`050_actress_detail_dark.png` |
| 5. 移除单双列切换按钮 | PASS | 代码检索：`VideoLayoutToggle` 仅剩定义（`VideoLayoutToggle.kt:26`），频道/搜索/收藏等页面 0 引用。真机顶栏节点核对：频道热门、女演员索引、女优详情、搜索页、收藏页（含全部视频子页）均无「切换为单列/双列」按钮。设置→外观与交互→列表布局：点「单列列表」后偏好 `video_layout=LIST`，收藏「全部视频」变为单列行卡；点回「双列网格」后 `video_layout=GRID` 并已恢复。 | `shots/021_channel_hot_dark.png`、`040_actress_index_dark.png`、`050_actress_detail_dark.png`、`090_search_open_dark.png`、`091_search_results_abp_dark.png`、`100_favorites_dark.png`、`112_favorites_list_layout.png`、`113_favorites_videos_list_layout.png`、`065_layout_list_selected.png`；偏好 `pb_list.bin`/`pb_grid.bin` |
| 6. L3 搜索页 | PASS（LTX 长按仅代码核对） | 123 站搜索 `abp` 985 条：结果卡片向下滚动穿过玻璃顶栏，返回/输入框/清除/搜索按钮后方可见封面模糊与折射（`crop_092_top.png` 直接可见）；长按 123 结果卡片（900ms）弹出玻璃预览弹窗（「预览」+ ABP-452 封面/时长/观看数），返回键可关闭且不退出应用；清空按钮清空输入并回到搜索历史；顶栏/结果页站点胶囊渲染正常；LTX 站搜索 `abp`/`mide` 均返回「未找到相关内容」，无法真机取 LTX 结果页验证长按不触发，代码核对 `previewUrl` 仅 `JsoupVideoDataSource.kt:535`（123）赋值、`SearchScreen` 仅 `previewUrl.isNotBlank()` 才传 `onLongClick`，LTX 默认空串不触发。 | `shots/091_search_results_abp_dark.png`、`092_search_scrolled_dark.png`（+`crop_092_top.png`）、`093_search_longpress_preview_dark.png`、`096_search_cleared_dark.png`、`094_search_ltx_abp_dark.png`、`095_search_ltx_mide_dark.png` |
| 7. 首轮回归 | PASS | 深色 ULTRA：底栏按压/拖动（透镜内图标/文字清晰 primary，背景折射保持）、站点胶囊按压（外扩透明透镜，松手回实色）；浅色 ULTRA：首页/底栏按压/站点胶囊横滑透镜/筛选胶囊玻璃/菜单；深色 STANDARD：底栏按压、站点胶囊按压正常可读；收藏「编辑排序」与关注「编辑排序」玻璃面板行半透明非纯黑、文字可读、未拖动排序；NONE 档筛选胶囊实色回退。 | `shots/crop_103_dock.png`、`crop_104_dock.png`、`crop_105_pill.png`、`crop_106_pill.png`、`crop_108_pill.png`、`crop_109_pill.png`、`crop_110_dock.png`、`crop_111_pill.png`、`crop_114_dock.png`、`101_group_sort_favorites_dark.png`、`102_group_sort_followed_dark.png`、`070_home_light.png`、`071_home_swipe_mid_light.png` |
| 8. crash 日志 | PASS | 安装后清空 crash 缓冲（`logs/crash_before.txt` 0 行），全部测试结束 `logs/crash_final.txt` 为 **0 行**；主缓冲尾部 4000 行 `FATAL EXCEPTION|NoSuchMethodError` 命中 0（`logs/logcat_main_tail.txt`）；`mCurrentFocus` 始终为 `com.av123.video.debug/com.av123.video.LauncherIconBerry`。 | `logs/crash_before.txt`、`logs/crash_final.txt`、`logs/logcat_main_tail.txt` |

- FAIL 项与复现：
  1. **菜单单列/双列模糊强度不一致**：复现：123 分栏→热门→依次打开「类型」（单列）与「年份」（两列）并同位置截图；单列菜单仍透出背景文字残影（梯度 6.97、残影峰幅度 16.5），双列菜单背景近乎纯色团（梯度 0.81、幅度 ~2.5）；浅色与 LTX 排序/标签同样成立（6.81 vs 0.72；3.16 vs 1.14）。即名义「单列 30dp 增强」实测反而比双列 18dp 更清晰（可能为 Haze `blurRadius` 语义/钳制或覆盖值未按预期生效，需主代理定位）。证据：`shots/022_type_menu_dark.png` vs `023_year_menu_dark.png`、`076_type_menu_light.png` vs `077_year_menu_light.png`、`057_ltx_sort_menu.png` vs `058_ltx_tag_menu.png`、`crop_022_menu_full.png` vs `crop_023_menu_full.png`、`logs/measurements.txt`。
  2. **长菜单定位覆盖胶囊/顶栏**：复现：123 热门→点「年份」→菜单顶缘 y=470（浅色 463），覆盖筛选胶囊底部 17px（4.9dp）/24px（6.9dp）；LTX 全部视频→点「片商」或「标签」→菜单顶缘被钳制到 y=223，整个筛选行（胶囊 y=348..487）被遮住并侵入标题行。根因：`AppDropdownMenu` 的 `menuBody` 无最大高度约束，内容超高时 `calculateInWindowDropdownPosition` 的 `maxY` 将菜单上移；本轮 8dp 下移只在菜单可完整放下时生效。短菜单（类型/女演员/罩杯）满足约 8dp 间距与不重叠，排序菜单不遮挡胶囊（约 2dp 间隙）。证据：`shots/crop_023_menu_top.png`、`shots/023_year_menu_dark.png`、`shots/077_year_menu_light.png`、`shots/056_ltx_studio_menu.png`、`shots/058_ltx_tag_menu.png`、`logs/measurements.txt`。
- 玻璃观感硬约束（README §1.1）复核：
  - 代码层：`lensStyle`/`lensContentStyle`/`alertStyle` 未改；`pillStyle` 未改；`menuStyle` 降低底色 alpha（0.78→0.72、0.84→0.80）并增强折射/细节/折叠折射/色散（未降低模糊半径，18/12dp 保持），单列额外 30/20dp；筛选胶囊复用 `buttonStyle` 新增玻璃层；`FloatingGlassHeader` 仅扩展第二行共用原玻璃背景。未发现删除玻璃层或提高不透明度的改动。
  - 视觉层：筛选胶囊玻璃、顶栏/筛选行穿透、切站透镜、底栏/站点胶囊按压与首轮一致；**但单列菜单在 30dp 覆盖后实测比双列 18dp 更清晰/更通透**，属于「模糊强度不一致」（已计入 FAIL 项 1），并非双列变实/变糊。
- 与主代理表述不一致处（如实记录）：
  1. PROGRESS 称「单列 30dp 增强模糊使单双列磨砂强度一致」：实测不一致且方向相反（单列更清晰，双列更磨砂）。
  2. PROGRESS 称「菜单相对顶栏底部下移 8dp 不再与胶囊重叠」：年份/LTX 片商/LTX 标签因高度钳制仍与胶囊重叠（年份约 5–7dp，LTX 片商/标签覆盖整个筛选行与部分标题行）；排序菜单实际仅低于胶囊底约 2dp。
  3. 主代理 `after/120`（单列）自身已可见背景文字残影，而 `after/121`（双列）为纯色团，与其「观感一致」结论不符。
- 观察（非本批判定项）：一次菜单打开状态下按返回键使应用退到后台（随后 `am start` 回前台菜单仍处于打开态），后续多次复测返回键均正常仅关闭菜单并停留前台；疑似 in-window overlay 返回键处理偶发未消费，记录供参考。另测试期间一次返回键退出应用时误触了另一个前台应用的空白区域（节点选择页，截图确认页面与选项未变化），随后立即切回本应用。
- 未覆盖 / 阻塞：
  - LTX 站搜索 `abp`、`mide` 均返回「未找到相关内容」（站点/接口限制），LTX 搜索结果长按不触发预览仅完成代码核对（`previewUrl` 仅 123 解析器赋值）。
  - 菜单模糊仅在深/浅 ULTRA 下实测（深色 STANDARD 覆盖底栏/胶囊按压）；NONE 档菜单样式未真机实测（仅验证筛选胶囊 NONE 回退实色）。
  - 关注/收藏「编辑排序」面板仅打开目视，未拖动行（避免改动用户排序）。
  - 设置列表布局的视觉生效用收藏「全部视频」验证（搜索/频道页未逐一复看，偏好切换已确认）。
- 用户数据与设备恢复状态（测试结束实测，2026-12-27 02:55 前后）：
  - 应用偏好（`verify3/recheck/pb_final.bin`）：`active_site_id=ltxjav`（LTX）、`dark_mode=DARK`、`liquid_glass_mode=ULTRA`、`tab_animation_mode=SLIDE`、`video_layout=GRID`、`app_lock_enabled=false`（`08 00`）、`secure_screen=false`（`08 00`）。
  - 系统：`user_rotation=0`、`accelerometer_rotation=0`、`stay_on_while_plugged_in=0`、`cmd uimode night`=no、竖屏；前台 `com.av123.video.debug/com.av123.video.LauncherIconBerry` 首页（深色 ULTRA + LTX，`shots/116_final_home_dark_ultra_ltx.png`）；`logcat -b crash` 0 行；PID=26979；正式包 `com.av123.video` 未动、debug 包数据保留。
  - 用户数据：女演员「关注/已关注」按钮全程未点；收藏夹未删除/重命名；排序面板未拖动；搜索历史仅测试新增 `abp`、`mide` 两条，测后已通过其删除图标移除并恢复为 `snos 011`、`snos 012`、`snos 010`、`snos 009`…（`shots/097_history_restored.png`）；搜索曾将 `active_site_id` 切到 123，已恢复 `ltxjav`。
  - 临时文件：`/sdcard/rckui.xml`、`/sdcard/rckshot.png` 已删除（`ls` 复核不存在）。Git 工作区仅 `PROGRESS.md`（主代理既有未提交更新）与本代理更新的 `VERIFY.md`；业务代码 0 修改。

---

### 批 2 与批 3 之间修复记录（38802a2 / 4a919eb / 6d4be87，2026-12-27）

- 状态：主代理实现与真机核验完成，待独立测试子代理复核（不代替独立复核 PASS）
- 提交范围：
  - `38802a2` `fix(ui): 统一菜单玻璃深度与深浅色参数、改为共享边缘液滴展开并将长列表切为三列`
  - `4a919eb` `feat(ui): 内容滚动区域上穿至状态栏下方并由悬浮玻璃顶栏统一承接状态栏渐进模糊`
  - `6d4be87` `fix(ui): 对齐排序菜单与按钮组外框、收紧单列菜单宽度并平滑顶栏模糊渐变边界`
- 证据目录：`.workbuddy-ai/glass-audit/batch2/inter/`、`inter2/`
- 核验要点（均已真机截图确认）：
  1. 菜单玻璃一致性（深/浅 ULTRA）：根因为 Haze 2.3.0 `GlassOptics.depth` 默认 `Responsive(64dp→0.65, 176dp→1.0)` 导致窄菜单漏出 15%～22.5% 清晰原图；显式 `Fixed(1f)` + 统一 `15dp`/`10dp`（略轻于旧年份 `18dp`/`12dp`）+ 对齐深浅色 `whitePoint`/`contrast`/`chromaMultiplier`/`ambientResponse` 后，深色（`inter/05..11`）与浅色（`inter/13..15`）所有菜单模糊与折射观感一致、无清晰文字残影。
  2. 菜单定位、像素级对齐与单列宽度：共享锚点顶/底边与左/右缘就地液滴展开；`6d4be87` 补偿 `GlassButtonGroup` 留白 `(4dp, -3dp)`、对齐圆角 `22dp`/`16dp` 并修复 `minY` 下推顶栏按钮 `6dp` 问题（`inter2/05_sort_corner_crop_aligned.png` 顶/左/右/圆角像素级重合）；单列最小宽度由 `128dp` 收紧至 `88dp`（筛选）/ `90dp`（排序），「女演员（全部/单人/多人）」无多余留白（`inter2/02_menu_actress_dark.png`）。
  3. LTX 长列表三列：`>30` 项自动切三列（`108dp×3=324dp`），`片商`（`inter/09_ltx_studio_3col_dark.png`）与 `标签`（`inter/10_ltx_tag_3col_dark.png`）绝大多数英文条目完整显示不截断。
  4. 内容上穿状态栏与渐变平滑（对照 `inter2/flclash_scrolled.png`）：`6d4be87` 将 `FLOATING_HEADER_OVERFLOW_HEIGHT` 拉长至 `48dp`、`fadeStart` 降至 `0.08f` 并改用长尾缓出 `CubicBezierEasing(0.32f, 0f, 0.16f, 1f)`；浅色首页（`inter2/07_home_scrolled_light_fixed.png`、`07_header_light_fixed_crop.png`）与深色频道页（`inter2/06_header_light_crop.png`）均已消除底部硬过渡界限。
  5. 构建与回归：`testDebugUnitTest`（132 类 / 831 用例 0 失败）、`compileDebugAndroidTestKotlin`、`compileReleaseKotlin`、`lintDebug`（98 条既有，无新增）、`assembleDebug` 与 `adb install -r` 全通过；`logcat -b crash` 0 行；设备已恢复深色 ULTRA LTX 首页（`inter2/08_final_dark_ltx.png`）。

#### 补充记录：关注二级页右侧液态玻璃、选站按钮与横条精修（eba1479，2026-12-27）

- 状态：已提交并完成主代理深色 ULTRA 真机核验（待独立测试子代理复核）
- 提交：`eba1479` `feat(ui): 补齐关注二级页右侧液态玻璃、彩色选站胶囊并精简横条文案`
- 改动文件：`GlassStyles.kt`、`FollowedScreen.kt`、`FollowedSplitContent.kt`、`strings.xml`
- 证据目录：`.workbuddy-ai/glass-audit/batch2/inter3/`（`01_all_updates_top_dark.png`、`02_all_updates_scrolled_dark.png`、`03_site_menu_dark.png`、`04_actress_top_dark.png`、`05_actress_scrolled_dark.png`）
- 核验要点（深色 ULTRA 真机截图确认）：
  1. 右侧顶栏液态玻璃：移除右侧 `Column` 的 `padding(top = topInset)`，改为全高 `Box` + 独立 `rightPaneHazeState` + 动态测高浮动横条（`PullToRefreshDefaults.Indicator` 同步加 `contentTopPadding`），视频列表滚动上穿至状态栏与顶栏下方，与左侧玻璃效果一致。
  2. 彩色液态玻璃与 `depth` 修复：`GlassStyles.tintedGlassStyle` 将 `containerColor`/`accentColor` 融入 Haze 光学层；初版真机滚动截图出现清晰背景文字残影（同 `menuStyle` 根因：Haze 2.3.0 默认 `depth = Responsive(64dp→0.65)`），补加 `depth = OpticalSizeValue.Fixed(1f)` + `MENU_BLUR_ULTRA`/`MENU_BLUR_STANDARD` 后，`LTX` 选站胶囊、「全部更新」横条与创作者横条均为均匀柔和磨砂玻璃、无清晰残影。
  3. 文案与空间精简：选站菜单 `跟随当前站（%1$s）` 改为 `跟随（%1$s）`（`03_site_menu_dark.png`）；「全部更新」横条改为 `%1$d 位更新 · %2$d 新视频` 且右侧仅保留 `28.dp` 圆形对勾徽标（`01/02`，实测 `78 位更新 · 271 新视频` 完整显示，亮色封面下星标与清除徽标清晰可辨）；创作者横条删除「查看主页」文字仅保留 `20.dp` 右箭头（`04/05`，实测 `32+ 个视频` 完整显示）。
  4. 构建与回归：`testDebugUnitTest`（132 类 / 831 用例 0 失败）、`compileDebugAndroidTestKotlin`、`compileReleaseKotlin`、`lintDebug`（98 条既有，0 新增；`headerHeightPx` 已改用 `mutableIntStateOf(0)`）、`installDebug` 全通过；`logcat -b crash` 0 行；浅色与 `STANDARD`/`NONE` 档待独立复核补测。

---

## 第 3 批（M8 性能）验证

- 状态：待验证
- 验证 commit / 改动文件：
- 是否违反全局硬约束（滚动期降级/降参数/删层等）：
- 独立复跑 `gfxinfo`（同一脚本：弹窗开合 + 3 次长滑 + 切页；深色 SLIDE）：

| 档位 | 总帧 | Janky | p50 | p90 | p95 | p99 | Missed Vsync | 相对基线 | 是否达标（p95≤30ms、Janky≤6%） |
|---|---|---|---|---|---|---|---|---|---|
| ULTRA |  |  |  |  |  |  |  | 基线 502/47/17/32/42/97/17 |  |
| STANDARD |  |  |  |  |  |  |  | 基线 502/41/16/29/38/105/16 |  |
| NONE |  |  |  |  |  |  |  | 基线 539/29/11/16/24/53/2 |  |

- 观感一致性（改前/改后同场景截图或像素 diff 路径 + 结论）：
- 白屏/闪烁/新崩溃检查：
- FAIL 项与复现：
- 未覆盖 / 阻塞：
- 设备恢复状态：

---

## 新发现问题（验证期间）

| 日期 | 批次 | 问题 | 严重级 | 是否已反馈主代理/用户 | 状态 |
|---|---|---|---|---|---|
| 2026-12-26 | 第 2 批 | M7 多列筛选菜单右侧仍留大片空白：外框 207dp（2×104dp），但内层 `Column(width(IntrinsicSize.Max))` 使权重列仅占约 134dp（列距 67dp），右侧空白约 94–99dp（占菜单宽 46–48%）；改前约 135dp/51%，占比几乎未改善（`verify/shots/33_top.png`、`52_top.png`、`after/28_filter_year_multi_dark.png`） | 中 | 是（VERIFY 判 M7 FAIL） | 待主代理修复（让内层填满外框或按内容收缩外框） |
| 2026-12-26 | 第 2 批 | M5 LTX 频道页为 5 维筛选（版本类型/分类/片商/标签/排序），动态等宽后标签被省略为「版...」「MA...」「全部...」（`verify/shots/66_top.png`）；123 热门与女演员索引 4 维页面正常 | 低 | 是（VERIFY 记录） | 待用户/主代理确认是否接受或调整 >4 维布局 |
| 2026-12-26 | 第 2 批 | 女演员索引页「罩杯」14+ 项超长下拉菜单贴顶显示并覆盖筛选栏与触发胶囊（既有 `AppDropdownMenu` 高度不足逻辑，非本批引入；M5 修复后该胶囊首次完整可点从而暴露，`verify/shots/37_actress_cup_light.png`） | 低 | 是（VERIFY 记录） | 既有行为，待确认是否优化 |
| 2026-12-26 | 第 2 批 | LTX 站（ltxjav.com）搜索 `abp` 返回 `HTTP 403`（`verify/shots/64_search_results_abp_dark.png`）；123 站搜索 `abp` 985 条、`abp 159` 940 条正常 | 低（站点/环境） | 是（VERIFY 记录） | 观察（非本批回归） |
| 2026-12-26 | 第 2 批 | 搜索结果卡片长按（900ms）未弹预览，而是触发点击进入详情页（`VideoGridCard` 未传 `onLongClick`，`verify/shots/46_search_longpress_light.png`）；与主代理「未接入」一致，但表现是误触进入详情而非无响应 | 低（既有） | 是（VERIFY 记录） | 既有功能空白 |
| 2026-12-26 | 第 2 批 | 第二次独立复核（`4256a0a`）：M7 多列筛选菜单已修复（深/浅外框 208dp = 2×104dp 列，内层铺满外框，末字右侧余量 62.6dp，无不可点击空白条），第 2 批复核结论 **PASS**（`verify2/shots/32/41`、`verify2/measurements.txt`） | — | 是 | 已修复并复核 PASS |
| 2026-12-26 | 第 2 批 | 搜索结果页「滚动穿透玻璃顶栏」实测不成立：内容 Box 先 `padding(top = FLOATING_HEADER_BAR_HEIGHT)` 再 `hazeSource`，卡片滚动被顶栏下沿留白隔开、未进入顶栏后方（浅色顶栏胶囊像素滚动前后恒为 (254,252,252)）；顶栏玻璃样式正常、属既有布局，非本批回归（`verify2/shots/54_search_scrolled_light.png`、`verify2/measurements.txt`） | 低（观察/描述偏差） | 是（VERIFY 记录） | 既有布局，待确认是否调整 |
| 2026-12-27 | 第 2 批追加 | 单列与双列弹出菜单模糊强度不一致：同屏同背景下单列（名义 30dp）比双列（18dp）更清晰、背景文字残影可见（深色梯度 6.97 vs 0.81、浅色 6.81 vs 0.72、LTX 排序/标签 3.16 vs 1.14；残影幅度 16.5 vs 2.5），与「单列增强模糊使观感一致」预期相反（`verify3/recheck/shots/022/023/076/077/057/058`、`logs/measurements.txt`；主代理 `after/120` vs `after/121` 同样可见） | 中 | 是（VERIFY 判追加整改 FAIL） | 已修复（`38802a2`：根因为 Haze 2.3.0 `GlassOptics.depth` 默认 `Responsive(64dp→0.65, 176dp→1.0)`，改为显式 `Fixed(1f)` 并统一深浅色与 `15/10dp` 模糊；待独立复核） |
| 2026-12-27 | 第 2 批追加 | 长菜单定位覆盖筛选胶囊/顶栏：年份（28 项）顶缘 y=470/463 覆盖胶囊底 17px/24px（4.9/6.9dp）；LTX 片商/标签长列表被钳制到 y=223，覆盖整个筛选行（胶囊 y=348..487）并侵入标题行；短菜单（类型/女演员/罩杯）间距约 8.6–8.9dp 正常，排序菜单仅低于胶囊底约 2dp（`verify3/recheck/shots/crop_023_menu_top.png`、`023/077/056/058`、`logs/measurements.txt`） | 中 | 是（VERIFY 判追加整改 FAIL） | 已修复（`d3bd729` + `38802a2`：改为共享锚点顶/底与左/右边缘就地液滴展开，LTX 片商/标签 >30 项改三列 `324dp`；待独立复核） |
| 2026-12-27 | 第 2→3 批间 | 批 2–3 间补充修复：内容上穿状态栏（对齐 FlClash，提交 `4a919eb`）、菜单统一/液滴展开/LTX 三列（提交 `38802a2`）及用户批注精修（排序菜单像素级对齐/单列去留白/顶栏模糊渐变平滑，提交 `6d4be87`）；真机深/浅色核验截图见 `.workbuddy-ai/glass-audit/batch2/inter{,2}/`；单测 132 类/831 用例全过、Lint 仍 98 条无新增、crash 0 | — | 是 | 已完成主代理验证，待独立复核 |
| 2026-12-27 | 第 2→3 批间 | 关注二级页右侧无液态玻璃（外层 `padding(top = topInset)` 阻断上穿）、选站胶囊与右侧横条无真实玻璃/缺 `depth = Fixed(1f)` 致残影及横条文案截断：已按用户要求修改并经深色 ULTRA 真机实测（提交 `eba1479`，截图 `.workbuddy-ai/glass-audit/batch2/inter3/`）；单测 132 类/831 用例全过、Lint 仍 98 条无新增、crash 0 | — | 是 | 已提交并完成主代理验证，待独立复核补测浅色与 STANDARD/NONE |
| 2026-12-27 | 第 2 批追加 | 追加整改其余项复核 PASS：切站横滑外扩透镜（深/浅）、M5 重做（88dp 玻璃胶囊/顶栏第二行/排序与重置/关键词重置/LTX 精简/罩杯两列完整）、女优标题日文名三入口、移除布局切换、L3 搜索穿透与 123 长按预览、首轮回归与构建（132 类/830 用例、Lint 仅 2 条既有、crash 0）；LTX 搜索无结果致 LTX 长按仅代码核对 | — | 是 | 记录（详见 VERIFY 第 2 批追加小节） |
| 2026-12-27 | 第 2 批追加 | 观察：一次菜单打开状态下按返回键应用退到后台（回前台菜单仍打开），后续多次复测返回键均正常仅关闭菜单；疑似 in-window overlay 返回键偶发未消费（`verify3/recheck/shots/024..027`） | 低 | 是（VERIFY 记录） | 待观察 |
