[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('Enable', 'Restore')]
    [string]$Mode,
    [string]$PackageName = 'dev.lsiwo.motionfg',
    [string]$Adb = 'adb'
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$StateDirectory = Join-Path $ProjectRoot 'profile-captures'
$StatePath = Join-Path $StateDirectory 'angle-settings-backup.json'

if (Test-Path -LiteralPath $Adb -PathType Leaf) {
    $AdbPath = (Resolve-Path -LiteralPath $Adb).Path
} else {
    $AdbCommand = Get-Command $Adb -ErrorAction Stop
    $AdbPath = $AdbCommand.Source
}

function Invoke-Adb([string[]]$Arguments) {
    $Output = & $AdbPath @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "ADB failed (exit=$LASTEXITCODE): adb $($Arguments -join ' ') :: $($Output -join ' ')"
    }
    return ($Output | Out-String).Trim()
}

function Get-GlobalSetting([string]$Name) {
    $Value = Invoke-Adb @('shell', 'settings', 'get', 'global', $Name)
    if ([string]::IsNullOrWhiteSpace($Value) -or $Value -eq 'null') { return $null }
    return $Value
}

function Set-GlobalSetting([string]$Name, [AllowNull()][string]$Value) {
    if ([string]::IsNullOrWhiteSpace($Value)) {
        [void](Invoke-Adb @('shell', 'settings', 'delete', 'global', $Name))
    } else {
        [void](Invoke-Adb @('shell', 'settings', 'put', 'global', $Name, $Value))
    }
}

function Restore-OriginalSettings($State) {
    Set-GlobalSetting 'angle_gl_driver_selection_pkgs' $State.previousPackages
    Set-GlobalSetting 'angle_gl_driver_selection_values' $State.previousValues
}

$DeviceState = Invoke-Adb @('get-state')
if ($DeviceState -ne 'device') { throw "ADB device is not ready (get-state='$DeviceState')." }
$Serial = Invoke-Adb @('get-serialno')
if ([string]::IsNullOrWhiteSpace($Serial) -or $Serial -eq 'unknown') { throw 'Could not identify the connected ADB device.' }

if ($Mode -eq 'Enable') {
    $Sdk = [int](Invoke-Adb @('shell', 'getprop', 'ro.build.version.sdk'))
    if ($Sdk -lt 35) {
        throw "ANGLE Vulkan comparison requires Android 15 / API 35 or newer in this test protocol; detected API $Sdk. Native GLES remains unchanged."
    }
    if (Test-Path -LiteralPath $StatePath) {
        throw "A previous ANGLE settings backup already exists at $StatePath. Run -Mode Restore first; refusing to overwrite it."
    }

    $OldPackages = Get-GlobalSetting 'angle_gl_driver_selection_pkgs'
    $OldValues = Get-GlobalSetting 'angle_gl_driver_selection_values'
    $State = [ordered]@{
        serial = $Serial
        packageName = $PackageName
        previousPackages = $OldPackages
        previousValues = $OldValues
    }
    New-Item -ItemType Directory -Path $StateDirectory -Force | Out-Null
    $State | ConvertTo-Json | Set-Content -LiteralPath $StatePath -Encoding UTF8

    try {
        $Packages = if ($OldPackages) { @($OldPackages.Split(',')) } else { @() }
        $Values = if ($OldValues) { @($OldValues.Split(',')) } else { @() }
        if ($Packages.Count -ne $Values.Count) {
            throw 'Existing ANGLE package/value settings have different entry counts; refusing to rewrite them.'
        }
        $Index = [Array]::IndexOf($Packages, $PackageName)
        if ($Index -ge 0) {
            $Values[$Index] = 'angle'
        } else {
            $Packages += $PackageName
            $Values += 'angle'
        }
        $NewPackages = $Packages -join ','
        $NewValues = $Values -join ','
        Set-GlobalSetting 'angle_gl_driver_selection_pkgs' $NewPackages
        Set-GlobalSetting 'angle_gl_driver_selection_values' $NewValues
        if ((Get-GlobalSetting 'angle_gl_driver_selection_pkgs') -ne $NewPackages -or
            (Get-GlobalSetting 'angle_gl_driver_selection_values') -ne $NewValues) {
            throw 'ANGLE global settings did not read back exactly after update.'
        }
        [void](Invoke-Adb @('shell', 'am', 'force-stop', $PackageName))
    } catch {
        try { Restore-OriginalSettings $State } catch { Write-Warning "Automatic rollback failed: $_" }
        Remove-Item -LiteralPath $StatePath -Force -ErrorAction SilentlyContinue
        throw
    }

    Write-Host "ANGLE selection enabled for $PackageName on $Serial." -ForegroundColor Yellow
    Write-Host 'Now start the MotionFG app and capture session. Confirm the log reports: OpenGL renderer: ANGLE (...).'
    Write-Host "After the profile run, restore the exact prior settings with: .\tools\Set-MotionFG-ANGLE.ps1 -Mode Restore"
} else {
    if (-not (Test-Path -LiteralPath $StatePath -PathType Leaf)) {
        throw "No ANGLE backup exists at $StatePath; refusing to guess the previous device settings."
    }
    $State = Get-Content -LiteralPath $StatePath -Raw | ConvertFrom-Json
    if ($State.serial -ne $Serial) {
        throw "ANGLE backup belongs to ADB device '$($State.serial)', not '$Serial'. Connect the original device before restoring."
    }
    if ($State.packageName -ne $PackageName) {
        throw "ANGLE backup belongs to package '$($State.packageName)', not '$PackageName'. Use the original package name to restore."
    }
    Restore-OriginalSettings $State
    [void](Invoke-Adb @('shell', 'am', 'force-stop', $PackageName))
    Remove-Item -LiteralPath $StatePath -Force
    Write-Host "Original ANGLE settings restored on $Serial." -ForegroundColor Green
}
