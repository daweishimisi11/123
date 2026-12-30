# v3.0.0-glass 液态玻璃分批修复提示词（极简复制版）

> 两种用法任选：
> - **方式 A（推荐，无人值守）**：插好手机（开启 USB 调试与「充电时不休眠」，**「选择调试应用」保持“无”**，关闭 GPU 柱状图/显示触摸操作/过度绘制等调试覆盖层），开一个新对话并直接发送下方 **「总控一键无人值守提示词」**（建议搭配 `/goal`）。主 agent 将采用「主调度 → 执行子 agent + 独立验收子 agent」两层扁平编排，串行跑完 Batch 1 → Batch 5，并在 Batch 6 产出草案与实验报告。
> - **方式 B（分批手动）**：按下方 Batch 1–6 各自开全新对话逐批执行。
>
> 所有详细约束、已拍板决策、文件清单与验收标准均已落盘到 [`README.md`](./README.md)。

---

## 总控一键无人值守提示词（方式 A：`/goal` 主调度）

```text
/goal 请作为总控调度 agent，严格按 docs/plans/v3.0.0-glass-remediation/README.md 串行推进 Batch 1 → Batch 6（注意：所有待决策项均已在 README 第 0 节拍板，无需再停下来询问）。

编排方式（两层扁平，保持你自身上下文精简）：
1. 你自己不直接读大文件或写大段业务代码，只维护进度状态、派单、收短摘要（10~20 行/批）、核对门禁并推进下一批。
2. 每一批拉起一个全新上下文的「执行子 agent」（继承写入工具），要求其先读 README.md、haze-glass-guide 与 AGENTS.md，按本批要求编码（大文件仅做评估后最必要的局部拆分，拆分与改行为分两笔 commit）、仅跑本地最小必要校验（因 push release/** 已触发云端 CI）、按原子目的提交并更新 README 状态表，最后推送至 origin/release/v2.4.5-glass 并回报 commit 哈希与摘要。
3. 需要真机验收的批次（Batch 3/4 必做若设备在线；Batch 5 必做深浅色全量验收；Batch 2 可选抽检），由你再拉起一个全新只读上下文的「独立验收子 agent」，按文末「独立真机 ADB 验收提示词」实测并回报「通过/不通过清单」；若不通过，把问题清单发回该批执行子 agent 修复并复验（最多 2 轮，仍失败则记录阻塞并安全停在当前批，不要盲目硬改）。
4. Batch 6 仅要求执行子 agent 产出 GlassSurfaces.kt 收口草案与单变量 Haze 2.3 benchmark 对比数据，不要自动合入破坏性架构重构。
5. 全部完成后汇总各批 commit 哈希、benchmark 前后对比、真机验收结果与遗留项（如存在）。
```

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
严格按 README 中 4 组任务拆成独立原子提交；bannerStyle 按第 0 节已拍板决策直接接入 AppSnackbar 并对齐配色与 NONE 档回退。
完成后跑通 compileDebugKotlin lintDebug 与原生弹窗裸调用扫描，更新 README 状态并汇报提交列表；若已连接真机，可拉起独立验证子 agent 使用文末提示词抽检搜索联想面板、底部提示条与下拉菜单深浅色表现。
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
按 README 第 0 节已拍板决策直接执行：①阴影真源统一用 Modifier.shadow（清零剩余 edgeShadow）；②移除 StatsScopeSwitcher 拟态分段条，改为从「今日观看」默认进入当前空间统计，并在顶栏右上角加紧凑小玻璃胶囊切换各空间/全部合并。
完成后跑通 compileDebugKotlin lintDebug 与弹窗扫描，更新 README 状态，并直接拉起独立验证子 agent 按文末「独立真机 ADB 验收提示词」做 Batch 5 深浅色全量截屏验收（圆形切点白线、顶底栏一致性、双重阴影、统计页顶栏胶囊与 44dp 按钮边缘）。
```

---

## Batch 6 — 组件层收口与 Haze 2.3 高阶实验（P3，可选后置，**需真机 benchmark**）

```text
请先阅读 docs/plans/v3.0.0-glass-remediation/README.md，确认 Batch 1–5 已收尾后执行 Batch 6。
仅产出 GlassSurfaces.kt 收口草案并按单变量做 Haze 2.3 实验能力 benchmark 对比，每项附数据，不要自动合入破坏性架构重构。
```

---

## 通用：独立真机 ADB 验收提示词（可派发给子 agent 或新对话）

```text
你是独立真机验收工程师，只做验证不改业务代码。
请按 docs/plans/v3.0.0-glass-remediation/README.md 中 Batch <N> 的验收项与 AGENTS.md ADB 技巧，连接真机安装最新包，切换深浅色（uimode night yes/no）逐项实测并截屏留证，检查 logcat -b crash、圆形按钮 12/3/6/9 点无白线伪影及顶底栏一致性。
输出简洁的「通过 / 不通过 / 证据截图 / 复现步骤」清单。
```
