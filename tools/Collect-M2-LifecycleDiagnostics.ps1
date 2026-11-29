[CmdletBinding()]
param(
    [ValidateRange(60, 7200)]
    [int]$DurationSeconds = 1800,
    [switch]$WaitForEnter,
    [string]$PackageId = 'dev.lsiwo.motionfg',
    [string]$OutputDirectory = '',
    [string]$Adb = 'adb'
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($OutputDirectory)) {
    $Stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $OutputDirectory = Join-Path $ProjectRoot (Join-Path 'm2-captures' $Stamp)
}
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null

if (Test-Path -LiteralPath $Adb -PathType Leaf) {
    $AdbPath = (Resolve-Path -LiteralPath $Adb).Path
} else {
    $AdbCommand = Get-Command $Adb -ErrorAction Stop
    $AdbPath = $AdbCommand.Source
}

$DeviceState = (& $AdbPath get-state 2>$null | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $DeviceState -ne 'device') {
    throw "ADB device is not ready (get-state='$DeviceState'). Connect one device and enable USB debugging."
}

$PackagePath = & $AdbPath shell pm path $PackageId 2>&1
if ($LASTEXITCODE -ne 0 -or -not (($PackagePath -join "`n") -match '^package:')) {
    throw "Package '$PackageId' is not installed on the connected device. Build and install the debug APK first."
}

function Save-AdbSnapshot([string]$Name, [string[]]$Arguments) {
    $Path = Join-Path $OutputDirectory ($Name + '.txt')
    $Value = & $AdbPath @Arguments 2>&1
    $ExitCode = $LASTEXITCODE
    $Lines = @($Value)
    if ($ExitCode -ne 0) {
        $Lines += "[adb exit code: $ExitCode]"
    }
    Set-Content -LiteralPath $Path -Value $Lines -Encoding UTF8
    Write-Host "Saved $Name"
}

function Save-SnapshotSet([string]$Phase) {
    Save-AdbSnapshot "$Phase-meminfo" @('shell', 'dumpsys', 'meminfo', $PackageId)
    Save-AdbSnapshot "$Phase-window" @('shell', 'dumpsys', 'window')
    Save-AdbSnapshot "$Phase-gfxinfo" @('shell', 'dumpsys', 'gfxinfo', $PackageId)
    Save-AdbSnapshot "$Phase-surfaceflinger-latency" @('shell', 'dumpsys', 'SurfaceFlinger', '--latency')
    Save-AdbSnapshot "$Phase-media-projection" @('shell', 'dumpsys', 'media_projection')
    Save-AdbSnapshot "$Phase-exit-info" @('shell', 'dumpsys', 'activity', 'exit-info', $PackageId)
    Save-AdbSnapshot "$Phase-thermal" @('shell', 'dumpsys', 'thermalservice')
    Save-AdbSnapshot "$Phase-battery" @('shell', 'dumpsys', 'battery')
    Save-AdbSnapshot "$Phase-display" @('shell', 'dumpsys', 'display')
    Save-AdbSnapshot "$Phase-process" @('shell', 'sh', '-c', "pidof $PackageId")
}

$Metadata = @(
    "capture.started=$(Get-Date -Format o)",
    "device.serial=$((& $AdbPath get-serialno 2>&1) -join ' ')",
    "device.model=$((& $AdbPath shell getprop ro.product.model 2>&1) -join ' ')",
    "device.manufacturer=$((& $AdbPath shell getprop ro.product.manufacturer 2>&1) -join ' ')",
    "device.fingerprint=$((& $AdbPath shell getprop ro.build.fingerprint 2>&1) -join ' ')",
    "android.release=$((& $AdbPath shell getprop ro.build.version.release 2>&1) -join ' ')",
    "android.sdk=$((& $AdbPath shell getprop ro.build.version.sdk 2>&1) -join ' ')",
    "display.size=$((& $AdbPath shell wm size 2>&1) -join ' ')",
    "display.density=$((& $AdbPath shell wm density 2>&1) -join ' ')",
    "display.peak_refresh_rate=$((& $AdbPath shell settings get system peak_refresh_rate 2>&1) -join ' ')",
    "display.min_refresh_rate=$((& $AdbPath shell settings get system min_refresh_rate 2>&1) -join ' ')",
    "package=$PackageId",
    "duration_seconds=$DurationSeconds",
    "wait_for_enter=$WaitForEnter"
)
Set-Content -LiteralPath (Join-Path $OutputDirectory 'metadata.txt') -Value $Metadata -Encoding UTF8

Save-SnapshotSet 'before'
& $AdbPath shell dumpsys gfxinfo $PackageId reset | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Warning 'Could not reset gfxinfo counters; before/after snapshots are still retained.' }
& $AdbPath logcat -c 2>$null
if ($LASTEXITCODE -ne 0) { throw 'Could not clear the logcat buffers.' }

$LogPath = Join-Path $OutputDirectory 'lifecycle-logcat.txt'
$StderrPath = Join-Path $OutputDirectory 'logcat-stderr.txt'
$LogcatArguments = @(
    'logcat', '-b', 'main', '-b', 'system', '-b', 'crash', '-v', 'threadtime',
    '-s', 'MotionFG:I', 'AndroidRuntime:E', 'ActivityTaskManager:W', 'WindowManager:W'
)
$LogcatProcess = Start-Process -FilePath $AdbPath -ArgumentList $LogcatArguments `
    -NoNewWindow -PassThru -RedirectStandardOutput $LogPath -RedirectStandardError $StderrPath

try {
    Write-Host ''
    Write-Host 'M2 diagnostic capture is running.' -ForegroundColor Green
    Write-Host "Output folder: $OutputDirectory"
    Write-Host 'Perform the lifecycle scenarios while this window remains open.'
    if ($WaitForEnter) {
        [void](Read-Host 'Press ENTER after the test sequence is complete')
    } else {
        Write-Host "Automatic capture ends in $DurationSeconds seconds."
        Start-Sleep -Seconds $DurationSeconds
    }
} finally {
    if ($null -ne $LogcatProcess -and -not $LogcatProcess.HasExited) {
        Stop-Process -Id $LogcatProcess.Id -Force -ErrorAction SilentlyContinue
        Wait-Process -Id $LogcatProcess.Id -Timeout 5 -ErrorAction SilentlyContinue
    }
}

Save-SnapshotSet 'after'
$Tail = & $AdbPath logcat -b crash -d -v threadtime 2>&1
Set-Content -LiteralPath (Join-Path $OutputDirectory 'crash-buffer-after.txt') -Value @($Tail) -Encoding UTF8
Add-Content -LiteralPath (Join-Path $OutputDirectory 'metadata.txt') -Value "capture.finished=$(Get-Date -Format o)" -Encoding UTF8

$ZipPath = $OutputDirectory.TrimEnd([IO.Path]::DirectorySeparatorChar) + '.zip'
if (Test-Path -LiteralPath $ZipPath) { Remove-Item -LiteralPath $ZipPath -Force }
Compress-Archive -Path (Join-Path $OutputDirectory '*') -DestinationPath $ZipPath -CompressionLevel Optimal

Write-Host ''
Write-Host "M2 diagnostics collected: $ZipPath" -ForegroundColor Green
Write-Host 'Review the logs for private information before sharing the ZIP.'
