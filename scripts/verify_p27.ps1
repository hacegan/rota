#requires -Version 7.0
<#
.SYNOPSIS
  Rota P27 verifier: API gateway, anti-corruption layer, explicit concurrency, performance gate, chaos
  drills, HARD-PROBLEMS.md, modular-monolith ADR.

.DESCRIPTION
  Needs Docker (Testcontainers; Redis for the gateway smoke) and the embedding model (the full test suite
  includes the P24/P25 RAG tests). Never deletes volumes; stops only what it started.

  Dot-sources scripts/env.ps1, then checks:
    layout       modules acl + gateway in the reactor, perf outside it; files, ADR 0016 + 0017, no absolute paths
    pins         VERSIONS.md P27: spring-cloud-dependencies (gateway pom), gatling plugin + charts (perf pom);
                 resilience4j-bom 2.4.0 where imported
    jdk          no --enable-preview anywhere; StructuredTaskScope not used (still preview in 27); ScopedValue,
                 virtual threads (BFF fan-out) and a fixed platform pool (SolverPool) are present
    perf-targets p95 targets not above the recorded ceilings (solve 6000, repair 6000, read 250 ms)
    hardproblems docs/HARD-PROBLEMS.md: exactly ten problems, every cited path exists
    model, docker, build, test (all modules)
    acl          AclContractTest + AclArchitectureTest
    gateway      GatewayRouteTest, GatewayBreakerTest, GatewayArchitectureTest
    concurrency  SolverPoolTest, RosterFanOutTest
    chaos        drills 1-4: ChaosKafkaDownTest, ChaosPostgresDownTest + StorageCircuitBreakerTest,
                 ChaosDuplicateDeliveryTest, RetryAmplificationTest (+ GatewayBreakerTest)
    archunit     domain/application (incl. ACL + gateway rules), bff, ai, acl, gateway
    regression   default wiring, REST, RAG, AI, LLM observability unit tests
    gw-smoke     live: Redis + API (default profile) + gateway jar (profile gateway) on 127.0.0.1:8088:
                 route 200 with correlation id and security headers, Redis rate-limit headers (not degraded),
                 413 for an oversize body, 404 off-route
    perf         scripts/perf-test.ps1: target/perf/results.json written by this run, all paths passed

  Regression: verify p08, p24, p25 and p26 are separate scripts.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p27
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$script:Results = [System.Collections.Generic.List[object]]::new()
$ceilings = @{ solve = 6000; repair = 6000; read = 250 }

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-13} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
}

function Add-Check {
    param([string]$Name, [string[]]$Problems, [string]$OkDetail)
    if (@($Problems).Count -gt 0) { Add-Result -Name $Name -Status FAIL -Detail ($Problems -join '; ') }
    else { Add-Result -Name $Name -Status OK -Detail $OkDetail }
}

function Get-FileText {
    param([Parameter(Mandatory)][string]$RelativePath)
    $path = Join-Path $repoRoot $RelativePath
    if (Test-Path $path -PathType Leaf) { return Get-Content $path -Raw }
    return ''
}

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

function Test-SurefireReport {
    param([Parameter(Mandatory)][string]$Module, [Parameter(Mandatory)][string]$Pattern)
    $report = Get-ChildItem (Join-Path $repoRoot "$Module/target/surefire-reports") -Filter $Pattern -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $report) { return "$Module $Pattern surefire report missing" }
    $text = Get-Content $report.FullName -Raw
    if ($text -notmatch 'Tests run:\s*([0-9]+)' -or [int]$Matches[1] -lt 1) { return "$Module $($report.Name): no tests ran" }
    if ($text -match 'Failures:\s*0' -and $text -match 'Errors:\s*0' -and $text -notmatch 'Skipped:\s*[1-9]') { return $null }
    return "$Module $($report.Name): " + (($text -replace '\r?\n', ' ').Trim())
}

