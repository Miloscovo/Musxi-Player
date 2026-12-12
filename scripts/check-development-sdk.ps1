# Local builds can use different binaries. Never call this for distribution.
param(
    [Parameter(Mandatory)][string]$FfmpegRoot,
    [string]$CefRoot,
    [string]$RuntimeDirectory,
    [ValidateSet('Development','Validation')][string]$Mode = 'Development'
)
$ErrorActionPreference = 'Stop'
$manifest = Get-Content "$PSScriptRoot/../licenses/FFmpeg-build.json" -Raw | ConvertFrom-Json

function Require-SdkFile([string]$Path) {
    if (!(Test-Path -LiteralPath $Path -PathType Leaf) -or !(Get-Item -LiteralPath $Path).Length) {
        throw "Missing or empty SDK file: $Path. Select an unpacked Windows x64 shared SDK."
    }
}
function Compare-SdkFile([string]$Path, [string]$Expected) {
    if ($Mode -ne 'Validation') { return }
    if (!(Test-Path -LiteralPath $Path -PathType Leaf)) {
        Write-Warning "Missing reference material: $Path"
        return
    }
    $actual = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash
    if ($actual -ne $Expected) { Write-Warning "Differs from distribution: $Path SHA256=$actual" }
}
function Test-SdkLibrary([string]$Path, [string]$Expected) {
    Require-SdkFile $Path
    $reader = [IO.BinaryReader]::new([IO.File]::OpenRead($Path))
    try {
        if ($reader.ReadUInt16() -ne 0x5A4D) { throw "Invalid Windows DLL: $Path" }
        $reader.BaseStream.Position = 0x3c
        $reader.BaseStream.Position = $reader.ReadUInt32()
        if ($reader.ReadUInt32() -ne 0x4550 -or $reader.ReadUInt16() -ne 0x8664) {
            throw "Expected a Windows x64 DLL: $Path"
        }
    } finally { $reader.Dispose() }
    Compare-SdkFile $Path $Expected
    if ($RuntimeDirectory) {
        $deployed = Join-Path $RuntimeDirectory (Split-Path $Path -Leaf)
        Require-SdkFile $deployed
        if ((Get-FileHash -LiteralPath $deployed).Hash -ne (Get-FileHash -LiteralPath $Path).Hash) {
            throw "Stale runtime DLL: $deployed. Rebuild with the selected SDK."
        }
    }
}

foreach ($component in 'avcodec','avformat','avutil','swresample') {
    $lib = Join-Path $FfmpegRoot "lib/$component.lib"
    Require-SdkFile $lib
    $include = Join-Path $FfmpegRoot "include/lib$component"
    Require-SdkFile "$include/$component.h"
    $dll = @(Get-ChildItem -LiteralPath "$FfmpegRoot/bin" -File -Filter "$component-*.dll")
    if ($dll.Count -ne 1) { throw "Expected one $component-*.dll in $FfmpegRoot/bin" }
    foreach ($header in 'version_major.h','version.h') {
        if (!(Test-Path -LiteralPath "$include/$header")) { continue }
        if ((Get-Content -Raw -LiteralPath "$include/$header") -match "(?m)^\s*#define\s+LIB${component}_VERSION_MAJOR\s+(\d+)") {
            if ($dll[0].Name -ne "$component-$($Matches[1]).dll") {
                throw "Header/DLL major mismatch for $component in $FfmpegRoot"
            }
            break
        }
    }
    Compare-SdkFile $lib ($manifest.files | Where-Object file -EQ "$component.lib").sha256
    Test-SdkLibrary $dll[0].FullName ($manifest.files | Where-Object file -Like "$component-*.dll").sha256
}
Compare-SdkFile "$FfmpegRoot/include/libavutil/ffversion.h" $manifest.header_sha256
Compare-SdkFile "$FfmpegRoot/LICENSE.txt" $manifest.license_sha256
if ($CefRoot) {
    Require-SdkFile "$CefRoot/cmake/FindCEF.cmake"
    Require-SdkFile "$CefRoot/Release/libcef.lib"
    Require-SdkFile "$CefRoot/Release/bootstrap.exe"
    Test-SdkLibrary "$CefRoot/Release/libcef.dll" $manifest.cef.libcef_sha256
    Compare-SdkFile "$CefRoot/LICENSE.txt" $manifest.cef.license_sha256
    Compare-SdkFile "$CefRoot/CREDITS.html" $manifest.cef.credits_sha256
}
Write-Host "$Mode SDK layout checked. Build and test to confirm compatibility. Not cleared for distribution."
