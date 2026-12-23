# Standalone tests with a fake adb. No connected phone or Pester dependency needed.
# The helper invokes this file with the normal adb arguments via -AdbPath.
if ($args.Count) {
    $command = $args -join ' '
    if ($command -eq 'devices') {
        "List of devices attached"
        foreach ($device in $fixture.devices) { "$device device" }
        exit 0
    }
    if ($command -notmatch '^-s (\w+) shell (.*)$') { throw "Unexpected invocation $command" }
    $serial = $Matches[1]
    $query = $Matches[2]
    if ($serial -ne $fixture.expectedSerial) { throw 'Wrong device' }
    $base = "--user $($fixture.expectedUser) com.nirlvy.locationlab"
    $op = "$base android:mock_location"
    if ($query -eq 'am get-current-user') { '10' }
    elseif ($query -eq "pm list packages $base") {
        'package:dev.nirlvy.locationlab.probe'
        if ($fixture.installed) { 'package:com.nirlvy.locationlab' }
    } elseif ($query -eq "dumpsys batterystats --history | grep -E ' [+-]screen( |$)'") {
        if ($fixture.failHistory) {
            'Permission Denial for PRIVATE_DATA'
            exit 1
        }
        $fixture.history
    } elseif ($query -eq 'dumpsys location') {
        if ($fixture.failLog) {
            'Permission Denial sending diagnostic dump PRIVATE_DATA'
            exit 1
        }
        $fixture.events
    } elseif ($query -eq "appops get $op") {
        if ($fixture.mode -eq 'default') { 'No operations.' }
        else { "MOCK_LOCATION: $($fixture.mode); time=+10s ago" }
    } elseif ($query -eq "dumpsys activity services $base") {
        'ACTIVITY MANAGER SERVICES (dumpsys activity services)'
        if ($fixture.running) { 'ServiceRecord{test u10 com.nirlvy.locationlab/.LocationSessionService}' }
    } elseif ($query -in @("appops set $op allow", "appops set $op deny")) {
        $fixture.writes++
        if (-not $fixture.ignoreWrite) { $fixture.mode = $args[-1] }
    } else { throw "Unexpected adb command $query" }
    exit 0
}

$ErrorActionPreference = 'Stop'
$helper = Join-Path (Split-Path -Parent $PSScriptRoot) 'mock-location.ps1'
$fakeAdb = $PSCommandPath
$fixture = @{
    devices=@('alpha'); expectedSerial='alpha'; expectedUser=10
    installed=$true; mode='default'; writes=0; running=$false; ignoreWrite=$false
}
function Assert-DingDianFailure([scriptblock]$Run, [string]$Message) {
    try { $null = & $Run } catch {
        if ($_.Exception.Message -notlike "*$Message*") { throw }
        return
    }
    throw "Expected error containing $Message"
}
$status = & $helper -AdbPath $fakeAdb
if ($status.Mode -ne 'default' -or $fixture.writes -or $status.UserId -ne 10) { throw 'Check default' }
$status = & $helper -AdbPath $fakeAdb -Action Allow -WhatIf
if ($status.Changed -or $fixture.writes) { throw 'WhatIf changed the app-op' }
$status = & $helper -AdbPath $fakeAdb -Action Allow
if (-not $status.Changed -or $status.Mode -ne 'allow' -or $fixture.writes -ne 1) { throw 'Allow' }
$status = & $helper -AdbPath $fakeAdb -Action Allow
if ($status.Changed -or $fixture.writes -ne 1) { throw 'Idempotent allow' }
$fixture.running = $true
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb -Action Revoke } '停止模拟'
if ($fixture.writes -ne 1) { throw 'Revoked during an active session' }
$fixture.running = $false
$status = & $helper -AdbPath $fakeAdb -Action Revoke
if ($status.Mode -ne 'deny' -or $fixture.writes -ne 2) { throw 'Revoke' }
$fixture.ignoreWrite = $true
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb -Action Allow } '未确认更改'
$fixture.installed = $false
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb } '没有定点主程序'
$fixture.installed = $true
$fixture.devices = @('alpha','beta')
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb } '多台设备'
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb -Serial 'gamma' } '未连接或未授权'
$fixture.expectedSerial = 'beta'
$fixture.expectedUser = 0
$status = & $helper -AdbPath $fakeAdb -Serial beta -UserId 0
if ($status.UserId -ne 0 -or $fixture.writes -ne 3) { throw 'Explicit user' }
$fixture.devices = @()
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb } '没有已授权'
'12 mock-location checks passed without a device'

