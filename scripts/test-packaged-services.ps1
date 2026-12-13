param(
    [Parameter(Mandatory=$true)][string]$Installer,
    [string]$Extractor="$PSScriptRoot/../build/tools/innounp-2/innounp.exe"
)
$ErrorActionPreference='Stop'
if (-not (Test-Path -LiteralPath $Extractor -PathType Leaf)) { throw 'Provide innounp.exe using -Extractor to verify the actual installer payload.' }
$testRoot=Join-Path ([IO.Path]::GetTempPath()) ('musxi-package-services-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $testRoot | Out-Null
try {
    & $Extractor -x -y "-d$testRoot" $Installer '{app}\services\*' '{app}\runtime\*' *> (Join-Path $testRoot 'extract.log')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot extract installer service payload.' }
    & "$PSScriptRoot/test-deployed-services.ps1" -Deployed (Join-Path $testRoot '{app}/services')
} finally {
    $resolved=[IO.Path]::GetFullPath($testRoot)
    $tempPrefix=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')+'\'
    if (-not $resolved.StartsWith($tempPrefix,[StringComparison]::OrdinalIgnoreCase)) { throw 'Unexpected extraction cleanup path.' }
    Remove-Item -LiteralPath $resolved -Recurse -Force
}
