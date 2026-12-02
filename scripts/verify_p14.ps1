#requires -Version 7.0
<#
.SYNOPSIS
  Rota P14 verifier: async jobs via RabbitMQ + MongoDB dossier (compose files, jobs module, job
  endpoints + contract, Testcontainers RabbitMQ + MongoDB tests, ArchUnit).

.DESCRIPTION
  Needs Docker running: the Testcontainers tests start throwaway mongo and rabbitmq containers (the
  first run pulls the images). This script never starts, stops or deletes the compose stack and never
  touches any rota-* volume.

  Dot-sources scripts/env.ps1, then checks:
    layout      jobs module registered (before bootstrap); classes, controller, properties, tests;
                no MongoDB/RabbitMQ in domain/application poms
    compose     mongodb.yml / rabbitmq.yml: no "version:" key; loopback ports 27017 / 5672 + 15672;
                named volumes rota-mongodata / rota-rabbitdata; healthchecks; RabbitMQ user/password
                from .env; .env.example has both; dev-up/dev-down handle mongodb, rabbitmq, jobs; no -v
    versions    compose images and JobsApiTest constants match VERSIONS.md (mongo, rabbitmq);
                jobs/pom.xml spring-rabbit matches VERSIONS.md
    jobs        queue rota.jobs dead-letters to rota.jobs.dlq; max attempts 3; claim-based idempotency
    profile     jobs wiring only under Spring profile "jobs"
    contract    rota.yaml documents /api/jobs/solve, /repair, /{id}, /dlq and their schemas
    docker      docker info
    config      docker compose config --quiet for all seven compose files (.env.example)
    build       scripts/build.ps1
    test        scripts/test.ps1 (all modules, including Testcontainers tests)
    jobtests    bootstrap JobsApiTest (tests 1-4)
    wiring      default profile unchanged (DefaultProfileWiringTest, RosterApiTest)
    archunit    domain/application: no Spring, Timefold, JPA, Kafka, Redis, Elasticsearch, MongoDB,
                RabbitMQ; adapter modules isolated (incl. JobsArchitectureTest)
    archrules   those rules exist in the domain/application ArchUnit sources

  P08 (browser E2E against the default profile) is verified by its own script: verify p08.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p14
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

Write-Host 'Rota P14 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running; the first run pulls the mongo and rabbitmq images for Testcontainers.' -ForegroundColor Yellow
Write-Host ''

# --- Layout ---
$layoutProblems = @()
$rootPom = Get-FileText 'pom.xml'
if ($rootPom -notmatch '<module>jobs</module>') { $layoutProblems += 'root pom missing <module>jobs</module>' }
if ($rootPom -match '(?s)<module>bootstrap</module>.*<module>jobs</module>') { $layoutProblems += 'jobs must be listed before bootstrap' }
foreach ($file in @('jobs\pom.xml',
        'platform\compose\mongodb.yml',
        'platform\compose\rabbitmq.yml',
        'jobs\src\main\java\dev\rota\jobs\JobsConfiguration.java',
        'jobs\src\main\java\dev\rota\jobs\Jobs.java',
        'jobs\src\main\java\dev\rota\jobs\JobStore.java',
        'jobs\src\main\java\dev\rota\jobs\JobQueue.java',
        'jobs\src\main\java\dev\rota\jobs\JobProcessor.java',
        'jobs\src\test\java\dev\rota\jobs\JobsArchitectureTest.java',
        'bootstrap\src\main\java\dev\rota\bootstrap\JobsController.java',
        'bootstrap\src\main\resources\application-jobs.properties',
        'bootstrap\src\test\java\dev\rota\bootstrap\JobsApiTest.java')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $layoutProblems += "$($file -replace '\\', '/') missing" }
}
foreach ($pure in @('domain', 'application')) {
    if ((Get-FileText "$pure\pom.xml") -match 'mongo|amqp|rabbit') { $layoutProblems += "$pure/pom.xml references MongoDB or RabbitMQ" }
}
if ($layoutProblems.Count -gt 0) { Add-Result -Name 'layout' -Status FAIL -Detail ($layoutProblems -join '; ') }
else { Add-Result -Name 'layout' -Status OK -Detail 'jobs module, mongodb.yml, rabbitmq.yml, endpoints, tests' }

