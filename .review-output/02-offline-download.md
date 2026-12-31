# 模块 02：离线下载与封面审查报告

统计：P0 = 0，P1 = 1，P2 = 2

### [M02-01] 索引“先删后改名/非原子回退写”且丢弃 `.tmp`，崩溃窗口后重启丢全部离线记录
- **级别**：P1（数据损坏/离线任务记录永久丢失）
- **位置**：
  - `app/src/main/java/com/av123/video/data/playback/Mp4DownloadStore.kt:90-96`
  - `app/src/main/java/com/av123/video/data/playback/Mp4DownloadStore.kt:51-56`
- **触发时序**：
  1. 任意下载进度/删除/完成触发 `saveAllLocked`：先 `tmp.writeText` 成功，随后第 92 行 `indexFile.delete()` 删除旧索引；若进程在此刻被杀、或 `tmp.renameTo(indexFile)` 失败进入第 94 行 `indexFile.writeText` 直接覆盖写入时被杀/磁盘写满，正式索引缺失或只写了一半 JSON，而完整数据仍留在 `.tmp`。
  2. 下次启动 `loadReconciled()` 只读 `indexFile`，第 51/53/56 行遇文件不存在、空串或 JSON 解析失败一律返回 `emptyList()`，不回退读取 `.tmp`。
  3. `Mp4DownloadManager.init` 以 `emptyList()` 初始化 `entriesMap`；随后任意一次下载进度落盘 `saveAll` 用新内存列表覆盖索引。已下载完成的 `.mp4` 虽仍在磁盘，却从离线下载列表永久消失（孤儿文件，且 reconcile 只在有 entry 时运行，无法找回）。
- **证据代码**：
  ```kotlin
  // Mp4DownloadStore.kt:90-96
  val tmp = File(baseDir, "$MP4_DOWNLOAD_INDEX_FILE_NAME.tmp")
  tmp.writeText(encoded, Charsets.UTF_8)
  if (indexFile.exists()) indexFile.delete()
  if (!tmp.renameTo(indexFile)) {
      indexFile.writeText(encoded, Charsets.UTF_8)
      tmp.delete()
  }
  // Mp4DownloadStore.kt:51-56
  if (!indexFile.isFile) return emptyList()
  val raw = runCatching { indexFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
  if (raw.isBlank()) return emptyList()
  val snapshot = runCatching { json.decodeFromString(Mp4DownloadIndexSnapshot.serializer(), raw) }
      .getOrNull() ?: return emptyList()
  ```
- **最小修复建议**：去掉预先 `indexFile.delete()`（Android/Linux 同分区 `renameTo` 可覆盖目标；删除反而制造空窗）。回退分支改为写第二个临时文件后 `renameTo`（或 `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`）。`loadReconciled()` 在主索引缺失/解析失败时尝试读取并校验 `.tmp`，成功则恢复并 `renameTo` 主索引；解析失败不要立即用空列表触发后续覆盖。
- **现有测试覆盖**：未覆盖。`Mp4DownloadTest.kt` 检索 `saveAll|indexFile|loadReconciled` 无匹配，现有测试只覆盖纯函数 reconcile 与正常下载/暂停续传，未模拟删除后崩溃、rename 失败回退中断或 `.tmp` 恢复。

### [M02-02] `persistEntries` 锁内快照、锁外写盘，并发快照乱序覆盖导致索引回退/已删任务复活
- **级别**：P2（并发竞态导致状态回退）
- **位置**：
  - `app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt:1524-1527`
  - `app/src/main/java/com/av123/video/data/playback/Mp4DownloadStore.kt:79-81`（`synchronized` 只包住单次 `saveAll`，不保证快照生成与写盘的顺序）
- **触发时序**：
  1. 协程 A（下载完成回调）在 `synchronized(lock)` 取出含 `Completed` 的快照 S1 后释放 `lock`。
  2. 协程 B（删除任务或暂停回调）随后取出更新的快照 S2 并先进入 `store.saveAll(S2)` 写完索引。
  3. 协程 A 恢复执行，晚一步进入 `store.saveAll(S1)`，用旧快照覆盖新索引；下次冷启动从磁盘加载回退状态（如已完成回退为 paused/downloading，或被删任务重新出现）。
- **证据代码**：
  ```kotlin
  private fun persistEntries() {
      val snapshot = synchronized(lock) { entriesMap.values.toList() }
      store.saveAll(snapshot) // 无单调版本校验，旧快照可后于新快照写入
  }
  ```
- **最小修复建议**：为快照分配单调递增 `persistSeq`（与 `snapshot` 在同一把 `lock` 内生成），在 store 侧或 manager 侧仅当 `seq > lastPersistedSeq` 时才执行 `saveAll`；或把快照获取与 `store.saveAll` 放进同一个串行锁/单线程 dispatcher 中。
- **现有测试覆盖**：部分相关但不覆盖此点。已有 `OfflineDownloadReplacementRaceTest.kt` 针对替换竞态，未检索到针对 `persistEntries` 乱序落盘的测试。

### [M02-03] 服务端未给有效总长度（`knownTotalBytes<=0`，如 chunked 提前断流）时直接判 Completed
- **级别**：P2（边界数据不完整被标记为已完成）
- **位置**：`app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt:1332-1344`
- **触发时序**：
  1. 下载 MP4 时服务端使用 chunked 传输或响应头缺失/非法 `Content-Length`，使 `knownTotalBytes <= 0`。
  2. 传输中途网络抖动导致连接流被正常 EOF 结束（OkHttp 流读取未抛异常，或代理返回了不完整 chunked 但未报错）。
  3. 第 1332 行完整性检查仅在 `knownTotalBytes > 0L` 时生效，直接跳过；第 1344 行返回 `AttemptResult.Completed`，随后 `commitPartFile` 仅校验文件长度 `> 0` 即转正，离线列表显示已完成，但播放时尾部缺失或 moov 不完整导致无法播放/播放截断。
- **证据代码**：
  ```kotlin
  if (knownTotalBytes > 0L && writtenBytes < knownTotalBytes) {
      return@use AttemptResult.Failed(
          message = "下载中断，文件未完整（${writtenBytes}/${knownTotalBytes} B）",
          url = finalUrl
      )
  }
  updateEntry(handle) { cur ->
      cur.copy(
          downloadedBytes = writtenBytes,
          totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else writtenBytes
      )
  }
  AttemptResult.Completed
  ```
- **最小修复建议**：`knownTotalBytes <= 0L` 时不要仅凭流结束就信任完成：至少要求 HTTP 响应本身确认 body 完整消费（如非 chunked 或已收到终止 chunk），或在无法确认长度时对产物做 MP4 box/moov 尾部完整性探测，不通过则按 `Failed`（可重试）处理。
- **现有测试覆盖**：未覆盖。`Mp4DownloadTest.kt` 现有用例覆盖正常完整下载、Range 206 续传与头部解析纯函数，未见 chunked/未知长度提前 EOF 场景测试。
