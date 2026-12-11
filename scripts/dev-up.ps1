#requires -Version 7.0
<#
.SYNOPSIS
  Start the local PostgreSQL, Kafka, Kafka Connect, Redis, Elasticsearch, MongoDB, RabbitMQ, obs and/or quality stacks and wait until they are healthy.

.DESCRIPTION
  platform/compose/postgres.yml, kafka.yml, connect.yml, redis.yml, elasticsearch.yml, mongodb.yml,
  rabbitmq.yml, obs.yml, obs2.yml, quality.yml, localstack.yml, minio.yml, vector.yml and llmobs.yml form one compose project ("rota"). This script always passes all fourteen files and
  starts only the services of -Stack:
    postgres  (default, P09)  postgres            127.0.0.1:5432, volume rota-pgdata
    kafka     (P10)           kafka               127.0.0.1:9092, volume rota-kafkadata
    all       (P10)           postgres + kafka
    connect   (P11)           postgres + kafka + connect (Debezium, 127.0.0.1:8083)
    redis     (P12)           redis               127.0.0.1:6379, volume rota-redisdata
    elasticsearch (P13)       elasticsearch       127.0.0.1:9200, volume rota-esdata (DEV ONLY, security off)
    mongodb   (P14)           mongodb             127.0.0.1:27017, volume rota-mongodata (local dev, no auth)
    rabbitmq  (P14)           rabbitmq            127.0.0.1:5672 + UI 127.0.0.1:15672, volume rota-rabbitdata
    jobs      (P14)           mongodb + rabbitmq  (profile jobs)
    obs       (P16)           prometheus 127.0.0.1:9090, loki :3100, tempo :3200/:4318, grafana :3001
                              (profile obs; volumes rota-prometheusdata/-lokidata/-tempodata/-grafanadata)
    obs2      (P17)           mimir :9009, jaeger :16686, otel-collector :4327/:4328, logstash, kibana :5601
                              (profile obs2; needs -Stack elasticsearch and -Stack obs for its exports)
    quality   (P18)           sonarqube 127.0.0.1:9000 + sonar-db (no host port), compose profile "quality"
                              (volumes rota-sonardata/-sonarextensions/-sonarlogs/-sonardbdata; on demand,
                              used by scripts/sonar-scan.ps1; needs SONAR_DB_USER and SONAR_DB_PASSWORD in .env)
    localstack (P23)          localstack          127.0.0.1:4566 (S3 only, no real AWS), volume rota-localstackdata
                              (OPTIONAL since P24: profile aws,localstack only; needs LOCALSTACK_AUTH_TOKEN)
    minio     (P24)           minio               S3 127.0.0.1:9000 + console :9001, volume rota-miniodata
                              (DEFAULT S3 for profile aws, no account/token; ADR 0011)
    vector    (P24)           vector-db           pgvector 127.0.0.1:5433, volume rota-vectordata (profile rag)
    llmobs    (P26)           self-hosted Langfuse: langfuse-web 127.0.0.1:3400, langfuse-worker :3030,
                              clickhouse, langfuse-db, langfuse-redis (no host ports), bucket init in MinIO
                              (profile llmobs; volumes rota-langfusedbdata/-langfuseredisdata/-clickhousedata/
                              -clickhouselogs). Needs -Stack minio running (blob storage). REFUSED while obs2,
                              quality or a kind cluster runs (memory; quality also owns 127.0.0.1:9000).
  For the P12 read side (profile projection) run -Stack all, then -Stack redis; for P13 search,
  -Stack all, then -Stack elasticsearch. The Elasticsearch image tag is read from VERSIONS.md
  (row `elasticsearch`) and passed as ELASTICSEARCH_TAG; without that row -Stack elasticsearch stops.
  Stacks with rabbitmq need RABBITMQ_DEFAULT_USER and RABBITMQ_DEFAULT_PASSWORD in the repo-root .env.
  Stacks with postgres need the repo-root .env (copy .env.example to .env first; never commit
  .env). -Stack kafka uses .env when present, else .env.example (its values are then unused).

  After -Stack connect, register the outbox connector: scripts/register-outbox-connector.ps1.

  One-time migration from P10: Kafka used to run in its own project "rota-kafka". If a container
  from that project is found, it is stopped and removed with "docker compose -p rota-kafka down"
  (never -v): the volume rota-kafkadata is kept and reused by project "rota".

  Volumes survive scripts/dev-down.ps1. The first run pulls the images.

