#requires -Version 7.0
<#
.SYNOPSIS
  Rota P24 verifier: MinIO as the default local S3 (no account, ADR 0011) + RAG foundation (pgvector, local
  ONNX embeddings, recall@5 gate; ADR 0012).

.DESCRIPTION
  Needs Docker running (Testcontainers: MinIO, pgvector, and the earlier tests) and network for the first model
  download. No LocalStack, no token, no external AI API, no API key. Never starts, stops or deletes the compose
  stack and never touches any rota-* volume.

  Dot-sources scripts/env.ps1, then checks:
    layout     knowledge module before bootstrap; ports, use cases, adapter, controller, properties, tests,
               compose files, fetch-model.ps1, fixtures/policies + eval.json, ADR 0011 + 0012
    pins       VERSIONS.md: pgsty/silo tag in minio.yml + AwsArtifactApiTest; pgvector tag in vector.yml +
               KnowledgeRagApiTest; spring-ai-bom imported in the root pom only; model rows with a SHA-256
    noaccount  default S3 path needs no LocalStack token (tests, CI); LocalStack only behind opt-in
    nokey      no external AI: no Spring AI starter, no OpenAI/Anthropic/Ollama/etc. module, no API key property
    compose    minio.yml (9000/9001) + vector.yml (5433): no "version:" key, loopback, volumes, healthchecks;
               docker compose config parses them and the whole project as dev-up passes it
    contract   rota.yaml: ingestKnowledge, searchKnowledge, KnowledgeHit
    eval       fixtures/policies: >= 10 documents; eval.json: k = 5, every expected id is a document
    model      scripts/fetch-model.ps1 (download or keep, SHA-256 verified)
    docker     docker info
    build      scripts/build.ps1
    test       scripts/test.ps1 (all modules)
    ragtests   tests 1-3: KnowledgeRagApiTest (ingest+search, no duplicate vectors, recall gate),
               KnowledgeUseCasesTest, PolicyFilesTest
    s3tests    AwsArtifactApiTest on MinIO (no token), AwsArtifactStoreDownTest
    recall     docs/eval/rag-recall.json written by this run: k = 5, recall >= 0.8 (gate fixed, never lowered)
    wiring     default profile unchanged (DefaultProfileWiringTest incl. no knowledge beans; RosterApiTest)
    archunit   test 4: domain/application without Spring AI; knowledge adapter isolated
    archrules  those rules exist in the domain/application ArchUnit sources

  Regression: verify p08 (REST E2E) and verify p23 (GraphQL E2E, S3 on MinIO) are separate scripts.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p24
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$script:Results = [System.Collections.Generic.List[object]]::new()
$recallGate = 0.8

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

Write-Host 'Rota P24 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker (MinIO + pgvector in Testcontainers) and, on the first run, network for the model download.' -ForegroundColor Yellow
Write-Host ''

$app = 'application/src/main/java/dev/rota/application'
$kn = 'knowledge/src/main/java/dev/rota/knowledge'
$boot = 'bootstrap/src/main/java/dev/rota/bootstrap'
$bootTest = 'bootstrap/src/test/java/dev/rota/bootstrap'
$runStart = Get-Date

# --- layout ---
$problems = @()
$rootPom = Get-FileText 'pom.xml'
if ($rootPom -notmatch '<module>knowledge</module>') { $problems += 'root pom missing <module>knowledge</module>' }
elseif ($rootPom -match '(?s)<module>bootstrap</module>.*<module>knowledge</module>') { $problems += 'knowledge must be listed before bootstrap' }
foreach ($file in @("$app/PolicyDocument.java", "$app/PolicySource.java", "$app/KnowledgeChunk.java", "$app/KnowledgeHit.java",
        "$app/KnowledgeStore.java", "$app/InvalidKnowledgeQueryException.java", "$app/TextChunker.java", "$app/IngestKnowledge.java",
        "$app/SearchKnowledge.java", "$app/RecallAtK.java", 'application/src/test/java/dev/rota/application/KnowledgeUseCasesTest.java',
        'knowledge/pom.xml', "$kn/KnowledgeConfiguration.java", "$kn/PgVectorKnowledgeStore.java", "$kn/PolicyFiles.java", "$kn/RepoFiles.java",
        'knowledge/src/test/java/dev/rota/knowledge/PolicyFilesTest.java', 'knowledge/src/test/java/dev/rota/knowledge/KnowledgeArchitectureTest.java',
        "$boot/KnowledgeController.java", 'bootstrap/src/main/resources/application-rag.properties', "$bootTest/KnowledgeRagApiTest.java",
        "$bootTest/AwsArtifactApiTest.java", "$bootTest/AbstractS3ArtifactApiTest.java", "$bootTest/LocalStackArtifactApiTest.java",
        'bootstrap/src/main/resources/application-localstack.properties',
        'platform/compose/minio.yml', 'platform/compose/vector.yml', 'scripts/fetch-model.ps1', 'fixtures/policies/eval.json',
        'docs/adr/0011-minio-default-s3-no-account.md', 'docs/adr/0012-local-onnx-embeddings-pgvector.md')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing" }
    elseif ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}
