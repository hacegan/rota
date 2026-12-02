#requires -Version 7.0
<#
.SYNOPSIS
  Rota P15 verifier: publish-repair saga + compensation + Resilience4j (V7 migration, saga module,
  saga endpoints + contract, build, tests, ArchUnit).

.DESCRIPTION
  Needs Docker running: SagaApiTest starts throwaway postgres, apache/kafka and mongo containers.
  This script never starts, stops or deletes the compose stack and never touches any rota-* volume.

  Dot-sources scripts/env.ps1, then checks:
    layout      saga module registered (before bootstrap); classes, controller, properties, V7, tests;
                no Resilience4j / MongoDB / RabbitMQ in domain/application poms
    versions    saga/pom.xml imports resilience4j-bom at the VERSIONS.md version; no Resilience4j Spring
                Boot starter; SagaApiTest images match VERSIONS.md (postgres, apache/kafka, mongo)
    migration   V7 creates saga_instance and saga_step
    saga        five steps in order; compensation of completed steps; bulkhead around the solver;
                retry + circuit breaker around the Kafka emit and the MongoDB dossier writes
    profile     saga wiring only under Spring profile "saga"; fail-fast without postgres / events
    contract    rota.yaml documents /api/sagas/publish-repair, /api/sagas/{id} and their schemas
    docker      docker info
    build       scripts/build.ps1
    test        scripts/test.ps1 (all modules, including Testcontainers tests)
    sagatests   SagaApiTest (tests 1-2) + SagaResilienceTest (tests 3-5)
    wiring      default profile unchanged (DefaultProfileWiringTest, RosterApiTest)
    archunit    domain/application pure (incl. Resilience4j); adapter modules isolated (incl. saga)
    archrules   those rules exist in the domain/application ArchUnit sources

  P08 (browser E2E against the default profile) is verified by its own script: verify p08.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p15
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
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

Write-Host 'Rota P15 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running for the Testcontainers tests (postgres, apache/kafka, mongo).' -ForegroundColor Yellow
Write-Host ''

$sagaDir = 'saga\src\main\java\dev\rota\saga'

# --- Layout ---
$layoutProblems = @()
$rootPom = Get-FileText 'pom.xml'
if ($rootPom -notmatch '<module>saga</module>') { $layoutProblems += 'root pom missing <module>saga</module>' }
if ($rootPom -match '(?s)<module>bootstrap</module>.*<module>saga</module>') { $layoutProblems += 'saga must be listed before bootstrap' }
foreach ($file in @('saga\pom.xml',
        "$sagaDir\SagaConfiguration.java",
        "$sagaDir\Sagas.java",
        "$sagaDir\SagaStore.java",
        "$sagaDir\SagaStep.java",
        "$sagaDir\SagaView.java",
        "$sagaDir\SagaResilience.java",
        "$sagaDir\PublishRepairSaga.java",
        "$sagaDir\PublishRepairSteps.java",
        "$sagaDir\RepairSagaSteps.java",
        'saga\src\test\java\dev\rota\saga\SagaResilienceTest.java',
        'saga\src\test\java\dev\rota\saga\SagaArchitectureTest.java',
        'persistence\src\main\resources\db\migration\V7__create_saga.sql',
        'bootstrap\src\main\java\dev\rota\bootstrap\SagaController.java',
        'bootstrap\src\main\resources\application-saga.properties',
        'bootstrap\src\test\java\dev\rota\bootstrap\SagaApiTest.java')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $layoutProblems += "$($file -replace '\\', '/') missing" }
}
foreach ($pure in @('domain', 'application')) {
    if ((Get-FileText "$pure\pom.xml") -match 'resilience4j|mongo|amqp|rabbit') { $layoutProblems += "$pure/pom.xml references Resilience4j, MongoDB or RabbitMQ" }
}
if ($layoutProblems.Count -gt 0) { Add-Result -Name 'layout' -Status FAIL -Detail ($layoutProblems -join '; ') }
else { Add-Result -Name 'layout' -Status OK -Detail 'saga module, V7, endpoints, tests' }

