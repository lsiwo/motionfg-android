# Native Windows port of build.sh, used only for Gradle/build.sh parity checks.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
# Keep Python diagnostics UTF-8 when the checkout path contains non-ASCII
# characters that the host ANSI code page cannot represent.
$env:PYTHONUTF8 = '1'
$env:PYTHONIOENCODING = 'utf-8'

$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Sdk = $env:ANDROID_HOME
if ([string]::IsNullOrWhiteSpace($Sdk)) { $Sdk = $env:ANDROID_SDK_ROOT }
if ([string]::IsNullOrWhiteSpace($Sdk)) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$Sdk = [System.IO.Path]::GetFullPath($Sdk)
$ApiLevel = if ($env:ANDROID_API_LEVEL) { $env:ANDROID_API_LEVEL } else { '37' }
$BuildToolsVersion = if ($env:ANDROID_BUILD_TOOLS_VERSION) { $env:ANDROID_BUILD_TOOLS_VERSION } else { '36.0.0' }
$Tools = if ($env:ANDROID_BUILD_TOOLS) { $env:ANDROID_BUILD_TOOLS } else { Join-Path $Sdk ("build-tools\$BuildToolsVersion") }
$AndroidJar = $env:ANDROID_JAR
if ([string]::IsNullOrWhiteSpace($AndroidJar)) {
    $PythonCommand = Get-Command 'python' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -ne $PythonCommand -and -not [string]::IsNullOrWhiteSpace($PythonCommand.Source)) {
        $Python = $PythonCommand.Source
        $PythonPrefix = @()
    } else {
        $PythonCommand = Get-Command 'py' -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -eq $PythonCommand -or [string]::IsNullOrWhiteSpace($PythonCommand.Source)) {
            throw 'Python 3 was not found in PATH. Install Python 3 or set ANDROID_JAR explicitly.'
        }
        $Python = $PythonCommand.Source
        $PythonPrefix = @('-3')
    }
    $Resolver = Join-Path $PSScriptRoot 'resolve_android_platform.py'
    $ResolverOutput = & $Python @PythonPrefix $Resolver $Sdk $ApiLevel
    $ResolverExitCode = $LASTEXITCODE
    if ($ResolverExitCode -ne 0) {
        throw "Could not resolve Android SDK Platform $ApiLevel under '$Sdk'. Set ANDROID_JAR to an explicit android.jar path if needed."
    }
    $AndroidJar = (($ResolverOutput | Select-Object -Last 1) -as [string]).Trim()
}
$AndroidJar = [System.IO.Path]::GetFullPath($AndroidJar)
$OutputApk = Join-Path $ProjectRoot 'out\MotionFG-legacy.apk'
$BuildRoot = Join-Path $ProjectRoot 'out\build'

function Resolve-CommandPath([string]$Name) {
    $command = Get-Command $Name -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $command -or [string]::IsNullOrWhiteSpace($command.Source)) {
        throw "Required command '$Name' was not found in PATH. Install JDK 17+ and ensure '$Name' is on PATH."
    }
    return $command.Source
}

function Invoke-Checked([string]$FilePath, [string[]]$Arguments, [string]$WorkingDirectory = $ProjectRoot) {
    Write-Host (('> ' + $FilePath + ' ' + ($Arguments -join ' '))) -ForegroundColor DarkGray
    Push-Location -LiteralPath $WorkingDirectory
    try {
        & $FilePath @Arguments
        $code = $LASTEXITCODE
    } finally {
        Pop-Location
    }
    if ($code -ne 0) {
        throw "Command failed with exit code ${code}: $FilePath"
    }
}

