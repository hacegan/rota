#requires -Version 7.0
<#
.SYNOPSIS
  Rota P26 verifier: LLM observability (self-hosted Langfuse, GenAI spans, eval export; ADR 0014).

.DESCRIPTION
  Needs Docker and the local embedding model. No account, no external service: Langfuse runs locally
  (platform/compose/llmobs.yml); LangSmith stays disabled.

  Dot-sources scripts/env.ps1, then checks:
    1. static + compose config
       layout     files, ADR 0014, no absolute machine paths
       pins       llmobs.yml images = VERSIONS.md (langfuse + worker 4.97.0, clickhouse 26.8 LTS, postgres, redis, silo)
       compose    no "version:" key; every host port on 127.0.0.1; named volumes; healthchecks; MinIO via
                  host.docker.internal + host-gateway; headless LANGFUSE_INIT_*; every secret from ${...}
       compose-config  docker compose config: minio.yml + llmobs.yml, and all fourteen files as dev-up passes them
       devscripts dev-up/dev-down -Stack llmobs; refusal of obs2 / quality / kind; never down -v
       privacy    profile llmobs only; LangSmith off by default; no secret in tracked properties; no GenAI
                  content attributes (prompt/completion/messages) in the exporter; .env not tracked
    2. model, docker, build, test (all modules) + reports
       aitrace    AiTraceTest (every interaction traced, export best-effort)
       llmobs     LlmObsTelemetryTest (GenAI spans, guardrail span, allow-listed attributes, no text, LangSmith opt-in)
       regression P25 AI tests, P24 RAG, default profile wiring, REST
       archunit   domain/application/ai (ai has no OpenTelemetry)
    3. live smoke
       start minio, vector and llmobs (only those not already running), the API with profiles ai,llmobs;
       POST /api/ai/explain; then in Langfuse: the trace of that request (X-Rota-Trace-Id) exists, it has a
       rota.ai.guardrail observation, and after scripts/llm-eval-export.ps1 the eval scores are attached.
       Read-back uses the Langfuse v4 API only: GET /api/public/v2/observations?traceId= and
       GET /api/public/v3/scores?traceId= (the legacy read endpoints 404 in v4 events_only mode).
       Afterwards: API stopped, only the stacks started here are stopped (dev-down, volumes kept).

  Regression: verify p08, p24, p25 are separate scripts.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p26
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$script:Results = [System.Collections.Generic.List[object]]::new()
$langfuse = 'http://127.0.0.1:3400'
$question = 'Can a closing shift be followed by an opening shift the next morning?'

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-15} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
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

function Get-EnvFileValues {
    # Per-key fallback (P26 local fix): .env.example first, then .env overlays it. A real .env that
    # lacks newer keys (VECTOR_DB_*, LANGFUSE_*) must not starve the smoke of its defaults.
    # An EMPTY value in .env does not overlay: compose reads ${VAR:-default} the same way, so the API
    # gets the value the containers were actually started with.
    $values = @{}
    foreach ($name in @('.env.example', '.env')) {
        $file = Join-Path $repoRoot $name
        if (-not (Test-Path $file -PathType Leaf)) { continue }
        foreach ($line in Get-Content $file) {
            if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
                $value = $Matches[2].Trim().Trim('"')
                if ($value -or -not $values.ContainsKey($Matches[1])) { $values[$Matches[1]] = $value }
            }
        }
    }
    return $values
}

# Names of the items (observations or scores) a Langfuse v4 list endpoint returned for one trace.
# Accepts { data: [...] } or a bare array; an item that carries a traceId must carry exactly ours.
function Get-TraceItemNames($Response, [string]$TraceId) {
    $items = if ($null -ne $Response.data) { @($Response.data) } else { @($Response) }
    @($items | Where-Object { $_.name -and (-not $_.traceId -or $_.traceId -eq $TraceId) } | ForEach-Object { $_.name })
}

Write-Host 'Rota P26 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: the live smoke starts MinIO, pgvector and Langfuse (first run pulls ClickHouse and Langfuse images).' -ForegroundColor Yellow
Write-Host ''