if ((Get-FileText 'bootstrap/pom.xml') -notmatch '<artifactId>rota-knowledge</artifactId>') { $problems += 'bootstrap/pom.xml lacks rota-knowledge' }
if ((Get-FileText "$boot/RotaConfiguration.java") -notmatch 'KnowledgeConfiguration\.class') { $problems += 'RotaConfiguration does not import KnowledgeConfiguration' }
if ((Get-FileText '.gitignore') -notmatch '(?m)^target/\s*$') { $problems += '.gitignore does not ignore target/ (the model must never be committed)' }
Add-Check 'layout' $problems 'knowledge module before bootstrap; ports, use cases, adapter, endpoints, compose, fetch-model, corpus + eval, ADR 0011/0012'

# --- pins ---
$problems = @()
$minioTag = Get-VersionsValue 'pgsty/silo'
$pgvTag = Get-VersionsValue 'pgvector/pgvector'
$aiBom = Get-VersionsValue 'org.springframework.ai:spring-ai-bom'
if (-not $minioTag -or -not $pgvTag -or -not $aiBom) { $problems += "VERSIONS.md lacks a P24 row (pgsty/silo '$minioTag', pgvector '$pgvTag', spring-ai-bom '$aiBom')" }
else {
    if ((Get-FileText 'platform/compose/minio.yml') -notmatch "(?m)^\s*image:\s*pgsty/silo:$([regex]::Escape($minioTag))\s*$") { $problems += "minio.yml image is not pgsty/silo:$minioTag" }
    if ((Get-FileText "$bootTest/AwsArtifactApiTest.java") -notmatch [regex]::Escape("`"pgsty/silo:$minioTag`"")) { $problems += "AwsArtifactApiTest image is not pgsty/silo:$minioTag" }
    if ((Get-FileText 'platform/compose/vector.yml') -notmatch "(?m)^\s*image:\s*pgvector/pgvector:$([regex]::Escape($pgvTag))\s*$") { $problems += "vector.yml image is not pgvector/pgvector:$pgvTag" }
    if ((Get-FileText "$bootTest/KnowledgeRagApiTest.java") -notmatch [regex]::Escape("`"pgvector/pgvector:$pgvTag`"")) { $problems += "KnowledgeRagApiTest image is not pgvector/pgvector:$pgvTag" }
    if ($rootPom -notmatch "(?s)<artifactId>spring-ai-bom</artifactId>\s*<version>$([regex]::Escape($aiBom))</version>\s*<type>pom</type>\s*<scope>import</scope>") { $problems += "root pom does not import spring-ai-bom $aiBom" }
    if ((Get-FileText 'knowledge/pom.xml') -match '(?s)<groupId>org\.springframework\.ai</groupId>\s*<artifactId>[\w-]+</artifactId>\s*<version>') { $problems += 'knowledge/pom.xml sets a Spring AI version (BOM only)' }
}
$modelRows = @(Get-Content (Join-Path $repoRoot 'VERSIONS.md') | Where-Object { $_ -match '^\|\s*`all-MiniLM-L6-v2/[^`]+`\s*\|\s*(\S+)\s*\|\s*https://' })
if ($modelRows.Count -ne 2) { $problems += "VERSIONS.md: expected 2 embedding model rows, found $($modelRows.Count)" }
elseif (@($modelRows | Where-Object { $_ -notmatch '\|\s*[0-9a-f]{64}\s*\|' }).Count -gt 0) { $problems += 'VERSIONS.md: an embedding model SHA-256 is still pending (run scripts/fetch-model.ps1 -Record once, commit VERSIONS.md)' }
Add-Check 'pins' $problems "pgsty/silo:$minioTag; pgvector/pgvector:$pgvTag; spring-ai-bom $aiBom; model SHA-256 pinned"

# --- no account on the default S3 path ---
$problems = @()
foreach ($file in @("$bootTest/AwsArtifactApiTest.java", "$bootTest/AbstractS3ArtifactApiTest.java", "$bootTest/AwsArtifactStoreDownTest.java", '.github/workflows/ci.yml')) {
    if ((Get-FileText $file) -match 'LOCALSTACK_AUTH_TOKEN|ROTA_LOCALSTACK_TESTS|localstack/localstack') { $problems += "$file depends on LocalStack" }
}
if ((Get-FileText 'bootstrap/src/main/resources/application-aws.properties') -notmatch '(?m)^rota\.aws\.endpoint=http://127\.0\.0\.1:9000\s*$') { $problems += 'profile aws does not default to MinIO 127.0.0.1:9000' }
if ((Get-FileText "$bootTest/LocalStackArtifactApiTest.java") -notmatch '@EnabledIfEnvironmentVariable\(named = "ROTA_LOCALSTACK_TESTS", matches = "true"\)') { $problems += 'LocalStackArtifactApiTest is not opt-in' }
if ((Get-FileText '.env.example') -notmatch '(?m)^LOCALSTACK_AUTH_TOKEN=\s*$') { $problems += '.env.example: LOCALSTACK_AUTH_TOKEN must stay empty and optional' }
Add-Check 'noaccount' $problems 'S3 default = MinIO, no token in tests or CI; LocalStack opt-in only'

# --- no external AI ---
$problems = @()
$poms = (Get-ChildItem $repoRoot -Recurse -File -Filter 'pom.xml' | Where-Object { $_.FullName -notmatch '[\\/](target|node_modules)[\\/]' } | ForEach-Object { Get-Content $_.FullName -Raw }) -join "`n"
# P25 harmonization (same pattern as verify_p25 "nokey"): exactly one Spring AI starter is sanctioned,
# spring-ai-starter-mcp-server-webmvc (P25, ADR 0013, off outside profile ai). Every other starter (model,
# vector store, MCP client, ...) and every named external provider module stays banned (P26 review).
if ($poms -match 'spring-ai-starter-(?!mcp-server-webmvc(?![\w-]))|spring-ai-(openai|anthropic|azure|bedrock|vertex|ollama|mistral|huggingface|deepseek|minimax|zhipu|qianfan|watsonx|google)') { $problems += 'a Spring AI starter other than mcp-server-webmvc, or an external model module, is on the build' }
$ragProps = Get-FileText 'bootstrap/src/main/resources/application-rag.properties'
if ($ragProps -match '(?im)^\s*[^#\r\n]*(api[-_.]?key|openai|anthropic)') { $problems += 'application-rag.properties configures an external AI API' }
$kc = Get-FileText "$kn/KnowledgeConfiguration.java"
foreach ($needle in @('@Profile("rag")', 'new TransformersEmbeddingModel(', 'PgVectorStore.builder(', '.dimensions(DIMENSIONS)', 'model.onnx', 'tokenizer.json')) {
    if (-not $kc.Contains($needle)) { $problems += "KnowledgeConfiguration lacks $needle" }
}
if ((Get-FileText "$boot/KnowledgeController.java") -notmatch '@Profile\("rag"\)') { $problems += 'KnowledgeController is not @Profile("rag")' }
# P25 harmonization: application.properties must keep the MCP server off by default
# (spring.ai.mcp.server.enabled=false, required by verify_p25 "profile"); every other
# rota.knowledge.* / spring.ai.* line in the base properties still fails this check.
$baseProps = (Get-FileText 'bootstrap/src/main/resources/application.properties') -replace '(?m)^spring\.ai\.mcp\.server\.enabled=false\s*\r?\n?', ''
if ($baseProps -match '(?m)^\s*(rota\.knowledge\.|spring\.ai\.)') { $problems += 'application.properties configures the knowledge base (default profile must stay unchanged)' }
Add-Check 'nokey' $problems 'local ONNX TransformersEmbeddingModel + PgVectorStore, no model starter, no external model, no API key; profile rag only'

# --- compose ---
$problems = @()
foreach ($c in @(
        @{ F = 'minio.yml'; P = @('(?m)^\s*-\s*"127\.0\.0\.1:9000:9000"\s*$', '(?m)^\s*-\s*"127\.0\.0\.1:9001:9001"\s*$', '(?m)^\s*-\s*rota-miniodata:/data\s*$', '(?m)^\s*healthcheck:') },
        @{ F = 'vector.yml'; P = @('(?m)^\s*-\s*"127\.0\.0\.1:5433:5432"\s*$', '(?m)^\s*-\s*rota-vectordata:/var/lib/postgresql\s*$', '(?m)^\s*healthcheck:', '(?m)^\s*name:\s*rota-vectordata\s*$') })) {
    $text = Get-FileText "platform/compose/$($c.F)"
    if ($text -match '(?m)^version\s*:') { $problems += "$($c.F) has a ""version:"" key" }
    foreach ($pattern in $c.P) { if ($text -notmatch $pattern) { $problems += "$($c.F) does not match $pattern" } }
}
$up = Get-FileText 'scripts/dev-up.ps1'
$down = Get-FileText 'scripts/dev-down.ps1'
foreach ($stack in @(@{ S = 'minio'; F = 'minio' }, @{ S = 'vector'; F = 'vector' })) {
    if ($up -notmatch "$($stack.F)\.yml" -or $up -notmatch "'$($stack.S)'") { $problems += "dev-up.ps1 does not handle -Stack $($stack.S)" }
    if ($down -notmatch "$($stack.F)\.yml" -or $down -notmatch "'$($stack.S)'") { $problems += "dev-down.ps1 does not handle -Stack $($stack.S)" }
}
if ($down -match 'compose[^\n]*\b(down|rm)\b[^\n]*\s(-v\b|--volumes)') { $problems += 'dev-down.ps1 removes volumes' }
if (Get-Command docker -ErrorAction SilentlyContinue) {
    $composeDir = Join-Path $repoRoot 'platform/compose'
    $envFile = Join-Path $repoRoot '.env'
    if (-not (Test-Path $envFile -PathType Leaf)) { $envFile = Join-Path $repoRoot '.env.example' }
    foreach ($single in @('minio', 'vector')) {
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
Add-Check 'compose' $problems 'minio.yml 9000/9001 + vector.yml 5433: loopback, volumes, healthchecks; compose config OK; dev-up/dev-down stacks'

# --- contract ---
$problems = @()
$openapi = Get-FileText 'docs/contracts/openapi/rota.yaml'
foreach ($needle in @('/api/knowledge/ingest:', 'operationId: ingestKnowledge', '/api/knowledge/search:', 'operationId: searchKnowledge', 'KnowledgeHit:', 'KnowledgeIngestResult:')) {
    if (-not $openapi.Contains($needle)) { $problems += "rota.yaml lacks $needle" }
}
Add-Check 'contract' $problems 'rota.yaml: ingestKnowledge, searchKnowledge, KnowledgeHit'

# --- eval data ---
$problems = @()
$docIds = @(Get-ChildItem (Join-Path $repoRoot 'fixtures/policies') -File -Filter '*.md' | ForEach-Object { $_.BaseName })
if ($docIds.Count -lt 10) { $problems += "fixtures/policies has $($docIds.Count) documents (>= 10 expected)" }
try {
    $eval = Get-FileText 'fixtures/policies/eval.json' | ConvertFrom-Json
    if ($eval.k -ne 5) { $problems += "eval.json k is $($eval.k), the gate is recall@5" }
    if (@($eval.cases).Count -lt 10) { $problems += "eval.json has $(@($eval.cases).Count) cases (>= 10 expected)" }
    foreach ($case in @($eval.cases)) {
        foreach ($expected in @($case.expected)) { if ($docIds -notcontains $expected) { $problems += "eval.json $($case.id) expects unknown document '$expected'" } }
    }
    if ($null -ne $eval.PSObject.Properties['threshold']) { $problems += 'eval.json must not carry the gate (it is fixed in RecallAtK.GATE)' }
}
catch { $problems += "eval.json does not parse: $($_.Exception.Message)" }
if ((Get-FileText "$app/RecallAtK.java") -notmatch 'public static final double GATE = 0\.8;') { $problems += 'RecallAtK.GATE is not 0.8' }
Add-Check 'eval' $problems "$($docIds.Count) policy documents; eval.json k=5 with $(@($eval.cases).Count) labelled queries; gate 0.8 in code"

# --- model ---
& (Join-Path $PSScriptRoot 'fetch-model.ps1')
$modelExit = $LASTEXITCODE
if ($modelExit -eq 0) { Add-Result -Name 'model' -Status OK -Detail 'scripts/fetch-model.ps1: target/models/all-MiniLM-L6-v2, SHA-256 verified' }
else { Add-Result -Name 'model' -Status FAIL -Detail "scripts/fetch-model.ps1 exit $modelExit" }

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
if ($buildExit -eq 0 -and $dockerOk -and $modelExit -eq 0) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test (all modules)' }
    else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed, Docker not reachable or model missing)' }

# --- Reports ---
$reportGroups = @(
    @{ Name = 'ragtests'; Detail = 'tests 1-3: ingest+search finds the policy; duplicate ingest adds no vectors; recall gate'; Checks = @(
            @{ M = 'bootstrap'; P = '*KnowledgeRagApiTest*.txt' },
            @{ M = 'application'; P = '*KnowledgeUseCasesTest*.txt' },
            @{ M = 'knowledge'; P = '*PolicyFilesTest*.txt' }) },
    @{ Name = 's3tests'; Detail = 'S3 on MinIO without any token; S3 down -> 503'; Checks = @(
            @{ M = 'bootstrap'; P = '*.AwsArtifactApiTest.txt' },
            @{ M = 'bootstrap'; P = '*AwsArtifactStoreDownTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged (no knowledge beans); REST API green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'test 4: domain/application without Spring AI; knowledge adapter isolated'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'knowledge'; P = '*KnowledgeArchitectureTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    Add-Check $group.Name $problems $group.Detail
}

# --- recall gate (the file the gate test wrote in this run) ---
$problems = @()
$recallFile = Join-Path $repoRoot 'docs/eval/rag-recall.json'
$recallDetail = ''
if (-not (Test-Path $recallFile -PathType Leaf)) { $problems += 'docs/eval/rag-recall.json missing' }
elseif ((Get-Item $recallFile).LastWriteTime -lt $runStart) { $problems += 'docs/eval/rag-recall.json was not written by this run' }
else {
    $report = Get-Content $recallFile -Raw | ConvertFrom-Json
    if ($report.k -ne 5) { $problems += "report k is $($report.k), not 5" }
    if ([double]$report.gate -ne $recallGate) { $problems += "report gate is $($report.gate), not $recallGate" }
    if ([double]$report.recall -lt $recallGate) {
        $missed = @($report.cases | Where-Object { [double]$_.recall -lt 1 } | ForEach-Object { "$($_.id)" })
        $problems += "recall@5 $($report.recall) < $recallGate (missed: $($missed -join ', '))"
    }
    $recallDetail = "recall@5 = $($report.recall) over $($report.queries) queries (gate $recallGate)"
}
Add-Check 'recall' $problems $recallDetail

# Static ArchUnit source check: the rules exist (a green report alone cannot show which rules ran).
$problems = @()
foreach ($test in @('domain/src/test/java/dev/rota/domain/ArchitectureTest.java',
        'application/src/test/java/dev/rota/application/ApplicationArchitectureTest.java')) {
    $text = Get-FileText $test
    foreach ($package in @('"org.springframework.ai.."', '"ai.onnxruntime.."', '"com.pgvector.."', '"dev.rota.knowledge.."')) {
        if (-not $text.Contains($package)) { $problems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
Add-Check 'archrules' $problems 'Spring AI, ONNX Runtime, pgvector and knowledge module rules present in domain + application'

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P24 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P24 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P24 verify passed.' -ForegroundColor Green
exit 0
