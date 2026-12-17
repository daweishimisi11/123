# 创作者同站多路径聚合与手动合并方案

> 适用范围：`123` / `LTX` 双站本地关注、跨站映射、本地覆盖及关注作品流聚合  
> 关联规范：[仓库协作与提交规范](../../../AGENTS.md)、[大文件拆分最终实施方案](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)

---

## 一、问题根因（已实证排查结论）

### 1. 当前本地存储主键现状

在 [Entities.kt](../../../app/src/main/java/com/av123/video/data/db/Entities.kt) 中，涉及创作者存储的核心表有三张：

| 表名 | 实体类 | 主键 | 站点路径字段 | 说明 |
| --- | --- | --- | --- | --- |
| `followed_actresses` | `FollowedActressEntity` | `path` | `sitePathsJson`（`Map<String, String>`） | 主键为首次关注时的个人页相对路径；`group_items` 与 `feeds` 均通过外键 `actressPath -> path`（`ON DELETE CASCADE`）级联关联 |
| `actress_mappings` | `ActressMappingEntity` | `matchKey` | `site123avPath`、`siteLtxPath` | 主键按 `ja:<日文键>` / `en:<英文键>` / `path:<路径>` 生成；每站仅能存单条路径 |
| `actress_overrides` | `ActressOverrideEntity` | `overrideKey` | `site123avPath`、`siteLtxPath` | 主键生成规则同上；每站仅能存单条路径 |

### 2. 同站双路径异常的因果链

当站点侧将同一创作者拆分出两个独立个人页（例如 `LTX` 存在 `/idol/nao-suzu-mitake` 与 `/idol/suzu-mitake` 两个主页）时，当前逻辑会产生三个联动现象：