$boot = 'bootstrap/src/main/java/dev/rota/bootstrap'
$bootTest = 'bootstrap/src/test/java/dev/rota/bootstrap'
$ai = 'ai/src/main/java/dev/rota/ai'
$llmobs = Get-FileText 'platform/compose/llmobs.yml'

# --- 1. layout ---
$problems = @()
foreach ($file in @('platform/compose/llmobs.yml', 'scripts/llm-eval-export.ps1', "$boot/LlmObservabilityConfiguration.java",
        "$boot/LlmObsTelemetry.java", "$boot/LangSmithExporter.java", 'bootstrap/src/main/resources/application-llmobs.properties',
        "$bootTest/LlmObsTelemetryTest.java", "$ai/AiTrace.java", "$ai/AiTelemetry.java", 'ai/src/test/java/dev/rota/ai/AiTraceTest.java',
        'docs/adr/0014-llm-observability-self-hosted-langfuse.md', 'docs/eval/ai-eval.json')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing" }
    elseif ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}
Add-Check 'layout' $problems 'compose, exporter, LangSmith adapter, eval export script, tests, ADR 0014'

# --- pins ---
$problems = @()
$pins = [ordered]@{
    'langfuse/langfuse'            = 'langfuse/langfuse'
    'langfuse/langfuse-worker'     = 'langfuse/langfuse-worker'
    'clickhouse/clickhouse-server' = 'clickhouse/clickhouse-server'
    'postgres'                     = 'postgres'
    'redis'                        = 'redis'
    'pgsty/silo'                   = 'pgsty/silo'
}
$pinned = @()
foreach ($row in $pins.Keys) {
    $tag = Get-VersionsValue $row
    if (-not $tag) { $problems += "VERSIONS.md has no row $row"; continue }
    if ($llmobs -notmatch "(?m)^\s*image:\s*$([regex]::Escape($pins[$row])):$([regex]::Escape($tag))\s*$") { $problems += "llmobs.yml does not use $($pins[$row]):$tag" }
    $pinned += "$row $tag"
}
if (@([regex]::Matches($llmobs, '(?m)^\s*image:\s*\S+:latest\s*$')).Count -gt 0) { $problems += 'llmobs.yml uses a :latest tag' }
Add-Check 'pins' $problems ($pinned -join '; ')

# --- compose ---
$problems = @()
if ($llmobs -match '(?m)^version\s*:') { $problems += 'llmobs.yml has a "version:" key' }
$ports = @([regex]::Matches($llmobs, '(?m)^\s*-\s*"([^"]+:\d+)"\s*$') | ForEach-Object { $_.Groups[1].Value })
if ($ports.Count -lt 1) { $problems += 'llmobs.yml publishes no port (langfuse-web must be on 127.0.0.1:3400)' }
foreach ($p in $ports) { if ($p -notmatch '^127\.0\.0\.1:\d+:\d+$') { $problems += "port '$p' is not bound to 127.0.0.1" } }
if ($ports -notcontains '127.0.0.1:3400:3000') { $problems += 'langfuse-web is not on 127.0.0.1:3400' }
foreach ($volume in @('rota-langfusedbdata', 'rota-langfuseredisdata', 'rota-clickhousedata', 'rota-clickhouselogs')) {
    if ($llmobs -notmatch "(?m)^\s*name:\s*$volume\s*$") { $problems += "named volume $volume missing" }
}
foreach ($service in @('langfuse-db', 'langfuse-redis', 'clickhouse', 'langfuse-worker', 'langfuse-web')) {
    if ($llmobs -notmatch "(?s)\n  $([regex]::Escape($service)):\s*\n(?:    .*\n|\s*\n)*?    healthcheck:") { $problems += "$service has no healthcheck" }
}
if ($llmobs -notmatch 'LANGFUSE_S3_EVENT_UPLOAD_ENDPOINT:\s*http://host\.docker\.internal:9000') { $problems += 'blob storage does not point at the MinIO of minio.yml (host.docker.internal:9000)' }
if (@([regex]::Matches($llmobs, '"host\.docker\.internal:host-gateway"')).Count -lt 3) { $problems += 'extra_hosts host-gateway missing on bucket/worker/web' }
foreach ($key in @('LANGFUSE_INIT_ORG_ID', 'LANGFUSE_INIT_PROJECT_ID', 'LANGFUSE_INIT_PROJECT_PUBLIC_KEY', 'LANGFUSE_INIT_PROJECT_SECRET_KEY', 'LANGFUSE_INIT_USER_EMAIL', 'LANGFUSE_INIT_USER_PASSWORD')) {
    if ($llmobs -notmatch "(?m)^\s*${key}:") { $problems += "headless init $key missing" }
}
foreach ($line in ($llmobs -split "`n")) {
    if ($line -match '^\s*[A-Z0-9_]*(PASSWORD|SECRET|SALT|ENCRYPTION_KEY|REDIS_AUTH|SECRET_KEY)[A-Z0-9_]*:\s*(\S.*)$' -and $Matches[2] -notmatch '\$\{') {
        $problems += "secret not from .env: $($line.Trim())"
    }
}
Add-Check 'compose' $problems "loopback ports ($($ports -join ', ')); 4 named volumes; healthchecks; MinIO via host.docker.internal; headless init"

