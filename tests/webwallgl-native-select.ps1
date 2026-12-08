param(
    [Parameter(Mandatory)][string]$Probe,
    [Parameter(Mandatory)][string]$Archive
)

$ErrorActionPreference = 'Stop'
$temp = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName.TrimEnd('\')
$work = Join-Path $temp "Musxi.WebWallGlFixture.$([Guid]::NewGuid())"
$junction = Join-Path $work 'junction'
try {
    [void][IO.Directory]::CreateDirectory($work)
    $fixture = Join-Path $work 'fixture'
    [IO.Compression.ZipFile]::ExtractToDirectory($Archive, $fixture)
    New-Item -ItemType Junction -Path $junction -Target $fixture | Out-Null
    & $Probe $work
    if ($LASTEXITCODE -ne 0) { throw "WebWallGL fixture failed with exit code $LASTEXITCODE" }
} finally {
    if (Test-Path -LiteralPath $work) {
        $resolved = (Resolve-Path -LiteralPath $work).Path
        if ((Split-Path -Parent $resolved) -ne $temp) { throw 'Unexpected fixture directory' }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
