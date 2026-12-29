# Guru 接入分批执行提示词（极简复制版）

> 使用方式：每批开一个**全新的独立对话**，复制对应代码块发送即可。所有详细约束与设计均已写在 [`README.md`](./README.md) 中，无需在提示词里重复粘贴。
> 需要真机的批次，在主对话完成编码与单测后，将文末「真机验证子 agent 提示词」交给主对话拉起独立验证（或新开验证对话）。

---

## Batch 1 — 边界重构与多空间分库骨架（无需真机 / 可无人值守）

```text
请先完整阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md，然后执行 Batch 1（边界重构与多空间分库骨架）。
严格遵守仓库 AGENTS.md 规范与蓝图中的已拍板决策；大文件拆分与改行为分两笔 commit。
完成后跑通 Batch 1 门禁测试，更新 PROGRESS.md，并在回复中给出变更摘要与提交哈希。
```

---

## Batch 2 — Guru 只读数据源与全量解析单测（无需真机 / 可无人值守）

```text
请先阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md，确认 Batch 1 已就绪后执行 Batch 2（Guru 只读数据源与全量解析单测）。
基于 docs/designs/guru/guru-fixtures/ 全部样本写满单测并覆盖全部已知陷阱。
完成后跑通 Batch 2 门禁，更新 PROGRESS.md 并提交。
```

---

## Batch 3 — MP4 在线播放、独立 TPDB 自动补全与 UI 接入（编码可无人值守，收尾需连真机）

```text
请先阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md，执行 Batch 3（MP4 在线播放、校验、16:9 封面、独立 TPDB 自动补全、创作者 LazyRow+animateItem 及三格切换接入）。
完成后跑通编译/单测/lint 与弹窗裸调用扫描并提交，先更新 PROGRESS.md 标记“待真机验收”；然后拉起一个独立验证子 agent 按蓝图 Batch 3 验收项做真机 ADB 验收。
```

---

## Batch 4 — 全量浏览与检索功能补齐（编码可无人值守，收尾建议连真机）

```text
请先阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md，执行 Batch 4（标签/创作者筛选/厂牌与网络双命名空间/搜索联想/相关推荐翻页/TPDB 手动重选与头像）。
完成后跑通门禁测试并提交，更新 PROGRESS.md；若已连接真机，拉起独立验证子 agent 验收 UI 与分页。
```

---

## Batch 5 — 跨空间统计总览、双空间合并备份与三站等宽图标（收尾需连真机）

```text
请先阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md，执行 Batch 5（跨空间统计总览、BackupBundle 双空间合并备份与旧版兼容、SiteSwitcherPill 三站等宽矢量图标）。
完成后跑通门禁测试并提交，更新 PROGRESS.md，并拉起独立验证子 agent 做真机浅/深色图标与备份恢复验收。
```

---

## Batch 6 — MP4 独立 Range 缓存与整片离线下载器（可选后置，收尾需连真机）

```text
请先阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md，执行 Batch 6（站点级缓存键参数、MP4 在线 Range 缓存评估与独立 Mp4DownloadManager 整片下载，不做时间段下载）。
完成后跑通门禁测试并提交，更新 PROGRESS.md，并拉起独立验证子 agent 做真机下载/暂停/续传/清理验收。
```

---

## Batch 7 — MP4 多线程分片下载（可选增强，**开工前务必先提示用户测速**）

```text
请先阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md。
注意：开工前务必先提示用户配合测试当前网络下 fpvcdn.com / ahcdn.com 的 1/2/4 线程并发 Range 吞吐与是否触发限速/403/429，经用户确认提速且可控后再开始实现 Batch 7（下载前可选多线程开关与线程数并记住选择、按区间并发下载与断点续传）。
完成后跑通门禁测试并提交，更新 PROGRESS.md，并拉起独立验证子 agent 做真机测速对比、强杀续传与文件完整性验收。
```

---

## Batch 8 — 独立在线 MP4 字节块 Range 缓存池（一劳永逸，收尾需连真机）

```text
请先阅读 docs/plans/v2.5.0-guru-integration/README.md 和 PROGRESS.md，确认 Batch 7 已收尾后执行 Batch 8（独立于 exo-media 与 offline-mp4 的在线 MP4 字节块 Range 缓存池、独立配额与 LRU 淘汰、复用 ephemeralQueryParams 缓存键与存储空间页整合）。
完成后跑通门禁测试并提交，更新 PROGRESS.md，并拉起独立验证子 agent 做真机 Seek 命中、配额淘汰及 123/LTX 零挤压验收。
```

---

## 通用：独立真机 ADB 验证提示词（用于派发给验证子 agent）

```text
你是独立真机验收工程师，只做验证不改业务代码。
请阅读 docs/plans/v2.5.0-guru-integration/README.md 中 Batch <N> 的验收项与 AGENTS.md 的 ADB 调试技巧，连接 USB 真机安装最新 debug 包（com.av123.video.debug），逐项实测并截屏留证，检查 logcat -b crash、深浅色与窄屏排版、以及 123/LTX 零回归。
输出简洁的「通过 / 不通过 / 证据截图 / 复现步骤」清单，并把问题交回主对话修复。
```