# --- compose config ---
$problems = @()
$dockerOk = $false
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { $problems += 'docker not on PATH' }
else {
    & docker info *> $null
    $dockerOk = $LASTEXITCODE -eq 0
    $composeDir = Join-Path $repoRoot 'platform/compose'
    $envFile = Join-Path $repoRoot '.env'
    if (-not (Test-Path $envFile -PathType Leaf)) { $envFile = Join-Path $repoRoot '.env.example' }
    & docker compose --env-file $envFile -f (Join-Path $composeDir 'minio.yml') -f (Join-Path $composeDir 'llmobs.yml') config --quiet
    if ($LASTEXITCODE -ne 0) { $problems += "docker compose config (minio + llmobs) exit $LASTEXITCODE" }
    $all = @('postgres', 'kafka', 'connect', 'redis', 'elasticsearch', 'mongodb', 'rabbitmq', 'obs', 'obs2', 'quality', 'localstack', 'minio', 'vector', 'llmobs') |
        ForEach-Object { @('-f', (Join-Path $composeDir "$_.yml")) }
    $previousTag = $env:ELASTICSEARCH_TAG
    $env:ELASTICSEARCH_TAG = Get-VersionsValue 'elasticsearch'
    try { & docker compose --env-file $envFile @all config --quiet }
    finally { $env:ELASTICSEARCH_TAG = $previousTag }
    if ($LASTEXITCODE -ne 0) { $problems += "docker compose config (all fourteen files) exit $LASTEXITCODE" }
}
Add-Check 'compose-config' $problems 'minio + llmobs, and the whole project as dev-up passes it'

# --- dev scripts ---
$problems = @()
$up = Get-FileText 'scripts/dev-up.ps1'
$down = Get-FileText 'scripts/dev-down.ps1'
foreach ($script in @(@{ N = 'dev-up.ps1'; T = $up }, @{ N = 'dev-down.ps1'; T = $down })) {
    if ($script.T -notmatch "llmobs\.yml" -or $script.T -notmatch "'llmobs'") { $problems += "$($script.N) does not handle -Stack llmobs" }
}
foreach ($needle in @('rota-otel-collector', 'rota-sonarqube', 'io.x-k8s.kind.cluster', '/minio/health/live', 'Refusing -Stack llmobs')) {
    if (-not $up.Contains($needle)) { $problems += "dev-up.ps1 llmobs guard lacks '$needle'" }
}
if ($down -match 'compose[^\n]*\b(down|rm)\b[^\n]*\s(-v\b|--volumes)') { $problems += 'dev-down.ps1 removes volumes' }
Add-Check 'devscripts' $problems 'dev-up/dev-down -Stack llmobs; refuses next to obs2, quality, kind; needs MinIO; volumes kept'

