param(
    [Parameter(Mandatory)][string]$Worker,
    [Parameter(Mandatory)][string]$Probe
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$temp = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName.TrimEnd('\')
$work = Join-Path $temp "Musxi.SandboxFixture.$([Guid]::NewGuid())"
$fixture = Join-Path $work 'fixture'
$extracted = Join-Path $work 'extracted'
$zip = Join-Path $work 'fixture.zip'
$workerFile = Get-Item -LiteralPath $Worker
$manifest = [ordered]@{
    schemaVersion = 1
    id = 'org.musxi-labs.sandbox-fixture'
    name = 'Sandbox fixture'
    version = '1.0.0'
    minHostVersion = '0.7.1'
    points = @(@{type='SandboxFixture';version=1;entry='worker.exe'})
    permissions = @('fixture.account.read')
    files = @(@{path='worker.exe';size=$workerFile.Length;sha256=(Get-FileHash -LiteralPath $Worker).Hash.ToLowerInvariant()})
}
$signer = [Security.Cryptography.ECDsaCng]::new()
try {
    $signer.KeySize = 256
    [void][IO.Directory]::CreateDirectory($fixture)
    $manifestPath = Join-Path $fixture 'manifest.json'
    $bytes = [Text.Encoding]::UTF8.GetBytes(($manifest | ConvertTo-Json -Depth 8 -Compress))
    [IO.File]::WriteAllBytes($manifestPath, $bytes)
    $signature = $signer.SignData($bytes, [Security.Cryptography.HashAlgorithmName]::SHA256)
    [IO.File]::WriteAllBytes((Join-Path $fixture 'manifest.sig'), $signature)
    Copy-Item -LiteralPath $Worker -Destination (Join-Path $fixture 'worker.exe')
    [IO.Compression.ZipFile]::CreateFromDirectory($fixture, $zip)
    [IO.Compression.ZipFile]::ExtractToDirectory($zip, $extracted)
    $public = $signer.Key.Export([Security.Cryptography.CngKeyBlobFormat]::EccPublicBlob)
    $point = [BitConverter]::ToString($public, 8).Replace('-', '').ToLowerInvariant()
    & $Probe $extracted (Get-FileHash -LiteralPath $manifestPath).Hash.ToLowerInvariant() (Join-Path $work 'host') $point
    if ($LASTEXITCODE -ne 0) { throw "Sandbox fixture failed with exit code $LASTEXITCODE" }
} finally {
    $signer.Dispose()
    if (Test-Path -LiteralPath $work) {
        $resolved = (Resolve-Path -LiteralPath $work).Path
        if ((Split-Path -Parent $resolved) -ne $temp) { throw 'Unexpected fixture directory' }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