function Get-ProjectRelativePath([string]$Path) {
    $full = [System.IO.Path]::GetFullPath($Path)
    $base = [System.IO.Path]::GetFullPath($ProjectRoot)
    if (-not $base.EndsWith([System.IO.Path]::DirectorySeparatorChar)) {
        $base += [System.IO.Path]::DirectorySeparatorChar
    }
    if (-not $full.StartsWith($base, [System.StringComparison]::OrdinalIgnoreCase)) {
        return $full
    }
    $baseUri = New-Object System.Uri($base)
    $fullUri = New-Object System.Uri($full)
    $relative = [System.Uri]::UnescapeDataString($baseUri.MakeRelativeUri($fullUri).ToString())
    return $relative.Replace('\', '/')
}

$StageRoot = $null

try {
    $Aapt2 = Join-Path $Tools 'aapt2.exe'
    $D8 = Join-Path $Tools 'd8.bat'
    $Zipalign = Join-Path $Tools 'zipalign.exe'
    $ApkSigner = Join-Path $Tools 'apksigner.bat'
    $SystemModulesJar = Join-Path (Split-Path -Parent $AndroidJar) 'core-for-system-modules.jar'
    foreach ($required in @($AndroidJar, $SystemModulesJar, $Aapt2, $D8, $Zipalign, $ApkSigner)) {
        if (-not (Test-Path -LiteralPath $required -PathType Leaf)) {
            throw "Required Android SDK file is missing: $required. Install platform $ApiLevel and Build Tools $BuildToolsVersion."
        }
    }

    $Java = Resolve-CommandPath 'java'
    $Javac = Resolve-CommandPath 'javac'
    $Jar = Resolve-CommandPath 'jar'
    $Keytool = Resolve-CommandPath 'keytool'
    $PythonCommand = Get-Command 'python' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $PythonCommand -or [string]::IsNullOrWhiteSpace($PythonCommand.Source)) {
        throw 'Python 3 was not found in PATH; it is required to create the Android JDK system image.'
    }
    $Python = $PythonCommand.Source

    $env:MOTION_FG_STORE_PASS = if ($env:MOTION_FG_STORE_PASS) { $env:MOTION_FG_STORE_PASS } else { 'android' }
    $env:MOTION_FG_KEY_PASS = if ($env:MOTION_FG_KEY_PASS) { $env:MOTION_FG_KEY_PASS } else { $env:MOTION_FG_STORE_PASS }
    $KeyStore = if ($env:MOTION_FG_KEYSTORE) { $env:MOTION_FG_KEYSTORE } else { Join-Path $ProjectRoot 'out\signing\motionfg-local.p12' }
    $KeyAlias = if ($env:MOTION_FG_KEY_ALIAS) { $env:MOTION_FG_KEY_ALIAS } else { 'motionfg' }
    if ($env:MOTION_FG_KEYSTORE -and -not (Test-Path -LiteralPath $KeyStore -PathType Leaf)) {
        throw 'MOTION_FG_KEYSTORE does not point to an existing signing key.'
    }

    $OutDir = Split-Path -Parent $OutputApk
    New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
    if (Test-Path -LiteralPath $BuildRoot) { Remove-Item -LiteralPath $BuildRoot -Recurse -Force }
    New-Item -ItemType Directory -Path (Join-Path $BuildRoot 'gen') -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $BuildRoot 'classes') -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $BuildRoot 'dex') -Force | Out-Null

    $Compiled = Join-Path $BuildRoot 'compiled.zip'
    $ManifestOutput = Join-Path $BuildRoot 'AndroidManifest.xml'
    $ResourcesApk = Join-Path $BuildRoot 'resources.apk'
    $JavaJar = Join-Path $BuildRoot 'java.jar'
    $AlignedApk = Join-Path $BuildRoot 'aligned.apk'
    $GeneratedJava = Join-Path $BuildRoot 'gen'
    $ClassesDir = Join-Path $BuildRoot 'classes'
    $DexDir = Join-Path $BuildRoot 'dex'

    # aapt2 36.0.0 silently compiles zero resources when --dir points at a
    # relative path, and the Windows launcher mangles absolute non-ASCII paths.
    # Stage the resource inputs under an ASCII temporary directory and invoke
    # aapt2 with plain relative names there.
    $StageRoot = Join-Path ([System.IO.Path]::GetTempPath()) ('motionfg-legacy-' + [guid]::NewGuid().ToString('N'))
    $StageRes = Join-Path $StageRoot 'res'
    $StageAssets = Join-Path $StageRoot 'assets'
    $StageManifest = Join-Path $StageRoot 'AndroidManifest.xml'
    New-Item -ItemType Directory -Path $StageRoot -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $ProjectRoot 'app/res') -Destination $StageRes -Recurse
    Copy-Item -LiteralPath (Join-Path $ProjectRoot 'app/assets') -Destination $StageAssets -Recurse

    Invoke-Checked -FilePath $Aapt2 -Arguments @('compile', '--dir', 'res', '-o', 'compiled.zip') -WorkingDirectory $StageRoot

    # Keep package metadata and generated R.java namespace aligned with Gradle.
    $GradleBuildText = [System.IO.File]::ReadAllText((Join-Path $ProjectRoot 'app/build.gradle.kts'), [System.Text.Encoding]::UTF8)
    $ApplicationIdMatch = [regex]::Match($GradleBuildText, '(?m)^\s*applicationId\s*=\s*"(?<value>[^"]+)"\s*$')
    $ApplicationIdSuffixMatch = [regex]::Match($GradleBuildText, '(?m)^\s*applicationIdSuffix\s*=\s*"(?<value>[^"]*)"\s*$')
    $NamespaceMatch = [regex]::Match($GradleBuildText, '(?m)^\s*namespace\s*=\s*"(?<value>[^"]+)"\s*$')
    $VersionCodeMatch = [regex]::Match($GradleBuildText, '(?m)^\s*versionCode\s*=\s*(?<value>[1-9][0-9]*)\s*$')
    $VersionNameMatch = [regex]::Match($GradleBuildText, '(?m)^\s*versionName\s*=\s*"(?<value>[^"]+)"\s*$')
    if (-not $ApplicationIdMatch.Success -or -not $NamespaceMatch.Success -or
        -not $VersionCodeMatch.Success -or -not $VersionNameMatch.Success) {
        throw 'Cannot read applicationId/namespace/versionCode/versionName from app/build.gradle.kts.'
    }
    $ApplicationId = $ApplicationIdMatch.Groups['value'].Value
    $ApplicationIdSuffix = if ($ApplicationIdSuffixMatch.Success) { $ApplicationIdSuffixMatch.Groups['value'].Value } else { '' }
    $PackageName = $ApplicationId + $ApplicationIdSuffix
    $Namespace = $NamespaceMatch.Groups['value'].Value
    $VersionCode = $VersionCodeMatch.Groups['value'].Value
    $VersionName = $VersionNameMatch.Groups['value'].Value

    $ManifestText = [System.IO.File]::ReadAllText((Join-Path $ProjectRoot 'app/AndroidManifest.xml'), [System.Text.Encoding]::UTF8)
    $ManifestMatch = [regex]::Match($ManifestText, '(?s)<manifest\b[^>]*>')
    if (-not $ManifestMatch.Success) { throw 'Cannot locate the manifest root element.' }
    $Opening = $ManifestMatch.Value
    if ($Opening -match '\bpackage\s*=') { throw 'Source manifest must not define package; use Gradle namespace.' }
    $Replacement = $Opening.Substring(0, $Opening.Length - 1) + (' package="{0}">' -f $PackageName)
    $ManifestText = $ManifestText.Substring(0, $ManifestMatch.Index) + $Replacement + $ManifestText.Substring($ManifestMatch.Index + $ManifestMatch.Length)
    $Utf8NoBom = New-Object -TypeName System.Text.UTF8Encoding -ArgumentList $false
    [System.IO.File]::WriteAllText($StageManifest, $ManifestText, $Utf8NoBom)
    Copy-Item -LiteralPath $StageManifest -Destination $ManifestOutput -Force

    Invoke-Checked -FilePath $Aapt2 -Arguments @(
        'link', '-I', $AndroidJar, '--manifest', 'AndroidManifest.xml',
        '--java', 'gen', '--custom-package', $Namespace, '-A', 'assets',
        '--min-sdk-version', '34', '--target-sdk-version', '35',
        '--version-code', $VersionCode, '--version-name', $VersionName,
        '-o', 'resources.apk', 'compiled.zip'
    ) -WorkingDirectory $StageRoot
    Copy-Item -LiteralPath (Join-Path $StageRoot 'resources.apk') -Destination $ResourcesApk -Force
    Copy-Item -Path (Join-Path $StageRoot 'gen/*') -Destination $GeneratedJava -Recurse -Force

    $SourceFiles = @(
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'app/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'legacy/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath $GeneratedJava -Filter '*.java' -File -Recurse
    ) | Sort-Object -Property FullName | ForEach-Object { Get-ProjectRelativePath $_.FullName }
    if ($SourceFiles.Count -eq 0) { throw 'No Java source files were found for the legacy build.' }
    $AndroidJdkImage = Join-Path $BuildRoot 'android-jdk-image'
    $JdkImageBuilder = Join-Path $PSScriptRoot 'build_android_jdk_image.py'
    Invoke-Checked -FilePath $Python -Arguments @(
        $JdkImageBuilder, '--system-modules-jar', $SystemModulesJar,
        '--javac', $Javac, '--output', (Get-ProjectRelativePath $AndroidJdkImage)
    )
    $JavacArgs = @(
        '-source', '11', '-target', '11', '--system', (Get-ProjectRelativePath $AndroidJdkImage),
        '-classpath', $AndroidJar, '-encoding', 'UTF-8', '-proc:none',
        '-d', (Get-ProjectRelativePath $ClassesDir)
    ) + $SourceFiles
    Invoke-Checked -FilePath $Javac -Arguments $JavacArgs

    Invoke-Checked -FilePath $Jar -Arguments @('-cf', (Get-ProjectRelativePath $JavaJar),
        '-C', (Get-ProjectRelativePath $ClassesDir), '.')
    Invoke-Checked -FilePath $D8 -Arguments @('--release', '--min-api', '34', '--lib', $AndroidJar,
        '--output', (Get-ProjectRelativePath $DexDir), (Get-ProjectRelativePath $JavaJar))

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $Archive = [System.IO.Compression.ZipFile]::Open($ResourcesApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $DexFiles = @(Get-ChildItem -LiteralPath $DexDir -Filter 'classes*.dex' -File | Sort-Object -Property Name)
        if ($DexFiles.Count -eq 0) { throw 'D8 produced no classes*.dex files.' }
        foreach ($DexFile in $DexFiles) {
            $Entry = $Archive.CreateEntry($DexFile.Name, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = [System.IO.File]::OpenRead($DexFile.FullName)
            $OutputStream = $Entry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
        }

        # AAPT2 on Windows can serialize relative asset paths with backslashes.
        # AssetManager.open() uses slash-separated names, so normalize these ZIP
        # entry names before alignment and signing. The asset bytes stay unchanged.
        $AssetEntries = @($Archive.Entries | Where-Object {
            ($_.FullName.StartsWith('assets/', [System.StringComparison]::Ordinal) -or
             $_.FullName.StartsWith('assets\', [System.StringComparison]::Ordinal)) -and
            $_.FullName.Contains('\')
        })
        foreach ($AssetEntry in $AssetEntries) {
            $NormalizedName = $AssetEntry.FullName.Replace('\', '/')
            if ($null -ne $Archive.GetEntry($NormalizedName)) {
                throw "Asset path normalization would create a duplicate ZIP entry: $NormalizedName"
            }
            $NormalizedEntry = $Archive.CreateEntry($NormalizedName, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = $AssetEntry.Open()
            $OutputStream = $NormalizedEntry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
            $AssetEntry.Delete()
        }
    }
    finally { $Archive.Dispose() }

    Invoke-Checked -FilePath $Zipalign -Arguments @('4', (Get-ProjectRelativePath $ResourcesApk),
        (Get-ProjectRelativePath $AlignedApk))
    $KeyStoreArg = $KeyStore
    if ([System.IO.Path]::GetFullPath($KeyStore).StartsWith($ProjectRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        $KeyStoreArg = Get-ProjectRelativePath $KeyStore
    }
    if (-not (Test-Path -LiteralPath $KeyStore)) {
        if (-not $env:MOTION_FG_KEYSTORE) { New-Item -ItemType Directory -Path (Split-Path -Parent $KeyStore) -Force | Out-Null }
        Invoke-Checked -FilePath $Keytool -Arguments @(
            '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', $KeyStoreArg,
            '-storepass:env', 'MOTION_FG_STORE_PASS', '-keypass:env', 'MOTION_FG_KEY_PASS', '-alias', $KeyAlias,
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-dname', 'CN=Motion FG Local Build'
        )
    }
    $SignedApk = Join-Path $OutDir ('.motionfg-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        Invoke-Checked -FilePath $ApkSigner -Arguments @(
            'sign', '--ks', $KeyStoreArg, '--ks-key-alias', $KeyAlias,
            '--ks-pass', 'env:MOTION_FG_STORE_PASS', '--key-pass', 'env:MOTION_FG_KEY_PASS',
            '--debuggable-apk-permitted', 'false', '--v4-signing-enabled', 'false',
            '--out', (Get-ProjectRelativePath $SignedApk), (Get-ProjectRelativePath $AlignedApk)
        )
        Invoke-Checked -FilePath $ApkSigner -Arguments @('verify', (Get-ProjectRelativePath $SignedApk))
        Move-Item -LiteralPath $SignedApk -Destination $OutputApk -Force
    }
    finally {
        if (Test-Path -LiteralPath $SignedApk) { Remove-Item -LiteralPath $SignedApk -Force }
    }

    Write-Host "Legacy Windows APK created: $OutputApk" -ForegroundColor Green
    Write-Host "Intermediate files retained at: $BuildRoot"
}
catch {
    Write-Host ($_.ToString()) -ForegroundColor Red
    Write-Host "Legacy build intermediate files (if created) remain in: $BuildRoot" -ForegroundColor Yellow
    throw
}
finally {
    if (Test-Path -LiteralPath $StageRoot) {
        Remove-Item -LiteralPath $StageRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
)
    $ApplicationIdSuffixMatch = [regex]::Match($GradleBuildText, '(?m)^\s*applicationIdSuffix\s*=\s*"(?<value>[^"]*)"\s*
    [System.IO.File]::WriteAllText($StageManifest, $ManifestText, $Utf8NoBom)
    Copy-Item -LiteralPath $StageManifest -Destination $ManifestOutput -Force

    Invoke-Checked -FilePath $Aapt2 -Arguments @(
        'link', '-I', $AndroidJar, '--manifest', 'AndroidManifest.xml',
        '--java', 'gen', '-A', 'assets',
        '--min-sdk-version', '34', '--target-sdk-version', '35',
        '--version-code', $VersionCode, '--version-name', $VersionName,
        '-o', 'resources.apk', 'compiled.zip'
    ) -WorkingDirectory $StageRoot
    Copy-Item -LiteralPath (Join-Path $StageRoot 'resources.apk') -Destination $ResourcesApk -Force
    Copy-Item -Path (Join-Path $StageRoot 'gen/*') -Destination $GeneratedJava -Recurse -Force

    $SourceFiles = @(
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'app/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'legacy/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath $GeneratedJava -Filter '*.java' -File -Recurse
    ) | Sort-Object -Property FullName | ForEach-Object { Get-ProjectRelativePath $_.FullName }
    if ($SourceFiles.Count -eq 0) { throw 'No Java source files were found for the legacy build.' }
    $AndroidJdkImage = Join-Path $BuildRoot 'android-jdk-image'
    $JdkImageBuilder = Join-Path $PSScriptRoot 'build_android_jdk_image.py'
    Invoke-Checked -FilePath $Python -Arguments @(
        $JdkImageBuilder, '--system-modules-jar', $SystemModulesJar,
        '--javac', $Javac, '--output', (Get-ProjectRelativePath $AndroidJdkImage)
    )
    $JavacArgs = @(
        '-source', '11', '-target', '11', '--system', (Get-ProjectRelativePath $AndroidJdkImage),
        '-classpath', $AndroidJar, '-encoding', 'UTF-8', '-proc:none',
        '-d', (Get-ProjectRelativePath $ClassesDir)
    ) + $SourceFiles
    Invoke-Checked -FilePath $Javac -Arguments $JavacArgs

    Invoke-Checked -FilePath $Jar -Arguments @('-cf', (Get-ProjectRelativePath $JavaJar),
        '-C', (Get-ProjectRelativePath $ClassesDir), '.')
    Invoke-Checked -FilePath $D8 -Arguments @('--release', '--min-api', '34', '--lib', $AndroidJar,
        '--output', (Get-ProjectRelativePath $DexDir), (Get-ProjectRelativePath $JavaJar))

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $Archive = [System.IO.Compression.ZipFile]::Open($ResourcesApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $DexFiles = @(Get-ChildItem -LiteralPath $DexDir -Filter 'classes*.dex' -File | Sort-Object -Property Name)
        if ($DexFiles.Count -eq 0) { throw 'D8 produced no classes*.dex files.' }
        foreach ($DexFile in $DexFiles) {
            $Entry = $Archive.CreateEntry($DexFile.Name, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = [System.IO.File]::OpenRead($DexFile.FullName)
            $OutputStream = $Entry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
        }

        # AAPT2 on Windows can serialize relative asset paths with backslashes.
        # AssetManager.open() uses slash-separated names, so normalize these ZIP
        # entry names before alignment and signing. The asset bytes stay unchanged.
        $AssetEntries = @($Archive.Entries | Where-Object {
            ($_.FullName.StartsWith('assets/', [System.StringComparison]::Ordinal) -or
             $_.FullName.StartsWith('assets\', [System.StringComparison]::Ordinal)) -and
            $_.FullName.Contains('\')
        })
        foreach ($AssetEntry in $AssetEntries) {
            $NormalizedName = $AssetEntry.FullName.Replace('\', '/')
            if ($null -ne $Archive.GetEntry($NormalizedName)) {
                throw "Asset path normalization would create a duplicate ZIP entry: $NormalizedName"
            }
            $NormalizedEntry = $Archive.CreateEntry($NormalizedName, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = $AssetEntry.Open()
            $OutputStream = $NormalizedEntry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
            $AssetEntry.Delete()
        }
    }
    finally { $Archive.Dispose() }

    Invoke-Checked -FilePath $Zipalign -Arguments @('4', (Get-ProjectRelativePath $ResourcesApk),
        (Get-ProjectRelativePath $AlignedApk))
    $KeyStoreArg = $KeyStore
    if ([System.IO.Path]::GetFullPath($KeyStore).StartsWith($ProjectRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        $KeyStoreArg = Get-ProjectRelativePath $KeyStore
    }
    if (-not (Test-Path -LiteralPath $KeyStore)) {
        if (-not $env:MOTION_FG_KEYSTORE) { New-Item -ItemType Directory -Path (Split-Path -Parent $KeyStore) -Force | Out-Null }
        Invoke-Checked -FilePath $Keytool -Arguments @(
            '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', $KeyStoreArg,
            '-storepass:env', 'MOTION_FG_STORE_PASS', '-keypass:env', 'MOTION_FG_KEY_PASS', '-alias', $KeyAlias,
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-dname', 'CN=Motion FG Local Build'
        )
    }
    $SignedApk = Join-Path $OutDir ('.motionfg-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        Invoke-Checked -FilePath $ApkSigner -Arguments @(
            'sign', '--ks', $KeyStoreArg, '--ks-key-alias', $KeyAlias,
            '--ks-pass', 'env:MOTION_FG_STORE_PASS', '--key-pass', 'env:MOTION_FG_KEY_PASS',
            '--debuggable-apk-permitted', 'false', '--v4-signing-enabled', 'false',
            '--out', (Get-ProjectRelativePath $SignedApk), (Get-ProjectRelativePath $AlignedApk)
        )
        Invoke-Checked -FilePath $ApkSigner -Arguments @('verify', (Get-ProjectRelativePath $SignedApk))
        Move-Item -LiteralPath $SignedApk -Destination $OutputApk -Force
    }
    finally {
        if (Test-Path -LiteralPath $SignedApk) { Remove-Item -LiteralPath $SignedApk -Force }
    }

    Write-Host "Legacy Windows APK created: $OutputApk" -ForegroundColor Green
    Write-Host "Intermediate files retained at: $BuildRoot"
}
catch {
    Write-Host ($_.ToString()) -ForegroundColor Red
    Write-Host "Legacy build intermediate files (if created) remain in: $BuildRoot" -ForegroundColor Yellow
    throw
}
finally {
    if (Test-Path -LiteralPath $StageRoot) {
        Remove-Item -LiteralPath $StageRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
)
    $NamespaceMatch = [regex]::Match($GradleBuildText, '(?m)^\s*namespace\s*=\s*"(?<value>[^"]+)"\s*
    [System.IO.File]::WriteAllText($StageManifest, $ManifestText, $Utf8NoBom)
    Copy-Item -LiteralPath $StageManifest -Destination $ManifestOutput -Force

    Invoke-Checked -FilePath $Aapt2 -Arguments @(
        'link', '-I', $AndroidJar, '--manifest', 'AndroidManifest.xml',
        '--java', 'gen', '-A', 'assets',
        '--min-sdk-version', '34', '--target-sdk-version', '35',
        '--version-code', $VersionCode, '--version-name', $VersionName,
        '-o', 'resources.apk', 'compiled.zip'
    ) -WorkingDirectory $StageRoot
    Copy-Item -LiteralPath (Join-Path $StageRoot 'resources.apk') -Destination $ResourcesApk -Force
    Copy-Item -Path (Join-Path $StageRoot 'gen/*') -Destination $GeneratedJava -Recurse -Force

    $SourceFiles = @(
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'app/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'legacy/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath $GeneratedJava -Filter '*.java' -File -Recurse
    ) | Sort-Object -Property FullName | ForEach-Object { Get-ProjectRelativePath $_.FullName }
    if ($SourceFiles.Count -eq 0) { throw 'No Java source files were found for the legacy build.' }
    $AndroidJdkImage = Join-Path $BuildRoot 'android-jdk-image'
    $JdkImageBuilder = Join-Path $PSScriptRoot 'build_android_jdk_image.py'
    Invoke-Checked -FilePath $Python -Arguments @(
        $JdkImageBuilder, '--system-modules-jar', $SystemModulesJar,
        '--javac', $Javac, '--output', (Get-ProjectRelativePath $AndroidJdkImage)
    )
    $JavacArgs = @(
        '-source', '11', '-target', '11', '--system', (Get-ProjectRelativePath $AndroidJdkImage),
        '-classpath', $AndroidJar, '-encoding', 'UTF-8', '-proc:none',
        '-d', (Get-ProjectRelativePath $ClassesDir)
    ) + $SourceFiles
    Invoke-Checked -FilePath $Javac -Arguments $JavacArgs

    Invoke-Checked -FilePath $Jar -Arguments @('-cf', (Get-ProjectRelativePath $JavaJar),
        '-C', (Get-ProjectRelativePath $ClassesDir), '.')
    Invoke-Checked -FilePath $D8 -Arguments @('--release', '--min-api', '34', '--lib', $AndroidJar,
        '--output', (Get-ProjectRelativePath $DexDir), (Get-ProjectRelativePath $JavaJar))

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $Archive = [System.IO.Compression.ZipFile]::Open($ResourcesApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $DexFiles = @(Get-ChildItem -LiteralPath $DexDir -Filter 'classes*.dex' -File | Sort-Object -Property Name)
        if ($DexFiles.Count -eq 0) { throw 'D8 produced no classes*.dex files.' }
        foreach ($DexFile in $DexFiles) {
            $Entry = $Archive.CreateEntry($DexFile.Name, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = [System.IO.File]::OpenRead($DexFile.FullName)
            $OutputStream = $Entry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
        }

        # AAPT2 on Windows can serialize relative asset paths with backslashes.
        # AssetManager.open() uses slash-separated names, so normalize these ZIP
        # entry names before alignment and signing. The asset bytes stay unchanged.
        $AssetEntries = @($Archive.Entries | Where-Object {
            ($_.FullName.StartsWith('assets/', [System.StringComparison]::Ordinal) -or
             $_.FullName.StartsWith('assets\', [System.StringComparison]::Ordinal)) -and
            $_.FullName.Contains('\')
        })
        foreach ($AssetEntry in $AssetEntries) {
            $NormalizedName = $AssetEntry.FullName.Replace('\', '/')
            if ($null -ne $Archive.GetEntry($NormalizedName)) {
                throw "Asset path normalization would create a duplicate ZIP entry: $NormalizedName"
            }
            $NormalizedEntry = $Archive.CreateEntry($NormalizedName, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = $AssetEntry.Open()
            $OutputStream = $NormalizedEntry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
            $AssetEntry.Delete()
        }
    }
    finally { $Archive.Dispose() }

    Invoke-Checked -FilePath $Zipalign -Arguments @('4', (Get-ProjectRelativePath $ResourcesApk),
        (Get-ProjectRelativePath $AlignedApk))
    $KeyStoreArg = $KeyStore
    if ([System.IO.Path]::GetFullPath($KeyStore).StartsWith($ProjectRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        $KeyStoreArg = Get-ProjectRelativePath $KeyStore
    }
    if (-not (Test-Path -LiteralPath $KeyStore)) {
        if (-not $env:MOTION_FG_KEYSTORE) { New-Item -ItemType Directory -Path (Split-Path -Parent $KeyStore) -Force | Out-Null }
        Invoke-Checked -FilePath $Keytool -Arguments @(
            '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', $KeyStoreArg,
            '-storepass:env', 'MOTION_FG_STORE_PASS', '-keypass:env', 'MOTION_FG_KEY_PASS', '-alias', $KeyAlias,
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-dname', 'CN=Motion FG Local Build'
        )
    }
    $SignedApk = Join-Path $OutDir ('.motionfg-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        Invoke-Checked -FilePath $ApkSigner -Arguments @(
            'sign', '--ks', $KeyStoreArg, '--ks-key-alias', $KeyAlias,
            '--ks-pass', 'env:MOTION_FG_STORE_PASS', '--key-pass', 'env:MOTION_FG_KEY_PASS',
            '--debuggable-apk-permitted', 'false', '--v4-signing-enabled', 'false',
            '--out', (Get-ProjectRelativePath $SignedApk), (Get-ProjectRelativePath $AlignedApk)
        )
        Invoke-Checked -FilePath $ApkSigner -Arguments @('verify', (Get-ProjectRelativePath $SignedApk))
        Move-Item -LiteralPath $SignedApk -Destination $OutputApk -Force
    }
    finally {
        if (Test-Path -LiteralPath $SignedApk) { Remove-Item -LiteralPath $SignedApk -Force }
    }

    Write-Host "Legacy Windows APK created: $OutputApk" -ForegroundColor Green
    Write-Host "Intermediate files retained at: $BuildRoot"
}
catch {
    Write-Host ($_.ToString()) -ForegroundColor Red
    Write-Host "Legacy build intermediate files (if created) remain in: $BuildRoot" -ForegroundColor Yellow
    throw
}
finally {
    if (Test-Path -LiteralPath $StageRoot) {
        Remove-Item -LiteralPath $StageRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
)
    $VersionCodeMatch = [regex]::Match($GradleBuildText, '(?m)^\s*versionCode\s*=\s*(?<value>[1-9][0-9]*)\s*
    [System.IO.File]::WriteAllText($StageManifest, $ManifestText, $Utf8NoBom)
    Copy-Item -LiteralPath $StageManifest -Destination $ManifestOutput -Force

    Invoke-Checked -FilePath $Aapt2 -Arguments @(
        'link', '-I', $AndroidJar, '--manifest', 'AndroidManifest.xml',
        '--java', 'gen', '-A', 'assets',
        '--min-sdk-version', '34', '--target-sdk-version', '35',
        '--version-code', $VersionCode, '--version-name', $VersionName,
        '-o', 'resources.apk', 'compiled.zip'
    ) -WorkingDirectory $StageRoot
    Copy-Item -LiteralPath (Join-Path $StageRoot 'resources.apk') -Destination $ResourcesApk -Force
    Copy-Item -Path (Join-Path $StageRoot 'gen/*') -Destination $GeneratedJava -Recurse -Force

    $SourceFiles = @(
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'app/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'legacy/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath $GeneratedJava -Filter '*.java' -File -Recurse
    ) | Sort-Object -Property FullName | ForEach-Object { Get-ProjectRelativePath $_.FullName }
    if ($SourceFiles.Count -eq 0) { throw 'No Java source files were found for the legacy build.' }
    $AndroidJdkImage = Join-Path $BuildRoot 'android-jdk-image'
    $JdkImageBuilder = Join-Path $PSScriptRoot 'build_android_jdk_image.py'
    Invoke-Checked -FilePath $Python -Arguments @(
        $JdkImageBuilder, '--system-modules-jar', $SystemModulesJar,
        '--javac', $Javac, '--output', (Get-ProjectRelativePath $AndroidJdkImage)
    )
    $JavacArgs = @(
        '-source', '11', '-target', '11', '--system', (Get-ProjectRelativePath $AndroidJdkImage),
        '-classpath', $AndroidJar, '-encoding', 'UTF-8', '-proc:none',
        '-d', (Get-ProjectRelativePath $ClassesDir)
    ) + $SourceFiles
    Invoke-Checked -FilePath $Javac -Arguments $JavacArgs

    Invoke-Checked -FilePath $Jar -Arguments @('-cf', (Get-ProjectRelativePath $JavaJar),
        '-C', (Get-ProjectRelativePath $ClassesDir), '.')
    Invoke-Checked -FilePath $D8 -Arguments @('--release', '--min-api', '34', '--lib', $AndroidJar,
        '--output', (Get-ProjectRelativePath $DexDir), (Get-ProjectRelativePath $JavaJar))

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $Archive = [System.IO.Compression.ZipFile]::Open($ResourcesApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $DexFiles = @(Get-ChildItem -LiteralPath $DexDir -Filter 'classes*.dex' -File | Sort-Object -Property Name)
        if ($DexFiles.Count -eq 0) { throw 'D8 produced no classes*.dex files.' }
        foreach ($DexFile in $DexFiles) {
            $Entry = $Archive.CreateEntry($DexFile.Name, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = [System.IO.File]::OpenRead($DexFile.FullName)
            $OutputStream = $Entry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
        }

        # AAPT2 on Windows can serialize relative asset paths with backslashes.
        # AssetManager.open() uses slash-separated names, so normalize these ZIP
        # entry names before alignment and signing. The asset bytes stay unchanged.
        $AssetEntries = @($Archive.Entries | Where-Object {
            ($_.FullName.StartsWith('assets/', [System.StringComparison]::Ordinal) -or
             $_.FullName.StartsWith('assets\', [System.StringComparison]::Ordinal)) -and
            $_.FullName.Contains('\')
        })
        foreach ($AssetEntry in $AssetEntries) {
            $NormalizedName = $AssetEntry.FullName.Replace('\', '/')
            if ($null -ne $Archive.GetEntry($NormalizedName)) {
                throw "Asset path normalization would create a duplicate ZIP entry: $NormalizedName"
            }
            $NormalizedEntry = $Archive.CreateEntry($NormalizedName, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = $AssetEntry.Open()
            $OutputStream = $NormalizedEntry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
            $AssetEntry.Delete()
        }
    }
    finally { $Archive.Dispose() }

    Invoke-Checked -FilePath $Zipalign -Arguments @('4', (Get-ProjectRelativePath $ResourcesApk),
        (Get-ProjectRelativePath $AlignedApk))
    $KeyStoreArg = $KeyStore
    if ([System.IO.Path]::GetFullPath($KeyStore).StartsWith($ProjectRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        $KeyStoreArg = Get-ProjectRelativePath $KeyStore
    }
    if (-not (Test-Path -LiteralPath $KeyStore)) {
        if (-not $env:MOTION_FG_KEYSTORE) { New-Item -ItemType Directory -Path (Split-Path -Parent $KeyStore) -Force | Out-Null }
        Invoke-Checked -FilePath $Keytool -Arguments @(
            '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', $KeyStoreArg,
            '-storepass:env', 'MOTION_FG_STORE_PASS', '-keypass:env', 'MOTION_FG_KEY_PASS', '-alias', $KeyAlias,
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-dname', 'CN=Motion FG Local Build'
        )
    }
    $SignedApk = Join-Path $OutDir ('.motionfg-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        Invoke-Checked -FilePath $ApkSigner -Arguments @(
            'sign', '--ks', $KeyStoreArg, '--ks-key-alias', $KeyAlias,
            '--ks-pass', 'env:MOTION_FG_STORE_PASS', '--key-pass', 'env:MOTION_FG_KEY_PASS',
            '--debuggable-apk-permitted', 'false', '--v4-signing-enabled', 'false',
            '--out', (Get-ProjectRelativePath $SignedApk), (Get-ProjectRelativePath $AlignedApk)
        )
        Invoke-Checked -FilePath $ApkSigner -Arguments @('verify', (Get-ProjectRelativePath $SignedApk))
        Move-Item -LiteralPath $SignedApk -Destination $OutputApk -Force
    }
    finally {
        if (Test-Path -LiteralPath $SignedApk) { Remove-Item -LiteralPath $SignedApk -Force }
    }

    Write-Host "Legacy Windows APK created: $OutputApk" -ForegroundColor Green
    Write-Host "Intermediate files retained at: $BuildRoot"
}
catch {
    Write-Host ($_.ToString()) -ForegroundColor Red
    Write-Host "Legacy build intermediate files (if created) remain in: $BuildRoot" -ForegroundColor Yellow
    throw
}
finally {
    if (Test-Path -LiteralPath $StageRoot) {
        Remove-Item -LiteralPath $StageRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
)
    $VersionNameMatch = [regex]::Match($GradleBuildText, '(?m)^\s*versionName\s*=\s*"(?<value>[^"]+)"\s*
    [System.IO.File]::WriteAllText($StageManifest, $ManifestText, $Utf8NoBom)
    Copy-Item -LiteralPath $StageManifest -Destination $ManifestOutput -Force

    Invoke-Checked -FilePath $Aapt2 -Arguments @(
        'link', '-I', $AndroidJar, '--manifest', 'AndroidManifest.xml',
        '--java', 'gen', '-A', 'assets',
        '--min-sdk-version', '34', '--target-sdk-version', '35',
        '--version-code', $VersionCode, '--version-name', $VersionName,
        '-o', 'resources.apk', 'compiled.zip'
    ) -WorkingDirectory $StageRoot
    Copy-Item -LiteralPath (Join-Path $StageRoot 'resources.apk') -Destination $ResourcesApk -Force
    Copy-Item -Path (Join-Path $StageRoot 'gen/*') -Destination $GeneratedJava -Recurse -Force

    $SourceFiles = @(
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'app/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'legacy/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath $GeneratedJava -Filter '*.java' -File -Recurse
    ) | Sort-Object -Property FullName | ForEach-Object { Get-ProjectRelativePath $_.FullName }
    if ($SourceFiles.Count -eq 0) { throw 'No Java source files were found for the legacy build.' }
    $AndroidJdkImage = Join-Path $BuildRoot 'android-jdk-image'
    $JdkImageBuilder = Join-Path $PSScriptRoot 'build_android_jdk_image.py'
    Invoke-Checked -FilePath $Python -Arguments @(
        $JdkImageBuilder, '--system-modules-jar', $SystemModulesJar,
        '--javac', $Javac, '--output', (Get-ProjectRelativePath $AndroidJdkImage)
    )
    $JavacArgs = @(
        '-source', '11', '-target', '11', '--system', (Get-ProjectRelativePath $AndroidJdkImage),
        '-classpath', $AndroidJar, '-encoding', 'UTF-8', '-proc:none',
        '-d', (Get-ProjectRelativePath $ClassesDir)
    ) + $SourceFiles
    Invoke-Checked -FilePath $Javac -Arguments $JavacArgs

    Invoke-Checked -FilePath $Jar -Arguments @('-cf', (Get-ProjectRelativePath $JavaJar),
        '-C', (Get-ProjectRelativePath $ClassesDir), '.')
    Invoke-Checked -FilePath $D8 -Arguments @('--release', '--min-api', '34', '--lib', $AndroidJar,
        '--output', (Get-ProjectRelativePath $DexDir), (Get-ProjectRelativePath $JavaJar))

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $Archive = [System.IO.Compression.ZipFile]::Open($ResourcesApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $DexFiles = @(Get-ChildItem -LiteralPath $DexDir -Filter 'classes*.dex' -File | Sort-Object -Property Name)
        if ($DexFiles.Count -eq 0) { throw 'D8 produced no classes*.dex files.' }
        foreach ($DexFile in $DexFiles) {
            $Entry = $Archive.CreateEntry($DexFile.Name, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = [System.IO.File]::OpenRead($DexFile.FullName)
            $OutputStream = $Entry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
        }

        # AAPT2 on Windows can serialize relative asset paths with backslashes.
        # AssetManager.open() uses slash-separated names, so normalize these ZIP
        # entry names before alignment and signing. The asset bytes stay unchanged.
        $AssetEntries = @($Archive.Entries | Where-Object {
            ($_.FullName.StartsWith('assets/', [System.StringComparison]::Ordinal) -or
             $_.FullName.StartsWith('assets\', [System.StringComparison]::Ordinal)) -and
            $_.FullName.Contains('\')
        })
        foreach ($AssetEntry in $AssetEntries) {
            $NormalizedName = $AssetEntry.FullName.Replace('\', '/')
            if ($null -ne $Archive.GetEntry($NormalizedName)) {
                throw "Asset path normalization would create a duplicate ZIP entry: $NormalizedName"
            }
            $NormalizedEntry = $Archive.CreateEntry($NormalizedName, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = $AssetEntry.Open()
            $OutputStream = $NormalizedEntry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
            $AssetEntry.Delete()
        }
    }
    finally { $Archive.Dispose() }

    Invoke-Checked -FilePath $Zipalign -Arguments @('4', (Get-ProjectRelativePath $ResourcesApk),
        (Get-ProjectRelativePath $AlignedApk))
    $KeyStoreArg = $KeyStore
    if ([System.IO.Path]::GetFullPath($KeyStore).StartsWith($ProjectRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        $KeyStoreArg = Get-ProjectRelativePath $KeyStore
    }
    if (-not (Test-Path -LiteralPath $KeyStore)) {
        if (-not $env:MOTION_FG_KEYSTORE) { New-Item -ItemType Directory -Path (Split-Path -Parent $KeyStore) -Force | Out-Null }
        Invoke-Checked -FilePath $Keytool -Arguments @(
            '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', $KeyStoreArg,
            '-storepass:env', 'MOTION_FG_STORE_PASS', '-keypass:env', 'MOTION_FG_KEY_PASS', '-alias', $KeyAlias,
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-dname', 'CN=Motion FG Local Build'
        )
    }
    $SignedApk = Join-Path $OutDir ('.motionfg-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        Invoke-Checked -FilePath $ApkSigner -Arguments @(
            'sign', '--ks', $KeyStoreArg, '--ks-key-alias', $KeyAlias,
            '--ks-pass', 'env:MOTION_FG_STORE_PASS', '--key-pass', 'env:MOTION_FG_KEY_PASS',
            '--debuggable-apk-permitted', 'false', '--v4-signing-enabled', 'false',
            '--out', (Get-ProjectRelativePath $SignedApk), (Get-ProjectRelativePath $AlignedApk)
        )
        Invoke-Checked -FilePath $ApkSigner -Arguments @('verify', (Get-ProjectRelativePath $SignedApk))
        Move-Item -LiteralPath $SignedApk -Destination $OutputApk -Force
    }
    finally {
        if (Test-Path -LiteralPath $SignedApk) { Remove-Item -LiteralPath $SignedApk -Force }
    }

    Write-Host "Legacy Windows APK created: $OutputApk" -ForegroundColor Green
    Write-Host "Intermediate files retained at: $BuildRoot"
}
catch {
    Write-Host ($_.ToString()) -ForegroundColor Red
    Write-Host "Legacy build intermediate files (if created) remain in: $BuildRoot" -ForegroundColor Yellow
    throw
}
finally {
    if (Test-Path -LiteralPath $StageRoot) {
        Remove-Item -LiteralPath $StageRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
)
    if (-not $ApplicationIdMatch.Success -or -not $NamespaceMatch.Success -or
        -not $VersionCodeMatch.Success -or -not $VersionNameMatch.Success) {
        throw 'Cannot read applicationId/namespace/versionCode/versionName from app/build.gradle.kts.'
    }
    $ApplicationId = $ApplicationIdMatch.Groups['value'].Value
    $ApplicationIdSuffix = if ($ApplicationIdSuffixMatch.Success) { $ApplicationIdSuffixMatch.Groups['value'].Value } else { '' }
    $PackageName = $ApplicationId + $ApplicationIdSuffix
    $Namespace = $NamespaceMatch.Groups['value'].Value
    $VersionCode = $VersionCodeMatch.Groups['value'].Value
    $VersionName = $VersionNameMatch.Groups['value'].Value

    $ManifestText = [System.IO.File]::ReadAllText((Join-Path $ProjectRoot 'app/AndroidManifest.xml'), [System.Text.Encoding]::UTF8)
    $ManifestMatch = [regex]::Match($ManifestText, '(?s)<manifest\b[^>]*>')
    if (-not $ManifestMatch.Success) { throw 'Cannot locate the manifest root element.' }
    $Opening = $ManifestMatch.Value
    if ($Opening -match '\bpackage\s*=') { throw 'Source manifest must not define package; use Gradle namespace.' }
    $Replacement = $Opening.Substring(0, $Opening.Length - 1) + (' package="{0}">' -f $PackageName)
    $ManifestText = $ManifestText.Substring(0, $ManifestMatch.Index) + $Replacement + $ManifestText.Substring($ManifestMatch.Index + $ManifestMatch.Length)
    $Utf8NoBom = New-Object -TypeName System.Text.UTF8Encoding -ArgumentList $false
    [System.IO.File]::WriteAllText($StageManifest, $ManifestText, $Utf8NoBom)
    Copy-Item -LiteralPath $StageManifest -Destination $ManifestOutput -Force

    Invoke-Checked -FilePath $Aapt2 -Arguments @(
        'link', '-I', $AndroidJar, '--manifest', 'AndroidManifest.xml',
        '--java', 'gen', '-A', 'assets',
        '--min-sdk-version', '34', '--target-sdk-version', '35',
        '--version-code', $VersionCode, '--version-name', $VersionName,
        '-o', 'resources.apk', 'compiled.zip'
    ) -WorkingDirectory $StageRoot
    Copy-Item -LiteralPath (Join-Path $StageRoot 'resources.apk') -Destination $ResourcesApk -Force
    Copy-Item -Path (Join-Path $StageRoot 'gen/*') -Destination $GeneratedJava -Recurse -Force

    $SourceFiles = @(
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'app/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'legacy/java') -Filter '*.java' -File -Recurse
        Get-ChildItem -LiteralPath $GeneratedJava -Filter '*.java' -File -Recurse
    ) | Sort-Object -Property FullName | ForEach-Object { Get-ProjectRelativePath $_.FullName }
    if ($SourceFiles.Count -eq 0) { throw 'No Java source files were found for the legacy build.' }
    $AndroidJdkImage = Join-Path $BuildRoot 'android-jdk-image'
    $JdkImageBuilder = Join-Path $PSScriptRoot 'build_android_jdk_image.py'
    Invoke-Checked -FilePath $Python -Arguments @(
        $JdkImageBuilder, '--system-modules-jar', $SystemModulesJar,
        '--javac', $Javac, '--output', (Get-ProjectRelativePath $AndroidJdkImage)
    )
    $JavacArgs = @(
        '-source', '11', '-target', '11', '--system', (Get-ProjectRelativePath $AndroidJdkImage),
        '-classpath', $AndroidJar, '-encoding', 'UTF-8', '-proc:none',
        '-d', (Get-ProjectRelativePath $ClassesDir)
    ) + $SourceFiles
    Invoke-Checked -FilePath $Javac -Arguments $JavacArgs

    Invoke-Checked -FilePath $Jar -Arguments @('-cf', (Get-ProjectRelativePath $JavaJar),
        '-C', (Get-ProjectRelativePath $ClassesDir), '.')
    Invoke-Checked -FilePath $D8 -Arguments @('--release', '--min-api', '34', '--lib', $AndroidJar,
        '--output', (Get-ProjectRelativePath $DexDir), (Get-ProjectRelativePath $JavaJar))

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $Archive = [System.IO.Compression.ZipFile]::Open($ResourcesApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        $DexFiles = @(Get-ChildItem -LiteralPath $DexDir -Filter 'classes*.dex' -File | Sort-Object -Property Name)
        if ($DexFiles.Count -eq 0) { throw 'D8 produced no classes*.dex files.' }
        foreach ($DexFile in $DexFiles) {
            $Entry = $Archive.CreateEntry($DexFile.Name, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = [System.IO.File]::OpenRead($DexFile.FullName)
            $OutputStream = $Entry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
        }

        # AAPT2 on Windows can serialize relative asset paths with backslashes.
        # AssetManager.open() uses slash-separated names, so normalize these ZIP
        # entry names before alignment and signing. The asset bytes stay unchanged.
        $AssetEntries = @($Archive.Entries | Where-Object {
            ($_.FullName.StartsWith('assets/', [System.StringComparison]::Ordinal) -or
             $_.FullName.StartsWith('assets\', [System.StringComparison]::Ordinal)) -and
            $_.FullName.Contains('\')
        })
        foreach ($AssetEntry in $AssetEntries) {
            $NormalizedName = $AssetEntry.FullName.Replace('\', '/')
            if ($null -ne $Archive.GetEntry($NormalizedName)) {
                throw "Asset path normalization would create a duplicate ZIP entry: $NormalizedName"
            }
            $NormalizedEntry = $Archive.CreateEntry($NormalizedName, [System.IO.Compression.CompressionLevel]::Optimal)
            $InputStream = $AssetEntry.Open()
            $OutputStream = $NormalizedEntry.Open()
            try { $InputStream.CopyTo($OutputStream) }
            finally { $OutputStream.Dispose(); $InputStream.Dispose() }
            $AssetEntry.Delete()
        }
    }
    finally { $Archive.Dispose() }

    Invoke-Checked -FilePath $Zipalign -Arguments @('4', (Get-ProjectRelativePath $ResourcesApk),
        (Get-ProjectRelativePath $AlignedApk))
    $KeyStoreArg = $KeyStore
    if ([System.IO.Path]::GetFullPath($KeyStore).StartsWith($ProjectRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        $KeyStoreArg = Get-ProjectRelativePath $KeyStore
    }
    if (-not (Test-Path -LiteralPath $KeyStore)) {
        if (-not $env:MOTION_FG_KEYSTORE) { New-Item -ItemType Directory -Path (Split-Path -Parent $KeyStore) -Force | Out-Null }
        Invoke-Checked -FilePath $Keytool -Arguments @(
            '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', $KeyStoreArg,
            '-storepass:env', 'MOTION_FG_STORE_PASS', '-keypass:env', 'MOTION_FG_KEY_PASS', '-alias', $KeyAlias,
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-dname', 'CN=Motion FG Local Build'
        )
    }
    $SignedApk = Join-Path $OutDir ('.motionfg-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        Invoke-Checked -FilePath $ApkSigner -Arguments @(
            'sign', '--ks', $KeyStoreArg, '--ks-key-alias', $KeyAlias,
            '--ks-pass', 'env:MOTION_FG_STORE_PASS', '--key-pass', 'env:MOTION_FG_KEY_PASS',
            '--debuggable-apk-permitted', 'false', '--v4-signing-enabled', 'false',
            '--out', (Get-ProjectRelativePath $SignedApk), (Get-ProjectRelativePath $AlignedApk)
        )
        Invoke-Checked -FilePath $ApkSigner -Arguments @('verify', (Get-ProjectRelativePath $SignedApk))
        Move-Item -LiteralPath $SignedApk -Destination $OutputApk -Force
    }
    finally {
        if (Test-Path -LiteralPath $SignedApk) { Remove-Item -LiteralPath $SignedApk -Force }
    }

    Write-Host "Legacy Windows APK created: $OutputApk" -ForegroundColor Green
    Write-Host "Intermediate files retained at: $BuildRoot"
}
catch {
    Write-Host ($_.ToString()) -ForegroundColor Red
    Write-Host "Legacy build intermediate files (if created) remain in: $BuildRoot" -ForegroundColor Yellow
    throw
}
finally {
    if (Test-Path -LiteralPath $StageRoot) {
        Remove-Item -LiteralPath $StageRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