# --- privacy / opt-in ---
$problems = @()
if ((Get-FileText "$boot/LlmObservabilityConfiguration.java") -notmatch '@Profile\("llmobs"\)') { $problems += 'LlmObservabilityConfiguration is not @Profile("llmobs")' }
$llmProps = Get-FileText 'bootstrap/src/main/resources/application-llmobs.properties'
if ($llmProps -notmatch '(?m)^rota\.llmobs\.langsmith\.enabled=false\s*$') { $problems += 'LangSmith must be disabled by default' }
if ($llmProps -notmatch '(?m)^rota\.llmobs\.langfuse\.secret-key=\$\{LANGFUSE_INIT_PROJECT_SECRET_KEY:\}\s*$') { $problems += 'the Langfuse secret must come from the environment only (no default)' }
if ($llmProps -notmatch '(?m)^rota\.llmobs\.langsmith\.api-key=\$\{LANGSMITH_API_KEY:\}\s*$') { $problems += 'the LangSmith key must come from the environment only (no default)' }
if ((Get-FileText 'bootstrap/src/main/resources/application.properties') -match '(?m)^\s*rota\.llmobs\.') { $problems += 'application.properties configures rota.llmobs.* (default profile must stay unchanged)' }
$telemetry = Get-FileText "$boot/LlmObsTelemetry.java"
foreach ($forbidden in @('gen_ai.prompt', 'gen_ai.completion', 'gen_ai.input.messages', 'gen_ai.output.messages', 'gen_ai.system_instructions',
        'gen_ai.tool.call.arguments', 'gen_ai.tool.call.result', 'getText(', 'question()')) {
    if ($telemetry.Contains($forbidden)) { $problems += "LlmObsTelemetry exports content ($forbidden)" }
}
if ((Get-FileText "$boot/LangSmithExporter.java") -notmatch 'if \(!enabled\)') { $problems += 'LangSmithExporter is not opt-in' }
if ((Get-FileText '.env.example') -notmatch '(?m)^LANGSMITH_API_KEY=\s*$') { $problems += '.env.example: LANGSMITH_API_KEY must stay empty' }
$trackedEnv = @(& git -C $repoRoot ls-files -- .env 2>$null)
if ($trackedEnv.Count -gt 0) { $problems += '.env is tracked by git' }
$aiSources = (Get-ChildItem (Join-Path $repoRoot $ai) -File -Filter '*.java' | ForEach-Object { Get-Content $_.FullName -Raw }) -join "`n"
if ($aiSources -match 'import io\.opentelemetry') { $problems += 'the ai module imports OpenTelemetry (port only, ADR 0014)' }
Add-Check 'privacy' $problems 'profile llmobs only; LangSmith opt-in + key; no content attributes; secrets only from .env'

# --- 2. model, build, test ---
& (Join-Path $PSScriptRoot 'fetch-model.ps1')
$modelExit = $LASTEXITCODE
if ($modelExit -eq 0) { Add-Result -Name 'model' -Status OK -Detail 'scripts/fetch-model.ps1' } else { Add-Result -Name 'model' -Status FAIL -Detail "exit $modelExit" }
if ($dockerOk) { Add-Result -Name 'docker' -Status OK -Detail 'daemon reachable' } else { Add-Result -Name 'docker' -Status FAIL -Detail 'docker info failed (start Docker Desktop)' }

& (Join-Path $PSScriptRoot 'build.ps1')
$buildExit = $LASTEXITCODE
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'mvnw -q -DskipTests package' } else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }

if ($buildExit -eq 0 -and $dockerOk -and $modelExit -eq 0) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test (all modules)' } else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed, Docker not reachable or model missing)' }

