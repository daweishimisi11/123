# 03 · 演员日文名括号丢失导致别名粘连

覆盖问题 **#11**。必须在 `02-followed-ux.md` 之后执行（共用 `FollowedScreen.kt` / `FollowedActressRepository.kt`）。

> **红线**：`normalizedJapaneseName` 的返回语义不要动，只新增 `japaneseDisplayName`；否则 `CrossSiteVersionAndActressResolverTest:434/890` 会红。

## 目标

- 跨站补全日文名时**保留原始括号与别名分隔符**，不再把匹配 key 当显示名。
- 关注内页：英/日各一行，超宽省略（含括号时按行截断）。
- 演员详情页：显示完整名字，**不省略括号**。

## 已确认根因（数据流逐跳）

```
① 123 抓取      JsoupIndexParsers.kt:132-146
                取 /ja 页 .ahero__name 原文 → normalizeJapaneseKana() → 括号保留
                （形如 "森沢かな（飯岡かなこ）" 或 "森沢かな 飯岡かなこ"）

② 变体拆分      ActressNameNormalizer.kt:296-316  extractActressNameVariants()
                仅按 [（( ... ）)] 与 [,，、､/|] 拆分
                → 空格分隔的别名不会被拆开

③ key 归一化    ActressNameNormalizer.kt:281-290  normalizeActressMatchKey()
                MATCH_PUNCTUATION_REGEX（:12）删除 \s ・ ･ · ‧ - － — _ . , ， 。 ' " ` ( ) （ ） [ ] 【 】
                → "森沢かな 飯岡かなこ" 变成 "森沢かな飯岡かなこ"（别名粘连！）

④ 取首个 key    CrossSiteActressResolver.kt:1070
                extractJapaneseActressKeys(cleanJa).firstOrNull() → 写入 normalizedJapaneseName
                （probeAndSave:450-463 同样逻辑）

⑤ key 当显示名  CrossSiteActressResolver.kt:980-990  resolveCachedDisplayJapaneseName()
                displayName 不含日文或不匹配时，直接 return normJa（即 ③ 的粘连 key）

⑥ 写入关注表    FollowedViewModel.kt:462-463 / :703-713
                把 normalizedJapaneseName 当 jaName 传下去
                → FollowedActressRepository.kt:228-231 linkSitePath / :200 写入 followed_actresses.japaneseName

⑦ 渲染          FollowedScreen.kt:633-669 单 Text maxLines=2 原样显示
                → 括号消失、多个别名挤在一起
```

**关键结论**：`normalizedJapaneseName` 是**匹配用 key**（必须去标点），却被当成**显示名**使用。两者必须分字段。

**为什么详情页是完整的**：详情页（`ChannelScreen.kt:1175-1176`）重新拉 `ActressProfile`，走 `CrossSiteActressResolver.kt:681-701` 的 `normalizeJapaneseKana(profileJa)`，**保留括号**；再经 `ChannelVideoComponents.kt:237-238` 的 `splitActressBilingualLines()` 拆成英/日两行。它不读 `followed_actresses`，所以不受污染。

## 边界决策

| 项 | 结论 |
| --- | --- |
| 字段语义 | `normalizedJapaneseName` **只用于匹配**；新增 `japaneseDisplayName` 专用于显示 |
| 关注内页 | 英/日各 1 行，含括号时行内省略（`maxLines=1` + Ellipsis） |
| 详情页 | 完整显示，不省略括号（现状已满足，本包只需**不破坏**） |
| 历史脏数据 | 不要求迁移脚本还原括号（信息已丢失，不可逆）；改为**下次跨站解析时自动覆盖** |

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/data/db/Entities.kt` | `ActressMappingEntity` 新增 `japaneseDisplayName` |
| `app/src/main/java/com/av123/video/data/db/VideoHubDatabase.kt` | 版本 9→10 + `MIGRATION_9_10` |
| `app/src/main/java/com/av123/video/data/crosssite/CrossSiteActressResolver.kt` | 写双字段；`resolveCachedDisplayJapaneseName` 优先取 display |
| `app/src/main/java/com/av123/video/data/source/ActressNameNormalizer.kt` | 新增"保留括号的显示名规范化"函数（**不改** `normalizeActressMatchKey`） |
| `app/src/main/java/com/av123/video/data/repository/FollowedActressRepository.kt` | `linkSitePath` 写入 display |
| `app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt` | 改用 display 字段 |
| `app/src/main/java/com/av123/video/ui/screens/followed/FollowedScreen.kt` | 日文 `maxLines` 1（若 02 已改则跳过） |

