# 液态玻璃整改进度与工作交接（PROGRESS）

> 每个批次对话结束时**必须更新本文件**，作为下一批对话的唯一进度入口。
> 新对话开始顺序：`AGENTS.md` → 本文件 → `README.md`（问题与方案）→ `prompts.md`（本批提示词）→（如存在）`VERIFY.md`（上批独立验证记录）。
> **执行模式（已确定）**：多对话 + 对话内独立测试子代理——每批一个新对话；主代理实现/自测/提交并更新本文件后，按 `prompts.md` 文末模板派一个全新上下文的测试子代理复核（只写 `VERIFY.md`，不改业务代码）；FAIL 修复重测，PASS 后停下等用户确认再开下一批。
> **全局硬约束（2026-12-26 追加）：任何整改不得削弱液态玻璃观感**（不得降低透明度/折射/模糊/色散、不得删除玻璃层、不得用背景遮罩/提高不透明度换可读性、不得默认做滚动期降级）；可读性用文字颜色/字重/投影/描边与细边高光解决；性能只做零视觉变化优化；如必须取舍先给 A/B 截图由用户决定。详见 `README.md` §1.1。

## 总览

| 批次 | 范围 | 状态 | 提交 | 对话/日期 | 备注 |
|---|---|---|---|---|---|
| 第 0 批 | 探索性实测 + 方案落盘 | 已完成 | 未提交（文档新增） | 2026-12-26 | 报告见本目录 `README.md`，原始数据 `.workbuddy-ai/glass-audit/` |
| 第 1 批 | S1 播放崩溃（material3 依赖对齐） | 已完成 | `39a2d70` | 2026-12-26 | material3 对齐 1.5.0 + Slider/RangeSlider 最小适配；独立复核 PASS |
| 第 2 批 | 视觉组件整改（M1/M2/M5/M6/M7/L1/L3/N1）+ 用户反馈追加整改 | 追加整改已完成（含批 2–3 间菜单统一、对齐收紧、顶栏渐变平滑及关注二级页右侧液态玻璃/选站与横条精修，待独立复核） | `a17f1bf`..`eba1479`（21 笔） | 2026-12-27 | 首轮复核 PASS；批 2 FAIL 及用户批注复查项已于 `38802a2`/`4a919eb`/`6d4be87` 修复；关注二级页右侧玻璃、选站胶囊与横条文案精修已于 `eba1479` 提交并完成主代理深色 ULTRA 真机实测；截图见 `.workbuddy-ai/glass-audit/batch2/inter{,2,3}/` |
| 第 3 批 | M8 性能优化 | 待开始 | — | — | 依赖第 2 批最终样式 |

## 设备与基线

- 真机：`b67bb66c`（Android 15，1264×2780，560dpi，120Hz）；调试包 `com.av123.video.debug`（保留数据，不卸载正式包）。
- 真机测试前提：手机保持 USB 连接并授权调试、屏幕解锁且无安全锁屏（AI 无法通过 PIN/指纹）、测试期间尽量不操作手机（避免自动化点击误触其他应用）；debug 包默认 `secure_screen=false`、`app_lock_enabled=false`（若旧 debug 安装曾在 DataStore 持久化过 `secure_screen=true`，需在「设置 → 隐私与安全」关闭防截屏，否则截图全黑）；应用锁开启会弹系统生物识别，自动化测试保持关闭；不运行 `connectedAndroidTest`（可能卸载/清数据），只用 `installDebug` 覆盖安装保留数据。
- 目标恢复状态：**深色 + ULTRA + SLIDE + LTX（ltxjav）+ 原有常用设置**；应用锁未开；动画倍率 1；竖屏；`stay_on_while_plugged_in=0`。
- 性能基线（同一脚本：弹窗开合 + 3 次长滑 + 切页，深色 SLIDE；原始文件 `.workbuddy-ai/glass-audit/gfx_*.txt`）：

| 档位 | 总帧 | Janky | p50 | p90 | p95 | p99 | Missed Vsync |
|---|---|---|---|---|---|---|---|
| ULTRA | 502 | 47 (9.36%) | 17ms | 32ms | 42ms | 97ms | 17 |
| STANDARD | 502 | 41 (8.17%) | 16ms | 29ms | 38ms | 105ms | 16 |
| NONE | 539 | 29 (5.38%) | 11ms | 16ms | 24ms | 53ms | 2 |

## 第 1 批交接（S1）

- 状态：已完成（主代理自测通过 + 独立测试子代理复核 PASS）
- 提交：`39a2d701269e59effc04b4e486efedc3bbbc7b05`（`fix(player): 对齐 material3 版本修复播放控制层崩溃`，基线 `0630ff1`，未 push，仅 4 个代码/构建文件，作者 `daweishimisi11`）
- 改动文件：
  - `gradle/libs.versions.toml`：新增 `material3 = "1.5.0"`，`androidx-material3` 显式 `version.ref = "material3"`（Compose BOM 保持 `2026.09.00` 不变）。
  - `app/build.gradle.kts`：`dependencies.constraints` 增加 `androidx.compose.material3:material3` 与 `material3-android` 的 `1.5.0` 约束，覆盖 BOM 的 1.4.0 约束。
  - `app/src/main/java/com/av123/video/ui/components/player/PlayerControlComponents.kt`：1.5.0 移除自定义 `thumb`/`track` 的 `Slider(value=...)` 重载，最小改为 `rememberSliderState` + 组合期同步 `sliderState.value = currentValue`，保留原 `onValueChange`/`onValueChangeFinished`/`track`/`thumb` 与样式。
  - `app/src/main/java/com/av123/video/ui/screens/detail/DetailOfflineSheet.kt`：同一原因导致 `RangeSlider` 编译失败，最小改为 `rememberRangeSliderState` + 同步 `startValue`/`endValue`，交互逻辑不变。
- 依赖解析核对（compile/runtime material3 版本）：
  - 修复前（`--offline dependencyInsight`）：`debugCompileClasspath` = `material3:1.4.0` / `material3-android:1.4.0`；`debugRuntimeClasspath` = `material3:1.5.0` / `material3-android:1.5.0`；`debugAndroidTestCompileClasspath` = `1.4.0`（编译/运行分裂 1.4.0 vs 1.5.0）。
  - 修复后：`debugCompileClasspath`、`debugRuntimeClasspath`、`debugAndroidTestCompileClasspath` 的 `material3` 与 `material3-android` 均为 **1.5.0**；`debugAndroidTestRuntimeClasspath` 依赖树本身不含 `material3` / `material3-android`（dependencyInsight 对两者均返回 `No dependencies matching`，完整 dependencies 树亦无 material3 节点，经独立子代理复核确认，不存在版本分裂）；JetBrains `org.jetbrains.compose.material3:material3-android:1.13.0` 为 Haze 桥接自身坐标保持不变；`releaseCompileClasspath`/`releaseRuntimeClasspath` 也均为 1.5.0。
