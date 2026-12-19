# 封面手动替换与固定优先级实施计划（v1.8.5）

> 适用版本：`v1.8.5`（拟）  
> 范围：详情页三点菜单（浏览器打开 / 替换封面）、hornyjav 手动抓取封面、固定封面持久化与最高优先级、LTX 回退、相关缓存与迁移  
> 关联规范：[仓库协作与提交规范](../../../AGENTS.md)、[大文件拆分最终实施方案](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)  
> 状态：已修订定稿（纳入实施前评审意见），待实施；本计划不修改任何代码，仅作为后续 AI/开发者的实施依据

---

## 0. 目标与非目标

### 本轮改动背景与目的（为什么改）

**1. 要解决的问题（用户痛点）**

- `123` 部分作品的封面是 DMM/FANZA 的 `NOW PRINTING` 占位图（如 `SDAB-047`）。当前跨站封面逻辑会把 123 封面当作高优先级来源，导致：
  - 当 `123` 有作品但封面是占位图时，`LTX` 的真实截图封面会被替换成同一张占位图；
  - `123` 没有该作品（仅 `LTX` 有）或 123 封面占位时，缺少获取完整官方封面的手段，只能看 LTX 的 16:9 截图封面。
- 此前调研过自动识别占位封面（宽高比 + 感知哈希/Coil 解码校验）并自动从外部源兜底（hornyjav / DMM / JavMost / JavDB 等），但实施复杂度和运行成本与收益不匹配：
  - 占位封面出现概率很低（千分之一量级），为它给每张图做指纹校验、给每个未命中编号自动请求多个外部源，成本高；
  - 外部源规律不统一（DMM cid 不规则、JavMost 命名/大小写混乱、JavDB 分辨率不稳、部分站点 Cloudflare 拦截），自动链路维护成本高；
  - 用户实际只需要在遇到占位时手动纠偏，而不是全自动兜底。

**2. 为什么采用“手动替换封面 + 固定最高优先级”**

- **零自动成本**：未点击菜单时不产生任何额外图片校验、外部请求或后台任务，不给正常浏览增加负担。
- **一次操作、全局生效且持久**：用户手动替换后写入 `manual_covers`，该编号在所有页面/所有加载路径都优先使用这张固定封面，不被 123 封面、LTX 封面或旧缓存覆盖；重进 App 依然生效。
- **可撤销**：菜单项在已固定时变为「恢复默认封面」，删除固定记录并重新走默认解析，不锁死用户选择。
- **失败可接受**：LTX 条目抓不到 hornyjav 时回退并固定 LTX 原封面，避免再次被 123 占位覆盖；123 占位条目抓不到时保留原状并提示，不会崩溃或破坏数据。
- **只接最可靠的源**：调研中 hornyjav 命中率最高、封面质量最好（`-rm` 多为 800×537 干净官方图，且存在仅 `-rm` 命中或仅 base 命中的情况），因此本轮只接 hornyjav（先 `-rm` 后 base，不实现未证实的 `-sub`）；其他外部源不接入。

**3. 为什么改详情页顶栏（分享图标 → 三点菜单）**

- 详情页右上角原本只有系统分享按钮，缺少封面纠偏入口；直接再加一个图标会让顶栏拥挤。
- 复用演员详情页同款三点菜单（`AppIcons.MoreVert` + `AppDropdownMenu`），把低频操作收进菜单：
  - **浏览器打开**：保留“打开当前详情页 URL”的能力（替代原分享入口的跳转诉求，菜单内不放分享）；
  - **替换封面 / 恢复默认封面**：提供手动封面纠偏入口，并按是否已固定动态切换文案。
- 使用受应用锁保护的 `AppDropdownMenu`，符合 AGENTS.md「应用锁与弹窗层级开发规范」。

**4. 为什么只新增一张 `manual_covers` 表**

- 现有 `cover_mappings` 是**可丢弃的 123 映射缓存**（有 TTL、负缓存、会被批量预热/探测覆盖、会被缓存清理清空）；手动固定封面是**用户数据**（必须永久有效、不可被 123 缓存覆盖或随缓存清理丢失）。
- 因此不把固定封面混入 `cover_mappings`，也不改动其结构；只新增极简的 `manual_covers`（4 列）。详细对比见 4.1。

**5. 为什么保留 P0（123 URL 规范化）与拆分评估**

- 123 详情页封面带 cache-busting query（如 `?6b240443`），`canonicalCoverKey` 未剥离会导致同图误判，影响 fallback 去重与缓存 key；虽不阻塞手动功能，但修复成本低，作为独立前置小修一并做掉。
- 按 AGENTS.md「大文件增量拆分规范」，改动 40KB+ 文件前评估是否顺带拆分；本计划会触及 `DetailScreen.kt` 等大文件，故在第 7 节给出拆分范围、收益与待确认项，批准后按“纯拆分提交 + 功能提交”两笔执行，不混提交。

### 目标

1. 详情页右上角**分享图标**替换为**三点菜单**（与演员详情页同款：`AppIcons.MoreVert` + `AppDropdownMenu`），菜单不再放分享，只放：
   - **浏览器打开**：用外部浏览器打开当前详情页 URL；
   - **替换封面**：手动从 `hornyjav` 抓取封面并固定；已固定时该项文案变为**恢复默认封面**。
2. **手动替换封面**：
   - 按归一化 slug 从 hornyjav 抓图：**先验证 `-rm.jpg`，404/无效再回退 `{slug}.jpg`**（不尝试未证实的 `-sub`）；
   - 成功后写入固定封面记录（`manual_covers`），**优先级最高**，之后所有页面/所有加载路径只加载这张封面，不被 123 封面、LTX 封面或旧缓存覆盖；
   - 再次点击菜单「恢复默认封面」可删除固定记录并恢复默认封面解析。
3. **抓不到时的回退**：
   - LTX 来源条目：回退显示 LTX 原本封面（`fallbackCoverUrl`，没有则用原 `coverUrl`），并把该 LTX 封面固定下来，避免再次被 123 占位封面覆盖；
   - 123 占位条目（无 LTX 对应）：保留原封面/占位，不做额外处理。
4. **不做事前自动校验、不自动请求外部源**：占位概率约千分之一量级，为它给每张图做解码校验或自动外部探测不划算；只保留用户主动触发的手动替换。
5. 不搞全库封面清理/批量重写；旧缓存靠迁移或按编号删除处理。

### 非目标

- 不引入占位指纹检测器（aHash/dHash）、不写 Coil 自定义 Decoder、不新增 `isPlaceholder/isVerified` 等列。
- 不自动接入 DMM / JavMost / JavDB / DMM Affiliate 等外部源（后续如需再扩展源列表）。
- 不在详情页菜单保留系统分享入口（分享功能从详情页移除）。
- 不对全库收藏/历史/离线封面做批量清理或批量重下。
- 不按厂牌/编号前缀写死跳过名单。
- 不在本轮将 `manual_covers` 纳入 `BackupRepository` 备份导入导出（虽为永久用户数据，后续按需要单独补齐）。
- 不主动大文件拆分；拆分须按 AGENTS.md 先向用户确认、独立提交（见第 7 节评估）。
- 不硬编码任何第三方 API Key。

---

## 1. 已确认事实与口径（实施前必读）

