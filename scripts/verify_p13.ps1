#requires -Version 7.0
<#
.SYNOPSIS
  Rota P13 verifier: Elasticsearch search projection (elasticsearch compose file, search module,
  search/reindex endpoints + contract, Testcontainers Postgres + Kafka + Elasticsearch tests, ArchUnit).

.DESCRIPTION
  Needs Docker running: the Testcontainers tests start throwaway postgres, apache/kafka and
  elasticsearch containers (the first run pulls the elasticsearch image). This script never starts,
  stops or deletes the compose stack and never touches any rota-* volume.

  The Elasticsearch image tag lives only in VERSIONS.md (row `elasticsearch` (Docker image));
  elasticsearch.yml takes it from ELASTICSEARCH_TAG (set by dev-up.ps1 and here) and SearchApiTest
  reads VERSIONS.md at run time. Without that row the versions check fails (QUESTIONS.md P13 X1).

  Dot-sources scripts/env.ps1, then checks:
    layout      search module registered (before bootstrap); classes, endpoints, properties, tests;
                no Elasticsearch in domain/application poms
    compose     elasticsearch.yml: no "version:" key; image tag from ELASTICSEARCH_TAG; single node;
                security off with a DEV-ONLY warning; 127.0.0.1:9200:9200; ES_JAVA_OPTS -Xms512m -Xmx1g;
                named volume rota-esdata; healthcheck. dev-up/dev-down handle -Stack elasticsearch; no -v
    versions    VERSIONS.md has the elasticsearch row; dev-up and SearchApiTest read it; postgres and
                apache/kafka test constants match VERSIONS.md
    search      own consumer group rota-search; index rota-rosters; document id = roster id
    profile     search wiring only under Spring profile "search"
    contract    rota.yaml documents /api/search/rosters, /api/search/reindex and their schemas
    docker      docker info
    config      docker compose config --quiet for all five compose files (.env.example)
    build       scripts/build.ps1
    test        scripts/test.ps1 (all modules, including Testcontainers tests)
    searchtests bootstrap SearchApiTest (tests 1-4) + search SearchQueryTest
    wiring      default profile unchanged; events/projection API tests still green
    archunit    domain/application: no Spring, Timefold, JPA, Kafka, Redis, Elasticsearch; adapters isolated
    archrules   those rules exist in the domain/application ArchUnit sources

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p13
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

Write-Host 'Rota P13 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running; the first run pulls the elasticsearch image for Testcontainers.' -ForegroundColor Yellow
Write-Host ''

# --- Layout ---
$layoutProblems = @()
$rootPom = Get-FileText 'pom.xml'
if ($rootPom -notmatch '<module>search</module>') { $layoutProblems += 'root pom missing <module>search</module>' }
if ($rootPom -match '(?s)<module>bootstrap</module>.*<module>search</module>') { $layoutProblems += 'search must be listed before bootstrap' }
foreach ($file in @('search\pom.xml',
        'platform\compose\elasticsearch.yml',
        'search\src\main\java\dev\rota\search\SearchConfiguration.java',
        'search\src\main\java\dev\rota\search\SearchIndex.java',
        'search\src\main\java\dev\rota\search\RosterSearch.java',
        'search\src\main\java\dev\rota\search\SearchListener.java',
        'search\src\test\java\dev\rota\search\SearchQueryTest.java',
        'search\src\test\java\dev\rota\search\SearchArchitectureTest.java',
        'bootstrap\src\main\java\dev\rota\bootstrap\SearchController.java',
        'bootstrap\src\main\resources\application-search.properties',
        'bootstrap\src\test\java\dev\rota\bootstrap\SearchApiTest.java')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $layoutProblems += "$($file -replace '\\', '/') missing" }
}
foreach ($pure in @('domain', 'application')) {
    if ((Get-FileText "$pure\pom.xml") -match 'elasticsearch|co\.elastic') { $layoutProblems += "$pure/pom.xml references Elasticsearch" }
}
if ($layoutProblems.Count -gt 0) { Add-Result -Name 'layout' -Status FAIL -Detail ($layoutProblems -join '; ') }
else { Add-Result -Name 'layout' -Status OK -Detail 'search module, elasticsearch.yml, endpoints, tests' }