## 修改要点

### 1. 实体与迁移

`Entities.kt:246-258` `ActressMappingEntity` 新增：

```kotlin
val japaneseDisplayName: String = "",
```

`VideoHubDatabase.kt`：

```kotlin
@Database(version = 10, …)

private val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE actress_mappings ADD COLUMN japaneseDisplayName TEXT NOT NULL DEFAULT ''"
        )
    }
}
```

并把 `MIGRATION_9_10` 加入 `:537-544` 的 `addMigrations(...)` 列表。表名以实体 `@Entity(tableName = …)` 实际值为准，实施前先核对。

### 2. 新增显示名规范化（`ActressNameNormalizer.kt`）

新增一个**只做空白/全半角整理、不删标点**的函数：

```kotlin
/** 保留括号与分隔符的显示用日文名；仅压缩多余空白、统一全角括号。 */
internal fun normalizeJapaneseDisplayName(raw: String): String
```

规则：
- 全角括号 `（）` 统一（不要转半角，日文习惯用全角）。
- 连续空白压成一个。
- 去首尾空白。
- **不删** `、` `,` `(` `)` 等任何标点。

### 3. 双字段写入（`CrossSiteActressResolver.kt`）

- `:1070` 一带（保存映射处）：`normalizedJapaneseName = jaKey`（保持不变），同时
  `japaneseDisplayName = normalizeJapaneseDisplayName(cleanJa)`。
- `probeAndSave:450-463`：同上。
- 两处都要保证 `cleanJa` 是**未拆分的原始串**，不要传 `firstOrNull()` 的结果。

### 4. 显示名取值（`:980-990`）

`resolveCachedDisplayJapaneseName` 改为三段回退：

```kotlin
private fun resolveCachedDisplayJapaneseName(entity: ActressMappingEntity): String {
    // ① 新字段优先（保留括号）
    entity.japaneseDisplayName.trim().takeIf { it.isNotBlank() }?.let {
        return normalizeJapaneseKana(it)
    }
    // ② 原逻辑：displayName 本身含日文且与 key 一致
    val display = entity.displayName.trim()
    val normJa = entity.normalizedJapaneseName.trim()
    if (display.isNotBlank() && hasJapaneseScript(display)) {
        val folded = normalizeActressMatchKey(display)
        if (normJa.isBlank() || folded == normJa) return normalizeJapaneseKana(display)
    }
    // ③ 兜底：宁可返回空，也不要把粘连 key 当显示名
    return ""
}
```

第 ③ 步是本 Bug 的核心修复：**不再把 key 当显示名**。返回空后，上层走 `displayName` 的英文行，界面只显示一行英文，不会出现粘连乱码。

### 5. 关注表写入（`FollowedActressRepository.kt`）

- `linkSitePath`（`:228-231`）：`japaneseName = displayJa`（display 字段），不要写 `normalizedJapaneseName`。
- `:200` 一带的插入/更新同理。
- 补一个"覆盖脏数据"的分支：若传入的 display 非空且与库中 `japaneseName` 不同，则覆盖（这样老用户的粘连值会在下次解析时被修好）。

### 6. 关注页渲染（`FollowedScreen.kt:633-669`）

- 日文 `Text` 的 `maxLines`：**1**（02 包若已改则跳过）。
- 英文 `Text`：`maxLines = 1`。
- 两个 `Text` 都加 `overflow = TextOverflow.Ellipsis`。
- 固定 2 行块高度由 02 包负责，本包不重复改。