- `123` 的占位封面就是 DMM/FANZA 的 `NOW PRINTING` 图；出现概率很低，用户接受“看到占位后手动替换”的交互，不需要自动检测。
- 现有封面优先级（`CoverUrlPolicy.coverTier`）：`isCoverResolvedFromPeer`（123 跨站封面）= 3，123 站点自身封面 = 2，LTX 封面 = 1，空封面 = 0。**本次新增手动固定封面 tier = 4（最高）**。
- hornyjav 实测规律：
  - `https://image.hornyjav.com/image/{slug}-rm.jpg` 优先（`SDAB-045/047/050` 仅 `-rm` 命中，800×537 干净官方图）；
  - `https://image.hornyjav.com/image/{slug}.jpg` 兜底（`SNOS-520` 只有 base 800×538；部分作品 base 只有 446×300，而 `-rm` 是 800×538）；
  - 只试 `-rm.jpg` 与 base `{slug}.jpg` 两个候选；`-sub.jpg` 未证实存在（抽查 3 个编号均 404，调研样本中也没有命中记录），不实现；
  - slug 为 `VideoCodeNormalizer.normalizeSlug(video.code.ifBlank { video.id })`（小写、剥离版本后缀）；
  - 响应可能是 WebP 但后缀 `.jpg`，必须按字节解码，不能按后缀判断。
- 手动固定封面 URL 是外部普通 URL（非 123 `/img2/sNNN/`）：
  - `CoverUrlPolicy.toCardResolutionUrl` / `toHighResolutionUrl` 对非可缩放 URL 原样返回，无需改写；
  - `CoverCacheManager.isStandard123Cover(video)` 必须为 `false`；
  - `SmartCoverInterceptor` 必须识别“该编号已有固定封面”并**跳过 LTX→123 替换、离线 123 重定向与离线升级逻辑**，否则固定封面会被旧 123 占位/缓存换掉；
  - `OfflineCoverFallbackInterceptor` 也不得把失败的固定封面回退成旧的离线 123 封面（否则可能回到占位图）。
- 现有 123 封面 URL 带 cache-busting query（如 `cover.jpg?6b240443`），`CoverUrlPolicy.canonicalCoverKey` 未剥离 query，会导致同图误判；虽不阻塞手动封面，但会影响 fallback/缓存 key 比较，建议作为独立前置小修（P0）。

---

## 2. 实施阶段总览

| 顺序 | 权重 | 阶段 | 核心内容 | 依赖 |
| --- | --- | --- | --- | --- |
| **P0** | 前置（独立小修） | 123 URL 规范化 | `canonicalCoverKey`/`rewriteCoverWidth` 剥离 query/fragment | 无 |
| **P1** | 最高 | 固定封面存储与优先级 | DB v15 `manual_covers`、`Video.isManualCover`、`CoverUrlPolicy` tier/merge、`CrossSiteCoverResolver` 优先返回固定封面、拦截器跳过 123 替换 | P0（可并行） |
| **P2** | 高 | 手动抓取与详情页菜单 | `HornyjavCoverFetcher`、`ManualCoverRepository`、`DetailViewModel` 替换/恢复、详情页三点菜单与浏览器打开、LTX 回退 | P1 |
| **P3** | 收尾 | 测试、验证与文档 | 单测、编译/lint、冒烟、Changelog/README、提交拆分 | P0–P2 |
| **可选** | — | 大文件拆分（待确认） | `DetailScreen.kt` 按 P1-2 拆出 `DetailLayoutMath.kt` / `DetailContent.kt`，独立提交后再做功能 | 用户确认 |

> 说明：
> - DB schema 只在 P1 升一次（`v14 → v15`，仅新建 `manual_covers` 表）；不修改 `cover_mappings` 结构、不全局 `DELETE FROM cover_mappings`。
> - 手动替换/恢复时按编号删除对应 `cover_mappings` 行即可。
> - 不下载任何预览小图；hornyjav 手动抓取下载的就是最终要采用的封面本身。

---

## 3. P0（前置独立小修）：123 封面 URL 规范化

### 3.1 问题

`CoverUrlPolicy.canonicalCoverKey` 目前只替换 `/img2/sNNN/`，不剥离 `?6b240443` / `#fragment`，导致详情页带 query 的封面与列表无 query 的封面被判定为不同图，影响 `sameResizableCoverOrEqual`、`selectHigherResolutionUrl`、`fallbackCoverUrl` 去重和缓存 key。

### 3.2 实施步骤

1. `CoverUrlPolicy` 新增：
   ```kotlin
   /** 去掉 query 与 fragment，用于稳定比较 123 封面与生成缓存 key */
   fun stripQueryAndFragment(url: String): String =
       url.trim().substringBefore('#').substringBefore('?')
   ```
2. `canonicalCoverKey(url)`：先 `stripQueryAndFragment`，再做 `/img2/s\d+/ → /img2/s*/`；空串返回空串。
3. `rewriteCoverWidth(url, targetWidthPx)`：可缩放 123 URL 重写时丢弃 query/fragment；非可缩放 URL 原样返回（保留其 query）。
4. `isResizableCoverUrl` / `extractCoverWidthPx` 内部对去 query 后的串匹配，允许带 query 的输入。
5. 可选：`normalize123CoverUrl(url)` 仅在 `isResizableCoverUrl` 为真时剥离 query，供解析/落库调用。
6. 更新 `CoverUrlPolicyTest`：
   - `s500/...jpg?6b240443` 与 `s800/...jpg` 的 `canonicalCoverKey` 相等；
   - `sameResizableCoverOrEqual` 为 true，`selectHigherResolutionUrl` 选 `s800`；
   - `toCardResolutionUrl`/`toHighResolutionUrl` 输出不带 query；
   - 非 123 URL 的 query 不被剥离；空串、非 http、带 fragment 边界。

### 3.3 验收

- `:app:testDebugUnitTest --tests "com.av123.video.data.playback.CoverUrlPolicyTest"` 通过。
- 独立中文提交，不与后续功能混提交。

---

## 4. P1：固定封面存储与最高优先级

### 4.1 数据库 schema v15（仅新建 1 张 `manual_covers` 小表）

> **表设计决策（已定）**：封面相关只保留两张表——已有的 `cover_mappings`（123 映射缓存，**不改结构**）+ 新增 `manual_covers`（用户固定封面，仅 4 列）。
> 不合并进 `cover_mappings` 的原因：前者是可丢弃缓存（有 TTL、负缓存、会被 `cacheKnown123AvCovers`/`upsertPositiveMapping` 覆盖、会被缓存清理清空），后者是用户数据（永久、不可被 123 缓存覆盖/清理）；且 `coverUrl123av` 下游逻辑默认是 123 可缩放 URL，混入外部 URL 风险高。
> `widthPx/heightPx/createdAt` 无功能用途，不落库；只保留 `normalizedCode`、`coverUrl`、`source`、`updatedAt`。

涉及文件：`Entities.kt`、`Daos.kt`、`VideoHubDatabase.kt`、`VideoHubDatabaseMigrationTest.kt`。

```kotlin
@Entity(tableName = "manual_covers")
data class ManualCoverEntity(
    @PrimaryKey val normalizedCode: String,
    val coverUrl: String,
    val source: String = "hornyjav", // "hornyjav" | "ltx_fallback"
    val updatedAt: Long = 0L
)

@Dao
interface ManualCoverDao {
    @Query("SELECT * FROM manual_covers WHERE normalizedCode = :normalizedCode LIMIT 1")
    suspend fun get(normalizedCode: String): ManualCoverEntity?

    @Query("SELECT * FROM manual_covers WHERE normalizedCode IN (:codes)")
    suspend fun getBatch(codes: List<String>): List<ManualCoverEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ManualCoverEntity)

    @Query("DELETE FROM manual_covers WHERE normalizedCode = :normalizedCode")
    suspend fun delete(normalizedCode: String)

    @Query("DELETE FROM manual_covers")
    suspend fun clear()
}
```