$fixture.devices = @('beta')
$fixture.expectedUser = 10
$fixture.events = @'
  12-30 12:00:00.000: gps provider added mock provider override
  12-30 12:00:00.001: gps provider +registration 1010023/com.tencent.map/OLD
  12-30 12:00:00.002: gps provider removed mock provider override
  12-31 23:59:59.500: gps provider added mock provider override
  12-31 23:59:59.600: gps provider client 1010023/com.autonavi.minimap/AAA -> background
  12-31 23:59:59.604: gps provider client 1010023/com.autonavi.minimap/AAA -> permitted
  12-31 23:59:59.610: gps provider -registration 1010023/com.autonavi.minimap/AAA
  12-31 23:59:59.621: network provider +registration 1010024/com.baidu.BaiduMap/BBB -> Request[PRIVATE_DATA]
  12-31 23:59:59.622: passive provider +registration 1010025/com.tencent.map/CCC
  12-31 23:59:59.623: fused provider +registration 1010026/com.nirlvy.locationlab/DDD
  12-31 23:59:59.625: gps provider +registration 10023/com.autonavi.minimap/OTHER_USER
  12-31 23:59:59.626: gps provider +registration 1010023/com.tencent.map.extra/PRIVATE_DATA
  12-31 23:59:59.627: gps provider +registration 1010023/com.example.unrelated/PRIVATE_DATA
  01-01 00:00:13.250: gps provider removed mock provider override
  01-01 00:00:15.900: gps provider client 1010023/com.autonavi.minimap/AAA -> foreground
  12-31 23:59:59.602: Uid: 1010027, Pkg: dev.nirlvy.locationlab.probe, Freeze: true, Result: = PRIVATE_DATA state=FROZEN, resuming=0
  12-31 23:59:59.630: Uid: 1010027, Pkg: dev.nirlvy.locationlab.probe, Freeze: true, Reason: FreezeControl
  01-01 00:00:11.900: Uid: 1010027, Pkg: dev.nirlvy.locationlab.probe, Freeze: false, Result: = PRIVATE_DATA state=UNFREEZING, resuming=0
  01-01 00:00:12.100: Uid: 10025, Pkg: com.tencent.map, Freeze: true, Result: = PRIVATE_DATA state=FREEZE_SUCCEEDED, resuming=0
  01-01 00:00:12.300: Uid: 1010027, Pkg: dev.nirlvy.locationlab.probe, Freeze: false, Result: = PRIVATE_DATA state=UNKNOWN, resuming=0
'@
$rows = @(& $helper -AdbPath $fakeAdb -Action Timeline)
if ($rows.Count -ne 9 -or $rows[0].Time -ne '12-31 23:59:59.500' -or $rows[-1].Time -ne '01-01 00:00:13.250') { throw 'Last GPS window' }
if (($rows.App -join '/') -ne '系统/高德/旧版接收端/高德/百度/腾讯/定点/旧版接收端/系统') { throw 'Out-of-order or unrelated client' }
if (($rows.Event -join '/') -ne '开始模拟/进入后台/冻结/取消订阅/订阅/订阅/订阅/解冻中/结束模拟') { throw 'Unexpected event types' }
if ($rows[4].Source -ne 'network' -or ($rows | ConvertTo-Json) -match 'PRIVATE_DATA|101002|OTHER_USER|AAA|com\.') { throw 'Raw data leak' }
$fixture.events += "`n  01-01 00:01:00.000: gps provider added mock provider override"
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb -Action Timeline } '区间不完整'
$fixture.events = @'
    03-05 12:58:50.123: gps provider added mock provider override
    03-05 12:59:00.124: Uid: 10025, Pkg: com.tencent.map, Freeze: true, Result: = PRIVATE_DATA state=FREEZE_SUCCEEDED, resuming=0
    03-05 12:59:02.124: Uid: 10025, Pkg: com.tencent.map.test, Freeze: false, Result: = PRIVATE_DATA state=UNFREEZING, resuming=1
    03-05 12:59:49.925: gps provider removed mock provider override
