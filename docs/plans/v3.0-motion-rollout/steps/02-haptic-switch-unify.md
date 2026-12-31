# 第 02 步（P0）：遗漏开关触感反馈统一

> 前置依赖：无。请先阅读上级 [README.md](../README.md) 的全局硬约束。

## 视觉与手感变化

- **播放器设置抽屉、播放设置子面板、存储管理页（「仅 Wi-Fi 下载」等）**：
  - 现在：上述 3 处直接使用原生开关，拨动时只有颜色变化，缺少轻震确认（与主设置页手感割裂）。
  - 改完：全 App 所有开关拨动时都有统一的克制轻震确认；在「设置 → 触感反馈」关闭总开关后，这 3 处同样静音不震。

## 改动范围

1. `app/src/main/java/com/av123/video/ui/screens/settings/SettingsComponents.kt`（L148-L165）
   - 将 `HapticSwitch` 保持最小改动（按需补可选 `modifier` / `colors` 默认参数或调整为跨包可复用）。
2. 替换以下 3 处裸 `Switch(...)` 为 `HapticSwitch(...)`：
   - `app/src/main/java/com/av123/video/ui/components/player/PlayerSettingsSheet.kt`（L136）
   - `app/src/main/java/com/av123/video/ui/screens/settings/SettingsPlaybackSheets.kt`（L386）
   - `app/src/main/java/com/av123/video/ui/screens/storage/StorageScreen.kt`（L681）
3. 保留原有全部外观、无障碍与 `enabled` 参数。

## 验收标准

- `git grep -n -E "(^|[^A-Za-z0-9_])Switch\(" app/src/main/java/com/av123/video/ui` 仅剩 `HapticSwitch` 实现本身。
- 关闭全局触感反馈时，上述 3 处拨动无震动；开启时均有轻反馈。
- 不改变任何业务状态持久化逻辑。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`。
- 建议提交：`refactor(ui): 统一剩余开关为 HapticSwitch 以对齐触感反馈`（仅本地提交，不推送）。
