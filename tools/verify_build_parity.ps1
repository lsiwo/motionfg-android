# Native Windows parity entry point. The build itself uses SDK .exe/.bat tools,
# avoiding WSL's lossy C:\... argument translation.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

$PythonCommand = Get-Command 'python' -ErrorAction SilentlyContinue | Select-Object -First 1
if ($null -ne $PythonCommand -and -not [string]::IsNullOrWhiteSpace($PythonCommand.Source)) {
    $Python = $PythonCommand.Source
    $PythonPrefix = @()
} else {
    $PythonCommand = Get-Command 'py' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $PythonCommand -or [string]::IsNullOrWhiteSpace($PythonCommand.Source)) {
        throw "Python 3 was not found in PATH. Install Python 3 or the Python launcher."
    }
    $Python = $PythonCommand.Source
    $PythonPrefix = @('-3')
}

& (Join-Path $PSScriptRoot 'build_legacy.ps1')
$LegacyApk = Join-Path $ProjectRoot 'out/MotionFG-legacy.apk'
if (-not (Test-Path -LiteralPath $LegacyApk -PathType Leaf)) {
    throw "Legacy build did not create the expected APK: $LegacyApk"
}

$PythonArgs = $PythonPrefix + @(
    (Join-Path $PSScriptRoot 'compare_build_parity.py'),
    '--legacy-apk', (Join-Path $ProjectRoot 'out/MotionFG-legacy.apk'),
    '--gradle-apk', (Join-Path $ProjectRoot 'app/build/outputs/apk/debug/app-debug.apk'),
    '--legacy-classes', (Join-Path $ProjectRoot 'out/build/classes'),
    '--gradle-classes', (Join-Path $ProjectRoot 'app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes'),
    '--java-sources', (Join-Path $ProjectRoot 'app/java/dev/lsiwo/motionfg')
)
& $Python @PythonArgs
if ($LASTEXITCODE -ne 0) { throw "Build parity comparison failed with exit code $LASTEXITCODE." }
