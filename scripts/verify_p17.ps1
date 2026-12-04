#requires -Version 7.0
<#
.SYNOPSIS
  Rota P17 verifier: Mimir + Jaeger + ELK behind one OpenTelemetry Collector (obs2 compose stack,
  profile obs2, ADR 0004) with a live smoke run.

.DESCRIPTION
  Needs Docker running, about 6 GB free for the containers, and port 8080 free. The smoke starts the
  elasticsearch, obs and obs2 stacks (scripts/dev-up.ps1) and the API jar with profile obs2, and
  always stops all of it again: the API process it started, then dev-down.ps1 -Stack obs2, obs and
  elasticsearch, which never remove volumes. A stack that was already running is stopped too.

  Dot-sources scripts/env.ps1, then checks:
    static      obs2.yml (no "version:", VERSIONS.md images, 127.0.0.1 ports, collector 4327->4317 and
                4328->4318, named volumes, Logstash heap 512m, Kibana memory cap, host.docker.internal
                with host-gateway); collector pipelines; logstash.conf; mimir.yaml; prometheus.yml
                remote_write with the P16 scrape jobs unchanged; Grafana Mimir/Jaeger datasources and
                the Prometheus-vs-Mimir panel; Kibana data view; profile obs2; ADR 0004; dev scripts
    config      docker compose config --quiet for all nine compose files (.env.example)
    build       scripts/build.ps1
    test        scripts/test.ps1 (all modules, including Testcontainers tests)
    reports     ObservabilityObs2ProfileTest, ObservabilityProfileTest, DefaultProfileWiringTest, RosterApiTest
    archunit    all ArchUnit reports green (rules unchanged)
    smoke       stacks up, API (obs2) healthy, POST /api/rosters/solve?fixture=mini, then:
                Mimir up{job="rota"} == 1; Jaeger /api/services contains rota; Elasticsearch
                rota-logs _count > 0; Kibana /api/status available (and data view rota-logs); stacks
                stopped (volumes kept)

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p17
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$composeDir = Join-Path $repoRoot 'platform\compose'
$envExample = Join-Path $repoRoot '.env.example'
$script:Results = [System.Collections.Generic.List[object]]::new()

# Profile obs2 sets these keys itself; an inherited environment variable (e.g. from .env, P16) would win.
Remove-Item Env:OTLP_TRACES_URL, Env:LOKI_URL -ErrorAction SilentlyContinue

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
    param([Parameter(Mandatory)][scriptblock]$Probe, [int]$TimeoutSeconds = 90, [int]$IntervalSeconds = 3)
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

Write-Host 'Rota P17 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running; the smoke starts and stops elasticsearch + obs + obs2 (volumes kept).' -ForegroundColor Yellow
Write-Host ''