# --- Compose (static) ---
$composeProblems = @()
$esRaw = Get-FileText 'platform\compose\elasticsearch.yml'
$esText = Get-CodeText $esRaw
if ($null -eq $esText) { $composeProblems += 'elasticsearch.yml missing' }
else {
    if ($esText -match '(?m)^version\s*:') { $composeProblems += 'elasticsearch.yml has a top-level "version:" key' }
    if ($esText -notmatch '(?m)^\s*image:\s*elasticsearch:\$\{ELASTICSEARCH_TAG') { $composeProblems += 'image tag is not taken from ELASTICSEARCH_TAG (VERSIONS.md)' }
    if ($esText -notmatch 'discovery\.type:\s*single-node') { $composeProblems += 'not single-node' }
    if ($esText -notmatch 'xpack\.security\.enabled:\s*"false"') { $composeProblems += 'xpack.security.enabled is not "false"' }
    if ($esRaw -notmatch 'DEV ONLY') { $composeProblems += 'dev-only warning comment missing' }
    if ($esText -notmatch '127\.0\.0\.1:9200:9200') { $composeProblems += 'port is not 127.0.0.1:9200:9200 (loopback only)' }
    if ($esText -notmatch 'ES_JAVA_OPTS:\s*"-Xms512m -Xmx1g"') { $composeProblems += 'ES_JAVA_OPTS is not "-Xms512m -Xmx1g"' }
    if ($esText -notmatch '(?m)^\s*rota-esdata:') { $composeProblems += 'named volume rota-esdata missing' }
    if ($esText -notmatch '(?m)^\s*healthcheck:') { $composeProblems += 'healthcheck missing' }
}
$upText = Get-FileText 'scripts\dev-up.ps1'
if ($upText -notmatch 'elasticsearch\.yml' -or $upText -notmatch "'elasticsearch'") { $composeProblems += 'dev-up.ps1 does not handle -Stack elasticsearch' }
$downText = Get-FileText 'scripts\dev-down.ps1'
if ($downText) {
    $downCode = ($downText -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' -and $_ -notmatch '^\s*\.' }) -join "`n"
    if ($downCode -match 'compose[^\n]*\bdown\b\s+(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (down)' }
    if ($downCode -match 'compose[^\n]*\brm\b[^\n]*\s(-v\b|--volumes)') { $composeProblems += 'dev-down.ps1 removes volumes (rm)' }
    if ($downCode -notmatch 'elasticsearch\.yml' -or $downCode -notmatch "'elasticsearch'") { $composeProblems += 'dev-down.ps1 does not handle -Stack elasticsearch' }
}
if ($composeProblems.Count -gt 0) { Add-Result -Name 'compose' -Status FAIL -Detail ($composeProblems -join '; ') }
else { Add-Result -Name 'compose' -Status OK -Detail 'single node, security off (dev only), 127.0.0.1:9200, rota-esdata, healthcheck, no -v' }

# --- Versions ---
$esTag = Get-VersionsValue '^\|\s*`elasticsearch`[^|]*\|\s*([^|\s]+)\s*\|'
$postgresTag = Get-VersionsValue '^\|\s*`postgres`[^|]*\|\s*([^|\s]+)\s*\|'
$kafkaTag = Get-VersionsValue '^\|\s*`apache/kafka`[^|]*\|\s*([^|\s]+)\s*\|'
$versionProblems = @()
if (-not $esTag) { $versionProblems += 'VERSIONS.md has no `elasticsearch` (Docker image) row: resolve the tag and add it (QUESTIONS.md P13 X1)' }
if ($upText -notmatch 'VERSIONS\.md' -or $upText -notmatch 'ELASTICSEARCH_TAG') { $versionProblems += 'dev-up.ps1 does not pass the VERSIONS.md tag as ELASTICSEARCH_TAG' }
$searchTest = Get-FileText 'bootstrap\src\test\java\dev\rota\bootstrap\SearchApiTest.java'
if ($null -eq $searchTest) { $versionProblems += 'SearchApiTest.java missing' }
else {
    if ($searchTest -notmatch 'versionsTag\("elasticsearch"\)') { $versionProblems += 'SearchApiTest does not read the elasticsearch tag from VERSIONS.md' }
    foreach ($image in @("postgres:$postgresTag", "apache/kafka:$kafkaTag")) {
        if ($searchTest -notmatch "`"$([regex]::Escape($image))`"") { $versionProblems += "SearchApiTest does not use $image" }
    }
}
if ($versionProblems.Count -gt 0) { Add-Result -Name 'versions' -Status FAIL -Detail ($versionProblems -join '; ') }
else { Add-Result -Name 'versions' -Status OK -Detail "elasticsearch:$esTag (VERSIONS.md), postgres:$postgresTag, apache/kafka:$kafkaTag" }

# --- Search semantics (static) ---
$searchProblems = @()
$searchConfig = Get-FileText 'search\src\main\java\dev\rota\search\SearchConfiguration.java'
if ($searchConfig -notmatch 'rota\.search\.group-id:rota-search\}') { $searchProblems += 'default consumer group is not rota-search' }
$searchProps = Get-FileText 'bootstrap\src\main\resources\application-search.properties'
if ($searchProps -notmatch '(?m)^rota\.search\.group-id=rota-search\s*$') { $searchProblems += 'application-search.properties group id is not rota-search' }
$indexText = Get-FileText 'search\src\main\java\dev\rota\search\SearchIndex.java'
if ($indexText -notmatch '"rota-rosters"') { $searchProblems += 'index is not rota-rosters' }
if ($indexText -notmatch '/_doc/') { $searchProblems += 'documents are not written by id (PUT _doc/<id>)' }
$rosterSearch = Get-FileText 'search\src\main\java\dev\rota\search\RosterSearch.java'
if ($rosterSearch -notmatch 'index\.put\(rosterId,') { $searchProblems += 'document id is not the roster id' }
if ($searchProblems.Count -gt 0) { Add-Result -Name 'search' -Status FAIL -Detail ($searchProblems -join '; ') }
else { Add-Result -Name 'search' -Status OK -Detail 'own group rota-search; index rota-rosters; document id = roster id' }

# --- Profile gating (static) ---
$profileProblems = @()
if ($searchConfig -notmatch '@Profile\("search"\)\s*\r?\npublic class SearchConfiguration') { $profileProblems += 'SearchConfiguration is not @Profile("search")' }
$controller = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\SearchController.java'
if ($controller -notmatch '@Profile\("search"\)') { $profileProblems += 'SearchController is not @Profile("search")' }
if ($controller -notmatch '"/api/search"' -or $controller -notmatch '"/rosters"' -or $controller -notmatch '"/reindex"') { $profileProblems += 'SearchController mappings missing' }
$rotaConfig = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\RotaConfiguration.java'
if ($rotaConfig -notmatch 'SearchConfiguration\.class') { $profileProblems += 'RotaConfiguration does not import SearchConfiguration' }
if ($profileProblems.Count -gt 0) { Add-Result -Name 'profile' -Status FAIL -Detail ($profileProblems -join '; ') }
else { Add-Result -Name 'profile' -Status OK -Detail 'search side only under profile search' }

# --- Contract (static) ---
$contractProblems = @()
$contract = Get-FileText 'docs\contracts\openapi\rota.yaml'
if ($contract -notmatch '(?m)^\s*/api/search/rosters:') { $contractProblems += 'rota.yaml has no /api/search/rosters' }
if ($contract -notmatch '(?m)^\s*/api/search/reindex:') { $contractProblems += 'rota.yaml has no /api/search/reindex' }
foreach ($name in @('q', 'employeeId', 'from', 'to')) {
    if ($contract -notmatch "(?m)^\s*- name: $name\s*$") { $contractProblems += "rota.yaml has no query parameter $name" }
}
foreach ($schema in @('SearchResult', 'SearchRoster', 'ReindexResult')) {
    if ($contract -notmatch "(?m)^\s*${schema}:") { $contractProblems += "rota.yaml has no schema $schema" }
}
if ($contract -notmatch 'invalid_parameter') { $contractProblems += 'rota.yaml Error has no invalid_parameter' }
if ($contractProblems.Count -gt 0) { Add-Result -Name 'contract' -Status FAIL -Detail ($contractProblems -join '; ') }
else { Add-Result -Name 'contract' -Status OK -Detail 'search + reindex endpoints and schemas' }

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
    & docker compose --env-file $envExample -f (Join-Path $composeDir 'postgres.yml') -f (Join-Path $composeDir 'kafka.yml') `
        -f (Join-Path $composeDir 'connect.yml') -f (Join-Path $composeDir 'redis.yml') `
        -f (Join-Path $composeDir 'elasticsearch.yml') config --quiet | Out-Host
    $configExit = $LASTEXITCODE
    if ($configExit -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (all five files)' }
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
    @{ Name = 'searchtests'; Detail = 'tests 1-4: indexed, duplicate = one doc, employee+range search, reindex'; Checks = @(
            @{ M = 'bootstrap'; P = '*SearchApiTest*.txt' },
            @{ M = 'search'; P = '*SearchQueryTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged; events/projection API tests green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*EventsProfileApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*ProjectionApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'domain/application pure; persistence, messaging, projection, search isolated'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'persistence'; P = '*PersistenceArchitectureTest*.txt' },
            @{ M = 'messaging'; P = '*MessagingArchitectureTest*.txt' },
            @{ M = 'projection'; P = '*ProjectionArchitectureTest*.txt' },
            @{ M = 'search'; P = '*SearchArchitectureTest*.txt' }) }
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
            'org.springframework.data.redis', 'co.elastic', 'org.elasticsearch')) {
        if ($text -notmatch [regex]::Escape($package)) { $archProblems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
if ($archProblems.Count -gt 0) { Add-Result -Name 'archrules' -Status FAIL -Detail ($archProblems -join '; ') }
else { Add-Result -Name 'archrules' -Status OK -Detail 'Spring, Timefold, JPA, Kafka, Redis, Elasticsearch rules present' }

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')

Write-Host ''
Write-Host ("P13 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P13 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P13 verify passed.' -ForegroundColor Green
exit 0
