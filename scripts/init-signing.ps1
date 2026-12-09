$ErrorActionPreference='Stop'
$workspace=Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $workspace
if(Test-Path 'signing\location-dev.jks'){throw '已有签名文件，不会覆盖；后续更新必须使用原证书。'}
$localJdk=Get-ChildItem -LiteralPath '.tools\android\jdk' -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if($localJdk){$env:JAVA_HOME=$localJdk.FullName}
if(-not $env:JAVA_HOME){throw '请先配置 JAVA_HOME。'}
New-Item -ItemType Directory -Path 'signing' -Force | Out-Null
$bytes=[byte[]]::new(24);[Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
$env:LOCATION_SIGNING_PASSWORD=[Convert]::ToHexString($bytes)
try {
    & (Join-Path $env:JAVA_HOME 'bin\keytool.exe') -genkeypair -keystore 'signing\location-dev.jks' -alias location -keyalg RSA -keysize 3072 -validity 10000 -storepass:env LOCATION_SIGNING_PASSWORD -keypass:env LOCATION_SIGNING_PASSWORD -dname 'CN=DingDian Local Test,OU=Development,O=Local,L=Local,ST=Local,C=CN'
    if($LASTEXITCODE -ne 0){throw '签名生成失败'}
    ('storePassword='+$env:LOCATION_SIGNING_PASSWORD)|Set-Content 'signing\local.properties' -Encoding ascii
} finally {Remove-Item Env:LOCATION_SIGNING_PASSWORD -ErrorAction SilentlyContinue}