- 编译/单测/安装：`./gradlew --offline :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest` BUILD SUCCESSFUL（单测 130 类 / 823 用例，0 failures / 0 errors / 0 skipped）；`installDebug` 覆盖安装 `com.av123.video.debug`（1.2.0-debug，versionCode=2）成功且保留数据，正式包 `com.av123.video`（2.3.1，versionCode=78）未动。
- 验证结果（播放/PiP/旋转/全屏/crash 日志/是否仍因崩溃切回后台浏览器）：
  - 详情页点播放：控制层立即渲染（圆点/轨道/按钮/`PlayerProgressSlider` 全部正常），不再触发 `NoSuchMethodError`。LTX 条目 `ZEX-201-L` 抓流超时 HTTP 403（解析环境限制、非崩溃），故改用 123 站可播条目 `FC2-PPV-5028578` 完成播放链路验证。
  - 起播/暂停/恢复/拖动：起播推进正常；暂停后 `▶` 图标显示、3 秒内 `02:12` 完全冻结（两张截图字节一致）；恢复后 `||` 且时间推进至 `02:13`；拖动进度条从 `02:13` 跳转至 `49:40 / 1:14:57`，粉色已播轨道与圆点同步。
  - 全屏进出：内嵌全屏按钮与全屏内 `退出全屏` 按钮、返回键退出均验证通过；全屏（横屏 2780×1264）内控制层渲染、暂停/恢复（`51:30` 冻结后恢复）、按住圆点拖动（拖动中抓到 `-43s` 相对气泡与轨道跟手）均正常。
  - 横竖屏旋转：`user_rotation 1` 切横屏（orientation=1）与 `user_rotation 0` 回竖屏（orientation=0）均正常渲染无崩溃；测后已恢复 `user_rotation=0`。
  - PiP：全屏内点 `画中画` 成功进入系统画中画（Task `mode=pinned`、`mLastReportedPictureInPictureMode=true`、桌面右下悬浮小窗 `Rect(517, 2279 - 1208, 2668)` 正常出画面、小窗系统控制按钮齐全）；退出 PiP 拉回全屏任务并返回内嵌正常。
  - crash 与切回浏览器：全程测试进程 PID 固定 `27143` 未重启；`logcat -b crash` 最终为 **0 条**，主日志尾部 0 条 `FATAL EXCEPTION` / `NoSuchMethodError`；`mCurrentFocus`/`topResumedActivity` 始终为 `com.av123.video.debug`，**未再因崩溃切回后台 Via 浏览器**。
  - 基础回归：首页、我的（含我的收藏夹与收藏入口）、关注分组页、搜索入口冒烟可用，无新增崩溃。
- 截图/日志路径（仓库根目录下 `.workbuddy-ai/glass-audit/batch1/`）：
  - 依赖解析：`dep_before_*.txt`、`dep_after_*.txt`、`dep_after_at_runtime_android.txt`；编译/单测/安装：`build_and_unit_test.txt`、`install_debug.txt`；崩溃日志：`crash_log_before.txt`、`crash_log_after_main.txt`（0 行）、`logcat_main_tail.txt`。
  - 关键截图（`shots/` 子目录）：`07_controls_shown.png`（控制层首现不崩）、`15_resumed.png`（恢复播放 02:13）、`16_after_seek_drag.png`（拖动跳至 49:40）、`09_pause_A.png`/`09_pause_B.png`（暂停冻结）、`20_fullscreen_controls.png`（全屏控制层）、`25_fullscreen_drag_mid.png`（全屏拖动中 `-43s` 气泡）、`29_pip_window_check.png`（桌面 PiP 悬浮窗）、`30_pip_controls.png`（PiP 系统按钮）、`33_back_inline_portrait.png`（退出全屏回内嵌）、`34_user_rotation_land.png`/`35_user_rotation_port.png`（横竖屏旋转）、`41_final_home_state.png`（结束时首页 LTX 深色状态）。
- 独立测试子代理复核：**PASS**（证据见 `VERIFY.md` 第 1 批小节，路径：`docs/plans/v2.4.0-liquid-glass-explore/VERIFY.md`；子代理独立证据目录：`.workbuddy-ai/glass-audit/batch1/verify/`）。子代理独立重跑 `installDebug`（保留数据，PID 全程 497 未变）、双端 + androidTestCompile 依赖核对均为 1.5.0；LTX（`SDMU-472-L`）与 123（`FC2-PPV-5028578`）均成功起播，暂停 `56:05` 冻结、恢复至 `56:22`、拖动跳至 `49:09`；附加验证离线区间 `RangeSlider` 双滑块正常渲染未崩；PiP `mode=pinned`/`rootPinnedTask` 与桌面小窗正常；横竖屏、全屏进出回竖屏、crash 缓冲 0 行、未切回浏览器、首页/我的/收藏/搜索（`abp` 985 条结果）回归全部 PASS；第 2、3 批及模板其余部分逐字未动。
- 偏差与遗留：
  - 改动范围比提示词多 1 个文件（`DetailOfflineSheet.kt`）：因 material3 1.5.0 同步移除了带 `track` 的 `RangeSlider(value=...)` 重载导致 `:app:compileDebugKotlin` 失败，只做同类最小签名桥接（不改交互与视觉）。
  - `README.md` S1 方案第 5 点「CI/Gradle 依赖一致性校验任务」未加入：按 §3「只改依赖对齐与必要的 Slider 签名适配」保持最小改动，留作后续可选加固项。
  - 既有非 S1 现象（未改动）：系统关闭自动旋转（`accelerometer_rotation=0`）时，`PlayerHelpers.resolveFullscreenOrientation(landscape=false)` 返回 `SCREEN_ORIENTATION_UNSPECIFIED`，主代理自测中退出全屏回内嵌后窗口曾暂留横屏（重进任务后回到竖屏；子代理复测全屏退出正常回竖屏内嵌）。另主代理与子代理均遇到横屏全屏首次点 `画中画` 仅隐藏控制层、第二次点击即进入 pinned 的非崩溃现象，原因未深入定位，留后续观察，不影响本批 PASS 结论。
  - 交接文档（`PROGRESS.md` 与 `VERIFY.md`）按 `prompts.md` 流程在代码提交后更新，保留在工作区未单独 commit（避免混入 `fix(player)` 提交），下一批对话直接读取文件即可。
- 结束时设备状态：`b67bb66c` 保持 USB 连接解锁亮屏，应用内为 `dark_mode=DARK` + `liquid_glass_mode=ULTRA` + `tab_animation_mode=SLIDE` + `active_site_id=ltxjav`（LTX），`app_lock_enabled=false`、`secure_screen=false`；系统 `cmd uimode night`=no（`ui_night_mode=1`）、`accelerometer_rotation=0`、`user_rotation=0`、`animator_duration_scale=1`、`stay_on_while_plugged_in=0`，竖屏，前台停在 debug 包首页（子代理结束后 PID=497 无重启，进程未动）；正式包 `com.av123.video` 与 `expg` 未动；双方推到 `/sdcard` 与 `/data/local/tmp` 的临时 XML 均已删除。

## 第 2 批交接（视觉组件整改）