1. **两个都关注却只显示一个**：
   - `FollowedActressRepository.upsertFollowInternal`（[FollowedActressRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/FollowedActressRepository.kt#L200-L236)）写入前先调 `findExisting`（依次查 `path`、`japaneseName`，再全表匹配 `FollowedActress.matches` / `matchesActressCrossSite`）。
   - 两个页面只要日文原名或归一化别名命中同一人，就会归并进同一行 `FollowedActressEntity`。
   - 由于 `sitePaths` 以 `siteId` 为 key（`"ltxjav"` 只允许存 1 个 `String`），后关注或后访问的页面路径会**直接覆盖**先前的同站路径，数据库里始终只有 1 条记录。
2. **添加一个进分组后，另一个也会进**：
   - UI 层判断「已关注」状态（`ChannelComponents.kt`、`ChannelVideoComponents.kt`、`ChannelScreen.kt`）与分组写入（`groupIdsForActress`、`replaceActressGroups`）全部通过 `findExisting` / `matches` 映射到同一条 `canonicalPath`。
   - 两个主页实际共享同一行数据库记录与外键 `actressPath`，因此任意一侧修改分组都会同步反映在另一侧。
3. **另一个页面的作品只能靠搜视频才能看到**：
   - 因为同站只保留了 1 个 `sitePaths["ltxjav"]`，`FollowedViewModel` 拉取关注作品流与用户从关注页点进个人页时，只会请求当前留存的那一个路径，被覆盖掉的另一个 `/idol/...` 主页下独有的视频不会被拉取。

---

## 二、总体方案与设计原则

采用 **「同人同站多路径聚合（核心能力） + 可选手动合并/移除别名（兜底能力）」**，将业务上的「一位创作者」与站点上的「多个页面路径」解耦为 `1 : N` 关系。

### 核心设计红线

1. **主键 `path` 仅作不可变行 ID，与存活路径彻底解耦**：
   - `followed_actresses.path` 作为外键父主键保持稳定，**严禁使用 `DELETE + INSERT` 更换主键**，否则外键 `ON DELETE CASCADE` 会清空 `followed_actress_group_items`（分组）与 `followed_actress_feeds`（作品缓存）。
   - 界面跳转、关注流拉取、跨站同步与详情页匹配**一律只读存活路径集合（`sitePaths` + `siteAliasPaths`）**，不再无条件把 `entity.path` 回填或混入存活路径；同时引入已清理死链墓碑（`retiredPathsJson`），防止已被清理的主键旧路径在 `toModel()` / 缓存回写 / 旧链接触发时重新复活。
2. **聚合拉取遵循「部分成功（Partial Success）」与严格错误边界**：
   - 同一创作者在某站挂有多个路径时，并发拉取全部存活路径第 1 页并合并去重；只要至少 1 条路径成功返回，整张创作者卡片即视为成功。
   - **只有主页面请求明确抛出 `HttpStatusException` 且状态码为 `404` / `410` 时**才判定为死链；辅请求（如 `LTX` 的 `/ja/idol/{slug}`、`/idol/media`，`123` 的 `jaActressUrl`）均被 `runCatchingCancellable` 吞错兜底，**绝不得据此清理任何路径**。
   - 以下错误一律归为 **`TransientError`**（瞬时故障），**严禁删除或修改任何路径**：请求超时、IO 异常（`HttpRequestException`）、`429`、`5xx`、其他非 `404/410` 状态码、`ResponseTooLargeException` 以及 HTML/JSON 解析异常。
   - **全部路径或唯一路径均 `404/410` 时的兜底**：绝不删除 `FollowedActressEntity`，绝不把 `sitePaths[siteId]` 置空；保留原记录与本地旧 `FollowedActressFeedEntity` 缓存（无缓存时卡片标 `error = true`），仅移除非首选的额外失效别名（若仅剩最后 1 条路径则予以保留以便用户重试、手动改绑或主动取关）。
3. **站方后续合并时的自愈收敛（3 种场景全覆盖）**：
   - **场景 A（旧页删除，主请求 `404/410`）**：当某站存在 $\ge 2$ 条存活路径且其中某条返回 `404/410` 时，将其从 `siteAliasPaths[siteId]` 移除并写入 `retiredPaths` 墓碑；若它恰好是当前 `sitePaths[siteId]`，将同站剩余存活路径晋升为 `sitePaths[siteId]`，并同步更新 `actress_mappings` 与 `actress_overrides` 中对应站点的路径。
   - **场景 B（`301/302` 重定向，旧页自动跳至主页面）**：网络层透出最终落地路径 `finalRelativePath`；若检测到落地路径与请求路径不同且仍属于同站个人页（如 `/idol/nao-suzu-mitake` → `/idol/suzu-mitake`），将旧路径记入 `retiredPaths`、落地路径加入 `siteAliasPaths[siteId]`，并将 `sitePaths[siteId]` 收敛为落地路径，避免后续基于旧 slug 调分页接口（如 `/idol/media?u=<oldSlug>`）失效。
   - **场景 C（保留空壳页面，`200 OK` 但 `videos` 为空）**：聚合流对空结果无感；若检测到当前首选 `sitePaths[siteId]` 返回空作品列表而同站另一条存活别名路径返回非空作品列表，自动将首选 `sitePaths[siteId]` 晋升为非空路径，保证点击头像直达有作品的主页。
4. **写入并发与幂等性**：
   - 所有涉及 `sitePathsJson` / `siteAliasPathsJson` / `retiredPathsJson` 的读写（`upsertFollowInternal`、`linkSitePath`、`pruneDeadSitePath`、`convergeRedirectedSitePath`、`promotePreferredSitePath`、合并与移除别名）必须统一包在 `transactionRunner.run { ... }` 内，并在事务内重新 `dao.get(targetPath)` 读取最新实体，防止与并发写入相互覆盖；
   - 若计算后的新实体与事务内旧实体完全一致，**直接 no-op 返回，不调用 `dao.upsert`**，避免触发 `actresses` `StateFlow` 无意义重算导致刷新循环写库。

---

## 三、数据模型、网络契约与迁移设计

### 1. 路径归一化工具（写入与读取统一）

新增统一归一化 helper `normalizeActressSitePath(raw: String): String`：
- 剥离 `?query` 与 `#fragment`，并去除末尾多余 `/`（如 `/idol/suzu-mitake?page=2` → `/idol/suzu-mitake`）；
- 所有写入入口（`upsertFollowInternal`、`linkSitePath`、合并事务、备份导入清洗）与读取/比较入口（`pathsForSite`、`allSitePaths`、`matches`）统一调用该函数，确保带 query 参数的路径不会产生重复别名。

### 2. Room 实体与迁移（`v12 -> v13`）

在 `FollowedActressEntity`（[Entities.kt](../../../app/src/main/java/com/av123/video/data/db/Entities.kt#L106-L116)）新增两个带默认值的非空列，并同步更新 `Entities.kt` 类 KDoc 注释：

```kotlin
val siteAliasPathsJson: String = "{}",
val retiredPathsJson: String = "[]"
```

- **字段语义**：
  - `sitePathsJson`：保持 `Map<String, String>`（`siteId -> 当前首选存活主路径`），兼容原有备份结构；
  - `siteAliasPathsJson`：`Map<String, List<String>>`（`siteId -> 该站全部已知存活路径有序列表`），如 `{"ltxjav": ["/idol/suzu-mitake", "/idol/nao-suzu-mitake"]}`；
  - `retiredPathsJson`：`List<String>`（已由 `404/410` 清理或 `301/302` 重定向退役的路径墓碑集合）；**仅当用户主动在该路径页面再次点击「关注」或手动绑定时**，才从 `retiredPaths` 中移除并重新激活。
- **Room 迁移（`VideoHubDatabase.kt`）**：
  - 数据库版本由 `12` 升至 `13`，补充 `MIGRATION_12_13`：
    ```sql
    ALTER TABLE followed_actresses ADD COLUMN siteAliasPathsJson TEXT NOT NULL DEFAULT '{}';
    ALTER TABLE followed_actresses ADD COLUMN retiredPathsJson TEXT NOT NULL DEFAULT '[]';
    ```
  - 编译生成并提交 `app/schemas/` 中 `13.json`；
  - 同步更新 `androidTest` 中的 [VideoHubDatabaseMigrationTest.kt](../../../app/src/androidTest/java/com/av123/video/data/db/VideoHubDatabaseMigrationTest.kt)（既有 **9 处** `assertEquals(12, ...)` 更新为 `13`，并新增 `v12 -> v13` 迁移测试用例，验证旧数据默认值与后续外键完整性）。

### 3. `toModel()` 回填与 `FollowedActress` 领域方法

在 [FollowedActressRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/FollowedActressRepository.kt) 中重构 `toModel()` 与模型方法：

- **`FollowedActressEntity.toModel()`**：
  - 解码 `decodedPaths`（`sitePathsJson`）、`decodedAliases`（`siteAliasPathsJson`）与 `retiredSet`（`retiredPathsJson`）；
  - **仅当** `path.isNotBlank()`、`path !in retiredSet`、`!decodedPaths.containsKey(primary)` 且 `decodedAliases[primary].isNullOrEmpty()` 时（兼容早期无 `sitePathsJson` 的旧行），才回填 `decodedPaths[primary] = cleanPath`；
  - 确保 `decodedPaths` 中每个站点非空主路径都包含在 `siteAliasPaths[site]` 中（且排除 `retiredSet` 中的路径）。
- **`FollowedActress` 领域模型**：
  - 新增 `siteAliasPaths: Map<String, List<String>> = emptyMap()` 与 `retiredPaths: Set<String> = emptySet()`；
  - `pathsForSite(siteId: String): List<String>`：按「`sitePaths[siteId]` 在前 + `siteAliasPaths[siteId]` 其余存活路径在后」去重返回（全部过滤 `retiredPaths`）；**仅当两者均为空且 `primarySiteId == siteId` 且 `path !in retiredPaths` 时**才兜底返回 `listOf(cleanPath)`；
  - `allLivePaths(): Set<String>`：汇总 `sitePaths.values`、`siteAliasPaths.values`（及在有需要兜底时未退役的 `path`），排除 `retiredPaths`；
  - `matches(targetPath, targetJapaneseName, targetName)`：
    - 路径精确匹配改为检查归一化后的 `targetPath in allLivePaths()`；
    - `123` 侧同 slug 模糊匹配（当前 95–103 行）同样遍历 `allLivePaths()` 中所有非 `LTX` 路径的 slug，不再只看 `path` 与 `sitePaths`；
    - 当 `targetPath in retiredPaths` 时，仅允许在「用户显式传入路径进行重新关注/手动绑定」场景重新激活，普通关注态识别不将其视为存活绑定。

### 4. 网络重定向检测契约定稿

现状核对：
- `HttpClient.kt` 中 `HttpResponse(code, body, headers)` 无最终 URL（`OkHttpClient` 默认自动跟随重定向）；
- `LtxJavVideoDataSource` 的构造参数 `httpGet: suspend (url: String, headers: Map<String, String>) -> String` 已被 `LtxJavParsersTest`（6 处）与 `CrossSiteVersionAndActressResolverTest`（1 处）共 7 处单测直接注入；
- `JsoupVideoDataSource.fetchDoc` 调用 `HttpClient.getString`。

契约改造（保持全部现有调用方与 7 处单测源码零破坏）：
1. **`HttpClient.kt`**：
   - `HttpResponse` 新增默认字段 `val finalUrl: String = ""`，在 `execute` 返回处由 `r.request.url.toString()` 填充；
   - 新增 `HttpStringResult(val body: String, val finalUrl: String)` 与 `suspend fun getStringWithFinalUrl(url, headers, timeoutMs): HttpStringResult`（内部复用 `execute` 并维持 `code !in 200..399` 抛 `HttpStatusException` 的语义）；原 `getString(...)` 委托之并返回 `body`，签名不变。
2. **`CategoryPage`（`Models.kt`）**：
   - 新增默认字段 `val finalRelativePath: String? = null`（不影响现有序列化与构造调用点）。
3. **`LtxJavVideoDataSource.kt` & `JsoupVideoDataSource.kt`**：
   - `LtxJavVideoDataSource` 保留主构造参数 `httpGet`（仅在单测注入时使用）不变，增加内部辅助请求入口或可选 `httpGetWithFinalUrl`：生产默认走 `HttpClient.getStringWithFinalUrl`，单测仅传 `httpGet` 时回退 `finalUrl = url`；
   - `fetchIdolDetail` 对主页面请求提取 `finalRelativePath = SiteUrls.pathAndQuery(finalUrl).substringBefore('?')` 写入 `CategoryPage.finalRelativePath`（辅请求 `/ja/idol/...`、`/idol/media` 仍保持 `runCatchingCancellable` 兜底，不参与重定向/404 判定）；
   - `JsoupVideoDataSource` 的 `fetchCategoryPage` / `fetchByPath` 主请求同步透传 `finalRelativePath`。

### 5. 遗漏读写点全量对齐清单

实施时必须同步更新以下已排查出的单路径假设代码：

1. **`FollowedActressRepository.linkSitePath`**（[FollowedActressRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/FollowedActressRepository.kt#L249-L278)）：
   - 改为在 `transactionRunner.run` 内重读最新实体；
   - 若 `targetPath` 已存在于该站的 `pathsForSite(targetSiteId)` 且 `nextJa` 无变化则 early return；
   - 若 `sitePaths[targetSiteId]` 已有存活主路径且与 `targetPath` 不同，**保留原主路径，将 `targetPath` 追加至 `siteAliasPaths[targetSiteId]`**（若之前为空才写入 `sitePaths[targetSiteId]`）。
2. **`FollowedViewModel.enrichFollowedActressesFromLocalCache` 与 `collectActressPaths`**（[FollowedViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt#L776-L904)）：
   - `collectActressPaths(actress)` 改为返回 `actress.allLivePaths()`；
   - 本地回填匹配到的 `override` / `mapping` 路径时，若 `nextPaths[siteId]` 已存在另一存活路径，不再丢弃，而是同步并入返回模型的 `siteAliasPaths` 供前端展示与聚合读取。
3. **`DetailRepository.matchesFollowedActress`**（[DetailRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/DetailRepository.kt#L688-L706)）：
   - 同 slug 匹配扩展至遍历 `followed.allLivePaths()` 中所有非 `LTX` 路径（不仅限于 `followed.path` 与 `followed.sitePaths.values`）。
4. **`BackupRepository.normalizeImportedFollowedActresses`**（[BackupRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/BackupRepository.kt#L125-L147)）：
   - 反序列化并规范化 `siteAliasPathsJson` 与 `retiredPathsJson`，并将 `entity.siteAliasPathsJson == normalizedAliasJson && entity.retiredPathsJson == normalizedRetiredJson` 纳入未变更判断，避免漏写新字段；恢复自定义头像时也检索 `model.allLivePaths()`。

---

## 四、关注作品流聚合与手动合并机制

### 1. 纯逻辑聚合器 `FollowedFeedAggregator`（独立文件 + 高可测性）

为避免撑爆 `FollowedViewModel.kt`（已达 `38.6 KiB`），在 `ui/screens/followed/` 新建 `FollowedFeedAggregator.kt`，**不依赖 `SiteRegistry` 与 `ViewModel`**：

- **契约签名**：
  ```kotlin
  sealed interface AliasPathFetchOutcome {
      data class Success(val videos: List<Video>, val finalRelativePath: String? = null) : AliasPathFetchOutcome
      data object NotFound : AliasPathFetchOutcome // 仅主请求 HTTP 404/410
      data object TransientError : AliasPathFetchOutcome // 超时/IO/429/5xx/OOM/解析异常
  }

  internal suspend fun aggregateSiteFeeds(
      paths: List<String>,
      preferredPath: String,
      fetchPath: suspend (path: String) -> AliasPathFetchOutcome
  ): AggregatedFeedResult
  ```
- **请求并发与信号量防死锁**：
  - `fetchLock = Semaphore(4)` 的 **permit 粒度必须下沉到单次 `fetchPath(path)` 网络请求内部**，严禁外层 `loadActress` 持锁后再在内部申请 permit（防止 4 个并发创作者同时各自拉 2 个别名时直接死锁）；
  - 单个创作者内部多别名按**串行或每创作者限流 2 并发**执行，且针对本次会话已返回 `NotFound` 的路径在自愈写回前不重复触发；
  - 视频去重键：优先 `VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })`，无编号时退回 `video.id`；保持首选路径结果顺序在前、别名路径新片去重追加。
- **聚合结果输出**：
  - `videos: List<Video>`（若至少 1 条 `Success` 则合并去重；全部失败则标记 `allTransientFailed` 或 `allNotFound`）
  - `deadPaths: List<String>`（`NotFound` 路径）
  - `redirectedPaths: Map<String, String>`（`requestedPath -> finalRelativePath`）
  - `nonEmptyPreferredCandidate: String?`（当 `preferredPath` `Success` 但为空且存在非空 `Success` 路径时给出晋升候选）

### 2. 手动合并与移除别名事务（`FollowedActressMergeService`）

新建独立事务服务 `FollowedActressMergeService.kt`，负责合并、移除别名与自愈写回：

1. **手动合并事务 `mergeFollowedActresses(primaryPath: String, duplicatePath: String)`**（`DbTransactionRunner.run` 内执行）：
   - 事务内重读 `primary` 与 `duplicate` 最新实体（任一不存在或相等则 no-op）；
   - **字段合并规则**：
     - `followedAt = minPositive(primary.followedAt, duplicate.followedAt)`（保留更早关注时间）；
     - `hasUnreadUpdate = primary.hasUnreadUpdate || duplicate.hasUnreadUpdate`；
     - `primarySiteId = primary.primarySiteId`；
     - `name` / `japaneseName` / `meta` / `avatarUrl` 沿用现有择优策略（`hasAliasSuffix` 优先、`selectPreferredAvatar` 优先本地裁剪与 `123` 头像）；
     - `sitePaths`：保留 `primary` 已有站点首选路径，仅补充 `primary` 缺失站点的首选路径；
     - `siteAliasPaths`：按站点合并去重 `primary` 与 `duplicate` 的全部存活路径（归一化并排除双方 `retiredPaths` 交集以外的活跃路径，若手动合并了先前被退役的路径则激活之）；
   - **分组迁移**：读取 `duplicate` 在 `followed_actress_group_items` 的全部 `groupId`，与 `primary` 现有分组合并去重后写入 `primary`，清理 `duplicate` 分组项；
   - **扩展 `ActressOverrideRepository` 多路径合并**：现有 `mergeOverridesForBinding(path123av, pathLtx)` 仅支持每站单路径，**必须新增多路径版本** `mergeOverridesForPaths(paths123av: List<String>, pathsLtx: List<String>, name, japaneseName)`，将涉及的全部旧 `override` 记录（含两个 `LTX` 路径各自的记录）合并为同一条并补齐存活路径；
   - **`actress_mappings` 协同处理**：因为 `ActressMappingEntity` 每站仅存单条路径，合并时保留指向 `primary` 存活路径的映射（若 `duplicate` 持有 `isManualBinding = true` 而 `primary` 没有对应跨站映射，则迁移到 `primary` 存活路径），并清理指向已被合并掉的旧路径的冗余负缓存/过时行；
   - **作品缓存（`followed_actress_feeds`）与 VM 状态失效**：
     - 事务内按站点合并 `primary` 与 `duplicate` 的本地缓存视频列表（去重后写回 `(primary.path, siteId)`，避免 `FollowedViewModel` 因命中 `initialSyncHandled` 与本地缓存而跳过刷新导致页面看不到 `duplicate` 视频）；
     - 删除 `duplicate` 行（外键级联清理其残留项）；
     - 合并完成后向 `FollowedViewModel` 发出刷新信号（清理 `primary.path` 对应的 `initialSyncHandled` 并触发一次局部刷新，立即拉取最新聚合流）。
2. **移除非主别名路径（v1.8.4 范围明确界定）**：
   - v1.8.4 **仅支持在「已聚合主页」列表移除非主别名路径（解除聚合）**，不做自动拆分新建独立关注行：
     - 若原因为**不同名创作者被手动误合并**，从 `siteAliasPaths` 移除后，因双方无自动名称匹配关系，`matches` 自动恢复互不命中，用户可随时各自重新关注；
     - 为避免刚移除的同日文名路径在页面回刷时立刻又被自动归并，v1.8.4 暂不引入额外的「强制同日文名拆分黑名单」表（因站点同日文名双页面本就是同一人，用户移除通常只用于错误别名或死链清理）；后续若确有“同名不同人强制拆分为两行”诉求，再单独增加 `isolatedAliasPairs` 配置。

### 3. UI 入口与弹窗合规

- **弹窗合规红线**：全部新增对话框、BottomSheet、下拉菜单必须使用 `AppModalOverlays.kt` 提供的 `AppAlertDialog`、`AppModalBottomSheet`、`AppDropdownMenu`，禁止裸调用 Material3 / Compose 原生弹窗组件。
- **个人页入口（`ActressHeroCard` / `ChannelScreen`）**：
  - 若当前已关注该创作者且当前站关联了 $\ge 2$ 条存活路径，在卡片副信息区或 `···` 菜单展示「已聚合 N 个同站主页」，点击打开 `AppModalBottomSheet` 展示全部路径，支持：跳转查看指定分身、设为首选主页（调用 `promotePreferredSitePath`）、移除非主别名；
  - 在 `···` 菜单增加「合并到已有关注」（打开已关注创作者选择器，点选目标后调用 `mergeFollowedActresses`）。
- **我的关注页入口（`FollowedScreen`）**：
  - 在长按管理弹层（`FollowGroupPickerSheet` 或扩展操作面板）提供「合并到其他关注创作者」入口，便于用户直接在关注列表清理历史同名不同字或同人双条目。

---

## 五、大文件拆分与工程边界规划

对照 [大文件拆分最终实施方案.md](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md) 与当前文件实测体量：

| 文件 | 当前体量 | 是否触及与拆分策略 |
| --- | --- | --- |
| `ui/screens/channels/ChannelScreen.kt` | `80,479 B / 78.6 KiB`（1728 行） | **必须先拆后改（P0-1）**：Wave 0 独立 commit 先将内嵌 `ChannelViewModel`（`121–1030` 行）迁至 `ChannelViewModel.kt`，并按 P0-1 迁出 `extractDeduplicatedPageCodeVideos`（`1691–1697` 行）至 `ChannelComponents.kt` 并改 `internal`，同步更新拆分方案归档表 |
| `ui/screens/followed/FollowedViewModel.kt` | `39,569 B / 38.6 KiB`（912 行） | **防膨胀边界**：距 40 KiB 仅差 ~1.4 KiB；多路径聚合、去重与自愈判定一律放入新建的 `FollowedFeedAggregator.kt`，不在原文件堆逻辑 |
| `data/repository/ActressOverrideRepository.kt` | `37,834 B / 36.9 KiB`（875 行） | **防膨胀边界**：多路径合并业务主流程放入新建的 `FollowedActressMergeService.kt`，本文件仅增一个精简的 `mergeOverridesForPaths` |
| `data/crosssite/CrossSiteActressResolver.kt` | `62,721 B / 61.3 KiB`（1372 行） | **按需控制**：仅补充轻量路径刷新/合并 helper，不重构跨站自动探测主体；如后续改动幅度扩大再按 P2-3 拆分 |
| `data/repository/CategoryRepository.kt` | `78,689 B / 76.8 KiB`（1645 行） | **不触及**：个人页保持按当前打开路径拉取，聚合视频流在关注页完成，避免无收益触碰高风险大文件 |
| `ui/screens/followed/FollowedScreen.kt` | `26,764 B / 26.1 KiB`（621 行） | 已于 `v1.8.3` 完成 P1-7 拆分；新增合并选择与别名管理 Sheet 独立放到 `FollowedMergeSheet.kt` |

---

## 六、分波次实施计划与验收门禁

### Wave 0：前置机械拆分（独立 Commit，无行为变化）
- 按 `P0-1` 将 `ChannelScreen.kt` 中的 `ChannelViewModel`（`121–1030` 行）迁出至 `ChannelViewModel.kt`，并将 `extractDeduplicatedPageCodeVideos`（`1691–1697` 行）按待办表迁出至 `ChannelComponents.kt` 并改 `internal`；
- 同步更新 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md` 归档表；
- 验证：`.\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug --console=plain --max-workers=2`。

### Wave 1：数据层、迁移与合并事务（独立 Commit）
- `Entities.kt`（含 KDoc 同步）、`VideoHubDatabase.kt`（`v12 -> v13` Migration + `app/schemas/13.json` 导出）、`BackupRepository.kt`（`normalizeImportedFollowedActresses` 补齐 `siteAliasPathsJson` / `retiredPathsJson` 校验与相等比较）；
- `FollowedActressRepository.kt`（`toModel` 非无条件回填、`pathsForSite` / `allLivePaths` / `matches`、`linkSitePath` 追加别名、`upsertFollowInternal` 唤醒被手动重新关注的墓碑路径、自愈方法事务化与幂等 no-op）；
- `ActressOverrideRepository.kt`（`mergeOverridesForPaths`）与 `DetailRepository.kt`（`matchesFollowedActress` 覆盖 `allLivePaths`）；
- 新建 `FollowedActressMergeService.kt`；
- 单测与迁移测试：
  - 更新 `VideoHubDatabaseMigrationTest.kt` 既有 9 处 `assertEquals(12, ...)` 为 `13` 并新增 `v12 -> v13` 用例；
  - 扩充 `FollowedActressRepositoryTest.kt`（基于 Fake DAO 验证：`toModel()` 不回填已淘汰 `path`、死链清理后外键分组不丢失、并发/幂等写回、合并事务保留更早 `followedAt`/OR `hasUnreadUpdate`/分组去重/`feed` 合并与 `override` 合并、`normalizeImportedFollowedActresses` 兼容）。

### Wave 2：网络重定向契约、聚合拉取与自愈（独立 Commit）
- `HttpClient.kt`（`HttpResponse.finalUrl`、`getStringWithFinalUrl`）、`Models.kt`（`CategoryPage.finalRelativePath`）、`LtxJavVideoDataSource.kt` & `JsoupVideoDataSource.kt`（兼容 7 处现有单测 `httpGet` 注入）；
- 新建 `FollowedFeedAggregator.kt`，接入 `FollowedViewModel.kt`（单路径粒度 `fetchLock` permit、本地 Cache 匹配同步 `allLivePaths`、合并后刷新 `initialSyncHandled`、404/301/空壳自愈触发）；
- 单测：`FollowedFeedAggregatorTest` 覆盖双路径编号去重合并、主请求 `404/410` + 辅请求吞错不误删、唯一路径 `404` 保留原行与旧缓存、全部 `TransientError` 不删别名、301 落地路径收敛、200 空壳晋升非空路径。

### Wave 3：UI 交互与项目文档更新（独立 Commit）
- 新建 `FollowedMergeSheet.kt`（同站分身查看/切主/移除别名 + 手动合并目标选择器，全部使用 `AppModalBottomSheet` / `AppAlertDialog`）；
- 接入 `ChannelScreen.kt` / `ChannelViewModel.kt` / `ChannelVideoComponents.kt` 与 `FollowedScreen.kt`；
- 同步更新 `AppChangelog.kt`（`APP_CHANGELOG`）与 `README.md`（顶部版本徽章、创作者同站多路径聚合与手动合并特性、技术栈 Schema 版本 `12 -> 13` 及新增文件结构，严格遵守中性用语规范）。

### 全量收口验收门禁

```powershell
# 1. 全套构建、单元测试、androidTest 编译与 lint（PowerShell）
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug --console=plain --max-workers=2

# 2. 连接设备/模拟器后执行数据库迁移实跑验证（CI 无设备时至少保证上方 compileDebugAndroidTestKotlin 通过，发版前真机必跑）
.\gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.data.db.VideoHubDatabaseMigrationTest

# 3. 弹窗组件合规自查（仅 AppLockGate.kt 与 AppModalOverlays.kt 允许出现原生调用）
git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java
```
