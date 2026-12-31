# 第 07 步（P1）：站内浮层优雅收起与异步按钮等待态

> 前置依赖：[第 01 步](01-motion-tokens.md)、[第 04 步](04-copy-action-button.md)。请先阅读上级 [README.md](../README.md) 的全局硬约束。

## 视觉与手感变化

- **站内悬浮层关闭时**：
  - 现在：部分通过 `InWindowOverlayHost` 承载的浮层在关闭时直接从界面移除，感觉“凭空消失”。
  - 改完：关闭时先做一段极短（约 `140~160ms`）的轻缩淡出收起动画，再彻底移除；同时**锁屏触发时仍立刻遮挡**，绝不因退场动画延迟泄露隐私画面。
- **「检查更新」等异步操作按钮**：
  - 现在：关于页点击「检查更新」时，按钮仅禁用并换文案，缺少统一的「空闲 → 居中转圈等待 → 成功打勾 / 失败提示」连续变形。
  - 改完：按钮宽度稳定不跳，等待期间转圈图标稳稳居中并防连点；请求结束后平滑切换成对勾或重试提示。

## 改动范围

1. `app/src/main/java/com/av123/video/ui/components/InWindowOverlayHost.kt`（L208 附近 `entries.removeAt(index)`）
   - 先理清 `entries`、`zIndex` 栈与 `LocalAppLockState` 联动。
   - 若引入退出态（如仅动画绘制 `alpha`/`scale`，或在短退场期间保持只读不可点击），确保：
     - 退场时不可再响应点击或阻挡下层手势；
     - `AppLockGate` 锁定时立即跳过/终止退场并直接覆盖锁屏；
     - 禁止新增原生 `Dialog` / `Popup` 裸调用。
2. **新增** `app/src/main/java/com/av123/video/ui/components/AsyncActionButton.kt`
   - 支持 `Idle | Loading | Success | Error` 四态，固定最小宽度与高度，图标居中 `AnimatedContent` 切换（缩放 + 透明度），Loading 态防重复点击。
   - 先在低风险入口试点：
     - `app/src/main/java/com/av123/video/ui/screens/about/AboutScreen.kt`（L92-L133、L317-L372「检查更新」按钮）。
   - 后续如效果良好再按需推广至备份导出/导入等入口，不在本步大面积改动业务状态机。

## 验收标准

- 浮层关闭柔顺自然，连续快速开关不残留幽灵遮罩、不阻塞下层点击。
- **安全必测**：浮层打开或退场期间锁定应用，锁屏窗口立即完整覆盖无穿透。
- 检查更新按钮等待/成功/失败状态过渡平稳、图标居中、防连点生效。
- 弹窗自查命令：`git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`（仅 `AppLockGate.kt` 与 `AppModalOverlays.kt` 允许）。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`。
- 建议提交：`feat(ui): 补充站内浮层退场过渡并试点异步操作按钮状态机`（仅本地提交，不推送）。
