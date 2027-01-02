---
name: android-ci-release
description: >-
  Run scoped or full Android Gradle verification on Windows PowerShell, verify
  repo-local git identity and push over HTTP/1.1, and cut semantic v* release
  tags without polling CI. 适用于按需本地校验（本地校验）、提交并推送到 origin（提交推送）以及创建并推送新版本标签发版（打标签发版）。
---

# Android 本地校验与发版流程

## 执行边界与分级原则

按用户意图严格区分三类任务，禁止越权自动推送或发版：

- **仅校验**：按改动范围执行第 1 节。
- **提交推送**：按改动范围选择性校验（见下表）后执行第 2 节。
- **发版打标**：仅当用户明确要求发版或打 tag 时，执行第 1 节全量校验 + 第 2 节 + 第 3 节。
- 校验失败必须先修复，禁止跳过校验提交；严禁使用 `git push --force`。

### 按改动大类选择最小必要校验（避免无效全量构建）

只跑与本次改动直接相关的最小 Gradle 任务；不要遇到非纯文档改动就习惯性带上 `assembleDebug` 或全量 `testDebugUnitTest`。

| 改动大类 | 代表范围 | 最小必要校验 |
| --- | --- | --- |
| 文档 / Skill / 规则 / 注释 | `*.md`、`docs/**`、`.agents/**`、纯注释 | **跳过 Gradle**，直接核对 `git diff` |
| 静态资源 / 图标 / 文案 | `res/drawable/**`、`res/color/**`、`res/mipmap*/**`、`res/values/**` | `.\gradlew.bat processDebugResources --console=plain`（改文案占位符或规范敏感资源时按需加 `lintDebug`） |
| `assets/` 静态文件与配置 | `app/src/main/assets/**`（如 `site-config.json`） | `.\gradlew.bat mergeDebugAssets --console=plain`（涉及解析校验时补对应 `--tests`） |
| 仅单元测试 | `app/src/test/**` | `.\gradlew.bat testDebugUnitTest --tests <改动测试类> --console=plain` |
| 纯 Kotlin 逻辑 / 解析器 / 数据层 | Model、Parser、Repository、Util、ViewModel（无 UI/资源改动） | `.\gradlew.bat testDebugUnitTest --tests <相关测试类> --console=plain`（影响公共基建时去掉 `--tests`） |
| Compose UI / 主题 / 导航 | `ui/**`、`MainActivity.kt` 等 UI 层代码 | `.\gradlew.bat compileDebugKotlin lintDebug --console=plain`（连带改了状态/纯逻辑时补对应 `--tests`） |
| `AndroidManifest.xml` / 组件声明 | `**/AndroidManifest.xml`、`<activity-alias>` | `.\gradlew.bat processDebugMainManifest processDebugResources lintDebug --console=plain` |
| `androidTest` / Room Schema | `app/src/androidTest/**`、`app/schemas/**`、Entity/DAO/Migration | `.\gradlew.bat compileDebugAndroidTestKotlin testDebugUnitTest --console=plain` |
| 构建脚本 / 依赖 / ProGuard / Release 专用代码 | `*.gradle.kts`、`libs.versions.toml`、`proguard-rules.pro`、`src/release/**` | `.\gradlew.bat lintDebug testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin compileReleaseKotlin --console=plain` |
| 发版打标 / 用户明确要求全量校验 | `v*` tag 发版前 | `.\gradlew.bat lintDebug testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin compileReleaseKotlin --console=plain`（与 `.github/workflows/ci.yml` 门禁一致） |

执行原则：
- **混合改动取并集去重**：例如同时改了 `strings.xml` + `ui/**`，只跑 `processDebugResources compileDebugKotlin lintDebug`，不自动升级为 `assembleDebug` 或全量单测。
- **仅在需要产包或影响打包时才跑 `assembleDebug`**：如修改依赖/签名/混淆/`packaging`、需要生成 APK 安装真机验证、或发版前全量校验。
- **单测优先 `--tests`**：只影响单个模块/解析器时精准跑对应测试类；涉及共享工具、数据库或跨模块契约时再跑全量 `testDebugUnitTest`。
- **注意任务依赖与范围**：涉及 `lintDebug` 时会额外触发代码分析与报告生成，纯静态图标/配色/间距微调优先只跑 `processDebugResources`（或 `compileDebugKotlin`）。

## 1. 本地校验（Windows PowerShell）

仅当需要运行 Gradle 时执行；优先复用当前环境里已有的 `JAVA_HOME` / `ANDROID_HOME`（或 `local.properties`），仅在缺失时按默认路径兜底定位 JDK 17 与 Android SDK：

```powershell
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
    $jdkDir = Get-ChildItem -Path (Join-Path $env:USERPROFILE '.jdks') -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -First 1
    if (-not $jdkDir) { throw "未配置 JAVA_HOME，且未在 $env:USERPROFILE\.jdks 找到 jdk-17*。" }
    $env:JAVA_HOME = $jdkDir.FullName
}

if (-not $env:ANDROID_HOME -and -not (Test-Path 'local.properties')) {
    $sdkDir = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
    if (-not (Test-Path $sdkDir)) { throw "未配置 ANDROID_HOME / local.properties，且未找到 $sdkDir。" }
    $env:ANDROID_HOME = $sdkDir
}

$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
# 按上表替换实际需要运行的任务列表
.\gradlew.bat testDebugUnitTest --console=plain
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
```

## 2. 提交与推送

