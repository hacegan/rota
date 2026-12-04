#requires -Version 7.0
<#
.SYNOPSIS
  Rota P16 verifier: observability as code (profile obs, obs compose stack, Grafana provisioning,
  SLOs) with a live smoke run against Prometheus, Tempo and Loki.

.DESCRIPTION
  Needs Docker running and ports 8080 (API), 9090, 3100, 3200, 4318 and 3001 free on 127.0.0.1.
  The smoke starts the obs stack (scripts/dev-up.ps1 -Stack obs) and the API jar with profile obs,
  and always stops both again: the API process it started, and the stack with
  scripts/dev-down.ps1 -Stack obs, which never removes volumes.

  Dot-sources scripts/env.ps1, then checks:
    static      obs.yml (no "version:", VERSIONS.md images, 127.0.0.1 ports, named volumes,
                healthchecks); platform/obs files; dashboard JSON with the five panels; SLO.md;
                dev-up/dev-down -Stack obs without -v; profile gating; loki4j version
    config      docker compose config --quiet for all eight compose files (.env.example)
    build       scripts/build.ps1
    test        scripts/test.ps1 (all modules, including Testcontainers tests)
    reports     ObservabilityProfileTest, DefaultProfileWiringTest, RosterApiTest
    archunit    all ArchUnit reports green (rules unchanged)
    smoke       stack up, API healthy, POST /api/rosters/solve?fixture=mini, then:
                Prometheus up{job="rota"} == 1; Tempo has a trace of service rota for the solve;
                Loki has log lines containing that traceId; stack stopped (volumes kept)

  P08 (browser E2E against the default profile) is verified by its own script: verify p08.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p16
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$composeDir = Join-Path $repoRoot 'platform\compose'
$envExample = Join-Path $repoRoot '.env.example'
$script:Results = [System.Collections.Generic.List[object]]::new()

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-18} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
}

function Test-SurefireReport {
    param(
        [Parameter(Mandatory)][string]$Module,
        [Parameter(Mandatory)][string]$Pattern
    )
    $report = Get-ChildItem (Join-Path $repoRoot "$Module\target\surefire-reports") -Filter $Pattern -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $report) { return "$Module $Pattern surefire report missing" }
    $text = Get-Content $report.FullName -Raw
    if ($text -notmatch 'Tests run:\s*([0-9]+)' -or [int]$Matches[1] -lt 1) { return "$Module $($report.Name): no tests ran" }
    if ($text -match 'Failures:\s*0' -and $text -match 'Errors:\s*0' -and $text -notmatch 'Skipped:\s*[1-9]') { return $null }
    return "$Module $($report.Name): " + (($text -replace '\r?\n', ' ').Trim())
}

function Get-FileText {
    param([Parameter(Mandatory)][string]$RelativePath)
    $path = Join-Path $repoRoot $RelativePath
    if (Test-Path $path -PathType Leaf) { return Get-Content $path -Raw }
    return $null
}

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Pattern)
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $Pattern) { return $Matches[1] }
    }
    return $null
}

function Get-CodeText {
    param([string]$Text)
    if ($null -eq $Text) { return $null }
    return ($Text -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
}

# Polls $Probe (returns a value or $null) until it returns a value or the timeout passes.
function Wait-For {
    param([Parameter(Mandatory)][scriptblock]$Probe, [int]$TimeoutSeconds = 90, [int]$IntervalSeconds = 2)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $value = & $Probe
            if ($null -ne $value) { return $value }
        }
        catch { }
        Start-Sleep -Seconds $IntervalSeconds
    }
    return $null
}

Write-Host 'Rota P16 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running; the smoke run starts and stops the obs stack (volumes kept).' -ForegroundColor Yellow
Write-Host ''

