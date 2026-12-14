#requires -Version 7.0
<#
.SYNOPSIS
  P28, dev-only: build docs/demo/rota-demo.gif from the sick-repair frames that the e2e run writes.

.DESCRIPTION
  Run `pwsh -NoProfile -File scripts/verify.ps1 p08` first: e2e/tests/demo.spec.ts writes the frames to
  docs/demo/frames/ (gitignored). This script installs the two dev-only packages pinned in VERSIONS.md
  (gifenc, upng-js) into scripts/demo-gif/node_modules (npm ci when the lockfile exists, otherwise npm
  install, which writes the lockfile to commit), then encodes the GIF.

  The GIF must stay under 2 MB. Full size is tried first; if it is too big, the frames are halved once.
  If it is still too big the script fails; it never trims frames silently.

  Nothing runs at application runtime; the web app gets no new dependency.

.EXAMPLE
  pwsh -NoProfile -File scripts/make-demo-gif.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$toolDir = Join-Path $PSScriptRoot 'demo-gif'
$framesDir = Join-Path $repoRoot 'docs/demo/frames'
$gif = Join-Path $repoRoot 'docs/demo/rota-demo.gif'
$maxBytes = 2MB

$npm = if ($IsWindows) { 'npm.cmd' } else { 'npm' }
if (-not (Get-Command node -ErrorAction SilentlyContinue) -or -not (Get-Command $npm -ErrorAction SilentlyContinue)) {
    Write-Host 'node and npm must be on PATH.' -ForegroundColor Red
    exit 2
}
$frames = @(Get-ChildItem $framesDir -Filter '*.png' -ErrorAction SilentlyContinue)
if ($frames.Count -lt 2) {
    Write-Host "No frames in docs/demo/frames. Run: pwsh -NoProfile -File scripts/verify.ps1 p08" -ForegroundColor Red
    exit 1
}

Push-Location $toolDir
try {
    $install = if (Test-Path (Join-Path $toolDir 'package-lock.json')) { 'ci' } else { 'install' }
    & $npm $install --no-audit --no-fund | Out-Host
    if ($LASTEXITCODE -ne 0) { Write-Host "npm $install exit $LASTEXITCODE" -ForegroundColor Red; exit 1 }
    if ($install -eq 'install') { Write-Host 'Wrote scripts/demo-gif/package-lock.json: commit it.' -ForegroundColor Yellow }

    foreach ($scale in 1, 2) {
        & node (Join-Path $toolDir 'make-gif.cjs') $framesDir $gif $scale | Out-Host
        if ($LASTEXITCODE -ne 0) { Write-Host "make-gif.cjs exit $LASTEXITCODE" -ForegroundColor Red; exit 1 }
        $bytes = (Get-Item $gif).Length
        if ($bytes -lt $maxBytes) {
            Write-Host ("docs/demo/rota-demo.gif: {0} bytes (scale 1/{1}), under 2 MB." -f $bytes, $scale) -ForegroundColor Green
            exit 0
        }
        Write-Host ("{0} bytes at scale 1/{1} is over 2 MB." -f $bytes, $scale) -ForegroundColor Yellow
    }
}
finally {
    Pop-Location
}
Write-Host 'docs/demo/rota-demo.gif is still over 2 MB after halving; not kept as the demo.' -ForegroundColor Red
Remove-Item $gif -ErrorAction SilentlyContinue
exit 1
