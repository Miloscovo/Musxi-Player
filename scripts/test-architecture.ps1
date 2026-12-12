#Requires -Version 7.3
[CmdletBinding()]
param([string]$BuildDir = 'build/cef-msvc')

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
        'application-state','extension-worker','music-source-runtime','cef-app-smoke'
    )
    $targets = $tests[0..8] + @('extension-worker-test','music-source-runtime-test','cef_host')
    & $cmake[0] --build $BuildDir --config Release --target @targets
    $pattern = '^(' + ($tests -join '|') + ')$'
    $suite = & $ctest[0] --test-dir $BuildDir -C Release -R $pattern --show-only=json-v1 | ConvertFrom-Json
    foreach ($test in $tests) {
        if ($suite.tests.name -notcontains $test) { throw "Missing CTest case: $test" }
    }
    & $ctest[0] --test-dir $BuildDir -C Release -R $pattern --no-tests=error --output-on-failure
    node tests/architecture-baseline.mjs $BuildDir
} finally {
    Pop-Location
}
