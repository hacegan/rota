#requires -Version 7.0
<#
.SYNOPSIS
  P27 performance gate: run the Gatling simulations for solve, repair and read against a local API and
  record p50 / p95 / throughput to target/perf/results.json. Exit 1 if any p95 target is missed.

.DESCRIPTION
  1. Needs bootstrap/target/rota-bootstrap-*.jar (scripts/build.ps1) and a free 127.0.0.1:8080, unless
     -BaseUrl points at an API that is already running (then nothing is started or stopped).
  2. Starts the API: profile resilience, solver pool 2 platform threads, queue 16 (in-memory store).
  3. Runs perf/ (mvnw -f perf/pom.xml gatling:test) once per simulation. A failed Gatling assertion
     (p95 or success rate) fails that run.
  4. Reads each run's stats table (ROOT row of the generated index.html: p50/p95/throughput),
     compares p95 with perf/src/test/resources/perf-targets.properties,
     writes target/perf/results.json, stops the API it started.
  Targets are never changed by this script. Gatling 4.22 / charts 3.16 report format verified on
  the first local run: no js/stats.json exists; statistics are the index.html table cells
  (col-8 = p50, col-10 = p95, col-6 = requests/sec).

.PARAMETER BaseUrl
  API to test. Default: start one on http://127.0.0.1:8080.

.EXAMPLE
  pwsh -NoProfile -File scripts/perf-test.ps1
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = ''
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$targetsFile = Join-Path $repoRoot 'perf/src/test/resources/perf-targets.properties'
$resultsFile = Join-Path $repoRoot 'target/perf/results.json'
$simulations = [ordered]@{ solve = 'SolveSimulation'; repair = 'RepairSimulation'; read = 'ReadSimulation' }

$targets = @{}
foreach ($line in Get-Content $targetsFile) {
    if ($line -match '^\s*([a-z0-9.-]+)\s*=\s*(\S+)\s*$') { $targets[$Matches[1]] = $Matches[2] }
}

$api = $null
$startedApi = $false
if (-not $BaseUrl) {
    $BaseUrl = 'http://127.0.0.1:8080'
    $jar = Get-ChildItem (Join-Path $repoRoot 'bootstrap/target') -Filter 'rota-bootstrap-*.jar' -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
    if (-not $jar) { Write-Host 'bootstrap jar missing: run scripts/build.ps1 first.' -ForegroundColor Red; exit 2 }
    $probe = [System.Net.Sockets.TcpClient]::new()
    try { $busy = $probe.ConnectAsync('127.0.0.1', 8080).Wait(500) -and $probe.Connected } catch { $busy = $false } finally { $probe.Dispose() }
    if ($busy) { Write-Host 'port 8080 is in use; stop the running API or pass -BaseUrl.' -ForegroundColor Red; exit 2 }
    $outLog = Join-Path $repoRoot 'bootstrap/target/perf-api.out.txt'
    $errLog = Join-Path $repoRoot 'bootstrap/target/perf-api.err.txt'
    $api = Start-Process -FilePath 'java' -PassThru -NoNewWindow -WorkingDirectory $repoRoot -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
        -ArgumentList @('-jar', $jar.FullName, '--server.port=8080', "--rota.fixtures-dir=$(Join-Path $repoRoot 'fixtures')",
        '--spring.profiles.active=resilience', '--rota.solver.pool.threads=2', '--rota.solver.pool.queue=16')
    $startedApi = $true
    $deadline = (Get-Date).AddSeconds(120)
    $up = $false
    while ((Get-Date) -lt $deadline -and -not $up) {
        try { $up = (Invoke-RestMethod -Uri "$BaseUrl/api/health" -TimeoutSec 5).status -eq 'UP' } catch { Start-Sleep -Seconds 2 }
    }
    if (-not $up) {
        if (-not $api.HasExited) { Stop-Process -Id $api.Id -Force }
        Write-Host "API not healthy after 120 s (see $outLog)." -ForegroundColor Red
        exit 1
    }
}