.PARAMETER Stack
  postgres | kafka | all | connect | redis | elasticsearch | mongodb | rabbitmq | jobs | obs | obs2 | quality | localstack | minio | vector | llmobs. Default postgres.

.PARAMETER TimeoutSeconds
  How long to wait for each container healthcheck. Default 180.

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack connect
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack jobs
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'kafka', 'all', 'connect', 'redis', 'elasticsearch', 'mongodb', 'rabbitmq', 'jobs', 'obs', 'obs2', 'quality', 'localstack', 'minio', 'vector', 'llmobs')]
    [string]$Stack = 'postgres',
    [int]$TimeoutSeconds = 180
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$composeDir = Join-Path $repoRoot 'platform/compose'
$composeArgs = @(
    '-f', (Join-Path $composeDir 'postgres.yml'),
    '-f', (Join-Path $composeDir 'kafka.yml'),
    '-f', (Join-Path $composeDir 'connect.yml'),
    '-f', (Join-Path $composeDir 'redis.yml'),
    '-f', (Join-Path $composeDir 'elasticsearch.yml'),
    '-f', (Join-Path $composeDir 'mongodb.yml'),
    '-f', (Join-Path $composeDir 'rabbitmq.yml'),
    '-f', (Join-Path $composeDir 'obs.yml'),
    '-f', (Join-Path $composeDir 'obs2.yml'),
    '-f', (Join-Path $composeDir 'quality.yml'),
    '-f', (Join-Path $composeDir 'localstack.yml'),
    '-f', (Join-Path $composeDir 'minio.yml'),
    '-f', (Join-Path $composeDir 'vector.yml'),
    '-f', (Join-Path $composeDir 'llmobs.yml'))