- `VideoHubDatabase`：`version = 15`，`@Database(entities = [..., ManualCoverEntity::class])`，新增 `abstract fun manualCoverDao(): ManualCoverDao`。
- `MIGRATION_14_15`：仅执行建表 SQL（不改 `cover_mappings`）：
  ```sql
  CREATE TABLE IF NOT EXISTS `manual_covers` (
      `normalizedCode` TEXT NOT NULL,
      `coverUrl` TEXT NOT NULL,
      `source` TEXT NOT NULL,
      `updatedAt` INTEGER NOT NULL,
      PRIMARY KEY(`normalizedCode`)
  );
  ```
- 更新 `VideoHubDatabaseMigrationTest`：14→15 后 `manual_covers` 存在且可读写，`cover_mappings` 旧数据保留（不在迁移里清空）。
- 所有测试中的 `FakeCoverMappingDao` 不受影响；若新增 `ManualCoverDao` fake，补在 `ManualCoverRepositoryTest` 等新测试中即可。

### 4.2 `Video` 模型新增字段

`app/src/main/java/com/av123/video/data/model/Models.kt`：

```kotlin
/** 当前封面是否为用户手动固定的封面（优先级最高，不被 123/LTX 合并覆盖） */
val isManualCover: Boolean = false
```

- 默认 `false`，旧缓存 JSON 反序列化兼容。
- 所有显式复制封面字段的地方必须同步带上 `isManualCover`：
  - `CoverUrlPolicy.mergePreferBetterCover` 返回的 `copy(...)`；
  - `DetailRepository.mergeVideo`（约 1390–1400 行）；
  - `MediaCacheIndex` / `HistoryRepository` 等使用 `mergePreferBetterCover` 的路径自动继承；
  - 手工构造 `Video` 的映射点（如 `DownloadsScreen`、`StorageDetailScreen` 若从任务/记录还原 `Video`）按需补 `isManualCover`。

### 4.3 `CoverUrlPolicy` 优先级与合并规则

修改 `coverTier` / `mergePreferBetterCover`：

- `coverTier(video)`：
  ```kotlin
  fun coverTier(video: Video): Int {
      if (video.coverUrl.isBlank()) return 0
      if (video.isManualCover) return 4
      val site = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
      return when {
          video.isCoverResolvedFromPeer -> 3
          site != LTXJAV_SITE_ID -> 2
          else -> 1
      }
  }
  ```
- `mergePreferBetterCover(target, candidate)`：
  - 双方都有值时，tier 高者胜；**tier 4（manual）永远压过 3/2/1**；
  - 同 tier 4 时保留 `target.coverUrl`（同编号固定封面理论上相同）；
  - 当 manual 胜出时：
    - 若 `target` 是 LTX 且 `target.coverUrl` 非空且不同于 manual，则 `fallbackCoverUrl` 优先保留 `target.fallbackCoverUrl`（通常是 LTX 原封面），否则用 `target.coverUrl`；
    - 若 manual 来自 `candidate`，同样规则处理 `target` 的 fallback；
  - 返回 `copy(...)` 时必须带上 `isManualCover = chosenManual`；
  - 非 manual 情形保持现有逻辑不变（123 peer > 123 SITE > LTX，同级同图保留高分辨率）。
- 更新 `CoverUrlPolicyTest`：manual vs peer/123/LTX 的 tier、合并结果、fallback 保留、`isManualCover` 传递。

### 4.4 `CrossSiteCoverResolver` 接入固定封面

涉及文件：`data/crosssite/CrossSiteCoverResolver.kt`。

构造参数新增（默认 null 保持现有测试兼容）：
```kotlin
private val manualCoverDao: ManualCoverDao? = null
```

新增/修改：

| 函数 | 改动 |
| --- | --- |
| 新增 `applyManualCover(video, manual)` | 统一把 `video` 变成固定封面态，规则见下方代码 |
| 新增 `clearStaleManualCover(video)` | `manual_covers` 是唯一权威源：当 DB 未命中但入参 `video.isManualCover == true` 时，复位 `isManualCover = false`（若 `fallbackCoverUrl` 非空则先恢复回 `coverUrl` 并清空 `fallbackCoverUrl`，再继续走默认封面解析），防止「恢复默认」后旧快照（`pageCacheStore` / 历史 / 收藏 / 离线）永久卡在 tier 4 |
| `resolveCover(video, allowSearchFallback)` | 归一化 `normalizedCode` 后**先查 `manualCoverDao.get(normalizedCode)`**；命中则直接返回 `applyManualCover(video, manual)`，**不发任何网络请求**；未命中且 `video.isManualCover == true` 时先 `clearStaleManualCover(video)` 再走现有逻辑。覆盖 123 与 LTX 两个站点 |
| `applyCachedCovers` / `runCachedCoverPass` | 批量读取 `manualCoverDao.getBatch(codes)`，命中则先应用固定封面并跳过 123 缓存/探测（保留 LTX fallback）；未命中且 `video.isManualCover == true` 时先 `clearStaleManualCover(video)`，标记 `changedInDbPass = true` 并继续走默认逻辑 |
| `resolve123AvCover` | 开头查 manual，命中直接返回固定封面，绝不被 123 自身封面覆盖；未命中且 `video.isManualCover == true` 时先 `clearStaleManualCover(video)` 再走默认逻辑 |
| `cacheKnown123AvCovers` | 跳过已有固定封面的 code（不写入/更新 `cover_mappings`，减少旧缓存干扰） |
| `upsertPositiveMapping` | 无需改；固定封面不经由此函数 |

`applyManualCover` 参考实现：

```kotlin
private fun applyManualCover(video: Video, manual: ManualCoverEntity): Video {
    val manualUrl = manual.coverUrl.trim()
    if (manualUrl.isBlank()) return video
    val oldCover = video.coverUrl.trim()
    val fallback = video.fallbackCoverUrl.trim()
        .takeIf { it.isNotBlank() && it != manualUrl }
        ?: oldCover.takeIf {
            video.siteId == LTXJAV_SITE_ID && it.isNotBlank() && it != manualUrl
        }
        ?: ""
    return video.copy(
        coverUrl = manualUrl,
        fallbackCoverUrl = fallback,
        isCoverResolvedFromPeer = false,
        isManualCover = true
    )
}
```

- 说明：LTX 视频此前被 123 封面覆盖时，`fallbackCoverUrl` 存的是 LTX 原封面，因此固定封面态下 fallback 仍是 LTX 原封面；固定封面加载失败时由 UI `onError` 切到该 fallback。
- 固定封面变化后需要通知列表刷新：在 `CrossSiteCoverResolver` 暴露 `fun notifyManualCoverChanged()`（递增 `_mappingRevision`），由 `ManualCoverRepository` 在写入/删除固定封面后调用。

### 4.5 拦截器与缓存：防止固定封面被换回 123

涉及文件：`CoverCacheManager.kt`、`VideoHubApp.kt`。

1. `CoverCacheManager.isStandard123Cover(video)`：
   ```kotlin
   fun isStandard123Cover(video: Video): Boolean {
       if (video.isManualCover) return false
       val site = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
       return site != LTXJAV_SITE_ID || video.isCoverResolvedFromPeer
   }
   ```