1. **核对当前仓库局部作者身份**（仅检查 `--local`，不匹配时仅调整 `--local` 或提醒用户）：

   ```powershell
   $gitName = git config --local user.name
   $gitEmail = git config --local user.email
   if ($gitName -ne 'daweishimisi11' -or $gitEmail -ne '360553218+daweishimisi11@users.noreply.github.com') {
       throw "仓库局部作者配置不匹配（当前：$gitName <$gitEmail>），请先确认或使用 git config --local 修正。"
   }
   ```

2. **核对当前分支并按独立目的分批提交，随后强制 `HTTP/1.1` 推送**（避免 Windows 下 HTTP/2 断连及凭据弹窗挂起；若目标是将改动推往 `main` 而当前在其他分支，先确认再切换或同步）：
   - 先用 `git status --short --branch` 与 `git diff` 梳理全部改动并规划分组，严格遵守 `AGENTS.md`「提交拆分与原子性规范」。
   - 不同目的的改动（如不同功能、无关 Bug 修复、UI 微调、重构拆分、文档/规则更新）**必须拆分为多笔独立 `git commit`**，禁止 `git add -A` / `git add .` 或混装无关 scope（如 `fix(a,b,c): ...`）；优先按文件路径精确暂存，避免非必要的 `git apply --cached` 手工 hunk 分片（同一文件内低风险小微调可直接并入并在正文简述，仅当混杂需单独回滚的独立逻辑时再按 hunk 分片暂存）。
   - 有依赖关系时按「前置重构/拆分 → 数据/核心逻辑 → UI 接入 → 测试/文档」顺序提交，每笔使用单一准确的简体中文 Conventional Commits 标题并保持独立可编译/可测试。

   ```powershell
   $branch = git branch --show-current
   git status --short --branch
   git diff --stat
   # 按目的分组精确暂存并逐笔提交（示例）：
   # git add <该目的相关文件>
   # git commit -m "<type>(<scope>): <简体中文说明>"
   # 全部提交完成后再推送：
   $env:GIT_TERMINAL_PROMPT = '0'
   $env:GCM_INTERACTIVE = 'never'
   git -c http.version=HTTP/1.1 push origin $branch
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```

## 3. 打标签发版（无需轮询等待）

1. **拉取远端标签并确定版本号**：若用户已指定版本号则以其为准；未指定时按语义化版本规则结合改动幅度判断——仅含修复/微调时递增修订号（如 `v1.8.0` → `v1.8.1`），包含较多新功能、交互改版或数据库/架构升级时可递增次版本号（如 `v3.0.1-glass` → `v3.1.0-glass`），涉及重大架构变更或里程碑时可递增主版本号（如 `v2.x` → `v3.0.0-glass`）；存在歧义时优先向用户确认。`versionName` 与 `versionCode` 由 `.github/workflows/release.yml` 自动注入，**不要手动修改 `app/build.gradle.kts` 中的版本号**。

   ```powershell
   $env:GIT_TERMINAL_PROMPT = '0'
   $env:GCM_INTERACTIVE = 'never'
   git -c http.version=HTTP/1.1 fetch --tags
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   git tag --sort=-v:refname | Select-Object -First 5
   ```

2. **按 `AGENTS.md` 同步更新日志与 README**：在 `AppChangelog.kt` 的 `APP_CHANGELOG` 顶部补充对应版本的简体中文 `ChangelogEntry`，并同步更新 `README.md`（遵守公开文档中性用语规范）。
3. **执行第 1 节全量校验 + 第 2 节提交推送 `main`**，确认工作区 clean（`git status --short` 无输出）。
4. **创建并推送标签**：

   ```powershell
   $tag = 'vX.Y.Z'
   git tag $tag
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   $env:GIT_TERMINAL_PROMPT = '0'
   $env:GCM_INTERACTIVE = 'never'
   git -c http.version=HTTP/1.1 push origin $tag
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```

5. **禁止挂起等待或轮询 CI**：推送标签后即可结束任务；`.github/workflows/release.yml` 会在发布前自动执行 `lintDebug testDebugUnitTest assembleRelease` 并将结果发送到 Telegram。

## 4. 故障排查（Windows Gradle / ADB）

- **Gradle 单测退出码 5（Windows）**：常驻 Gradle Daemon 偶发触发测试执行器 `finished with non-zero exit value 5` / `管道正在被关闭`，执行 `.\gradlew.bat --stop` 或改加 `--no-daemon` 即可恢复；保存完整日志排查时用 `cmd /c "... > log 2>&1"` 避免 PowerShell 混淆 stderr。
- **Windows PowerShell 5.1 + ADB 常用技巧**：
  - `adb` 守护进程偶发重连时，命令前先执行 `adb start-server; adb wait-for-device`。
  - 截屏请使用 `adb shell screencap -p /sdcard/x.png` 后 `adb pull`，**禁止**使用 PowerShell `>` 重定向（会损坏 PNG 二进制字节）。
  - 截屏若仅约 20KB（纯黑/锁屏）先检查屏幕是否熄灭；读取 `uiautomator dump` XML 时必须加 `-Encoding UTF8`，否则中文属性乱码导致匹配不到控件坐标。
  - 快速切换深浅色复测可使用 `adb shell cmd uimode night yes` / `no`；排查 44dp 小按钮边缘伪影时可用 PowerShell `System.Drawing.Bitmap.Clone` 裁切放大特写核验。
  - 异常排查优先同时查看 `dumpsys window | Select-String mCurrentFocus` 与 `logcat -b crash -d -t 50`。