$services = @{
    postgres      = @('postgres')
    kafka         = @('kafka')
    all           = @('postgres', 'kafka')
    connect       = @('postgres', 'kafka', 'connect')
    redis         = @('redis')
    elasticsearch = @('elasticsearch')
    mongodb       = @('mongodb')
    rabbitmq      = @('rabbitmq')
    jobs          = @('mongodb', 'rabbitmq')
    obs           = @('prometheus', 'loki', 'tempo', 'grafana')
    obs2          = @('mimir', 'jaeger', 'logstash', 'otel-collector', 'kibana', 'kibana-setup')
    quality       = @('sonar-db', 'sonarqube')
    localstack    = @('localstack')
    minio         = @('minio')
    vector        = @('vector-db')
    llmobs        = @('langfuse-db', 'langfuse-redis', 'clickhouse', 'langfuse-bucket', 'langfuse-worker', 'langfuse-web')
}[$Stack]
# P18: quality.yml services are in compose profile "quality" (on demand only).
$profileArgs = if ($Stack -eq 'quality') { @('--profile', 'quality') } else { @() }
$targets = @{
    postgres      = @{ Container = 'rota-postgres'; Address = '127.0.0.1:5432' }
    kafka         = @{ Container = 'rota-kafka'; Address = '127.0.0.1:9092' }
    connect       = @{ Container = 'rota-connect'; Address = 'http://127.0.0.1:8083' }
    redis         = @{ Container = 'rota-redis'; Address = '127.0.0.1:6379' }
    elasticsearch = @{ Container = 'rota-elasticsearch'; Address = 'http://127.0.0.1:9200' }
    mongodb       = @{ Container = 'rota-mongodb'; Address = '127.0.0.1:27017' }
    rabbitmq      = @{ Container = 'rota-rabbitmq'; Address = '127.0.0.1:5672 (UI http://127.0.0.1:15672)' }
    prometheus    = @{ Container = 'rota-prometheus'; Address = 'http://127.0.0.1:9090' }
    loki          = @{ Container = 'rota-loki'; Address = 'http://127.0.0.1:3100' }
    tempo         = @{ Container = 'rota-tempo'; Address = 'http://127.0.0.1:3200 (OTLP/HTTP :4318)' }
    grafana       = @{ Container = 'rota-grafana'; Address = 'http://127.0.0.1:3001' }
    # P17: distroless images (no shell/wget/curl) have no in-container healthcheck; Url = host-side
    # readiness probe used instead of the docker health status.
    mimir         = @{ Container = 'rota-mimir'; Address = 'http://127.0.0.1:9009'; Url = 'http://127.0.0.1:9009/ready' }
    jaeger        = @{ Container = 'rota-jaeger'; Address = 'http://127.0.0.1:16686'; Url = 'http://127.0.0.1:16686/' }
    'otel-collector' = @{ Container = 'rota-otel-collector'; Address = 'OTLP 127.0.0.1:4327 (gRPC) / :4328 (HTTP)'; Url = 'http://127.0.0.1:13133/' }
    logstash      = @{ Container = 'rota-logstash'; Address = 'internal http input :8080 (from the collector)' }
    kibana        = @{ Container = 'rota-kibana'; Address = 'http://127.0.0.1:5601' }
    'sonar-db'    = @{ Container = 'rota-sonar-db'; Address = 'compose network only (sonar-db:5432)' }
    # P18: Match = the probe body must also contain this (Sonar answers 200 while still STARTING).
    # P23: host-side probe, independent of the tools inside the image (QUESTIONS.md P23 A2).
    localstack    = @{ Container = 'rota-localstack'; Address = 'http://127.0.0.1:4566 (S3)'; Url = 'http://127.0.0.1:4566/_localstack/health'; Match = '"s3"' }
    minio         = @{ Container = 'rota-minio'; Address = 'http://127.0.0.1:9000 (S3), console http://127.0.0.1:9001'; Url = 'http://127.0.0.1:9000/minio/health/live' }
    'vector-db'   = @{ Container = 'rota-vector-db'; Address = '127.0.0.1:5433 (pgvector)' }
    # P26: Langfuse. Databases are checked by their docker healthchecks; web/worker by host-side probes.
    'langfuse-db'     = @{ Container = 'rota-langfuse-db'; Address = 'compose network only (langfuse-db:5432)' }
    'langfuse-redis'  = @{ Container = 'rota-langfuse-redis'; Address = 'compose network only (langfuse-redis:6379)' }
    clickhouse        = @{ Container = 'rota-langfuse-clickhouse'; Address = 'compose network only (clickhouse:8123/9000)' }
    'langfuse-worker' = @{ Container = 'rota-langfuse-worker'; Address = 'http://127.0.0.1:3030'; Url = 'http://127.0.0.1:3030/api/health' }
    'langfuse-web'    = @{ Container = 'rota-langfuse-web'; Address = 'http://127.0.0.1:3400 (UI + API, OTLP /api/public/otel)'; Url = 'http://127.0.0.1:3400/api/public/health' }
    sonarqube     = @{ Container = 'rota-sonarqube'; Address = 'http://127.0.0.1:9000'; Url = 'http://127.0.0.1:9000/api/system/status'; Match = '"status":"UP"' }
}

# Elasticsearch image tag from VERSIONS.md (elasticsearch.yml does not repeat it).
$esRow = Select-String -Path (Join-Path $repoRoot 'VERSIONS.md') -Pattern '^\|\s*`elasticsearch`[^|]*\|\s*([^|\s]+)\s*\|' |
    Select-Object -First 1
