#Requires -Version 7.3
param(
    [string]$Exe = "$PSScriptRoot/../build/cef-msvc/src/cef/Release/MusxiPlayerWeb.exe",
    [ValidateRange(1, 100)][int]$Runs = 3,
    [switch]$PaintMetrics,
    [switch]$PartialPaint,
    [switch]$ForceFullPaint,
    [switch]$VerifyPaint
)
$ErrorActionPreference = 'Stop'
if ($VerifyPaint -and $ForceFullPaint) { throw 'Cannot verify regional updates while forcing full paint.' }
if ($ForceFullPaint) { $PaintMetrics = $true }
if ($VerifyPaint) { $PartialPaint = $true }
if ($PartialPaint) { $PaintMetrics = $true }
$Exe = (Resolve-Path -LiteralPath $Exe).Path

function Get-DesktopSample($RootProcess) {
    # CEF launches the same executable for its renderer, GPU and utility processes.
    $tree = @{$RootProcess.Id = $true}
    $all = @(Get-Process -Name $RootProcess.ProcessName -ErrorAction SilentlyContinue)
    do {
        $count = $tree.Count
        foreach ($proc in $all) {
            if ($proc.Parent -and $tree.ContainsKey($proc.Parent.Id)) { $tree[$proc.Id] = $true }
        }
    } while ($count -lt $tree.Count)
    $rows = foreach ($proc in $all) {
        if ($tree.ContainsKey($proc.Id)) {
            [ordered]@{
                id = $proc.Id
                cpuMs = $proc.TotalProcessorTime.TotalMilliseconds
                privateBytes = $proc.PrivateMemorySize64
                threads = $proc.Threads.Count
                handles = $proc.HandleCount
            }
        }
    }
    [pscustomobject]@{
        time = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        processes = @($rows)
    }
}

function Invoke-DesktopTrial {
    $work = [IO.Directory]::CreateTempSubdirectory('musxi-desktop-')
    $profileDir = Join-Path $work.FullName 'catalog-fixture'
    python "$PSScriptRoot/catalog-startup.py" --resource-fixture $profileDir
    if ($LASTEXITCODE) { throw 'Fixture creation failed' }
    $start = [Diagnostics.ProcessStartInfo]::new($Exe, '--test-app --cef-smoke --cef-catalog-smoke=resources')
    if ($PaintMetrics) { $start.Arguments += ' --cef-paint-metrics' }
    if ($PartialPaint) { $start.Arguments += ' --cef-partial-paint' }
    if ($ForceFullPaint) { $start.Arguments += ' --cef-full-paint' }
    if ($VerifyPaint) { $start.Arguments += ' --cef-verify-paint' }
    $start.UseShellExecute = $false
    $start.RedirectStandardOutput = $true
    $start.Environment['TEMP'] = $start.Environment['TMP'] = $work.FullName
    $app = [Diagnostics.Process]::Start($start)
    try {
        $output = $app.StandardOutput.ReadToEndAsync()
        $clock = [Diagnostics.Stopwatch]::StartNew()
        $samples = while (!$app.WaitForExit(500)) {
            if ($clock.Elapsed.TotalSeconds -gt 105) { throw 'Desktop measurement timed out' }
            Get-DesktopSample $app
        }
        if ($app.ExitCode -or !$output.Wait(5000)) { throw "Desktop measurement failed ($($app.ExitCode))" }
        $times = $output.Result.Trim().Split("`n")[-1] | ConvertFrom-Json
        $names = 'idle','playing','trayPlaying','trayIdle','end'
        $results = foreach ($i in 0..3) {
            $from = $times.($names[$i])
            $to = $times.($names[$i+1])
            $points = @($samples | Where-Object { $_.time -ge $from+2000 -and $_.time -lt $to-500 })
            if ($points.Count -lt 10) { throw "Insufficient samples for $($names[$i])" }
            foreach ($point in $points) {
                if ($point.processes.Count -lt 2 -or $app.Id -notin $point.processes.id) {
                    throw "Incomplete process tree at $($point.time) for $($app.Id): $($point.processes.id)"
                }
            }
            [ordered]@{ state = $names[$i]; samples = $points }
        }
        $report = [ordered]@{ main = $app.Id; times = $times; measurements = $results }
        if ($PaintMetrics) {
            $report.paintMode = if ($ForceFullPaint) { 'forced-full' } elseif ($VerifyPaint) { 'verify' } elseif ($PartialPaint) { 'partial' } else { 'full' }
            $report.paint = @(Import-Csv -LiteralPath (Join-Path $profileDir 'paint.csv'))
            if (!$report.paint.Count -or !$report.paint[0].frameBytes) { throw 'Missing paint metrics. Rebuild cef_host.' }
            $regional = $report.paint | Where-Object { [long]$_.copied -lt [long]$_.frameBytes } | Select-Object -First 1
            if ($ForceFullPaint -and $regional) { throw 'Full-paint override ignored.' }
            if ($PartialPaint -and !$ForceFullPaint -and !$regional) {
                throw 'No regional update observed. Check host build and window dimensions.'
            }
        }
        $report | ConvertTo-Json -Depth 8 -Compress
    } finally {
        if (!$app.HasExited) { $app.Kill($true); $app.WaitForExit() }
        $app.Dispose()
        if ($work.Parent.FullName -eq [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetTempPath()) -and
            $work.Name.StartsWith('musxi-desktop-')) { Remove-Item -LiteralPath $work.FullName -Force -Recurse }
    }
}

foreach ($trial in 1..$Runs) { Invoke-DesktopTrial }
