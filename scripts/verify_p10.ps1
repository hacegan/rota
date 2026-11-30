#requires -Version 7.0
<#
.SYNOPSIS
  Rota P10 verifier: transactional outbox + Kafka (compose file, V5 migration, messaging module,
  Testcontainers Postgres + Kafka tests, ArchUnit).

.DESCRIPTION
  Needs Docker running: the Testcontainers tests start throwaway postgres and apache/kafka
  containers (the first run pulls both images). This script never starts, stops or deletes the
  compose stacks, and never touches the rota-pgdata / rota-kafkadata volumes.

  Dot-sources scripts/env.ps1, then checks:
    layout     messaging module registered (before bootstrap); V5 outbox migration; kafka.yml;
               ADR 0002; domain events; application ports; application-events.properties
    compose    kafka.yml: no top-level "version:" key; image tag = VERSIONS.md; KRaft
               (process roles broker,controller; no ZooKeeper); port 127.0.0.1:9092:9092; named
               volume rota-kafkadata; healthcheck. dev-up/dev-down handle kafka.yml; dev-down has no -v/--volumes
    migration  V5 creates table outbox with the required columns and a partial index on unpublished
               rows; the relay uses FOR UPDATE SKIP LOCKED
    profile    event wiring only under Spring profile "events" (messaging configuration, outbox writer)
    versions   spring-kafka + testcontainers(-kafka) versions and the test image constants match VERSIONS.md
    docker     docker info (daemon reachable, needed by Testcontainers)
    config     docker compose config --quiet for kafka.yml and postgres.yml (.env.example)
    build      scripts/build.ps1
    test       scripts/test.ps1 (all modules, including Testcontainers tests)
    outbox     test 1: persistence OutboxTransactionTest (+ application EventEmissionTest, domain DomainEventTest)
    relay      tests 2-4: messaging OutboxRelayKafkaTest (publish/consume, Kafka down, SKIP LOCKED)
    wiring     bootstrap EventsProfileApiTest + PostgresProfileApiTest + DefaultProfileWiringTest
    archunit   domain ArchitectureTest, application ApplicationArchitectureTest, MessagingArchitectureTest
               (domain/application: no Spring, Timefold, JPA or Kafka)

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p10
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$kafkaCompose = Join-Path $repoRoot 'platform\compose\kafka.yml'
$postgresCompose = Join-Path $repoRoot 'platform\compose\postgres.yml'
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

Write-Host 'Rota P10 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running; the first run pulls the postgres and apache/kafka images for Testcontainers.' -ForegroundColor Yellow
Write-Host ''

# --- Layout ---
$layoutProblems = @()
$rootPom = Get-FileText 'pom.xml'
foreach ($module in @('domain', 'solver', 'application', 'persistence', 'messaging', 'bootstrap')) {
    if ($rootPom -notmatch "<module>$module</module>") { $layoutProblems += "root pom missing <module>$module</module>" }
}
if ($rootPom -match '(?s)<module>bootstrap</module>.*<module>messaging</module>') { $layoutProblems += 'messaging must be listed before bootstrap' }
foreach ($file in @('messaging\pom.xml',
        'persistence\src\main\resources\db\migration\V5__create_outbox.sql',
        'platform\compose\kafka.yml',
        'docs\adr\0002-transactional-outbox-polling.md',
        'domain\src\main\java\dev\rota\domain\DomainEvent.java',
        'domain\src\main\java\dev\rota\domain\RosterSolved.java',
        'domain\src\main\java\dev\rota\domain\RosterRepaired.java',
        'application\src\main\java\dev\rota\application\DomainEventPort.java',
        'application\src\main\java\dev\rota\application\UnitOfWork.java',
        'persistence\src\main\java\dev\rota\persistence\OutboxEventWriter.java',
        'messaging\src\main\java\dev\rota\messaging\OutboxRelay.java',
        'messaging\src\main\java\dev\rota\messaging\KafkaEventSender.java',
        'bootstrap\src\main\resources\application-events.properties',
        'scripts\dev-up.ps1', 'scripts\dev-down.ps1')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $layoutProblems += "$($file -replace '\\', '/') missing" }
}
foreach ($pure in @('domain', 'application')) {
    $pomText = Get-FileText "$pure\pom.xml"
    if ($pomText -match 'kafka|jakarta\.persistence|hibernate|flyway|spring-data') { $layoutProblems += "$pure/pom.xml references Kafka/JPA/Flyway" }
}
if ($layoutProblems.Count -gt 0) { Add-Result -Name 'layout' -Status FAIL -Detail ($layoutProblems -join '; ') }
else { Add-Result -Name 'layout' -Status OK -Detail 'messaging module, V5, kafka.yml, ADR 0002, events, ports' }

