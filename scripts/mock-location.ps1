<#
.SYNOPSIS
在已授权 USB 调试的手机上查询定点的模拟位置权限或系统定位事件。默认只读。
.EXAMPLE
./mock-location.ps1
.EXAMPLE
./mock-location.ps1 -Action Timeline
.EXAMPLE
./mock-location.ps1 -Action Timeline -IncludeDeliveries
.EXAMPLE
./mock-location.ps1 -Action Allow
.EXAMPLE
./mock-location.ps1 -Action Revoke -WhatIf
#>
[CmdletBinding(SupportsShouldProcess)]
param(
    [ValidateSet('Check','Allow','Revoke','Timeline')][string]$Action = 'Check',
    [string]$Serial,
    [ValidateRange(0,21474)][int]$UserId,
    [string]$AdbPath,
    [switch]$IncludeDeliveries
)

$ErrorActionPreference = 'Stop'
$packageName = 'com.nirlvy.locationlab'
$operation = 'android:mock_location'
if (-not $AdbPath) {
    $local = Join-Path (Split-Path -Parent $PSScriptRoot) '.tools/android/sdk/platform-tools/adb.exe'
    if (Test-Path -LiteralPath $local -PathType Leaf) {
        $AdbPath = $local
    } else {
        $found = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue
        if (-not $found) { throw '找不到 adb。请安装 Android SDK Platform-Tools 并将 adb 加入 PATH，或用 -AdbPath 指定文件。' }
        $AdbPath = $found.Source
    }
}
$AdbPath = (Resolve-Path -LiteralPath $AdbPath).Path

function Invoke-DingDianAdb([string[]]$Arguments) {
    $response = & $AdbPath @Arguments 2>&1
    $status = $LASTEXITCODE
    $content = ($response | Out-String).Trim()
    if ($status -ne 0 -or $content -match '(?im)^(error:|exception|java\.lang\.SecurityException|permission denial|unknown command)') {
        throw "ADB 执行失败。请检查 USB 授权和系统限制。$content"
    }
    return $content
}

$attached = @(foreach ($line in (Invoke-DingDianAdb @('devices')) -split '\r?\n') {
    if ($line -match '^(\S+)\s+device\s*$') { $Matches[1] }
})
if (-not $attached.Count) { throw '没有已授权的设备。请打开 USB 调试、连接手机并在手机上允许这台电脑。' }
if ($Serial) {
    if ($attached -cnotcontains $Serial) { throw '指定的设备未连接或未授权。' }
} elseif ($attached.Count -eq 1) {
    $Serial = $attached[0]
} else {
    throw '连接了多台设备。请先用 adb devices 查看设备号，再加 -Serial 选择一台。'
}
$deviceShell = @('-s', $Serial, 'shell')
if (-not $PSBoundParameters.ContainsKey('UserId')) {
    $current = Invoke-DingDianAdb ($deviceShell + @('am','get-current-user'))
    if ($current -notmatch '^\d{1,5}$') { throw '无法判断当前 Android 用户。请用 -UserId 指定应用所在用户。' }
    $UserId = [int]$current
}
$userArgs = @('--user', "$UserId")
$packages = Invoke-DingDianAdb ($deviceShell + @('pm','list','packages') + $userArgs + @($packageName))
if (($packages -split '\r?\n') -notcontains "package:$packageName") {
    throw "Android 用户 $UserId 下没有定点主程序。请核对安装和用户。"
}