function Test-PortBusy([int]$Port) {
    $probe = [System.Net.Sockets.TcpClient]::new()
    try { return $probe.ConnectAsync('127.0.0.1', $Port).Wait(500) -and $probe.Connected } catch { return $false } finally { $probe.Dispose() }
}

function Wait-Http([string]$Url, [int]$TimeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $r = Invoke-WebRequest -Uri $Url -TimeoutSec 5 -SkipHttpErrorCheck
            if ($r.StatusCode -eq 200) { return $true }
        } catch { }
        Start-Sleep -Seconds 2
    }
    return $false
}

Write-Host 'Rota P27 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker; the perf gate runs ~3 minutes of load against a local API.' -ForegroundColor Yellow
Write-Host ''

# --- layout ---
$problems = @()
$rootPom = Get-FileText 'pom.xml'
foreach ($module in @('acl', 'gateway')) { if ($rootPom -notmatch "<module>$module</module>") { $problems += "root pom lacks <module>$module</module>" } }
if ($rootPom -match '<module>perf</module>') { $problems += 'perf must stay outside the root reactor' }
$files = @('acl/pom.xml', 'acl/src/main/java/dev/rota/acl/LegacyHrRosterTranslator.java', 'acl/src/main/java/dev/rota/acl/legacy/LegacyHrRoster.java',
    'acl/src/test/java/dev/rota/acl/AclContractTest.java', 'acl/src/test/java/dev/rota/acl/AclArchitectureTest.java', 'fixtures/legacy/hr-roster.json',
    'gateway/pom.xml', 'gateway/src/main/java/dev/rota/gateway/RotaGatewayApplication.java', 'gateway/src/main/java/dev/rota/gateway/GatewayConfiguration.java',
    'gateway/src/main/java/dev/rota/gateway/EdgeServletFilter.java', 'gateway/src/main/java/dev/rota/gateway/UpstreamFilter.java',
    'gateway/src/main/java/dev/rota/gateway/RedisRateLimiter.java', 'gateway/src/main/resources/application.properties',
    'application/src/main/java/dev/rota/application/SolverPool.java', 'application/src/main/java/dev/rota/application/RequestContext.java',
    'bff/src/main/java/dev/rota/bff/RosterFanOut.java', 'bootstrap/src/main/java/dev/rota/bootstrap/ResilienceConfiguration.java',
    'bootstrap/src/main/java/dev/rota/bootstrap/StorageCircuitBreaker.java', 'bootstrap/src/main/resources/application-resilience.properties',
    'perf/pom.xml', 'perf/src/test/resources/perf-targets.properties', 'perf/src/test/java/dev/rota/perf/SolveSimulation.java',
    'perf/src/test/java/dev/rota/perf/RepairSimulation.java', 'perf/src/test/java/dev/rota/perf/ReadSimulation.java',
    'scripts/run-gateway.ps1', 'scripts/perf-test.ps1', 'scripts/chaos-kafka.ps1', 'scripts/chaos-postgres.ps1',
    'scripts/chaos-duplicates.ps1', 'scripts/chaos-retry.ps1', 'docs/HARD-PROBLEMS.md',
    'docs/adr/0016-anti-corruption-layer-legacy-hr.md', 'docs/adr/0017-modular-monolith-enforced-boundaries.md')
foreach ($file in $files) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing" }
    elseif ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}
Add-Check 'layout' $problems "acl + gateway modules, perf outside the reactor, $($files.Count) files, ADR 0016/0017"

