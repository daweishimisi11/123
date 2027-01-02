# 文档目录索引

本目录按**文档类型 + 版本阶段**分类存放历史调研、改造计划、代码审阅/审计报告、性能基线与发版清单。

## 目录结构

| 目录 | 用途 | 当前包含 |
| --- | --- | --- |
| `release/` | 持续维护的发版与运维检查清单 | [p5-release-checklist.md](release/p5-release-checklist.md)（`v0.1.0` → `v0.1.1` 引入） |
| `backlog/` | 全项目长期维护的待做与打磨清单（移出时更新至对应目录） | [README.md](backlog/README.md)（已收录 ClickSpark、下载进度流光/对勾、跨页共享元素转场） |
| `baselines/` | 按版本归档的性能与构建基线 | [v0.1/](baselines/v0.1/p0-baseline.md)：`p0-baseline.md`、`p4-baseline.md`（`2026-10-18 ~ 10-19`，`v0.1.0` → `v0.1.1`） |
| `designs/` | 站点接入调研、HTML 样本与功能设计方案 | [v1.0-ltx/](designs/v1.0-ltx/ltx-implementation-plan.md)（`v1.0.0` ~ `v1.1.0` LTX 接入与调研）、[v1.5.3-actress-tpdb/](designs/v1.5.3-actress-tpdb/tpdb-and-actress-override-design.md)（`v1.5.3` 创作者资料增强设计）、[jdb-readonly/](designs/jdb-readonly/jdb-readonly-design.md)（jdb 只读数据接入设计与参考脚本对比，含脱敏样本；目标版本待定，尚未实施） |
| `plans/` | 按阶段拆分的改造与实施计划包 | [v1.7.1-refactor/](plans/v1.7.1-refactor/README.md)（`v1.7.1` → `v1.7.2` 19 项改造包 `01~11`）、[v1.8.5-cover-placeholder-fallback/](plans/v1.8.5-cover-placeholder-fallback/cover-placeholder-fallback-plan.md)（`v1.8.5` 封面手动替换与固定优先级）、[v1.8.6-fetch-reuse/](plans/v1.8.6-fetch-reuse/ltx-first-fetch-reuse-plan.md)（`v1.8.6` 首次请求数据复用与跨站请求治理方案，`v1.9.0` 落地）、[v1.9.1-optimization/](plans/v1.9.1-optimization/optimization-plan.md)（`v1.9.1` 代码质量与性能优化实施计划）、[v3.0.0-glass-remediation/](plans/v3.0.0-glass-remediation/README.md)（`v3.0.0-glass` 液态玻璃分批修复计划与提示词） |
| `audits/` | 版本审阅、深度代码审计与重构路线报告 | [v1.7.2-review/](audits/v1.7.2-review/review-1.7.2.md)（`v1.7.2-test.6` → `test.7`）、[v1.8.1-deep-audit/](audits/v1.8.1-deep-audit/audit-report-current.md)（`v1.7.2-test.8` 基线至 `v1.8.1` 深度审计）、[v1.8.2-大文件拆分/](audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)（大文件拆分报告 1/2 历史草案、两轮复核意见历史归档与最终实施方案）、[v1.8.6-request-audit/](audits/v1.8.6-request-audit/request-redundancy-audit.md)（`v1.8.6` 跨站抓取重复请求深度排查）、[v1.9.0-review/](audits/v1.9.0-review/code-review-report.md)（`v1.9.0` 代码库全面审查与优化建议）、[v2.4.5-glass-liquid-glass-audit/](audits/v2.4.5-glass-liquid-glass-audit/glass-performance-and-visual-audit.md)（已对照 `v3.0.0-glass` 修正的液态玻璃掉帧与视觉一致性排查） |

> 根目录仅保留 [app-icon.svg](app-icon.svg)（供项目首页 README 引用）与本索引文档。后续新增报告、计划或设计文档请按 [AGENTS.md](../AGENTS.md) 中的「文档分类与存放规范」归入对应子目录。
