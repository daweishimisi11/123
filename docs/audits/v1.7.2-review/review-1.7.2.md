# v1.7.2 改动审阅报告

> 审阅区间：`v1.7.1` → `HEAD`（`v1.7.2-test.6`），含工作区未提交改动
> 规模：**34 个提交 / 98 个文件 / +9651 −1087 行**
> 方式：按模块拆成 6 组并行只读审查（播放器 / 存储与数据 / 跨站与手势 / 详情与续播 / 关注与收藏 / 画中画与工程），主审逐条复核关键结论并对照 `docs/plans/v1.7.1-refactor/01~11` 的设计意图
> 基线：单元测试 72 个测试类 / 377 项，改动前全绿

---

## 0. 先说结论

这一轮把上一轮排查出的 19 个问题基本都落地了，方向和完成度都不错。但"功能写出来了"和"功能真的生效"之间还有距离：审阅共确认 **1 个必崩问题、5 个功能性 P1、12 个 P2**，其中几个正好落在本轮最核心的三条链路上——返回续播、切站手势、分组排序。

已按审阅结论完成 13 处深度优化，覆盖全部 P0 与 P1。当前状态：**单元测试 377 项全绿，`assembleDebug` 通过**。剩余 4 项需要真机验证或涉及产品取舍，列在最后一节。

---

## 1. 这段时间到底改了什么（人话版）

1. **播放器不再"退一步就重启"**。从详情页点进演员页、标签页再返回，不再销毁播放器重新加载，而是接回同一个实例接着播；暂停、离开页面、系统低内存时都会立即把进度写盘，不再等 5 秒轮询。
2. **横滑进度读数（胶囊）重做**。胶囊的位置不再写死 84/46/4dp，而是按真实轨道内缩、滑块半径、按钮行高度算出来，所以既不会盖住头像，也不会在两端错位；横屏细进度条两侧还补了当前时间/总时长。
3. **全屏旋转重做**。点全屏先淡出顶栏和正文、播放区四边同时插值铺满，160ms 后才请求横屏，避免"竖屏下先弹横屏 UI、视频缩在中间两条黑边"；退出全屏也改成等转回竖屏再恢复状态栏。
4. **存储页拆成两个入口**。「视频分片」是自动缓存（有上限、可一键清）；「手动下载」是用户主动下载的内容（无上限、不参与一键清理、只能从专属入口删）。清理、单项删除、占用统计都按归属分派，历史上已经下好的内容会惰性归类过去。
5. **关注页更好用**。分组支持拖动排序（数据库加了 `sortOrder` 字段，v10→v11 迁移）；「全部关注」默认收 3 行可展开；外层改瀑布流自动补位；分组卡内 3 列头像，点头像直达创作者页。
6. **切站手势重做**。外层 Pager 不再自己抢手势，改成"先判方向、确认是横向才消费"，纵向滚动、轮播、继续观看横滑、系统边缘返回都不再被误抢；越过 35% 判定点时给一次触感。
7. **跨站更省请求**。版本探测结果加 10 分钟缓存并做并发去重，切换版本不再重复探测；演员关联支持双索引补搜，并把"匹配用的归一化名字"和"界面显示的名字"拆开，括号别名不再污染匹配。
8. **画中画与应用锁补漏**。关闭画中画改为按 `onStop` 判定并触发锁屏；进入画中画前预置一帧形态消除闪屏；锁定期强制 `FLAG_SECURE`，防止最近任务快照泄露。
9. **触感与双击**。新增全局触感开关；双击画面只切播放/暂停，不再呼出控制条；画中画的前进/后退 10 秒图标改成真正镜像。

---

## 2. 多角度质量评审

### 2.1 功能正确性

主干逻辑写得比上一版扎实，尤其是存储归属（`kind` 字段）、数据库迁移、`@Upsert` 修外键级联这三块，属于"想清楚了再写"。

但有三处属于"代码在、效果不在"：

- **返回续播实际是断的**。`ON_PAUSE` 先把 `playWhenReady` 置 false，`onDispose` 再读 `instance.playWhenReady` 记"离开前是否在播"，读到的永远是 false，于是返回时不会自动续播。这正是本轮 #17 的核心目标。
- **分组拖动只能拖一格**。排序面板的循环没有 `key(group.id)`，换位后槽位内容互换，`pointerInput(group.id)` 的 key 变化触发手势协程重置 → `onDragCancel`，第一次换位后拖动就中断。
- **画中画进入失败会卡死**。`enterPictureInPictureMode` 返回 `Boolean`，代码用 `runCatching { ... }.isSuccess` 判定，返回 false 时也算成功，`isEnteringPipMode` 永远为真，控件和布局永久停在 PiP 形态。

