# v3.0 动效优化分步对话提示词

> 每一步适合**单独开一个新对话**执行；详细视觉标准、文件范围、技术红线与验收命令已落盘到对应文档，这里只保留最简洁的可复制指令。
>
> 建议顺序：按 `01 → 02 → 03 → 04 → 05` 完成 P0 并跑一次真机基准复测，再按需推进 `06 → 07 → 08`，最后视需要评估 `09`。

---

## 第 01 步（P0）：动效节奏与底栏预览条弹簧化

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/01-motion-tokens.md，按文档实施第 01 步，完成后按要求验证并做本地原子提交（不推送）。
```

## 第 02 步（P0）：遗漏开关触感统一

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/02-haptic-switch-unify.md，按文档实施第 02 步，完成后按要求验证并做本地原子提交（不推送）。
```

## 第 03 步（P0）：数字逐位滚动与进度平滑

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/03-rolling-number-and-progress.md，按文档实施第 03 步，完成后按要求验证并做本地原子提交（不推送）。
```

## 第 04 步（P0）：复制按钮微交互统一

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/04-copy-action-button.md，按文档实施第 04 步，完成后按要求验证并做本地原子提交（不推送）。
```

## 第 05 步（P0）：拖拽排序让位与落位

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/05-group-sort-drag-motion.md，按文档实施第 05 步，完成后按要求验证并做本地原子提交（不推送）。
```

> **阶段 1 复测闸门（第 05 步完成后可选单独开一轮）**：
> ```text
> 请参考 docs/plans/v3.0-motion-rollout/README.md 第 3 节与 scripts/glass-gfx-bench.ps1，对阶段 1（01~05 步）做 release/benchmark 性能与深浅色真机复测，输出对比结论。
> ```

## 第 06 步（P1）：列表增删补位与单双列切换

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/06-list-animate-and-layout-switch.md，按文档实施第 06 步，完成后按要求验证并做本地原子提交（不推送）。
```

## 第 07 步（P1）：浮层优雅收起与异步按钮等待态

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/07-overlay-exit-and-async-button.md，按文档实施第 07 步，完成后按要求验证并做本地原子提交（不推送）。
```

## 第 08 步（P1）：玻璃按钮按压微细节与选站透镜样式收口

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/08-glass-press-and-lens-style.md，按文档实施第 08 步，完成后按要求验证并做本地原子提交（不推送）。
```

## 第 09 步（P2，可选）：低频点缀

```text
请先阅读 docs/plans/v3.0-motion-rollout/README.md 和 docs/plans/v3.0-motion-rollout/steps/09-p2-optional-polish.md，先向我确认本轮要挑哪几个子项再开始实施。
```
