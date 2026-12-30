param(
    [string]$Serial = $env:ANDROID_SERIAL,
    [string]$Package = 'com.av123.video.glass.benchmark',
    [string[]]$Modes = @('ULTRA', 'STANDARD', 'NONE'),
    [string[]]$Scenarios = @('home_scroll', 'site_swipe', 'chrome_interact', 'combined'),
    [int]$Runs = 3,
    [string]$Label = 'verify',
    [string]$OutputDir = (Join-Path $env:TEMP 'glass-gfx-bench'),
    [switch]$SwitchToDark,
    [switch]$RestoreTheme,
    [switch]$SkipWarmup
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

function Get-DeviceSerial {
    if ($Serial) { return $Serial }
    $devices = & adb devices 2>&1
    $online = @($devices | Select-String '^\S+\s+device$')
    if ($online.Count -ne 1) {
        throw '检测到 0 个或多个在线设备；请传 -Serial 或设置 ANDROID_SERIAL。'
    }
    return ($online[0].Line -split '\s+')[0]
}

function Get-DeviceSize {
    $raw = (Invoke-Adb shell wm size) -join ' '
    if ($raw -match '(\d+)x(\d+)') {
        return @{ Width = [int]$Matches[1]; Height = [int]$Matches[2] }
    }
    throw "无法解析屏幕尺寸：$raw"
}

function Dump-UiXml([string]$LocalPath) {
    $remote = '/sdcard/glass_bench_ui.xml'
    Invoke-Adb shell uiautomator dump $remote | Out-Null
    Invoke-Adb pull $remote $LocalPath | Out-Null
    Invoke-Adb shell rm $remote | Out-Null
    return [xml](Get-Content -Raw -Encoding UTF8 $LocalPath)
}

function Get-NodeCenter($Xml, [string]$Text, [string]$ContentDesc) {
    $xpath = if ($Text) {
        "//node[@text='$Text']"
    } else {
        "//node[@content-desc='$ContentDesc']"
    }
    $node = $Xml.SelectSingleNode($xpath)
    if (-not $node) { return $null }
    if ($node.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
        return @{
            X = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
            Y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
        }
    }
    return $null
}

function Tap-Xy([int]$X, [int]$Y, [int]$SleepMs = 600) {
    Invoke-Adb shell input tap $X $Y | Out-Null
    if ($SleepMs -gt 0) { Start-Sleep -Milliseconds $SleepMs }
}

function Swipe-Xy([int]$X1, [int]$Y1, [int]$X2, [int]$Y2, [int]$DurationMs = 280, [int]$SleepMs = 800) {
    Invoke-Adb shell input swipe $X1 $Y1 $X2 $Y2 $DurationMs | Out-Null
    if ($SleepMs -gt 0) { Start-Sleep -Milliseconds $SleepMs }
}

function Get-ModeLabel([string]$Mode) {
    switch ($Mode.ToUpperInvariant()) {
        'ULTRA' { return '极致' }
        'STANDARD' { return '标准' }
        'NONE' { return '关闭' }
        default { throw "未知液态玻璃档位：$Mode" }
    }
}

function Ensure-OnHome($Coords) {
    # 从可能停留的二级页退回一级页，再切回首页
    Invoke-Adb shell am start -W -n "$Package/com.av123.video.MainActivity" | Out-Null
    Start-Sleep -Milliseconds 400
    Tap-Xy $Coords.HomeTab.X $Coords.HomeTab.Y 500
}

function Set-GlassModeViaUi([string]$Mode, $Coords, [string]$TmpXml) {
    $label = Get-ModeLabel $Mode
    Ensure-OnHome $Coords
    Tap-Xy $Coords.ProfileTab.X $Coords.ProfileTab.Y 650

    $xml = Dump-UiXml $TmpXml
    $settingsBtn = Get-NodeCenter $xml $null '设置'
    if (-not $settingsBtn) { throw '未在「我的」页找到设置按钮' }
    Tap-Xy $settingsBtn.X $settingsBtn.Y 650

    $xml = Dump-UiXml $TmpXml
    $appearItem = Get-NodeCenter $xml '外观与交互' $null
    if (-not $appearItem) { throw '未在「设置」页找到外观与交互入口' }
    Tap-Xy $appearItem.X $appearItem.Y 650

    $xml = Dump-UiXml $TmpXml
    $modeBtn = Get-NodeCenter $xml $label $null
    if (-not $modeBtn) { throw "未在「外观与交互」页找到档位按钮：$label" }
    Tap-Xy $modeBtn.X $modeBtn.Y 350

    # 确认选项卡动画为「滑动」
    $slideBtn = Get-NodeCenter $xml '滑动' $null
    if ($slideBtn) { Tap-Xy $slideBtn.X $slideBtn.Y 250 }

    # 返回两次回到我的页，再切回首页
    Invoke-Adb shell input keyevent KEYCODE_BACK | Out-Null
    Start-Sleep -Milliseconds 450
    Invoke-Adb shell input keyevent KEYCODE_BACK | Out-Null
    Start-Sleep -Milliseconds 450
    Tap-Xy $Coords.HomeTab.X $Coords.HomeTab.Y 700
}

function Scroll-HomeToTop($Size) {
    $cx = [int]($Size.Width * 0.5)
    $yTop = [int]($Size.Height * 0.34)
    $yBot = [int]($Size.Height * 0.78)
    for ($i = 0; $i -lt 3; $i++) {
        Swipe-Xy $cx $yTop $cx $yBot 180 260
    }
    Start-Sleep -Milliseconds 800
}

function Invoke-Scenario([string]$Scenario, $Size, $Coords) {
    $cx = [int]($Size.Width * 0.5)
    $yTop = [int]($Size.Height * 0.25)
    $yBot = [int]($Size.Height * 0.77)
    $xRight = [int]($Size.Width * 0.84)
    $xLeft = [int]($Size.Width * 0.16)
    $yMid = [int]($Size.Height * 0.56)

    switch ($Scenario) {
        'home_scroll' {
            Swipe-Xy $cx $yBot $cx $yTop 280 900
            Swipe-Xy $cx $yBot $cx $yTop 280 900
            Swipe-Xy $cx $yBot $cx $yTop 280 900
        }
        'site_swipe' {
            # 123 -> LTX -> Guru -> LTX -> 123
            Swipe-Xy $xRight $yMid $xLeft $yMid 280 750
            Swipe-Xy $xRight $yMid $xLeft $yMid 280 750
            Swipe-Xy $xLeft $yMid $xRight $yMid 280 750
            Swipe-Xy $xLeft $yMid $xRight $yMid 280 750
        }
        'chrome_interact' {
            Tap-Xy $Coords.FollowedTab.X $Coords.FollowedTab.Y 850
            Tap-Xy $Coords.HomeTab.X $Coords.HomeTab.Y 850
            Tap-Xy $Coords.ProfileTab.X $Coords.ProfileTab.Y 850
            Tap-Xy $Coords.HomeTab.X $Coords.HomeTab.Y 850
            Tap-Xy $Coords.SearchBtn.X $Coords.SearchBtn.Y 750
            # 搜索页点击返回图标可一次关闭输入法并退出到首页
            Tap-Xy $Coords.BackBtn.X $Coords.BackBtn.Y 700
            Tap-Xy $Coords.ChannelsBtn.X $Coords.ChannelsBtn.Y 750
            Tap-Xy $Coords.BackBtn.X $Coords.BackBtn.Y 700
        }
        'combined' {
            # 对齐历史 debug 综合脚本：3 次长滑 + 搜索开合 + 首页↔我的往返
            Swipe-Xy $cx $yBot $cx $yTop 280 900
            Swipe-Xy $cx $yBot $cx $yTop 280 900
            Swipe-Xy $cx $yBot $cx $yTop 280 900
            Tap-Xy $Coords.SearchBtn.X $Coords.SearchBtn.Y 700
            Tap-Xy $Coords.BackBtn.X $Coords.BackBtn.Y 650
            Tap-Xy $Coords.ProfileTab.X $Coords.ProfileTab.Y 850
            Tap-Xy $Coords.HomeTab.X $Coords.HomeTab.Y 850
        }
        default {
            throw "未知场景：$Scenario"
        }
    }
}

function Parse-GfxInfo([string]$RawText) {
    $result = [ordered]@{
        TotalFrames = 0
        JankyFrames = 0
        JankyPct = 0.0
        LegacyJankyPct = 0.0
        P50 = 0
        P90 = 0
        P95 = 0
        P99 = 0
        MissedVsync = 0
        SlowUiThread = 0
        SlowDraw = 0
        GpuP50 = 0
        GpuP90 = 0
        GpuP95 = 0
        GpuP99 = 0
    }
    if ($RawText -match 'Total frames rendered:\s*(\d+)') { $result.TotalFrames = [int]$Matches[1] }
    if ($RawText -match '(?m)^Janky frames:\s*(\d+)\s*\(([0-9.]+)%\)') {
        $result.JankyFrames = [int]$Matches[1]
        $result.JankyPct = [double]$Matches[2]
    }
    if ($RawText -match '(?m)^Janky frames \(legacy\):\s*\d+\s*\(([0-9.]+)%\)') {
        $result.LegacyJankyPct = [double]$Matches[1]
    }
    if ($RawText -match '(?m)^50th percentile:\s*(\d+)ms') { $result.P50 = [int]$Matches[1] }
    if ($RawText -match '(?m)^90th percentile:\s*(\d+)ms') { $result.P90 = [int]$Matches[1] }
    if ($RawText -match '(?m)^95th percentile:\s*(\d+)ms') { $result.P95 = [int]$Matches[1] }
    if ($RawText -match '(?m)^99th percentile:\s*(\d+)ms') { $result.P99 = [int]$Matches[1] }
    if ($RawText -match 'Number Missed Vsync:\s*(\d+)') { $result.MissedVsync = [int]$Matches[1] }
    if ($RawText -match 'Number Slow UI thread:\s*(\d+)') { $result.SlowUiThread = [int]$Matches[1] }
    if ($RawText -match 'Number Slow issue draw commands:\s*(\d+)') { $result.SlowDraw = [int]$Matches[1] }
    if ($RawText -match '(?m)^50th gpu percentile:\s*(\d+)ms') { $result.GpuP50 = [int]$Matches[1] }
    if ($RawText -match '(?m)^90th gpu percentile:\s*(\d+)ms') { $result.GpuP90 = [int]$Matches[1] }
    if ($RawText -match '(?m)^95th gpu percentile:\s*(\d+)ms') { $result.GpuP95 = [int]$Matches[1] }
    if ($RawText -match '(?m)^99th gpu percentile:\s*(\d+)ms') { $result.GpuP99 = [int]$Matches[1] }
    return [pscustomobject]$result
}

function Get-BatterySnapshot {
    $raw = (Invoke-Adb shell dumpsys battery) -join "`n"
    $level = if ($raw -match 'level:\s*(\d+)') { $Matches[1] } else { '?' }
    $temp = if ($raw -match 'temperature:\s*(\d+)') { [math]::Round([int]$Matches[1] / 10.0, 1) } else { '?' }
    return "level=${level}% temp=${temp}C"
}

function Get-DexoptStatus {
    $raw = (Invoke-Adb shell dumpsys package $Package) -join "`n"
    if ($raw -match 'arm64:\s*(\[status=[^\]]+\]\s*\[reason=[^\]]+\])') {
        return $Matches[1]
    }
    return 'unknown'
}

function Get-Median([double[]]$Values) {
    $sorted = @($Values | Sort-Object)
    $n = $sorted.Count
    if ($n -eq 0) { return 0 }
    if ($n % 2 -eq 1) { return $sorted[[int][math]::Floor($n / 2)] }
    return ($sorted[$n / 2 - 1] + $sorted[$n / 2]) / 2.0
}

$Serial = Get-DeviceSerial
New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
$tmpXml = Join-Path $OutputDir 'ui_tmp.xml'
$csvPath = Join-Path $OutputDir "results_${Label}.csv"

$origNight = ((Invoke-Adb shell cmd uimode night) -join ' ').Trim()
Write-Host "Device=$Serial Package=$Package Label=$Label InitialNight='$origNight'"
Write-Host "Start: $(Get-BatterySnapshot) Dexopt=$(Get-DexoptStatus)"

$size = Get-DeviceSize
try {
    if ($SwitchToDark) {
        Invoke-Adb shell cmd uimode night yes | Out-Null
        Start-Sleep -Milliseconds 600
    }

    Invoke-Adb shell input keyevent KEYCODE_WAKEUP | Out-Null
    Invoke-Adb shell wm dismiss-keyguard | Out-Null
    Invoke-Adb shell am start -W -n "$Package/com.av123.video.MainActivity" | Out-Null
    Start-Sleep -Seconds 2

    # 采集首页顶/底栏控件坐标
    $homeXml = Dump-UiXml $tmpXml
    $coords = @{
        HomeTab     = Get-NodeCenter $homeXml $null '首页'
        FollowedTab = Get-NodeCenter $homeXml $null '关注'
        ProfileTab  = Get-NodeCenter $homeXml $null '我的'
        SearchBtn   = Get-NodeCenter $homeXml $null '搜索'
        ChannelsBtn = Get-NodeCenter $homeXml $null '分栏'
        Site123     = Get-NodeCenter $homeXml $null '123'
    }
    foreach ($k in $coords.Keys) {
        if (-not $coords[$k]) {
            throw "未在首页找到关键控件：$k（请确认应用当前位于首页并已加载）"
        }
    }
    # 顶栏返回按钮与搜索/分栏同高，位于左侧边距对称位置
    $coords.BackBtn = @{ X = [int]($size.Width - $coords.ChannelsBtn.X); Y = $coords.SearchBtn.Y }

    if (-not $SkipWarmup) {
        Write-Host '预热滚动 1 次...'
        Scroll-HomeToTop $size
        Invoke-Scenario 'home_scroll' $size $coords
        Scroll-HomeToTop $size
    }

    $rows = New-Object System.Collections.Generic.List[object]

    # 轮换三档顺序以抵消温升与时序偏差
    for ($r = 1; $r -le $Runs; $r++) {
        $order = switch (($r - 1) % 3) {
            0 { $Modes }
            1 { @($Modes | Select-Object -Index (($Modes.Count - 1)..0)) }
            2 { if ($Modes.Count -ge 3) { @($Modes[1], $Modes[2], $Modes[0]) } else { $Modes } }
        }
        foreach ($mode in $order) {
            Write-Host "`n=== Run $r / Mode $mode ($Label) | $(Get-BatterySnapshot) ==="
            Set-GlassModeViaUi $mode $coords $tmpXml
            # 确保位于首页顶部且处于 123 站
            Tap-Xy $coords.Site123.X $coords.Site123.Y 450
            Scroll-HomeToTop $size

            foreach ($sc in $Scenarios) {
                if ($sc -eq 'home_scroll' -or $sc -eq 'combined') {
                    Scroll-HomeToTop $size
                }
                if ($sc -eq 'site_swipe') {
                    Tap-Xy $coords.Site123.X $coords.Site123.Y 400
                    Scroll-HomeToTop $size
                }
                Invoke-Adb shell dumpsys gfxinfo $Package reset | Out-Null
                Invoke-Scenario $sc $size $coords
                $rawLines = Invoke-Adb shell dumpsys gfxinfo $Package
                $rawText = $rawLines -join "`n"
                $rawFile = Join-Path $OutputDir "${Label}_${mode}_${sc}_r${r}.txt"
                Set-Content -Path $rawFile -Value $rawText -Encoding UTF8

                $m = Parse-GfxInfo $rawText
                $row = [pscustomobject]@{
                    Label       = $Label
                    Run         = $r
                    Mode        = $mode
                    Scenario    = $sc
                    TotalFrames = $m.TotalFrames
                    JankyFrames = $m.JankyFrames
                    JankyPct    = $m.JankyPct
                    LegacyPct   = $m.LegacyJankyPct
                    P50         = $m.P50
                    P90         = $m.P90
                    P95         = $m.P95
                    P99         = $m.P99
                    MissedVsync = $m.MissedVsync
                    SlowUi      = $m.SlowUiThread
                    SlowDraw    = $m.SlowDraw
                    GpuP50      = $m.GpuP50
                    GpuP90      = $m.GpuP90
                    GpuP95      = $m.GpuP95
                    GpuP99      = $m.GpuP99
                }
                $rows.Add($row)
                Write-Host ("  {0,-16} frames={1,4} jank={2,3} ({3,5:F2}%) p50={4,2}ms p95={5,2}ms p99={6,3}ms gpu50={7} gpu95={8} miss={9}" -f `
                    $sc, $m.TotalFrames, $m.JankyFrames, $m.JankyPct, $m.P50, $m.P95, $m.P99, $m.GpuP50, $m.GpuP95, $m.MissedVsync)

                if ($sc -eq 'combined') {
                    Tap-Xy $coords.HomeTab.X $coords.HomeTab.Y 400
                }
            }
        }
    }

    $rows | Export-Csv -Path $csvPath -NoTypeInformation -Encoding UTF8
    Write-Host "`n原始 CSV 已保存：$csvPath"
    Write-Host "`n=== 汇总（各轮指标中位数，以及 min–max） ==="
    foreach ($sc in $Scenarios) {
        Write-Host "`n[$sc]"
        foreach ($mode in $Modes) {
            $sub = @($rows | Where-Object { $_.Scenario -eq $sc -and $_.Mode -eq $mode })
            if ($sub.Count -eq 0) { continue }
            $medFrames = Get-Median ($sub | ForEach-Object { [double]$_.TotalFrames })
            $medJank   = Get-Median ($sub | ForEach-Object { [double]$_.JankyPct })
            $minJank   = ($sub | Measure-Object -Property JankyPct -Minimum).Minimum
            $maxJank   = ($sub | Measure-Object -Property JankyPct -Maximum).Maximum
            $medP50    = Get-Median ($sub | ForEach-Object { [double]$_.P50 })
            $medP95    = Get-Median ($sub | ForEach-Object { [double]$_.P95 })
            $medP99    = Get-Median ($sub | ForEach-Object { [double]$_.P99 })
            $medGpu95  = Get-Median ($sub | ForEach-Object { [double]$_.GpuP95 })
            $medMiss   = Get-Median ($sub | ForEach-Object { [double]$_.MissedVsync })
            Write-Host ("  {0,-8} frames={1,5:F1} jank={2,5:F2}% ({3:F2}–{4:F2}%) p50={5:F1}ms p95={6:F1}ms p99={7:F1}ms gpu95={8:F1}ms miss={9:F1}" -f `
                $mode, $medFrames, $medJank, $minJank, $maxJank, $medP50, $medP95, $medP99, $medGpu95, $medMiss)
        }
    }
    Write-Host "`nEnd: $(Get-BatterySnapshot) Dexopt=$(Get-DexoptStatus)"
} finally {
    if ($RestoreTheme -and $origNight -match 'yes|no') {
        $target = if ($origNight -match 'yes') { 'yes' } else { 'no' }
        Invoke-Adb shell cmd uimode night $target | Out-Null
    }
    if (Test-Path $tmpXml) { Remove-Item -Force $tmpXml -ErrorAction SilentlyContinue }
}
