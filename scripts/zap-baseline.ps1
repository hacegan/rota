#requires -Version 7.0
<#
.SYNOPSIS
  P18 OWASP ZAP baseline (passive) scan of the running API.

.DESCRIPTION
  1. Port 8080 must be free; the bootstrap jar must exist (scripts/build.ps1).
  2. Start the API jar with the default profile (in-memory) on port 8080 and wait for /api/health.
     server.address is not set, so the container reaches the host API through host.docker.internal.
  3. docker run zaproxy/zap-stable (VERSIONS.md) zap-baseline.py against
     http://host.docker.internal:8080/api/health; -I: warnings do not fail the run.
  4. Stop only the API process this script started.

  Reports: docs/security/reports/zap-baseline.html and zap-baseline.json (gitignored). Exit 0 when
  both reports exist and ZAP reported no FAIL rule; 1 when ZAP reported a FAIL; 2 when no report was
  produced. P18 records the result only (non-blocking in verify_p18); CI enforces it from P19
  (ADR 0005). The API has no HTML and no crawlable links, so the spider sees little beyond the target
  URL (ASVS.md lists this as a GAP); flags UNVERIFIED (QUESTIONS.md P18 S9).

.EXAMPLE
  pwsh -NoProfile -File scripts/zap-baseline.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$reports = Join-Path $repoRoot 'docs\security\reports'
New-Item -ItemType Directory -Force -Path $reports | Out-Null
$zapImage = 'zaproxy/zap-stable:2.17.1'
foreach ($name in @('zap-baseline.html', 'zap-baseline.json')) { Remove-Item (Join-Path $reports $name) -ErrorAction SilentlyContinue }

$jar = Get-ChildItem (Join-Path $repoRoot 'bootstrap\target') -Filter 'rota-bootstrap-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
if (-not $jar) {
    Write-Host 'bootstrap/target/rota-bootstrap-*.jar missing; run scripts/build.ps1 first.' -ForegroundColor Red
    exit 2
}
if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) {
    Write-Host 'Port 8080 is in use; stop the running API first.' -ForegroundColor Red
    exit 2
}

$outLog = Join-Path $repoRoot 'bootstrap\target\zap-api.out.txt'
$errLog = Join-Path $repoRoot 'bootstrap\target\zap-api.err.txt'
$api = $null
$zapExit = $null
try {
    $api = Start-Process -FilePath 'java' -PassThru -NoNewWindow -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
        -ArgumentList @('-jar', $jar.FullName, '--server.port=8080', "--rota.fixtures-dir=$(Join-Path $repoRoot 'fixtures')")
    $deadline = (Get-Date).AddSeconds(120)
    $up = $false
    while (-not $up -and (Get-Date) -lt $deadline) {
        try { $up = (Invoke-WebRequest -Uri 'http://127.0.0.1:8080/api/health' -TimeoutSec 5 -SkipHttpErrorCheck).StatusCode -eq 200 }
        catch { }
        if (-not $up) { Start-Sleep -Seconds 2 }
    }
    if (-not $up) { throw "API not healthy on 8080 after 120 s (see $outLog)" }

    # /zap/wrk is where zap-baseline.py writes -r/-J reports
    & docker run --rm --add-host 'host.docker.internal:host-gateway' -v "${reports}:/zap/wrk:rw" $zapImage `
        zap-baseline.py -t 'http://host.docker.internal:8080/api/health' -r zap-baseline.html -J zap-baseline.json -I | Out-Host
    $zapExit = $LASTEXITCODE
}
catch {
    Write-Host "ZAP baseline failed: $($_.Exception.Message)" -ForegroundColor Red
}
finally {
    if ($api -and -not $api.HasExited) { Stop-Process -Id $api.Id -Force -ErrorAction SilentlyContinue }
}

$produced = (Test-Path (Join-Path $reports 'zap-baseline.html')) -and (Test-Path (Join-Path $reports 'zap-baseline.json'))
if (-not $produced) {
    Write-Host "ZAP reports missing (zap exit $zapExit)." -ForegroundColor Red
    exit 2
}
# zap-baseline.py: 0 pass, 1 at least one FAIL, 2 warnings only (not with -I), 3 other error
if ($zapExit -eq 0 -or $zapExit -eq 2) {
    Write-Host 'ZAP baseline: no FAIL rules (docs/security/reports/zap-baseline.html).' -ForegroundColor Green
    exit 0
}
Write-Host "ZAP baseline exit $zapExit (docs/security/reports/zap-baseline.html)." -ForegroundColor Yellow
exit 1
