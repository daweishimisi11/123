# 第 04 步（P0）：复制按钮微交互统一

> 前置依赖：[第 01 步](01-motion-tokens.md)。请先阅读上级 [README.md](../README.md) 的全局硬约束。

## 视觉与手感变化

- **涉及 6 处复制操作**：排查日志弹窗「复制日志」、页面加载失败报错态复制按钮、存储明细复制标题、详情页复制编号/标题、创作者页复制名称、收藏夹导入提示复制。
- **现在的样子 → 改完后的样子**：
  - 现在：点击后图标与文字瞬间硬切成「已复制」+ 对勾，按钮宽度突然变化把旁边按钮挤动一下；有的地方甚至只有一句 Snackbar，按钮本身无形态反馈。
  - 改完：点击后复制图标在固定区域内轻缩淡出、对勾居中弹出（图标绝不偏心或跳位），文案柔和切换，**按钮总宽度锁定不晃动**，同时伴随一次轻触感，约 1.8~2 秒后平滑恢复原状。

## 改动范围

1. **新增** `app/src/main/java/com/av123/video/ui/components/CopyActionButton.kt`
   - 统一封装剪贴板写入辅助（复用既有 `ClipData` 方式）与 `CopyActionButton` / `CopyIconButton`：
     - 状态：`copied` 自动定时回落（约 `1800ms~2000ms`），支持连续点击重置计时而不闪烁。
     - 图标区固定尺寸，用 `AnimatedContent` 做缩放 + 透明度交叉过渡（若加微模糊仅限 16~20dp 小图标，且避免影响玻璃层）。
     - 文本按钮保持稳定最小宽度（可按较长文案占位测量或 `widthIn`），杜绝同行按钮左右位移。
     - 内置一次 `haptics.tick()`（尊重全局触感开关）。
2. **接入实测全部 6 处 `setPrimaryClip` 位置**（按各处 UI 形态最小改动接入，保留原有 Snackbar 提示不重复打扰）：
   - `app/src/main/java/com/av123/video/ui/components/DiagnosticLogDialog.kt`（L50, L111）
   - `app/src/main/java/com/av123/video/ui/components/StateViews.kt`（错误态复制按钮，与日志弹窗同源）
   - `app/src/main/java/com/av123/video/ui/screens/storage/StorageDetailScreen.kt`（L752）
   - `app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt`（L820, L896）
   - `app/src/main/java/com/av123/video/ui/screens/channels/ChannelScreen.kt`（L197）
   - `app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesImportBanner.kt`（L466）

## 验收标准

- 点击「复制日志」后，弹窗内旁边的「关闭」按钮位置完全不动。
- 图标切换居中无偏移，快速连点无异常闪烁或状态卡死。
- 若弹窗代码有变动，自查无原生 `AlertDialog`/`Dialog` 裸调用残留。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`。
- 建议提交：`feat(ui): 统一复制按钮图标变形反馈并锁定按钮宽度`（仅本地提交，不推送）。
