<#
Installs Galaxios on a Galaxy Watch, Pixel Watch or other Wear OS watch over Wi-Fi and gives it the permissions it needs.

  powershell -ExecutionPolicy Bypass -File .\install-watch.ps1

Run it again any time to update the app. Pairing is only asked for when no watch is connected.
#>
param(
    [string]$Apk = (Join-Path $PSScriptRoot 'Galaxios.apk')
)

$ErrorActionPreference = 'Stop'
$Package = 'com.watchbridge'

function Stop-WithMessage([string]$Message) {
    Write-Host "`n$Message" -ForegroundColor Red
    exit 1
}

# --- adb and the app file ---
$adbCommand = Get-Command adb -ErrorAction SilentlyContinue
if ($adbCommand) { $Adb = $adbCommand.Source }
else { $Adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe' }
if (-not (Test-Path $Adb)) { Stop-WithMessage 'adb was not found. Install Android Studio or the Android platform-tools.' }
if (-not (Test-Path $Apk)) { Stop-WithMessage "The app file is missing: $Apk`nBuild it first with build.ps1." }

# Connected watches. adb can list one watch twice (by address and by name), so each is counted once
function Get-Watch {
    $serials = & $Adb devices | Select-Object -Skip 1 |
        Where-Object { $_ -match '^(.+?)\s+device$' } | ForEach-Object { $_ -replace '\s+device$' }
    $seen = @{}
    @($serials | Where-Object { (& $Adb -s $_ shell getprop ro.build.characteristics) -match 'watch' } |
        Where-Object {
            $hardware = "$(& $Adb -s $_ shell getprop ro.serialno)".Trim()
            if (-not $hardware) { $hardware = $_ }
            if ($seen.ContainsKey($hardware)) { $false } else { $seen[$hardware] = $true; $true }
        })
}

function Read-Address([string]$Prompt) {
    while ($true) {
        $value = (Read-Host $Prompt).Trim()
        if ($value -match '^\d{1,3}(\.\d{1,3}){3}:\d{1,5}$') { return $value }
        Write-Host 'That should look like 192.168.1.50:37123' -ForegroundColor Yellow
    }
}

# --- connect ---
$watches = @(Get-Watch)
if ($watches.Count -eq 0) {
    Write-Host @'

On the watch (same Wi-Fi as this PC):
  1. Settings > About watch > Software information > tap "Software version" until developer mode turns on
     (Pixel Watch: Settings > System > About > Versions > tap "Build number" seven times)
  2. Settings > Developer options > turn on ADB debugging, then Wireless debugging
  3. In Wireless debugging, tap "Pair new device"
'@
    $pairAddress = Read-Address 'Address shown on the "Pair new device" screen (IP:port)'
    $code = (Read-Host 'Pairing code shown there (6 digits)').Trim()
    if ($code -notmatch '^\d{6}$') { Stop-WithMessage 'The pairing code must be 6 digits. Run this again.' }
    & $Adb pair $pairAddress $code
    if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'Pairing failed. Open "Pair new device" again for a fresh code and retry.' }

    Write-Host "`nNow go back one screen on the watch. The address on the main Wireless debugging screen has a different port."
    & $Adb connect (Read-Address 'Address on the Wireless debugging screen (IP:port)')
    $watches = @(Get-Watch)
}
if ($watches.Count -eq 0) { Stop-WithMessage 'No watch is connected. Check that both are on the same Wi-Fi and retry.' }
if ($watches.Count -gt 1) { Stop-WithMessage 'More than one watch is connected. Run "adb disconnect" and retry with one.' }

$watch = $watches[0]
$model = & $Adb -s $watch shell getprop ro.product.model
$sdk = [int](& $Adb -s $watch shell getprop ro.build.version.sdk)
Write-Host "`nFound watch $model (Android API $sdk)"
if ($sdk -lt 31) { Stop-WithMessage 'This watch is too old: the app needs Android API 31 or newer.' }

# --- install ---
& $Adb -s $watch install -r $Apk
if ($LASTEXITCODE -ne 0) {
    Stop-WithMessage "Installing failed. The message above says why.`nIf it mentions signatures, a Galaxios from somewhere else is on the watch: uninstall that one first."
}

