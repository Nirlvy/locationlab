param([string[]]$Tasks=@(':core:test',':app:testDebugUnitTest',':app:assembleDebug',':app:lintDebug',':probe:lintDebug',':access:lintDebug'))
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot
$localJdk=Get-ChildItem -LiteralPath '.tools\android\jdk' -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if($localJdk){$env:JAVA_HOME=$localJdk.FullName}
if(-not $env:JAVA_HOME){throw '请配置 JDK 17 的 JAVA_HOME。'}
$env:GRADLE_USER_HOME=Join-Path $PSScriptRoot '.tools\gradle-cache'
$env:ANDROID_USER_HOME=Join-Path $PSScriptRoot '.tools\android-user'
$gradle=Join-Path $PSScriptRoot '.tools\android\gradle\gradle-9.3.1\bin\gradle.bat'
if(-not(Test-Path -LiteralPath $gradle)){$gradle=Join-Path $PSScriptRoot 'gradlew.bat'}
$needsReleaseSigning = ($Tasks | Where-Object { $_ -match '(^|:)(assemble|bundle|package|install)Release$' }).Count -gt 0
if ($needsReleaseSigning -and $Tasks -cnotcontains '-PunsignedRelease=true' -and -not (Test-Path -LiteralPath 'signing\locationlab.properties')) {
    throw '签名配置缺失；请先运行 scripts\init-signing.ps1，或传 -PunsignedRelease=true。'
}
& $gradle @Tasks --no-daemon
if($LASTEXITCODE -ne 0){throw "Gradle failed with exit code $LASTEXITCODE"}
