#Requires -Version 7.3
[CmdletBinding()]
param([string]$BuildDir = 'build/cef-msvc', [switch]$Storage)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $cache = Get-Content -LiteralPath (Join-Path $BuildDir 'CMakeCache.txt')
    $cmake = ($cache -match '^CMAKE_COMMAND:INTERNAL=') -replace '^CMAKE_COMMAND:INTERNAL='
    $ctest = ($cache -match '^CMAKE_CTEST_COMMAND:INTERNAL=') -replace '^CMAKE_CTEST_COMMAND:INTERNAL='
    foreach ($feature in 'CEF','FFMPEG') {
        if ($cache -notcontains "MUSXI_ENABLE_${feature}:BOOL=ON") {
            throw "Configure the Windows build with $feature enabled before running the baseline."
        }
    }

    npm.cmd --prefix frontend test
    npm.cmd --prefix frontend run build
    npm.cmd --prefix services test
    $tests = @(
        'library-interface','player-interface','application-gapless','application-reentrancy',
        'application-close','standard-boundary','audio-decoder','audio-drain',
        'application-state','playback-history','extension-worker','music-source-runtime','cef-app-smoke'
    )
    $targets = $tests[0..9] + @('extension-worker-test','music-source-runtime-test','cef_host')
    if ($Storage) {
        $tests += 'local-music'
        $targets += 'local-music'
    }
    & $cmake[0] --build $BuildDir --config Release --target @targets
    & "$PSScriptRoot/test-deployed-services.ps1" -Deployed (Join-Path $BuildDir 'src/cef/Release/services')
    $pattern = '^(' + ($tests -join '|') + ')$'
    $suite = & $ctest[0] --test-dir $BuildDir -C Release -R $pattern --show-only=json-v1 | ConvertFrom-Json
    foreach ($test in $tests) {
        if ($suite.tests.name -notcontains $test) { throw "Missing CTest case: $test" }
    }
    & $ctest[0] --test-dir $BuildDir -C Release -R $pattern --no-tests=error --output-on-failure
    node tests/architecture-baseline.mjs $BuildDir
    if ($Storage) {
        $report = Join-Path 'build/architecture' ("storage-" + [guid]::NewGuid() + ".json")
        python tests/catalog-storage.py --reader (Join-Path $BuildDir 'Release/library-interface.exe') --benchmark |
            Set-Content -LiteralPath $report -Encoding utf8NoBOM
        Write-Host "Storage report $report"
    }
} finally {
    Pop-Location
}