2. **请求级锁定参数（不在每张图重复查库/判断优先级）**：
   - 优先级判断已在“每个视频解析一次”的阶段完成，结果体现在 `Video.coverUrl` 与 `Video.isManualCover` 上；图片加载阶段只读取这个结果，不再查 Room、不再做 tier 比较。
   - `CoverCacheManager` 新增常量与参数：
     ```kotlin
     private const val PARAM_IS_MANUAL_COVER = "av123_cover_is_manual"
     ```
     `buildCardImageRequest` 与 `buildHighResImageRequest` 增加参数：
     ```kotlin
     isManualCover: Boolean = false
     ```
     构建请求时写入：
     ```kotlin
     .setParameter(PARAM_IS_MANUAL_COVER, isManualCover, memoryCacheKey = null)
     ```
   - 调用点传入 `video.isManualCover`（并同步补入相关 Composable 的 `remember(...)` key，避免状态变更不触发重建）：
     - `VideoCards.kt`（125 行 `remember` key、128/133 行 `VideoCoverImage`）
     - `DetailComponents.kt`（777 行、811/829 行 `PlayerArea` 的 card/highRes 请求）
     - `DetailViewModel.kt`（763 行 `preloadHighResCover`、824 行 `ensureOfflineCoversCached`）
     - `VideoPreviewDialog.kt`（355 行 `remember` key、357/362 行请求）
     - `ZoomableCoverDialog.kt`（56 行新增 `isManualCover: Boolean = false` 参数，71 行透传，并同步所有调用点）
     - `FavoritesOverview.kt`（428 行 `remember` key、430/435 行请求）
     - `HistoryScreen.kt`（656 行 `remember` key、659/664 行请求）
     - `ActressCoverCropSheet.kt`（131/192 行请求）
     - `OfflineDownloadManager.kt`（70/79/166/216 行）：离线下载任务模型补 `isManualCover` 字段、`isStandard123Cover` getter 排除 `isManualCover`，创建/更新任务时从 `Video.isManualCover` 复制
     - `DownloadsScreen.kt`（146/159/164/892 行）：列表 `applyCachedCovers` 还原 `Video` 与 `copy` 回写时同步 `isManualCover`，图片请求传入 `task.isManualCover`
     - `MediaCacheIndex.kt`（94/100–101/443/472/911/939/1132/1146/1154 行）：`CachedVideoMedia` 补 `isManualCover`、`isStandard123Cover` getter 排除 `isManualCover`，缓存读写/合并保留 `isManualCover`
     - `StorageDetailScreen.kt`（750/1205/1393/1406/1411 行）：`withLocal123Covers` 还原 `Video` 与 `copy` 回写时同步 `isManualCover`，两处图片请求传入 `isManualCover`
   - **回退态参数语义（重要）**：在 `VideoCards.kt` / `DetailComponents.kt` / `HistoryScreen.kt` / `ZoomableCoverDialog.kt` 等处，当固定封面加载失败并切换到 `useFallbackCover = true`（加载 LTX 原封面）时，`isStandard123` 置为 `false`，但 **`isManualCover` 仍须保持为 `true`**；否则 `SmartCoverInterceptor` 会把回退出来的 LTX 原封面再次替换成 123 占位图。
   - **仓库层探测守卫**：`CategoryRepository.kt`（334、437 行）与 `FeedRepository.kt`（165、192 行）中判断 `!it.isCoverResolvedFromPeer` 的条件同步补上 `!it.isManualCover`，避免对已固定条目重复触发批量跨站探测。
   - `SmartCoverInterceptor`：
     - 读取 `isManualRequest = request.parameters.value<Boolean>(PARAM_IS_MANUAL_COVER) == true`；
     - 若为 true：**直接 `return chain.proceed(request)`**（跳过全部 LTX→123 替换、离线 123 重定向、标准 123 升级逻辑；固定封面 URL 本身已是最终 URL，无需缩放/查表）。
   - `OfflineCoverFallbackInterceptor`：
     - 读取同一参数；`ErrorResult` 分支若 `isManualRequest == true`，**直接返回 ErrorResult，不做离线 123 兜底**，让 UI 的 `onError` 使用 `fallbackCoverUrl`（LTX 原封面）。
   - 这样每张图片请求只多读一个布尔参数，不产生任何 Room 查询或优先级计算；固定封面 URL 独立于 123/LTX URL，Coil 内存/磁盘缓存按该 URL 正常命中，不会与 123 占位缓存串用。
3. `VideoHubApp` 无需为拦截器注入额外 DAO；固定封面的权威来源仍是 Room `manual_covers`，但只在解析/写入阶段访问（按页批量读取或单个详情读取）。
4. 旧快照/未解析视频：所有列表/详情/收藏/历史/下载/存储页面在加载时都会先经 `CrossSiteCoverResolver.applyCachedCovers` / `resolveCover`（批量读 `manual_covers`）把固定封面写回 `Video` 并带上 `isManualCover=true`，因此 UI 拿到的 `Video` 已是最新结果；页面缓存/磁盘缓存中旧的占位 `coverUrl` 会在该次解析中被固定封面覆盖。

### 4.6 仓储与详情合并保护

- `DetailRepository.mergeVideo` 中 `base.copy(...)` 增加 `isManualCover = coverMerged.isManualCover`。
- `DetailRepository.enrichCrossSite` 已通过 `coverResolver.resolveCover` + `mergePreferBetterCover` 走 manual 逻辑，无需额外分支。
- `DetailViewModel.mergeCrossSiteFields` / `mergePreserveEnrichedFields` 使用 `mergePreferBetterCover`，自动保留 manual。
- `MediaCache.saveOfflineVideo` / `MediaCacheIndex` 合并封面时 `mergePreferBetterCover` 已带 manual；确认 `Video` 的序列化字段包含 `isManualCover`，且 `MediaCacheIndex` 相关读写/回写均保留 `isManualCover`。
- **离线封面仓库保护（避免旧 123 占位反杀手动封面）**：
  - 现有 `MediaCache.ensureOfflineCoversCached`（1001–1017 行）在 `OfflineCoverStore.hasStandard123Cover` 为真且 `!isPrimary123` 时，会直接 `evictCoilEntries(appContext, primaryCoverUrl)` 并 `return`；现有 `OfflineCoverStore.upgradeIfAlreadyCached`（342–347 行）中 `existingIs123 && !isStandard123Cover` 也会拒绝覆盖。
  - **本轮明确契约**：手动封面不写入 `OfflineCoverStore`（不破坏原有离线 123 封面记录，便于「恢复默认」）。为 `MediaCache.ensureOfflineCoversCached` 增加 `isManualCover: Boolean = false` 参数（`DetailViewModel.kt:824` 及调用处传入），当 `isManualCover == true` 时直接 `return`，**不调用 `evictCoilEntries`、不读取/覆盖 `OfflineCoverStore`**；离线场景下 Coil 磁盘缓存（已设置 `respectCacheHeaders(false)`）会保留已加载的固定封面。

### 4.7 P1 验收

- 存在 `manual_covers` 记录时，`resolveCover`、`applyCachedCovers`、`resolve123AvCover` 均返回固定封面，不发起 123 探测/不读取 123 缓存。
- `manual_covers` 无记录但入参 `video.isManualCover == true` 时，`CrossSiteCoverResolver` 会复位 `isManualCover = false` 并恢复默认解析（防止「恢复默认」后旧快照卡死）。
- 固定封面 `coverTier=4`，`mergePreferBetterCover` 合并后不被 123/LTX 覆盖；`isManualCover` 不丢失。
- `SmartCoverInterceptor` 对固定封面（含 `useFallbackCover = true` 回退态）跳过 123 替换/离线 123 兜底，请求最终加载固定 URL 或 LTX 原封面。
- `MediaCache.ensureOfflineCoversCached` 遇到 `isManualCover == true` 时直接跳过，不误删手动封面 Coil 缓存。
- 迁移 14→15 测试通过，旧 `cover_mappings` 未被清空。

