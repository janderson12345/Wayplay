# Builds the file to upload to Google Play (Play Console > Internal testing).
# The first time, it also makes your upload key. You type its password here; it is never saved.
#
# Keep a copy of the key file and its password somewhere safe, and never in this repository.
param([string]$Key = "$HOME\Keys\wayplay-upload.jks")
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# (JAVA_HOME can point to an old Java, or one since removed.)
$jdk = @($env:JAVA_HOME) + @(Get-ChildItem "$env:ProgramFiles\Java", "$env:ProgramFiles\Android\openjdk" -Directory -ErrorAction SilentlyContinue | ForEach-Object FullName) |
    Where-Object { $_ -and (Test-Path "$_\release") -and (Get-Content "$_\release" -Raw) -match 'JAVA_VERSION="(17|21)\.' } | Select-Object -First 1
if (-not $jdk) { throw 'Java 17 or 21 was not found. Install it, or set JAVA_HOME.' }
$env:JAVA_HOME = $jdk
if (-not $env:ANDROID_HOME -and -not (Test-Path local.properties)) {
    $sdk = "$env:LOCALAPPDATA\Android\Sdk", "${env:ProgramFiles(x86)}\Android\android-sdk" | Where-Object { Test-Path $_ } | Select-Object -First 1
    if (-not $sdk) { throw 'The Android SDK was not found. Set ANDROID_HOME to where it is.' }
    $env:ANDROID_HOME = $sdk
}
$bin = Join-Path $env:JAVA_HOME 'bin'

if (git status --porcelain) { throw 'There are changes that are not committed. Commit them first, so the release matches the repository.' }
# The number is main's count of commits. Another branch could repeat one, and Google Play would refuse it.
if ((git branch --show-current) -ne 'main') { throw 'Releases are made from main. Run: git switch main' }
git fetch --quiet origin main
if ($LASTEXITCODE) { throw 'GitHub could not be reached to check that main is up to date.' }
if ((git rev-parse HEAD) -ne (git rev-parse origin/main)) { throw 'main differs from GitHub. Run: git pull' }

if (-not (Test-Path $Key)) {
    Write-Host "Making your upload key: $Key"
    Write-Host 'Choose a password (6 characters or more) and keep it in your password manager.'
    New-Item -ItemType Directory -Force (Split-Path $Key) | Out-Null
    & "$bin\keytool.exe" -genkeypair -keystore $Key -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10000 -dname 'CN=Game Day'
    if ($LASTEXITCODE) { throw 'The key was not made.' }
}

$number = git rev-list --count HEAD
& .\gradlew.bat --console=plain -q bundleRelease "-PversionCode=$number"
if ($LASTEXITCODE) { throw 'The build failed.' }

$out = "app\build\outputs\bundle\release\wayplay-$number.aab"
Write-Host 'Signing. Type your upload key password.'
& "$bin\jarsigner.exe" -keystore $Key -signedjar $out 'app\build\outputs\bundle\release\app-release.aab' upload
if ($LASTEXITCODE) { Remove-Item $out -ErrorAction SilentlyContinue; throw 'Signing failed. Is the password right?' }
Write-Host "`nReady to upload: $PSScriptRoot\$out"
