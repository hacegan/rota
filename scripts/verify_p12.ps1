#requires -Version 7.0
<#
.SYNOPSIS
  Rota P12 verifier: CQRS read model + Redis cache + idempotent consumer (redis compose file, V6
  migration, projection module, read endpoint + contract, Testcontainers Postgres + Kafka + Redis
  tests, ArchUnit).

.DESCRIPTION
  Needs Docker running: the Testcontainers tests start throwaway postgres, apache/kafka and redis
  containers (the first run pulls the redis image). This script never starts, stops or deletes the
  compose stack and never touches the rota-pgdata / rota-kafkadata / rota-redisdata volumes.

  Dot-sources scripts/env.ps1, then checks:
    layout     projection module registered (before bootstrap); V6; redis.yml; projection classes;
               read endpoint; application-projection.properties; tests; no Redis in domain/application poms
    compose    redis.yml: no "version:" key; image tag = VERSIONS.md; 127.0.0.1:6379:6379; named volume
               rota-redisdata; healthcheck. dev-up/dev-down handle -Stack redis; no volume removal
    migration  V6 creates read_roster and processed_event with event_id as primary key (unique);
               the store uses "on conflict (event_id) do nothing" in one transaction with the upsert
    profile    projection wiring only under Spring profile "projection"; read endpoint profile-gated
    contract   rota.yaml documents GET /api/read/rosters/{id} and schema ReadRoster
    versions   redis, postgres and apache/kafka test image constants match VERSIONS.md
    docker     docker info
    config     docker compose config --quiet for postgres + kafka + connect + redis (.env.example)
    build      scripts/build.ps1
    test       scripts/test.ps1 (all modules, including Testcontainers tests)
    projection bootstrap ProjectionApiTest (tests 1-4)
    wiring     default profile has no projection beans; P09/P10 API tests still green
    archunit   domain/application: no Spring, Timefold, JPA, Kafka, Redis; persistence, messaging and
               projection isolated
    archrules  the Redis (and earlier) rules exist in the domain/application ArchUnit sources

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p12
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

# Surefire .txt report check: returns $null when OK, otherwise a problem description.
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

# Code lines only (no '#' comment lines), so a comment cannot satisfy or break a check.
function Get-CodeText {
    param([string]$Text)
    if ($null -eq $Text) { return $null }
    return ($Text -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
}

Write-Host 'Rota P12 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running; the first run pulls the redis image for Testcontainers.' -ForegroundColor Yellow
Write-Host ''

# --- Layout ---
$layoutProblems = @()
$rootPom = Get-FileText 'pom.xml'
if ($rootPom -notmatch '<module>projection</module>') { $layoutProblems += 'root pom missing <module>projection</module>' }
if ($rootPom -match '(?s)<module>bootstrap</module>.*<module>projection</module>') { $layoutProblems += 'projection must be listed before bootstrap' }
foreach ($file in @('projection\pom.xml',
        'persistence\src\main\resources\db\migration\V6__create_read_model.sql',
        'platform\compose\redis.yml',
        'projection\src\main\java\dev\rota\projection\ProjectionConfiguration.java',
        'projection\src\main\java\dev\rota\projection\ReadRosterStore.java',
        'projection\src\main\java\dev\rota\projection\ReadRosterCache.java',
        'projection\src\main\java\dev\rota\projection\ReadRosters.java',
        'projection\src\main\java\dev\rota\projection\ProjectionListener.java',
        'projection\src\test\java\dev\rota\projection\ProjectionArchitectureTest.java',
        'bootstrap\src\main\java\dev\rota\bootstrap\ReadRosterController.java',
        'bootstrap\src\main\resources\application-projection.properties',
        'bootstrap\src\test\java\dev\rota\bootstrap\ProjectionApiTest.java')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $layoutProblems += "$($file -replace '\\', '/') missing" }
}
foreach ($pure in @('domain', 'application')) {
    if ((Get-FileText "$pure\pom.xml") -match 'redis|lettuce|jedis') { $layoutProblems += "$pure/pom.xml references Redis" }
}
if ($layoutProblems.Count -gt 0) { Add-Result -Name 'layout' -Status FAIL -Detail ($layoutProblems -join '; ') }
else { Add-Result -Name 'layout' -Status OK -Detail 'projection module, V6, redis.yml, read endpoint, tests' }

