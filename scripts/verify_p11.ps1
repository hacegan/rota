#requires -Version 7.0
<#
.SYNOPSIS
  Rota P11 verifier: Debezium CDC outbox routing (connect compose file, logical WAL, connector
  config, relay selection, Testcontainers Postgres + Kafka + Connect tests, ArchUnit).

.DESCRIPTION
  Needs Docker running: the Testcontainers tests start throwaway postgres, apache/kafka and
  debezium/connect containers (the first run pulls the debezium/connect image). This script never
  starts, stops or deletes the compose stack, never registers a connector against the local
  stack, and never touches the rota-pgdata / rota-kafkadata volumes.

  Dot-sources scripts/env.ps1, then checks:
    layout     connect.yml, outbox-connector.json, register script, ADR 0003, OutboxRelayMode,
               CDC tests exist; no Debezium dependency in any Maven module
    compose    connect.yml: no "version:" key; image tag = VERSIONS.md; 127.0.0.1:8083:8083;
               depends_on kafka + postgres with service_healthy. postgres.yml: wal_level=logical,
               max_wal_senders, max_replication_slots, port and volume unchanged. kafka.yml: internal
               listener. dev-up/dev-down handle connect; no volume removal anywhere
    connector  outbox-connector.json: pgoutput, slot rota_outbox, public.outbox, publication
               autocreate filtered, EventRouter by aggregate_type, key aggregate_id, payload column,
               eventId header; password is a placeholder (no secret)
    relay      rota.outbox.relay wired (messaging + application-events.properties); register script PUTs
    versions   debezium/connect, postgres and apache/kafka test image constants match VERSIONS.md
    docker     docker info
    config     docker compose config --quiet for postgres.yml + kafka.yml + connect.yml (.env.example)
    build      scripts/build.ps1
    test       scripts/test.ps1 (all modules, including Testcontainers tests)
    cdc        bootstrap CdcOutboxApiTest (tests 1-4) + messaging OutboxRelayModeTest
    p10        P10 tests still green (OutboxTransactionTest, OutboxRelayKafkaTest, EventsProfileApiTest,
               PostgresProfileApiTest, DefaultProfileWiringTest)
    archunit   unchanged rules still pass: domain ArchitectureTest, application
               ApplicationArchitectureTest, MessagingArchitectureTest

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p11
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

Write-Host 'Rota P11 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running; the first run pulls the debezium/connect image for Testcontainers.' -ForegroundColor Yellow
Write-Host ''

# --- Layout ---
$layoutProblems = @()
foreach ($file in @('platform\compose\connect.yml', 'platform\compose\postgres.yml', 'platform\compose\kafka.yml',
        'platform\connect\outbox-connector.json',
        'scripts\register-outbox-connector.ps1', 'scripts\dev-up.ps1', 'scripts\dev-down.ps1',
        'docs\adr\0003-debezium-cdc-outbox.md',
        'messaging\src\main\java\dev\rota\messaging\OutboxRelayMode.java',
        'messaging\src\test\java\dev\rota\messaging\OutboxRelayModeTest.java',
        'bootstrap\src\test\java\dev\rota\bootstrap\CdcOutboxApiTest.java')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $layoutProblems += "$($file -replace '\\', '/') missing" }
}
foreach ($pom in @('domain\pom.xml', 'application\pom.xml', 'persistence\pom.xml', 'messaging\pom.xml', 'bootstrap\pom.xml')) {
    if ((Get-FileText $pom) -match 'debezium') { $layoutProblems += "$($pom -replace '\\', '/') references Debezium (CDC runs in Kafka Connect only)" }
}
if ($layoutProblems.Count -gt 0) { Add-Result -Name 'layout' -Status FAIL -Detail ($layoutProblems -join '; ') }
else { Add-Result -Name 'layout' -Status OK -Detail 'connect.yml, connector config, register script, ADR 0003, CDC tests' }