# --- Versions ---
$versionProblems = @()
$r4jBom = Get-VersionsValue '^\|\s*`io\.github\.resilience4j:resilience4j-bom`\s*\|\s*([^|\s]+)\s*\|'
$postgresTag = Get-VersionsValue '^\|\s*`postgres`[^|]*\|\s*([^|\s]+)\s*\|'
$kafkaTag = Get-VersionsValue '^\|\s*`apache/kafka`[^|]*\|\s*([^|\s]+)\s*\|'
$mongoTag = Get-VersionsValue '^\|\s*`mongo`[^|]*\|\s*([^|\s]+)\s*\|'
$sagaPom = Get-FileText 'saga\pom.xml'
if (-not $r4jBom) { $versionProblems += 'VERSIONS.md has no resilience4j-bom row' }
elseif ($sagaPom -notmatch "(?s)<artifactId>resilience4j-bom</artifactId>\s*<version>$([regex]::Escape($r4jBom))</version>\s*<type>pom</type>\s*<scope>import</scope>") {
    $versionProblems += "saga/pom.xml does not import resilience4j-bom $r4jBom"
}
if ($sagaPom -match 'resilience4j-spring|spring-boot-starter-(aop|data-mongodb|mongodb)') { $versionProblems += 'saga/pom.xml uses a Spring Boot starter / Resilience4j Spring module (programmatic core only)' }
if ($sagaPom -match '(?s)<artifactId>resilience4j-(bulkhead|circuitbreaker|retry)</artifactId>\s*<version>') { $versionProblems += 'Resilience4j modules must take their version from the BOM' }
$sagaTest = Get-FileText 'bootstrap\src\test\java\dev\rota\bootstrap\SagaApiTest.java'
foreach ($image in @("postgres:$postgresTag", "apache/kafka:$kafkaTag", "mongo:$mongoTag")) {
    if ($sagaTest -notmatch "`"$([regex]::Escape($image))`"") { $versionProblems += "SagaApiTest does not use $image" }
}
if ($versionProblems.Count -gt 0) { Add-Result -Name 'versions' -Status FAIL -Detail ($versionProblems -join '; ') }
else { Add-Result -Name 'versions' -Status OK -Detail "resilience4j-bom $r4jBom (VERSIONS.md); postgres:$postgresTag, apache/kafka:$kafkaTag, mongo:$mongoTag" }

# --- Migration ---
$migrationProblems = @()
$v7 = Get-FileText 'persistence\src\main\resources\db\migration\V7__create_saga.sql'
if ($v7 -notmatch '(?m)^create table saga_instance') { $migrationProblems += 'V7 does not create saga_instance' }
if ($v7 -notmatch '(?m)^create table saga_step') { $migrationProblems += 'V7 does not create saga_step' }
if ($v7 -match '(?im)^\s*(drop|delete|truncate)\b') { $migrationProblems += 'V7 drops or deletes data' }
if ($migrationProblems.Count -gt 0) { Add-Result -Name 'migration' -Status FAIL -Detail ($migrationProblems -join '; ') }
else { Add-Result -Name 'migration' -Status OK -Detail 'V7 saga_instance + saga_step' }

# --- Saga semantics (static) ---
$sagaProblems = @()
$stepText = Get-FileText "$sagaDir\SagaStep.java"
if ($stepText -notmatch '(?s)LOAD_DOSSIER,\s*VALIDATE_REPAIR,\s*PERSIST_READ_MODEL,\s*EMIT_ROSTER_REPAIRED,\s*MARK_PUBLISHED;') { $sagaProblems += 'steps are not LOAD_DOSSIER..MARK_PUBLISHED in order' }
$orchestrator = Get-FileText "$sagaDir\PublishRepairSaga.java"
if ($orchestrator -notmatch 'completed\.pop\(\)' -or $orchestrator -notmatch 'stepCompensated') { $sagaProblems += 'no compensation of completed steps' }
if ($orchestrator -notmatch 'releasePins') { $sagaProblems += 'compensation does not release pins' }
$sagaCode = (Get-ChildItem (Join-Path $repoRoot $sagaDir) -Filter *.java | ForEach-Object { Get-Content $_.FullName -Raw }) -join "`n"
if ($sagaCode -match '(?i)deleteOne|deleteMany|\bdelete\s+from\b|drop\(\)') { $sagaProblems += 'saga code deletes data' }
$steps = Get-FileText "$sagaDir\RepairSagaSteps.java"
if ($steps -notmatch 'resilience\.solver\(\(\) -> scheduling\.repair') { $sagaProblems += 'solver call not behind the bulkhead' }
if ($steps -notmatch 'resilience\.kafkaEmit\(') { $sagaProblems += 'Kafka emit not behind retry + circuit breaker' }
if (([regex]::Matches($steps, 'resilience\.dossierWrite\(')).Count -lt 3) { $sagaProblems += 'MongoDB dossier writes not all behind retry + circuit breaker' }
$guard = Get-FileText "$sagaDir\SagaResilience.java"
foreach ($needle in @('Bulkhead\.of', 'CircuitBreaker\.of', 'Retry\.of')) {
    if ($guard -notmatch $needle) { $sagaProblems += "SagaResilience lacks $needle" }
}
if ($sagaProblems.Count -gt 0) { Add-Result -Name 'saga' -Status FAIL -Detail ($sagaProblems -join '; ') }
else { Add-Result -Name 'saga' -Status OK -Detail '5 steps, compensation releases pins, bulkhead + retry/breaker guards, no deletes' }

# --- Profile gating (static) ---
$profileProblems = @()
$config = Get-FileText "$sagaDir\SagaConfiguration.java"
if ($config -notmatch '@Profile\("saga"\)\s*\r?\npublic class SagaConfiguration') { $profileProblems += 'SagaConfiguration is not @Profile("saga")' }
$controller = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\SagaController.java'
if ($controller -notmatch '@Profile\("saga"\)') { $profileProblems += 'SagaController is not @Profile("saga")' }
foreach ($mapping in @('"/api/sagas"', '"/publish-repair"', '"/\{id\}"')) {
    if ($controller -notmatch $mapping) { $profileProblems += "SagaController mapping $mapping missing" }
}
$rotaConfig = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\RotaConfiguration.java'
if ($rotaConfig -notmatch 'SagaConfiguration\.class') { $profileProblems += 'RotaConfiguration does not import SagaConfiguration' }
if ($rotaConfig -notmatch '@Profile\("saga & !postgres"\)' -or $rotaConfig -notmatch '@Profile\("saga & !events"\)') { $profileProblems += 'no fail-fast for saga without postgres / events' }
$props = Get-FileText 'bootstrap\src\main\resources\application-saga.properties'
if ($props -notmatch '(?m)^rota\.saga\.retry\.max-attempts=' -or $props -notmatch '(?m)^rota\.saga\.solver\.max-concurrent=') { $profileProblems += 'Resilience4j settings missing from application-saga.properties' }
if ((Get-FileText 'bootstrap\src\main\resources\application.properties') -match 'rota\.saga\.') { $profileProblems += 'saga settings leak into application.properties (default profile)' }
if ($profileProblems.Count -gt 0) { Add-Result -Name 'profile' -Status FAIL -Detail ($profileProblems -join '; ') }
else { Add-Result -Name 'profile' -Status OK -Detail 'saga side and Resilience4j config only under profile saga' }

# --- Contract (static) ---
$contractProblems = @()
$contract = Get-FileText 'docs\contracts\openapi\rota.yaml'
foreach ($path in @('/api/sagas/publish-repair', '/api/sagas/\{id\}')) {
    if ($contract -notmatch "(?m)^\s*${path}:") { $contractProblems += "rota.yaml has no $path" }
}
foreach ($schema in @('SagaAccepted', 'Saga', 'SagaStep')) {
    if ($contract -notmatch "(?m)^\s{4}${schema}:") { $contractProblems += "rota.yaml has no schema $schema" }
}
if ($contract -notmatch 'saga_not_found') { $contractProblems += 'rota.yaml Error has no saga_not_found' }
if ($contractProblems.Count -gt 0) { Add-Result -Name 'contract' -Status FAIL -Detail ($contractProblems -join '; ') }
else { Add-Result -Name 'contract' -Status OK -Detail 'saga endpoints and schemas' }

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
    @{ Name = 'sagatests'; Detail = 'tests 1-2 (happy path, EMIT failure -> compensation), 3-5 (breaker, bulkhead, retry)'; Checks = @(
            @{ M = 'bootstrap'; P = '*SagaApiTest*.txt' },
            @{ M = 'saga'; P = '*SagaResilienceTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged (no saga beans); synchronous API green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'domain/application pure; adapter modules isolated'; Checks = @(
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

# Static ArchUnit source check: the rules exist (a green report alone cannot show which rules ran).
$archProblems = @()
foreach ($test in @('domain\src\test\java\dev\rota\domain\ArchitectureTest.java',
        'application\src\test\java\dev\rota\application\ApplicationArchitectureTest.java')) {
    $text = Get-FileText $test
    foreach ($package in @('org.springframework', 'ai.timefold', 'jakarta.persistence', 'org.apache.kafka',
            'org.springframework.data.redis', 'co.elastic', 'org.elasticsearch', 'com.mongodb',
            'org.springframework.amqp', 'com.rabbitmq', 'io.github.resilience4j')) {
        if ($text -notmatch [regex]::Escape($package)) { $archProblems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
if ($archProblems.Count -gt 0) { Add-Result -Name 'archrules' -Status FAIL -Detail ($archProblems -join '; ') }
else { Add-Result -Name 'archrules' -Status OK -Detail 'Spring, Timefold, JPA, Kafka, Redis, ES, MongoDB, RabbitMQ, Resilience4j rules present' }

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')

Write-Host ''
Write-Host ("P15 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P15 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P15 verify passed.' -ForegroundColor Green
exit 0
