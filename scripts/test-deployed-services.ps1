param([string]$Deployed = "$PSScriptRoot/../build/cef-msvc/src/cef/Release/services")

$ErrorActionPreference = 'Stop'
$Deployed = (Resolve-Path -LiteralPath $Deployed).Path
# An older setup-cloud snapshot must not replace current service sources.
$sources = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot '../services') -File | Where-Object {
    $_.Extension -in '.cjs','.py' -and $_.Name -notmatch '(\.test\.cjs|_test\.py|^setup_python_runtime\.py)$'
}
foreach ($manifest in 'MusxiPlayerTest.iss','MusxiPlayerUpgrade.iss') {
    $lines = Get-Content -LiteralPath (Join-Path $PSScriptRoot "../installer/$manifest")
    $inFiles = $false
    $entries = foreach ($line in $lines) {
        if ($line -match '^\s*\[(.+)\]') { $inFiles = $Matches[1] -eq 'Files' }
        if ($inFiles -and $line -match '^\s*Source:\s*"\.\.\\services\\([^\\"]+)";\s*DestDir:\s*"\{app\}\\services";') {
            $Matches[1]
        }
    }
    foreach ($source in $sources) {
        if ($source.Name -notin $entries) { throw "$manifest missing service: $($source.Name)" }
    }
}
foreach ($source in $sources) {
    $target = Join-Path $Deployed $source.Name
    if (!(Test-Path -LiteralPath $target -PathType Leaf) -or
        (Get-FileHash -LiteralPath $source.FullName).Hash -ne (Get-FileHash -LiteralPath $target).Hash) {
        throw "Missing or stale service: $($source.Name)"
    }
}

# Exercise both entry points without accounts, network requests or a pairing listener.
$node = Join-Path (Split-Path -Parent $Deployed) 'runtime/node.exe'
& $node --no-global-search-paths "$PSScriptRoot/test-service-dependencies.cjs" $Deployed
if ($LASTEXITCODE -ne 0) { throw 'Unexpected deployed dependencies. Refresh services/node_modules from a clean staging directory.' }
$probe = @"
const {spawnSync} = require('node:child_process');
const cwd = process.argv[1];
for (const [entry, op, valid] of [
  ['bridge.cjs', '__package_probe__', r => r?.ok === false && r.error === '\u672a\u77e5\u64cd\u4f5c'],
  ['lan-pairing-server.cjs', 'poll', r => r?.ok === true && r.data?.status === 'idle']
]) {
  const child = spawnSync(process.execPath, ['--no-global-search-paths', entry], {
    cwd, input: JSON.stringify({op}) + '\n', encoding: 'utf8', timeout: 15000, windowsHide: true
  });
  let reply;
  try { reply = JSON.parse(child.stdout); } catch {}
  if (child.error || child.status !== 0 || !valid(reply)) {
    console.error('Service startup/IPC failed for ' + entry);
    process.exitCode = 1;
  }
}
"@
& $node -e $probe $Deployed
if ($LASTEXITCODE -ne 0) { throw 'Deployed service IPC verification failed.' }
Write-Output "Verified $($sources.Count) service files and both bridge and LAN pairing IPC."
