# 顶栏切站胶囊矢量图标设计归档（v2.5.0）

本目录完整归档 `SiteSwitcherPill` 顶栏三站切换胶囊自定义矢量图标的最终定稿、候选方案、交互预览及全部 9 轮迭代过程文件。

## 一、定稿组合与核心规范

| 站点 | 选定文件 | 填充规则 | 边界框（`32×20`） | 栅格墨量（`fill%`） | 说明 |
| --- | --- | --- | --- | --- | --- |
| `123` | `123-b-script.svg` | `evenodd` | `29.8 × 17.4u` | `46.0%` | 唇形轮廓镂空手写连笔花体数字 `123` |
| `LTX` | `ltx-a.svg` | `nonzero` | `25.0 × 16.4u` | `27.9%` | 斜切交叠结构，Round 9 收短 `T` 右横梁 |
| `GURU` | `guru-c.svg` | `evenodd` | `24.6 × 17.4u` | `33.7%` | 开口 `G` 轮廓结合波浪发丝镂空与侧脸剪影 |

### 统一网格与渲染规范

- **设计画布**：`viewBox="0 0 32 20"`（宽高比 `1.6:1`），安全区 `x ∈ [1.5, 30.5]`、`y ∈ [1.5, 18.5]`
- **宿主页槽位**：`SiteSwitcherPill` 整体高 `38dp`、单槽 `43 × 32dp`、轨道内边距 `3dp`
- **默认显示尺寸**：`32 × 20dp`（兼容 `18–22dp` 等比缩放）
- **单色规范**：纯填充 `<path>`、`fill="currentColor"`，禁用 `<g>`、`transform`、`stroke`、渐变与滤镜；镂空图形使用 `fill-rule="evenodd"`
- **结构审计**：全部 `17` 枚 SVG 通过 XML 语法、属性规范与无 UTF-8 BOM 校验（`TOTAL=17 BAD=0`）
- **代码接入**：`app/src/main/java/com/av123/video/ui/components/SiteSwitcherIcons.kt`（使用 `PathParser` 解析路径并按 `PathFillType.EvenOdd` / `NonZero` 绘制）

## 二、光学对照数据（Round 9）

于 `320 × 200` 纯黑白隔离画布实测：

| 图标 | 边界框 | 墨量占比 | 关键说明 |
| --- | --- | --- | --- |
| `123-b-script` | `29.8 × 17.4u` | `46.0%` | 实心徽标承载镂空数字，视觉锚点稳重 |
| `ltx-a`（修改前） | `25.0 × 16.4u` | `28.4%` | `T` 右端 `x=27.1`，左/右外伸 `4.5u : 9.2u`，横梁穿过 `X` 颈部 |
| `ltx-a`（定稿） | `25.0 × 16.4u` | `27.9%` | `T` 右端收回 `4.1u` 至 `x=23.0`，左/右外伸 `4.5u : 5.1u`，`X` 顶口通透 |
| `ltx-official`（对比） | `29.0 × 12.4u` | `30.0%` | 第三方参考路径（原比例 `74.7 × 32`，`2.33:1`），缩入同框后偏矮且偏几何硬朗 |
| `guru-c` | `24.6 × 17.4u` | `33.7%` | 4 缕两端收尖 S 型镂空条纹，与左侧轮廓及右侧 `G` 横杠呼吸均衡 |

## 三、9 轮迭代摘要

1. **Round 1**：确立 `32×20` 家族网格规范与交互式 [preview.html](preview.html)，输出首轮三站候选方向。
2. **Round 2**：重构 `123` 候选方向、`LTX` 交叠与消融方向、`GURU` 波浪发丝与连笔方向。
3. **Round 3**：结合参考稿沉淀 `123` 徽标与 `LTX` 等重骨架棋盘格消融、`GURU` 波浪侧影方案。
4. **Round 4**：锁定 `123-b / ltx-a / guru-c` 主方向，扩宽下唇解决数字 `3` 右下贴边，收束 `ltx-a` 的 `T` 竖笔入安全区，重塑 `guru-c` 开口 `G` 轮廓。
5. **Round 5**：对照特写研究 `guru-c` 头发质感方案（归档 `guru-c-A/B/C.svg` 与微距对照图）。
6. **Round 6**：定稿 `guru-c` 4 缕收尖 S 型镂空波浪发丝质感，复核深浅色与 `18/20/22dp` 表现。
7. **Round 7**：保留 `123-b` 同一外唇轮廓，对比 4 套唇内艺术字（`serif`、`italic`、`script`、`ribbon`），选中手写连笔花体 `123-b-script`。
8. **Round 8**：精修 `123-b-script` 唇内数字边距与字距（最小净距：`1: 1.50u→2.10u`、`2: 1.60u→2.12u`、`3: 1.16u→2.22u`；字间距 `1↔2=0.99u`、`2↔3=1.14u`）。
9. **Round 9**：缩短 `ltx-a` 的 `T` 右横梁（`tx=25.6→21.5`，`tip=27.1→23.0`），并生成 `ltx-official.svg` 同框对照与墨量测量；用户最终拍板定稿并要求完整归档提交。

## 四、目录与归档索引

- **顶层正式与候选资产**：
  - [style-spec.json](style-spec.json)：机器可读家族规范、锁定组合与实测光学指标
  - [preview.html](preview.html)：零依赖交互式胶囊预览页（支持浅/深色、16–22dp、背景、玻璃模式、网格/安全区、眯眼模糊及全部候选实时切换）
  - 定稿 SVG：`123-b-script.svg`、`ltx-a.svg`、`guru-c.svg`
  - 全部候选与对照 SVG（14 枚）：`123-a.svg`、`123-b.svg`、`123-b-serif.svg`、`123-b-italic.svg`、`123-b-ribbon.svg`、`123-c.svg`、`123-d.svg`、`ltx-b.svg`、`ltx-c.svg`、`ltx-d.svg`、`ltx-official.svg`、`guru-a.svg`、`guru-b.svg`、`guru-c-open.svg`
- **`archive/backups/`**（2 个）：精修前原始备份（`123-b-script-before.svg`、`ltx-a-before.svg`）
- **`archive/studies/`**（20 个）：专题对比页面、中间探索 SVG 与实测工具输出（`guru-c-A/B/C.svg`、`123-b-art-study.*`、`guru-hair-study.*`、`r5-macro*`、`round8-script-ba.*`、`ltx-r9-study.*`、`round9-ltx-compare.*`、`ink-measure.*`）
- **`archive/snapshots/`**（23 个）：Round 1–9 浅/深色整页与阶段截图（`round1-full.png` ～ `round9-preview-tall.png`）