---

## 5. P2：手动抓取 hornyjav 与详情页三点菜单

### 5.1 `HornyjavCoverFetcher`（新文件）

位置建议：`app/src/main/java/com/av123/video/data/crosssite/HornyjavCoverFetcher.kt`。

```kotlin
data class FetchedCover(
    val url: String,
    val source: String
)

class HornyjavCoverFetcher(
    private val fetchBytes: suspend (String) -> ByteArray? = { url -> ... }
) {
    suspend fun fetch(video: Video): FetchedCover?
}
```

- 二进制 GET 使用 `HttpClient.client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()` 派生的客户端（不要直接修改全局共享 `HttpClient.client`，也不要用 `HttpClient.execute`，其 body 是 String）；最大字节 5MB、跟随重定向；404/非 2xx/异常返回 null。
- `slug = VideoCodeNormalizer.normalizeSlug(video.code.ifBlank { video.id })`；为空返回 null。
- 候选顺序（**固定先 `-rm`**，不试未证实的 `-sub`）：
  1. `https://image.hornyjav.com/image/{slug}-rm.jpg`
  2. `https://image.hornyjav.com/image/{slug}.jpg`
- 说明：`-sub.jpg` 未证实存在（抽查 `sdab-047`/`snos-520`/`onsd-850` 均 404，调研样本无命中），不实现；如未来确认存在再追加为第三候选。
- 校验：使用 `BitmapFactory.Options().apply { inJustDecodeBounds = true }` 调用 `BitmapFactory.decodeByteArray` 仅解码尺寸（避免为最大 5MB 图分配完整 ARGB_8888 Bitmap 内存），要求 `outWidth > 0 && outHeight > 0`；过滤明显缩略图/无效图（建议 `outWidth >= 300 && outHeight >= 200`，本地校验即可，宽高不落库）；`-rm` 有效即采用（通常 800×538）；`-rm` 404/非图片/过小则试 base；base 有效也采用（可能 446×300，聊胜于无）。
- 注意：响应可能 WebP 但后缀 `.jpg`，按字节解码；不解析 hornyjav 搜索页（避免无关结果），只做编号直拼。
- 单测 `HornyjavCoverFetcherTest` 用 fake `fetchBytes` 覆盖：先 `-rm`、`-rm` 404 回退 base、`-rm` 无效回退 base、两者都失败返回 null、WebP 字节、slug 归一化。

### 5.2 `ManualCoverRepository`（新文件）

位置建议：`app/src/main/java/com/av123/video/data/repository/ManualCoverRepository.kt`。

依赖：`manualCoverDao`、`coverMappingDao`、`hornyjavCoverFetcher`、`coverResolver`（用于 `notifyManualCoverChanged`）、`clockMs`。

```kotlin
sealed interface ManualCoverResult {
    data class Replaced(val coverUrl: String, val source: String, val fallbackUrl: String) : ManualCoverResult
    data class FallbackLtx(val coverUrl: String) : ManualCoverResult
    data object Failed : ManualCoverResult
}

class ManualCoverRepository(...) {
    suspend fun lookup(normalizedCode: String): ManualCoverEntity?
    suspend fun replaceCover(video: Video): ManualCoverResult
    suspend fun restoreDefault(video: Video): Boolean
}
```

**`replaceCover(video)` 流程**：
1. `normalizedCode = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })`；为空返回 `Failed`。
2. 计算 LTX 原封面候选 `ltxOriginalCover`（仅当 `video.siteId == LTXJAV_SITE_ID`）：
   - `video.fallbackCoverUrl.trim()` 非空且不等于当前 manual URL → 用它；
   - 否则若 `video.coverUrl` 非空且 `!CoverUrlPolicy.isResizableCoverUrl(video.coverUrl)`（复用动态规则判断，**不要硬编码域名**）且不等于当前 manual URL → 用 `video.coverUrl`；
   - 否则为空。
3. 调 `hornyjavCoverFetcher.fetch(video)`：
   - **成功**：`manualCoverDao.upsert(ManualCoverEntity(normalizedCode, url, source="hornyjav", updatedAt=now))`；删除该 code 的 `cover_mappings` 行（`coverMappingDao.delete` 如不存在则用 SQL `DELETE FROM cover_mappings WHERE normalizedCode = :code` 新增 DAO 方法）；`coverResolver.notifyManualCoverChanged()`；返回 `Replaced(url, "hornyjav", ltxOriginalCover)`。
   - **失败且 `ltxOriginalCover` 非空**：写入固定记录 `ManualCoverEntity(normalizedCode, ltxOriginalCover, source="ltx_fallback", updatedAt=now)`（同样删 `cover_mappings` 行、bump revision）；返回 `FallbackLtx(ltxOriginalCover)`。这样 LTX 原封面也获得最高优先级，不会被 123 占位再次覆盖。
   - **失败且无 LTX 原封面**：不改 DB，返回 `Failed`（123 占位卡保留原状）。
4. `restoreDefault(video)`：
   - 计算 `normalizedCode`；`manualCoverDao.delete(normalizedCode)`；删除该 code 的 `cover_mappings` 行（确保重新按默认逻辑解析，不读旧缓存）；失效/清理对应 `pageCacheStore` 详情缓存（避免重进详情先读到旧的 `isManualCover = true` 快照）；`coverResolver.notifyManualCoverChanged()`；返回是否删除成功。
   - 恢复后的默认解析由详情页重新拉取/解析完成（见 5.3）。

**DAO 补充**：`CoverMappingDao` 增加 `@Query("DELETE FROM cover_mappings WHERE normalizedCode = :normalizedCode") suspend fun delete(normalizedCode: String)`（若已有同名方法则复用），所有 fake DAO 同步补实现。

**单测 `ManualCoverRepositoryTest`**（fake fetcher/DAO）：
- hornyjav `-rm` 成功写入 `source=hornyjav` 并删 `cover_mappings`；
- `-rm` 404 回退 base 成功；
- 都失败 + LTX 有原封面 → 写 `source=ltx_fallback` 并返回 `FallbackLtx`；
- 都失败 + 123 占位卡 → 返回 `Failed`，DB 不变；
- `restoreDefault` 删除固定记录与 mapping、bump revision。

### 5.3 `DetailViewModel` 替换/恢复动作

涉及文件：`DetailViewModel.kt`（最小接线）、`VideoHubApp.kt`（`AppContainer` 暴露 `manualCoverRepository`）。

- 构造参数新增可选依赖（默认 null 保持现有单测兼容）：
  ```kotlin
  private val manualCoverRepository: ManualCoverRepository? = null,
  ```
  `DetailScreen` 创建 VM 时传入 `container.manualCoverRepository`。
- 新增状态：
  ```kotlin
  private val _coverActionInFlight = MutableStateFlow(false)
  val coverActionInFlight: StateFlow<Boolean> = _coverActionInFlight.asStateFlow()
  ```