### 2.2 数据安全

- `FavoriteDao` / `FollowedActressDao` 从 `REPLACE` 改为 `@Upsert` / `ON CONFLICT DO UPDATE`，避免父行删除触发外键级联清空分组成员——这是本轮最有价值的数据修复之一，且有真实 Room 仪器测试覆盖。
- v10→v11 迁移用相关子查询按 `createdAt DESC` 回填位次，与旧界面顺序一致，逻辑正确。
- 风险点在**孤儿分片对账**：`reconcileOrphanKeys` 会把"索引里没有归属"的分片从两个池物理删除，包括 `offline-media` 里用户手动下载的内容。目前只按"key 前缀可解析"或"清单快照里有记录"两种方式认领。如果索引文件损坏或被清空，用户下载的内容会被当成孤儿删掉。建议下一轮给它加一条"索引加载失败/为空时跳过对账"的保险。

### 2.3 性能与资源

| 位置 | 问题 | 影响 |
| --- | --- | --- |
| `MediaCacheIndex.record()` | 每个新分片 key 都同步全量重写整个 JSON 索引 | 一集几百个分片 = 几百次整索引写盘，且发生在播放器数据加载线程上 |
| `SiteSwipeGesture` | 每个指针事件 `scope.launch { scrollToPage }` | 120Hz 下每秒上百个协程，且会与落定动画抢 Mutex，出现回弹抖动 |
| `DetailViewModel.persistProgressNow` | 每次调用新建 `CoroutineScope` | 协程不受控、写入可能乱序（旧位置覆盖新位置） |
| `DetailViewModel` | `hasHistoryEntry` 走 `getAllRecords()` 全表读取 + JSON 反序列化 | 在 `runBlocking` 里跑，主线程要等它，极端情况接近 ANR |
| `VideoPlayer` | 暂停后 5 秒轮询仍在写库 | 位置没变，只是反复刷新 `watchedAt`，把条目钉在历史首位 |
| `CrossSiteActressResolver` | 演员关联最坏情况十几次搜索请求，且整块只拿一次限流许可 | 打开详情页时的流量与耗时放大 |

### 2.4 交互与可用性

- 分组排序面板：**整行接管竖直手势**，导致面板无法滚动；分组超过 7 个时后面的够不到，也没有边缘自动滚动；换位步长用 58dp 而实际行距 64dp，每次换位视觉上跳 6dp；TalkBack 用户完全无法排序。
- 画中画：进入失败会卡在假 PiP（见 2.1）。
- 切站：长滑超过半屏会崩溃（见 3.1 P0）。
- 触感：`HapticSwitch` 对所有设置项都用 `tickForced()`，用户关掉触感后改任何设置还在震。

### 2.5 架构与可维护性

- 播放器所有权从组合上移到 `PlayerViewModel` 是正确方向，`PlayerDetachState` 抽成纯状态机也便于测试。
- 但 `DetailViewModel` 现在同时承担：详情加载、播放地址解析、进度门槛状态机、持久化出口、分片缓存解锁、选集位置管理。它已经 1200+ 行，是本轮改动最集中的地方，也是 bug 最集中的地方。建议下一轮把"进度持久化"独立成 `PlaybackProgressTracker`。
- 正面案例：`FullscreenWindowHost` 抽象把"窗口视觉"和"方向请求"拆开，`FullscreenChromeSplitTest` 能用假宿主驱动真实两阶段逻辑，这是本轮测试里少数真正有价值的写法。

### 2.6 测试可信度：中

新增约 4000 行测试，覆盖面确实上来了（迁移、缓存隔离、手势方向表、触感、分组成员关系都有真实 Room / 真实文件测试）。但抽查发现一批"自证型"测试：

- `RotationTopBarFadeTest` 自己在测试里搭了一个 `AnimatedVisibility` 复刻参数，再断言它消失——完全没碰 `DetailScreen`。
- `RotationNoStretchTest` 只断言"高度单调递增"，没有验证宽高比，"不拉伸"名不副实。
- `SeekBubbleAlignmentTest` 把生产公式复制到测试里算期望值，再和同一公式的结果比。
- `ResolveEffectiveFullscreenTest` 断言 `f(x)=x`（生产实现已经不看向 `isLandscape`）。
- `VersionSwitchResumeTest` 实际只测了 `HistoryRepository` 的双站点 key，与"切版本续播"无关。