# --- pins ---
$problems = @()
# The P27 section of VERSIONS.md records its pins as bold result lines, not table rows.
$versionsText = Get-FileText 'VERSIONS.md'
$cloud = if ($versionsText -match '\*\*Version: (\S+)\*\* \(chosen train') { $Matches[1] } else { $null }
$plugin = if ($versionsText -match '\*\*Versions: gatling-maven-plugin ([0-9.]+); gatling-charts-highcharts ([0-9.]+)\*\*') { $Matches[1] } else { $null }
$charts = if ($plugin) { $Matches[2] } else { $null }
foreach ($pin in @(@('spring-cloud-dependencies', $cloud), @('gatling-maven-plugin', $plugin), @('gatling-charts-highcharts', $charts))) {
    if (-not $pin[1]) { $problems += "VERSIONS.md P27 has no pin for $($pin[0])" }
}
$r4j = Get-VersionsValue 'io.github.resilience4j:resilience4j-bom'
$gatewayPom = Get-FileText 'gateway/pom.xml'
$perfPom = Get-FileText 'perf/pom.xml'
if ($gatewayPom -notmatch "(?s)<artifactId>spring-cloud-dependencies</artifactId>\s*<version>$([regex]::Escape("$cloud"))</version>") { $problems += "gateway pom does not import spring-cloud-dependencies $cloud" }
if ($rootPom -match 'spring-cloud-dependencies') { $problems += 'the Spring Cloud BOM must stay in the gateway pom only' }
if ($perfPom -notmatch "(?s)<artifactId>gatling-maven-plugin</artifactId>\s*<version>$([regex]::Escape("$plugin"))</version>") { $problems += "perf pom gatling-maven-plugin is not $plugin" }
if ($perfPom -notmatch "(?s)<artifactId>gatling-charts-highcharts</artifactId>\s*<version>$([regex]::Escape("$charts"))</version>") { $problems += "perf pom gatling-charts-highcharts is not $charts" }
foreach ($pom in @('gateway/pom.xml', 'bootstrap/pom.xml')) {
    if ((Get-FileText $pom) -notmatch "(?s)<artifactId>resilience4j-bom</artifactId>\s*<version>$([regex]::Escape($r4j))</version>") { $problems += "$pom does not import resilience4j-bom $r4j" }
}
if ($gatewayPom -notmatch '<artifactId>spring-cloud-starter-gateway-server-webmvc</artifactId>') { $problems += 'gateway does not use spring-cloud-starter-gateway-server-webmvc' }
Add-Check 'pins' $problems "spring-cloud-dependencies $cloud; gatling plugin $plugin, charts $charts; resilience4j-bom $r4j"

# --- jdk features ---
$problems = @()
$sources = Get-ChildItem $repoRoot -Recurse -File -Include '*.java', 'pom.xml', '*.ps1', '*.properties', '*.yml', '*.yaml' |
    Where-Object { $_.FullName -notmatch '[\\/](target|node_modules|\.git)[\\/]' -and $_.Name -ne 'verify_p27.ps1' }
foreach ($file in $sources) {
    $text = Get-Content $file.FullName -Raw
    if ($text -match '--enable-preview') { $problems += "--enable-preview in $($file.Name)" }
    if ($file.Extension -eq '.java' -and $text -match 'import\s+java\.util\.concurrent\.StructuredTaskScope|StructuredTaskScope\.open') { $problems += "StructuredTaskScope used in $($file.Name) (preview in JDK 27)" }
}
if ((Get-FileText 'application/src/main/java/dev/rota/application/RequestContext.java') -notmatch 'ScopedValue\.newInstance\(\)') { $problems += 'RequestContext does not use ScopedValue' }
if ((Get-FileText 'bff/src/main/java/dev/rota/bff/RosterFanOut.java') -notmatch 'newVirtualThreadPerTaskExecutor') { $problems += 'BFF fan-out does not use virtual threads' }
$pool = Get-FileText 'application/src/main/java/dev/rota/application/SolverPool.java'
if ($pool -notmatch 'Thread\.ofPlatform\(\)' -or $pool -notmatch 'ArrayBlockingQueue' -or $pool -notmatch 'AbortPolicy') { $problems += 'SolverPool is not a fixed platform pool with a bounded queue and rejection' }
Add-Check 'jdk' $problems 'no preview flag; no StructuredTaskScope; ScopedValue, virtual-thread fan-out, bounded platform pool'

