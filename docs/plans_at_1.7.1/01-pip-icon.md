# 01 · PiP 前进/后退 10s 图标互为镜像

> **红线**：`translateY="960"` 必须留在最外层 `<group>`，镜像 group 嵌在它内部；数字 "10" 不参与镜像。

## 目标

`ic_pip_forward_10` 与 `ic_pip_replay_10` 视觉完全相同，需改为互为镜像方向（前进 = 顺时针箭头在右，后退 = 逆时针箭头在左）。

## 已确认根因

两文件的 `<path android:pathData>` **字符串完全相同**，唯一差异是两个 `<path>` 元素的**书写顺序相反**：

| 文件 | 第一个 path | 第二个 path |
| --- | --- | --- |
| `ic_pip_forward_10.xml` | 圆弧+箭头（`M339.5,-108.5q…`） | 数字 "10"（`M360,-500h-30…`） |
| `ic_pip_replay_10.xml` | 数字 "10"（`M360,-500h-30…`） | 圆弧+箭头（`M339.5,-108.5q…`） |

即 `forward` 是从 `replay` 复制后**调换元素顺序**得来，从未做水平镜像。这解释了"图标一样"。

## 涉及文件（仅 2 个，无代码依赖）

- `app/src/main/res/drawable/ic_pip_forward_10.xml`
- `app/src/main/res/drawable/ic_pip_replay_10.xml`

调用方（**不需要改**，仅供核对）：
- `app/src/main/java/com/av123/video/ui/components/player/PlayerControlComponents.kt`（PiP 前后 10s 按钮的 `painterResource`）
- `app/src/main/java/com/av123/video/MainActivity.kt:137` `buildPipActions()`（RemoteAction 图标）

## 修改要点

两个文件当前都是**单个 `<path>` 承载「箭头 + 数字」两段子路径**，必须先拆成两个 `<path>`，否则镜像会把数字 "10" 一起镜像成反字。

目标结构（两个文件同构）：

```xml
<vector android:width="24dp" android:height="24dp"
    android:viewportWidth="960" android:viewportHeight="960">
    <group android:translateY="960">
        <!-- 箭头段：forward 需水平镜像，replay 保持原样 -->
        <group android:pivotX="480" android:scaleX="-1">
            <path android:fillColor="#FFFFFFFF"
                android:pathData="M339.5,-108.5q…（圆弧+箭头整段，到 Z 结束）" />
        </group>
        <!-- 数字段：两个文件都不镜像 -->
        <path android:fillColor="#FFFFFFFF"
            android:pathData="M360,-500h-30…（数字 10 整段，到 Z 结束）" />
    </group>
</vector>
```

拆分段边界：以第二个 `M` 命令为界。
- 圆弧段 = `M339.5,-108.5` 到该段末尾 `Z`
- 数字段 = `M360,-500` 到末尾 `Z`

`pivotX="480"` 取 viewport 宽度 960 的中线，`translateY="960"` 是既有的 Y 轴平移（pathData 用负 Y 坐标），**必须保留在最外层 group**，镜像 group 嵌在它内部。

镜像后箭头方向会从"逆时针回到起点"变成"顺时针前进"，与数字 "10" 组合即为"前进 10 秒"。若镜像后箭头位置偏左导致与数字重叠，改为 `android:scaleX="-1"` + `android:translateX="960"`（等价于绕 480 翻转），不要改 pivot 以外的数值。

## 验收

无单元测试可覆盖矢量图语义，采用**视觉验收**：

1. 构建后进入任意视频 → 全屏 → 呼出控制条 → 截图对比两个按钮。
2. 断言标准：两图标箭头方向相反；两个图标中的数字 "10" 均为正向可读；箭头与数字不重叠。
3. 进入 PiP 后长按 PiP 窗口，确认 RemoteAction 的 forward 图标同样已镜像（`MainActivity.buildPipActions` 复用同一 drawable）。

## 风险

- 极低。纯资源文件，无代码路径变化。
- 唯一注意点：不要改动 `viewportWidth/Height` 与 `translateY`，否则会整体位移。

## 前置依赖

无。可与任意包并行。
