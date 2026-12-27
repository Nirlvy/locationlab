#Requires -Version 7.0
param([string]$AndroidJar, [string]$JdkHome)
$ErrorActionPreference = 'Stop'
$tools = Join-Path $PSScriptRoot '../../../.tools'
if (-not $JdkHome) {
    $local = Get-ChildItem -LiteralPath "$tools/android/jdk" -Directory -ErrorAction SilentlyContinue |
        Select-Object -First 1
    $JdkHome = if ($local) { $local.FullName } else { $env:JAVA_HOME }
}
if (-not $AndroidJar) {
    $sdk = if (Test-Path "$tools/android/sdk") { "$tools/android/sdk" } else { $env:ANDROID_HOME }
    $AndroidJar = "$sdk/platforms/android-37.0/android.jar"
}
if (-not $JdkHome -or -not (Test-Path "$JdkHome/bin/javac*")) { throw '请用 -JdkHome 指定 JDK 17' }
if (-not (Test-Path -LiteralPath $AndroidJar -PathType Leaf)) { throw '请用 -AndroidJar 指定 Android SDK 的 android.jar' }

# The location and base POMs specify the public types needed to compile this single file.
$deps = @(
    'hms/location/6.16.0.302/location-6.16.0.302.aar'
    'hms/base/6.13.0.303/base-6.13.0.303.aar'
    'hms/LocationLiteSdk/core/2.16.0.302/core-2.16.0.302.aar'
    'hmf/tasks/1.5.2.301/tasks-1.5.2.301.jar'
)
$dir = Join-Path $tools 'hms-compile'
$null = New-Item -ItemType Directory -Path "$dir/classes" -Force
$classpath = @($AndroidJar)
foreach ($dep in $deps) {
    $file = Join-Path $dir ([IO.Path]::GetFileName($dep))
    Invoke-WebRequest -Uri "https://developer.huawei.com/repo/com/huawei/$dep" -OutFile $file -TimeoutSec 60
    $jar = [IO.Path]::ChangeExtension($file, 'jar')
    if ($dep.EndsWith('.aar')) {
        $zip = [IO.Compression.ZipFile]::OpenRead($file)
        try {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('classes.jar'), $jar, $true)
        } finally {
            $zip.Dispose()
        }
    }
    $classpath += $jar
}
& "$JdkHome/bin/javac" --release 8 -encoding UTF-8 -proc:none '-Xlint:all,-classfile' -Werror -d "$dir/classes" -classpath ($classpath -join [IO.Path]::PathSeparator) "$PSScriptRoot/HmsLocationCheckActivity.java"
if ($LASTEXITCODE -ne 0) { throw "HMS 编译失败，javac 返回 $LASTEXITCODE" }
Write-Output 'HMS Location Kit 6.16.0.302 测试页编译通过'