- 新增 `fun toggleManualCover()`（或 `replaceOrRestoreCover()`）：
  1. 若 `_coverActionInFlight.value` 为 true 直接返回；取当前 `video ?: return`。
  2. `_coverActionInFlight.value = true`，通过 snackbar/事件提示（如“正在获取封面…”）。
  3. 若 `current.isManualCover`（或 DB 查询存在固定记录）→ **恢复默认**：
     - 记录旧 manual URL、旧 fallback；`manualCoverRepository?.restoreDefault(current)`；
     - 清理 Coil 缓存：`context?.let { CoverCacheManager.evictCoilEntries(it, oldManualUrl, oldFallbackUrl) }`；
     - 重新解析默认封面：调用 `videoRepository.refreshDetail(videoId, reportFailureSnackbar = false, siteId = normalizedSiteId)`，成功后**只合并封面字段**（`coverUrl`、`fallbackCoverUrl`、`isCoverResolvedFromPeer`、`isManualCover=false`）到 `_video`，保留播放源/进度/选集；**若刷新失败**，由于 DB 记录已删除，仍须将 `_video.isManualCover` 置为 `false`，并在 `oldFallbackUrl` 非空且不同于 `oldManualUrl` 时切回 `oldFallbackUrl`（保证 UI 菜单文案/状态与 DB 一致），同时提示失败；
     - 刷新成功提示“已恢复默认封面”。
  4. 否则 **替换封面**：
     - 记录旧 `coverUrl`/`fallbackCoverUrl`；
     - `val result = manualCoverRepository?.replaceCover(current)`；
     - `Failed` → 提示“未找到可用的外部封面，已保留原封面”，不改 `_video`；
     - `Replaced` / `FallbackLtx` → 构造新 `Video`（`coverUrl=result.coverUrl`、`fallbackCoverUrl = 旧 LTX 原封面/原 fallback（排除 manual 自身）`、`isCoverResolvedFromPeer=false`、`isManualCover=true`），**只更新封面相关字段**，保留播放状态；`preloadHighResCover(updated)`；清理旧封面/旧 fallback 的 Coil 缓存（`evictCoilEntries`）；若该视频已离线解锁/固定，按现有 `applyEnrichedVideoUpdate` 的持久化逻辑同步（可选）；
     - 提示成功（`Replaced`：“已替换为 hornyjav 封面”；`FallbackLtx`：“未找到外部封面，已回退到 LTX 封面”）。
  5. `finally` 置 `_coverActionInFlight=false`。
- 注意：`DetailViewModel` 现有 `applyEnrichedVideoUpdate` 会自动 `preloadHighResCover` 并在离线解锁时保存；可复用一个只更新封面字段的私有 helper（不要调用会重置播放状态的 `applyDetail`）。
- 详情页若已有 `mappingRevision` 监听需求：确保手动替换/恢复后 `notifyManualCoverChanged()` 已触发，首页/历史/收藏/下载/存储页会通过 `applyCachedCovers` 刷新固定封面；详情页自身用返回值更新 `_video`。

### 5.4 详情页三点菜单（替换分享按钮）

涉及文件：`DetailScreen.kt`（顶栏 actions，约 788–818 行）、`strings.xml`。

1. **移除分享按钮**：删除现有 `actions` 中的系统分享 `IconButton` 与 `Intent.ACTION_SEND` 逻辑；`shareUrl` 可改名为 `detailPageUrl`（仍按 `sourcePageUrl`/`detailPath`/`siteBaseUrl` 计算）。
2. **新增三点菜单**（与演员详情页同款，必须使用 `AppDropdownMenu`）：
   - 引入 `com.av123.video.ui.components.AppDropdownMenu`、`androidx.compose.material3.DropdownMenuItem`、`AppIcons.MoreVert`；
   - `actions` 内：
     ```kotlin
     var menuExpanded by remember(video?.siteId, video?.id) { mutableStateOf(false) }
     IconButton(onClick = {
         haptics.tick()
         menuExpanded = true
     }) {
         Icon(
             imageVector = AppIcons.MoreVert,
             contentDescription = stringResource(R.string.detail_more_actions)
         )
     }
     AppDropdownMenu(
         expanded = menuExpanded,
         onDismissRequest = { menuExpanded = false }
     ) {
         detailPageUrl?.let { url ->
             DropdownMenuItem(
                 text = { Text(stringResource(R.string.detail_menu_open_in_browser)) },
                 onClick = {
                     menuExpanded = false
                     haptics.tick()
                     openInBrowser(url)
                 }
             )
         }
         DropdownMenuItem(
             text = {
                 Text(
                     stringResource(
                         if (video?.isManualCover == true) R.string.detail_menu_restore_cover
                         else R.string.detail_menu_replace_cover
                     )
                 )
             },
             onClick = {
                 menuExpanded = false
                 haptics.tick()
                 detailViewModel.toggleManualCover()
             }
         )
     }
     ```
   - 菜单项顺序固定：**浏览器打开** → **替换封面 / 恢复默认封面**；不放分享。
   - 浏览器打开：
     ```kotlin
     val openInBrowser: (String) -> Unit = { url ->
         runCatching {
             context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
         }.onFailure {
             scope.launch {
                 snackbarHostState.showAppSnackbar(
                     resources.getString(R.string.detail_open_browser_failed)
                 )
             }
         }
     }
     ```
     （与演员详情页 `ChannelScreen.kt` 的 `ACTION_VIEW` + 失败提示一致。）
   - 菜单在 App 锁定时由 `AppDropdownMenu` 自动保护，无需额外处理；不直接调用 `DropdownMenu`。
3. **字符串资源**（`app/src/main/res/values/strings.xml`）：
   - 新增：`detail_more_actions`（更多操作）、`detail_menu_open_in_browser`（浏览器打开）、`detail_menu_replace_cover`（替换封面）、`detail_menu_restore_cover`（恢复默认封面）、`detail_open_browser_failed`（未找到可用的浏览器应用）、`detail_cover_replacing`（正在获取封面…）、`detail_cover_replaced`（已替换封面）、`detail_cover_fallback_ltx`（未找到外部封面，已回退到 LTX 封面）、`detail_cover_replace_failed`（未找到可用的外部封面，已保留原封面）、`detail_cover_restored`（已恢复默认封面）；
   - `detail_share` 若已无引用则删除（实现时 `git grep detail_share` 确认）。
4. **菜单文案切换**：依赖 `video.isManualCover`；加载详情/缓存/跨站增强后，`CrossSiteCoverResolver` 已应用固定封面，因此进入页面即可正确显示「恢复默认封面」。
5. **加载反馈**：替换/恢复期间可忽略重复点击；通过 snackbar 显示“正在获取封面…”与结果，避免菜单关闭后无反馈。

### 5.5 回退与展示行为

- **LTX 条目（有 123 占位覆盖场景）**：
  - 替换成功 → 主封面为 hornyjav 封面，`fallbackCoverUrl` 为 LTX 原封面；图片加载失败时 `VideoCoverImage` / 详情 `PlayerArea` 的 `onError` 自动切到 LTX 原封面；
  - hornyjav 抓不到 → `ManualCoverRepository` 将 LTX 原封面写入固定记录（`source=ltx_fallback`），主封面直接显示 LTX 原封面并保持最高优先级，不再被 123 占位覆盖；菜单显示「恢复默认封面」。
- **123 占位条目（无 LTX 对应）**：
  - 替换成功 → 固定 hornyjav 封面，`fallbackCoverUrl` 为空（不把占位存成 fallback）；
  - hornyjav 抓不到 → 保持原封面/占位并提示失败。