'@
$rows = @(& $helper -AdbPath $fakeAdb -Action Timeline)
if ($rows.Count -ne 2 -or $rows[1].Event -ne '结束模拟') { throw 'Markers only' }
$fixture.expectedUser = 0
$rows = @(& $helper -AdbPath $fakeAdb -Action Timeline -UserId 0)
if ($rows.Count -ne 3 -or $rows[1].App -ne '腾讯' -or $rows[1].Event -ne '冻结') { throw 'Explicit user freeze event' }
$fixture.history = @'
  03-05 12:58:45.001 058 -screen
  03-05 12:58:55.123 058 -screen +screen_doze PRIVATE_DATA
  03-05 12:58:56.678 058 -screen_doze
  03-05 12:59:31.102 058 +screen brightness=medium PRIVATE_DATA
  03-05 12:59:51.900 058 -screen PRIVATE_DATA
'@
$rows = @(& $helper -AdbPath $fakeAdb -Action Timeline -UserId 0)
if (($rows.Event -join '/') -ne '开始模拟/熄屏/冻结/亮屏/结束模拟' -or ($rows | ConvertTo-Json) -match 'PRIVATE_DATA') { throw 'Display transitions' }
$fixture.events += @'

  03-05 12:58:51.006: gps provider +registration 10098/com.tencent.mobileqq/PRIVATE_DATA
  03-05 12:58:52.001: gps provider delivered location[1] to 10098/com.tencent.mobileqq/PRIVATE_DATA , type= null
  03-05 12:58:52.002: network provider delivered location[2] to 10025/com.tencent.map[PRIVATE_DATA]
  03-05 12:58:52.003: gps provider delivered location[1] to 10098/com.tencent.mobileqq.extra/PRIVATE_DATA
  03-05 12:58:52.004: gps provider delivered location[1] to 1010098/com.tencent.mobileqq/OTHER_USER
  03-05 12:58:52.005: gps provider delivered location[0] to 10098/com.tencent.mobileqq/PRIVATE_DATA
  03-05 12:58:52.006: gps provider delivered location[1] to 10098/com.example.map/PRIVATE_DATA
  03-05 12:58:52.007: gps provider delivered location[1] to 10098/com.tencent.mobileqq-fake/PRIVATE_DATA
  03-05 12:58:53.000: gps provider -registration 10098/com.tencent.mobileqq/PRIVATE_DATA
  03-05 13:01:03.000: gps provider delivered location[1] to 10098/com.tencent.mobileqq/AFTER
'@
$rows = @(& $helper -AdbPath $fakeAdb -Action Timeline -UserId 0)
if (($rows | Where-Object App -eq 'QQ').Count -ne 2 -or '位置送达' -in $rows.Event) { throw 'QQ subscription, opt-in deliveries' }
$rows = @(& $helper -AdbPath $fakeAdb -Action Timeline -UserId 0 -IncludeDeliveries)
$delivered = @($rows | Where-Object Event -eq '位置送达')
if (($delivered.App -join '/') -ne 'QQ/腾讯' -or ($delivered.Source -join '/') -ne 'gps/network') { throw 'Exact package, profile and time window for delivery events' }
if (($rows | ConvertTo-Json) -match 'PRIVATE_DATA|10098|OTHER_USER|AFTER|com\.') { throw 'Delivery metadata leak' }
$fixture.failHistory = $true
$rows = @(& $helper -AdbPath $fakeAdb -Action Timeline -UserId 0)
if ($rows.Count -ne 5 -or $rows[3].Event -ne '冻结') { throw 'Unavailable display history' }
$fixture.expectedUser = 10
$fixture.events = 'No retained history'
Assert-DingDianFailure { & $helper -AdbPath $fakeAdb -Action Timeline } '区间不完整'
$fixture.failLog = $true
try {
    & $helper -AdbPath $fakeAdb -Action Timeline
    throw 'Unexpected success'
} catch {
    if ($_.Exception.Message -notmatch '无法读取系统定位事件' -or $_.Exception.Message -match 'PRIVATE_DATA') { throw }
}
if ($fixture.writes -ne 3) { throw 'Timeline changed the app-op' }
'15 timeline checks passed without a device'
