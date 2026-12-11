#requires -Version 7.0
<#
.SYNOPSIS
  Rota P23 verifier: local S3 artifact export (profile aws) + web GraphQL mode (BFF), ADR 0010 / ADR 0011.

.DESCRIPTION
  Needs Docker running (AwsArtifactApiTest starts a throwaway MinIO-compatible server - since P24 the default
  local S3, no account and no token; the full test run includes the earlier Testcontainers tests),
  node/npm/npx, and network for the first npm ci / Chromium download. LocalStack is optional
  (LocalStackArtifactApiTest runs only with ROTA_LOCALSTACK_TESTS=true) and not needed here.
  Never starts, stops or deletes the compose stack and never touches any rota-* volume. No real AWS.

  Dot-sources scripts/env.ps1, then checks:
    layout     aws module before bootstrap; port, use cases, adapter, controller, properties, tests,
               compose file, web/lib/graphql.ts, GraphQL Playwright config + spec, ADR 0010
    pins       VERSIONS.md: MinIO fork tag in minio.yml and AwsArtifactApiTest; localstack tag in
               localstack.yml and LocalStackArtifactApiTest; AWS SDK BOM imported in the root pom only
    noaws      local S3 only: endpoint override + path style; default endpoint MinIO 127.0.0.1:9000; AWS
               domains refused; LocalStack only behind profile localstack / ROTA_LOCALSTACK_TESTS; no token
               anywhere on the default path (tests, CI); no AWS SDK in domain/application poms
    compose    minio.yml (9000/9001, volume, healthcheck) and localstack.yml: no "version:" key; docker
               compose config parses them (and the whole project as dev-up passes it)
    contract   rota.yaml: exportRoster, downloadArtifact, artifact_not_found, artifact_store_unavailable
    web        NEXT_PUBLIC_API_MODE (default rest), lib/graphql.ts on native fetch, no new npm dependency;
               REST Playwright files unchanged in shape (tests/demo.spec.ts still the only REST spec)
    docker     docker info
    build      scripts/build.ps1
    test       scripts/test.ps1 (all modules)
    s3tests    tests 1-3: AwsArtifactApiTest on MinIO (export + presigned bytes, 404s), AwsArtifactStoreDownTest (503,
               roster kept), ArtifactUseCasesTest, AwsEndpointGuardTest
    wiring     default profile unchanged (DefaultProfileWiringTest incl. no AWS beans; RosterApiTest)
    archunit   test 5: domain/application without AWS SDK; aws adapter isolated
    archrules  those rules exist in the domain/application ArchUnit sources
    e2e-gql    test 4: npm ci (web, e2e), Chromium, ports 8091/3010 free, then
               npx playwright test -c playwright.graphql.config.ts (API profile bff + web GraphQL mode)

  P08 (REST browser E2E) is verified by its own script: verify p08.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p23
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$webDir = Join-Path $repoRoot 'web'
$e2eDir = Join-Path $repoRoot 'e2e'
$script:Results = [System.Collections.Generic.List[object]]::new()

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-10} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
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

# *.cmd on Windows avoids npm.ps1/npx.ps1 and the execution policy.
$npm = if ($IsWindows) { 'npm.cmd' } else { 'npm' }
$npx = if ($IsWindows) { 'npx.cmd' } else { 'npx' }

function Invoke-In {
    param([Parameter(Mandatory)][string]$Directory, [Parameter(Mandatory)][string]$Tool, [Parameter(Mandatory)][string[]]$Arguments)
    Push-Location $Directory
    try {
        & $Tool @Arguments | Out-Host
        return $LASTEXITCODE
    }
    finally {
        Pop-Location
    }
}

function Test-PortInUse {
    param([Parameter(Mandatory)][int]$Port)
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $connect = $client.ConnectAsync('127.0.0.1', $Port)
        return $connect.Wait(500) -and $client.Connected
    }
    catch { return $false }
    finally { $client.Dispose() }
}

Write-Host 'Rota P23 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker (MinIO in Testcontainers; no LocalStack, no token) and, on the first run, network for npm ci and Chromium.' -ForegroundColor Yellow
Write-Host ''

