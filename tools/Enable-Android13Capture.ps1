# Enables the one Android 13 hidden-API exemption Motion FG needs.
# Requires a single connected Android 13 (API 33) device and Android platform-tools.
# No root is required. The previous exemption list is backed up locally and can be restored.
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
    throw "ADB must see exactly one authorized device. Current state: '$deviceState'."
}

$apiLevel = (& $AdbPath shell getprop ro.build.version.sdk | Out-String).Trim()
if ($apiLevel -ne "33") {
    throw "This helper is only for Android 13 / API 33. Connected device reports API $apiLevel."
}

$serial = (& $AdbPath get-serialno | Out-String).Trim()
if ([string]::IsNullOrWhiteSpace($serial)) {
    $serial = "device"
}
$safeSerial = $serial -replace '[^A-Za-z0-9._-]', '_'
$backupDirectory = Join-Path $env:LOCALAPPDATA "MotionFG"
New-Item -ItemType Directory -Path $backupDirectory -Force | Out-Null
$backupPath = Join-Path $backupDirectory "hidden-api-exemptions-$safeSerial.txt"

$setting = "hidden_api_blacklist_exemptions"
$requiredPrefix = 'Landroid/view/SurfaceControl$Transaction;->setSkipScreenshot'
$current = (& $AdbPath shell settings get global $setting | Out-String).Trim()

if ($Restore) {
    if (-not (Test-Path -LiteralPath $backupPath -PathType Leaf)) {
        throw "No saved settings backup was found at '$backupPath'. Nothing was changed."
    }
    $original = (Get-Content -LiteralPath $backupPath -Raw).Trim()
    if ($original -eq "<unset>" -or [string]::IsNullOrWhiteSpace($original)) {
        & $AdbPath shell settings delete global $setting | Out-Null
    } else {
        $remoteCommand = "settings put global $setting '$original'"
        & $AdbPath shell $remoteCommand | Out-Null
    }
    if ($LASTEXITCODE -ne 0) {
        throw "ADB could not restore the previous hidden-API exemption list."
    }
    Remove-Item -LiteralPath $backupPath -Force
    Write-Host "Restored the original Android hidden-API exemption list." -ForegroundColor Green
    exit 0
}

if (-not (Test-Path -LiteralPath $backupPath -PathType Leaf)) {
    $savedValue = if ([string]::IsNullOrWhiteSpace($current) -or $current -eq "null") {
        "<unset>"
    } else {
        $current
    }
    Set-Content -LiteralPath $backupPath -Value $savedValue -NoNewline -Encoding UTF8
}

$entries = @()
if (-not [string]::IsNullOrWhiteSpace($current) -and $current -ne "null") {
    $entries = @($current.Split(',') | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
}
if ($entries -notcontains $requiredPrefix) {
    $entries += $requiredPrefix
}
$newValue = [string]::Join(",", $entries)
$remoteCommand = "settings put global $setting '$newValue'"
& $AdbPath shell $remoteCommand | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "ADB could not add the Motion FG hidden-API exemption."
}

$verified = (& $AdbPath shell settings get global $setting | Out-String).Trim()
if (-not $verified.Contains($requiredPrefix)) {
    throw "The Android device did not retain the required exemption. Returned value: '$verified'."
}

# Close both the production and diagnostic package, if installed. Reopen Motion FG manually.
& $AdbPath shell am force-stop dev.lsiwo.motionfg 2>$null | Out-Null
& $AdbPath shell am force-stop dev.lsiwo.motionfg.android13test 2>$null | Out-Null

Write-Host "Enabled the single setSkipScreenshot exemption on Android 13." -ForegroundColor Green
Write-Host "Open Motion FG again and start capture. The log should contain:"
Write-Host "Created app-owned EGL output child with SKIP_SCREENSHOT"
Write-Host "To undo this change later, run this script with -Restore."
Write-Host "Backup: $backupPath"