- **恢复默认封面**：
  - 删除 `manual_covers` 行与对应 `cover_mappings` 行，清 Coil 旧固定封面缓存，重新走默认解析；菜单恢复为「替换封面」。
- **所有页面一致**：列表/详情/收藏/历史/下载/存储通过 `resolveCover`/`applyCachedCovers`/`mergePreferBetterCover` 或拦截器 lookup 获取固定封面；`mappingRevision` 递增触发已监听页面刷新。

### 5.6 P2 验收

- 详情页右上角为三点菜单，菜单含「浏览器打开」「替换封面」，无分享；点击浏览器打开能跳系统浏览器，无浏览器时提示。
- `SDAB-047`/`SDAB-045`/`SDAB-050`（123 占位）在详情页点「替换封面」→ 抓到 hornyjav `-rm` 800×537，界面立即更新，菜单变为「恢复默认封面」；返回列表/重进详情仍显示固定封面。
- `SNOS-520`（hornyjav `-rm` 404）→ 回退 base `snos-520.jpg` 并采用；若 123 真封面存在，手动替换后仍以固定封面为准（符合“固定优先级最高”）。
- LTX 条目抓取失败（例如无 hornyjav 结果）→ 显示/固定 LTX 原封面，不显示 123 占位；菜单显示「恢复默认封面」。
- 123 占位条目抓取失败 → 保持原封面并提示，不崩溃。
- 点击「恢复默认封面」→ 删除固定记录，重新解析默认封面，菜单回到「替换封面」；播放进度/选集/播放源不被重置。
- 未点击菜单时，不产生任何 hornyjav/外部请求，不产生每图校验开销。

---

## 6. P3：测试、验证与文档

### 6.1 必跑命令（仓库根目录）

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug
```

- 涉及 DB 迁移/AndroidTest 时补跑 `:app:compileDebugAndroidTestKotlin`；若环境允许可在**模拟器**跑 `:app:connectedDebugAndroidTest`，**禁止在用户个人手机上安装/卸载/覆盖应用或跑 connectedAndroidTest**（见用户长期规则）。

### 6.2 测试清单

- `CoverUrlPolicyTest`：P0 query/fragment 规范化；manual tier=4 与 `mergePreferBetterCover` 各组合、fallback 保留、`isManualCover` 传递。
- `HornyjavCoverFetcherTest`（新，fake fetcher）：`-rm` 优先、404/无效回退 base、WebP 字节、slug 归一化、全部失败返回 null。
- `ManualCoverRepositoryTest`（新，fake DAO/fetcher）：成功写表 + 删 mapping；LTX 失败写 `ltx_fallback`；123 失败保持；`restoreDefault` 删除并 bump revision。
- `CrossSiteCoverResolverTest`（更新）：固定封面在 `resolveCover`/`applyCachedCovers`/`resolve123AvCover` 优先返回、不探测网络；DB 未命中但入参 `isManualCover=true` 时复位为 `false` 并走默认解析；`cacheKnown123AvCovers` 跳过固定封面；`notifyManualCoverChanged` 递增 revision。
- `MediaCache` / `OfflineCoverStore` 相关测试：`ensureOfflineCoversCached` 遇到 `isManualCover=true` 直接跳过且不误删 Coil 缓存。
- `VideoHubDatabaseMigrationTest`：14→15 创建 `manual_covers`、可读写、`cover_mappings` 保留。
- 拦截器测试（若现有架构可测）：固定封面编号下（含 `useFallbackCover=true` 回退态）`SmartCoverInterceptor` 不替换为 123 缓存、`OfflineCoverFallbackInterceptor` 不做离线 123 兜底。
- `DetailViewModel` 相关测试：`toggleManualCover` 成功/失败/恢复（含 `refreshDetail` 失败仍置 `isManualCover=false` 并回退 `oldFallbackUrl`）状态转换，更新封面时不清空播放状态（如现有测试架构支持）。
- fake DAO 适配：`CoverMappingDao.delete` 新增方法需同步更新 `CrossSiteCoverResolverTest`、`CategoryRepositoryTest`、`DetailCrossSiteEnrichmentTest`、`DetailRelatedCoverEnrichmentTest` 等 fake 实现。

### 6.3 手工冒烟清单（模拟器/真机均可，不改用户手机）

| 用例 | 预期 |
| --- | --- |
| P0：`stripQueryAndFragment` | 剥离 `?6b240443` 等 query 后，123 列表与详情封面仍正常加载（确认 CDN 不依赖 query 鉴权、不卡旧图） |
| 详情页顶栏 | 分享图标已消失，显示三点菜单；菜单只有「浏览器打开」「替换封面」/「恢复默认封面」 |
| 浏览器打开 | 点击后跳转系统浏览器到当前详情页 URL；无浏览器时 snackbar 提示 |
| `SDAB-047`（123 占位）替换封面 | 抓到 hornyjav `-rm` 800×537，详情/列表均更新，重进页面仍为固定封面 |
| `SDAB-045` / `SDAB-050` | 同上，`-rm` 命中 |
| `SNOS-520`（仅 base） | `-rm` 404 后回退 base 800×538 成功 |
| LTX 条目抓取失败 | 显示/固定 LTX 原封面，不再显示 123 占位；菜单为「恢复默认封面」 |
| 123 占位条目抓取失败 | 保留原封面并提示失败，不崩溃 |
| 恢复默认封面 | 删除固定记录，重新解析默认封面，菜单回到「替换封面」，播放进度不丢 |
| 断网/抓取超时 | 不崩溃，保留原封面/回退 LTX，提示失败 |
| 未触发菜单时 | 无任何外部封面请求，无额外图片校验 |

### 6.4 文档与提交

- 发布前按 AGENTS.md：
  - `app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 补充 `v1.8.5` 中文更新日志；
  - `README.md` 更新版本徽章、功能说明、数据库 Schema 版本（如文档中有版本号）。
- 对外文案合规（按 `AGENTS.md`）：`strings.xml` 与 `AppChangelog.kt` 属 App 内展示，可使用自然表述；**`README.md`、`git commit`、GitHub Release 更新日志及 Telegram 通知须保持中性技术表达**（如「外部封面源」「手动固定封面」），不得出现第三方站点名、原始域名后缀或敏感词。
- 提交信息全部简体中文；建议拆分：
  1. P0 独立提交：`fix(封面): 规范化 123 封面地址并忽略缓存参数`
  2. P1 提交：`feat(封面): 支持固定封面存储与最高优先级`
  3. P2 提交：`feat(详情): 详情页菜单支持浏览器打开与手动替换封面`
  4. （若批准）大文件拆分单独提交（先于 P2 功能提交）：`refactor(详情): 拆分 DetailScreen 纯布局与内容组件`
  5. P3 按实际补充。

---

## 7. 大文件拆分评估（按 AGENTS.md「大文件增量拆分规范」）

