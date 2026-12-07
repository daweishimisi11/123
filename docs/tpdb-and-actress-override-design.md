# 创作者资料增强（TPDB / 自定义头像 / 手动跨站绑定）设计方案

本文档用于沉淀已对齐的需求边界、数据模型、UI 交互与分步实施方案，供后续直接开发与验证使用。

---

## 一、背景与需求边界（已确认结论）

1. **不做 Stash / JAVStash 对接**：仅保留用户自备的 **ThePornDB (TPDB)** 作为可选高级资料补全源（主要解决已隐退或源站资料被删除的创作者缺失头像、日文名、三围、出道年份等问题）。
2. **所有字段严格遵循「有非空内容才添加，空值不占位」**：无论是头像、日文名、三围/身高/年龄、出道年，还是曾用名列表（`aliases`）与简介（`bio`），为空时不渲染任何占位 UI。
3. **新增单独的「自定义头像链接」替换功能**：无需开启 TPDB 开关也可随时在创作者主页粘贴外部图片 URL 替换头像，并支持一键恢复原头像。
4. **新增「手动跨站绑定对方站点主页」+ 音译词折叠增强**：
   - 解决 `123` 与 `LTX` 名称拼写体系不同（如 `arisu miyuki` vs `miyuki alice`）或艺名完全不同导致的自动匹配失败；
   - 手动绑定永久优先于自动探测（不被过期策略或自动负缓存覆盖），且绑定后双方自动共用本地补全资料、自定义头像与关注同步。
5. **本地持久化、跨站共用与数据备份**：
   - 手动拉取的 TPDB 资料、自定义头像链接、手动跨站绑定均写入 Room 永久保存，重进页面零请求直接生效；
   - 同一创作者在 `123` 与 `LTX` 之间自动共用同一份补全与头像覆盖记录；
   - 若已关注该创作者，同步更新本地关注表中的头像、日文名与属性摘要；
   - 纳入设置页的 JSON 导入/导出备份（**个人 TPDB API Token 仅保留在本地 DataStore，绝不随备份文件导出**）。

---

## 二、设置与鉴权（「我的」页面）

### 1. Preferences（`SettingsStore.kt`）
在 `AppSettings`（`c:\code\123_android\app\src\main\java\com\av123\video\data\prefs\SettingsStore.kt`）新增两个配置项及对应的 DataStore Key / Setter：
- `tpdbEnrichmentEnabled: Boolean = false`（高级功能开关，默认关闭）
- `tpdbApiToken: String = ""`（用户个人的 TPDB Bearer API Token，trim 后存储）

### 2. 设置页 UI（`ProfileScreen.kt`）
在 `c:\code\123_android\app\src\main\java\com\av123\video\ui\screens\profile\ProfileScreen.kt` 新增（或放入「网络与高级」分组）：
- **TPDB 资料补全（开关）**：开启后在创作者主页菜单显示手动拉取入口；若当前 `tpdbApiToken` 为空，开启时给出温和提示可顺手填写 Token。
- **TPDB API Token（弹窗输入项）**：
  - 副标题脱敏展示（如仅显示首尾各 4 位 `abcd••••wxyz`，未配置时显示「未填写（免费注册 TPDB 账号获取）」）；
  - 点击弹出输入对话框，支持粘贴、明文切换查看、清空保存；
  - 备份隔离：`BackupRepository` 导出时**不读取也不导出 `SettingsStore` 中的 Token**。

---

## 三、创作者主页 UI 布局与交互（`ChannelVideoComponents.kt` / `ChannelScreen.kt`）

### 1. 卡片整体结构（`ActressHeroCard`）
- **底部主按钮区保持整洁**：仅保留现有的全宽「关注 / 已关注」按钮与条件显示的「在 123 / LTX 查看」按钮。
- **卡片右上角新增「`···`」编辑菜单**（`IconButton` + `DropdownMenu`）：
  - **常驻菜单项**：
    1. **替换头像链接**（若当前已设自定义头像，额外展示**恢复默认头像**）
    2. **关联 LTX / 123 主页**（若已有对应站点映射且为手动绑定，展示为**更改跨站关联**与**解除跨站关联**；若为自动匹配也允许**手动改绑其他主页**）
  - **仅 `settings.tpdbEnrichmentEnabled == true` 时显示**：
    3. **从 TPDB 拉取资料**（若当前已绑定过 TPDB 缓存，展示为**重新匹配 TPDB**与**清除 TPDB 资料**）