# --- perf targets ---
$problems = @()
$targets = @{}
foreach ($line in (Get-FileText 'perf/src/test/resources/perf-targets.properties') -split "`n") {
    if ($line -match '^\s*([a-z0-9.-]+)\s*=\s*(\S+)\s*$') { $targets[$Matches[1]] = $Matches[2] }
}
foreach ($path in $ceilings.Keys) {
    $value = [int]$targets["$path.p95.ms"]
    if ($value -le 0) { $problems += "$path.p95.ms missing" }
    elseif ($value -gt $ceilings[$path]) { $problems += "$path.p95.ms = $value is above the recorded ceiling $($ceilings[$path]) (never loosen a target)" }
}
Add-Check 'perf-targets' $problems "p95 targets: solve $($targets['solve.p95.ms']), repair $($targets['repair.p95.ms']), read $($targets['read.p95.ms']) ms"

# --- HARD-PROBLEMS.md ---
$problems = @()
$hard = Get-FileText 'docs/HARD-PROBLEMS.md'
$rows = @([regex]::Matches($hard, '(?m)^\|\s*(\d+)\s*\|') | ForEach-Object { [int]$_.Groups[1].Value })
if (((($rows | Sort-Object) -join ',')) -ne '1,2,3,4,5,6,7,8,9,10') { $problems += "expected problems 1..10, found $($rows -join ',')" }
$cited = @([regex]::Matches($hard, '`([A-Za-z0-9_./-]+\.(java|ps1|md|json|yml|yaml))`') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
# docs/perf/results.json is the curated reference copy and must exist like every other cited path;
# the perf gate below writes target/perf/results.json and its freshness is checked there.
foreach ($path in $cited) { if (-not (Test-Path (Join-Path $repoRoot $path) -PathType Leaf)) { $problems += "cited path missing: $path" } }
foreach ($row in ($hard -split "`n" | Where-Object { $_ -match '^\|\s*\d+\s*\|' })) {
    if ($row -notmatch '`[^`]+\.(java|ps1)`') { $problems += "a problem row has no test or script: $($row.Substring(0, [math]::Min(60, $row.Length)))" }
}
Add-Check 'hardproblems' $problems "10 problems, $($cited.Count) cited paths, all exist"

# --- model, docker, build, test ---
& (Join-Path $PSScriptRoot 'fetch-model.ps1')
$modelExit = $LASTEXITCODE
if ($modelExit -eq 0) { Add-Result -Name 'model' -Status OK -Detail 'scripts/fetch-model.ps1' } else { Add-Result -Name 'model' -Status FAIL -Detail "exit $modelExit" }
$dockerOk = $false
if (Get-Command docker -ErrorAction SilentlyContinue) { & docker info *> $null; $dockerOk = $LASTEXITCODE -eq 0 }
if ($dockerOk) { Add-Result -Name 'docker' -Status OK -Detail 'daemon reachable' } else { Add-Result -Name 'docker' -Status FAIL -Detail 'docker not reachable' }

& (Join-Path $PSScriptRoot 'build.ps1')
$buildExit = $LASTEXITCODE
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'mvnw -q -DskipTests package (incl. acl, gateway)' } else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }
if ($buildExit -eq 0 -and $dockerOk -and $modelExit -eq 0) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test (all modules)' } else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed, Docker not reachable or model missing)' }