# --- Compose files (static) ---
$debeziumTag = Get-VersionsValue '^\|\s*`debezium/connect`[^|]*\|\s*([^|\s]+)\s*\|'
$postgresTag = Get-VersionsValue '^\|\s*`postgres`[^|]*\|\s*([^|\s]+)\s*\|'
$kafkaTag = Get-VersionsValue '^\|\s*`apache/kafka`[^|]*\|\s*([^|\s]+)\s*\|'
$composeProblems = @()
$connectText = Get-CodeText (Get-FileText 'platform\compose\connect.yml')
if ($null -eq $connectText) { $composeProblems += 'connect.yml missing' }
else {
    if ($connectText -match '(?m)^version\s*:') { $composeProblems += 'connect.yml has a top-level "version:" key' }
    if (-not $debeziumTag) { $composeProblems += 'VERSIONS.md has no debezium/connect image tag' }
    elseif ($connectText -notmatch "(?m)^\s*image:\s*debezium/connect:$([regex]::Escape($debeziumTag))\s*$") { $composeProblems += "image is not debezium/connect:$debeziumTag" }
    if ($connectText -notmatch '127\.0\.0\.1:8083:8083') { $composeProblems += 'connect port is not 127.0.0.1:8083:8083' }
    if ($connectText -notmatch '(?s)depends_on:.*kafka:\s*\n\s*condition:\s*service_healthy') { $composeProblems += 'connect does not wait for kafka health' }
    if ($connectText -notmatch '(?s)depends_on:.*postgres:\s*\n\s*condition:\s*service_healthy') { $composeProblems += 'connect does not wait for postgres health' }
    if ($connectText -notmatch '(?m)^\s*healthcheck:') { $composeProblems += 'connect healthcheck missing' }
}
$pgText = Get-CodeText (Get-FileText 'platform\compose\postgres.yml')
foreach ($setting in @('wal_level=logical', 'max_wal_senders=', 'max_replication_slots=')) {
    if ($pgText -notmatch [regex]::Escape($setting)) { $composeProblems += "postgres.yml missing $setting" }
}
if ($pgText -notmatch '127\.0\.0\.1:5432:5432') { $composeProblems += 'postgres port changed' }
if ($pgText -notmatch 'rota-pgdata:/var/lib/postgresql') { $composeProblems += 'postgres volume changed' }
$kafkaText = Get-CodeText (Get-FileText 'platform\compose\kafka.yml')
if ($kafkaText -notmatch 'DOCKER://kafka:29092') { $composeProblems += 'kafka.yml has no internal listener kafka:29092 for Connect' }
if ($kafkaText -notmatch '127\.0\.0\.1:9092:9092') { $composeProblems += 'kafka host port changed' }
$upText = Get-FileText 'scripts\dev-up.ps1'
if ($upText -notmatch 'connect\.yml' -or $upText -notmatch "'connect'") { $composeProblems += 'dev-up.ps1 does not handle -Stack connect' }
$downText = Get-FileText 'scripts\dev-down.ps1'
if ($downText) {
    $downCode = ($downText -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' -and $_ -notmatch '^\s*\.' }) -join "`n"
    if ($downCode -match 'compose[^\n]*\bdown\b\s+(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (down)' }
    if ($downCode -match 'compose[^\n]*\brm\b[^\n]*\s(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (rm)' }
    if ($downCode -notmatch 'connect\.yml' -or $downCode -notmatch "'connect'") { $composeProblems += 'dev-down.ps1 does not handle -Stack connect' }
}
if ($composeProblems.Count -gt 0) { Add-Result -Name 'compose' -Status FAIL -Detail ($composeProblems -join '; ') }
else { Add-Result -Name 'compose' -Status OK -Detail "debezium/connect:$debeziumTag on 127.0.0.1:8083, logical WAL, depends on health, no -v" }

# --- Connector config (static) ---
$connectorProblems = @()
$connectorRaw = Get-FileText 'platform\connect\outbox-connector.json'
$connector = $null
if ($null -eq $connectorRaw) { $connectorProblems += 'outbox-connector.json missing' }
else {
    try { $connector = $connectorRaw | ConvertFrom-Json -AsHashtable } catch { $connectorProblems += "outbox-connector.json is not valid JSON: $($_.Exception.Message)" }
}
if ($connector) {
    $expected = [ordered]@{
        'connector.class'                             = 'io.debezium.connector.postgresql.PostgresConnector'
        'plugin.name'                                 = 'pgoutput'
        'slot.name'                                   = 'rota_outbox'
        'table.include.list'                          = 'public.outbox'
        'publication.autocreate.mode'                 = 'filtered'
        'transforms.outbox.type'                      = 'io.debezium.transforms.outbox.EventRouter'
        'transforms.outbox.route.by.field'            = 'aggregate_type'
        'transforms.outbox.table.field.event.key'     = 'aggregate_id'
        'transforms.outbox.table.field.event.payload' = 'payload'
        'transforms.outbox.table.field.event.id'      = 'id'
        'database.password'                           = '__POSTGRES_PASSWORD__'
    }
    foreach ($key in $expected.Keys) {
        if ($connector[$key] -ne $expected[$key]) { $connectorProblems += "$key is '$($connector[$key])', expected '$($expected[$key])'" }
    }
    if ($connector['transforms.outbox.table.fields.additional.placement'] -notmatch '(^|,)id:header:eventId(,|$)') {
        $connectorProblems += 'event id is not propagated as header eventId'
    }
}
if ($connectorProblems.Count -gt 0) { Add-Result -Name 'connector' -Status FAIL -Detail ($connectorProblems -join '; ') }
else { Add-Result -Name 'connector' -Status OK -Detail 'pgoutput, slot rota_outbox, filtered publication, EventRouter, eventId header, no secret' }

# --- Relay selection + register script (static) ---
$relayProblems = @()
$messagingConfig = Get-FileText 'messaging\src\main\java\dev\rota\messaging\MessagingConfiguration.java'
if ($messagingConfig -notmatch 'rota\.outbox\.relay') { $relayProblems += 'MessagingConfiguration does not read rota.outbox.relay' }
if ($messagingConfig -notmatch 'OutboxRelayMode\.POLLING') { $relayProblems += 'poller is not tied to relay mode polling' }
$eventsProps = Get-FileText 'bootstrap\src\main\resources\application-events.properties'
if ($eventsProps -notmatch '(?m)^rota\.outbox\.relay=') { $relayProblems += 'application-events.properties has no rota.outbox.relay' }
$registerText = Get-FileText 'scripts\register-outbox-connector.ps1'
if ($registerText -notmatch '-Method Put' -or $registerText -notmatch '/connectors/\$Name/config') { $relayProblems += 'register script does not PUT /connectors/<name>/config' }
if ($registerText -notmatch '(?m)^\s*exit 1\s*$') { $relayProblems += 'register script never exits non-zero on error' }
if ($relayProblems.Count -gt 0) { Add-Result -Name 'relay' -Status FAIL -Detail ($relayProblems -join '; ') }
else { Add-Result -Name 'relay' -Status OK -Detail 'rota.outbox.relay=polling|cdc; register script PUTs config' }

# --- Versions (test image constants) ---
$versionProblems = @()
$cdcTest = Get-FileText 'bootstrap\src\test\java\dev\rota\bootstrap\CdcOutboxApiTest.java'
if ($null -eq $cdcTest) { $versionProblems += 'CdcOutboxApiTest.java missing' }
else {
    foreach ($image in @("debezium/connect:$debeziumTag", "postgres:$postgresTag", "apache/kafka:$kafkaTag")) {
        if ($cdcTest -notmatch "`"$([regex]::Escape($image))`"") { $versionProblems += "CdcOutboxApiTest does not use $image" }
    }
}
if ($versionProblems.Count -gt 0) { Add-Result -Name 'versions' -Status FAIL -Detail ($versionProblems -join '; ') }
else { Add-Result -Name 'versions' -Status OK -Detail "debezium/connect:$debeziumTag, postgres:$postgresTag, apache/kafka:$kafkaTag" }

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

# --- docker compose config (all three files: connect.yml depends on the other two) ---
if (Get-Command docker -ErrorAction SilentlyContinue) {
    & docker compose --env-file $envExample -f (Join-Path $composeDir 'postgres.yml') -f (Join-Path $composeDir 'kafka.yml') `
        -f (Join-Path $composeDir 'connect.yml') config --quiet | Out-Host
    $configExit = $LASTEXITCODE
    if ($configExit -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (postgres + kafka + connect)' }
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
    @{ Name = 'cdc'; Detail = 'tests 1-4: register, routed topic with poller off, exactly once, rollback'; Checks = @(
            @{ M = 'bootstrap'; P = '*CdcOutboxApiTest*.txt' },
            @{ M = 'messaging'; P = '*OutboxRelayModeTest*.txt' }) },
    @{ Name = 'p10'; Detail = 'polling relay and wiring unchanged'; Checks = @(
            @{ M = 'persistence'; P = '*OutboxTransactionTest*.txt' },
            @{ M = 'messaging'; P = '*OutboxRelayKafkaTest*.txt' },
            @{ M = 'bootstrap'; P = '*EventsProfileApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*PostgresProfileApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'unchanged rules: no Spring, Timefold, JPA, Kafka in domain/application; messaging isolated'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'messaging'; P = '*MessagingArchitectureTest*.txt' }) }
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

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')

Write-Host ''
Write-Host ("P11 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P11 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P11 verify passed.' -ForegroundColor Green
exit 0