> 规范要求：有代码改动需求且涉及 40KB+ 或职责混杂文件时，先评估本次触及区块是否适合顺带拆分；**先说明范围与收益并征得用户确认**；同意后拆分为两笔独立提交（第一笔纯机械拆分，第二笔功能/修复），并同步更新 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md`。

本次会触及的相关文件实测：

| 文件 | 体量 | 是否需改 | 拆分评估 |
| --- | --- | --- | --- |
| `ui/screens/detail/DetailScreen.kt` | 85,870 B / 83.9 KiB / 1714 行 | 是（顶栏分享→三点菜单） | **推荐顺带拆分（P1-2 纯机械）**，收益高、风险低 |
| `ui/screens/detail/DetailViewModel.kt` | 67,315 B / 65.7 KiB / 1463 行 | 是（新增 `toggleManualCover` 接线） | 登记项 P1-1 纯机械拆分仅约 100 行（~5 KiB），收益低；(B) 协调器属状态重构，不宜与功能混做。**建议不强行拆**，手动封面编排放新文件（`ManualCoverRepository` 等），VM 只保留少量委托 |
| `data/repository/DetailRepository.kt` | 69,780 B / 68.1 KiB / 1460 行 | 仅需补 `isManualCover` 字段拷贝（约 1–3 行） | 登记项 P1-4 纯机械拆分仅约 80 行，收益低；**不建议随本功能拆** |
| `ui/screens/detail/DetailComponents.kt` | 85,166 B / 83.2 KiB / 2053 行 | 是（777/811/829 行传 `isManualCover`） | **已修正方案口径**：4.5 采用请求级 `PARAM_IS_MANUAL_COVER` 参数方案，需最小修改 3 处传参。若仅改这 3 行可不强行拆；如希望顺带减负，可先按 P0-2 拆出 `DetailOfflineSheet.kt`（1373–2053 行，约 680 行，独立度高）并独立提交，待用户确认 |
| `CrossSiteCoverResolver.kt` | 29,728 B / 29.0 KiB / 688 行 | 是（接入固定封面） | 低于 40 KiB 阈值，不在拆分清单；新增逻辑放新文件（fetcher/repository），仅必要接入 |
| `CoverCacheManager.kt` | 25,676 B / 25.1 KiB / 497 行 | 是（拦截器手动封面分支） | 低于阈值，不拆 |

### 推荐拆分方案：`DetailScreen.kt`（P1-2，纯机械）

与 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md` P1-2 一致（行号已按当前文件核对）：

1. **新建 `DetailLayoutMath.kt`**（同包 `com.av123.video.ui.screens.detail`）：
   - 搬迁 185–232 行：`PlayerBounds`、`resolvePlayerBounds`、`PIP_WINDOW_MAX_DP`、`isPipSizedWindow`、`resolvePipWindowLayout`；
   - 搬迁 1244–1268 行：`isCodeInfoRowLabel`、`Video.detailCodeFromInfoRows()`、`Video.detailHeaderTitle()`、`Video.detailStandardCodeForCopy()`；
   - 搬迁 1278–1291 行：`DetailPlayClickAction`、`resolveDetailPlayAction`；
   - **保留** 1270–1276 行 `@Composable FullscreenBackFallback` 在 `DetailScreen.kt`。
2. **新建 `DetailContent.kt`**：
   - 搬迁 129 行 `ROTATION_BOUNDS_MS`、132 行 `RotationBoundsSpec`（**保留** 131 行 `ROTATION_FALLBACK_MS` 在原文件）；
   - 搬迁 1294–1714 行：`DetailContent`、`DetailBody`、`DetailCopyTitleDialog`，3 个函数由 `private` 改 `internal`（供 `DetailScreen` 调用；androidTest 零改动）。
3. **收益**：`DetailScreen.kt` 减少约 560–580 行（约 28 KiB），从 83.9 KiB 降至约 55–58 KiB，仍高于 40 KiB 但显著减负，且顶栏菜单修改范围更集中；纯搬运、公开签名不变，回归风险低。
4. **验证**：第一笔拆分提交通过 `:app:testDebugUnitTest`、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug`（重点 `PipWindowLayoutTest`、`RotationBoundsTest`、`DetailPlaybackPolicyTest`、`RotationNoStretchTest`、`StorageCodeFormatTest`）；拆分后再做功能提交。
5. **文档同步**：拆分完成后按规范更新 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md`（把 P1-2 移入「已完成拆分归档」并更新基线体量）。
6. **待确认**：是否同意在实施 P2 前先做这笔 `DetailScreen.kt` 拆分（以及是否同步拆 `DetailComponents.kt` P0-2）？如同意，将严格按“先纯拆分提交、再功能提交”两笔执行；不同意则本次不动对应结构，仅做最小改动。

---

## 8. 实施完成定义（DoD）

- [ ] P0：`CoverUrlPolicy` 对 123 封面 query/fragment 规范化，测试通过。
- [ ] P1：`manual_covers`（DB v15）与 `ManualCoverDao` 落地；`Video.isManualCover`、`coverTier=4`、`mergePreferBetterCover` 保护；`CrossSiteCoverResolver` 优先返回固定封面并在 DB 未命中时复位陈旧 `isManualCover=true`；`SmartCoverInterceptor`/`OfflineCoverFallbackInterceptor` 跳过固定封面（含回退态）的 123 替换与离线兜底；`MediaCache.ensureOfflineCoversCached` 遇到 `isManualCover=true` 直接跳过不误删 Coil；`MediaCacheIndex`/`OfflineDownloadManager`/`DownloadsScreen`/`StorageDetailScreen`/`ZoomableCoverDialog` 等全链路透传 `isManualCover`。
- [ ] P2：`HornyjavCoverFetcher`（先 `-rm` 后 base）、`ManualCoverRepository`（成功固定 / LTX 失败回退 / 恢复默认）、`DetailViewModel.toggleManualCover` 落地；详情页分享图标替换为三点菜单（`AppDropdownMenu`），含「浏览器打开」「替换封面/恢复默认封面」，无分享。
- [ ] 固定封面在所有页面/加载路径优先级最高且持久化；未触发菜单时零额外请求。
- [ ] P3：测试、编译/lint、冒烟通过；Changelog/README 按规范更新。
- [ ] （若批准）`DetailScreen.kt` 纯机械拆分独立提交并更新拆分方案文档；未批准则未改动无关结构。

---

## 9. 附：关键文件索引

| 文件 | 作用 |
| --- | --- |
| `app/src/main/java/com/av123/video/data/playback/CoverUrlPolicy.kt` | 123 URL 规范化、tier/合并（新增 manual=4） |
| `app/src/main/java/com/av123/video/data/crosssite/CrossSiteCoverResolver.kt` | 固定封面优先返回、`applyManualCover`、`notifyManualCoverChanged` |
| `app/src/main/java/com/av123/video/data/crosssite/HornyjavCoverFetcher.kt`（新） | hornyjav `-rm` → base 抓取与图片校验 |
| `app/src/main/java/com/av123/video/data/repository/ManualCoverRepository.kt`（新） | 固定封面写入/恢复、删除 mapping、LTX 回退 |
| `app/src/main/java/com/av123/video/data/db/Entities.kt` / `Daos.kt` / `VideoHubDatabase.kt` | DB v15 `manual_covers`、`ManualCoverDao`、`MIGRATION_14_15` |
| `app/src/main/java/com/av123/video/data/model/Models.kt` | `Video.isManualCover` |
| `app/src/main/java/com/av123/video/data/playback/CoverCacheManager.kt` | `isStandard123Cover`、`SmartCoverInterceptor`/`OfflineCoverFallbackInterceptor` 固定封面保护 |
| `app/src/main/java/com/av123/video/VideoHubApp.kt` | 注入 `ManualCoverRepository`（`AppContainer`），无需给拦截器注入 DAO |
| `app/src/main/java/com/av123/video/data/repository/DetailRepository.kt` | `mergeVideo` 保留 `isManualCover` |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt` | 顶栏三点菜单、浏览器打开、替换/恢复入口（可选 P1-2 拆分） |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt` | `toggleManualCover`、只更新封面字段不重置播放 |
| `app/src/main/res/values/strings.xml` | 菜单与提示文案 |