**判断标准建议**：测试要么驱动真实 Composable / 真实 Room，要么至少断言"用户可见结果"，不要断言"我复制的公式和我复制的公式相等"。

### 2.7 文档一致性

- `README.md` 四处写 Room **v10**，实际已经是 **v11**（已修）。
- `docs/plans/v1.7.1-refactor/04-haptics.md` 拍板"滑切站彻底不震动"，但后续提交 `99d1280` 又主动恢复了切站触感。代码与计划文档冲突，属于产品决策变更，建议以代码为准并更新计划文档，否则下一轮又会按旧结论改回去。

---

## 3. 问题清单

### 3.1 P0（必崩）

| # | 位置 | 问题 |
| --- | --- | --- |
| P0-1 | `SiteSwipeGesture.kt:278` | `pagerState.scrollToPage(page, fraction)` 的 `pageOffsetFraction` 只接受 `[-0.5, 0.5]`，越界抛 `IllegalArgumentException`。`fraction = -dx / (宽度+间距)` 可到 ±1.0，**横向滑过半屏即崩**。已反编译 `foundation-android:1.12.1` 确认 `PagerState$scrollToPage$2` 内有该 `require`。原测试只断言了恰好 0.5 的用例，越界路径零覆盖。 |

### 3.2 P1（用户可见功能错误）

| # | 位置 | 问题 |
| --- | --- | --- |
| P1-1 | `VideoPlayer.kt:673` / `PlayerViewModel.kt:139` | 返回不续播：`ON_PAUSE` 已置 `playWhenReady=false`，`markDetached` 读它判"离开前是否在播"，恒为 false。 |
| P1-2 | `MainActivity.kt:257` | PiP 进入失败卡死：`runCatching{}.isSuccess` 忽略返回 false，`isEnteringPipMode` 永真。 |
| P1-3 | `FollowGroupSortSheet.kt:97` | 拖动换位后 `pointerInput` key 变化 → 手势重置，拖一格即断。 |
| P1-4 | `FollowGroupSortSheet.kt:109` | 整行接管竖直手势，面板不可滚动、无边缘自动滚动，长列表够不到。 |
| P1-5 | `DetailViewModel.kt:463` | `runBlocking(Dispatchers.IO)` + `getAllRecords()` 全表扫描，三个调用点都在主线程。 |

### 3.3 P2（边界、性能、一致性）

`watchedAt` 每次写回都刷新（暂停态也在写）· `commitHistoryNow` 在无进度时建 0/0 历史行 · 非阻塞写新建 scope 导致乱序 · 索引每 key 全量落盘 · 切站每帧起协程 · 多指中断后 Pager 停在页间 · 退出全屏立即恢复状态栏导致闪 · 触感开关对所有设置项强制生效 · 演员负缓存无上限 · 分组显示名被对端主名覆盖 · README 版本号 · `resolveThumbRadiusDp` 等死代码。

---

## 4. 已完成的深度优化

按"先止血、再优化"的顺序，主修 13 处 + 第二轮补修 2 处 + 发版前收尾 6 处（见第 7 节）：

**崩溃与卡死**

1. `SiteSwipeGesture.kt` — 新增 `clampSiteDragFraction()`，交给 Pager 前钳到 `[-0.5, 0.5]`；跟手滚动改为单任务（取消上一个再发新的），消除每帧起协程与乱序；多指/指针丢失等非正常退出时，已消费的半页偏移统一回弹到起始页，避免停在两页之间被"就近判定"误切站。
2. `MainActivity.kt` — `enterPictureInPictureMode` 改 `.getOrDefault(false)`；新增 600ms 看门狗，系统回调丢失时复位 `isEnteringPipMode`，不再永久卡在 PiP 形态。

**核心链路**

3. `PlayerViewModel.markDetached(instance, wasPlaying)` + `VideoPlayer` — 把 `ON_PAUSE` 记录的"离开前在播"意图传进去，同页返回恢复续播；`ON_STOP` 不再清掉续播意图，"切后台再回来"也能续。
4. `PlayerViewModel.setProgressReporter()` — 落盘前先让播放器上报当前帧，切版本/暂停不再用最多 5s 前的旧位置。
5. `VideoPlayer` — 续播 seek 的判定从"位置严格等于 0"放宽到 1.5s 容差，修掉"缓存源先起播、历史进度后到 → 续播被跳过"的竞态。
6. `VideoPlayer` — 周期落盘只在 `isPlaying` 时执行，暂停态不再反复写库、把条目钉在历史首位。