- **扩展展示区块（非空才渲染）**：
  - 曾用名/别名标签（`aliases`）：在属性标签 `FlowRow` 下方或合并以紧凑浅色小标签展示（仅保留与当前展示名不重复的非空别名，如日文旧艺名/英文别名）；
  - 简介（`bio`）：在属性/统计区下方提供 2 行截断 +「展开 / 收起」的可折叠文本块，**`bio` 为空时完全不占用任何高度与间距**。

### 2. 三个交互弹窗 / 底部面板
1. **自定义头像链接弹窗（Dialog）**：
   - 单行 URL 输入框 + 实时 `ActressAvatar` 预览；
   - 校验 `http://` 或 `https://` 合法性；
   - 确认后写入 `actress_overrides.customAvatarUrl` 并同步关注记录。
2. **TPDB 检索与确认 Sheet（ModalBottomSheet）**：
   - 若点击时 `tpdbApiToken` 为空，弹窗引导前往「我的」填写或直接在当前弹框快速填入 Token 后重试；
   - 自动以当前创作者英文名、常见拼写变体（倒序 / 罗马音折叠）及日文名调用 TPDB API 拉取候选；
   - Sheet 顶部提供：
     - **可编辑关键词搜索栏 + 搜索按钮**（方便别名/旧名改词重搜）；
     - **「按当前页编号反查」快捷芯片/折叠区**：列出当前页前 3~5 个作品编号（如 `SSIS-001`），点击直接按编号查 TPDB 作品接口提取参演创作者列表，作为改名兜底；
   - 候选列表每行展示：头像（`face` → `thumbnail` → `image`）、主名、别名预览、出生年份/国家/单位换算后的属性摘要；
   - 底部选项：**勾选「强制使用此 TPDB 头像」**（默认：仅原站无可用头像或为 LTX 站内头像时使用；勾选后强行覆盖原站非空头像）+ 「确认应用」。
3. **手动跨站绑定 Sheet（ModalBottomSheet）**：
   - 目标明确为当前对端站点（当前在 `123` 则搜 `LTX`，当前在 `LTX` 则搜 `123`）；
   - **默认检索**：自动用当前名字及其拆分词 / 音译等价词发起对方站点创作者搜索；
   - **顶部能力**：
     - 可编辑搜索输入框（如输入 `miyuki` 或 `alice`）；
     - 「用当前页编号反查」快捷入口：选一个当前页常规单体作品编号，直接调对方站点详情解析该片的创作者主页链接作为高置信候选；
   - 候选卡片展示对方站点头像、名称、日文别名与路径，点选即绑定并保存 `isManualBinding = true`。

---

## 四、自动名称归一增强与手动跨站绑定机制

### 1. 自动层增强（`ActressNameNormalizer.kt`）
针对 `arisu miyuki` vs `miyuki alice` 这类「日语罗马音 vs 英语外来语拼写」错位：
- 在 `c:\code\123_android\app\src\main\java\com\av123\video\data\source\ActressNameNormalizer.kt` 的 `normalizeEnglishRomajiToken(token: String)` 末尾增加**整词级别的常见外来语/惯用音译等价映射表**（仅精确匹配独立词元 `when (folded)`，避免局部子串替换误伤）：
  - `arisu` -> `alice`
  - `erika` / `erica` -> `erika`
  - `maria` / `mariya` -> `maria`
  - `marina` / `mariana`（按实际高置信词对谨慎维护，推荐仅放确定等价的常见名：`arisu->alice`, `erica->erika`, `mariya->maria`, `kurea->crea`, `rei->ray` 是否加需谨慎，`yuri` 不要随意等价 `julie` 以免误合并）。
  - 经词元排序归一化后：`"arisu miyuki"` 与 `"miyuki alice"` 都会收敛为 `"alice miyuki"`，双词全名可直接自动命中。
- 若遇到完全不共享词汇的别名（如彻底改名、生僻片假名异写），交给右上角「**手动跨站绑定**」兜底。

### 2. 手动跨站绑定与映射保护（`CrossSiteActressResolver.kt` & `Entities.kt`）
- `ActressMappingEntity` 新增字段：
  - `val isManualBinding: Boolean = false`
