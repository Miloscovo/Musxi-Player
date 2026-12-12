# Synthetic layout only. No fixture DLL is loaded or executed.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$verify = "$root/verify-ffmpeg.ps1"
$tmp = Join-Path ([IO.Path]::GetTempPath()) "musxi-sdk-$([guid]::NewGuid().ToString('N'))"
function Expect-Failure([scriptblock]$Action, [string]$Message) {
    try { & $Action } catch {
        if ($_.Exception.Message -notlike $Message) { throw }
        return
    }
    throw "Expected failure: $Message"
}
New-Item -ItemType Directory -Path $tmp | Out-Null
try {
    foreach ($dir in 'lib','bin','runtime','cef/Release','cef/cmake') {
        New-Item -ItemType Directory -Path "$tmp/$dir" | Out-Null
    }
    $image = [byte[]]::new(128)
    $image[0]=0x4d; $image[1]=0x5a; $image[60]=64
    $image[64]=0x50; $image[65]=0x45; $image[68]=0x64; $image[69]=0x86
    foreach ($component in 'avcodec','avformat','avutil','swresample') {
        $include = "$tmp/include/lib$component"
        New-Item -ItemType Directory -Path $include | Out-Null
        Set-Content "$include/$component.h" '/* fixture */'
        Set-Content "$include/version.h" "#define LIB${component}_VERSION_MAJOR 88"
        Set-Content "$tmp/lib/$component.lib" 'fixture'
        [IO.File]::WriteAllBytes("$tmp/bin/$component-88.dll", $image)
        Copy-Item -LiteralPath "$tmp/bin/$component-88.dll" -Destination "$tmp/runtime"
    }
    foreach ($file in 'cmake/FindCEF.cmake','Release/libcef.lib','Release/bootstrap.exe') {
        Set-Content "$tmp/cef/$file" 'fixture'
    }
    [IO.File]::WriteAllBytes("$tmp/cef/Release/libcef.dll", $image)
    Copy-Item -LiteralPath "$tmp/cef/Release/libcef.dll" -Destination "$tmp/runtime"
    $argsForCheck = @{ FfmpegRoot=$tmp; CefRoot="$tmp/cef"; RuntimeDirectory="$tmp/runtime" }
    & $verify @argsForCheck -Mode Development
    $report = & $verify @argsForCheck -Mode Validation 3>&1
    foreach ($name in 'avcodec-88.dll','avformat.lib','libcef.dll') {
        if (!($report -like "*$name SHA256=*")) { throw "Missing difference for $name" }
    }
    Expect-Failure { & $verify @argsForCheck } 'Missing FFmpeg material:*'
    Expect-Failure { & $verify @argsForCheck -Mode Distribution } 'Missing FFmpeg material:*'
    Expect-Failure { & $verify @argsForCheck -Mode Development -SourceMaterials } 'Release evidence*'
    Expect-Failure { & "$root/build.ps1" -FfmpegRoot $tmp -CefRoot "$tmp/cef" -ReleaseBuild -Mode Development } 'Missing FFmpeg material:*'
    Add-Content "$tmp/runtime/libcef.dll" 'stale'
    Expect-Failure { & $verify @argsForCheck -Mode Development } 'Stale runtime DLL:*'
    Set-Content "$tmp/include/libavformat/version.h" '#define LIBAVFORMAT_VERSION_MAJOR 99'
    Expect-Failure { & $verify -FfmpegRoot $tmp -Mode Development } 'Header/DLL major mismatch*'
    $image[69]=0
    [IO.File]::WriteAllBytes("$tmp/bin/avcodec-88.dll", $image)
    Expect-Failure { & $verify -FfmpegRoot $tmp -Mode Development } 'Expected a Windows x64 DLL*'
    Remove-Item -LiteralPath "$tmp/lib/avcodec.lib"
    Expect-Failure { & $verify -FfmpegRoot $tmp -Mode Development } 'Missing or empty SDK file*'
    Write-Host 'SDK mode checks passed.'
} finally {
    if ((Resolve-Path -LiteralPath $tmp).Path -ne [IO.Path]::GetFullPath($tmp)) { throw 'Unexpected SDK test path' }
    Remove-Item -LiteralPath $tmp -Recurse -Force
}
