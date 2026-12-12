param(
    [string]$CefRoot = $env:CEF_ROOT,
    [string]$FfmpegRoot = $env:FFMPEG_ROOT,
    [switch]$Test,
    [string]$FixtureTool,
    [switch]$ReleaseBuild,
    [ValidateSet('Development','Validation','Distribution')][string]$Mode = 'Development',
    [switch]$Offline,
    [string]$Generator = 'Visual Studio 18 2026'
)
$ErrorActionPreference='Stop'
& "$PSScriptRoot\build-cef.ps1" @PSBoundParameters -Vue
if ($LASTEXITCODE -ne 0) { throw 'Vue/CEF build failed.' }