# --- Versions (read first: the compose checks use them) ---
$mongoTag = Get-VersionsValue '^\|\s*`mongo`[^|]*\|\s*([^|\s]+)\s*\|'
$rabbitTag = Get-VersionsValue '^\|\s*`rabbitmq`[^|]*\|\s*([^|\s]+)\s*\|'
$springRabbit = Get-VersionsValue '^\|\s*`org\.springframework\.amqp:spring-rabbit`\s*\|\s*([^|\s]+)\s*\|'
$esTag = Get-VersionsValue '^\|\s*`elasticsearch`[^|]*\|\s*([^|\s]+)\s*\|'

# --- Compose (static) ---
$composeProblems = @()
$mongoText = Get-CodeText (Get-FileText 'platform\compose\mongodb.yml')
if ($null -eq $mongoText) { $composeProblems += 'mongodb.yml missing' }
else {
    if ($mongoText -match '(?m)^version\s*:') { $composeProblems += 'mongodb.yml has a top-level "version:" key' }
    if ($mongoText -notmatch "(?m)^\s*image:\s*mongo:$([regex]::Escape([string]$mongoTag))\s*$") { $composeProblems += "mongodb.yml image is not mongo:$mongoTag (VERSIONS.md)" }
    if ($mongoText -notmatch '"127\.0\.0\.1:27017:27017"') { $composeProblems += 'mongodb port is not 127.0.0.1:27017:27017' }
    if ($mongoText -match '(?m)^\s*-\s*"?(0\.0\.0\.0:)?27017:27017') { $composeProblems += 'mongodb port published on all interfaces' }
    if ($mongoText -notmatch '(?m)^\s*rota-mongodata:') { $composeProblems += 'named volume rota-mongodata missing' }
    if ($mongoText -notmatch '(?m)^\s*healthcheck:') { $composeProblems += 'mongodb healthcheck missing' }
}
$rabbitText = Get-CodeText (Get-FileText 'platform\compose\rabbitmq.yml')
if ($null -eq $rabbitText) { $composeProblems += 'rabbitmq.yml missing' }
else {
    if ($rabbitText -match '(?m)^version\s*:') { $composeProblems += 'rabbitmq.yml has a top-level "version:" key' }
    if ($rabbitText -notmatch "(?m)^\s*image:\s*rabbitmq:$([regex]::Escape([string]$rabbitTag))\s*$") { $composeProblems += "rabbitmq.yml image is not rabbitmq:$rabbitTag (VERSIONS.md)" }
    if ($rabbitTag -and $rabbitTag -notmatch '-management$') { $composeProblems += 'rabbitmq tag is not a -management tag' }
    if ($rabbitText -notmatch '"127\.0\.0\.1:5672:5672"') { $composeProblems += 'rabbitmq AMQP port is not 127.0.0.1:5672:5672' }
    if ($rabbitText -notmatch '"127\.0\.0\.1:15672:15672"') { $composeProblems += 'rabbitmq UI port is not 127.0.0.1:15672:15672' }
    if ($rabbitText -notmatch 'RABBITMQ_DEFAULT_USER:\s*\$\{RABBITMQ_DEFAULT_USER') { $composeProblems += 'RabbitMQ user not taken from .env' }
    if ($rabbitText -notmatch 'RABBITMQ_DEFAULT_PASS:\s*\$\{RABBITMQ_DEFAULT_PASSWORD') { $composeProblems += 'RabbitMQ password not taken from .env' }
    if ($rabbitText -notmatch '(?m)^\s*rota-rabbitdata:') { $composeProblems += 'named volume rota-rabbitdata missing' }
    if ($rabbitText -notmatch '(?m)^\s*healthcheck:') { $composeProblems += 'rabbitmq healthcheck missing' }
}
$exampleText = Get-FileText '.env.example'
foreach ($name in @('RABBITMQ_DEFAULT_USER', 'RABBITMQ_DEFAULT_PASSWORD')) {
    if ($exampleText -notmatch "(?m)^$name=\S") { $composeProblems += ".env.example has no $name" }
}
$upText = Get-FileText 'scripts\dev-up.ps1'
foreach ($needle in @('mongodb\.yml', 'rabbitmq\.yml', "'mongodb'", "'rabbitmq'", "'jobs'")) {
    if ($upText -notmatch $needle) { $composeProblems += "dev-up.ps1 lacks $needle" }
}
$downText = Get-FileText 'scripts\dev-down.ps1'
if ($downText) {
    $downCode = ($downText -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' -and $_ -notmatch '^\s*\.' }) -join "`n"
    if ($downCode -match 'compose[^\n]*\bdown\b\s+(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (down)' }
    if ($downCode -match 'compose[^\n]*\brm\b[^\n]*\s(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (rm)' }
    foreach ($needle in @('mongodb\.yml', 'rabbitmq\.yml', "'mongodb'", "'rabbitmq'", "'jobs'")) {
        if ($downCode -notmatch $needle) { $composeProblems += "dev-down.ps1 lacks $needle" }
    }
}
if ($composeProblems.Count -gt 0) { Add-Result -Name 'compose' -Status FAIL -Detail ($composeProblems -join '; ') }
else { Add-Result -Name 'compose' -Status OK -Detail 'loopback 27017 / 5672 / 15672, named volumes, healthchecks, .env credentials, no -v' }

$versionProblems = @()
if (-not $mongoTag) { $versionProblems += 'VERSIONS.md has no `mongo` (Docker image) row' }
if (-not $rabbitTag) { $versionProblems += 'VERSIONS.md has no `rabbitmq` (Docker image) row' }
if (-not $springRabbit) { $versionProblems += 'VERSIONS.md has no spring-rabbit row' }
$jobsTest = Get-FileText 'bootstrap\src\test\java\dev\rota\bootstrap\JobsApiTest.java'
foreach ($image in @("mongo:$mongoTag", "rabbitmq:$rabbitTag")) {
    if ($jobsTest -notmatch "`"$([regex]::Escape($image))`"") { $versionProblems += "JobsApiTest does not use $image" }
}
$jobsPom = Get-FileText 'jobs\pom.xml'
if ($jobsPom -notmatch "(?s)<artifactId>spring-rabbit</artifactId>\s*<version>$([regex]::Escape([string]$springRabbit))</version>") { $versionProblems += "jobs/pom.xml spring-rabbit is not $springRabbit" }
if ($versionProblems.Count -gt 0) { Add-Result -Name 'versions' -Status FAIL -Detail ($versionProblems -join '; ') }
else { Add-Result -Name 'versions' -Status OK -Detail "mongo:$mongoTag, rabbitmq:$rabbitTag, spring-rabbit $springRabbit (VERSIONS.md)" }

# --- Jobs semantics (static) ---
$jobsProblems = @()
$queueText = Get-FileText 'jobs\src\main\java\dev\rota\jobs\JobQueue.java'
if ($queueText -notmatch '"rota\.jobs"' -or $queueText -notmatch '"rota\.jobs\.dlq"') { $jobsProblems += 'queues are not rota.jobs / rota.jobs.dlq' }
if ($queueText -notmatch 'deadLetterRoutingKey\(DEAD_LETTER_QUEUE\)') { $jobsProblems += 'rota.jobs does not dead-letter to rota.jobs.dlq' }
$jobsProps = Get-FileText 'bootstrap\src\main\resources\application-jobs.properties'
if ($jobsProps -notmatch '(?m)^rota\.jobs\.max-attempts=3\s*$') { $jobsProblems += 'max attempts is not 3' }
$storeText = Get-FileText 'jobs\src\main\java\dev\rota\jobs\JobStore.java'
if ($storeText -notmatch 'findOneAndUpdate' -or $storeText -notmatch 'eq\("status", QUEUED\)') { $jobsProblems += 'no atomic QUEUED claim (idempotent consumer)' }
$processorText = Get-FileText 'jobs\src\main\java\dev\rota\jobs\JobProcessor.java'
if ($processorText -notmatch 'AmqpRejectAndDontRequeueException') { $jobsProblems += 'last attempt does not reject without requeue (DLQ)' }
if ($jobsProblems.Count -gt 0) { Add-Result -Name 'jobs' -Status FAIL -Detail ($jobsProblems -join '; ') }
else { Add-Result -Name 'jobs' -Status OK -Detail 'rota.jobs -> rota.jobs.dlq, 3 attempts, atomic claim' }

# --- Profile gating (static) ---
$profileProblems = @()
$jobsConfig = Get-FileText 'jobs\src\main\java\dev\rota\jobs\JobsConfiguration.java'
if ($jobsConfig -notmatch '@Profile\("jobs"\)\s*\r?\npublic class JobsConfiguration') { $profileProblems += 'JobsConfiguration is not @Profile("jobs")' }
$controller = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\JobsController.java'
if ($controller -notmatch '@Profile\("jobs"\)') { $profileProblems += 'JobsController is not @Profile("jobs")' }
foreach ($mapping in @('"/api/jobs"', '"/solve"', '"/repair"', '"/dlq"', '"/\{id\}"')) {
    if ($controller -notmatch $mapping) { $profileProblems += "JobsController mapping $mapping missing" }
}
$rotaConfig = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\RotaConfiguration.java'
if ($rotaConfig -notmatch 'JobsConfiguration\.class') { $profileProblems += 'RotaConfiguration does not import JobsConfiguration' }
if ($jobsPom -match 'spring-boot-starter-(amqp|data-mongodb|mongodb)') { $profileProblems += 'jobs/pom.xml pulls a Boot starter (auto-configuration outside the profile)' }
if ($profileProblems.Count -gt 0) { Add-Result -Name 'profile' -Status FAIL -Detail ($profileProblems -join '; ') }
else { Add-Result -Name 'profile' -Status OK -Detail 'jobs side only under profile jobs; no Boot starters' }

# --- Contract (static) ---
$contractProblems = @()
$contract = Get-FileText 'docs\contracts\openapi\rota.yaml'
foreach ($path in @('/api/jobs/solve', '/api/jobs/repair', '/api/jobs/\{id\}', '/api/jobs/dlq')) {
    if ($contract -notmatch "(?m)^\s*${path}:") { $contractProblems += "rota.yaml has no $path" }
}
foreach ($schema in @('JobAccepted', 'Job', 'DeadLetterQueue')) {
    if ($contract -notmatch "(?m)^\s{4}${schema}:") { $contractProblems += "rota.yaml has no schema $schema" }
}
if ($contract -notmatch 'job_not_found') { $contractProblems += 'rota.yaml Error has no job_not_found' }
if ($contractProblems.Count -gt 0) { Add-Result -Name 'contract' -Status FAIL -Detail ($contractProblems -join '; ') }
else { Add-Result -Name 'contract' -Status OK -Detail 'job endpoints and schemas' }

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
    if ($esTag) { $env:ELASTICSEARCH_TAG = $esTag }
    $files = @('postgres.yml', 'kafka.yml', 'connect.yml', 'redis.yml', 'elasticsearch.yml', 'mongodb.yml', 'rabbitmq.yml') |
        ForEach-Object { '-f'; (Join-Path $composeDir $_) }
    & docker compose --env-file $envExample @files config --quiet | Out-Host
    $configExit = $LASTEXITCODE
    if ($configExit -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (all seven files)' }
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
    @{ Name = 'jobtests'; Detail = 'tests 1-4: dossier stored, duplicate no-op, 3 attempts -> DLQ, GET status + result'; Checks = @(
            @{ M = 'bootstrap'; P = '*JobsApiTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged (no jobs beans); synchronous API green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'domain/application pure; adapter modules isolated'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'persistence'; P = '*PersistenceArchitectureTest*.txt' },
            @{ M = 'messaging'; P = '*MessagingArchitectureTest*.txt' },
            @{ M = 'projection'; P = '*ProjectionArchitectureTest*.txt' },
            @{ M = 'search'; P = '*SearchArchitectureTest*.txt' },
            @{ M = 'jobs'; P = '*JobsArchitectureTest*.txt' }) }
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
            'org.springframework.amqp', 'com.rabbitmq')) {
        if ($text -notmatch [regex]::Escape($package)) { $archProblems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
if ($archProblems.Count -gt 0) { Add-Result -Name 'archrules' -Status FAIL -Detail ($archProblems -join '; ') }
else { Add-Result -Name 'archrules' -Status OK -Detail 'Spring, Timefold, JPA, Kafka, Redis, Elasticsearch, MongoDB, RabbitMQ rules present' }

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')

Write-Host ''
Write-Host ("P14 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P14 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P14 verify passed.' -ForegroundColor Green
exit 0