- 状态：首轮已完成（第二次独立复核 PASS）；2026-12-27 用户反馈追加整改：独立复核 2 项 FAIL 中，长菜单定位已由 `d3bd729` 修复，**菜单单/双列模糊一致性按用户指示停止改动、交由另一 AI 处理**；其余追加项均 PASS（详见下方「第 2 批追加整改」小节）
- 完成清单：`[x] M1  [x] M2  [x] M5  [x] M6  [x] M7  [x] L1  [x] L3  [x] N1`
- 提交（按组件，均简体中文、未 push、作者 `daweishimisi11`）：
  1. `a17f1bf` `fix(ui): 调整 ULTRA 底栏透镜内容层绘制顺序并增强标签可读性`（M1/M2：`FloatingGlassDock.kt`）
  2. `44a749b` `fix(ui): 增强浅色 ULTRA 抬起透镜边界可辨性`（L1：`GlassStyles.kt` 仅 `lensStyle`）
  3. `c25f645` `feat(ui): 站点切换胶囊改为底栏同源液态玻璃并调整比例`（M6：`GlassStyles.kt` 抽取 `pillStyleInternal`/`switcherPillStyle` + `SiteSwitcherPill.kt`）
  4. `6c6ecfe` `feat(ui): 重排筛选栏为等宽双行胶囊并收紧下拉菜单宽度`（M5/M7 菜单宽度与选项可读性：`ChannelFilterComponents.kt`）
  5. `854e7ba` `fix(ui): 增强菜单与操作表文字可读性并补充浮层细边`（M7：`AppModalOverlays.kt`、`FavoritesSheets.kt`、`DetailScreen.kt`、`FollowedScreen.kt`、`ChannelVideoComponents.kt`）
  6. `d994f3b` `feat(ui): 搜索顶栏输入框玻璃化并接入站点胶囊玻璃态`（L3 + 搜索结果页站点胶囊 `hazeState` 接入：`SearchScreen.kt`）
  7. `bb52ac9` `fix(ui): 优化编辑排序面板行容器底色与细边`（N1：`GroupSortSheet.kt`）
  8. `4256a0a` `fix(ui): 修复多列筛选菜单右侧留白并优化五维筛选紧凑布局`（首次独立复核 M7 FAIL 修复：多列选项改固定 104dp 列宽使内层撑满 208dp 外框；维度 >4 时隐藏箭头并收紧内边距/字号，LTX 五维筛选不截断）
- 每项改动与验收截图路径（全部原始截图在 `.workbuddy-ai/glass-audit/batch2/{before,after}/`，局部裁切在 `crops/`，日志在 `logs/`；下述 `before/` `after/` 均指该目录）：
  - M1：`FloatingGlassDock.kt` 内层 `ClipOp.Intersect` 透镜裁剪中，将 ULTRA `lensContentGlassStyle` 层（offset/clip/graphicsLayer alpha=lift×0.65 原样）移到 `DockItemsRow` 之前绘制；`GlassStyles.lensContentStyle` 全部光学参数（折射 0.36、blur 1dp、detail 0.42、色散 0.10、whitePoint 0.08/0.02）未改。同背景 A/B：`before/61_ab_dock_press_dark_ultra.png`、`before/62_ab_dock_drag_dark_ultra.png` vs `after/65_ab_dock_press_dark_ultra.png`、`after/66_ab_dock_drag_dark_ultra.png`（深色 ULTRA 首页同滚动位置）；浅色：`before/66_ab_dock_press_light_ultra.png` vs `after/61_ab_dock_press_light_ultra.png`；裁切对照 `crops/before_61_ab_dock_press_dark_ultra.png` / `crops/after_65_ab_dock_press_dark_ultra.png`、`crops/before_66_ab_dock_press_light_ultra.png` / `crops/after_61_ab_dock_press_light_ultra.png`。改后 ULTRA 按压/拖动透镜内图标与文字由灰粉冲淡恢复为清晰 primary，透镜背景折射/色散区域与改前同背景一致。
  - M2：未改任何玻璃参数；外层未选中标签 `onSurfaceVariant → onSurface` + 极轻文字投影（深色黑 0.45/blur 3.5dp，浅色黑 0.24/blur 3dp，偏移 0.5dp），选中内层不变。证据同上 A/B 及 `before/05_dock_press_home_dark_standard.png` / `after/50_dock_press_home_dark_standard.png`（STANDARD 深色对照）、`after/49_home_dark_standard_static.png`。
  - M5：`VideoFilterBar` 移除横向滚动与竖分隔线，改为 `Row(spacedBy(6.dp), padding 16dp)` 内 `groups.forEach { FilterDropdown(weight(1f)) }`；胶囊为双行（上行 10sp 维度名+12dp 箭头、下行 12sp 当前值单行省略，非默认选中 `primaryContainer`/`primary` 高亮），`hasActive` 时尾部 30dp 重置图标（保留 onReset）。123 频道热门页实际 4 维（类型/年份/女演员/排序）、女演员索引页 4 维（身高/罩杯/年龄/排序）均一行完整可见：`before/30_channel_hot_dark_ultra.png` vs `after/26_channel_hot_dark_ultra.png`、`before/33_actress_index_dark.png` vs `after/29_actress_index_dark_ultra.png`；浅色：`before/45_channel_hot_light_ultra.png` vs `after/09_channel_hot_light_ultra.png`、`before/48_actress_index_light_ultra.png` vs `after/12_actress_index_light_ultra.png`。
  - M6：`GlassStyles` 抽取 `pillStyleInternal`（底栏 `pillStyle` 参数逐项不变）并新增 `switcherPillStyle`：ULTRA 保持原底色 alpha 深 0.58/浅 0.74，折射提升至 0.40/0.32、blur 14dp、detail 0.48、色散 0.08/0.05、contentNormalBlend 0.28/0.20 等（与底栏同源）；STANDARD alpha 0.58/0.80、折射 0.24、blur 10dp。`SiteSwitcherPill` 高度 34→38dp、单槽 43dp、总宽 92dp（双站）；静止选中态改 `primaryContainer` 玻璃胶囊（深 0.62/浅 0.78），抬起/拖动透明化（深 0.08/浅 0.20）并保留外扩 4dp、selectionFraction、果冻、橡皮筋、双层裁剪；未选中文字 `onSurface`+轻投影，内层抬起 `lerp(primary, onSurface, lift)` + 随 lift 渐显投影。搜索页胶囊接入 `pageHazeState`。证据：首页深色 `before/63_ab_pill_press_dark_ultra.png`、`before/64_ab_pill_drag_dark_ultra.png` vs `after/67_ab_pill_press_dark_ultra.png`、`after/68_ab_pill_drag_dark_ultra.png`；首页浅色 `before/67_ab_pill_press_light_ultra.png`、`before/68_ab_pill_drag_light_ultra.png` vs `after/62_ab_pill_press_light_ultra.png`、`after/63_ab_pill_drag_light_ultra.png`；分栏页 `after/46_channels_123_dark_ultra.png`、`after/47_channels_pill_press_dark_ultra.png`、`after/48_channels_pill_drag_dark_ultra.png`；搜索页 `after/37_search_results_abp_123_dark_ultra.png`、`after/38_search_pill_press_dark_ultra.png`、`after/39_search_pill_drag_dark_ultra.png`；STANDARD `after/51_home_dark_standard_scrolled.png`、`after/52_pill_press_dark_standard.png`。
  - M7：`menuStyle`/`alertStyle` 全部参数未改（alpha 仍 0.78/0.84、0.80/0.86，blur 18/22dp 等）；新增 `appOverlayTextShadow()`（仅深色黑 0.5/blur 4dp）用于筛选选项、收藏夹操作表、详情/女演员/关注偏好菜单，选中项 primary+SemiBold；菜单/弹窗/底部面板玻璃容器加 0.5dp `outlineVariant alpha 0.18` 细边。菜单宽度：单列 `widthIn(min=128dp,max=240dp)`、选项 padding 12dp；多列 `columns*104dp`（2 列 208dp，原 264dp）。证据：单列 `before/31_filter_dropdown_type_dark.png` vs `after/27_filter_type_dark.png`、`before/46_filter_type_light.png` vs `after/10_filter_type_light.png`；多列 `before/32_filter_dropdown_year_multi_dark.png` vs `after/28_filter_year_multi_dark.png`、`before/47_filter_year_multi_light.png` vs `after/11_filter_year_multi_light.png`；操作表 `before/38_favorites_folder_menu_dark.png` vs `after/33_favorites_folder_menu_dark.png`、`before/52_favorites_folder_menu_light.png` vs `after/16_favorites_folder_menu_light.png`。
  - L1：`GlassStyles.lensStyle` ULTRA 浅色背景 alpha 保持 0.18、折射 0.66/色散 0.20/blur 3dp 不变；仅浅色 `edgeOutline` 加 0.5dp `outlineVariant alpha 0.40`（strength 0.7）、specular 0.18→0.22、edgeShadow 0.14→0.18；深色分支不变。证据：浅色 A/B `before/66_ab_dock_press_light_ultra.png` vs `after/61_ab_dock_press_light_ultra.png` 及 `crops/before_66_ab_dock_press_light_ultra.png` / `crops/after_61_ab_dock_press_light_ultra.png`。
  - L3：`SearchScreen` 输入框 42dp 胶囊改用 `GlassStyles.buttonStyle` + `hazeGlass(HazeInput.Sources(pageHazeState))`（NONE 回退 `surfaceVariant`），保留输入/占位/清除按钮；清空按钮 tint 改 `onSurface`。证据：深色输入 `before/20_search_input_dark_ultra.png` vs `after/34_search_input_dark_ultra.png`、`after/35_search_input_abp_dark_ultra.png`；浅色输入 `before/42_search_input_light_ultra.png` vs `after/17_search_input_light_ultra.png`；结果页「abp」985 条 `after/36_search_results_abp_dark_ultra.png`、滚动穿透 `after/40_search_scrolled_dark_ultra.png`、清空回历史、GlassButtonGroup 顶栏按钮正常；「abp 159」940 条 `after/44_search_results_abp159_dark_ultra.png`、浅色结果 `after/19_search_results_light_ultra.png`。
  - N1：`GroupSortSheet.kt` 行容器仅替换底色：`surfaceContainerHigh` alpha 深 0.55/浅 0.78 + 0.5dp `outlineVariant alpha 0.18` 细边；行高 58dp、圆角、拖拽逻辑与面板 `AppModalBottomSheet` 玻璃参数均未改。证据：收藏夹深 `before/36_group_sort_favorites_dark.png` vs `after/31_group_sort_favorites_dark.png`；关注深 `before/37_group_sort_followed_dark.png` vs `after/32_group_sort_followed_dark.png`；收藏夹浅 `before/50_group_sort_favorites_light.png` vs `after/14_group_sort_favorites_light.png`；关注浅 `before/51_group_sort_followed_light.png` vs `after/15_group_sort_followed_light.png`。
