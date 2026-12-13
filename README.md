<div align="center">

<img src="docs/app-icon.svg" width="96" height="96" alt="123 图标" />

# 123

**原生 Android 视频客户端** · Jetpack Compose · Material 3 · Material You

![Kotlin](https://img.shields.io/badge/Kotlin-2.3.20-7F52FF?logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/Compose%20BOM-2026.09.00-4285F4?logo=jetpackcompose&logoColor=white)
![AGP](https://img.shields.io/badge/AGP-9.4.1-3DDC84?logo=androidstudio&logoColor=white)
![minSdk](https://img.shields.io/badge/minSdk-26-555555)
![targetSdk](https://img.shields.io/badge/targetSdk-36-555555)
![Version](https://img.shields.io/badge/release-v1.7.2--test.4-FF5B79)

</div>

> 🤖 **AI 全程开发**：架构、编码、调试与文档均在 AI 编程助手协作下完成。
>
> 📺 **定位说明**：基于 Jetpack Compose 与 Media3 构建的原生网络视频播放客户端示例，支持多源站点配置加载（`123` / `LTX`），仅解析配置中的公开页面与媒体流，不生产、不存储、不上传任何视频文件。

---

## ✨ 功能

| 🔗 | 模块 | 说明 |
| :---: | :--- | :--- |
| 🎬 | 内容浏览 | 滑块胶囊与跟手平滑划动切站（`123` / `LTX`）及跨站多版本聚合与切换映射复用；首页精选与瀑布流；多维索引、创作者资料与关键词搜索 |
| ▶️ | 视频播放 | Media3 · ExoPlayer 播放 m3u8；LTX 直解与播放源持久化缓存直出；画中画控制、仅内存分片模式、5 秒门槛续播、同页返回保活自动续播、切版本进度同步落盘快速恢复与无黑边横竖屏切换 |
| 👆 | 手势操作 | 长按 2 倍速、双击左右半屏 ±10 秒、横滑拖进度、双击中间播放/暂停、左右半区竖滑调亮度/音量 |
| 💾 | 离线与缓存 | 视频分片 / 图片 / 页面三类独立缓存上限 + 仅内存不写闪存模式 + 整集/区间离线下载；手动下载独立入口与自动缓存彻底隔离，不受容量上限与一键清理影响；「离线与下载」双页管理，断网离线播放 |
| 📚 | 本地数据 | Room v10 跨站隔离观看历史、收藏夹、创作者关注分组（新片置顶红点与优先站源偏好）、观看统计与 JSON 导入导出备份 |
| 🎨 | 外观 | Material You 动态取色；桌面图标风格切换；3:2 点对点封面与大图缩放查看；网格 / 单列与平板双栏（≥ 840dp） |
| 🛡️ | 隐私 | 生物识别应用锁（独立全屏窗覆盖所有弹窗/浮层与横屏直返、联动画中画暂停）、防截屏最近任务遮罩、全屏翻转退出 |
| 🛰️ | 网络诊断 | DNS / TCP / TLS / TTFB 分段测速，多站并发探针与全链路排查日志导出；共享 OkHttp 连接池 |

---

## 🗺️ 功能清单与开发计划

> `✅` 表示已开发完成，`- [ ]` 表示待开发；后续新功能完成后可将 `- [ ]` 替换为 `✅` 归档。

### ✅ 已开发功能

#### 内容浏览与发现
- ✅ **双站聚合与平滑手势切换**：内置 `123` 与 `LTX` 双源配置，支持弹性滑块胶囊 `[123 | LTX]` 与首页/分栏 `HorizontalPager` 跟手平滑左右翻页双向实时联动（含页间留白、景深缩放淡出过渡，各站独立保持分类筛选与滚动位置，并自动避开系统边缘与横向组件），支持站点状态检测与请求头自动路由
- ✅ **跨站版本与封面统一**：同主编号衍生版本统一规范化编号与标题，全列表统一 3:2 比例与点对点动态分辨率并复用 `123` 高清封面（详情页无缝升级 s800 并支持长按封面全屏缩放看大图）；详情页支持多版本（`123` 主线版 / `123` 特别版 / `LTX`）原地无叠音秒切；已探测到的版本映射在目标页直接复用，切换入口即时可见且无需重复请求
- ✅ **首页信息流**：精选轮播、继续观看（统一 5 秒门槛）、热门推荐与最新列表流，支持长按卡片预览（松手即关）与下拉刷新
- ✅ **多维分栏索引**：按当前激活站点动态展示栏目 / 分类 / 创作者 / 出品方 / 合集浏览，内置条件筛选与首末页 / 指定页码跳转
- ✅ **关键词搜索**：支持关键词与编号检索、历史搜索词持久化、单条删除与一键清空
- ✅ **详情页体验**：自适应顶栏字号、一键复制标准编号、多语种标题自由划词复制、点击简介展开/收起、单行等宽「收藏 / 锁定 / 离线」操作区与跨站简介补全及推荐升级
- ✅ **创作者日文名、自定义头像与资料补全**：`123` 与 `LTX` 双向补全并规范化创作者日文原名（支持缺少时手动输入与同步、详情页长按直接复制英文/日文名）；支持编号反查与手动跨站关联、从视频封面或外部图片链接自由缩放裁剪高分辨率 1:1 头像（最高 640×640，随备份同步），以及可选 TPDB 资料补全与 LTX 统计属性解析（关注数、出道年月等）

#### 视频播放与手势交互
- ✅ **Media3 HLS 播放与源缓存**：LTX 优先单次轻量请求 `/embed/{slug}` 直解 `m3u8`（失败自动降级无头 WebView 解析），支持播放源磁盘持久化（有效期内免抓流直出与后台静默刷新）、选集抽屉、按集断点续播、片尾连播与播完重播；进入创作者页/标签页再返回时播放器保活并自动续播，切版本前同步落盘后快速恢复，暂停/离开/切版本/低内存即时写入进度
- ✅ **画质与倍速控制**：独立倍速调节面板、清晰度轨道切换（「自动」档实时显示当前分辨率，如 `480p` / `720p` / `1080p`），竖屏与全屏通用展示清晰度入口
- ✅ **全屏手势操作**：长按 2 倍速、双击左右半屏 ±10 秒（连续点击累加跳转提示）、双击中间播放/暂停、横滑精细拖进度（支持精细 / 适中 / 较快三档灵敏度，竖屏隐藏控制栏时进度气泡沉底防遮挡）
- ✅ **亮度与音量手势**：全屏左右半区竖滑调节亮度与系统音量（同步物理音量键、对侧竖条浮层、防误触边缘死区），右下角按钮一键静音/取消静音
- ✅ **播放辅助能力**：竖屏与全屏一键进入画中画（PiP，支持小窗快进/快退）、帧同步无黑边横竖屏切换、横屏全屏右侧单手防误触锁定键与防熄屏常亮
- ✅ **播放状态与进度条增强**：播放详情统计面板（编码 / 分辨率 / 帧率 / 码率 / 缓冲健康），全屏横滑细进度条同步展示缓存分片与缓冲进度，支持进度条展示第一位创作者头像圆点（16–42dp 大小、白边粗细与拖动放大实时预览）
- ✅ **缓冲与缓存模式调节**：支持在「我的 → 播放」分别为 Wi-Fi 与数据流量自定义预缓冲大小（15 秒 / 30 秒 / 60 秒 / 120 秒），并支持在播放器设置开启「分片仅内存不写闪存」模式（不影响手动离线与已有只读缓存）

#### 本地数据与存储管理
- ✅ **观看历史**：Room v10 按 `(siteId, videoId)` 隔离存储，按今天 / 昨天 / 更早分组，支持全部 / 未看完 / 已看完筛选、多选批量删除与撤销提示；暂停与离开页面即时落盘进度，跨版本记录各自独立
- ✅ **收藏与收藏夹**：支持新建 / 重命名 / 删除自定义收藏夹、详情页原地切换收藏夹或取消收藏、收藏夹内按标题与编号搜索
- ✅ **离线与下载管理**：支持详情页自适应缓存弹窗（暂停 / 断点续传 / 取消 / 移回自动池 / 删除）与本地高分封面持久化，并在「我的 → 离线与下载」通过左右滑动标签页管理「正在下载」与「已离线」；手动下载拥有独立入口与归属标记，不占分片缓存上限、不进入一键清理与已看完清理，支持逐个/批量删除，下载完成才升格并支持取消回滚
- ✅ **创作者关注**：支持分组管理、全部关注默认收起并可展开/收起、分组卡片瀑布流补位、头像直达创作者页、未分组正序排列、各视图独立优先站源切换（跟随 / `123` / `LTX`）与零网络本地日文名展示；手动刷新发现新条目后持久化红点角标并置顶，进入详情自动消除
- ✅ **观看统计视图**：累计观看时长、近 7 天柱状图、连续观看天数、12 周活跃热力图、完成度与分类偏好分析
- ✅ **缓存与备份**：支持视频分片（GB）/ 图片缓存（MB）/ 页面缓存（条数）三类独立上限与按需勾选清理；JSON 数据导出 / 导入合并备份（含自定义创作者头像、跨站映射与手动关联，兼容旧版无 `siteId` 备份）

#### 外观、隐私与工程化
- ✅ **Material You 外观**：动态取色（Android 12+）、浅色 / 深色 / 跟随系统切换、桌面图标风格切换（莓果酒红 / 淡樱柔粉）、悬浮胶囊底栏开关、单双列切换、平板双栏适配（≥ 840dp）与可关闭的全局触感反馈
- ✅ **隐私与安全**：生物识别应用锁（自动重锁超时、关闭前鉴权、独立全屏窗同步覆盖所有弹窗/底部抽屉/菜单并同步 `FLAG_SECURE`、全屏横屏锁屏直返播放及锁定期间自动暂停画中画）、最近任务隐私遮罩、全屏翻转退出
- ✅ **网络诊断与排查日志**：多站 DNS / TCP / TLS / TTFB 分段测速、公网 IP 与运行指标统计，以及页面/解析/播放/预览失败时的全链路排查日志查看与导出
- ✅ **版本与发布流水线**：应用内 GitHub Release 检查更新与更新日志弹窗；GitHub Actions 自动校验、Macrobenchmark 基线、签名发布及 Telegram 发布/失败通知

### 🚧 待开发功能

#### 📌 近期开发
- [ ] **创作者中文译名**：从 Wikidata 等映射源补充创作者中文译名（日文原名已通过 `/ja/` 页面接入）

#### 🔭 远期开发
- [ ] **自定义多源管理**：支持在应用内新增、编辑与测试自定义远程站点配置源（内置 `123` / `LTX` 双站已接入）

---

## 🧱 技术栈

| 层 | 选型 |
| :--- | :--- |
| UI | Jetpack Compose（BOM 2026.09.00）· Material 3 · Material Symbols · Haze 1.7.3 模糊底栏 |
| 架构 | 单 Activity + MVVM（ViewModel + StateFlow）· Navigation Compose 2.9.8 |
| 存储 | Room 2.8.5（v10 跨站 Schema）· DataStore Preferences 1.2.1 · kotlinx.serialization 1.11.0 |
| 网络 | OkHttp 5.5 · Jsoup 1.23 · 无头 WebView 媒体流解析 |
| 播放 | Media3 / ExoPlayer 1.11.1（HLS + SimpleCache 离线缓存与下载）· Coil 2.7 |
| 工程 | Gradle 9.8.1（Wrapper SHA-256 校验）· AGP 9.4.1 · Kotlin 2.3.20 · KSP 2.3.12 · Macrobenchmark 1.5.0 |

---

## 🚀 构建

```bash
# Linux / macOS
./gradlew lintDebug testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin
./gradlew :benchmark:assembleBenchmark   # Macrobenchmark APK 构建
./gradlew installDebug                    # 安装 Debug 到已连接设备
./gradlew assembleRelease                 # Release 构建（R8 混淆 + 资源压缩）
```

```powershell
# Windows PowerShell（可使用 -PversionCode= / -PversionName= / -PsiteConfigUrl= 覆盖构建参数）
.\gradlew.bat lintDebug testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin --console=plain
.\gradlew.bat :benchmark:assembleBenchmark --console=plain
powershell -File scripts\release-smoke.ps1 -Apk app-release.apk -Serial <serial>
```

| 项 | 要求 |
| :--- | :--- |
| JDK | **17** |
| Gradle | **9.8.1**（内置 SHA-256 Wrapper 校验） |
| SDK | compileSdk 37 · targetSdk 36 · minSdk 26（Android 8.0，由 `gradle/libs.versions.toml` 统一管理） |

> 💡 发布前请按 [发布检查清单](docs/p5-release-checklist.md) 完成真机冒烟（`scripts/release-smoke.ps1` 支持传 `-Apk` 安装验证，或配合 `-SkipInstall` 直接对已安装应用冒烟）与回滚验证。

---

## 📦 项目结构

```text
app/src/main/java/com/av123/video/
├── MainActivity.kt / VideoHubApp.kt
├── data/
│   ├── Cancellation.kt
│   ├── model/         # 领域模型
│   ├── crosssite/     # 跨站编号归一化、封面复用与创作者映射
│   ├── source/        # 多站适配器、Jsoup 解析、远程站点配置
│   ├── net/           # OkHttp、统一错误、网络探针与更新检查
│   ├── repository/    # 首页 / 详情 / 历史 / 收藏 / 关注 / 统计 / 播放源缓存 / 备份
│   ├── db/            # Room v10 实体、DAO、迁移（Schema 导出至 app/schemas/）
│   ├── playback/      # ExoPlayer 分片缓存（含仅内存模式）与离线下载管理
│   ├── prefs/         # DataStore 设置
│   └── diagnostics/   # 诊断指标与全链路排查日志
└── ui/
    ├── LocalBottomBarInset.kt
    ├── screens/       # 首页 / 栏目 / 搜索 / 详情 / 历史 / 收藏 / 关注 / 统计 / 离线下载 / 存储 / 诊断 / 我的 / 关于
    ├── components/    # 卡片、播放器、受锁屏保护浮层、站点切换与通用组件
    ├── navigation/    # 导航图与底栏
    ├── icons/         # Material Symbols 图标集
    ├── lock/          # 生物识别应用锁
    ├── theme/         # 配色、字体、形状、动效
    └── util/          # 窗口尺寸、时间格式、触感

benchmark/             # Macrobenchmark 冷启动与帧耗时基线模块
scripts/               # release-smoke.ps1 等发布冒烟辅助脚本
```

单元测试位于 `app/src/test/`，Room 迁移与 Compose 仪器测试位于 `app/src/androidTest/`。

---

## 🔐 权限

| 权限 | 用途 |
| :--- | :--- |
| `INTERNET` | 媒体列表加载、封面显示与视频流播放 |
| `ACCESS_NETWORK_STATE` | 全屏顶栏显示当前网络类型（Wi-Fi / 流量） |
| `USE_BIOMETRIC` | 应用锁生物识别验证，设备凭据由系统弹窗兜底 |

不申请存储、位置、通讯录等权限；历史与收藏仅存本机，迁移请使用「数据与备份 → 导出 JSON」。

---

## 📄 免责声明

1. 本项目仅用于 Jetpack Compose、Media3 与现代 Android 架构的**个人学习与技术研究**。
2. 应用内展示的示例媒体信息与播放流均来自外部公开站点或自定义配置，相关版权归原站点及权利人所有。
3. 请在合法合规的前提下使用与扩展本项目，因自行修改配置或接入第三方数据源产生的一切后果由使用者自行承担。

<div align="center">

**123** · 仅用于技术交流

</div>