# --- Compose file (static) ---
$kafkaTag = Get-VersionsValue '^\|\s*`apache/kafka`[^|]*\|\s*([^|\s]+)\s*\|'
$composeProblems = @()
$composeText = Get-CodeText (Get-FileText 'platform\compose\kafka.yml')
if ($null -eq $composeText) { $composeProblems += 'kafka.yml missing' }
else {
    if ($composeText -match '(?m)^version\s*:') { $composeProblems += 'top-level "version:" key present (Compose v2: remove it)' }
    if (-not $kafkaTag) { $composeProblems += 'VERSIONS.md has no apache/kafka image tag' }
    elseif ($composeText -notmatch "(?m)^\s*image:\s*apache/kafka:$([regex]::Escape($kafkaTag))\s*$") { $composeProblems += "image is not apache/kafka:$kafkaTag" }
    if ($composeText -notmatch 'KAFKA_PROCESS_ROLES:\s*"?broker,controller') { $composeProblems += 'not KRaft combined mode (KAFKA_PROCESS_ROLES)' }
    if ($composeText -match '(?i)zookeeper') { $composeProblems += 'ZooKeeper referenced' }
    if ($composeText -notmatch '127\.0\.0\.1:9092:9092') { $composeProblems += 'port is not 127.0.0.1:9092:9092' }
    if ($composeText -notmatch '(?m)^\s*rota-kafkadata:') { $composeProblems += 'named volume rota-kafkadata missing' }
    if ($composeText -notmatch '(?m)^\s*healthcheck:') { $composeProblems += 'healthcheck missing' }
}
$downText = Get-FileText 'scripts\dev-down.ps1'
if ($downText) {
    $downCode = ($downText -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' -and $_ -notmatch '^\s*\.' }) -join "`n"
    if ($downCode -match 'compose[^\n]*\bdown\b\s+(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes' }
    if ($downCode -notmatch 'kafka\.yml') { $composeProblems += 'dev-down.ps1 does not handle kafka.yml' }
}
$upText = Get-FileText 'scripts\dev-up.ps1'
if ($upText -notmatch 'kafka\.yml') { $composeProblems += 'dev-up.ps1 does not handle kafka.yml' }
if ($composeProblems.Count -gt 0) { Add-Result -Name 'compose' -Status FAIL -Detail ($composeProblems -join '; ') }
else { Add-Result -Name 'compose' -Status OK -Detail "apache/kafka:$kafkaTag, KRaft, 127.0.0.1:9092, rota-kafkadata, healthcheck, no -v" }

# --- Migration + relay query (static) ---
$migrationProblems = @()
$v5 = Get-FileText 'persistence\src\main\resources\db\migration\V5__create_outbox.sql'
if ($null -eq $v5) { $migrationProblems += 'V5 missing' }
else {
    if ($v5 -notmatch '(?i)create\s+table\s+outbox') { $migrationProblems += 'no "create table outbox"' }
    foreach ($column in @('id', 'aggregate_type', 'aggregate_id', 'event_type', 'payload', 'occurred_at', 'published_at', 'attempts')) {
        if ($v5 -notmatch "(?im)^\s*$column\s") { $migrationProblems += "column $column missing" }
    }
    if ($v5 -notmatch '(?i)payload\s+jsonb') { $migrationProblems += 'payload is not jsonb' }
    if ($v5 -notmatch '(?i)create\s+index[^;]*on\s+outbox[^;]*where\s+published_at\s+is\s+null') { $migrationProblems += 'no partial index on unpublished rows' }
}
$relayText = Get-FileText 'messaging\src\main\java\dev\rota\messaging\OutboxRelay.java'
if ($relayText -notmatch '(?i)for update skip locked') { $migrationProblems += 'OutboxRelay does not use FOR UPDATE SKIP LOCKED' }
if ($migrationProblems.Count -gt 0) { Add-Result -Name 'migration' -Status FAIL -Detail ($migrationProblems -join '; ') }
else { Add-Result -Name 'migration' -Status OK -Detail 'V5 outbox (jsonb payload, partial index), relay SKIP LOCKED' }

# --- Profile gating (static) ---
$profileProblems = @()
$messagingConfig = Get-FileText 'messaging\src\main\java\dev\rota\messaging\MessagingConfiguration.java'
if ($messagingConfig -notmatch '@Profile\("events"\)\s*\r?\npublic class MessagingConfiguration') { $profileProblems += 'MessagingConfiguration is not @Profile("events")' }
$persistenceConfig = Get-FileText 'persistence\src\main\java\dev\rota\persistence\PersistenceConfiguration.java'
if ($persistenceConfig -notmatch '@Profile\("events"\)\s*\r?\n\s*OutboxEventWriter') { $profileProblems += 'outbox writer bean is not @Profile("events")' }
$rotaConfig = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\RotaConfiguration.java'
if ($rotaConfig -notmatch '@Profile\("!events"\)\s*\r?\n\s*DomainEventPort') { $profileProblems += 'default DomainEventPort is not @Profile("!events")' }
if ($profileProblems.Count -gt 0) { Add-Result -Name 'profile' -Status FAIL -Detail ($profileProblems -join '; ') }
else { Add-Result -Name 'profile' -Status OK -Detail 'event wiring only under profile events' }

# --- Versions ---
$springKafkaVersion = Get-VersionsValue '^\|\s*`org\.springframework\.kafka:spring-kafka`\s*\|\s*([^|\s]+)\s*\|'
$tcVersion = Get-VersionsValue '^\|\s*`org\.testcontainers:testcontainers`\s*\|\s*([^|\s]+)\s*\|'
$postgresTag = Get-VersionsValue '^\|\s*`postgres`[^|]*\|\s*([^|\s]+)\s*\|'
$versionProblems = @()
$messagingPom = Get-FileText 'messaging\pom.xml'
$bootstrapPom = Get-FileText 'bootstrap\pom.xml'
function Test-PomVersion {
    param([string]$PomText, [string]$PomName, [string]$Artifact, [string]$Expected)
    if (-not $Expected) { return "VERSIONS.md has no version for $Artifact" }
    if ($PomText -notmatch "<artifactId>$([regex]::Escape($Artifact))</artifactId>\s*<version>([^<]+)</version>") { return "$PomName has no explicit $Artifact version" }
    if ($Matches[1] -ne $Expected) { return "$PomName $Artifact is $($Matches[1]), VERSIONS.md says $Expected" }
    return $null
}
# testcontainers-kafka is released with testcontainers (same version line; QUESTIONS.md P10 R1).
foreach ($check in @(
        @($messagingPom, 'messaging/pom.xml', 'spring-kafka', $springKafkaVersion),
        @($messagingPom, 'messaging/pom.xml', 'testcontainers', $tcVersion),
        @($messagingPom, 'messaging/pom.xml', 'testcontainers-kafka', $tcVersion),
        @($bootstrapPom, 'bootstrap/pom.xml', 'testcontainers', $tcVersion),
        @($bootstrapPom, 'bootstrap/pom.xml', 'testcontainers-kafka', $tcVersion))) {
    $problem = Test-PomVersion -PomText $check[0] -PomName $check[1] -Artifact $check[2] -Expected $check[3]
    if ($null -ne $problem) { $versionProblems += $problem }
}
foreach ($testFile in @('messaging\src\test\java\dev\rota\messaging\OutboxRelayKafkaTest.java',
        'bootstrap\src\test\java\dev\rota\bootstrap\EventsProfileApiTest.java')) {
    $text = Get-FileText $testFile
    if ($null -eq $text) { $versionProblems += "$($testFile -replace '\\', '/') missing"; continue }
    if ($kafkaTag -and $text -notmatch "`"apache/kafka:$([regex]::Escape($kafkaTag))`"") {
        $versionProblems += "$(Split-Path $testFile -Leaf) does not use apache/kafka:$kafkaTag"
    }
    if ($postgresTag -and $text -notmatch "`"postgres:$([regex]::Escape($postgresTag))`"") {
        $versionProblems += "$(Split-Path $testFile -Leaf) does not use postgres:$postgresTag"
    }
}
$outboxTest = Get-FileText 'persistence\src\test\java\dev\rota\persistence\OutboxTransactionTest.java'
if ($null -eq $outboxTest) { $versionProblems += 'OutboxTransactionTest.java missing' }
elseif ($postgresTag -and $outboxTest -notmatch "`"postgres:$([regex]::Escape($postgresTag))`"") { $versionProblems += "OutboxTransactionTest does not use postgres:$postgresTag" }
if ($versionProblems.Count -gt 0) { Add-Result -Name 'versions' -Status FAIL -Detail ($versionProblems -join '; ') }
else { Add-Result -Name 'versions' -Status OK -Detail "spring-kafka $springKafkaVersion, testcontainers(-kafka) $tcVersion, apache/kafka:$kafkaTag" }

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

# --- docker compose config ---
if (Get-Command docker -ErrorAction SilentlyContinue) {
    & docker compose -f $kafkaCompose config --quiet | Out-Host
    $kafkaConfigExit = $LASTEXITCODE
    & docker compose --env-file $envExample -f $postgresCompose config --quiet | Out-Host
    $postgresConfigExit = $LASTEXITCODE
    if ($kafkaConfigExit -eq 0 -and $postgresConfigExit -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (kafka.yml, postgres.yml)' }
    else { Add-Result -Name 'config' -Status FAIL -Detail "docker compose config exit kafka=$kafkaConfigExit postgres=$postgresConfigExit" }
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
    @{ Name = 'outbox'; Detail = 'test 1: roster + outbox row in one transaction, rollback together'; Checks = @(
            @{ M = 'persistence'; P = '*OutboxTransactionTest*.txt' },
            @{ M = 'application'; P = '*EventEmissionTest*.txt' },
            @{ M = 'domain'; P = '*DomainEventTest*.txt' }) },
    @{ Name = 'relay'; Detail = 'tests 2-4: consume, Kafka down, SKIP LOCKED'; Checks = @(
            @{ M = 'messaging'; P = '*OutboxRelayKafkaTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'events profile via API; postgres-only and default emit nothing'; Checks = @(
            @{ M = 'bootstrap'; P = '*EventsProfileApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*PostgresProfileApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'domain/application: no Spring, Timefold, JPA, Kafka; messaging isolated'; Checks = @(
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
Write-Host ("P10 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P10 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P10 verify passed.' -ForegroundColor Green
exit 0
