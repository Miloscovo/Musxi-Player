param(
    [string]$FfmpegRoot=$(if ($env:FFMPEG_ROOT) { $env:FFMPEG_ROOT } else { "$PSScriptRoot/build/deps/ffmpeg-musxi-a5923073-msvc" }),
    [string]$SdkArchive,
    [ValidateSet('Development','Validation','Distribution')][string]$Mode='Development'
)
$ErrorActionPreference='Stop'
if ($SdkArchive) {
    $Mode='Distribution'
    $manifest=Get-Content "$PSScriptRoot/licenses/FFmpeg-build.json" -Raw | ConvertFrom-Json
    if ((Get-FileHash -LiteralPath $SdkArchive -Algorithm SHA256).Hash -ne $manifest.sdk_archive_sha256) {
        throw 'Audited FFmpeg SDK archive checksum mismatch.'
    }
    if (Test-Path -LiteralPath $FfmpegRoot) { throw 'SDK already exists; do not overwrite a local or modified SDK.' }
    if ((Split-Path $FfmpegRoot -Leaf) -ne 'ffmpeg-musxi-a5923073-msvc') { throw 'Use the audited SDK directory name.' }
    Expand-Archive -LiteralPath $SdkArchive -DestinationPath (Split-Path $FfmpegRoot)
}
if (-not (Test-Path -LiteralPath "$FfmpegRoot/include/libavutil")) {
    throw 'Supply your own shared SDK with -FfmpegRoot or FFMPEG_ROOT. See docs/ffmpeg-development.md.'
}
& "$PSScriptRoot/verify-ffmpeg.ps1" -FfmpegRoot $FfmpegRoot -Mode $Mode
Write-Output "FFMPEG_ROOT=$FfmpegRoot"