- 玻璃观感未削弱确认（改前/改后同场景对比截图路径 + 结论）：
  - 为获得严格同背景 A/B，主代理临时用基线 commit `39a2d70` 在独立 git worktree 构建同包名 debug APK 覆盖安装（保留数据）截取 `before/60_ab_*`～`68_ab_*`，随后重新安装当前 HEAD 构建并截取 `after/60_ab_*`～`68_ab_*`；临时 worktree 已删除。
  - 结论：M1/M2/M6/L1 改前改后同背景对比中，底栏胶囊/透镜与站点胶囊的模糊层次、背景折射、色散与通透度未削弱（相关 `GlassStyles` 光学参数只增不减、`menuStyle`/`alertStyle`/`lensStyle` 浅色 alpha 未提高）；可读性提升全部来自绘制顺序与文字颜色/投影/细边。M7 菜单/操作表前后对比通透度与模糊层次一致，仅增加细边与文字投影。
- 未完成/调整方案及原因（偏差）：
  - M5：频道热门页实测为 4 个维度（类型/年份/女演员/排序），布局改为按 `groups` 动态等宽而非写死 4 个；`hasActive` 时尾部保留 30dp 重置图标（否则重置逻辑丢失），此时 4 个胶囊仍等宽收缩；下拉菜单仍锚定各胶囊下方。
  - M6：`switcherPillStyle` ULTRA 保留原 alpha 0.58/0.74（未直接沿用底栏 0.42/0.66，避免争议“低于原值”），折射/模糊/色散/细节/通透混合参数提升到底栏同源水平；浅色抬起透镜保留 20% `primaryContainer` 轻底色（改前为 primary 14%），以便亮/暗封面上的深色字可读，容器玻璃参数不变；搜索页胶囊因位于 `hazeSource` 子树内，直接传入 `pageHazeState` 实测采样正常。
  - M7：为覆盖“菜单/操作表”而非仅筛选菜单，额外对详情页/女演员页/关注偏好 `DropdownMenuItem` 文字与收藏夹 `SheetActionRow` 加轻投影，并在 `AppDropdownMenu`/`AppAlertDialog`/`AppModalBottomSheet` 玻璃容器加 0.5dp 细边；未改动任何玻璃光学参数。
  - L3：搜索结果页 `VideoGridCard` 未传 `onLongClick`，长按预览在搜索页本就未接入（既有行为，非本批回归），本次未新增功能；滚动穿透、清空、GlassButtonGroup、站点胶囊均已验证。
  - N1：拖拽行保留原 8dp 阴影，未额外叠加 `primaryContainer` tint。
- 遗留问题（均为既有行为/环境现象，本批未改，非阻塞）：
  - 搜索结果页 `VideoGridCard` 未接入 `onLongClick`：长按直接触发点击进入详情，未接入长按预览（既有功能空白，待用户决定是否后续补接入）。
  - 搜索页滚动内容顶部有 `FLOATING_HEADER_BAR_HEIGHT` 留白且在 `hazeSource` 之前，滚动内容不会穿到玻璃顶栏后方（既有布局，本次未改；L3 仅验证滚动/清空/按钮组/站点胶囊正常）。
  - LTX 站搜索 `abp` 返回 HTTP 403（站点/环境限制，123 站正常返回 985 条）；女演员页「罩杯」超长菜单会贴顶并覆盖筛选栏（既有 `AppDropdownMenu` 避让逻辑，非本批引入）。
  - 自动化测试提交过 `abp`、`abp 159` 与误输入 `59abp`（已删除该条），搜索历史前两项顺序因“搜索即置顶”略有变化（复核子代理已恢复原顺序）；站点/主题/玻璃档位/动画模式均已恢复。
  - 非 A/B 的部分 before 截图与 after 截图因首页信息流刷新/站点切换背景不同；关键玻璃项已用同背景 A/B 对补齐（A/B 对垂直滚动偏移约 10px，属自动化滚动误差，不影响定性结论）。
