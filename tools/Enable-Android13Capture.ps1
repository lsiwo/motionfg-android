# Temporarily enables Android's documented non-SDK API test policy for Motion FG.
# Android 13 / API 33 only. Requires an authorized ADB shell with Settings write access.
# On Xiaomi, enable "USB debugging (Security settings)" if settings put is denied.
[CmdletBinding()]
param(
    [string]$AdbPath = "C:\platform-tools\adb.exe",
    [switch]$Restore
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path -LiteralPath $AdbPath -PathType Leaf)) {
    $adbCommand = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($null -eq $adbCommand) {
        $adbCommand = Get-Command adb -ErrorAction SilentlyContinue
    }
    if ($null -eq $adbCommand) {
        throw "adb.exe was not found. Pass -AdbPath with the full path to adb.exe."
    }
    $AdbPath = $adbCommand.Source
}

$deviceState = (& $AdbPath get-state 2>$null | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $deviceState -ne "device") {
    throw "ADB must see one authorized device. Current state: '$deviceState'."
}

$apiLevel = (& $AdbPath shell getprop ro.build.version.sdk | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $apiLevel -ne "33") {
    throw "This helper is only for Android 13 / API 33. Connected device reports API '$apiLevel'."
}

$serial = (& $AdbPath get-serialno | Out-String).Trim()
if ([string]::IsNullOrWhiteSpace($serial)) {
    $serial = "device"
}
$safeSerial = $serial -replace '[^A-Za-z0-9._-]', '_'
$backupDirectory = Join-Path $env:LOCALAPPDATA "MotionFG"
New-Item -ItemType Directory -Path $backupDirectory -Force | Out-Null
$backupPath = Join-Path $backupDirectory "hidden-api-policy-$safeSerial.txt"
$setting = "hidden_api_policy"

function Invoke-AdbSettings([string[]]$Arguments) {
    $output = & $AdbPath @Arguments 2>&1
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        $details = ($output | Out-String).Trim()
        throw "ADB command failed (exit $exitCode): $details"
    }
    return ($output | Out-String).Trim()
}

if ($Restore) {
    if (-not (Test-Path -LiteralPath $backupPath -PathType Leaf)) {
        throw "No settings backup found at '$backupPath'. Nothing was changed."
    }
    $original = (Get-Content -LiteralPath $backupPath -Raw).Trim()
    if ($original -eq "<unset>" -or [string]::IsNullOrWhiteSpace($original) -or $original -eq "null") {
        Invoke-AdbSettings @("shell", "settings", "delete", "global", $setting) | Out-Null
    } else {
        Invoke-AdbSettings @("shell", "settings", "put", "global", $setting, $original) | Out-Null
    }
    $restored = (Invoke-AdbSettings @("shell", "settings", "get", "global", $setting)).Trim()
    $expected = if ($original -eq "<unset>") { "null" } else { $original }
    if ($restored -ne $expected) {
        throw "Could not verify restoration. Expected '$expected', received '$restored'."
    }
    Remove-Item -LiteralPath $backupPath -Force
    Write-Host "Restored hidden_api_policy to '$expected'." -ForegroundColor Green
    exit 0
}

$current = (Invoke-AdbSettings @("shell", "settings", "get", "global", $setting)).Trim()
if (-not (Test-Path -LiteralPath $backupPath -PathType Leaf)) {
    $savedValue = if ([string]::IsNullOrWhiteSpace($current) -or $current -eq "null") {
        "<unset>"
    } else {
        $current
    }
    Set-Content -LiteralPath $backupPath -Value $savedValue -NoNewline -Encoding UTF8
}

if ($current -ne "1") {
    try {
        Invoke-AdbSettings @("shell", "settings", "put", "global", $setting, "1") | Out-Null
    } catch {
        throw @"
Xiaomi denied WRITE_SECURE_SETTINGS while changing '$setting'.
On the phone open Settings > Additional settings > Developer options and enable:
'USB debugging (Security settings)' (separate from ordinary USB debugging).
On some HyperOS builds this option is labelled 'Disable permission monitoring'.
Reconnect the USB cable, accept the new RSA authorization prompt, then run this script again.
Original setting was saved at: $backupPath
ADB error: $($_.Exception.Message)
"@
    }
}

$verified = (Invoke-AdbSettings @("shell", "settings", "get", "global", $setting)).Trim()
if ($verified -ne "1") {
    throw "Android did not retain hidden_api_policy=1 (current value: '$verified')."
}

# Restart the installed app so the next process uses the updated runtime policy.
Invoke-AdbSettings @("shell", "am", "force-stop", "dev.lsiwo.motionfg") | Out-Null
Invoke-AdbSettings @("shell", "am", "force-stop", "dev.lsiwo.motionfg.android13test") | Out-Null

Write-Host "Enabled Android's non-SDK API test policy (hidden_api_policy=1)." -ForegroundColor Green
Write-Host "This is a device-wide developer setting that relaxes non-SDK API enforcement for apps."
Write-Host "Test Motion FG now. Expected log: Created app-owned EGL output child with SKIP_SCREENSHOT"
Write-Host "IMPORTANT: restore the previous policy after testing with -Restore."
Write-Host "Run: powershell -ExecutionPolicy Bypass -File .\Enable-Android13Capture.ps1 -AdbPath .\adb.exe -Restore"
Write-Host "Backup: $backupPath"
