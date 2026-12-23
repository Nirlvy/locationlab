$ErrorActionPreference='Stop'
$workspace=Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $workspace
if ((Test-Path 'signing/locationlab.p12') -or (Test-Path 'signing/locationlab.properties')) {
    throw '已有定点签名文件或配置，无法覆盖。'
}
$localJdk=Get-ChildItem -LiteralPath '.tools\android\jdk' -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if($localJdk){$env:JAVA_HOME=$localJdk.FullName}
if(-not $env:JAVA_HOME){throw '请先配置 JAVA_HOME。'}
New-Item -ItemType Directory -Path 'signing' -Force | Out-Null
$today = [DateTime]::UtcNow.Date
$days = ([DateTime]::new(2076,12,20) - $today).Days
if ($days -le 0) { throw '请核对签名有效期' }
$bytes=[byte[]]::new(32)
[Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
$env:LOCATION_SIGNING_PASSWORD=[Convert]::ToHexString($bytes)
try {
    & (Join-Path $env:JAVA_HOME 'bin/keytool.exe') '-J-Duser.timezone=UTC' -genkeypair `
        -keystore 'signing/locationlab.p12' -storetype PKCS12 -alias nirlvy `
        -keyalg RSA -keysize 3072 -startdate ($today.ToString('yyyy/MM/dd HH:mm:ss',[Globalization.CultureInfo]::InvariantCulture)) -validity $days `
        -storepass:env LOCATION_SIGNING_PASSWORD -keypass:env LOCATION_SIGNING_PASSWORD -dname 'CN=Nirlvy,O=Yuki,C=CN'
    if($LASTEXITCODE -ne 0){throw '签名生成失败'}
    ('storePassword='+$env:LOCATION_SIGNING_PASSWORD)|Set-Content 'signing\locationlab.properties' -Encoding ascii
} finally {Remove-Item Env:LOCATION_SIGNING_PASSWORD -ErrorAction SilentlyContinue}
