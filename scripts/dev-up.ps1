#requires -Version 7.0
<#
.SYNOPSIS
  Start the local PostgreSQL, Kafka, Kafka Connect, Redis, Elasticsearch, MongoDB and/or RabbitMQ and wait until they are healthy.

.DESCRIPTION
  platform/compose/postgres.yml, kafka.yml, connect.yml, redis.yml, elasticsearch.yml, mongodb.yml,
  rabbitmq.yml and obs.yml form one compose project ("rota"). This script always passes all eight files and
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
  postgres | kafka | all | connect | redis | elasticsearch | mongodb | rabbitmq | jobs | obs. Default postgres.

.PARAMETER TimeoutSeconds
  How long to wait for each container healthcheck. Default 180.

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack connect
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack jobs
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'kafka', 'all', 'connect', 'redis', 'elasticsearch', 'mongodb', 'rabbitmq', 'jobs', 'obs')]
    [string]$Stack = 'postgres',
    [int]$TimeoutSeconds = 180
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$composeDir = Join-Path $repoRoot 'platform\compose'
$composeArgs = @(
    '-f', (Join-Path $composeDir 'postgres.yml'),
    '-f', (Join-Path $composeDir 'kafka.yml'),
    '-f', (Join-Path $composeDir 'connect.yml'),
    '-f', (Join-Path $composeDir 'redis.yml'),
    '-f', (Join-Path $composeDir 'elasticsearch.yml'),
    '-f', (Join-Path $composeDir 'mongodb.yml'),
    '-f', (Join-Path $composeDir 'rabbitmq.yml'),
    '-f', (Join-Path $composeDir 'obs.yml'))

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
}[$Stack]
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

# RabbitMQ: the user and password come only from .env (rabbitmq.yml has empty defaults so other stacks parse).
if ($services -contains 'rabbitmq') {
    $envLines = if ($envFile -eq (Join-Path $repoRoot '.env')) { Get-Content $envFile } else { @() }
    foreach ($name in @('RABBITMQ_DEFAULT_USER', 'RABBITMQ_DEFAULT_PASSWORD')) {
        if (-not ($envLines | Where-Object { $_ -match "^\s*$name\s*=\s*\S" })) {
            Write-Host "$name is not set in the repo-root .env (see .env.example)." -ForegroundColor Red
            exit 2
        }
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

& docker compose --env-file $envFile @composeArgs up -d @services | Out-Host
if ($LASTEXITCODE -ne 0) {
    Write-Host "docker compose up failed (exit $LASTEXITCODE)." -ForegroundColor Red
    exit $LASTEXITCODE
}

foreach ($service in $services) {
    $t = $targets[$service]
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $health = ''
    while ((Get-Date) -lt $deadline) {
        $health = (& docker inspect --format '{{.State.Health.Status}}' $t.Container 2>$null | Out-String).Trim()
        if ($health -eq 'healthy') { break }
        Start-Sleep -Seconds 2
    }
    if ($health -ne 'healthy') {
        Write-Host "$($t.Container) not healthy after $TimeoutSeconds s (last status: '$health'). See: docker logs $($t.Container)" -ForegroundColor Red
        exit 1
    }
    Write-Host "$($t.Container) is healthy on $($t.Address)." -ForegroundColor Green
}
if ($services -contains 'connect') {
    Write-Host 'Next: pwsh -NoProfile -File scripts/register-outbox-connector.ps1' -ForegroundColor Cyan
}
exit 0