**性能**

7. `MediaCacheIndex.record()` — 只有"这部影片的第一条 key"同步落盘（决定索引条目是否存在），其余分片走 2.5s 防抖；进程被杀留下的残留分片由 `reconcileOrphanKeys` 按 `videoId#ep:` 前缀认回。一集几百个分片从"几百次全量写"降到 1 次。
8. `DetailViewModel` — `persistProgressNow` 改用常驻的 `Dispatchers.IO.limitedParallelism(1)` 单线程作用域：不随 `viewModelScope` 取消，且按提交顺序串行落库；阻塞分支包 `runCatching`，DB/文件异常不再冒泡到主线程。
9. `HistoryRepository.hasRecord()` — 存在性判断从"读全表 + 反序列化"改成单行查询。

**可用性**

10. `FollowGroupSortSheet.kt` — 重写：`key(group.id)` 修拖一格即断；拖拽手势只挂在右侧把手上（48dp 触控区），整行恢复可滚动；换位步长改为"行高 + 间距"64dp；偏移按当前位次夹紧，拖到首尾后反向拖立即跟手；拖出可视区时按边缘自动滚动；给每行加"上移/下移"无障碍自定义动作。
11. `ProfileScreen.HapticSwitch` — 只有触感开关自身用 `tickForced()`，其余设置项走 `tick()` 尊重全局开关。

**跨站与数据**

12. `CrossSiteVersionResolver` — 探测成功后把"本站版本"反向写进对端 slug 的缓存槽。冷启动（从未访问过对端详情页、对端缓存不存在）时切过去也能直接命中，不再二次探测。新增回归测试覆盖 A→B→A。
13. `CrossSiteActressResolver` — 头像负缓存加 512 条上限并清理过期项；`FollowedActressRepository` 跨站补全显示名时优先保留带括号别名的一侧，不再被对端主名覆盖。

**顺带**

- `PlayerHelpers` — 退出全屏时若窗口仍在横屏，只发方向请求、暂不恢复状态栏，等 `configuration` 变竖屏再恢复，消除旋转过程中的状态栏闪烁。
- `DetailScreen` — 退出全屏同样用旋转门控覆盖整个转回竖屏的过程，控制条不再跟着窗口一起转。
- `README.md` — Room 版本号 v10 → v11。

**第二轮补修（本次）**

14. `VideoPlayer` / `PlayerHelpers` — 修掉一处与"续播 seek 头像"同源的判定分裂。未呼出-横屏的细进度条上，胶囊的**端点映射**用"真的有头像 URL"（`showSeekAvatar`）算滑块直径，而**整体高度**却用"设置开关"（`useSeekAvatar`）预留头像空间。设置开着但这条影片没有演员头像时，真实滑块退回 14dp 圆点，高度却仍按头像预留 68.5dp，结果是胶囊浮在圆点上方约 12dp、端点也对不齐。现在两处统一到同一个判定：`resolveMiniSeekOverlayHeightDp` 的参数改名为 `hasActressAvatar` 并写明"不得直接传设置开关"，`MiniSeekOverlay` 内部自己解析一次头像 URL 再算高度，调用方也改传 `showSeekAvatar`。新增单测锁住"没有头像 URL ⇒ 高度与直径一起回落"。
15. `PlayerHelpers` — 删掉死代码 `resolveThumbRadiusDp`（全仓只有它自己的测试在调用，真实路径早已内联同一公式），同步删掉那条只为它存在的测试。`resolveMiniSeekOverlayHeightDp` 的测试保留。

---

## 5. 验证

```
./gradlew lintDebug testDebugUnitTest assembleRelease --offline  → BUILD SUCCESSFUL
./gradlew :app:compileDebugAndroidTestKotlin --offline            → BUILD SUCCESSFUL
单元测试：73 个测试类 / 385 项 / 0 失败
```

新增回归测试：

