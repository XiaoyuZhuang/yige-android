param(
    [string] $OutputApk,
    [string] $VersionName = '0.2.0',
    [int] $VersionCode = 2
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

$keystore = Join-Path $PSScriptRoot '.local-signing.p12'
if (-not (Test-Path -LiteralPath $keystore)) {
    Invoke-Checked $keytool @('-genkeypair', '-storetype', 'PKCS12', '-keystore', $keystore, '-storepass', 'android',
        '-alias', 'yige-local', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-dname', 'CN=Yige Local Build')
}
$signer = Join-Path $buildTools 'lib\apksigner.jar'
Invoke-Checked $java @('-jar', $signer, 'sign', '--ks', $keystore, '--ks-key-alias', 'yige-local',
    '--ks-pass', 'pass:android', '--out', $signed, $aligned)
Invoke-Checked $java @('-jar', $signer, 'verify', '--verbose', $signed)
Invoke-Checked $zipalign @('-c', '4', $signed)

if (-not $OutputApk) { $OutputApk = Join-Path $PSScriptRoot "build\yige-$VersionName.apk" }
$destination = [IO.Path]::GetFullPath($OutputApk)
New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
Copy-Item -LiteralPath $signed -Destination $destination -Force
Get-Item -LiteralPath $destination | Select-Object FullName, Length