if ($esRow) {
    $env:ELASTICSEARCH_TAG = $esRow.Matches[0].Groups[1].Value
}
elseif ($services -contains 'elasticsearch') {
    Write-Host 'VERSIONS.md has no `elasticsearch` (Docker image) row. Resolve the tag and add it first (QUESTIONS.md P13 X1).' -ForegroundColor Red
    exit 2
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'docker not found on PATH.' -ForegroundColor Red
    exit 2
}

$envFile = Join-Path $repoRoot '.env'
if (-not (Test-Path $envFile -PathType Leaf)) {
    if ($services -contains 'postgres') {
        Write-Host '.env not found in the repo root. Copy .env.example to .env and set POSTGRES_PASSWORD.' -ForegroundColor Red
        exit 2
    }
    # Kafka alone: postgres.yml still has to parse; its values are not used.
    $envFile = Join-Path $repoRoot '.env.example'
}

# RabbitMQ and sonar-db: the credentials come only from .env (their compose files have empty defaults so
# other stacks parse).
$requiredKeys = @()
if ($services -contains 'rabbitmq') { $requiredKeys += 'RABBITMQ_DEFAULT_USER', 'RABBITMQ_DEFAULT_PASSWORD' }
if ($services -contains 'sonar-db') { $requiredKeys += 'SONAR_DB_USER', 'SONAR_DB_PASSWORD' }
if ($requiredKeys) {
    $envLines = if ($envFile -eq (Join-Path $repoRoot '.env')) { Get-Content $envFile } else { @() }
    foreach ($name in $requiredKeys) {
        if (-not ($envLines | Where-Object { $_ -match "^\s*$name\s*=\s*\S" })) {
            Write-Host "$name is not set in the repo-root .env (see .env.example)." -ForegroundColor Red
            exit 2
        }
    }
}

# P26: llmobs is heavy (ClickHouse + Langfuse) and needs MinIO on 127.0.0.1:9000. Refuse it next to the
# other heavy stacks and next to SonarQube, which owns the same host port as MinIO.
if ($Stack -eq 'llmobs') {
    $running = @(& docker ps --format '{{.Names}}' 2>$null)
    $obs2 = @($running | Where-Object { $_ -in @('rota-mimir', 'rota-jaeger', 'rota-otel-collector', 'rota-logstash', 'rota-kibana') })
    $quality = @($running | Where-Object { $_ -in @('rota-sonarqube', 'rota-sonar-db') })
    $kind = @(& docker ps --filter 'label=io.x-k8s.kind.cluster' --format '{{.Names}}' 2>$null | Where-Object { $_ })
    $refuse = @()
    if ($obs2) { $refuse += "obs2 is running ($($obs2 -join ', ')); stop it: scripts/dev-down.ps1 -Stack obs2" }
    if ($quality) { $refuse += "quality is running ($($quality -join ', ')); stop it: scripts/dev-down.ps1 -Stack quality" }
    if ($kind) { $refuse += "a kind cluster is running ($($kind -join ', ')); stop it: scripts/k8s-down.ps1" }
    if ($refuse) {
        Write-Host "Refusing -Stack llmobs: $($refuse -join '; ')." -ForegroundColor Red
        exit 2
    }
    $minioLive = $false
    try { $minioLive = (Invoke-WebRequest -Uri 'http://127.0.0.1:9000/minio/health/live' -TimeoutSec 5 -SkipHttpErrorCheck).StatusCode -eq 200 } catch { }
    if (-not $minioLive) {
        Write-Host 'Langfuse stores its blobs in MinIO: start it first with scripts/dev-up.ps1 -Stack minio.' -ForegroundColor Red
        exit 2
    }
}