$reportGroups = @(
    @{ Name = 'acl'; Detail = 'legacy HRX translation rules + legacy model sealed inside the ACL'; Checks = @(
            @{ M = 'acl'; P = '*AclContractTest*.txt' }, @{ M = 'acl'; P = '*AclArchitectureTest*.txt' }) },
    @{ Name = 'gateway'; Detail = 'route, correlation id, headers, size limit, Redis rate limit, breaker, isolation'; Checks = @(
            @{ M = 'gateway'; P = '*GatewayRouteTest*.txt' }, @{ M = 'gateway'; P = '*GatewayBreakerTest*.txt' },
            @{ M = 'gateway'; P = '*GatewayArchitectureTest*.txt' }) },
    @{ Name = 'concurrency'; Detail = 'fan-out correctness, pool saturation, no unbounded thread growth, context re-bound'; Checks = @(
            @{ M = 'application'; P = '*SolverPoolTest*.txt' }, @{ M = 'bff'; P = '*RosterFanOutTest*.txt' }) },
    @{ Name = 'chaos'; Detail = 'drills 1-4: Kafka down, Postgres down + breaker, duplicate storm, retry amplification 1'; Checks = @(
            @{ M = 'bootstrap'; P = '*ChaosKafkaDownTest*.txt' }, @{ M = 'bootstrap'; P = '*ChaosPostgresDownTest*.txt' },
            @{ M = 'bootstrap'; P = '*StorageCircuitBreakerTest*.txt' }, @{ M = 'bootstrap'; P = '*ChaosDuplicateDeliveryTest*.txt' },
            @{ M = 'gateway'; P = '*RetryAmplificationTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'domain/application (ACL + gateway rules), bff, ai, acl, gateway'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' }, @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'bff'; P = '*BffArchitectureTest*.txt' }, @{ M = 'ai'; P = '*AiArchitectureTest*.txt' },
            @{ M = 'acl'; P = '*AclArchitectureTest*.txt' }, @{ M = 'gateway'; P = '*GatewayArchitectureTest*.txt' }) },
    @{ Name = 'regression'; Detail = 'default wiring, REST, RAG, AI API, LLM observability'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' }, @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*KnowledgeRagApiTest*.txt' }, @{ M = 'bootstrap'; P = '*AiApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*LlmObsTelemetryTest*.txt' }, @{ M = 'bootstrap'; P = '*BffProfileTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    Add-Check $group.Name $problems $group.Detail
}