- 查询与写入保护逻辑：
  - `CrossSiteActressResolver.findCachedMapping(...)` 本身**最先按 `sitePath` 精确查 `actressMappingDao.findBySitePath(cleanPath)`**，因此只要手动写入了 `site123avPath` 与 `siteLtxPath`，双站主页互查与切站按钮可直接命中，不依赖两边名字是否相同；
  - `matchKey` 生成规则：有公共日文键用 `ja:<key>`，有公共英文键用 `en:<key>`；若两边完全不同（手动绑定），使用 `manual:<slug123>|<slugLtx>`（或复用现有条目合并清理旧冲突路径记录，防止旧的负缓存记录阻断）；
  - 手动绑定设置 `isManualBinding = true` 与 `expiresAt = Long.MAX_VALUE`：
    - `CrossSiteActressResolver` 的负缓存与定期重探查遇到 `isManualBinding == true` 时**绝不清除或覆盖该绑定**；
    - 解绑操作显式清除 `actress_mappings` 中对应的手动绑定行，并允许后续按默认策略重新探测。

---

## 五、TPDB API 对接与单位换算规范

### 1. 接口调用（新建 `data/tpdb/TpdbClient.kt`）
复用 `c:\code\123_android\app\src\main\java\com\av123\video\data\net\HttpClient.kt` 的 `HttpClient.client` 与 `AppJson`（不新建独立 OkHttpClient）：
- **请求头**：
  - `Authorization: Bearer <tpdbApiToken>`
  - `Accept: application/json`
- **常用端点**：
  1. 创作者搜索：`GET https://api.theporndb.net/performers?q={encodedQuery}`
  2. 创作者详情（如搜索列表字段精简时按 `id`/`slug` 补拉）：`GET https://api.theporndb.net/performers/{id}`
  3. 编号反查兜底：`GET https://api.theporndb.net/jav?q={code}`（或 `/scenes?parse={code}`，提取返回结果中关联的 `performers` 列表）
- **错误处理**：
  - `401 / 403`：提示 Token 无效或过期，引导核对设置页 Token；
  - `429 / 503`：提示 TPDB 请求过于频繁，请稍后再试；
  - 短时间对同一关键词在界面内做简单内存节流/去重，避免连点。

### 2. TPDB 响应解析与数据清洗（`TpdbModels.kt` / `TpdbMapper.kt`）
注意兼容性：TPDB REST 返回可能将核心字段放在根对象、`data` 对象，或 JSON:API 风格的 `attributes` 节点中，解析时使用 `JsonObject` / `@Serializable` 做宽松兼容提取：
- **头像候选优先级**：`face` → `thumbnail` → `image`（仅保留 `isUsableAvatarUrl(...)` 校验通过的 HTTP/HTTPS 图片链接，TPDB 的 `face` 多为 1:1 居中人脸特写，直接适配 `ActressAvatar` 圆形裁剪）。
- **日文名提取**：从 `aliases`（及 `extras` 可能字段）筛选首个包含日文字符（`hasJapaneseScript`）的条目作为 `tpdbJapaneseName`；其余整理为去重后的别名列表。
- **身高清洗**：若为数字如 `165` 或 `165cm` → `165cm`；若为英尺英寸如 `5'5"` / `5 ft 5 in` → 换算为厘米 `Math.round((ft * 12 + inch) * 2.54)` + `cm`。
- **三围英制→公制换算与罩杯提取**（核心清洗逻辑）：
  - 解析 `measurements`（支持 `34C-24-34`、`34C/24/34`、`88-59-85`、`88E - 59 - 85` 等）：
    1. 提取罩杯字母（通常紧跟胸围数字，如 `34C` 中的 `C`，或从 `cup_size` / `extras` 读取）→ 格式化为 `C罩杯`；
    2. 抽出胸围 `b`、腰围 `w`、臀围 `h` 三个数值；
    3. **单位判定与换算**：若带有 `"` / `in` 标记，或三围数值满足典型英制范围（如 `b in 22..52 && w in 16..42 && h in 22..52`），按 **1 英寸 = 2.54 厘米** 四舍五入换算：`round(v * 2.54)`（例如 `34-24-34` → `86-61-86`）；若已处于公制范围（如 `b >= 60`）则保持原厘米数值不换算；
    4. 合理性兜底：异常值直接忽略，不展示明显错误的数字。
- **年龄计算**：解析 `birthday`（`yyyy-MM-dd`）与当前日期计算周岁 → `XX岁`。
- **出道年份与简介**：非空时格式化为 `career_start_year`（如 `2018`）与去首尾空白的 `bio`。