# One-time P10 -> P11 migration: Kafka container from the old separate project "rota-kafka".
$kafkaProject = (& docker inspect --format '{{ index .Config.Labels "com.docker.compose.project" }}' rota-kafka 2>$null | Out-String).Trim()
if ($kafkaProject -eq 'rota-kafka') {
    Write-Host 'Found rota-kafka from the P10 project "rota-kafka"; moving it to project "rota" (volume kept).' -ForegroundColor Yellow
    # No -v / --volumes: rota-kafkadata stays and is reused.
    & docker compose -p rota-kafka -f (Join-Path $composeDir 'kafka.yml') down | Out-Host
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Stopping the old rota-kafka project failed (exit $LASTEXITCODE)." -ForegroundColor Red
        exit $LASTEXITCODE
    }
}

& docker compose --env-file $envFile @composeArgs @profileArgs up -d @services | Out-Host
if ($LASTEXITCODE -ne 0) {
    Write-Host "docker compose up failed (exit $LASTEXITCODE)." -ForegroundColor Red
    exit $LASTEXITCODE
}

foreach ($service in $services) {
    $t = $targets[$service]
    if (-not $t) { continue }   # one-shot helpers (kibana-setup) are checked below
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $health = ''
    while ((Get-Date) -lt $deadline) {
        if ($t.Url) {
            try {
                $probe = Invoke-WebRequest -Uri $t.Url -TimeoutSec 5 -SkipHttpErrorCheck
                $code = $probe.StatusCode
                $health = if ($code -ne 200) { "http $code" }
                          elseif ($t.Match -and -not "$($probe.Content)".Contains($t.Match)) { 'starting' }
                          else { 'healthy' }
            }
            catch { $health = 'unreachable' }
        }
        else {
            $health = (& docker inspect --format '{{.State.Health.Status}}' $t.Container 2>$null | Out-String).Trim()
        }
        if ($health -eq 'healthy') { break }
        Start-Sleep -Seconds 2
    }
    if ($health -ne 'healthy') {
        Write-Host "$($t.Container) not healthy after $TimeoutSeconds s (last status: '$health'). See: docker logs $($t.Container)" -ForegroundColor Red
        exit 1
    }
    Write-Host "$($t.Container) is healthy on $($t.Address)." -ForegroundColor Green
}
if ($services -contains 'kibana-setup') {
    # one-shot: started by "up" once Kibana is healthy; must exit 0 (data view rota-logs created)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $state = ''
    while ((Get-Date) -lt $deadline) {
        $state = (& docker inspect --format '{{.State.Status}} {{.State.ExitCode}}' rota-kibana-setup 2>$null | Out-String).Trim()
        if ($state -like 'exited *') { break }
        Start-Sleep -Seconds 2
    }
    if ($state -ne 'exited 0') {
        Write-Host "rota-kibana-setup did not create the Kibana data view (state '$state'). See: docker logs rota-kibana-setup" -ForegroundColor Red
        exit 1
    }
    Write-Host 'Kibana data view rota-logs is provisioned.' -ForegroundColor Green
}
if ($services -contains 'langfuse-bucket') {
    # one-shot: must have exited 0 (bucket "langfuse" exists in MinIO); web/worker depend on it.
    $state = (& docker inspect --format '{{.State.Status}} {{.State.ExitCode}}' rota-langfuse-bucket 2>$null | Out-String).Trim()
    if ($state -ne 'exited 0') {
        Write-Host "rota-langfuse-bucket did not create the MinIO bucket (state '$state'). See: docker logs rota-langfuse-bucket" -ForegroundColor Red
        exit 1
    }
    Write-Host 'Langfuse is up: UI http://127.0.0.1:3400 (user from LANGFUSE_INIT_USER_EMAIL in .env).' -ForegroundColor Green
}
if ($services -contains 'connect') {
    Write-Host 'Next: pwsh -NoProfile -File scripts/register-outbox-connector.ps1' -ForegroundColor Cyan
}
exit 0
