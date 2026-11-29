[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('baseline', 'candidate')]
    [string]$Label,
    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string]$Scenario,
    [ValidateRange(30, 3600)]
    [int]$DurationSeconds = 180,
    [ValidateSet('device-default', 'angle')]
    [string]$GraphicsBackend = 'device-default',
    [string]$OutputDirectory = '',
    [string]$Adb = 'adb'
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$CaptureRoot = Join-Path $ProjectRoot 'profile-captures'
if ([string]::IsNullOrWhiteSpace($OutputDirectory)) {
    $OutputDirectory = Join-Path $CaptureRoot $Label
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
    throw "ADB device is not ready (get-state='$DeviceState'). Check USB debugging and adb devices."
}

function Get-AdbText([string[]]$Arguments) {
    $Value = & $AdbPath @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "ADB command failed (exit=$LASTEXITCODE): adb $($Arguments -join ' ') :: $($Value -join ' ')"
    }
    return ($Value -join ' ').Trim()
}

$SafeScenario = [regex]::Replace($Scenario.Trim(), '[^A-Za-z0-9._-]+', '-')
$SafeScenario = $SafeScenario.Trim('-')
if ([string]::IsNullOrWhiteSpace($SafeScenario)) { throw 'Scenario contains no usable filename characters.' }
$Stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$Stem = "$Label-$SafeScenario-$Stamp"
$LogPath = Join-Path $OutputDirectory ($Stem + '.log')
$MetadataPath = Join-Path $OutputDirectory ($Stem + '-metadata.txt')
$ThermalPath = Join-Path $OutputDirectory ($Stem + '-thermal.txt')
$StderrPath = Join-Path $OutputDirectory ($Stem + '-adb-stderr.txt')
$DiagnosticPath = Join-Path $OutputDirectory ($Stem + '-diagnostic.txt')
$FallbackProfilePath = Join-Path $OutputDirectory ($Stem + '-fallback-profile.log')

$Metadata = [ordered]@{
    'label' = $Label
    'graphics.backend' = $GraphicsBackend
    'scenario' = $Scenario
    'capture.local_time' = (Get-Date).ToString('o')
    'duration_seconds' = $DurationSeconds
    'device.model' = Get-AdbText @('shell', 'getprop', 'ro.product.model')
    'device.manufacturer' = Get-AdbText @('shell', 'getprop', 'ro.product.manufacturer')
    'build.fingerprint' = Get-AdbText @('shell', 'getprop', 'ro.build.fingerprint')
    'android.release' = Get-AdbText @('shell', 'getprop', 'ro.build.version.release')
    'android.sdk' = Get-AdbText @('shell', 'getprop', 'ro.build.version.sdk')
    'display.size' = Get-AdbText @('shell', 'wm', 'size')
    'display.density' = Get-AdbText @('shell', 'wm', 'density')
    'display.peak_refresh_rate' = Get-AdbText @('shell', 'settings', 'get', 'system', 'peak_refresh_rate')
    'display.min_refresh_rate' = Get-AdbText @('shell', 'settings', 'get', 'system', 'min_refresh_rate')
    'battery.snapshot' = Get-AdbText @('shell', 'dumpsys', 'battery')
    'thermal.snapshot_file' = [IO.Path]::GetFileName($ThermalPath)
}
$Thermal = & $AdbPath shell dumpsys thermalservice 2>&1
$ThermalExit = $LASTEXITCODE
if ($ThermalExit -ne 0 -or @($Thermal).Count -eq 0) {
    throw "Could not capture thermalservice snapshot (exit=$ThermalExit)."
}
Set-Content -LiteralPath $ThermalPath -Value ($Thermal -join [Environment]::NewLine) -Encoding UTF8
if ((Get-Item -LiteralPath $ThermalPath).Length -eq 0) {
    throw "Thermalservice snapshot is empty: $ThermalPath"
}

