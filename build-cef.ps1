param(
    [string]$CefRoot = $env:CEF_ROOT,
    [string]$Generator = 'Visual Studio 18 2026',
    [switch]$Test,
    [switch]$Vue,
    [string]$FfmpegRoot = $env:FFMPEG_ROOT,
    [string]$FixtureTool,
    [switch]$ReleaseBuild,
    [ValidateSet('Development','Validation','Distribution')][string]$Mode = 'Development',
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
if ($ReleaseBuild) { $Mode = 'Distribution' }
$Mode = [Globalization.CultureInfo]::InvariantCulture.TextInfo.ToTitleCase($Mode.ToLowerInvariant())
$buildDir = if ($Mode -eq 'Distribution') { 'build/cef-distribution' } else { 'build/cef-msvc' }
function Resolve-SdkRoot([string]$Path, [string]$Name, [string]$Default) {
    if (!$Path) {
        $cache = "$PSScriptRoot/$buildDir/CMakeCache.txt"
        if (Test-Path -LiteralPath $cache) {
            $line = Select-String -LiteralPath $cache -Pattern "^${Name}:PATH=(.+)$" | Select-Object -First 1
            if ($line) { $Path = $line.Matches[0].Groups[1].Value }
        }
        if (!$Path) { $Path = "$PSScriptRoot/build/deps/$Default" }
    }
    if (!(Test-Path -LiteralPath $Path -PathType Container)) {
        throw "Set $Name to your unpacked SDK. Directory not found: $Path. See docs/ffmpeg-development.md."
    }
    return (Resolve-Path -LiteralPath $Path).Path
}
$CefRoot = Resolve-SdkRoot $CefRoot 'CEF_ROOT' 'cef-sdk'
$FfmpegRoot = Resolve-SdkRoot $FfmpegRoot 'FFMPEG_ROOT' 'ffmpeg-musxi-a5923073-msvc'
if ($FixtureTool) { $FixtureTool = (Resolve-Path -LiteralPath $FixtureTool).Path }
Set-Location $PSScriptRoot
Write-Host "$Mode build with CEF=$CefRoot FFmpeg=$FfmpegRoot"
& "$PSScriptRoot/verify-ffmpeg.ps1" -FfmpegRoot $FfmpegRoot -CefRoot $CefRoot -Mode $Mode
if (-not (Test-Path (Join-Path $CefRoot 'cmake/FindCEF.cmake'))) {
    throw 'CefRoot must be an unpacked Windows x64 CEF SDK.'
}
$cmakeCommand = Get-Command cmake.exe -ErrorAction SilentlyContinue
$cmakePath = if ($cmakeCommand) { $cmakeCommand.Source } else {
    Join-Path $PSScriptRoot 'build/tools/cmake-python/cmake/data/bin/cmake.exe'
}
if (-not (Test-Path $cmakePath)) { throw 'Install CMake 3.20+ supporting your Visual Studio generator.' }
Push-Location (Join-Path $PSScriptRoot 'frontend')
try {
    if ($Offline) {
        if (!(Test-Path 'node_modules/.bin/vite.cmd')) { throw 'Offline build requires previously installed frontend dependencies.' }
    } else {
        & npm.cmd ci
        if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency install failed.' }
    }
} finally { Pop-Location }
$fixtureArguments = @()
if ($FixtureTool) { $fixtureArguments = @("-DMUSXI_FFMPEG_FIXTURE_TOOL=$FixtureTool") }
$testArguments = @()
if ($Test) { $testArguments = @('-DBUILD_TESTING=ON') }
if ($Offline -and !(Test-Path "$buildDir/_deps/musxi_webp-src/CMakeLists.txt")) {
    throw 'Offline build requires a previously populated libwebp source in this build directory.'
}
$disconnected = if ($Offline) { 'ON' } else { 'OFF' }
$releaseMode=if ($ReleaseBuild) { 'ON' } else { 'OFF' }
& $cmakePath -S . -B $buildDir "-DMUSXI_SDK_MODE=$Mode" "-DFETCHCONTENT_FULLY_DISCONNECTED=$disconnected" -G $Generator -A x64 -DMUSXI_ENABLE_CEF=ON "-DCEF_ROOT=$CefRoot" -DMUSXI_BUILD_VUE_UI=ON -DMUSXI_ENABLE_FFMPEG=ON "-DFFMPEG_ROOT=$FfmpegRoot" "-DMUSXI_RELEASE_BUILD=$releaseMode" @fixtureArguments @testArguments
if ($LASTEXITCODE -ne 0) { throw 'CEF configure failed.' }
& $cmakePath --build $buildDir --config Release --parallel 6
if ($LASTEXITCODE -ne 0) { throw 'CEF build failed.' }
& "$PSScriptRoot/verify-ffmpeg.ps1" -FfmpegRoot $FfmpegRoot -CefRoot $CefRoot -Mode $Mode -RuntimeDirectory "$PSScriptRoot/$buildDir/src/cef/Release"
if ($Test) {
    $ctestPath = Join-Path (Split-Path $cmakePath) 'ctest.exe'
    $inventory = & $ctestPath --test-dir $buildDir -C Release --show-only=json-v1
    if ($LASTEXITCODE -ne 0) { throw 'Could not enumerate CEF/native tests.' }
    $testNames = ($inventory | ConvertFrom-Json).tests.name
    foreach ($required in @('library-interface', 'cef-app-smoke', 'cef-dynamic-wallpaper-smoke', 'extension-sandbox')) {
        if ($required -notin $testNames) { throw "Missing required integration test: $required" }
    }
    & $ctestPath --test-dir $buildDir -C Release --output-on-failure
    if ($LASTEXITCODE -ne 0) { throw 'CEF/native regression tests failed.' }
}
Write-Host "Preview: $buildDir/src/cef/Release/MusxiPlayerWeb.exe"
Write-Host 'React is the default UI; --cef-preview opens the IPC preview page.'