$results = [System.Collections.Generic.List[object]]::new()
$failed = $false
try {
    foreach ($path in $simulations.Keys) {
        $class = $simulations[$path]
        Write-Host "Gatling: $class against $BaseUrl" -ForegroundColor Cyan
        $runStart = Get-Date
        Invoke-Mvnw -q -f (Join-Path $repoRoot 'perf/pom.xml') gatling:test "-Dgatling.simulationClass=dev.rota.perf.$class" "-Drota.baseUrl=$BaseUrl"
        $gatlingExit = $LASTEXITCODE
        $report = Get-ChildItem (Join-Path $repoRoot 'perf/target/gatling') -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like "$($class.ToLowerInvariant())-*" -and $_.LastWriteTime -ge $runStart } |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
        $indexFile = if ($report) { Join-Path $report.FullName 'index.html' } else { $null }
        $target = [int]$targets["$path.p95.ms"]
        $cells = @{}
        if ($indexFile -and (Test-Path $indexFile -PathType Leaf)) {
            # Gatling 4.22 (charts 3.16) report: no js/stats.json; the ROOT row of the stats table
            # in index.html carries total/ok/ko (col-2/3/4), throughput (col-6) and
            # min/p50/p75/p95/p99/max/mean/stddev (col-7..14) as plain <td> values.
            $html = Get-Content $indexFile -Raw
            $rootIdx = $html.IndexOf('id="ROOT"')
            if ($rootIdx -ge 0) {
                foreach ($m in [regex]::Matches($html.Substring($rootIdx), '<td class="value (?:total|ok|ko) col-(\d+)">([0-9.]+)</td>')) {
                    if (-not $cells.ContainsKey($m.Groups[1].Value)) { $cells[$m.Groups[1].Value] = $m.Groups[2].Value }
                }
            }
        }
        if ($cells.Count -eq 0) {
            $results.Add([ordered]@{ path = $path; simulation = $class; error = 'no Gatling index.html stats table for this run'; gatlingExit = $gatlingExit; p95TargetMs = $target; passed = $false })
            $failed = $true
            continue
        }
        $total = [long]$cells['2']; $ok = [long]$cells['3']; $ko = [long]$cells['4']
        $p50 = [double]$cells['8']; $p95 = [double]$cells['10']; $throughput = [double]$cells['6']
        $passed = ($gatlingExit -eq 0) -and ($p95 -lt $target) -and ([long]$ko -eq 0 -or
            (100.0 * [long]$ok / [long]$total) -ge [double]$targets['success.min.percent'])
        if (-not $passed) { $failed = $true }
        $results.Add([ordered]@{
                path          = $path
                simulation    = $class
                requests      = $total
                ok            = $ok
                ko            = $ko
                p50Ms         = $p50
                p95Ms         = $p95
                throughputRps = [math]::Round($throughput, 3)
                p95TargetMs   = $target
                gatlingExit   = $gatlingExit
                passed        = $passed
            })
        Write-Host ("{0,-7} p50 {1} ms, p95 {2} ms (target < {3}), {4} req/s, ko {5}: {6}" -f $path, $p50, $p95, $target,
            [math]::Round($throughput, 2), $ko, $(if ($passed) { 'PASS' } else { 'FAIL' })) `
            -ForegroundColor $(if ($passed) { 'Green' } else { 'Red' })
    }
}
finally {
    if ($startedApi -and $api -and -not $api.HasExited) { Stop-Process -Id $api.Id -Force -ErrorAction SilentlyContinue }
}

$document = [ordered]@{
    generatedAt = (Get-Date).ToUniversalTime().ToString('o')
    api         = [ordered]@{ baseUrl = $BaseUrl; startedByScript = $startedApi; profile = $(if ($startedApi) { 'resilience' } else { 'external' }); solverPoolThreads = $(if ($startedApi) { 2 } else { $null }) }
    targetsFile = 'perf/src/test/resources/perf-targets.properties'
    results     = $results
    passed      = -not $failed
}
New-Item -ItemType Directory -Force -Path (Split-Path $resultsFile) | Out-Null
$document | ConvertTo-Json -Depth 6 | Set-Content -Path $resultsFile -Encoding utf8
Write-Host "Wrote $resultsFile" -ForegroundColor Cyan
if ($failed) { Write-Host 'Performance gate FAILED.' -ForegroundColor Red; exit 1 }
Write-Host 'Performance gate passed.' -ForegroundColor Green
exit 0
