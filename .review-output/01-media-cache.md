# 模块 01：媒体缓存与存储审查报告

## 统计
- P0：0
- P1：1
- P2：1

## 已核实防护点（不报缺陷）

- `MediaCacheIndexStore`：索引落盘采用 `.tmp` + `renameTo`，写盘失败保留 `dirty = !written` 以便下次重试；`reconcileOrphanKeys` 在 `videos.isEmpty() || indexLoadFailed` 时直接返回空结果，明确防止索引损坏时误删手动下载/离线池分片（`MediaCacheIndex.kt`）。
- `MemoryMediaStagingCache`：有动态堆上限钳制（48MB 上限 / 最低 8MB）、单条 24MB 上限、清单数上限与 `@Synchronized` 保护，读写及 `drainVideo` 均同步更新 `usedBytes`（`MediaMemoryStaging.kt:12-24, 68-112, 157-180`）。

## P0（崩溃 / 数据损坏 / 安全绕过）

无。

## P1（功能缺陷 / 泄漏 / 严重卡顿）

### [M01-01] MP4 Range 索引损坏或缺失时，启动对账将误删全部已缓存分片目录

- 级别：P1（缓存数据批量丢失 / 大面积重新下载流量浪费）
- 文件路径：`app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheStore.kt:61`、`Mp4RangeCacheStore.kt:73`、`Mp4RangeCacheStore.kt:92-93`
- 触发时序：
  1. `persistIndexLocked()` 落盘时走 `indexFile.delete()` 后 rename 失败，或进程在删索引/覆写索引中途被杀，或磁盘写满导致 `mp4-range-cache-index.json` 截断为空/半截 JSON。
  2. 下次启动 `loadAndReconcile()` 读取到空白或解析异常，`getOrDefault(Mp4RangeCacheIndexSnapshot())` 得到空 `entries`，`reconciled` 为空列表。
  3. 第 73 行把 `reconciled.map { it.entryId }.toSet()`（非 null 的 `emptySet()`）传给 `cleanupTempFilesAndOrphansLocked`；第 92 行 `keepEntryIds != null && child.name !in keepEntryIds` 对所有条目目录成立，执行 `child.deleteRecursively()` 清空全部 `.blk` 缓存文件，随后空索引落盘。
- 证据代码（≤8行）：
  ```kotlin
  // :61  解析失败静默降级为空快照
  }.getOrDefault(Mp4RangeCacheIndexSnapshot())
  // :73  传入非 null 的空集合
  cleanupTempFilesAndOrphansLocked(keepEntryIds = reconciled.map { it.entryId }.toSet())
  // :92-93  空集合非 null，所有缓存目录均被判为孤儿物理删除
  if (keepEntryIds != null && child.name !in keepEntryIds) {
      runCatching { child.deleteRecursively() }
  ```
- 最小侵入式修复建议：区分“索引确实为空/不存在”与“索引存在但读取/解析失败”。解析失败或 `indexFile.isFile` 但 `raw.isBlank()` 时，调用 `cleanupTempFilesAndOrphansLocked(keepEntryIds = null)`（只清理 `.tmp`、绝不删目录），或像 `MediaCacheIndexStore` 一样置 `indexLoadFailed = true` 跳过本轮孤儿目录清理；仅当索引成功解析（含合法空 `entries`）时才传入 `entryId` 集合清理孤儿目录。
- 是否已有现有测试覆盖：`app/src/test/java/com/av123/video/data/playback/Mp4RangeCacheTest.kt` 存在，但现有证据未确认包含“索引 JSON 损坏/缺失时保留磁盘已有 `.blk` 分片目录”的回归用例。

## P2（边界隐患）

### [M01-02] MP4 Range 索引持久化先删目标再重命名、失败时原地覆写，非原子替换

- 级别：P2（边界隐患，直接诱发 M01-01 的索引丢失/半写损坏）
- 文件路径：`app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheStore.kt:129-137`
- 触发时序：
  1. 播放 MP4 过程中节流触发 `persistIndexLocked()`，在 Windows/部分文件系统上 `tmpFile.renameTo(indexFile)` 因目标已存在而失败。
  2. 代码先 `indexFile.delete()` 再 `renameTo`；若两次 rename 之间进程被杀/断电，磁盘上索引文件直接消失（虽 tmp 已 fsync，但启动时第 88 行还会把 `.tmp` 当残留清掉）。
  3. 若第二次 `renameTo` 仍失败，退化为 `indexFile.writeText(encoded)` 原地截断写入（未 fsync），写入中途异常/断电留下半截 JSON，下次启动直接触发 M01-01 清空全部缓存目录。
- 证据代码（≤8行）：
  ```kotlin
  if (indexFile.exists() && !tmpFile.renameTo(indexFile)) {
      indexFile.delete()
      if (!tmpFile.renameTo(indexFile)) {
          indexFile.writeText(encoded, Charsets.UTF_8)
          tmpFile.delete()
      }
  } else if (!indexFile.exists() && !tmpFile.renameTo(indexFile)) {
      indexFile.writeText(encoded, Charsets.UTF_8)
  ```
- 最小侵入式修复建议：移除 `indexFile.delete()` 与 `indexFile.writeText(...)` 原地覆写降级；改用 `android.util.AtomicFile(indexFile).startWrite()`/`finishWrite()`（自带备份回滚）或 `java.nio.file.Files.move(tmpFile.toPath(), indexFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)`，重命名失败时保留旧索引不破坏，等待下次重试。
- 是否已有现有测试覆盖：`Mp4RangeCacheTest.kt` 覆盖常规读写与淘汰路径，未确认覆盖 rename 失败降级/断电半写场景（纯 JVM 单测亦难模拟原子文件系统语义）。