- 独立测试子代理复核：**PASS**（证据见 `docs/plans/v2.4.0-liquid-glass-explore/VERIFY.md` 第 2 批小节；子代理独立证据目录 `.workbuddy-ai/glass-audit/batch2/verify/` 与 `verify2/`）。
  - 首次复核（`a17f1bf`..`bb52ac9`）：FAIL（仅 M7 多列筛选菜单：外框 207dp 但内层列宽仅占约 134dp，右侧留白约 94–99dp；其余 M1/M2/M5/M6/L1/L3/N1 与回归均 PASS）。
  - 修复：`4256a0a` 多列选项改固定 104dp 列宽使内层撑满 208dp 外框，并优化 >4 维筛选紧凑布局（LTX 五维完整显示）。主代理复测证据 `after/70_filter_year_multi_dark_fixed.png`、`after/71_channel_ltx_5filters_dark.png`、`crops/after_71_filters_top.png`。
  - 第二次全新上下文复核（`a17f1bf`..`4256a0a`，HEAD=`4256a0a`）：**PASS**（无 FAIL 项）。独立核对 8 笔提交 / 11 个文件（+363/-202）；`testDebugUnitTest` 强制重跑 130 类/823 用例 0 失败、`compileDebugAndroidTestKotlin`、`compileReleaseKotlin`、`lintDebug` 成功（98 条既有、改动文件 0 条）；独立 `installDebug` 保留数据；M1/M2/M5/M6/M7/L1/L3/N1 全 PASS；M7 深/浅多列菜单外框 208dp、两列 clickable 行各 104dp 铺满到右缘，首次 94–99dp 空白条消除；玻璃观感硬约束通过（`lensStyle` 浅色 alpha 仍 0.18、`lensContentStyle`/`menuStyle`/`alertStyle` 参数未改、`pillStyle` 抽取等价、`switcherPillStyle` 仅增强）；`logcat -b crash` 0 行；用户数据未破坏（关注未动、收藏夹未改名/删除、搜索历史已恢复原顺序）。
- 回归测试（单测/编译/lint/真机）：
  - `./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug` → `BUILD SUCCESSFUL`；单测 130 类 / 823 用例，0 failures / 0 errors / 0 skipped；Lint 在改动文件上 0 条问题（项目既有 98 条未动）。
  - 真机 `b67bb66c` 覆盖安装 debug 包（修复 `4256a0a` 后重新编译安装与独立复核 `installDebug` 均保留数据：`firstInstallTime` 保持 2026-12-26 00:44:02，最终 `lastUpdateTime=2026-12-26 22:56:16`；正式包未动）；`logcat -b crash` 0 行；覆盖：底栏按压/拖动/切页（深/浅 ULTRA 与深色 STANDARD）、站点胶囊拖拽/横滑/抬起（首页/分栏/搜索，深/浅 ULTRA 与深色 STANDARD）、筛选栏 4 项与单/多列下拉（123 热门与女演员索引，深/浅；LTX 五维筛选深色）、菜单宽度、收藏夹/关注排序面板（深/浅）、搜索输入/结果/滚动/清空（abp、abp 159）。
- 结束时设备状态：`b67bb66c` 解锁亮屏，前台 `com.av123.video.debug` 首页（LTX），`dark_mode=DARK`、`liquid_glass_mode=ULTRA`、`tab_animation_mode=SLIDE`、`active_site_id=ltxjav`、`app_lock_enabled=false`、`secure_screen=false`；系统 `cmd uimode night`=no、`user_rotation=0`、`accelerometer_rotation=0`、`animator_duration_scale` 未改（null/默认 1）、`stay_on_while_plugged_in=0`；临时文件 `/sdcard/ui.xml`、`/sdcard/b2shot.png`、`/sdcard/g.png` 已清理。

### 第 2 批追加整改（用户反馈轮，2026-12-27）

- 状态：主代理实现/自测完成，待全新独立测试子代理复核
- 追加提交（基线 `4256a0a`，均简体中文、未 push、作者 `daweishimisi11`）：
  1. `61dfd61` `feat(ui): 站点胶囊切站横滑时联动外扩透明透镜`（`SiteSwitcherPill.kt` + `SiteNavigationComponentsTest.kt`）
  2. `f8be1e3` `feat(ui): 悬浮玻璃顶栏支持内嵌玻璃第二行内容`（`FloatingGlassHeader.kt`）
  3. `8534046` `feat(channels): 频道与女优页顶栏玻璃化并重排筛选排序布局`（`ChannelScreen.kt`、`ChannelFilterComponents.kt`、`ChannelComponents.kt`、`ChannelViewModel.kt`、`ChannelVideoComponents.kt`、`DetailScreen.kt`、`FollowedScreen.kt`、新增 `ActressHeaderTitleTest.kt`/`ChannelFilterResetTest.kt`）
  4. `df852fc` `feat(channels): 移除 LTX 视频流版本类型与分类筛选`（`LtxJavParsers.kt` + `LtxJavParsersTest.kt`）
  5. `adfa5da` `feat(search): 搜索页滚动穿透玻璃顶栏并补齐长按预览`（`SearchScreen.kt`）
  6. `8ebaea4` `fix(favorites): 移除收藏页顶栏单双列切换按钮`（`FavoritesComponents.kt`）
  7. `646a5d8` `fix(ui): 统一弹出菜单玻璃模糊与折射并修正对齐定位`（`GlassStyles.kt`、`AppModalOverlays.kt`、`ChannelFilterComponents.kt`、`ChannelScreen.kt`、`InWindowOverlayStackTest.kt`）
  8. `3909234` `fix(ui): 恢复单列菜单布局并统一单双列菜单模糊强度`（`GlassStyles.kt`、`AppModalOverlays.kt`、`ChannelFilterComponents.kt`；按用户追加要求：选项少的恢复单列 128-240dp，仅 >12 项保持两列 208dp；单列菜单默认增强模糊 ULTRA 30dp / STANDARD 20dp，双列显式使用基础模糊 18dp / 12dp，使磨砂强度一致）
  9. `d3bd729` `fix(ui): 限制长下拉菜单高度避免覆盖顶栏与筛选行`（`AppModalOverlays.kt`：按锚点上下可用空间限制菜单最大高度并内部滚动，长列表不再向上翻转/被钳制到顶部遮挡胶囊与标题行）