$app = 'application/src/main/java/dev/rota/application'
$aws = 'aws/src/main/java/dev/rota/aws'
$boot = 'bootstrap/src/main/java/dev/rota/bootstrap'
$bootTest = 'bootstrap/src/test/java/dev/rota/bootstrap'

# --- layout ---
$problems = @()
$rootPom = Get-FileText 'pom.xml'
if ($rootPom -notmatch '<module>aws</module>') { $problems += 'root pom missing <module>aws</module>' }
elseif ($rootPom -match '(?s)<module>bootstrap</module>.*<module>aws</module>') { $problems += 'aws must be listed before bootstrap' }
foreach ($file in @("$app/ArtifactStore.java", "$app/ArtifactStoreException.java", "$app/ArtifactNotFoundException.java",
        "$app/RosterArtifact.java", "$app/ExportRoster.java", "$app/DownloadArtifact.java",
        'application/src/test/java/dev/rota/application/ArtifactUseCasesTest.java',
        'aws/pom.xml', "$aws/AwsConfiguration.java", "$aws/S3ArtifactStore.java",
        'aws/src/test/java/dev/rota/aws/AwsEndpointGuardTest.java', 'aws/src/test/java/dev/rota/aws/AwsArchitectureTest.java',
        "$boot/ArtifactController.java", 'bootstrap/src/main/resources/application-aws.properties',
        "$bootTest/AwsArtifactApiTest.java", "$bootTest/AwsArtifactStoreDownTest.java",
        "$bootTest/AbstractS3ArtifactApiTest.java", "$bootTest/LocalStackArtifactApiTest.java",
        'bootstrap/src/main/resources/application-localstack.properties', 'platform/compose/minio.yml',
        'docs/adr/0011-minio-default-s3-no-account.md', 'platform/compose/localstack.yml', 'web/lib/graphql.ts', 'e2e/playwright.graphql.config.ts',
        'e2e/tests-graphql/graphql.spec.ts', 'docs/adr/0010-localstack-only-and-web-dual-api-mode.md')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing" }
    elseif ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}
if ((Get-FileText 'bootstrap/pom.xml') -notmatch '<artifactId>rota-aws</artifactId>') { $problems += 'bootstrap/pom.xml lacks rota-aws' }
if ((Get-FileText "$boot/RotaConfiguration.java") -notmatch 'AwsConfiguration\.class') { $problems += 'RotaConfiguration does not import AwsConfiguration' }
Add-Check 'layout' $problems 'aws module before bootstrap; ArtifactStore port + use cases; S3 adapter; endpoints; compose; web GraphQL mode; GraphQL E2E; ADR 0010'