$reportGroups = @(
    @{ Name = 'aitrace'; Detail = 'every AI interaction traced (steps, tools, guardrails, decision); export best-effort'; Checks = @(
            @{ M = 'ai'; P = '*AiTraceTest*.txt' }) },
    @{ Name = 'llmobs'; Detail = 'GenAI spans under the request trace id, guardrail span, allow-listed attributes, no text, LangSmith opt-in'; Checks = @(
            @{ M = 'bootstrap'; P = '*LlmObsTelemetryTest*.txt' }) },
    @{ Name = 'regression'; Detail = 'P25 AI (cassette, guardrails, loop, eval, API/MCP), P24 RAG, default wiring, REST'; Checks = @(
            @{ M = 'ai'; P = '*CassetteChatModelTest*.txt' }, @{ M = 'ai'; P = '*GuardrailsTest*.txt' },
            @{ M = 'ai'; P = '*AgentLoopTest*.txt' }, @{ M = 'ai'; P = '*AiEvalTest*.txt' },
            @{ M = 'bootstrap'; P = '*AiApiTest*.txt' }, @{ M = 'bootstrap'; P = '*KnowledgeRagApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' }, @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'domain/application without Spring AI; ai isolated and without OpenTelemetry'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' }, @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'ai'; P = '*AiArchitectureTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    Add-Check $group.Name $problems $group.Detail
}

# --- 3. live smoke ---
$jar = Get-ChildItem (Join-Path $repoRoot 'bootstrap/target') -Filter 'rota-bootstrap-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
$probe = [System.Net.Sockets.TcpClient]::new()
try { $portBusy = $probe.ConnectAsync('127.0.0.1', 8080).Wait(500) -and $probe.Connected } catch { $portBusy = $false } finally { $probe.Dispose() }
if (-not $dockerOk -or $buildExit -ne 0 -or -not $jar -or $modelExit -ne 0) {
    Add-Result -Name 'smoke' -Status FAIL -Detail 'skipped (Docker, build, jar or model missing)'
}
elseif ($portBusy) {
    Add-Result -Name 'smoke' -Status FAIL -Detail 'port 8080 is in use; stop the running API first'
}
else {
    $smokeProblems = @()
    $smokeDetail = ''
    $api = $null
    $started = @()
    $savedEnv = @{}
    $outLog = Join-Path $repoRoot 'bootstrap/target/llmobs-smoke.out.txt'
    $errLog = Join-Path $repoRoot 'bootstrap/target/llmobs-smoke.err.txt'
    try {
        $running = @(& docker ps --format '{{.Names}}' 2>$null)
        foreach ($stack in @(@{ S = 'minio'; C = 'rota-minio' }, @{ S = 'vector'; C = 'rota-vector-db' }, @{ S = 'llmobs'; C = 'rota-langfuse-web' })) {
            if ($running -contains $stack.C) { continue }
            $started += $stack.S
            & (Join-Path $PSScriptRoot 'dev-up.ps1') -Stack $stack.S -TimeoutSeconds 600
            if ($LASTEXITCODE -ne 0) { throw "dev-up.ps1 -Stack $($stack.S) exit $LASTEXITCODE" }
        }

        # Keys and DB passwords for the API process, from .env (else .env.example); never printed.
        $values = Get-EnvFileValues
        foreach ($key in @('LANGFUSE_INIT_PROJECT_PUBLIC_KEY', 'LANGFUSE_INIT_PROJECT_SECRET_KEY', 'VECTOR_DB_NAME', 'VECTOR_DB_USER', 'VECTOR_DB_PASSWORD')) {
            if (-not [Environment]::GetEnvironmentVariable($key) -and $values[$key]) {
                $savedEnv[$key] = $null
                [Environment]::SetEnvironmentVariable($key, $values[$key])
            }
        }
        $pk = [Environment]::GetEnvironmentVariable('LANGFUSE_INIT_PROJECT_PUBLIC_KEY')
        $sk = [Environment]::GetEnvironmentVariable('LANGFUSE_INIT_PROJECT_SECRET_KEY')
        $auth = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${pk}:${sk}")) }

        $api = Start-Process -FilePath 'java' -PassThru -NoNewWindow -WorkingDirectory $repoRoot -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
            -ArgumentList @('-jar', $jar.FullName, '--server.port=8080', "--rota.fixtures-dir=$(Join-Path $repoRoot 'fixtures')",
            '--spring.profiles.active=ai,llmobs')
        $healthy = Wait-For -TimeoutSeconds 240 -Probe {
            if ((Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/health' -TimeoutSec 5).status -eq 'UP') { $true } else { $null }
        }
        if (-not $healthy) { throw "API (ai,llmobs) not healthy on 8080 after 240 s (see $outLog)" }

        $null = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8080/api/knowledge/ingest' -TimeoutSec 300
        $roster = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8080/api/rosters/solve?fixture=mini' -TimeoutSec 120
        if (-not $roster.id) { throw 'POST /api/rosters/solve?fixture=mini returned no roster id' }
        $body = @{ rosterId = $roster.id; question = $question } | ConvertTo-Json -Compress
        $explain = Invoke-WebRequest -Method Post -Uri 'http://127.0.0.1:8080/api/ai/explain' -ContentType 'application/json' -Body $body -TimeoutSec 60
        $traceId = [string](@($explain.Headers['X-Rota-Trace-Id'])[0])
        if ($explain.StatusCode -ne 200 -or $traceId -notmatch '^[0-9a-f]{32}$') { throw "explain: status $($explain.StatusCode), trace id '$traceId'" }

        # Read-back through the Langfuse v4 API. v4 runs in events_only mode: the legacy
        # /api/public/traces/{id}, /api/public/observations and /api/public/scores reads answer 404 there
        # (QUESTIONS.md P26 L4, proven live on trace b3f67a79...). OTLP ingestion is asynchronous
        # (worker -> ClickHouse), so both probes poll with a bounded timeout.
        # Assertion 1+2: the trace exists (observations stored under exactly this trace id) and one of
        # them is the guardrail span.
        $names = Wait-For -TimeoutSeconds 180 -IntervalSeconds 5 -Probe {
            $r = Invoke-RestMethod -Uri "$langfuse/api/public/v2/observations?traceId=$traceId" -Headers $auth -TimeoutSec 10
            $n = @(Get-TraceItemNames $r $traceId)
            if ($n -contains 'rota.ai.guardrail') { , $n } else { $null }
        }
        if (-not $names) { $smokeProblems += "trace $traceId not found in Langfuse with a rota.ai.guardrail observation within 180 s" }
        else {
            & (Join-Path $PSScriptRoot 'llm-eval-export.ps1') -TraceId $traceId -BaseUrl $langfuse
            if ($LASTEXITCODE -ne 0) { $smokeProblems += "llm-eval-export.ps1 exit $LASTEXITCODE" }
            # Assertion 3: the eval score is attached to that trace.
            $scored = Wait-For -TimeoutSeconds 120 -IntervalSeconds 5 -Probe {
                $r = Invoke-RestMethod -Uri "$langfuse/api/public/v3/scores?traceId=$traceId" -Headers $auth -TimeoutSec 10
                $s = @(Get-TraceItemNames $r $traceId)
                if ($s -contains 'rota.eval.passed') { , $s } else { $null }
            }
            if (-not $scored) { $smokeProblems += "eval score rota.eval.passed not attached to trace $traceId within 120 s" }
            else { $smokeDetail = "trace $traceId : $(@($names).Count) observations incl. rota.ai.guardrail; $(@($scored | Where-Object { $_ -like 'rota.eval.*' }).Count) eval scores attached" }
        }
    }
    catch {
        $smokeProblems += $_.Exception.Message
    }
    finally {
        if ($api -and -not $api.HasExited) { Stop-Process -Id $api.Id -Force -ErrorAction SilentlyContinue }
        foreach ($key in $savedEnv.Keys) { [Environment]::SetEnvironmentVariable($key, $null) }
        [array]::Reverse($started)
        foreach ($stack in $started) {
            & (Join-Path $PSScriptRoot 'dev-down.ps1') -Stack $stack
            if ($LASTEXITCODE -ne 0) { $smokeProblems += "dev-down.ps1 -Stack $stack exit $LASTEXITCODE" }
        }
    }
    if ($smokeProblems.Count -gt 0) { Add-Result -Name 'smoke' -Status FAIL -Detail ($smokeProblems -join '; ') }
    else { Add-Result -Name 'smoke' -Status OK -Detail $smokeDetail }
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P26 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P26 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P26 verify passed.' -ForegroundColor Green
exit 0