- 用户反馈逐项处理与截图证据（路径均为 `.workbuddy-ai/glass-audit/batch2/after/` 或 `crops/`）：
  - 切站横滑外扩透镜：`SiteSwitcherPill` 在外部 Pager `selectionFraction` 离开整槽位时按 `switcherSwipeLift` 抬起透明外扩透镜，回到槽位平滑落回（保留点击/拖动原有效果）。证据：`after/96_home_swipe_mid_pill_lift_light.png`、`crops/after_96_pill_swipe_mid.png`；单测 `switcherSwipeLift_liftsOnlyBetweenSlots`。
  - M5 重做（固定宽度 + 顶栏玻璃化 + 排序/重置进标题旁）：筛选胶囊固定 `88dp` 等宽左对齐、不再拉伸填满整行、不随重置按钮挤压；排序（固定 82dp 玻璃胶囊按钮）与重置（玻璃图标按钮）移到标题右侧玻璃组内，仅筛选维度激活或搜索词非空时显示重置；筛选胶囊改为玻璃胶囊（`GlassStyles.buttonStyle + hazeGlass`，NONE 回退实色）；筛选胶囊行嵌入 `FloatingGlassHeader` 第二行，与标题共用同一块玻璃背景，内容 `contentPadding top = 顶栏+筛选行` 滚动穿过顶栏下方。清除筛选保留当前排序（`buildResetFilterSelections` + 单测）。证据：浅色 `after/83_channel_hot_light_new.png`、`after/84_channel_hot_light_scrolled.png`、`after/85_actress_index_light_new.png`、`after/86_actress_index_light_scrolled.png`、`after/88_actress_detail_light_new.png`、`after/90_ltx_idol_index_light_new.png`；深色 `after/98_channel_hot_dark_new.png`、`after/99_channel_hot_dark_scrolled_new.png`、`after/100_channel_filter_active_dark_new.png`、`after/102_channel_hot_dark_glass_capsules.png`、`crops/after_102_header_glass.png`、`crops/after_104_active_header.png`；筛选胶囊玻璃对比 `before/81_channel_hot_dark_new.png`（实色）→ `after/102...`（玻璃）。
  - LTX 创作者索引无筛选只有排序：排序进顶栏后不再出现大横条（`after/90_ltx_idol_index_light_new.png`）；LTX 视频流移除「版本类型」「分类」筛选，仅保留片商/标签/排序（`after/89_channel_ltx_light_new.png`；`LtxJavParsersTest` 更新断言 `filters == [studio, tag, sort]`）。
  - 女优详情标题：统一显示日文名（`resolveActressHeaderTitle` 优先资料日文名，其次从 `英文 (日文)` 路由标题提取，来源页改为传日文名：`DetailScreen`/`FollowedScreen`/女演员索引）；标题不再显示「x 个视频」；筛选移入顶栏玻璃第二行。证据 `after/88_actress_detail_light_new.png`。
  - 移除单双列切换按钮：`ChannelScreen`、`SearchScreen`、`FavoritesComponents` 顶栏均移除 `VideoLayoutToggle`（仅保留设置中的列表布局）；`after/91_search_idle_light_new.png`、`after/108_favorites_header_dark_new.png`。
  - 罩杯超长菜单贴顶：筛选菜单统一 2 列（208dp），罩杯 A~P（20 项）10 行完整展示在筛选行下方不再覆盖顶栏（`after/87_actress_cup_menu_light.png`）。
  - L3 搜索页玻璃与结果页：移除搜索内容顶栏外留白（改为各 surface 内容内边距），结果卡片滚动穿过玻璃顶栏，返回/输入框/搜索按钮可见背后卡片折射模糊（`after/91_search_idle_light_new.png`、`after/92_search_ltx_abp_light_new.png`、`after/94_search_123_results_light_new.png`）；搜索结果卡片接入长按预览（有 `previewUrl` 的视频如 123 生效，LTX 无 previewUrl 不触发，`after/95_search_longpress_preview_light_new.png`）。
  - 菜单玻璃统一与定位：筛选/排序菜单恢复「选项少单列（128–240dp）、>12 项两列（208dp）」；单列菜单经 `AppDropdownMenu` 默认增强模糊（ULTRA 30dp / STANDARD 20dp），双列显式基础模糊（18dp / 12dp），两种菜单磨砂强度观感一致（对比 `crops/120_type_menu_single_blur30.png` vs `crops/121_year_menu_2col.png`）；`menuStyle` 增强折射/细节折射/折叠折射/色散并适度降低底色 alpha（ULTRA 深 0.78→0.72 / 浅 0.84→0.80，折射 0.20→0.34、heightFraction 0.14→0.20、detail 0.38、fold 0.18、色散 0.04→0.06；STANDARD 折射 0.14→0.20 + detail 0.24）；移除 `AppDropdownMenu` 外围 0.5dp 细边；右侧放不下时菜单右缘对齐触发胶囊右缘；菜单相对顶栏底部下移 8dp 不再与胶囊重叠。证据：`after/120_type_menu_single_blur30.png`、`after/121_year_menu_2col.png`、`after/116_type_menu_2col_dark.png`（历史两列版）、`after/117_year_menu_2col_dark.png`、`crops/after_114_sort_menu_glass_dark.png`。
- 玻璃观感未削弱确认：筛选胶囊新增玻璃层（复用 `buttonStyle`，不改既有玻璃参数）；菜单 `menuStyle` 仅增强折射/色散/降低底色不透明度（更通透，未降低模糊半径，blur 仍 18/12dp）；`pillStyle`/`lensStyle`/`lensContentStyle`/`alertStyle` 参数未削弱；标题与筛选行共用原有 `FloatingGlassHeader` 渐进模糊与渐变（新增第二行仅扩大同一玻璃背景覆盖范围）。
- 测试与构建：`./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug` → `BUILD SUCCESSFUL`（`3909234` 时）；单测 **132 类 / 830 用例，0 failures / 0 errors / 0 skipped**；Lint 在本次改动文件无新增问题（仅 `ChannelComponents.kt:127` 与 `FavoritesComponents.kt:38` 两条既有 `ModifierParameter` 告警）；最终 `d3bd729` 后已重新运行全套（含 installDebug）通过，详见下方复核段。
- 偏差/说明：筛选菜单保持「选项少单列、长列表两列」布局，仅通过单列增强模糊统一磨砂强度（`3909234`）；搜索页结果内容仍以 `contentPadding top=56dp` 起始，因此首屏卡片不贴顶，但向下滚动时卡片会穿过顶栏玻璃（实现穿透折射）；LTX 站搜索 `abp` 在复核轮曾出现 403/接口限制，123 正常。
- 结束时设备状态：`b67bb66c` 解锁亮屏，前台 `com.av123.video.debug` 首页（LTX），`dark_mode=DARK`、`liquid_glass_mode=ULTRA`、`tab_animation_mode=SLIDE`、`active_site_id=ltxjav`、`video_layout=GRID`、`app_lock_enabled=false`、`secure_screen=false`；系统 `user_rotation=0`、`accelerometer_rotation=0`、`stay_on_while_plugged_in=0`；临时文件已清理。
- 独立测试子代理复核（追加轮）：**FAIL（2 项子项，其余全部 PASS）**，详见 `VERIFY.md`「### 第 2 批追加整改复核（4256a0a..3909234）」，独立证据 `.workbuddy-ai/glass-audit/batch2/verify3/recheck/`：
  - FAIL 1：单列/双列菜单模糊强度仍不一致（实测双列明显更磨砂，单列 30dp 仍较清晰）。主代理后续尝试过 60/80dp 单列与临时调整双列模糊、统一宽度等实验，按用户指示「你先不要改这个了，我用其他ai改」「单双列的改动回滚到“双列模糊是对的，你得把单列的匹配双列”之前」已全部回滚；当前 HEAD（`d3bd729`）单双列菜单代码状态等同于 `3909234`（选项少单列 128-240dp、>12 项两列 208dp、单列增强模糊 30/20dp、双列基础 18/12dp），**模糊一致性遗留由另一 AI 处理**。
  - FAIL 2：长菜单（年份/LTX 片商/标签）定位覆盖胶囊与顶栏。已由 `d3bd729` 修复（`AppDropdownMenu` 按锚点上下可用空间 `heightIn(max)` + 内部滚动，不再向上翻转钳制到顶部）；主代理复测年份菜单已位于筛选行下方（`after/123_year_menu_fixed_height.png`、`crops/123_year_menu_fixed_height.png`），LTX 片商/标签长列表待复核。
  - 其余追加项 PASS：切站横滑外扩透镜、M5 固定宽度玻璃筛选胶囊/排序重置进顶栏/默认无重置/重置保留排序/顶栏第二行滚动穿透、LTX 女优索引无大横条、LTX 视频流仅片商/标签/排序、罩杯两列不遮挡、女优标题日文名与隐藏视频数、移除单双列切换、搜索穿透玻璃顶栏与 123 长按预览、构建单测 132 类/830 用例全过、crash 0。
- 测试与构建：`./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug :app:installDebug` → `BUILD SUCCESSFUL`（最终 `d3bd729` 后重跑）；单测 **132 类 / 830 用例，0 failures / 0 errors / 0 skipped**；Lint 仅 `ChannelComponents.kt:127` 与 `FavoritesComponents.kt:38` 两条既有 `ModifierParameter`；真机覆盖安装 `lastUpdateTime=2026-12-27 03:08:48`（数据保留，正式包未动），`logcat -b crash` 0 行。