# --- Compose (static) ---
$redisTag = Get-VersionsValue '^\|\s*`redis`[^|]*\|\s*([^|\s]+)\s*\|'
$postgresTag = Get-VersionsValue '^\|\s*`postgres`[^|]*\|\s*([^|\s]+)\s*\|'
$kafkaTag = Get-VersionsValue '^\|\s*`apache/kafka`[^|]*\|\s*([^|\s]+)\s*\|'
$composeProblems = @()
$redisText = Get-CodeText (Get-FileText 'platform\compose\redis.yml')
if ($null -eq $redisText) { $composeProblems += 'redis.yml missing' }
else {
    if ($redisText -match '(?m)^version\s*:') { $composeProblems += 'redis.yml has a top-level "version:" key' }
    if (-not $redisTag) { $composeProblems += 'VERSIONS.md has no redis image tag' }
    elseif ($redisText -notmatch "(?m)^\s*image:\s*redis:$([regex]::Escape($redisTag))\s*$") { $composeProblems += "image is not redis:$redisTag" }
    if ($redisText -notmatch '127\.0\.0\.1:6379:6379') { $composeProblems += 'port is not 127.0.0.1:6379:6379' }
    if ($redisText -notmatch '(?m)^\s*rota-redisdata:') { $composeProblems += 'named volume rota-redisdata missing' }
    if ($redisText -notmatch '(?m)^\s*healthcheck:') { $composeProblems += 'healthcheck missing' }
}
$upText = Get-FileText 'scripts\dev-up.ps1'
if ($upText -notmatch 'redis\.yml' -or $upText -notmatch "'redis'") { $composeProblems += 'dev-up.ps1 does not handle -Stack redis' }
$downText = Get-FileText 'scripts\dev-down.ps1'
if ($downText) {
    $downCode = ($downText -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' -and $_ -notmatch '^\s*\.' }) -join "`n"
    if ($downCode -match 'compose[^\n]*\bdown\b\s+(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (down)' }
    if ($downCode -match 'compose[^\n]*\brm\b[^\n]*\s(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (rm)' }
    if ($downCode -notmatch 'redis\.yml' -or $downCode -notmatch "'redis'") { $composeProblems += 'dev-down.ps1 does not handle -Stack redis' }
}
if ($composeProblems.Count -gt 0) { Add-Result -Name 'compose' -Status FAIL -Detail ($composeProblems -join '; ') }
else { Add-Result -Name 'compose' -Status OK -Detail "redis:$redisTag on 127.0.0.1:6379, rota-redisdata, healthcheck, no -v" }

# --- Migration + idempotency (static) ---
$migrationProblems = @()
$v6 = Get-FileText 'persistence\src\main\resources\db\migration\V6__create_read_model.sql'
if ($null -eq $v6) { $migrationProblems += 'V6 missing' }
else {
    if ($v6 -notmatch '(?i)create\s+table\s+read_roster') { $migrationProblems += 'no "create table read_roster"' }
    if ($v6 -notmatch '(?i)create\s+table\s+processed_event') { $migrationProblems += 'no "create table processed_event"' }
    if ($v6 -notmatch '(?im)^\s*event_id\s+uuid\s+primary\s+key') { $migrationProblems += 'processed_event.event_id is not the primary key (unique)' }
}
$storeText = Get-FileText 'projection\src\main\java\dev\rota\projection\ReadRosterStore.java'
if ($storeText -notmatch '(?i)on conflict \(event_id\) do nothing') { $migrationProblems += 'store does not gate on processed_event' }
if ($storeText -notmatch 'transactions\.execute') { $migrationProblems += 'store does not use one transaction' }
if ($migrationProblems.Count -gt 0) { Add-Result -Name 'migration' -Status FAIL -Detail ($migrationProblems -join '; ') }
else { Add-Result -Name 'migration' -Status OK -Detail 'V6 read_roster + processed_event (event_id pk); dedup + upsert in one transaction' }

# --- Profile gating (static) ---
$profileProblems = @()
$projectionConfig = Get-FileText 'projection\src\main\java\dev\rota\projection\ProjectionConfiguration.java'
if ($projectionConfig -notmatch '@Profile\("projection"\)\s*\r?\npublic class ProjectionConfiguration') { $profileProblems += 'ProjectionConfiguration is not @Profile("projection")' }
$controller = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\ReadRosterController.java'
if ($controller -notmatch '@Profile\("projection"\)') { $profileProblems += 'ReadRosterController is not @Profile("projection")' }
if ($controller -notmatch '"/api/read/rosters"') { $profileProblems += 'ReadRosterController is not mapped to /api/read/rosters' }
$rotaConfig = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\RotaConfiguration.java'
if ($rotaConfig -notmatch 'ProjectionConfiguration\.class') { $profileProblems += 'RotaConfiguration does not import ProjectionConfiguration' }
if ($profileProblems.Count -gt 0) { Add-Result -Name 'profile' -Status FAIL -Detail ($profileProblems -join '; ') }
else { Add-Result -Name 'profile' -Status OK -Detail 'read side only under profile projection' }

# --- Contract (static) ---
$contractProblems = @()
$contract = Get-FileText 'docs\contracts\openapi\rota.yaml'
if ($contract -notmatch '(?m)^\s*/api/read/rosters/\{id\}:') { $contractProblems += 'rota.yaml has no /api/read/rosters/{id}' }
if ($contract -notmatch '(?m)^\s*ReadRoster:') { $contractProblems += 'rota.yaml has no schema ReadRoster' }
if ($contract -notmatch 'operationId:\s*getReadRoster') { $contractProblems += 'rota.yaml has no operationId getReadRoster' }
if ($contractProblems.Count -gt 0) { Add-Result -Name 'contract' -Status FAIL -Detail ($contractProblems -join '; ') }
else { Add-Result -Name 'contract' -Status OK -Detail 'GET /api/read/rosters/{id} + ReadRoster schema' }

# --- Versions (test image constants) ---
$versionProblems = @()
$projectionTest = Get-FileText 'bootstrap\src\test\java\dev\rota\bootstrap\ProjectionApiTest.java'
if ($null -eq $projectionTest) { $versionProblems += 'ProjectionApiTest.java missing' }
else {
    foreach ($image in @("redis:$redisTag", "postgres:$postgresTag", "apache/kafka:$kafkaTag")) {
        if ($projectionTest -notmatch "`"$([regex]::Escape($image))`"") { $versionProblems += "ProjectionApiTest does not use $image" }
    }
}
if ($versionProblems.Count -gt 0) { Add-Result -Name 'versions' -Status FAIL -Detail ($versionProblems -join '; ') }
else { Add-Result -Name 'versions' -Status OK -Detail "redis:$redisTag, postgres:$postgresTag, apache/kafka:$kafkaTag" }

# --- Docker ---
$dockerOk = $false
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Add-Result -Name 'docker' -Status FAIL -Detail 'docker not on PATH'
}
else {
    & docker info *> $null
    if ($LASTEXITCODE -eq 0) { $dockerOk = $true; Add-Result -Name 'docker' -Status OK -Detail 'daemon reachable' }
    else { Add-Result -Name 'docker' -Status FAIL -Detail "docker info exit $LASTEXITCODE (start Docker Desktop)" }
}

# --- docker compose config (the whole project model, as dev-up/dev-down pass it) ---
if (Get-Command docker -ErrorAction SilentlyContinue) {
    & docker compose --env-file $envExample -f (Join-Path $composeDir 'postgres.yml') -f (Join-Path $composeDir 'kafka.yml') `
        -f (Join-Path $composeDir 'connect.yml') -f (Join-Path $composeDir 'redis.yml') config --quiet | Out-Host
    $configExit = $LASTEXITCODE
    if ($configExit -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (postgres + kafka + connect + redis)' }
    else { Add-Result -Name 'config' -Status FAIL -Detail "docker compose config exit $configExit" }
}
else { Add-Result -Name 'config' -Status FAIL -Detail 'skipped (docker not on PATH)' }

# --- Build ---
& (Join-Path $PSScriptRoot 'build.ps1')
$buildExit = $LASTEXITCODE
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'mvnw -q -DskipTests package' }
else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }

# --- Test (Testcontainers need Docker) ---
if ($buildExit -eq 0 -and $dockerOk) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test' }
    else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed or Docker not reachable)' }

# --- Reports ---
$reportGroups = @(
    @{ Name = 'projection'; Detail = 'tests 1-4: read model, duplicate no-op, cache hit, repair evicts'; Checks = @(
            @{ M = 'bootstrap'; P = '*ProjectionApiTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged; postgres/events API tests green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*PostgresProfileApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*EventsProfileApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'domain/application: no Spring, Timefold, JPA, Kafka, Redis; adapters isolated'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'persistence'; P = '*PersistenceArchitectureTest*.txt' },
            @{ M = 'messaging'; P = '*MessagingArchitectureTest*.txt' },
            @{ M = 'projection'; P = '*ProjectionArchitectureTest*.txt' }) }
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

# Static ArchUnit source check: the rules exist (a green report alone cannot show which rules ran).
$archProblems = @()
foreach ($test in @('domain\src\test\java\dev\rota\domain\ArchitectureTest.java',
        'application\src\test\java\dev\rota\application\ApplicationArchitectureTest.java')) {
    $text = Get-FileText $test
    foreach ($package in @('org.springframework', 'ai.timefold', 'jakarta.persistence', 'org.apache.kafka', 'org.springframework.data.redis', 'io.lettuce')) {
        if ($text -notmatch [regex]::Escape($package)) { $archProblems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
if ($archProblems.Count -gt 0) { Add-Result -Name 'archrules' -Status FAIL -Detail ($archProblems -join '; ') }
else { Add-Result -Name 'archrules' -Status OK -Detail 'Spring, Timefold, JPA, Kafka, Redis rules present for domain + application' }

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')

Write-Host ''
Write-Host ("P12 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P12 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P12 verify passed.' -ForegroundColor Green
exit 0