### 7. 详情页（不改）

`ChannelVideoComponents.kt:237-238` 的 `splitActressBilingualLines()` + `ActressCopyableNameLine`（`:633-637`，无 `maxLines`）已满足"完整显示不省略"。**本包不得改动**，否则会打破 `ActressHeroCardTest.kt:87-89` 的双 `Text` 断言。

## 受影响测试

| 测试 | 影响与处理 |
| --- | --- |
| `app/src/test/.../CrossSiteVersionAndActressResolverTest.kt:434`、`:890` | 断言 `match.japaneseName` 为纯日文。改后该字段仍返回 key（未变），**但若把返回类型换成 display 则必须同步改断言**。实施时优先保持返回值语义不变，只加 display 字段 → 这两处不用改 |
| `app/src/test/.../FollowedViewModelTest.kt:502-503` | 断言 enrich 后 `japaneseName == "佐藤新"`。改用 display 后若源串无别名，结果仍为 `"佐藤新"` → 通过；若源串带括号需更新期望值 |
| `app/src/test/.../ActressNameNormalizerTest.kt` | 仅罗马音用例，无括号/别名覆盖 → **无回归保护**，必须新增 |
| `app/src/androidTest/.../ActressHeroCardTest.kt:87-89` | 断言 `"Miu Shiramine (白峰ミウ)"` 不存在、两个独立 Text 存在。详情页不改则不受影响 |
| `app/src/test/.../VideoHubDatabaseMigrationTest.kt` | 新增 9→10 后需补一条迁移用例 |

## 需新增测试

**单元测试**：

1. `ActressNameNormalizerTest` 补：
   - `normalizeJapaneseDisplayName("森沢かな（飯岡かなこ）")` → `"森沢かな（飯岡かなこ）"`（括号保留）
   - `normalizeJapaneseDisplayName("森沢かな 飯岡かなこ")` → 空白压成一个，**不合并**
   - `normalizeActressMatchKey("森沢かな（飯岡かなこ）")` → 仍为去标点 key（确保匹配逻辑未被破坏）
2. 新增 `ActressJapaneseDisplayNameTest`：
   - 给定 `ActressMappingEntity(japaneseDisplayName = "森沢かな（飯岡かなこ）", normalizedJapaneseName = "森沢かな飯岡かなこ")` → `resolveCachedDisplayJapaneseName` 返回带括号串
   - 给定 `japaneseDisplayName = ""` 且 `displayName` 非日文 → 返回 `""`（**不是** key）
3. `FollowedActressRepositoryTest` 补：`linkSitePath` 写入后 `japaneseName` 含 `（`；再次以不同 display 调用会覆盖。
4. `VideoHubDatabaseMigrationTest` 补：9→10 后 `actress_mappings` 有 `japaneseDisplayName` 列且默认 `''`。

**仪器测试**：

5. `FollowedChipNameTest`：渲染 `japaneseName = "森沢かな（飯岡かなこ）"` 的胶囊，断言节点文本含 `（` 且只占 1 行（`maxLines` 生效）。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*ActressName*" --tests "*Followed*" --tests "*Migration*"
```

## 风险

- **DB 版本升级**：必须验证 `MIGRATION_9_10` 在已有 9 版数据库上可正常打开（`VideoHubDatabaseMigrationTest` 覆盖）。降级不兼容，测试机上需卸载重装。
- **历史脏数据不可逆**：粘连后的 key 无法可靠还原括号位置。方案是"下次解析覆盖"，因此老用户需触发一次关注页刷新才能修好。这是可接受的取舍，但要在更新日志说明。
- 若第 ③ 步返回空，关注页会出现"只有英文名"的胶囊，属于**正确降级**，不要为了"看起来有日文"而回退到 key。

## 前置依赖

**必须**在 `02-followed-ux.md` 之后。两者共用 `FollowedScreen.kt`、`FollowedActressRepository.kt`。