# --- permissions ---
Write-Host 'Allowing Bluetooth, notifications, answering calls, health sensors, location for workouts and Do Not Disturb.'
# Right after installing, a grant can be lost without an error (seen on a Watch8), so check and try again
$needed = 'BLUETOOTH_CONNECT', 'BLUETOOTH_SCAN', 'BLUETOOTH_ADVERTISE', 'POST_NOTIFICATIONS', 'READ_PHONE_STATE', 'ANSWER_PHONE_CALLS'
foreach ($try in 1..3) {
    foreach ($name in $needed) { & $Adb -s $watch shell "pm grant $Package android.permission.$name 2>/dev/null" }
    $state = "$(& $Adb -s $watch shell dumpsys package $Package)"
    $needed = @($needed | Where-Object { $state -notmatch "android\.permission\.${_}: granted=true" })
    if ($needed.Count -eq 0) { break }
    Start-Sleep -Seconds 2
}
foreach ($name in $needed) { Write-Host "Could not grant $name. Accept it on the watch instead." -ForegroundColor Yellow }
# Steps and heart rate. The health.* names only exist on newer watches, so errors don't matter there
foreach ($name in 'ACTIVITY_RECOGNITION', 'BODY_SENSORS', 'BODY_SENSORS_BACKGROUND', 'health.READ_HEART_RATE', 'health.READ_HEALTH_DATA_IN_BACKGROUND') {
    & $Adb -s $watch shell "pm grant $Package android.permission.$name 2>/dev/null"
}
# The route of a workout, and Do Not Disturb from the iPhone
foreach ($name in 'ACCESS_COARSE_LOCATION', 'ACCESS_FINE_LOCATION') {
    & $Adb -s $watch shell "pm grant $Package android.permission.$name 2>/dev/null"
}
& $Adb -s $watch shell "cmd notification allow_dnd $Package 2>/dev/null"
# Full-screen incoming calls, and no battery manager stopping the link
& $Adb -s $watch shell cmd appops set $Package USE_FULL_SCREEN_INTENT allow
# Updates from the watch itself, under Settings > Updates
& $Adb -s $watch shell cmd appops set $Package REQUEST_INSTALL_PACKAGES allow
& $Adb -s $watch shell cmd deviceidle whitelist "+$Package"
# The watch's display and wake settings from the iPhone, and its contacts and calendar
& $Adb -s $watch shell cmd appops set $Package WRITE_SETTINGS allow
# Opening screens when the iPhone asks (apps, alarms), and the size of each app
& $Adb -s $watch shell cmd appops set $Package SYSTEM_ALERT_WINDOW allow
& $Adb -s $watch shell cmd appops set $Package GET_USAGE_STATS allow
& $Adb -s $watch shell "pm grant $Package android.permission.WRITE_SECURE_SETTINGS 2>/dev/null"
foreach ($name in 'READ_CONTACTS', 'WRITE_CONTACTS', 'READ_CALENDAR', 'WRITE_CALENDAR') {
    & $Adb -s $watch shell "pm grant $Package android.permission.$name 2>/dev/null"
}

# The time zone and clock. A watch set up without an Android phone often has the wrong zone,
# and a wrong clock stops Google sign-in. Only the system and adb may set them, so do it here.
$zone = $null
try {
    $null = [Windows.Globalization.Calendar, Windows.Globalization, ContentType = WindowsRuntime]
    $zone = ([Windows.Globalization.Calendar]::new()).GetTimeZone()
} catch { }
if ($zone) {
    $pcOffset = [int][TimeZoneInfo]::Local.GetUtcOffset([DateTime]::Now).TotalMinutes
    $watchOffset = $null
    if ("$(& $Adb -s $watch shell date +%z)".Trim() -match '^([+-])(\d\d)(\d\d)$') {
        $watchOffset = ([int]$Matches[2] * 60 + [int]$Matches[3]) * $(if ($Matches[1] -eq '-') { -1 } else { 1 })
    }
    if ($watchOffset -ne $pcOffset) {
        $was = "$(& $Adb -s $watch shell getprop persist.sys.timezone)".Trim()
        Write-Host "Setting the watch's time zone to $zone, like this computer's (it was $was)."
        & $Adb -s $watch shell "cmd alarm set-timezone $zone 2>/dev/null"
        if ("$(& $Adb -s $watch shell getprop persist.sys.timezone)".Trim() -ne $zone) {
            Write-Host "Could not set it. Choose $zone in the watch's Settings, under Date and time." -ForegroundColor Yellow
        }
    }
}
if ("$(& $Adb -s $watch shell settings get global auto_time)".Trim() -ne '1') {
    Write-Host 'Turning on network time, so the watch sets its clock on Wi-Fi.'
    & $Adb -s $watch shell settings put global auto_time 1
}

# Galaxios Health, where it was built with Samsung's SDK (health/README.md)
$health = Join-Path $PSScriptRoot 'health\build\outputs\apk\release\health-release.apk'
if (Test-Path $health) {
    Write-Host 'Installing Galaxios Health.'
    & $Adb -s $watch install -r $health
    foreach ($name in 'BODY_SENSORS', 'ACTIVITY_RECOGNITION', 'POST_NOTIFICATIONS') {
        & $Adb -s $watch shell "pm grant com.watchbridge.health android.permission.$name 2>/dev/null"
    }
    # Overnight tracking starts and stops on time
    & $Adb -s $watch shell "appops set com.watchbridge.health SCHEDULE_EXACT_ALARM allow"
}

& $Adb -s $watch shell am start -n "$Package/.MainActivity" | Out-Null
Write-Host "`nInstalled. Galaxios is open on the watch: continue with step 3 in SETUP.md." -ForegroundColor Green
Write-Host 'When you are done, turn Wireless debugging off on the watch to save battery.'