# --- Static checks ---
$staticProblems = @()
foreach ($file in @('platform\compose\obs.yml', 'platform\obs\prometheus.yml', 'platform\obs\tempo.yaml',
        'platform\obs\loki-config.yaml', 'platform\obs\grafana\provisioning\datasources\datasources.yaml',
        'platform\obs\grafana\provisioning\dashboards\dashboards.yaml', 'platform\obs\grafana\dashboards\rota-overview.json',
        'docs\obs\SLO.md', 'bootstrap\src\main\resources\application-obs.properties',
        'bootstrap\src\main\resources\logback-spring.xml',
        'bootstrap\src\main\java\dev\rota\bootstrap\ObservabilityConfiguration.java',
        'bootstrap\src\main\java\dev\rota\bootstrap\MeteredSchedulingPort.java',
        'bootstrap\src\test\java\dev\rota\bootstrap\ObservabilityProfileTest.java')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $staticProblems += "$($file -replace '\\', '/') missing" }
}
$obs = Get-CodeText (Get-FileText 'platform\compose\obs.yml')
if ($obs) {
    if ($obs -match '(?m)^version\s*:') { $staticProblems += 'obs.yml has a top-level "version:" key' }
    foreach ($image in @(
            @{ Name = 'prom/prometheus'; Row = '^\|\s*`prom/prometheus`[^|]*\|\s*([^|\s]+)\s*\|' },
            @{ Name = 'grafana/grafana'; Row = '^\|\s*`grafana/grafana`[^|]*\|\s*([^|\s]+)\s*\|' },
            @{ Name = 'grafana/loki'; Row = '^\|\s*`grafana/loki`[^|]*\|\s*([^|\s]+)\s*\|' },
            @{ Name = 'grafana/tempo'; Row = '^\|\s*`grafana/tempo`[^|]*\|\s*([^|\s]+)\s*\|' })) {
        $tag = Get-VersionsValue $image.Row
        if (-not $tag) { $staticProblems += "VERSIONS.md has no $($image.Name) row" }
        elseif ($obs -notmatch "(?m)^\s*image:\s*$([regex]::Escape($image.Name)):$([regex]::Escape($tag))\s*$") { $staticProblems += "obs.yml does not use $($image.Name):$tag" }
    }
    $ports = [regex]::Matches($obs, '(?m)^\s*-\s*"([^"]+:\d+)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -match ':\d+:\d+$|^\d+:\d+$' }
    foreach ($port in $ports) {
        if ($port -notmatch '^127\.0\.0\.1:') { $staticProblems += "obs.yml port $port is not bound to 127.0.0.1" }
    }
    if (@($ports).Count -lt 5) { $staticProblems += 'obs.yml publishes fewer ports than expected (9090, 3100, 3200, 4318, 3001)' }
    foreach ($volume in @('rota-prometheusdata', 'rota-lokidata', 'rota-tempodata', 'rota-grafanadata')) {
        if ($obs -notmatch "(?m)^\s*${volume}:\s*$") { $staticProblems += "named volume $volume missing" }
    }
    if (([regex]::Matches($obs, '(?m)^\s*healthcheck:')).Count -lt 4) { $staticProblems += 'not every obs service has a healthcheck' }
}
$dashboardText = Get-FileText 'platform\obs\grafana\dashboards\rota-overview.json'
try {
    $titles = @(($dashboardText | ConvertFrom-Json).panels.title)
    foreach ($needle in @('HTTP', 'Solve', 'Unassigned', 'DLQ', 'Saga')) {
        if (-not ($titles | Where-Object { $_ -match $needle })) { $staticProblems += "dashboard has no '$needle' panel" }
    }
}
catch { $staticProblems += "dashboard JSON does not parse: $($_.Exception.Message)" }
$slo = Get-FileText 'docs\obs\SLO.md'
if (([regex]::Matches([string]$slo, '(?m)^## SLO \d')).Count -ne 2) { $staticProblems += 'SLO.md does not define exactly two SLOs' }
foreach ($needle in @('Target', 'Error budget', '```promql')) {
    if ($slo -notmatch [regex]::Escape($needle)) { $staticProblems += "SLO.md lacks $needle" }
}
foreach ($script in @('dev-up.ps1', 'dev-down.ps1')) {
    $text = Get-FileText "scripts\$script"
    if ($text -notmatch 'obs\.yml' -or $text -notmatch "'obs'") { $staticProblems += "$script does not handle -Stack obs" }
}
$downCode = ((Get-FileText 'scripts\dev-down.ps1') -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
if ($downCode -match 'compose[^\n]*\b(down|rm)\b[^\n]*\s(-v\b|--volumes)') { $staticProblems += 'dev-down.ps1 removes volumes' }
$defaultProps = Get-FileText 'bootstrap\src\main\resources\application.properties'
if ($defaultProps -notmatch '(?m)^management\.server\.port=-1\s*$') { $staticProblems += 'application.properties does not switch actuator HTTP off (default profile)' }
$obsProps = Get-FileText 'bootstrap\src\main\resources\application-obs.properties'
if ($obsProps -notmatch '(?m)^management\.endpoints\.web\.exposure\.include=.*prometheus') { $staticProblems += 'application-obs.properties does not expose prometheus' }
$obsConfig = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\ObservabilityConfiguration.java'
if ($obsConfig -notmatch '@Profile\("obs"\)\s*\r?\npublic class ObservabilityConfiguration') { $staticProblems += 'ObservabilityConfiguration is not @Profile("obs")' }
foreach ($meter in @('rota.solve.duration', 'rota.repair.duration', 'rota.roster.unassigned.seats', 'rota.jobs.dlq.depth', 'rota.saga.compensations')) {
    if (-not ((Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\MeteredSchedulingPort.java') + $obsConfig).Contains("`"$meter`"")) { $staticProblems += "custom meter $meter missing" }
}
$logback = Get-FileText 'bootstrap\src\main\resources\logback-spring.xml'
if ($logback -notmatch '<springProfile name="obs">' -or $logback -notmatch 'Loki4jAppender' -or $logback -notmatch 'traceId=%X\{traceId') { $staticProblems += 'logback-spring.xml: no obs Loki appender with traceId' }
$loki4j = Get-VersionsValue '^\|\s*`com\.github\.loki4j:loki-logback-appender`\s*\|\s*([^|\s]+)\s*\|'
if ((Get-FileText 'bootstrap\pom.xml') -notmatch "(?s)<artifactId>loki-logback-appender</artifactId>\s*<version>$([regex]::Escape([string]$loki4j))</version>") { $staticProblems += "bootstrap/pom.xml loki-logback-appender is not $loki4j (VERSIONS.md)" }
foreach ($pure in @('domain', 'application')) {
    if ((Get-FileText "$pure\pom.xml") -match 'micrometer|opentelemetry|actuator|loki4j') { $staticProblems += "$pure/pom.xml references observability libraries" }
}
if ($staticProblems.Count -gt 0) { Add-Result -Name 'static' -Status FAIL -Detail ($staticProblems -join '; ') }
else { Add-Result -Name 'static' -Status OK -Detail 'obs.yml, platform/obs, dashboard (5 panels), SLO.md, profile gating, scripts' }

# --- Docker ---
$dockerOk = $false
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Add-Result -Name 'docker' -Status FAIL -Detail 'docker not on PATH' }
else {
    & docker info *> $null
    if ($LASTEXITCODE -eq 0) { $dockerOk = $true; Add-Result -Name 'docker' -Status OK -Detail 'daemon reachable' }
    else { Add-Result -Name 'docker' -Status FAIL -Detail "docker info exit $LASTEXITCODE (start Docker Desktop)" }
}

# --- 1. docker compose config ---
if ($dockerOk) {
    $esTag = Get-VersionsValue '^\|\s*`elasticsearch`[^|]*\|\s*([^|\s]+)\s*\|'
    if ($esTag) { $env:ELASTICSEARCH_TAG = $esTag }
    $files = @('postgres.yml', 'kafka.yml', 'connect.yml', 'redis.yml', 'elasticsearch.yml', 'mongodb.yml', 'rabbitmq.yml', 'obs.yml') |
        ForEach-Object { '-f'; (Join-Path $composeDir $_) }
    & docker compose --env-file $envExample @files config --quiet | Out-Host
    if ($LASTEXITCODE -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (all eight files)' }
    else { Add-Result -Name 'config' -Status FAIL -Detail "docker compose config exit $LASTEXITCODE" }
}
else { Add-Result -Name 'config' -Status FAIL -Detail 'skipped (Docker not reachable)' }

# --- 2. build + tests + ArchUnit ---
& (Join-Path $PSScriptRoot 'build.ps1')
$buildExit = $LASTEXITCODE
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'mvnw -q -DskipTests package' }
else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }

if ($buildExit -eq 0 -and $dockerOk) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test' }
    else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed or Docker not reachable)' }

$reportGroups = @(
    @{ Name = 'reports'; Detail = 'obs profile meters; default profile unchanged; synchronous API green'; Checks = @(
            @{ M = 'bootstrap'; P = '*ObservabilityProfileTest*.txt' },
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'all ArchUnit rules (unchanged) green'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'persistence'; P = '*PersistenceArchitectureTest*.txt' },
            @{ M = 'messaging'; P = '*MessagingArchitectureTest*.txt' },
            @{ M = 'projection'; P = '*ProjectionArchitectureTest*.txt' },
            @{ M = 'search'; P = '*SearchArchitectureTest*.txt' },
            @{ M = 'jobs'; P = '*JobsArchitectureTest*.txt' },
            @{ M = 'saga'; P = '*SagaArchitectureTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    if ($problems.Count -eq 0) { Add-Result -Name $group.Name -Status OK -Detail $group.Detail }
    else { Add-Result -Name $group.Name -Status FAIL -Detail ($problems -join '; ') }
}

# --- 3. Live smoke ---
$jar = Get-ChildItem (Join-Path $repoRoot 'bootstrap\target') -Filter 'rota-bootstrap-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
# TCP connect instead of the Windows-only Get-NetTCPConnection (same answer: something listens on 8080)
$probe = [System.Net.Sockets.TcpClient]::new()
try { $portBusy = $probe.ConnectAsync('127.0.0.1', 8080).Wait(500) -and $probe.Connected } catch { $portBusy = $false } finally { $probe.Dispose() }
if (-not $dockerOk -or $buildExit -ne 0 -or -not $jar) {
    Add-Result -Name 'smoke' -Status FAIL -Detail 'skipped (Docker not reachable, build failed or bootstrap jar missing)'
}
elseif ($portBusy) {
    Add-Result -Name 'smoke' -Status FAIL -Detail 'port 8080 is in use; stop the running API first (Prometheus scrapes host.docker.internal:8080)'
}
else {
    $smokeProblems = @()
    $api = $null
    $outLog = Join-Path $repoRoot 'bootstrap\target\obs-smoke.out.txt'
    $errLog = Join-Path $repoRoot 'bootstrap\target\obs-smoke.err.txt'
    try {
        & (Join-Path $PSScriptRoot 'dev-up.ps1') -Stack obs
        if ($LASTEXITCODE -ne 0) { throw "dev-up.ps1 -Stack obs exit $LASTEXITCODE" }

        $api = Start-Process -FilePath 'java' -PassThru -NoNewWindow -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
            -ArgumentList @('-jar', $jar.FullName, '--server.port=8080', "--rota.fixtures-dir=$(Join-Path $repoRoot 'fixtures')",
            '--spring.profiles.active=obs')
        $healthy = Wait-For -TimeoutSeconds 120 -Probe {
            if ((Invoke-RestMethod -Uri 'http://127.0.0.1:8080/actuator/health' -TimeoutSec 5).status -eq 'UP') { $true } else { $null }
        }
        if (-not $healthy) { throw "API not healthy on 8080 after 120 s (see $outLog)" }

        $roster = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8080/api/rosters/solve?fixture=mini' -TimeoutSec 120
        if (-not $roster.id) { throw 'POST /api/rosters/solve?fixture=mini returned no roster id' }

        # Prometheus: the API target is scraped and up
        $up = Wait-For -TimeoutSeconds 90 -Probe {
            $q = [uri]::EscapeDataString('up{job="rota"}')
            $r = Invoke-RestMethod -Uri "http://127.0.0.1:9090/api/v1/query?query=$q" -TimeoutSec 5
            if (@($r.data.result).Count -gt 0 -and $r.data.result[0].value[1] -eq '1') { '1' } else { $null }
        }
        if ($up -ne '1') { $smokeProblems += 'Prometheus up{job="rota"} is not 1' }

        # Tempo: a trace of service rota for the solve request (TraceQL search)
        $traceId = Wait-For -TimeoutSeconds 90 -Probe {
            $q = [uri]::EscapeDataString('{resource.service.name="rota"}')
            $r = Invoke-RestMethod -Uri "http://127.0.0.1:3200/api/search?q=$q&limit=50" -TimeoutSec 5
            $trace = @($r.traces) | Where-Object { $_.rootServiceName -eq 'rota' -and $_.rootTraceName -match 'solve' } | Select-Object -First 1
            # Tempo may drop leading zeros; the log MDC always has 32 hex digits
            if ($trace) { ([string]$trace.traceID).ToLowerInvariant().PadLeft(32, '0') } else { $null }
        }
        if (-not $traceId) { $smokeProblems += 'Tempo has no trace of service rota for POST /api/rosters/solve' }
        else {
            # Loki: log lines of that request carry its traceId
            $lines = Wait-For -TimeoutSeconds 90 -Probe {
                $q = [uri]::EscapeDataString("{app=`"rota`"} |= `"traceId=$traceId`"")
                $r = Invoke-RestMethod -Uri "http://127.0.0.1:3100/loki/api/v1/query_range?query=$q&limit=20" -TimeoutSec 5
                $count = (@($r.data.result) | ForEach-Object { @($_.values).Count } | Measure-Object -Sum).Sum
                if ($count -gt 0) { $count } else { $null }
            }
            if (-not $lines) { $smokeProblems += "Loki has no log line containing traceId $traceId" }
        }
    }
    catch {
        $smokeProblems += $_.Exception.Message
    }
    finally {
        # Only the process this script started; then the obs stack, volumes kept.
        if ($api -and -not $api.HasExited) { Stop-Process -Id $api.Id -Force -ErrorAction SilentlyContinue }
        & (Join-Path $PSScriptRoot 'dev-down.ps1') -Stack obs
        if ($LASTEXITCODE -ne 0) { $smokeProblems += "dev-down.ps1 -Stack obs exit $LASTEXITCODE" }
    }
    if ($smokeProblems.Count -gt 0) { Add-Result -Name 'smoke' -Status FAIL -Detail ($smokeProblems -join '; ') }
    else { Add-Result -Name 'smoke' -Status OK -Detail "up{job=rota}=1; Tempo trace $traceId; Loki lines $lines; stack stopped, volumes kept" }
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')

Write-Host ''
Write-Host ("P16 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P16 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P16 verify passed.' -ForegroundColor Green
exit 0
