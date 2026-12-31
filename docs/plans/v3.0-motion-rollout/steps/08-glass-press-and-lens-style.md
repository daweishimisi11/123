# 第 08 步（P1）：玻璃按钮按压微细节与选站透镜样式收口

> 前置依赖：[第 01 步](01-motion-tokens.md)。请先阅读上级 [README.md](../README.md) 的全局硬约束与 `haze-glass-guide` 规范。

## 视觉与手感变化

- **顶栏玻璃圆按钮与胶囊按钮**：
  - 现在：按下时是均匀放大 `1.06×` + 轻微平移，已经跟手，但缺少沿手指偏移方向的一点“软弹感”与微弱按压高光。
  - 改完：按压方向略有偏移时，按钮会呈现极克制的方向性拉伸与柔和按压高光（**仅在按下/拖动瞬间绘制**，静止态依然保持深色 OLED 无白边、无切点伪影）。
- **首页/搜索页 `[123 | LTX]` 选站胶囊**：
  - 将内联自建的抬起透镜样式收口回 `GlassStyles.kt` 统一样式工厂，**观感参数完全保持（不削弱 `ULTRA` 档）**，后续调参更集中。

## 改动范围

1. `app/src/main/java/com/av123/video/ui/theme/GlassStyles.kt`
   - 新增命名工厂（如 `switcherLensStyle()`），收纳 `SiteSwitcherPill.kt` 原 L202-L238 的 `liftedLensStyle` 光学参数并保持 `remember(...)` 缓存。
   - 顺手核查小尺寸胶囊（`switcherPillStyle` / `buttonStyle`）的 `refractionHeightFraction` 是否只作用于边缘带、不糊中心小字（未经确认不得削弱 `ULTRA` 观感）。
2. `app/src/main/java/com/av123/video/ui/components/SiteSwitcherPill.kt`（L202-L238）
   - 改为调用 `GlassStyles.switcherLensStyle(...)`，移除内联 `GlassStyle.clear.material3(...)`。
3. `app/src/main/java/com/av123/video/ui/components/ElasticPress.kt`
   - 保持 `PointerEventPass.Initial` 只读监听、不消费任何事件的契约。
   - 在 `graphicsLayer` 阶段增加极轻微、可限幅的方向性拉伸（`scaleX`/`scaleY` 随偏移微差变化，幅度克制）与按压态可选径向微高光（默认仅按下期间绘制，静止态零额外绘制开销）。

## 验收标准

- 深浅色模式真机复核（`adb shell cmd uimode night yes` / `no`）：44dp 圆形玻璃按钮 12/3/6/9 点无白线切点伪影。
- 选站胶囊在 `ULTRA` / `STANDARD` / `NONE` 三档下视觉与改造前一致，小字清晰锐利。
- 顶栏按钮点击、长按、下拉菜单触发均不受 `elasticPress` 干扰。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`。
- 建议提交：`refactor(glass): 收口选站透镜样式并增强玻璃按压方向性弹性`（仅本地提交，不推送）。