### 3. 原站资料融合优先级（纯函数合并器）
在渲染/生成最终 `ActressProfile` 时（仅补非空缺失）：
- **头像 URL**：
  1. `override.customAvatarUrl`（非空且有效）
  2. 若 `override.forceUseTpdbAvatar == true` 或 原站头像无效 / 为 LTX 站点头像（`isLtxActressAvatarUrl`），取 `override.tpdbAvatarUrl`
  3. 否则保持原站 `profile.avatarUrl`
- **日文名**：`profile.japaneseName.ifBlank { override.tpdbJapaneseName }`
- **属性标签（`meta`）**：按中点拆分原站 `profile.meta`（`38岁 · 163cm · 88-59-85 · E罩杯`），判断原站已有哪些维度（年龄 / 身高 / 三围 / 罩杯），仅把原站缺失且 TPDB 非空的维度追加回 `meta`。
- **出道年份（`debut`）**：`profile.debut.ifBlank { override.tpdbDebut }`
- **新增可选展示字段**（`ActressProfile`）：
  - `val aliases: List<String> = emptyList()`
  - `val bio: String = ""`
  - `val hasCustomAvatar: Boolean = false`
  - `val hasTpdbEnrichment: Boolean = false`

---

## 六、数据库设计、跨站共用与 JSON 备份

### 1. Room 升级（`VideoHubDatabase.kt`：`version = 6 -> 7`）
- 修改 `ActressMappingEntity`（`c:\code\123_android\app\src\main\java\com\av123\video\data\db\Entities.kt`）：
  - 补充 `@Serializable` 注解（供 `BackupRepository` 序列化导出手动绑定记录）；
  - 新增列：`val isManualBinding: Boolean = false`（SQL `ALTER TABLE actress_mappings ADD COLUMN isManualBinding INTEGER NOT NULL DEFAULT 0`）。
- 新增实体 `ActressOverrideEntity`（表名 `actress_overrides`）：
  ```kotlin
  @Serializable
  @Entity(
      tableName = "actress_overrides",
      indices = [
          Index(value = ["site123avPath"]),
          Index(value = ["siteLtxPath"]),
          Index(value = ["normalizedJapaneseName"]),
          Index(value = ["normalizedEnglishKey"])
      ]
  )
  data class ActressOverrideEntity(
      @PrimaryKey val overrideKey: String,
      val site123avPath: String = "",
      val siteLtxPath: String = "",
      val normalizedJapaneseName: String = "",
      val normalizedEnglishKey: String = "",
      val customAvatarUrl: String = "",
      val tpdbPerformerId: String = "",
      val tpdbName: String = "",
      val tpdbJapaneseName: String = "",
      val tpdbAvatarUrl: String = "",
      val forceUseTpdbAvatar: Boolean = false,
      val tpdbAge: String = "",
      val tpdbHeight: String = "",
      val tpdbMeasurements: String = "",
      val tpdbCup: String = "",
      val tpdbDebut: String = "",
      val tpdbAliasesJson: String = "",
      val tpdbBio: String = "",
      val updatedAt: Long
  )
  ```
- 编写对应的 `ActressOverrideDao`（支持按 `sitePath`、`normalizedJapaneseName`、双词 `normalizedEnglishKey` 查询、upsert、单独清除头像、单独清除 TPDB 字段、空记录自动清理、`getAll()`、`upsertAll()`）与 `MIGRATION_6_7`（严格通过 Room Schema 导出校验与迁移测试）。

### 2. 跨站共用查询链
无论用户在 `123` 还是 `LTX` 打开创作者页，查找 `ActressOverrideEntity` 顺序如下：
1. 先查当前路径 `cleanPath` 是否直接命中 `site123avPath` 或 `siteLtxPath`；
2. 再通过 `CrossSiteActressResolver.findCachedMapping(...)`（包含用户手动跨站绑定的结果）取出已关联的 `site123avPath` 和 `siteLtxPath` 去查；
3. 若仍未命中且存在日文名或双词英文名，按 `normalizedJapaneseName`（优先）或双词 `normalizedEnglishKey` 查找，并顺带把当前站 `cleanPath` 回填进该 `ActressOverrideEntity` 的对应字段。
> 保存自定义头像或 TPDB 补全时，若当前已知对端站点路径（`peerActress?.path`），同步把两侧路径都写入 `ActressOverrideEntity`；如果之后用户再执行「手动跨站绑定」，绑定完成时把两端已有的 override 记录合并为同一条。

