# v3.0 动效后续 10 项 · 简洁启动提示词

> 新开对话后直接复制粘贴下方任一版本即可；全部约束、文件所有权与并行/串行规则均已落盘在 [followup-execution-spec.md](followup-execution-spec.md)。

---

## 推荐版本（新开对话 + `/teamwork` 或直接发送）

```text
请阅读 docs/plans/v3.0-motion-rollout/followup-execution-spec.md 并严格按其中的 Stage 0→1→2→3 依赖拓扑执行全部 10 项动效改动：互不干涉的子任务并行调用子代理完成，有依赖或文件重叠的部分严格串行。全部改动由主 Agent 汇总核对后按独立目的分笔本地提交（简体中文，不推送），最后跑完规范里的弹窗自查与 Gradle 校验。
```

## 可选加强（希望全程自动推进到全部校验通过再停）

在上面指令前加上 `/goal ` 或 `/teamwork `（视当前对话是否需要多自主 Agent 团队协作；两者均遵循规格书内的文件所有权与红线）。
