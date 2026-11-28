param(
    [Parameter(Mandatory)][string]$Version,
    [Parameter(Mandatory)][string]$MinHostVersion,
    [Parameter(Mandatory)][string]$SigningKey,
    [Parameter(Mandatory)][string]$Output,
    [switch]$ProtectedSigningKey
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$assets = Join-Path $root 'build/webwallgl-renderer'
$paths = [ordered]@{
    'player.html' = Join-Path $assets 'player.html'
    'renderer.js' = Join-Path $assets 'renderer.js'
    'renderer.css' = Join-Path $assets 'renderer.css'
    'LICENSE.txt' = Join-Path $root 'LICENSE'
    'WebWallGL-LICENSE.txt' = Join-Path $root 'licenses/WebWallGL-LICENSE.txt'
    'Mediabunny-LICENSE.txt' = Join-Path $root 'licenses/Mediabunny-LICENSE.txt'
    'THIRD_PARTY_NOTICES.md' = Join-Path $root 'THIRD_PARTY_NOTICES.md'
    'source/frontend/package.json' = Join-Path $root 'frontend/package.json'
    'source/frontend/package-lock.json' = Join-Path $root 'frontend/package-lock.json'
    'source/frontend/vite.wallpaper.config.ts' = Join-Path $root 'frontend/vite.wallpaper.config.ts'
    'source/frontend/src/wallpaper/player.html' = Join-Path $root 'frontend/src/wallpaper/player.html'
    'source/frontend/src/wallpaper/renderer.css' = Join-Path $root 'frontend/src/wallpaper/renderer.css'
    'source/frontend/src/wallpaper/renderer.ts' = Join-Path $root 'frontend/src/wallpaper/renderer.ts'
}
$files = foreach ($name in $paths.Keys) {
    $path = Get-Item -LiteralPath $paths[$name]
    @{path=$name;size=$path.Length;sha256=(Get-FileHash -LiteralPath $path).Hash.ToLowerInvariant()}
}
$manifest = [ordered]@{
    schemaVersion=1; id='com.github.miloscovo.webwallgl'; name='WebWallGL'
    version=$Version; minHostVersion=$MinHostVersion
    permissions=@('wallpaper.directory.read')
    points=@(@{type='Wallpaper';version=1;entry='player.html'})
    files=@($files)
}
$raw = [Text.Encoding]::UTF8.GetBytes(($manifest | ConvertTo-Json -Depth 8 -Compress))
$signer = [Security.Cryptography.ECDsa]::Create()
try {
    $keyPath = (Resolve-Path -LiteralPath $SigningKey).Path
    if ($ProtectedSigningKey) {
        $privateBytes = [Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($keyPath), $null,
            [Security.Cryptography.DataProtectionScope]::CurrentUser)
        try {
            $read = 0
            $signer.ImportPkcs8PrivateKey($privateBytes, [ref]$read)
        } finally { [Array]::Clear($privateBytes, 0, $privateBytes.Length) }
    } else { $signer.ImportFromPem([IO.File]::ReadAllText($keyPath)) }
    if ($signer.KeySize -ne 256) { throw 'Use a P-256 release signing key' }
    $signature = $signer.SignData($raw, [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.DSASignatureFormat]::IeeeP1363FixedFieldConcatenation)
    $destination = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Output)
    $zip = [IO.Compression.ZipFile]::Open($destination, [IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($entry in @(@('manifest.json',$raw), @('manifest.sig',$signature))) {
            $stream = $zip.CreateEntry($entry[0]).Open()
            try { $stream.Write($entry[1],0,$entry[1].Length) } finally { $stream.Dispose() }
        }
        foreach ($name in $paths.Keys) {
            [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$paths[$name],$name)
        }
    } finally { $zip.Dispose() }
    $point = $signer.ExportParameters($false).Q
    [Convert]::ToHexString($point.X + $point.Y).ToLowerInvariant()
} finally { $signer.Dispose() }
