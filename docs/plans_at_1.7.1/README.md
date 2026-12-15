# 19 项改造 · 改造包索引

> 本轮只读排查已完成，所有边界已由用户拍板（D1–D9）。以下 11 个改造包可各自新开对话独立落地。
> 每个文档自包含：目标、边界决策、精确文件路径、修改要点、测试要求、验收命令、前置依赖。

## 拍板结论速查

| 编号 | 议题 | 结论 |
| --- | --- | --- |
| D1 | #17 播放器保活 | **A+C 组合**：同页返回保活实例（所有权上移），跨版本切换走快速恢复 |
| D2 | #18 手动下载隔离 | **C 分期**：一期索引标记 `kind`，二期视需要再拆物理目录 |
| D3 | #19 旋转动画 | **A**：单树 + 旋转前预淡出 + bounds 四边插值 |
| D4 | #19 HDR | **A**：保持 `texture_view`，接受 HDR 损失（黑闪优先） |
| D5 | #5 列数 | 内层分组头像 **3 列**，外层分组卡 **2 列**（"双列"指分组，不矛盾）；3×4=12 上限 |
| D6 | #8 震动 | **滑切站彻底不震动**（删除），新增全局开关控制其余全部震动（含播放器触感反馈） |
| D7 | #14 PiP 锁 | 不新增"必锁"规则；修复 PiP 关闭**完全不走后台标记**的问题，让现有阈值（可设 0s）生效 |
| D8 | #12 门槛 | **不改 5s/60s 门槛**；修复"非返回式离开不持久化"路径 |
| D9 | #3 收起 | 默认收起 3 行，**不做离开重置**，状态用 `rememberSaveable` 持久 |

## 改造包与执行波次

```
Wave 1（并行，文件无交集）
├── 01-pip-icon        #1              res/drawable ×2
├── 02-followed-ux     #2 #3 #4 #5 #6  followed/*
├── 04-haptics         #7 #8           AppHaptics / Settings / Profile / SiteSwipeGesture
└── 10-storage         #18            MediaCache* / OfflineDownloadManager / storage/*

Wave 2（并行，各依赖 Wave 1 一个包）
├── 03-actress-name    #11             ← 依赖 02（FollowedScreen / FollowedActressRepository）
├── 05-seek-ui         #9              ← 依赖 04（VideoPlayer 裸调用行）
└── 11-home-swipe      #10             ← 依赖 04（SiteSwipeGesture 删 tick）

Wave 3
└── 06-player-lifecycle  #12 #17       ← 依赖 05（VideoPlayer 进度条区）

Wave 4（并行）
├── 07-version-dedup   #13             ← 依赖 06（DetailViewModel）
└── 08-pip-applock     #14 #15 #16     ← 依赖 06（VideoPlayer 释放时序 / DetailScreen）

Wave 5
└── 09-rotation        #19             ← 依赖 08（DetailScreen 顶栏 / MainActivity PiP）
```

## 共享文件串行表（关键）

| 文件 | 涉及包 | 串行要求 |
| --- | --- | --- |
| `ui/components/player/VideoPlayer.kt` | 04, 05, 06, 08, 09 | 严格 04→05→06→08→09 |
| `ui/screens/detail/DetailScreen.kt` | 06, 08, 09 | 严格 06→08→09 |
| `MainActivity.kt` | 08, 09 | 严格 08→09 |
| `ui/components/SiteSwipeGesture.kt` | 04, 11 | 严格 04→11 |
| `ui/screens/followed/FollowedScreen.kt` | 02, 03 | 严格 02→03 |
| `data/repository/FollowedActressRepository.kt` | 02, 03 | 严格 02→03 |
| `ui/components/player/PlayerHelpers.kt` | 05, 09 | 05→09 |
| `ui/screens/detail/DetailViewModel.kt` | 06, 07 | 06→07 |
| `ui/components/player/PlayerGestures.kt` | 04 | 独占（#7 一行 + #8 裸调用迁移） |
| `ui/lock/AppLockGate.kt` | 08 | 独占 |
| `data/playback/MediaCache.kt` | 10 | 独占 |

## 文档约定

每份文档开头都有一行 **`> 红线：…`**，是本包**最容易翻车的那一个点**。它同时出现在正文对应位置（修改要点或风险小节），开头这行只是把它提前，不构成额外要求。

开新对话时不需要把红线抄进提示词，提示词只需要指向文档路径。

## 全仓验收命令

```bash
# 单元测试
./gradlew :app:testDebugUnitTest

# 编译 + 仪器测试（需设备）
./gradlew :app:compileDebugKotlin
./gradlew :app:connectedDebugAndroidTest

# 弹窗裸调用自查（AGENTS.md 强制）
git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java
```

## 提交规范提醒

按 `AGENTS.md`：提交信息必须简体中文；作者固定 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`；只推 `origin`。每个改造包单独一个 commit（或一个 PR），便于回退。