# The system and the vendor can log in separate sections. Use the last pair
# of GPS markers as a device-wide time window, not proof of which app set it.
function Get-DingDianTimeline {
    try {
        $dump = Invoke-DingDianAdb ($deviceShell + @('dumpsys','location'))
    } catch {
        throw '无法读取系统定位事件。请检查设备连接和系统限制。'
    }
    $apps = @{
        'com.nirlvy.locationlab' = '定点'
        'dev.nirlvy.locationlab.probe' = '旧版接收端'
        'com.autonavi.minimap' = '高德'
        'com.baidu.BaiduMap' = '百度'
        'com.tencent.map' = '腾讯'
        'com.tencent.mobileqq' = 'QQ'
    }
    $events = @{
        'delivery' = '位置送达'
        '+registration' = '订阅'
        '-registration' = '取消订阅'
        'foreground' = '进入前台'
        'background' = '进入后台'
        'FROZEN' = '冻结'
        'FREEZE_SUCCEEDED' = '冻结'
        'UNFREEZING' = '解冻中'
    }
    $start = $end = $null
    $clients = @(foreach ($line in ($dump -split '\r?\n')) {
        if ($line -cnotmatch '^\s*(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}): (.+)$') { continue }
        $time = $Matches[1]
        $body = $Matches[2]
        if ($body -cmatch '^gps provider (added|removed) mock provider\b') {
            if ($Matches[1] -eq 'added') {
                $start = $time
                $end = $null
            } elseif ($start -and -not $end) { $end = $time }
            continue
        }
        if ($body -cmatch '^(gps|network|fused|passive) provider ([+-]registration|client) (\d{1,10})/([\w.]+)(?:/|\[| |$)') {
            $source = $Matches[1]
            $eventName = $Matches[2]
            $uid = [long]$Matches[3]
            $pkg = $Matches[4]
            if ($eventName -eq 'client') {
                if ($body -cnotmatch ' -> (foreground|background)\s*$') { continue }
                $eventName = $Matches[1]
            }
        } elseif ($IncludeDeliveries -and $body -cmatch '^(gps|network|fused|passive) provider delivered location\[[1-9]\d*\] to (\d{1,10})/([\w.]+)(?:/|\[| |$)') {
            # A delivery is a system log event, not confirmation that a client used the fix.
            $source = $Matches[1]
            $eventName = 'delivery'
            $uid = [long]$Matches[2]
            $pkg = $Matches[3]
        } elseif ($body -cmatch '^Uid: (\d{1,10}), Pkg: ([\w.]+), Freeze: (?:true|false), Result: .*?\bstate=(FROZEN|FREEZE_SUCCEEDED|UNFREEZING)\b') {
            $uid = [long]$Matches[1]
            $pkg = $Matches[2]
            $eventName = $Matches[3]
            $source = '系统'
        } else { continue }
        if ([Math]::Floor($uid / 100000) -ne $UserId -or $apps.Keys -cnotcontains $pkg) { continue }
        [pscustomobject]@{ Time=$time; App=$apps[$pkg]; Source=$source; Event=$events[$eventName] }
    })
    if (-not $start -or -not $end -or ($end -lt $start -and -not ($start.StartsWith('12-31') -and $end.StartsWith('01-01')))) {
        throw '最近的 GPS 模拟区间不完整。请在停止模拟后尽快查询。系统也可能已清理记录或不提供这类事件。'
    }
    # Some devices retain display transitions in wall time. Other clocks
    # cannot be safely correlated with the location log, so omit them.
    try {
        $history = Invoke-DingDianAdb ($deviceShell + @("dumpsys batterystats --history | grep -E ' [+-]screen( |$)'"))
        $clients += @(foreach ($line in ($history -split '\r?\n')) {
            if ($line -cmatch '^\s*(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+\d+\s+(?:\S+\s+)*?([+-])screen(?:\s|$)') {
                $display = if ($Matches[2] -eq '+') { '亮屏' } else { '熄屏' }
                [pscustomobject]@{ Time=$Matches[1]; App='系统'; Source='屏幕'; Event=$display }
            }
        })
    } catch {
        Write-Verbose '系统未提供可匹配的屏幕记录，仍显示定位事件。'
    }
    [pscustomobject]@{ Time=$start; App='系统'; Source='gps'; Event='开始模拟' }
    if ($end -ge $start) {
        $clients | Where-Object { $_.Time -ge $start -and $_.Time -le $end } | Sort-Object Time -Stable
    } else {
        $clients | Where-Object { $_.Time -ge $start } | Sort-Object Time -Stable
        $clients | Where-Object { $_.Time -le $end } | Sort-Object Time -Stable
    }
    [pscustomobject]@{ Time=$end; App='系统'; Source='gps'; Event='结束模拟' }
}

if ($Action -eq 'Timeline') {
    Get-DingDianTimeline
    return
}

function Get-DingDianMockMode {
    $raw = Invoke-DingDianAdb ($deviceShell + @('appops','get') + $userArgs + @($packageName, $operation))
    if ($raw -match '(?im)^\s*(?:android:)?mock_location:\s*(\w+)') { return $Matches[1].ToLowerInvariant() }
    if ($raw -match '(?i)no operations|default mode') { return 'default' }
    throw '系统未返回可识别的模拟位置状态。请在定点的权限检查页核对。'
}

$before = Get-DingDianMockMode
$mode = $before
if ($Action -in @('Allow','Revoke')) {
    $wanted = if ($Action -eq 'Allow') { 'allow' } else { 'deny' }
    if ($wanted -ne $before -and $PSCmdlet.ShouldProcess("$Serial / Android 用户 $UserId / $packageName", "设置 $operation 为 $wanted")) {
        if ($Action -eq 'Revoke') {
            $services = Invoke-DingDianAdb ($deviceShell + @('dumpsys','activity','services') + $userArgs + @($packageName))
            if ($services -notmatch 'ACTIVITY MANAGER SERVICES' -or $services -match 'LocationSessionService') {
                throw '请先在定点里停止模拟并确认清理完成，再撤销授权。'
            }
        }
        $null = Invoke-DingDianAdb ($deviceShell + @('appops','set') + $userArgs + @($packageName,$operation,$wanted))
        $mode = Get-DingDianMockMode
        if ($mode -ne $wanted) { throw "系统返回 $mode，未确认更改。请检查厂商或设备管理策略。" }
    }
}

[pscustomobject]@{
    Package = $packageName
    UserId = $UserId
    Mode = $mode
    Changed = ($before -ne $mode)
    Hint = if ($mode -eq 'allow') { '已授权，请返回定点检查状态并手动开始。' } else { '未授权。请在开发者选项选择定点，或在自己的设备上使用 -Action Allow。' }
}
