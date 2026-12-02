param(
    [string] $OutputApk,
    [string] $VersionName,
    [int] $VersionCode,
    [string] $KeystorePath,
    [string] $ExpectedSignerSha256
)

$ErrorActionPreference = 'Stop'

function Invoke-Checked {
    param([string] $Program, [string[]] $Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$(Split-Path -Leaf $Program) exited with code $LASTEXITCODE."
    }
}

if (-not $env:ANDROID_HOME -or -not $env:JAVA_HOME) {
    throw 'Set ANDROID_HOME and JAVA_HOME before building.'
}

$version = Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'version.properties') | ConvertFrom-StringData
if (-not $PSBoundParameters.ContainsKey('VersionName')) { $VersionName = $version.versionName }
if (-not $PSBoundParameters.ContainsKey('VersionCode')) { $VersionCode = [int] $version.versionCode }
if ($VersionName -notmatch '^\d+\.\d+\.\d+$' -or $VersionCode -lt 1 -or $VersionCode -gt 2100000000) {
    throw 'Expected a numeric x.y.z version name and a valid Android version code.'
}

$keystore = Join-Path $PSScriptRoot '.local-signing.p12'
$storePassword = 'pass:android'
if ($KeystorePath) {
    if (-not $env:YIGE_KEYSTORE_PASSWORD) { throw 'Set YIGE_KEYSTORE_PASSWORD to unlock the signing keystore.' }
    $keystore = (Resolve-Path -LiteralPath $KeystorePath).Path
    $storePassword = 'env:YIGE_KEYSTORE_PASSWORD'
} elseif ($env:GITHUB_ACTIONS -eq 'true') {
    throw 'GitHub Actions builds require the release signing keystore.'
}

$platform = Join-Path $env:ANDROID_HOME 'platforms\android-35\android.jar'
$buildTools = Join-Path $env:ANDROID_HOME 'build-tools\35.0.0'
$aapt = Join-Path $buildTools 'aapt2.exe'
$zipalign = Join-Path $buildTools 'zipalign.exe'
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$javac = Join-Path $env:JAVA_HOME 'bin\javac.exe'
$keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
$stage = Join-Path $PSScriptRoot ('build\' + [Guid]::NewGuid().ToString('N'))
$generated = Join-Path $stage 'generated'
$classes = Join-Path $stage 'classes'
$dex = Join-Path $stage 'dex'
New-Item -ItemType Directory -Path $generated, $classes, $dex -Force | Out-Null

$resources = Join-Path $stage 'resources.zip'
$base = Join-Path $stage 'base.apk'
$aligned = Join-Path $stage 'aligned.apk'
$signed = Join-Path $stage 'signed.apk'

Invoke-Checked $aapt @('compile', '--dir', (Join-Path $PSScriptRoot 'res'), '-o', $resources)
Invoke-Checked $aapt @('link', '-I', $platform, '-o', $base, '--manifest', (Join-Path $PSScriptRoot 'AndroidManifest.xml'),
    '--java', $generated, '--custom-package', 'com.quartermark.app', '--version-code', $VersionCode.ToString(),
    '--version-name', $VersionName, '-R', $resources, '--auto-add-overlay')

$sourceFiles = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src'), $generated -Recurse -File -Filter '*.java')
$compileArguments = @('-encoding', 'UTF-8', '--release', '8', '-classpath', $platform, '-d', $classes) + $sourceFiles.FullName
Invoke-Checked $javac $compileArguments

$classFiles = @(Get-ChildItem -LiteralPath $classes -Recurse -File -Filter '*.class')
$dexArguments = @('-cp', (Join-Path $buildTools 'lib\d8.jar'), 'com.android.tools.r8.D8', '--lib', $platform,
    '--min-api', '26', '--output', $dex) + $classFiles.FullName
Invoke-Checked $java $dexArguments

Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::Open($base, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, (Join-Path $dex 'classes.dex'), 'classes.dex') | Out-Null
} finally {
    $archive.Dispose()
}
Invoke-Checked $zipalign @('-f', '4', $base, $aligned)

if (-not (Test-Path -LiteralPath $keystore)) {
    Invoke-Checked $keytool @('-genkeypair', '-storetype', 'PKCS12', '-keystore', $keystore, '-storepass', 'android',
        '-alias', 'yige-local', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-dname', 'CN=Yige Local Build')
}
$signer = Join-Path $buildTools 'lib\apksigner.jar'
Invoke-Checked $java @('-jar', $signer, 'sign', '--ks', $keystore, '--ks-key-alias', 'yige-local',
    '--ks-pass', $storePassword, '--out', $signed, $aligned)
$signature = Invoke-Checked $java @('-jar', $signer, 'verify', '--verbose', '--print-certs', $signed)
if ($ExpectedSignerSha256) {
    $expected = '^Signer #1 certificate SHA-256 digest: ' + [regex]::Escape($ExpectedSignerSha256) + '$'
    if (-not ($signature -match $expected)) {
        throw 'The APK signing certificate differs from the official release certificate.'
    }
}
$signature | Write-Output
Invoke-Checked $zipalign @('-c', '4', $signed)

if (-not $OutputApk) { $OutputApk = Join-Path $PSScriptRoot "build\yige-$VersionName.apk" }
$destination = [IO.Path]::GetFullPath($OutputApk)
New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
Copy-Item -LiteralPath $signed -Destination $destination -Force
Get-Item -LiteralPath $destination | Select-Object FullName, Length
