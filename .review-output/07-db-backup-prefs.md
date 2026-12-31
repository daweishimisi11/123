# 模块 07 审查报告：Room DB / 迁移 / 备份恢复 / Prefs / Workspace

统计：P0 = 0，P1 = 2，P2 = 0

## P0（崩溃 / 数据损坏 / 安全绕过）

无。

## P1（功能缺陷 / 泄漏 / 严重卡顿）

### [M07-01] 备份导入在 20MB 大小校验之前无上限 `readText()`，选中超大文件直接撑爆内存（OOM）
- **级别**：P1（特定输入触发 OOM 崩溃/进程被杀）
- **位置**：`app/src/main/java/com/av123/video/ui/screens/settings/SettingsCategoryScreen.kt:167-171`；校验位置 `app/src/main/java/com/av123/video/data/repository/BackupBundle.kt:189`
- **触发时序**：
  1. 用户在「设置 → 备份恢复 → 导入」通过 SAF `OpenDocument` 选择一个体积数百 MB～GB 的文本/日志文件（或修改后缀的超大 JSON）。
  2. `bufferedReader().readText()` 在 IO 线程将文件完整读入单个 `String`（UTF-16 堆占用约为字节数 2 倍），此时还未进入 `decodeBackupEnvelope` 的 20MB 上限判断。
  3. 堆内存耗尽抛出 `OutOfMemoryError`；即便外层 `runCatching` 捕获 `Throwable`，进程已处于高内存压力/频繁 Full GC 状态，极易被系统 LMK 杀死或后续操作崩溃。
- **证据代码**（≤8 行）：
  ```kotlin
  val text = withContext(Dispatchers.IO) {
      context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
          it.readText() // 无任何字节/字符上限，先全量入内存
      } ?: error("无法读取文件")
  }
  text to container.backupBundleRepository.previewBackupJson(text) // 20MB 校验在这里面才执行
  // BackupBundle.kt:189
  if (raw.length > MAX_BACKUP_CHARS) { return DecodedBackupEnvelope.Failure("备份文件过大（上限 20 MB）") }
  ```
- **最小侵入式修复建议**：在读取流阶段限长截断——用 `InputStream` 包装计数或 `reader.read(charArray)` 循环读取，累计字符数超过 `MAX_BACKUP_CHARS + 1`（或按字节超过 60MB）立即停止并返回“文件过大”，禁止先 `readText()` 再校验。
- **现有测试覆盖**：无（现有单测只直接调用 `decodeBackupEnvelope`/`parseAndValidateBackup` 传入内存字符串，未覆盖 SAF 流读取阶段的超限文件）。

### [M07-02] 备份预览在主线程解析最高 20MB JSON 双重树并额外分配 20–60MB 字节数组
- **级别**：P1（主线程严重卡顿/ANR 与内存峰值飙升）
- **位置**：`app/src/main/java/com/av123/video/ui/screens/settings/SettingsCategoryScreen.kt:165,172`；`app/src/main/java/com/av123/video/data/repository/BackupBundleRepository.kt:55-56`；`app/src/main/java/com/av123/video/data/repository/BackupBundle.kt:192-196`；同构旧版 `BackupRepository.kt:370-371,502`
- **触发时序**：
  1. 用户导入一个接近 20MB 上限、包含数万条记录/头像 Base64 的合法备份 JSON。
  2. `scope.launch` 默认运行在 `Dispatchers.Main`；`withContext(Dispatchers.IO)` 只包住了文件读取，随后的 `previewBackupJson(text)` 回到主线程同步执行。
  3. `decodeBackupEnvelope` 先 `raw.toByteArray(Charsets.UTF_8)` 仅为算字节数就复制出一份 20～60MB 的 `byte[]`，再 `parseToJsonElement` 构建整棵 `JsonElement` 对象树，随后再次解码为实体列表；预览一次全量解析，确认导入 `importJson` 又重复解析一次。主线程被长时间阻塞并伴随大对象 GC 抖动。
- **证据代码**（≤8 行）：
  ```kotlin
  scope.launch { // Main
      val text = withContext(Dispatchers.IO) { /* readText() */ }
      text to container.backupBundleRepository.previewBackupJson(text) // 非 suspend，主线程执行
  }
  // BackupBundle.kt:192-194
  val rawSizeBytes = raw.toByteArray(Charsets.UTF_8).size.toLong()
  val root = runCatching { BackupJson.parseToJsonElement(raw).jsonObject }.getOrElse { ... }
  ```
- **最小侵入式修复建议**：
  1. 将 `previewBackupJson` 改为 `suspend` 并内部 `withContext(Dispatchers.Default)`（或调用处把 `previewBackupJson(text)` 放进 `withContext(Dispatchers.Default)`）。
  2. `rawSizeBytes` 去掉仅为取字节数而做的 `toByteArray` 全量拷贝（如用 `raw.length` 上限估算或读取流时记录字节数）；导出侧 `sizeBytes` 同理避免无谓大数组分配。
- **现有测试覆盖**：无（无针对预览线程模型或大文件解析耗时的测试）。

## P2（边界隐患）

无。

## 已核实防护点（确认无硬伤，不报缺陷）

- **非 ZIP 备份，无 Zip Slip 攻击面**：备份格式为纯 JSON（单库 `BackupData` 或多空间 `BackupBundle` 信封），不使用 `ZipInputStream`/`ZipEntry` 解压落盘，不存在 `../` 路径穿越解压风险。
- **导入事务与头像原子性完备**：`BackupRepository.kt` 导入在 `database.withTransaction` 内提交，并用 `Dispatchers.IO + NonCancellable` 保护“落盘头像 + 事务提交”边界；`cleanupUncommittedDecodedAvatars(roomCommitted, ...)` 保证已提交后绝不回删数据库正在引用的新头像文件，事务回滚时清理孤儿头像，无半截数据清库问题。
- **导入条目与字段消毒**：`MAX_BACKUP_CHARS = 20MB`、`MAX_BACKUP_ITEMS = 50_000` 双重上限；导入的 `customAvatarUrl`/`tpdbAvatarUrl` 均经 `sanitizeImportedHttpAvatarUrl`（`isValidCustomAvatarUrl`）过滤，拒绝危险 scheme/本地路径引用。
- **Room 迁移链完整且拒绝静默毁库**：`VideoHubDatabase.kt` 注册 `version = 18`，`create()` 显式 `.addMigrations(MIGRATION_1_2 ... MIGRATION_17_18)` 全链注册，未开启 `fallbackToDestructiveMigration` 或 `allowMainThreadQueries`；新增列均带 `NOT NULL DEFAULT` 默认值或重建表迁移。
- **迁移测试覆盖**：`app/src/androidTest/.../VideoHubDatabaseMigrationTest.kt` 覆盖 V1、V3～V17 升级到最新版的数据保留与结构校验（仅缺 V2→最新单点用例，链路 V1/V3 已覆盖相邻路径，不构成硬伤）。
- **偏好存储合理**：`SettingsStore.kt` 主存储使用 DataStore，仅用一个极小的 `SharedPreferences`（`STARTUP_PREFS`）镜像首帧启动设置供 `attachBaseContext` 同步读取，属注释明示的刻意设计，无双写一致性硬伤。
