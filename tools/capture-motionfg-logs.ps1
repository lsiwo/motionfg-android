[CmdletBinding()]
param(
    [string]$Serial = "",
    [string]$OutputDirectory = "logs"
)

$ErrorActionPreference = "Stop"
$adb = Get-Command adb -ErrorAction SilentlyContinue
if (-not $adb) {
    throw "adb was not found. Install Android Platform Tools and add adb to PATH."
}

New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$logPath = Join-Path $OutputDirectory "motionfg-$stamp.log"

$deviceArgs = @()
if ($Serial.Trim()) { $deviceArgs += @("-s", $Serial.Trim()) }

Write-Host "Capturing Motion FG Logcat messages to: $logPath"
Write-Host "Reproduce the issue, then press Ctrl+C to stop."
Write-Host "Only the MotionFG tag is collected; screen pixels are not logged."

& $adb.Source @deviceArgs logcat -v threadtime -s MotionFG:V 2>&1 |
    Tee-Object -FilePath $logPath

Write-Host "Log saved: $logPath"