- `SiteNavigationComponentsTest.clampSiteDragFraction_keepsPagerOffsetInsideSupportedRange` — 锁死 P0 的钳位行为。
- `CrossSiteVersionProbeCacheTest.cold start switch back hits reverse seeded cache without second probe` — 锁死冷启动不再二次探测。
- `OrphanCacheKeyReconcileTest.empty index never reports live keys as deletable orphans` — 锁死"索引为空时不得判孤儿"的删除边界。
- `WatchTimeAccumulatorTest`（7 例）— 锁死观看时长的批量落库与跨午夜结算，此前完全无覆盖。
- `RotationTopBarFadeTest` 重写 — 从"抄生产参数测框架"改为挂载生产 `DetailTopBarHost`，紧凑屏 / 展开屏各一条。
- `RotationNoStretchTest.playerViewUsesFitResizeMode` — 对生产配置函数断言 `RESIZE_MODE_FIT`。
- `PipPlatformTimingTest`（3 例，仪器）— 用真实 Activity 验证 PiP 平台回调时序，随 `device-tests.yml` 在模拟器上跑。

---

## 6. 未处理与建议

上一轮列的 4 项，3 项已按确认结论落地，1 项仍需要真机：

1. **【已修】孤儿分片对账的删除边界**。`reconcileOrphanKeys` 开头加守卫：索引里一条影片都没有时直接返回空结果，不再把两个池的存活分片判成孤儿。理由是"索引丢失/损坏"与"用户真的没有任何缓存"在这层无法区分，而后者误删的代价是用户手动下载的整集资源。索引正常时残留分片仍按 `videoId#ep:` 前缀认回，不影响回收能力。新增回归测试锁死该行为。
2. **【已修】演员关联的请求上限**。`CrossSiteActressResolver` 新增 `ACTRESS_PROBE_REQUEST_BUDGET = 12`，`probeLtxIdol` / `probe123AvActress` 各自持有一份预算，在候选详情校验、档案校验、搜索接口调用与搜索循环里逐次扣减，扣到 0 即中断。这样最坏情况下单次关联解析的网络往返从"候选数 × 查询数"这种乘积累积，收敛到一个固定上界。
3. **【已修】切站触感与计划文档冲突**。确认"切站给触感"是最终意图（`99d1280` 起代码即如此），因此改文档而非改代码：`docs/plans/v1.7.1-refactor/04-haptics.md` 补充 2026-12-13 的更新说明、划掉"彻底不震动"一行，并新增"当前语义"段落说明——切站震动存在，且受全局触感开关控制；关闭开关后唯一仍震动的只剩「触感反馈」开关自身（`tickForced()`，用于开/关这一下的确认）。
4. **【待真机】PiP 关闭判定依赖平台时序**。`PipDismissDetector` 假设"关闭 PiP 必走 onStop、回全屏不走 onStop"。部分 ROM 在自动进入 PiP 时可能先派发 `onStop`，会误判成"关闭"并立刻上锁。这部分只能靠真机（Android 12/13/14 各一台）验证：进入 PiP、关闭 PiP、PiP 中点通知返回、PiP 中切后台。仓库已有的 `device-tests.yml`（api 35 模拟器）可以跑通流程，但模拟器无法覆盖 ROM 差异，只能证明"系统确实按假设顺序回调"这一层；`PipDismissDetectionTest` 已覆盖事件序列本身的状态机逻辑，所以剩下的是平台行为验证，不是代码缺陷。

---

## 7. 第三轮：发版前收尾（已全部处理）

上一节列的 A / B / C 三类，除「DetailViewModel 整体拆分」外全部落地。

**A 类（全部已修）**

| # | 位置 | 处理结果 |
|---|---|---|
| A1 | `DetailViewModel.commitHistoryNow()` | 改成 `latest != null` 时只发一次 `updateProgress`（它本身就是 upsert，会建行），`latest == null` 才走 `addRecord`。每次跨门槛从 2 次 get + 2 次 upsert + 2 次 `COUNT(*)` 降到 1 次，也不再写两个不同的 `watchedAt`。 |
| A2 | `RotationTopBarFadeTest` | 把顶栏显隐抽成生产 composable `DetailTopBarHost(visible, isExpandedScreen, content)`，`DetailScreen` 与测试共用同一份实现。测试改为直接挂载它，并断言两条不变量：半程仍在淡出（不是瞬时消失）、越过 `Motion.OVERLAY_MS` 后节点必须已移除（此时旋转门控才发方向请求）。紧凑屏与展开屏各一条。 |
| A3 | `RotationNoStretchTest` | 拆成两条互补断言：`containerBoundsInterpolateWithoutHardCut`（容器不硬切）+ `playerViewUsesFitResizeMode`（真正决定比例不变的那一层）。后者把生产配置抽成 `PlayerView.applyPlaybackSurfaceConfig(...)`，测试 inflate 同一个 `detail_player_view` 布局后调用**同一个函数**再断言 `RESIZE_MODE_FIT`，不再是自证。 |