# --- Static checks ---
$staticProblems = @()
foreach ($file in @('platform\compose\obs2.yml', 'platform\obs2\collector-config.yaml', 'platform\obs2\logstash.conf',
        'platform\obs2\mimir.yaml', 'platform\obs2\kibana\rota-logs-data-view.json',
        'bootstrap\src\main\resources\application-obs2.properties',
        'bootstrap\src\test\java\dev\rota\bootstrap\ObservabilityObs2ProfileTest.java',
        'docs\adr\0004-single-collector-dual-backends.md')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $staticProblems += "$($file -replace '\\', '/') missing" }
}
$obs2 = Get-CodeText (Get-FileText 'platform\compose\obs2.yml')
if ($obs2) {
    if ($obs2 -match '(?m)^version\s*:') { $staticProblems += 'obs2.yml has a top-level "version:" key' }
    foreach ($image in @(
            @{ Name = 'grafana/mimir'; Row = '^\|\s*`grafana/mimir`[^|]*\|\s*([^|\s]+)\s*\|' },
            @{ Name = 'jaegertracing/all-in-one'; Row = '^\|\s*`jaegertracing/all-in-one`[^|]*\|\s*([^|\s]+)\s*\|' },
            @{ Name = 'otel/opentelemetry-collector-contrib'; Row = '^\|\s*`otel/opentelemetry-collector-contrib`[^|]*\|\s*([^|\s]+)\s*\|' },
            @{ Name = 'logstash'; Row = '^\|\s*`logstash`[^|]*\|\s*([^|\s]+)\s*\|' },
            @{ Name = 'kibana'; Row = '^\|\s*`kibana`[^|]*\|\s*([^|\s]+)\s*\|' })) {
        $tag = Get-VersionsValue $image.Row
        if (-not $tag) { $staticProblems += "VERSIONS.md has no $($image.Name) row" }
        elseif ($obs2 -notmatch "(?m)^\s*image:\s*$([regex]::Escape($image.Name)):$([regex]::Escape($tag))\s*$") { $staticProblems += "obs2.yml does not use $($image.Name):$tag" }
    }
    $ports = [regex]::Matches($obs2, '(?m)^\s*-\s*"([^"]+:\d+)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -match ':\d+:\d+$|^\d+:\d+$' }
    foreach ($port in $ports) {
        if ($port -notmatch '^127\.0\.0\.1:') { $staticProblems += "obs2.yml port $port is not bound to 127.0.0.1" }
    }
    if ($obs2 -notmatch '"127\.0\.0\.1:4327:4317"') { $staticProblems += 'collector gRPC is not 127.0.0.1:4327->4317' }
    if ($obs2 -notmatch '"127\.0\.0\.1:4328:4318"') { $staticProblems += 'collector HTTP is not 127.0.0.1:4328->4318' }
    if ($obs2 -match '"127\.0\.0\.1:4318:') { $staticProblems += 'obs2.yml publishes host port 4318 (Tempo owns it)' }
    foreach ($volume in @('rota-mimirdata', 'rota-jaegerdata', 'rota-logstashdata', 'rota-kibanadata')) {
        if ($obs2 -notmatch "(?m)^\s*${volume}:\s*$") { $staticProblems += "named volume $volume missing" }
    }
    if ($obs2 -notmatch 'LS_JAVA_OPTS:\s*"-Xms512m -Xmx512m"') { $staticProblems += 'Logstash heap is not capped at 512m' }
    if ($obs2 -notmatch '(?s)kibana:\s.*?mem_limit:') { $staticProblems += 'Kibana memory is not capped' }
    if (([regex]::Matches($obs2, 'host\.docker\.internal:host-gateway')).Count -lt 3) { $staticProblems += 'collector, logstash and kibana need extra_hosts host-gateway' }
}
$collector = Get-FileText 'platform\obs2\collector-config.yaml'
foreach ($needle in @('grpc:', 'http:', 'otlphttp/tempo', 'otlp/jaeger', 'otlphttp/loki', 'otlphttp/logstash', 'prometheus:',
        'exporters: [otlphttp/tempo, otlp/jaeger]', 'exporters: [otlphttp/loki, otlphttp/logstash]', 'exporters: [prometheus]')) {
    if (-not $collector -or -not $collector.Contains($needle)) { $staticProblems += "collector-config.yaml lacks '$needle'" }
}
$logstash = Get-FileText 'platform\obs2\logstash.conf'
if ($logstash -notmatch 'index\s*=>\s*"rota-logs"' -or $logstash -notmatch 'host\.docker\.internal:9200') { $staticProblems += 'logstash.conf does not write rota-logs via host.docker.internal:9200' }
if ((Get-FileText 'platform\obs2\mimir.yaml') -notmatch '(?m)^target:\s*all') { $staticProblems += 'mimir.yaml is not monolithic (target: all)' }
$prom = Get-FileText 'platform\obs\prometheus.yml'
if ($prom -notmatch 'remote_write:' -or $prom -notmatch 'host\.docker\.internal:9009/api/v1/push') { $staticProblems += 'prometheus.yml has no remote_write to Mimir' }
foreach ($needle in @('job_name: rota', 'metrics_path: /actuator/prometheus', 'host.docker.internal:8080', 'job_name: prometheus', 'scrape_interval: 5s')) {
    if (-not $prom.Contains($needle)) { $staticProblems += "prometheus.yml lost P16 setting '$needle'" }
}
$ds = Get-FileText 'platform\obs\grafana\provisioning\datasources\datasources.yaml'
foreach ($uid in @('prometheus', 'loki', 'tempo', 'mimir', 'jaeger')) {
    if ($ds -notmatch "(?m)^\s*uid:\s*$uid\s*$") { $staticProblems += "Grafana datasource uid $uid missing" }
}
try {
    $panels = @((Get-FileText 'platform\obs\grafana\dashboards\rota-overview.json' | ConvertFrom-Json).panels)
    $compare = $panels | Where-Object { @($_.targets.datasource.uid) -contains 'prometheus' -and @($_.targets.datasource.uid) -contains 'mimir' }
    if (-not $compare) { $staticProblems += 'dashboard has no panel comparing Prometheus and Mimir' }
}
catch { $staticProblems += "dashboard JSON does not parse: $($_.Exception.Message)" }
if ((Get-FileText 'bootstrap\src\main\resources\application.properties') -notmatch '(?m)^spring\.profiles\.group\.obs2=obs\s*$') { $staticProblems += 'application.properties lacks spring.profiles.group.obs2=obs' }
$obs2Props = Get-FileText 'bootstrap\src\main\resources\application-obs2.properties'
if ($obs2Props -notmatch '(?m)^OTLP_TRACES_URL=http://127\.0\.0\.1:4328/') { $staticProblems += 'profile obs2 does not point OTLP to http://127.0.0.1:4328' }
if ((Get-FileText 'bootstrap\src\main\resources\application-obs.properties') -notmatch 'OTLP_TRACES_URL:http://localhost:4318/') { $staticProblems += 'profile obs changed (OTLP default is no longer Tempo 4318)' }
$adr = Get-FileText 'docs\adr\0004-single-collector-dual-backends.md'
if ($adr -notmatch '(?i)primary') { $staticProblems += 'ADR 0004 does not name the primary backend' }
foreach ($script in @('dev-up.ps1', 'dev-down.ps1')) {
    $text = Get-FileText "scripts\$script"
    if ($text -notmatch 'obs2\.yml' -or $text -notmatch "'obs2'") { $staticProblems += "$script does not handle -Stack obs2" }
}
$downCode = ((Get-FileText 'scripts\dev-down.ps1') -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
if ($downCode -match 'compose[^\n]*\b(down|rm)\b[^\n]*\s(-v\b|--volumes)') { $staticProblems += 'dev-down.ps1 removes volumes' }
if ($staticProblems.Count -gt 0) { Add-Result -Name 'static' -Status FAIL -Detail ($staticProblems -join '; ') }
else { Add-Result -Name 'static' -Status OK -Detail 'obs2.yml, collector, logstash, mimir, remote_write, datasources + panel, data view, obs2 profile, ADR 0004' }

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
    $files = @('postgres.yml', 'kafka.yml', 'connect.yml', 'redis.yml', 'elasticsearch.yml', 'mongodb.yml', 'rabbitmq.yml', 'obs.yml', 'obs2.yml') |
        ForEach-Object { '-f'; (Join-Path $composeDir $_) }
    & docker compose --env-file $envExample @files config --quiet | Out-Host
    if ($LASTEXITCODE -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (all nine files)' }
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
    @{ Name = 'reports'; Detail = 'obs2 -> collector, obs unchanged, default unchanged, synchronous API green'; Checks = @(
            @{ M = 'bootstrap'; P = '*ObservabilityObs2ProfileTest*.txt' },
            @{ M = 'bootstrap'; P = '*ObservabilityProfileTest.txt' },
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
    $started = @()
    $outLog = Join-Path $repoRoot 'bootstrap\target\obs2-smoke.out.txt'
    $errLog = Join-Path $repoRoot 'bootstrap\target\obs2-smoke.err.txt'
    try {
        # elasticsearch first (Logstash and Kibana write/read it), then obs (Tempo, Loki, Prometheus), then obs2
        foreach ($stack in @('elasticsearch', 'obs', 'obs2')) {
            $started += $stack
            & (Join-Path $PSScriptRoot 'dev-up.ps1') -Stack $stack -TimeoutSeconds 300
            if ($LASTEXITCODE -ne 0) { throw "dev-up.ps1 -Stack $stack exit $LASTEXITCODE" }
        }

        $api = Start-Process -FilePath 'java' -PassThru -NoNewWindow -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
            -ArgumentList @('-jar', $jar.FullName, '--server.port=8080', "--rota.fixtures-dir=$(Join-Path $repoRoot 'fixtures')",
            '--spring.profiles.active=obs2')
        $healthy = Wait-For -TimeoutSeconds 120 -Probe {
            if ((Invoke-RestMethod -Uri 'http://127.0.0.1:8080/actuator/health' -TimeoutSec 5).status -eq 'UP') { $true } else { $null }
        }
        if (-not $healthy) { throw "API not healthy on 8080 after 120 s (see $outLog)" }

        $roster = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8080/api/rosters/solve?fixture=mini' -TimeoutSec 120
        if (-not $roster.id) { throw 'POST /api/rosters/solve?fixture=mini returned no roster id' }

        # Mimir: up{job="rota"} arrives through Prometheus remote_write
        $mimirUp = Wait-For -TimeoutSeconds 180 -Probe {
            $q = [uri]::EscapeDataString('up{job="rota"}')
            $r = Invoke-RestMethod -Uri "http://127.0.0.1:9009/prometheus/api/v1/query?query=$q" -TimeoutSec 5
            if (@($r.data.result).Count -gt 0 -and $r.data.result[0].value[1] -eq '1') { '1' } else { $null }
        }
        if ($mimirUp -ne '1') { $smokeProblems += 'Mimir up{job="rota"} is not 1' }

        # Jaeger: service rota known (traces via the collector)
        $jaeger = Wait-For -TimeoutSeconds 120 -Probe {
            $r = Invoke-RestMethod -Uri 'http://127.0.0.1:16686/api/services' -TimeoutSec 5
            if (@($r.data) -contains 'rota') { 'rota' } else { $null }
        }
        if (-not $jaeger) { $smokeProblems += 'Jaeger /api/services does not contain rota' }

        # Elasticsearch: log documents from Logstash
        $esCount = Wait-For -TimeoutSeconds 180 -Probe {
            $r = Invoke-RestMethod -Uri 'http://127.0.0.1:9200/rota-logs/_count' -TimeoutSec 5
            if ([long]$r.count -gt 0) { [long]$r.count } else { $null }
        }
        if (-not $esCount) { $smokeProblems += 'Elasticsearch rota-logs _count is 0 (or the index is missing)' }

        # Kibana: available, and the provisioned data view exists
        $kibana = Wait-For -TimeoutSeconds 120 -Probe {
            $r = Invoke-RestMethod -Uri 'http://127.0.0.1:5601/api/status' -TimeoutSec 10
            if ($r.status.overall.level -eq 'available') { 'available' } else { $null }
        }
        if (-not $kibana) { $smokeProblems += 'Kibana /api/status is not available' }
        else {
            try { $null = Invoke-RestMethod -Uri 'http://127.0.0.1:5601/api/data_views/data_view/rota-logs' -TimeoutSec 10 }
            catch { $smokeProblems += "Kibana data view rota-logs missing: $($_.Exception.Message)" }
        }
    }
    catch {
        $smokeProblems += $_.Exception.Message
    }
    finally {
        # Only the process this script started; then the stacks in reverse order, volumes kept.
        if ($api -and -not $api.HasExited) { Stop-Process -Id $api.Id -Force -ErrorAction SilentlyContinue }
        [array]::Reverse($started)
        foreach ($stack in $started) {
            & (Join-Path $PSScriptRoot 'dev-down.ps1') -Stack $stack
            if ($LASTEXITCODE -ne 0) { $smokeProblems += "dev-down.ps1 -Stack $stack exit $LASTEXITCODE" }
        }
    }
    if ($smokeProblems.Count -gt 0) { Add-Result -Name 'smoke' -Status FAIL -Detail ($smokeProblems -join '; ') }
    else { Add-Result -Name 'smoke' -Status OK -Detail "Mimir up=1; Jaeger has rota; rota-logs count $esCount; Kibana available + data view; stacks stopped, volumes kept" }
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')

Write-Host ''
Write-Host ("P17 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P17 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P17 verify passed.' -ForegroundColor Green
exit 0
