$ErrorActionPreference = 'Stop'

$root = (Resolve-Path -LiteralPath $PSScriptRoot).Path
$requiredMarkers = @('settings.gradle.kts', 'app/build.gradle.kts', 'gradlew.bat')
foreach ($marker in $requiredMarkers) {
    if (-not (Test-Path -LiteralPath (Join-Path $root $marker) -PathType Leaf)) {
        throw "Project marker '$marker' was not found. Extract this patch into the MotionFG project root."
    }
}

$manifest = Join-Path $root 'DELETE-FILES-M5.10.txt'
if (-not (Test-Path -LiteralPath $manifest -PathType Leaf)) {
    throw "Deletion manifest was not found: $manifest"
}

$rootPrefix = $root.TrimEnd([char[]]@([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar)) + [IO.Path]::DirectorySeparatorChar
$removed = 0
$missing = 0
$parents = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)

foreach ($line in Get-Content -LiteralPath $manifest) {
    $relative = $line.Trim()
    if ([string]::IsNullOrWhiteSpace($relative) -or $relative.StartsWith('#')) { continue }
    $relative = $relative.Replace('/', [IO.Path]::DirectorySeparatorChar)
    $target = [IO.Path]::GetFullPath((Join-Path $root $relative))
    if (-not $target.StartsWith($rootPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Unsafe deletion path rejected: $relative"
    }
    if (Test-Path -LiteralPath $target -PathType Leaf) {
        Remove-Item -LiteralPath $target -Force
        $removed++
        $parent = Split-Path -Parent $target
        while ($parent.StartsWith($rootPrefix, [StringComparison]::OrdinalIgnoreCase)) {
            [void]$parents.Add($parent)
            $parent = Split-Path -Parent $parent
        }
        Write-Host "Removed $relative"
    } else {
        $missing++
    }
}

foreach ($directory in ($parents | Sort-Object { $_.Length } -Descending)) {
    if (Test-Path -LiteralPath $directory -PathType Container) {
        $children = @(Get-ChildItem -LiteralPath $directory -Force)
        if ($children.Count -eq 0) { Remove-Item -LiteralPath $directory -Force }
    }
}

Write-Host "M5.10 cleanup complete: removed=$removed, already-absent=$missing"
Write-Host 'Next: run .\gradlew.bat :app:verifySource :app:test :app:lintRelease :app:assembleRelease'