**B 类**

- `PlayerControls.kt` 的裸 `42.dp` 改为引用**已存在**的 `PLAYER_CONTROLS_ACTION_ROW_HEIGHT_DP`（这个常量本来就有，只是布局没用它）。
- `DetailViewModel` 的观看时长记账抽成纯逻辑 `WatchTimeAccumulator`，并补了 7 条单测——其中「跨午夜先把旧批次记到旧日期」这条边界原先完全没法测（ViewModel 带 Android 依赖）。文件从 1291 行降到 1282 行。
- **未做：DetailViewModel 整体拆分。** 理由见第 9 节。

**C 类（已用 CI 覆盖，不再是纯人工项）**

- PiP 平台时序现在有 `PipPlatformTimingTest`（仪器测试），随 `device-tests.yml` 在 api 35 模拟器上执行。见第 8 节。

---

## 8. PiP 平台时序能不能用 GitHub Actions 验证

**能，而且已经做了。**

要区分两件事：

1. **判定逻辑对不对** —— 给定「进入 PiP / 关闭 PiP / 普通切后台」这三套事件序列，`PipDismissDetector` 的结论是否正确。这层是纯逻辑，`PipDismissDetectionTest` 早就覆盖了。
2. **Android 到底会不会按这套序列回调** —— 这是检测器唯一的**前提假设**：关闭 PiP 必走 `onStop`，进入 PiP 与恢复回全屏都不走。前提假设错了，逻辑再对也没用。

第 2 层必须有真设备。以前它被归为"只能人工真机验证"，其实**模拟器就能覆盖**，只是需要真的把 Activity 跑起来：

- `app/src/debug/` 新增 `PipLifecycleProbeActivity`（**只在 debug 变体，release 包不含**），逐个记录 `onResume / onPause / onStop / onPictureInPictureModeChanged` 的真实调用顺序。
- `PipPlatformTimingTest`（androidTest）用 `ActivityScenario` 真实调用 `enterPictureInPictureMode()`，然后：
  - `enteringPipDispatchesPipEnterWithoutStop` —— 进 PiP 后等 600ms，断言**没有** `onStop`。这条挂了就说明平台假设已变，检测器必须改判定依据。
  - `closingPipDispatchesStopAndDetectorMarksDismissed` —— 关闭 PiP 后断言 `onStop` 确实到达，再把真实序列喂给检测器，断言 `pipDismissedOnStop == true` 且允许上锁。
  - `plainBackgroundStopIsNotTreatedAsPipDismiss` —— 普通退后台也有 `onStop`，但不得被判成关闭 PiP。
- 设备不支持画中画时用 `assumeTrue` 跳过（环境限制）；但「声明支持却进不去 PiP」是 `assertTrue` 失败——因为静默跳过会伪装成"已验证"。

`device-tests.yml` 本来就在 api 35 模拟器上跑 `connectedDebugAndroidTest`，所以这三条会自动进 CI，不需要新工作流。

**模拟器覆盖不到的部分**：它只能证明 AOSP / Google APIs 镜像的行为，证明不了 OEM ROM 的偏差（部分 ROM 在自动进入 PiP 时会补一个 `onStop`）。这部分仍然需要真机抽验，但范围已经从"全部靠人工"缩小到"只需验 ROM 差异"。




---

## 9. 为什么没拆 DetailViewModel

这是本轮唯一明确没做的事，说清理由：

- 它 1282 行、48 个函数，横跨详情加载 / 播放进度 / 缓存 / 历史 / 跨站版本 / 追番 / 下载七件事，**确实该拆**。
- 但它身上**没有任何单元测试**——`ViewModel` 带 `Context`、`MediaCache`、Room 依赖，现有 73 个测试类没有一个直接覆盖它的进度写回路径。
- 拆分必须改调用顺序与状态归属。一旦某处漏改（比如 `latestPlaybackProgress` 忘了更新、`historyEntryKnown` 落在错误的类里），编译能过、测试全绿，但用户侧表现是"历史记录丢了 / 返回不续播"——正是这一轮花最多力气修的那两条链路。
- 而且它会和发版混在同一个提交里，出问题很难二分定位。

所以本轮只做**有测试保护的那一半**：把纯逻辑（`WatchTimeAccumulator`）抽出来并补齐单测。整体拆分建议单独立项，前置条件是先给 `DetailViewModel` 的进度写回补上可注入的 `PlaybackProgressSink` 假实现 + 一组行为测试，再动手拆。
