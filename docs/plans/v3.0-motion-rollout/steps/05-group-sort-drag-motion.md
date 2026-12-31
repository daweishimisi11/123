# 第 05 步（P0）：拖拽排序让位、浮起与落位动画

> 前置依赖：[第 01 步](01-motion-tokens.md)。请先阅读上级 [README.md](../README.md) 的全局硬约束。
>
> **决策约束**：采用自研增量方案，**不引入 `sh.calvin.reorderable`**，保留线上已验证的手势与滚动阻断逻辑。

## 视觉与手感变化

- **关注页「分组排序」面板 & 收藏页「收藏夹排序」面板**：
  - 现在：按住右侧六点把手拖动时，卡片生硬叠加 8dp 阴影跟着走；穿过另一行时，邻居卡片**瞬间闪现互换位置**；松手瞬间阴影突然消失、卡片“瞬移”回格子里。
  - 改完：
    - **拖起时**：卡片轻盈浮起（缩放至约 `1.02f~1.03f` + 阴影平滑加深），原槽位有淡淡底槽提示“从这里拿起的”（默认不加倾斜角，保持竖向轴对齐）。
    - **拖动经过邻居时**：相邻卡片平滑滑动让出空位（`LayoutSpring`），不再闪现互换。
    - **松手瞬间**：卡片不瞬移归零，而是用 `SettleSpring` 柔和落位进目标槽位，浮起缩放与阴影同步平滑收回。

## 改动范围

1. `app/src/main/java/com/av123/video/ui/components/GroupSortSheet.kt`
   - **必须完整保留**：`key(item.id)`、把手独占 `detectVerticalDragGestures`、`ListAreaVerticalScrollBlocker`、边缘自动滚动、位次夹紧、TalkBack `customActions`（「上移 / 下移」）、收起面板默认保存。
   - 抽离纯函数：计算重排后各条目的 FLIP 补偿偏移（从旧槽位位置差平滑归零）。
   - 为每行增加：
     - 非拖拽行的位移动画（`graphicsLayer { translationY }` + `Motion.LayoutSpring`）；
     - 拖拽行的浮起缩放（`1.025f`）与阴影透明度/高度平滑过渡（替代硬切 `if (isDragging) Modifier.shadow(8.dp) else Modifier`）；
     - 松手落位：`dragOffset` 先用 `Animatable.animateTo(0f, Motion.SettleSpring)` 收尾后再清除拖拽态（需处理连续再次抓取时正确打断并续接）。
     - 动画值仅在 `graphicsLayer` / `offset { }` 读取，避免逐帧整列重组。
2. 单元测试：在 `FollowGroupSortSheetTest.kt` 或相邻测试文件中补充「位次变化 → 初始视觉偏移映射」与连续越界夹紧的纯函数测试。

## 验收标准

- 快速上下猛拖、拖至首尾边界、触发边缘自动滚动时均不中断手势、不抢面板滚动。
- 松手后有清晰柔和的落位回弹，无闪跳或阴影残影。
- 读屏器「上移 / 下移」自定义动作仍可用且同步平滑换位。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`。
- 建议提交：`feat(sort): 为分组排序面板补充邻项让位与落位弹簧动效`（仅本地提交，不推送）。