### 批 2 与批 3 之间追加修复（菜单统一 / 液滴展开 / 三列 / 状态栏上穿，2026-12-27）

- 状态：主代理实现并真机核验完成（待独立测试子代理复核；复核通过后即可进入第 3 批 M8 性能）
- 提交（基线 `d3bd729`，均简体中文、未 push、作者 `daweishimisi11`）：
  1. `38802a2` `fix(ui): 统一菜单玻璃深度与深浅色参数、改为共享边缘液滴展开并将长列表切为三列`（`GlassStyles.kt`、`AppModalOverlays.kt`、`ChannelFilterComponents.kt`、`ChannelScreen.kt`、`InWindowOverlayStackTest.kt`）
  2. `4a919eb` `feat(ui): 内容滚动区域上穿至状态栏下方并由悬浮玻璃顶栏统一承接状态栏渐进模糊`（`VideoHubNavigation.kt`、`FloatingGlassHeader.kt` 及 14 个页面 `topInset` 同步）
  3. `6d4be87` `fix(ui): 对齐排序菜单与按钮组外框、收紧单列菜单宽度并平滑顶栏模糊渐变边界`（`FloatingGlassHeader.kt`、`AppModalOverlays.kt`、`ChannelFilterComponents.kt`、`InWindowOverlayStackTest.kt`）
- 根因定位（已通过 `haze-glass-android:2.3.0` 字节码确认）：
  - **单/双列菜单模糊强度不一致**：`GlassStyle.regular` 内置默认 `GlassOptics.depth = OpticalSizeValue.Responsive(64.dp to 0.65f, 176.dp to 1.0f, 220.dp to 1.0f)`，`depth` 在清晰原图与高斯模糊层之间线性混合。窄菜单（`类型`/`女演员`/`排序`，`shortestSide = 128.dp`）的 `depth ≈ 0.85f`，导致 **15% 清晰原图穿透**（即便将 `blurRadius` 调至 `30/60/80.dp` 仍透出清晰文字残影）；宽菜单（`年份`/`罩杯`/`LTX 片商`/`LTX 标签`，`shortestSide = 208.dp >= 176.dp`）的 `depth = 1.0f` 为纯模糊。
  - **深浅色观感不一致**：`menuStyle` 未覆盖 `regularDark` / `regularLight` 继承的 `whitePoint`（`-0.23f` vs `+0.55f`）、`contrast`（`-0.31f` vs `0f`）、`chromaMultiplier`（`1.25f` vs `1.5f`）与 `ambientResponse`（`0.08f` vs `0.15f`），导致浅色菜单偏闷灰。
  - **菜单位置不统一**：`GlassGroupSortButton` 传入 `filterRowHeight + 8.dp` 产生大空隙，`FilterDropdown` 传 `8.dp`，其余菜单传 `0.dp`，且长菜单易覆盖胶囊。
- 修复方案：
  1. **统一菜单玻璃（比旧年份菜单略轻）**：`GlassStyles.menuStyle` 在 `ULTRA` / `STANDARD` 中显式设置 `depth = OpticalSizeValue.Fixed(1f)`，移除 `blurRadiusOverride` 与 `menuBlurOverride`，全部菜单统一使用 `MENU_BLUR_ULTRA = 15.dp` / `MENU_BLUR_STANDARD = 10.dp`；显式对齐深浅色 `whitePoint` / `contrast` / `chromaMultiplier` / `ambientResponse` 并适度降底色 alpha（ULTRA 深 `0.68f` / 浅 `0.72f`、折射 `0.30f`、heightFraction `0.18f`、detail `0.32f`、fold `0.14f`；STANDARD 深 `0.82f` / 浅 `0.86f`、折射 `0.18f`、detail `0.22f`）。
  2. **共享边缘定位 + 液滴粘连展开**：重构 `calculateInWindowDropdownPosition` 使菜单优先与触发按钮共享**顶边+左缘**（右侧溢出时共享**顶边+右缘**，底部溢出且上方空间更大时共享**底边+左/右缘**），就地替换展开并限制在对应方向可用高度内滚动；移除 `ChannelScreen.kt` / `ChannelFilterComponents.kt` 的不一致 `menuOffsetY`；`AppDropdownMenu` 增加基于锚点实际宽高比的 X/Y 交错弹性液滴展开动画（`MenuDropletScaleXSpring` damping `0.72` / stiffness `460`、`MenuDropletScaleYSpring` damping `0.76` / stiffness `380`）并将 `TransformOrigin` 钉在重合角上。
  3. **LTX 长列表切三列**：`effectiveColumns` 增加 `>30 项 → 3 列`（`108.dp × 3 = 324.dp`，适配 361dp 屏宽；2 列保持 `104.dp × 2 = 208.dp`），三列采用紧凑字号 `12.5.sp`、水平内边距 `6.dp` 与 `15.dp` 勾选图标，减少截断并降低菜单高度。
  4. **内容上穿至状态栏（对齐 FlClash）**：`CompactShell` / `ExpandedShell` 左栏 `Scaffold` 改为 `contentWindowInsets = WindowInsets.navigationBars`（顶部留白归零、保留底部导航栏/手势条避让）；`FloatingGlassHeader` 将渐进模糊与渐变遮罩延伸至 `y=0` 状态栏下方，内容层统一 `padding(top = statusBarTop)`，并新增 `statusBarTopInset()` / `floatingHeaderTopInset()` 同步更新 14 个页面（含下拉刷新指示器、加载/错误/空态与列表 `contentPadding`）。
  5. **用户批注二次精修（`6d4be87`）**：
     - 排序菜单与外层 `GlassButtonGroup` 像素级齐平：导出 `GLASS_GROUP_HORIZONTAL_PADDING`（`4.dp`）与 `GLASS_GROUP_ITEM_SIZE`（`38.dp`），`GlassGroupSortButton` 补偿 `offset = DpOffset(4.dp, (-3).dp)` 并对齐圆角 `22.dp`（`FilterDropdown` 亦对齐 `16.dp`）；同时修复 `calculateInWindowDropdownPosition` 的 `minY` 将顶栏按钮（位于 `statusBar + 6.dp`）下推至 `12.dp` 的问题（改为 `topSafePx + minOf(marginPx, anchorTopOffset)`）。
     - 单列菜单去留白：最小宽度由 `128.dp` 收紧至贴合按钮本身（筛选胶囊 `88.dp`、排序按钮 `90.dp`），「女演员（全部/单人/多人）」不再右侧留空。
     - 顶栏模糊边界平滑（对照 FlClash）：`FLOATING_HEADER_OVERFLOW_HEIGHT` 从 `24.dp` 拉长至 `48.dp`、`FLOATING_HEADER_DEFAULT_FADE_START` 从 `0.18f` 降至 `0.08f`，渐进模糊与渐变遮罩改用长尾缓出 `CubicBezierEasing(0.32f, 0f, 0.16f, 1f)`，消除底部硬过渡界限。
