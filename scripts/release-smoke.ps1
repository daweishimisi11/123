param(
    [Parameter(Position = 0)][string]$Apk,
    [string]$Serial = $env:ANDROID_SERIAL,
    [string]$Package = 'com.av123.video',
    [int]$WaitSeconds = 5,
    [switch]$SkipInstall
)

$ErrorActionPreference = 'Stop'

function Invoke-Adb {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        if ($Serial) {
            $output = & adb -s $Serial @args 2>&1
        } else {
            $output = & adb @args 2>&1
        }
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    if ($code -ne 0) {
        throw "adb $($args -join ' ') 失败：`n$($output -join "`n")"
    }
    return $output
}

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    throw '找不到 adb，请先把 Android SDK platform-tools 加入 PATH。'
}

if (-not $SkipInstall -and [string]::IsNullOrWhiteSpace($Apk)) {
    throw '未指定 -Apk；如需跳过安装直接复测已安装应用，请传 -SkipInstall。'
}

if (-not $Serial) {
    $devices = & adb devices 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "adb devices 执行失败：`n$($devices -join "`n")"
    }
    $online = @($devices | Select-String '^\S+\s+device$')
    if ($online.Count -ne 1) {
        throw '检测到 0 个或多个在线设备；请传 -Serial，或设置 ANDROID_SERIAL。'
    }
    $Serial = ($online[0].Line -split '\s+')[0]
}

if (-not $SkipInstall) {
    $apkPath = (Resolve-Path $Apk).Path
    Write-Host "安装 $apkPath ..."
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $install = & adb -s $Serial install -r $apkPath 2>&1
        $installCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    $installText = $install -join "`n"
    if ($installCode -ne 0) {
        if ($installText -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|signatures do not match') {
            throw '签名不一致，无法覆盖安装。请使用干净设备/模拟器，或先导出数据并卸载旧版（会清空应用数据）。'
        }
        throw "安装失败：`n$installText"
    }
    Write-Host $installText.Trim()
}

try {
    Invoke-Adb logcat -b all -c | Out-Null
} catch {
    Invoke-Adb logcat -c | Out-Null
}
Invoke-Adb shell am force-stop $Package | Out-Null
Invoke-Adb shell input keyevent KEYCODE_WAKEUP | Out-Null
Invoke-Adb shell wm dismiss-keyguard | Out-Null

$start = Invoke-Adb shell am start -W -n "$Package/.MainActivity"
$startText = $start -join "`n"
if ($startText -match '(?m)^Error:') {
    throw "冷启动失败：`n$startText"
}
$totalMatch = $start | Select-String 'TotalTime' | Select-Object -First 1
if (-not $totalMatch) {
    throw "冷启动未返回 TotalTime：`n$startText"
}
Write-Host "冷启动：$($totalMatch.Line.Trim())"

Start-Sleep -Seconds $WaitSeconds
$pidText = (Invoke-Adb shell pidof $Package | Out-String).Trim()
if (-not $pidText) {
    throw "应用进程未存活（$Package）"
}
Write-Host "进程：$pidText"

$remote = '/sdcard/release-smoke.xml'
$local = Join-Path $env:TEMP '123av-release-smoke.xml'
try {
    for ($attempt = 1; $attempt -le 2; $attempt++) {
        try {
            Invoke-Adb shell uiautomator dump --compressed $remote | Out-Null
            break
        } catch {
            try {
                Invoke-Adb shell uiautomator dump $remote | Out-Null
                break
            } catch {
                if ($attempt -eq 2) { throw }
                Start-Sleep -Seconds 1
            }
        }
    }
    Invoke-Adb pull $remote $local | Out-Null
} finally {
    try {
        if ($Serial) { & adb -s $Serial shell rm -f $remote *> $null }
        else { & adb shell rm -f $remote *> $null }
    } catch {
        # 清理失败不影响主流程判定
    }
}
if (-not (Test-Path $local)) {
    throw "uiautomator dump 拉取失败：$local"
}
$xml = Get-Content -Raw -Encoding UTF8 $local

$missing = @()
foreach ($marker in @('首页', '分栏', '历史', '我的')) {
    $pattern = '(?:text|content-desc)="' + [regex]::Escape($marker) + '"'
    if ($xml -notmatch $pattern) {
        $missing += $marker
    }
}
if ($missing.Count -gt 0) {
    throw "界面缺少底部导航标记：$($missing -join ', ')。可能启动失败或页面被遮挡。"
}

$crashes = Invoke-Adb logcat -d -b crash
$crashText = $crashes -join "`n"
if ($crashText -match [regex]::Escape($Package)) {
    throw "崩溃缓冲区出现 $Package：`n$crashText"
}

$versionMatch = Invoke-Adb shell dumpsys package $Package |
    Select-String 'versionName=' |
    Select-Object -First 1
$version = if ($versionMatch) { $versionMatch.Line.Trim() } else { '(未知)' }
Write-Host "版本：$version"
Write-Host 'PASS：安装、冷启动、底部导航与崩溃检查均通过。'