### 3. 与 `FollowedActressRepository` & `CategoryRepository` 集成
- `CategoryRepository` 在加载/更新 `CategoryPageState.actressProfile` 后，应用 `ActressOverrideEntity` 合并出最终 `ActressProfile`（含冷启动磁盘缓存加载场景，确保离线重进也即时展示自定义头像与 TPDB 资料）；
- 用户在创作者页完成「替换头像 / 恢复头像 / 应用 TPDB / 清除 TPDB / 手动跨站绑定」后：
  1. 立即更新当前 `CategoryRepository.channelPagesBySite` 中的 `actressProfile`；
  2. 若该创作者已存在于 `followed_actresses`（按路径或日文/英文名匹配），同步刷新关注表里的 `avatarUrl`、`japaneseName`、`meta` 以及 `sitePaths` 映射；
  3. 触发旧 LTX 头像的 Coil 磁盘缓存淘汰（如需）。

### 4. JSON 备份与恢复（`BackupRepository.kt`）
- `BackupData`（`c:\code\123_android\app\src\main\java\com\av123\video\data\repository\BackupRepository.kt`）保持向后兼容（`BACKUP_SCHEMA_VERSION` 可维持为 `1` 并利用默认空列表字段，或同步升级）：
  - 新增可选字段：
    - `val actressOverrides: List<ActressOverrideEntity> = emptyList()`
    - `val manualActressMappings: List<ActressMappingEntity> = emptyList()`（导出仅包含 `isManualBinding == true` 的手动跨站绑定记录；导入时先清理或合并再写入）
  - **不包含任何 `SettingsStore` 敏感凭证（TPDB API Token 不导出）**。

---

## 七、分阶段实施与验证清单

### Phase 1：基础规范化与数据层
1. `ActressNameNormalizer.kt`：补充常见外来语词元等价映射（含 `arisu <-> alice` 等）及单元测试。
2. `SettingsStore.kt`：新增 `tpdbEnrichmentEnabled` 与 `tpdbApiToken`。
3. `Entities.kt` / `Daos.kt` / `VideoHubDatabase.kt`：新增 `ActressMappingEntity.isManualBinding`、`ActressOverrideEntity`、`ActressOverrideDao`、`MIGRATION_6_7`（含 Room `6 -> 7` 迁移单测）。
4. `BackupRepository.kt`：纳入 `actressOverrides` 与 `manualActressMappings` 导出/导入与兼容性单测。

### Phase 2：TPDB 网络层与仓库层集成
1. 新建 `TpdbClient.kt`、`TpdbModels.kt`、`TpdbProfileMapper.kt`（实现多变体搜索、编号反查、英制三围→厘米换算、宽松 JSON 解析 + 完整单测）。
2. 新建/扩展协调器（如 `ActressOverrideRepository.kt`），封装本地 override 查询、合并纯函数、`FollowedActressRepository` 同步与跨站共用逻辑。
3. `CrossSiteActressResolver.kt`：支持手动跨站绑定读写（`bindManualPeerActress` / `unbindManualPeerActress`）、自动逻辑跳过覆盖 `isManualBinding == true`、支持手动搜对方站点与按编号反查对方创作者。
4. `CategoryRepository.kt` & `VideoHubApp.kt`：装配依赖并在创作者页状态构建处融合本地 override。

### Phase 3：UI 交互落地
1. `ProfileScreen.kt`：新增「TPDB 资料补全」开关与「TPDB API Token」设置弹框。
2. `ActressHeroCard`（`ChannelVideoComponents.kt`）：
   - 右上角「`···`」菜单；
   - 曾用名小标签 + 可折叠简介展示（空值不占位）；
   - 自定义头像链接 Dialog、TPDB 候选匹配 Sheet、手动跨站绑定 Sheet；
   - `ChannelViewModel`（`ChannelScreen.kt`）接入各交互命令与加载/错误提示（Snackbar）。

### Phase 4：构建与测试验证
在 Windows PowerShell 中依次确认通过：
- `.\gradlew.bat testDebugUnitTest`（涵盖三围单位换算、音译归一、Room 6→7 迁移、手动绑定优先级、TPDB JSON 解析与合并单测）
- `.\gradlew.bat lintDebug`
- `.\gradlew.bat assembleDebug`
- `.\gradlew.bat compileDebugAndroidTestKotlin`
