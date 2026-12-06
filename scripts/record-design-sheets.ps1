# Records Roborazzi design sheets for the given test classes, holding the same build lock as build.ps1.
# Usage: pwsh -NoProfile -File scripts/record-design-sheets.ps1 tech.musxi.player.design.LyricsSweepSheetTest [...]
param([Parameter(Mandatory = $true, ValueFromRemainingArguments = $true)][string[]]$Classes)
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..')
Push-Location $root
try {
    $common = & git rev-parse --path-format=relative --git-common-dir 2>$null
    $lockRoot = if ($LASTEXITCODE -eq 0) { Split-Path -Parent ([IO.Path]::GetFullPath($common, $root)) } else { $root }
    $lockDirectory = Join-Path $lockRoot '.local/tmp'
    New-Item -ItemType Directory -Path $lockDirectory -Force | Out-Null
    $lockPath = Join-Path $lockDirectory 'gradle-build.lock'
    $deadline = [DateTime]::UtcNow.AddMinutes(20)
    $lock = $null
    while ($null -eq $lock) {
        try { $lock = [IO.File]::Open($lockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) }
        catch [IO.IOException] {
            if ([DateTime]::UtcNow -ge $deadline) { throw 'Timed out waiting for the shared Gradle build lock.' }
            Start-Sleep -Seconds 2
        }
    }
    try {
        $java = Join-Path $env:JAVA_HOME 'bin/java.exe'
        $filters = @($Classes | ForEach-Object { '--tests'; $_ })
        & $java '-cp' 'gradle/wrapper/gradle-wrapper.jar' 'org.gradle.wrapper.GradleWrapperMain' ':app:testDebugUnitTest' '--rerun' @filters '-Proborazzi.test.record=true' '--console=plain'
        if ($LASTEXITCODE -ne 0) { throw "Gradle failed ($LASTEXITCODE)." }
    } finally { $lock.Dispose() }
} finally { Pop-Location }
