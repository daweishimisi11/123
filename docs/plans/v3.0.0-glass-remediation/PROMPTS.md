# v3.0.0-glass 液态玻璃分批修复提示词（极简复制版）

> **需要每个独立对话吗？**
> 建议按 **5 个主批次 + 1 个可选批次** 各自开一个全新对话，不要把 14 个小项全塞进一个对话，也不必拆成 14 个碎对话。
> 所有详细约束、文件清单、验收标准与提交规则均已落盘到 [`README.md`](./README.md)，提示词只需短句指向对应 Batch 即可。

---

## Batch 1 — Release / Benchmark 帧率基线复测（P0-A，**需连真机**）

```text
请先阅读 docs/plans/v3.0.0-glass-remediation/README.md，执行 Batch 1（Release/Benchmark 帧率基线复测）。
不要改业务渲染代码；基于 com.av123.video.glass.benchmark 实测 ULTRA / STANDARD / NONE 三档帧率并归档到 docs/baselines/，顺带评估 profileinstaller / Baseline Profile。
完成后汇报三档数据对比、提交哈希及对后续批次优先级的建议。
```

---

## Batch 2 — 自采样修复、缓存核验与低成本 Bug（P0-B，编码可无人值守）

```text
请先阅读 docs/plans/v3.0.0-glass-remediation/README.md 与 .agents/skills/haze-glass-guide/SKILL.md，执行 Batch 2。
严格按 README 中 4 组任务拆成独立原子提交；bannerStyle 删留先问我确认后再动。
完成后跑通 compileDebugKotlin lintDebug 与原生弹窗裸调用扫描，更新 README 状态并汇报提交列表；若已连接真机，按需拉起独立验证子 agent 使用文末提示词抽检搜索联想面板与下拉菜单深浅色表现。
```

---

## Batch 3 — 高频重组与每帧重绘治理（P1-A，收尾建议连真机）

```text
请先阅读 docs/plans/v3.0.0-glass-remediation/README.md 与 .agents/skills/haze-glass-guide/SKILL.md，执行 Batch 3（切站/SiteSwitcherPill 阶段后移、轮播指示点下沉、InWindowOverlayHost 局部更新）。
注意勿削弱 ULTRA 档光学参数，按独立目的拆分为原子提交；完成后跑通编译、lint 与相关单测并更新 README 状态。
若已连接真机，编码校验并提交后，直接拉起独立验证子 agent 按文末「独立真机 ADB 验收提示词」验收 Batch 3（切站跟手、果冻透镜、多层弹窗与应用锁覆盖）。
```

---

## Batch 4 — 源内动画隔离、单顶栏与底栏/常驻 Tab 优化（P1-B，收尾建议连真机）

```text
请先阅读 docs/plans/v3.0.0-glass-remediation/README.md 与 .agents/skills/haze-glass-guide/SKILL.md，结合 Batch 1 基线数据执行 Batch 4。
优先落地 ChannelScreen 单顶栏、AppBottomBar 平滑过渡与隐藏 Tab 降耗；源内动画按实测收益取舍并记录暂缓项。
完成后跑通 compileDebugKotlin lintDebug，拆分原子提交并更新 README 状态。
若已连接真机，编码校验并提交后，直接拉起独立验证子 agent 按文末「独立真机 ADB 验收提示词」验收 Batch 4（单顶栏切换无重影、悬浮底栏开关过渡顺滑、切 Tab 滚动位置与个人页视差）。
```

---

## Batch 5 — 视觉统一、去双重阴影与圆角/容器收口（P2，**收尾需真机深浅色验收**）

```text
请先阅读 docs/plans/v3.0.0-glass-remediation/README.md 与 .agents/skills/haze-glass-guide/SKILL.md，执行 Batch 5。
先与我确认两项取舍：①阴影真源统一用 edgeShadow 还是 Modifier.shadow；②StatsScopeSwitcher 保留拟态胶囊还是改接 GlassStyles。确认后再改代码并拆分原子提交。
完成后跑通 compileDebugKotlin lintDebug 与弹窗扫描，更新 README 状态，并直接拉起独立验证子 agent 按文末「独立真机 ADB 验收提示词」做 Batch 5 深浅色全量截屏验收（圆形切点白线、顶底栏一致性、双重阴影与 44dp 按钮边缘）。
```

---

## Batch 6 — 组件层收口与 Haze 2.3 高阶实验（P3，可选后置，**需真机 benchmark**）

```text
请先阅读 docs/plans/v3.0.0-glass-remediation/README.md，确认 Batch 1–5 已收尾后执行 Batch 6。
先给 GlassSurfaces.kt 收口草案并按单变量做 Haze 2.3 实验能力 benchmark 对比，每项附数据后再决定去留；收尾如需真机视觉核验，可拉起独立验证子 agent 按文末提示词执行。
```

---

## 通用：独立真机 ADB 验收提示词（可派发给子 agent 或新对话）

```text
你是独立真机验收工程师，只做验证不改业务代码。
请按 docs/plans/v3.0.0-glass-remediation/README.md 中 Batch <N> 的验收项与 AGENTS.md ADB 技巧，连接真机安装最新包，切换深浅色（uimode night yes/no）逐项实测并截屏留证，检查 logcat -b crash、圆形按钮 12/3/6/9 点无白线伪影及顶底栏一致性。
输出简洁的「通过 / 不通过 / 证据截图 / 复现步骤」清单。
```