$PriorRendererLines = @(& $AdbPath logcat -d -v threadtime -s 'MotionFG:I' 2>&1 | Where-Object { $_ -match 'OpenGL renderer:' })
& $AdbPath logcat -c 2>$null
if ($LASTEXITCODE -ne 0) { throw 'Could not clear logcat buffer.' }
$Process = Start-Process -FilePath $AdbPath -ArgumentList @('logcat', '-v', 'threadtime', '-s', 'MotionFG:I') `
    -NoNewWindow -PassThru -RedirectStandardOutput $LogPath -RedirectStandardError $StderrPath
try {
    Start-Sleep -Seconds $DurationSeconds
} finally {
    if (-not $Process.HasExited) {
        Stop-Process -Id $Process.Id -Force -ErrorAction SilentlyContinue
        Wait-Process -Id $Process.Id -Timeout 5 -ErrorAction SilentlyContinue
    }
}

if (-not (Test-Path -LiteralPath $LogPath -PathType Leaf)) { throw "Capture log was not created: $LogPath" }
$ProfilePattern = 'Pipeline profile \(5s, CPU call times except gpuComplete\):'
$HeartbeatPattern = 'Pipeline heartbeat \(5s\):'
$ProfilerWindows = @(Select-String -LiteralPath $LogPath -Pattern $ProfilePattern).Count
$HeartbeatWindows = @(Select-String -LiteralPath $LogPath -Pattern $HeartbeatPattern).Count
$FallbackProfileLines = 0
$FallbackHeartbeatLines = 0
$FallbackLogcatExit = 'not-run'

# ADB's live reader can occasionally leave the redirected file empty/truncated
# even though matching records remain in the device log buffers. On a short
# capture, inspect the retained ring buffer once, without changing device state.
if ($ProfilerWindows -lt 3) {
    $FallbackDump = @(& $AdbPath logcat -d -v threadtime 2>&1)
    $FallbackLogcatExit = $LASTEXITCODE
    $FallbackProfiles = @($FallbackDump | Where-Object { $_ -match $ProfilePattern })
    $FallbackHeartbeats = @($FallbackDump | Where-Object { $_ -match $HeartbeatPattern })
    $FallbackProfileLines = $FallbackProfiles.Count
    $FallbackHeartbeatLines = $FallbackHeartbeats.Count
    if ($FallbackProfiles.Count -gt 0) {
        Set-Content -LiteralPath $FallbackProfilePath -Value $FallbackProfiles -Encoding UTF8
        $SeenProfileLines = @{}
        foreach ($ExistingLine in (Get-Content -LiteralPath $LogPath -ErrorAction SilentlyContinue)) {
            if ($ExistingLine -match $ProfilePattern) { $SeenProfileLines[$ExistingLine] = $true }
        }
        $RecoveredProfileLines = @($FallbackProfiles | Where-Object {
            if (-not $SeenProfileLines.ContainsKey([string]$_)) {
                $SeenProfileLines[[string]$_] = $true
                $true
            } else { $false }
        })
        if ($RecoveredProfileLines.Count -gt 0) {
            Add-Content -LiteralPath $LogPath -Value $RecoveredProfileLines -Encoding UTF8
        }
        $ProfilerWindows = @(Select-String -LiteralPath $LogPath -Pattern $ProfilePattern).Count
    }

    $DiagnosticLines = @($FallbackDump | Where-Object {
        $_ -match 'MotionFG|profiler|Pipeline profile|Pipeline heartbeat'
    } | Select-Object -Last 100)
    $DiagnosticHeader = @(
        "Fallback logcat exit code: $FallbackLogcatExit",
        "Fallback profiler lines: $($FallbackProfiles.Count)",
        "Fallback heartbeat lines: $FallbackHeartbeatLines",
        "Live heartbeat windows: $HeartbeatWindows",
        "Recovered profiler windows in capture log: $ProfilerWindows",
        'Relevant retained logcat lines (last 100):'
    )
    Set-Content -LiteralPath $DiagnosticPath -Value ($DiagnosticHeader + $DiagnosticLines) -Encoding UTF8
}

$RendererLines = @($PriorRendererLines)
$RendererLines += @(Get-Content -LiteralPath $LogPath -ErrorAction SilentlyContinue | Where-Object { $_ -match 'OpenGL renderer:' })
$RendererLine = $RendererLines | Select-Object -Last 1
if ([string]::IsNullOrWhiteSpace([string]$RendererLine)) {
    throw "No OpenGL renderer identity was observed. Start or restart a MotionFG capture session during this profile window, then repeat. Log: $LogPath"
}
$Renderer = ([regex]::Match([string]$RendererLine, 'OpenGL renderer:\s*(?<renderer>.+)$')).Groups['renderer'].Value.Trim()
if ([string]::IsNullOrWhiteSpace($Renderer)) {
    throw "Could not parse the active OpenGL renderer from: $RendererLine"
}
if ($GraphicsBackend -eq 'angle' -and $Renderer -notmatch '\bANGLE\b') {
    throw "ANGLE was requested but the app reported renderer '$Renderer'. Do not treat this run as ANGLE/Vulkan. Restore device settings and verify Android/ANGLE availability."
}
$Metadata['graphics.renderer'] = $Renderer
$Metadata['graphics.renderer_observed'] = 'true'
$Metadata['profiler_windows'] = $ProfilerWindows
$Metadata['fallback_logcat_exit'] = $FallbackLogcatExit
$Metadata['fallback_profiler_lines'] = $FallbackProfileLines
$Metadata['heartbeat_windows'] = $HeartbeatWindows
$Metadata['fallback_heartbeat_lines'] = $FallbackHeartbeatLines
if ($ProfilerWindows -lt 3) { $Metadata['diagnostic_file'] = [IO.Path]::GetFileName($DiagnosticPath) }
$Metadata.GetEnumerator() | ForEach-Object { "{0}={1}" -f $_.Key, ($_.Value -replace '[\r\n]+', ' ') } |
    Set-Content -LiteralPath $MetadataPath -Encoding UTF8
if ($ProfilerWindows -lt 3) {
    $HeartbeatEvidence = $HeartbeatWindows + $FallbackHeartbeatLines
    if ($HeartbeatEvidence -gt 0) {
        $Reason = "MotionEngine heartbeat was observed ($HeartbeatEvidence line(s)), but fewer than three profiler sample windows were emitted. Check engine{surface,window,gpu,suspended,demo,size} in the diagnostic log."
    } else {
        $Reason = 'No MotionEngine heartbeat or profiler sample was found; verify the active app/session and logcat tag/permissions.'
    }
    throw "Only $ProfilerWindows five-second profiler windows were captured; at least 3 are required. $Reason Diagnostic log: $DiagnosticPath. Files retained at $OutputDirectory"
}

Write-Host "Capture complete: $LogPath" -ForegroundColor Green
Write-Host "Metadata: $MetadataPath"
Write-Host "Thermal snapshot: $ThermalPath"
Write-Host "Profiler windows: $ProfilerWindows"
Write-Host "Heartbeat windows: $HeartbeatWindows (fallback: $FallbackHeartbeatLines)"
if (Test-Path -LiteralPath $FallbackProfilePath) { Write-Host "Recovered profile lines: $FallbackProfilePath" }
