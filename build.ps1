# Tests and builds the watch app, and saves it as Galaxios.apk in this folder.
# It is signed with this PC's Android debug key: keep %USERPROFILE%\.android\debug.keystore,
# because an update signed with another key can't be installed over this one.
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:VERSION_NAME = (Select-String -Path "$PSScriptRoot\ios\project.yml" -Pattern 'MARKETING_VERSION: "(.+)"').Matches[0].Groups[1].Value
$part = $env:VERSION_NAME.Split('.')
$env:VERSION_CODE = [string]([int]$part[0] * 10000 + [int]$part[1] * 100 + [int]$part[2])
$env:KEYSTORE_PATH = "$env:USERPROFILE\.android\debug.keystore"
$env:KEYSTORE_PASSWORD = 'android'
$env:KEY_ALIAS = 'androiddebugkey'
$env:KEY_PASSWORD = 'android'

Push-Location $PSScriptRoot
try {
    .\gradlew.bat testDebugUnitTest assembleRelease --console=plain
    if ($LASTEXITCODE -ne 0) { Write-Host 'The build failed. The message above says why.' -ForegroundColor Red; exit 1 }
    Copy-Item app\build\outputs\apk\release\app-release.apk Galaxios.apk -Force
    Write-Host "`nBuilt Galaxios.apk. Install it with install-watch.ps1." -ForegroundColor Green
} finally { Pop-Location }