# --- gateway live smoke ---
$apiJar = Get-ChildItem (Join-Path $repoRoot 'bootstrap/target') -Filter 'rota-bootstrap-*.jar' -ErrorAction SilentlyContinue | Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
$gwJar = Get-ChildItem (Join-Path $repoRoot 'gateway/target') -Filter 'rota-gateway-*.jar' -ErrorAction SilentlyContinue | Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
if (-not $dockerOk -or -not $apiJar -or -not $gwJar) { Add-Result -Name 'gw-smoke' -Status FAIL -Detail 'skipped (Docker or jars missing)' }
elseif ((Test-PortBusy 8080) -or (Test-PortBusy 8088)) { Add-Result -Name 'gw-smoke' -Status FAIL -Detail 'port 8080 or 8088 in use; stop the running API / gateway first' }
else {
    $problems = @()
    $api = $null; $gw = $null; $startedRedis = $false
    try {
        if (@(& docker ps --format '{{.Names}}' 2>$null) -notcontains 'rota-redis') {
            $startedRedis = $true
            & (Join-Path $PSScriptRoot 'dev-up.ps1') -Stack redis
            if ($LASTEXITCODE -ne 0) { throw "dev-up.ps1 -Stack redis exit $LASTEXITCODE" }
        }
        $api = Start-Process -FilePath 'java' -PassThru -NoNewWindow -WorkingDirectory $repoRoot `
            -RedirectStandardOutput (Join-Path $repoRoot 'bootstrap/target/gw-smoke-api.out.txt') -RedirectStandardError (Join-Path $repoRoot 'bootstrap/target/gw-smoke-api.err.txt') `
            -ArgumentList @('-jar', $apiJar.FullName, '--server.port=8080', "--rota.fixtures-dir=$(Join-Path $repoRoot 'fixtures')")
        if (-not (Wait-Http 'http://127.0.0.1:8080/api/health' 120)) { throw 'API not healthy on 8080' }
        $gw = Start-Process -FilePath 'java' -PassThru -NoNewWindow -WorkingDirectory $repoRoot `
            -RedirectStandardOutput (Join-Path $repoRoot 'gateway/target/gw-smoke.out.txt') -RedirectStandardError (Join-Path $repoRoot 'gateway/target/gw-smoke.err.txt') `
            -ArgumentList @('-jar', $gwJar.FullName, '--spring.profiles.active=gateway')
        if (-not (Wait-Http 'http://127.0.0.1:8088/api/health' 90)) { throw 'gateway route /api/health not 200 on 8088 (see gateway/target/gw-smoke.out.txt)' }

        $r = Invoke-WebRequest -Uri 'http://127.0.0.1:8088/api/health' -Headers @{ 'X-Correlation-Id' = 'corr-verify-p27-0001'; 'X-Client-Id' = 'verify-p27' } -SkipHttpErrorCheck
        if ($r.StatusCode -ne 200) { $problems += "route status $($r.StatusCode)" }
        if ((@($r.Headers['X-Correlation-Id'])[0]) -ne 'corr-verify-p27-0001') { $problems += 'correlation id not echoed' }
        if ((@($r.Headers['X-Content-Type-Options'])[0]) -ne 'nosniff') { $problems += 'security headers missing' }
        if (-not $r.Headers['X-RateLimit-Limit']) { $problems += 'rate-limit headers missing' }
        if ($r.Headers['X-RateLimit-Status']) { $problems += 'rate limiter degraded (Redis not used)' }
        $big = Invoke-WebRequest -Method Post -Uri 'http://127.0.0.1:8088/api/rosters/solve?fixture=mini' -Body ([byte[]]::new(70000)) -ContentType 'application/octet-stream' -SkipHttpErrorCheck
        if ($big.StatusCode -ne 413) { $problems += "oversize body gave $($big.StatusCode), expected 413" }
        $off = Invoke-WebRequest -Uri 'http://127.0.0.1:8088/actuator/health' -SkipHttpErrorCheck
        if ($off.StatusCode -ne 404) { $problems += "off-route path gave $($off.StatusCode), expected 404" }
    }
    catch { $problems += $_.Exception.Message }
    finally {
        foreach ($p in @($gw, $api)) { if ($p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } }
        if ($startedRedis) { & (Join-Path $PSScriptRoot 'dev-down.ps1') -Stack redis }
    }
    Add-Check 'gw-smoke' $problems 'gateway 127.0.0.1:8088 -> API: 200 + correlation id + headers + Redis rate limit; 413; 404 off-route'
}

# --- perf gate ---
$problems = @()
if ($buildExit -ne 0 -or -not $apiJar) { $problems += 'skipped (build failed)' }
else {
    $perfStart = Get-Date
    & (Join-Path $PSScriptRoot 'perf-test.ps1')
    $perfExit = $LASTEXITCODE
    $resultsFile = Join-Path $repoRoot 'target/perf/results.json'
    if (-not (Test-Path $resultsFile) -or (Get-Item $resultsFile).LastWriteTime -lt $perfStart) { $problems += 'target/perf/results.json not written by this run' }
    else {
        $perf = Get-Content $resultsFile -Raw | ConvertFrom-Json
        foreach ($res in @($perf.results)) {
            if (-not $res.passed) { $problems += "$($res.path): p95 $($res.p95Ms) ms vs target $($res.p95TargetMs) ms$(if ($res.error) { " ($($res.error))" })" }
        }
        if (@($perf.results).Count -ne 3) { $problems += "expected 3 perf results, got $(@($perf.results).Count)" }
        $perfDetail = (@($perf.results) | ForEach-Object { "$($_.path) p95 $($_.p95Ms)/$($_.p95TargetMs) ms" }) -join '; '
    }
    if ($perfExit -ne 0 -and $problems.Count -eq 0) { $problems += "perf-test.ps1 exit $perfExit" }
}
Add-Check 'perf' $problems $perfDetail

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P27 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P27 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P27 verify passed.' -ForegroundColor Green
exit 0