# --- pins ---
$problems = @()
$lsTag = Get-VersionsValue 'localstack/localstack'
$minioTag = Get-VersionsValue 'pgsty/silo'
$awsBom = Get-VersionsValue 'software.amazon.awssdk:bom'
if (-not $lsTag -or -not $awsBom -or -not $minioTag) { $problems += "VERSIONS.md lacks a row (localstack '$lsTag', pgsty/silo '$minioTag', awssdk bom '$awsBom')" }
else {
    if ((Get-FileText 'platform/compose/minio.yml') -notmatch "(?m)^\s*image:\s*pgsty/silo:$([regex]::Escape($minioTag))\s*$") { $problems += "minio.yml image is not pgsty/silo:$minioTag" }
    if ((Get-FileText "$bootTest/AwsArtifactApiTest.java") -notmatch [regex]::Escape("`"pgsty/silo:$minioTag`"")) { $problems += "AwsArtifactApiTest image is not pgsty/silo:$minioTag" }
    if ((Get-FileText 'platform/compose/localstack.yml') -notmatch "(?m)^\s*image:\s*localstack/localstack:$([regex]::Escape($lsTag))\s*$") { $problems += "localstack.yml image is not localstack/localstack:$lsTag" }
    if ((Get-FileText "$bootTest/LocalStackArtifactApiTest.java") -notmatch [regex]::Escape("`"localstack/localstack:$lsTag`"")) { $problems += "LocalStackArtifactApiTest image is not localstack/localstack:$lsTag" }
    if ($rootPom -notmatch "(?s)<groupId>software\.amazon\.awssdk</groupId>\s*<artifactId>bom</artifactId>\s*<version>$([regex]::Escape($awsBom))</version>\s*<type>pom</type>\s*<scope>import</scope>") { $problems += "root pom does not import software.amazon.awssdk:bom $awsBom" }
    foreach ($pom in @('aws/pom.xml', 'bootstrap/pom.xml')) {
        if ((Get-FileText $pom) -match '(?s)<groupId>software\.amazon\.awssdk</groupId>\s*<artifactId>[\w-]+</artifactId>\s*<version>') { $problems += "$pom sets an AWS SDK version (BOM only)" }
    }
}
Add-Check 'pins' $problems "pgsty/silo:$minioTag (default); localstack/localstack:$lsTag (optional); software.amazon.awssdk:bom $awsBom"

# --- local S3 only (MinIO default, LocalStack optional, no token on the default path) ---
$problems = @()
$awsConfig = Get-FileText "$aws/AwsConfiguration.java"
foreach ($needle in @('@Profile("aws")', '.endpointOverride(localEndpoint(endpoint))', '.forcePathStyle(true)', 'pathStyleAccessEnabled(true)',
        'StaticCredentialsProvider.create(AwsBasicCredentials.create(', 'amazonaws.com')) {
    if (-not $awsConfig.Contains($needle)) { $problems += "AwsConfiguration lacks $needle" }
}
$awsProps = Get-FileText 'bootstrap/src/main/resources/application-aws.properties'
if ($awsProps -notmatch '(?m)^rota\.aws\.endpoint=http://127\.0\.0\.1:9000\s*$') { $problems += 'application-aws.properties endpoint is not MinIO http://127.0.0.1:9000' }
if ((Get-FileText 'bootstrap/src/main/resources/application-localstack.properties') -notmatch '(?m)^rota\.aws\.endpoint=http://127\.0\.0\.1:4566\s*$') { $problems += 'application-localstack.properties does not point at LocalStack 4566' }
if (-not $awsConfig.Contains('@Value("${rota.aws.endpoint:http://127.0.0.1:9000}")')) { $problems += 'AwsConfiguration default endpoint is not MinIO 9000' }
foreach ($file in @("$bootTest/AwsArtifactApiTest.java", "$bootTest/AbstractS3ArtifactApiTest.java", "$bootTest/AwsArtifactStoreDownTest.java")) {
    # Same pattern and files as verify_p24 "noaccount" (P25 harmonization): the opt-in flag counts too.
    if ((Get-FileText $file) -match 'LOCALSTACK_AUTH_TOKEN|ROTA_LOCALSTACK_TESTS|localstack/localstack') { $problems += "$file depends on LocalStack (the default path must need no token)" }
}
if ((Get-FileText "$bootTest/LocalStackArtifactApiTest.java") -notmatch '@EnabledIfEnvironmentVariable\(named = "ROTA_LOCALSTACK_TESTS", matches = "true"\)') { $problems += 'LocalStackArtifactApiTest is not behind ROTA_LOCALSTACK_TESTS=true' }
if ((Get-FileText '.github/workflows/ci.yml') -match 'LOCALSTACK_AUTH_TOKEN|ROTA_LOCALSTACK_TESTS|localstack/localstack') { $problems += 'ci.yml uses the LocalStack token or tests (CI must need no account)' }
if ((Get-FileText '.env.example') -notmatch '(?m)^LOCALSTACK_AUTH_TOKEN=\s*$') { $problems += '.env.example: LOCALSTACK_AUTH_TOKEN must stay an empty, optional key' }
foreach ($file in @('bootstrap/src/main/resources/application-aws.properties', 'bootstrap/src/main/resources/application-localstack.properties', 'bootstrap/src/main/resources/application.properties', 'platform/compose/localstack.yml', 'platform/compose/minio.yml')) {
    if ((Get-FileText $file) -match '(?im)^[^#\r\n]*amazonaws\.com') { $problems += "$file names an amazonaws.com endpoint" }
}
if ((Get-FileText 'bootstrap/src/main/resources/application.properties') -match '(?m)^\s*rota\.aws\.') { $problems += 'application.properties configures rota.aws.* (default profile must stay unchanged)' }
foreach ($pure in @('domain', 'application')) {
    if ((Get-FileText "$pure/pom.xml") -match '(?i)awssdk|amazonaws') { $problems += "$pure/pom.xml references the AWS SDK" }
}
if ((Get-FileText "$boot/ArtifactController.java") -notmatch '@Profile\("aws"\)') { $problems += 'ArtifactController is not @Profile("aws")' }
Add-Check 'noaws' $problems 'MinIO default (no token), LocalStack optional; endpoint override + path style; AWS domains refused; profile aws only'

# --- compose ---
$problems = @()
$minioText = Get-FileText 'platform/compose/minio.yml'
if ($minioText -match '(?m)^version\s*:') { $problems += 'minio.yml has a "version:" key' }
foreach ($pattern in @('(?m)^\s*-\s*"127\.0\.0\.1:9000:9000"\s*$', '(?m)^\s*-\s*"127\.0\.0\.1:9001:9001"\s*$', '(?m)^\s*-\s*rota-miniodata:/data\s*$',
        '(?m)^\s*healthcheck:', '(?m)^\s*name:\s*rota-miniodata\s*$', '(?m)^\s*MINIO_ROOT_USER:\s*\$\{MINIO_ROOT_USER', '(?m)^\s*MINIO_ROOT_PASSWORD:\s*\$\{MINIO_ROOT_PASSWORD')) {
    if ($minioText -notmatch $pattern) { $problems += "minio.yml does not match $pattern" }
}
$composeText = Get-FileText 'platform/compose/localstack.yml'
if ($composeText -match '(?m)^version\s*:') { $problems += 'localstack.yml has a "version:" key' }
foreach ($pattern in @('(?m)^\s*SERVICES:\s*s3\s*$', '(?m)^\s*-\s*"127\.0\.0\.1:4566:4566"\s*$', '(?m)^\s*-\s*rota-localstackdata:/var/lib/localstack\s*$',
        '(?m)^\s*healthcheck:', '(?m)^\s*name:\s*rota-localstackdata\s*$')) {
    if ($composeText -notmatch $pattern) { $problems += "localstack.yml does not match $pattern" }
}
$up = Get-FileText 'scripts/dev-up.ps1'
$down = Get-FileText 'scripts/dev-down.ps1'
if ($up -notmatch 'localstack\.yml' -or $up -notmatch "'localstack'") { $problems += 'dev-up.ps1 does not handle -Stack localstack' }
if ($up -notmatch 'minio\.yml' -or $up -notmatch "'minio'") { $problems += 'dev-up.ps1 does not handle -Stack minio' }
if ($down -notmatch 'minio\.yml' -or $down -notmatch "'minio'") { $problems += 'dev-down.ps1 does not handle -Stack minio' }
if ($down -notmatch 'localstack\.yml' -or $down -notmatch "'localstack'") { $problems += 'dev-down.ps1 does not handle -Stack localstack' }
if ($down -match 'compose[^\n]*\b(down|rm)\b[^\n]*\s(-v\b|--volumes)') { $problems += 'dev-down.ps1 removes volumes' }
if (Get-Command docker -ErrorAction SilentlyContinue) {
    $composeDir = Join-Path $repoRoot 'platform/compose'
    $envFile = Join-Path $repoRoot '.env'
    if (-not (Test-Path $envFile -PathType Leaf)) { $envFile = Join-Path $repoRoot '.env.example' }
    foreach ($single in @('minio', 'localstack')) {
        & docker compose --env-file $envFile -f (Join-Path $composeDir "$single.yml") config --quiet
        if ($LASTEXITCODE -ne 0) { $problems += "docker compose config ($single.yml) exit $LASTEXITCODE" }
    }
    $all = @('postgres', 'kafka', 'connect', 'redis', 'elasticsearch', 'mongodb', 'rabbitmq', 'obs', 'obs2', 'quality', 'localstack', 'minio', 'vector') |
        ForEach-Object { @('-f', (Join-Path $composeDir "$_.yml")) }
    $previousTag = $env:ELASTICSEARCH_TAG
    $env:ELASTICSEARCH_TAG = Get-VersionsValue 'elasticsearch'
    try { & docker compose --env-file $envFile @all config --quiet }
    finally { $env:ELASTICSEARCH_TAG = $previousTag }
    if ($LASTEXITCODE -ne 0) { $problems += "docker compose config (project as dev-up passes it) exit $LASTEXITCODE" }
}
else { $problems += 'docker not on PATH (compose config skipped)' }
Add-Check 'compose' $problems 'minio.yml (default S3) + localstack.yml (optional): loopback ports, volumes, healthchecks; compose config OK; dev-up/dev-down -Stack minio|localstack'

# --- contract ---
$problems = @()
$openapi = Get-FileText 'docs/contracts/openapi/rota.yaml'
foreach ($needle in @('/api/rosters/{id}/export:', 'operationId: exportRoster', '/api/artifacts/{id}/download:', 'operationId: downloadArtifact',
        'artifact_not_found', 'artifact_store_unavailable', 'RosterArtifact:', 'ArtifactDownload:')) {
    if (-not $openapi.Contains($needle)) { $problems += "rota.yaml lacks $needle" }
}
$errors = Get-FileText "$boot/ErrorResponse.java"
foreach ($code in @('artifact_not_found', 'artifact_store_unavailable')) {
    if (-not $errors.Contains("`"$code`"")) { $problems += "ErrorResponse lacks $code" }
}
Add-Check 'contract' $problems 'rota.yaml: exportRoster, downloadArtifact, RosterArtifact, ArtifactDownload, two new error codes'

# --- web ---
$problems = @()
$api = Get-FileText 'web/lib/api.ts'
if (-not $api.Contains('process.env.NEXT_PUBLIC_API_MODE')) { $problems += 'web/lib/api.ts does not read NEXT_PUBLIC_API_MODE' }
if ($api -notmatch '=== "graphql" \? "graphql" : "rest"') { $problems += 'web/lib/api.ts: default mode is not rest' }
$gql = Get-FileText 'web/lib/graphql.ts'
foreach ($needle in @('await fetch(', '/graphql', 'mutation Solve(', 'mutation Repair(', 'query Roster(')) {
    if (-not $gql.Contains($needle)) { $problems += "web/lib/graphql.ts lacks $needle" }
}
if ($gql -match '(?m)^import .* from "(?!\./)') { $problems += 'web/lib/graphql.ts imports a package (native fetch only)' }
$webPkg = Get-FileText 'web/package.json' | ConvertFrom-Json
$deps = @($webPkg.dependencies.PSObject.Properties.Name) + @($webPkg.devDependencies.PSObject.Properties.Name)
$unexpected = @($deps | Where-Object { $_ -notin @('next', 'react', 'react-dom', '@types/node', '@types/react', 'typescript') })
if ($unexpected.Count -gt 0) { $problems += "web/package.json has new dependencies: $($unexpected -join ', ')" }
if ((Get-FileText 'web/app/roster-demo.tsx') -notmatch 'apiMode\(\) === "graphql"') { $problems += 'roster-demo.tsx does not switch on apiMode()' }
$restSpecs = @(Get-ChildItem (Join-Path $e2eDir 'tests') -File -Filter '*.spec.ts' -ErrorAction SilentlyContinue | ForEach-Object { $_.Name })
if (($restSpecs -join ',') -ne 'demo.spec.ts') { $problems += "e2e/tests should hold only demo.spec.ts, found: $($restSpecs -join ', ')" }
if ((Get-FileText 'e2e/playwright.config.ts') -match 'NEXT_PUBLIC_API_MODE|bff') { $problems += 'the REST playwright.config.ts changed to GraphQL' }
$gqlConfig = Get-FileText 'e2e/playwright.graphql.config.ts'
foreach ($needle in @('testDir: "./tests-graphql"', '--spring.profiles.active=bff', 'NEXT_PUBLIC_API_MODE: "graphql"')) {
    if (-not $gqlConfig.Contains($needle)) { $problems += "playwright.graphql.config.ts lacks $needle" }
}
Add-Check 'web' $problems 'NEXT_PUBLIC_API_MODE rest|graphql (default rest), native fetch, no new npm deps; REST E2E untouched'

# --- Docker ---
$dockerOk = $false
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Add-Result -Name 'docker' -Status FAIL -Detail 'docker not on PATH' }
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

# --- Test ---
if ($buildExit -eq 0 -and $dockerOk) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test (all modules)' }
    else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed or Docker not reachable)' }

# --- Reports ---
$reportGroups = @(
    @{ Name = 's3tests'; Detail = 'tests 1-3 on MinIO: export + presigned same bytes; 404s; S3 down -> 503, roster kept'; Checks = @(
            @{ M = 'bootstrap'; P = '*AwsArtifactApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*AwsArtifactStoreDownTest*.txt' },
            @{ M = 'application'; P = '*ArtifactUseCasesTest*.txt' },
            @{ M = 'aws'; P = '*AwsEndpointGuardTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged (no S3 client, store, use cases or endpoints); REST API green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'test 5: domain/application without AWS SDK; aws adapter isolated'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'aws'; P = '*AwsArchitectureTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    Add-Check $group.Name $problems $group.Detail
}

$problems = @()
foreach ($test in @('domain/src/test/java/dev/rota/domain/ArchitectureTest.java',
        'application/src/test/java/dev/rota/application/ApplicationArchitectureTest.java')) {
    $text = Get-FileText $test
    foreach ($package in @('"software.amazon.awssdk.."', '"dev.rota.aws.."')) {
        if (-not $text.Contains($package)) { $problems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
Add-Check 'archrules' $problems 'AWS SDK and aws module rules present in domain + application'

# --- GraphQL E2E (test 4) ---
$e2eBlocked = $buildExit -ne 0
$tools = @(@('node', $npm, $npx) | Where-Object { -not (Get-Command $_ -ErrorAction SilentlyContinue) })
if ($tools.Count -gt 0) { Add-Result -Name 'e2e-tools' -Status FAIL -Detail "not on PATH: $($tools -join ', ')"; $e2eBlocked = $true }
$busy = @(@(8091, 3010) | Where-Object { Test-PortInUse -Port $_ })
if ($busy.Count -gt 0) { Add-Result -Name 'e2e-ports' -Status FAIL -Detail "in use: $($busy -join ', '); stop what runs there"; $e2eBlocked = $true }
$steps = @(
    @{ Name = 'web-npm'; Detail = 'npm ci (web)'; Run = { Invoke-In -Directory $webDir -Tool $npm -Arguments @('ci', '--no-audit', '--no-fund') } },
    @{ Name = 'e2e-npm'; Detail = 'npm ci (e2e)'; Run = { Invoke-In -Directory $e2eDir -Tool $npm -Arguments @('ci', '--no-audit', '--no-fund') } },
    @{ Name = 'browser'; Detail = 'npx playwright install chromium'; Run = { Invoke-In -Directory $e2eDir -Tool $npx -Arguments @('playwright', 'install', 'chromium') } }
)
foreach ($step in $steps) {
    if ($e2eBlocked) { Add-Result -Name $step.Name -Status FAIL -Detail 'skipped (earlier check failed)'; continue }
    $exit = & $step.Run
    if ($exit -eq 0) { Add-Result -Name $step.Name -Status OK -Detail $step.Detail }
    else { Add-Result -Name $step.Name -Status FAIL -Detail "$($step.Detail) exit $exit"; $e2eBlocked = $true }
}
if ($e2eBlocked) { Add-Result -Name 'e2e-gql' -Status FAIL -Detail 'skipped (earlier check failed)' }
else {
    $previousCi = $env:CI
    $env:CI = '1'
    try { $e2eExit = Invoke-In -Directory $e2eDir -Tool $npx -Arguments @('playwright', 'test', '-c', 'playwright.graphql.config.ts') }
    finally { $env:CI = $previousCi }
    if ($e2eExit -eq 0) { Add-Result -Name 'e2e-gql' -Status OK -Detail 'test 4: GraphQL mode solve mini + sick repair (API profile bff, web NEXT_PUBLIC_API_MODE=graphql)' }
    else { Add-Result -Name 'e2e-gql' -Status FAIL -Detail "playwright (graphql) exit $e2eExit (traces in e2e/test-results/graphql)" }
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P23 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P23 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P23 verify passed.' -ForegroundColor Green
exit 0
