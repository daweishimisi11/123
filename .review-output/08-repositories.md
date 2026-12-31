# 模块 08：仓库层与模型审查报告

- **统计**：P0 = 0，P1 = 0，P2 = 0
- **审查范围**：`PageCacheStore.kt`、`CategoryRepository.kt`、`DetailRepository.kt`、`FollowedActressMergeService.kt`（及其在 `VideoHubApp.kt` 中的装配与调用点），对照 `.review-output/00-project-rules.md` 既有约束基线。
- **结论**：本轮在严格控制读取范围的前提下，未发现具备确凿源码证据链的 P0/P1/P2 硬伤。以下为已核实的防护点，避免后续重复误报。

## 已核实防护点（非缺陷，禁止误报）

1. **页面缓存写入失败与取消传播**
   - 位置：`app/src/main/java/com/av123/video/data/repository/PageCacheStore.kt:97-110, 152-155, 168-185, 203-235, 274-305`
   - 证据：所有数据库读写均包裹 `runCatchingCancellable`，失败仅通过 `logWriteFailure` 记录日志而不抛出，磁盘满/SQLite 异常不会导致崩溃；取消异常 `CancellationException` 正常向上传播（已有 `PageCacheStoreWriteFailureTest.kt` 覆盖 `assertThrows(CancellationException)`）。
   - 反序列化防护：`decodeFeed`（:161-166）与 `decodeList`（:193-201）以及 `getDetail`（:247-250）均使用 `runCatching` 并校验 `parserVersion == CURRENT_PAGE_CACHE_PARSER_VERSION`，损坏 JSON 或旧解析版本返回 `null` 走网络，不会崩溃或脏读。
   - 空页保护：`putList`（:207-217）对无分页、无筛选、无资料的空 `CategoryPage` 执行 `dao.delete(cacheKey)` 而非覆盖写入，避免冷启动水合恢复出假空栏目。

2. **缓存 Key 的 siteId 隔离**
   - 位置：`PageCacheStore.kt:157-172`（`feedKey(feed.siteId)`）、`:243-245`（`detailKey(videoId, siteId)`）、`:282-292`（`putDetail` 默认 `siteId = video.siteId`）、`:325-326`（`normalizeSite` 空值回落 `DEFAULT_SITE_ID`）。
   - `DetailRepository.kt` 全部 5 处 `pageCacheStore.putDetail(...)` 调用均显式传入正确的 `siteId`（`targetSite` / `toPersist.siteId` / `video.siteId` / `coverUpgraded.siteId` / `updated.siteId.ifBlank { targetSite }`），不存在跨站覆盖详情缓存。
   - `DetailRepository.kt` 中 `channelKey(chip.path, DEFAULT_SITE_ID)` 与 `channelKey(cached123Path, DEFAULT_SITE_ID)` 位于 123av 头像补全/索引匹配逻辑中（并显式另查 `channelKey(chip.path, LTXJAV_SITE_ID)` 获取 LTX 头像），属刻意的指定站点头像增强查询，非站点串数据缺陷；跨站演员页加载由 `ActressPageLoader.kt` 使用 `channelKey(cleanPath, cleanSiteId)` 隔离。

3. **关注创作者合并事务性与主键安全**
   - 位置：`app/src/main/java/com/av123/video/data/repository/FollowedActressMergeService.kt:49-180`；装配点 `app/src/main/java/com/av123/video/VideoHubApp.kt`（`followedActressMergeService` 构造处显式传入 `transactionRunner = dbTransactionRunner`，生产环境非默认 `DbTransactionRunner.Direct`）。
   - 合并顺序：先 `followedDao.upsert(candidate)` 写回主条目（保留 `primaryEntity.path` 主键，不删主插新），再迁移分组 `migrateGroups`、作品流 `migrateFeeds`、封面 override `overrideRepository?.mergeOverridesForPaths`、映射 `migrateMappingsForMerge`，最后才 `followedDao.delete(duplicateEntity.path)`（:179）与清理分组残留（:180），整体位于 `transactionRunner.run { ... }` 事务内（且有 `RepositoryTransactionRollbackTest.kt`、`FollowedActressMergeServiceTest.kt` 覆盖）。
   - 别名与墓碑处理（:102-129）：合并双方 `retiredPaths` 后执行 `retired.removeAll(activePaths)`，手动合并的 duplicate 路径强制重新激活，避免合并后路径仍处于墓碑态导致关注丢失；同名路径与空路径均有 `isBlank()` / `normalizeActressSitePath` 去重保护，无别名环死循环。

4. **取消异常与稳定模型约束**
   - `CategoryRepository`（约 :610）与 `DetailRepository`（约 :151）捕获 `CancellationException` 后 rethrow，取消失效不误报。
   - `CategoryRepository`、`DetailRepository` 相关状态类及 `com.av123.video.data.model.*` 已在 `compose_compiler_config.conf` 标记稳定，不报 List/Map 稳定性或“文件过长建议拆分”。