- 证据路径（`.workbuddy-ai/glass-audit/batch2/inter/` 与 `inter2/`）：
  - 对照参考：`inter/flclash_home.png`、`inter2/flclash_scrolled.png`
  - 首页上穿状态栏与渐变平滑：`inter/01_home_launch.png`、`inter/02_home_scrolled_statusbar.png`（深）、`inter/12_home_scrolled_light.png`（改前浅）、`inter2/07_home_scrolled_light_fixed.png` + `inter2/07_header_light_fixed_crop.png`（改后浅）、`inter2/06_header_light_crop.png`（频道页深色渐变）
  - 深色 123 热门菜单统一/对齐/收紧：`inter/05_menu_type_dark.png`、`inter/06_menu_year_dark.png`、`inter/07_menu_actress_dark.png`、`inter2/01_menu_type_dark.png`、`inter2/02_menu_actress_dark.png`、`inter2/05_menu_sort_dark_aligned.png` + `inter2/05_sort_corner_crop_aligned.png`（像素级对齐特写）
  - LTX 三列与排序：`inter/09_ltx_studio_3col_dark.png`、`inter/10_ltx_tag_3col_dark.png`、`inter/11_ltx_sort_dark.png`
  - 浅色 123 热门菜单统一：`inter/13_menu_type_light.png`、`inter/14_menu_year_light.png`、`inter/15_menu_sort_light.png`
  - 结束状态：`inter2/08_final_dark_ltx.png`
- 构建与验证：
  - `./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug :app:assembleDebug` → `BUILD SUCCESSFUL`；单测 **132 类 / 831 用例，0 failures / 0 errors / 0 skipped**（含新增顶栏按钮 `minY` 对齐单测）；Lint 总数维持 **98** 条既有告警，本次修改未新增告警；真机 `adb install -r` 覆盖安装保留数据，`logcat -b crash` 0 行。
  - 设备恢复状态：深色 + ULTRA + LTX 首页（`inter2/08_final_dark_ltx.png`），竖屏，无遗留临时文件。

#### 批 2–3 间补充修复：关注二级页右侧液态玻璃、选站按钮与横条文案精修（2026-12-27）

- 状态：已提交并完成主代理深色 ULTRA 真机核验（待独立测试子代理复核）
- 提交：`eba1479` `feat(ui): 补齐关注二级页右侧液态玻璃、彩色选站胶囊并精简横条文案`（基线 `6d4be87`，未 push，作者 `daweishimisi11`）
- 改动文件（4 个）：
  - `app/src/main/java/com/av123/video/ui/theme/GlassStyles.kt`：新增 `tintedGlassStyle`，将 `containerColor` / `accentColor` 直接融入 Haze 光学层，支持 `SurfaceProfile.Circle` / `Squircle`，并显式设置 `depth = OpticalSizeValue.Fixed(1f)`（统一使用 `MENU_BLUR_ULTRA` / `MENU_BLUR_STANDARD`）以防止小高度胶囊与横条漏出清晰背景文字残影；`NONE` 档回退实色。
  - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedScreen.kt`：`FollowedSitePreferenceToggle` 接入 `pageHazeState`，非「跟随」状态使用 `primaryContainer` 彩色液态玻璃胶囊（高度对齐 `GLASS_GROUP_ITEM_SIZE = 38.dp` + `elasticPress`），「跟随」状态复用 `GlassStyles.buttonStyle` 中性玻璃。
  - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedSplitContent.kt`：
    - 右侧内容区移除外层 `padding(top = topInset)`，改为全高 `Box` + 独立 `rightPaneHazeState` 包裹 `PullToRefreshBox`（同步为 `PullToRefreshDefaults.Indicator` 加 `contentTopPadding` 避让），让右侧视频流上穿至顶栏与状态栏下方，实现与左侧一致的顶栏液态玻璃效果；
    - 「全部更新」与创作者顶部横条改为浮动在右侧列表之上的实测高度玻璃横条（`onSizeChanged` + `mutableIntStateOf(0)` 动态计算 `contentTopPadding`，避免遮挡首卡与刷新指示器），分别采用 `primaryContainer` 彩色液态玻璃与中性液态玻璃；
    - 「全部更新」横条右侧「清除更新」精简为 `28.dp` 圆形对勾徽标（保留无障碍描述 `清除更新`），并为左侧星标与右侧徽标提升亮色封面下的图标对比度（不提高玻璃底色不透明度）；
    - 创作者顶部横条移除「查看主页」文字，仅保留 `20.dp` 右方向箭头（保留无障碍描述 `查看主页`），副标题改用 `onSurface.copy(alpha = 0.82f)` + 文字投影，使英文名与 `32+ 个视频` 完整展示。
  - `app/src/main/res/values/strings.xml`：`followed_site_pref_follow_option` 由 `跟随当前站（%1$s）` 改为 `跟随（%1$s）`；`followed_all_updates_summary` 由 `%1$d 位有更新 · %2$d 个视频` 改为 `%1$d 位更新 · %2$d 新视频`。
- 证据路径（`.workbuddy-ai/glass-audit/batch2/inter3/`，深色 ULTRA 真机实测）：
  - `01_all_updates_top_dark.png`、`02_all_updates_scrolled_dark.png`（`78 位更新 · 271 新视频` 完整显示、彩色液态玻璃无清晰残影、星标与清除徽标清晰、右侧视频上穿顶栏）
  - `03_site_menu_dark.png`（选站菜单 `跟随（123）` / `123 优先` / `LTX 优先`）
  - `04_actress_top_dark.png`、`05_actress_scrolled_dark.png`（创作者横条完整显示 `32+ 个视频` 与右箭头、滚动穿透模糊顺滑无残影）
- 构建与验证：
  - `./gradlew.bat --offline :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug :app:installDebug` → `BUILD SUCCESSFUL`；单测 **132 类 / 831 用例，0 failures / 0 errors / 0 skipped**；Lint 总数维持 **98** 条既有告警（0 新增；中间轮曾出现 2 条 `AutoboxingStateCreation` 已改为 `mutableIntStateOf` 消除）；无编译警告；`logcat -b crash` 0 行。
  - 备注：本轮未单独切换浅色模式与 `STANDARD`/`NONE` 档真机复拍（`tintedGlassStyle` 已同步配置对应分支与实色兜底），待独立测试子代理复核时一并覆盖。

## 第 3 批交接（M8 性能）

- 状态：待开始
- 热点定位结论：
- 优化项与提交：
- 优化后 gfxinfo（NONE / STANDARD / ULTRA）：
- 观感一致性确认（改前/改后同场景截图或像素 diff 路径 + 结论）：
- 独立测试子代理复核：PASS/FAIL（指标表与证据见 `VERIFY.md` 第 3 批小节，路径：）
- 残留瓶颈：
- 结束时设备状态：

## 交接书写规范

1. 每批结束只改本文件对应小节 + 总览状态，不要覆盖其他批次记录。
2. 必须写清：commit hash、改动文件、测试命令与结果、截图/日志路径（优先放 `docs/plans/v2.4.0-liquid-glass-explore/shots/batchN/` 或 `.workbuddy-ai/glass-audit/` 并写绝对/仓库相对路径）、独立测试子代理复核结论与 `VERIFY.md` 路径、设备恢复状态。
3. 若实现与 `README.md` 方案有偏差（如 M1 层挂载位置调整、M5 改两行、M7 用描边替代投影），在本文件对应小节写明原因与最终做法，下一批以本文件为准；任何偏差都不得削弱液态玻璃观感（README §1.1），否则先停下问用户。
4. 若发现新问题，追加到 `VERIFY.md`「新发现问题」小节并同步到本文件，不要悄悄忽略。
