#requires -Version 7.0
<#
.SYNOPSIS
  Start the local PostgreSQL, Kafka, Kafka Connect, Redis and/or Elasticsearch and wait until they are healthy.

.DESCRIPTION
  platform/compose/postgres.yml, kafka.yml, connect.yml, redis.yml and elasticsearch.yml form one
  compose project ("rota"). This script always passes all five files and starts only the services
  of -Stack:
    postgres  (default, P09)  postgres            127.0.0.1:5432, volume rota-pgdata
    kafka     (P10)           kafka               127.0.0.1:9092, volume rota-kafkadata
    all       (P10)           postgres + kafka
    connect   (P11)           postgres + kafka + connect (Debezium, 127.0.0.1:8083)
    redis     (P12)           redis               127.0.0.1:6379, volume rota-redisdata
    elasticsearch (P13)       elasticsearch       127.0.0.1:9200, volume rota-esdata (DEV ONLY, security off)
  For the P12 read side (profile projection) run -Stack all, then -Stack redis; for P13 search,
  -Stack all, then -Stack elasticsearch. The Elasticsearch image tag is read from VERSIONS.md
  (row `elasticsearch`) and passed as ELASTICSEARCH_TAG; without that row -Stack elasticsearch stops.
  Stacks with postgres need the repo-root .env (copy .env.example to .env first; never commit
  .env). -Stack kafka uses .env when present, else .env.example (its values are then unused).

  After -Stack connect, register the outbox connector: scripts/register-outbox-connector.ps1.

  One-time migration from P10: Kafka used to run in its own project "rota-kafka". If a container
  from that project is found, it is stopped and removed with "docker compose -p rota-kafka down"
  (never -v): the volume rota-kafkadata is kept and reused by project "rota".

  Volumes survive scripts/dev-down.ps1. The first run pulls the images.

.PARAMETER Stack
  postgres | kafka | all | connect | redis | elasticsearch. Default postgres.

.PARAMETER TimeoutSeconds
  How long to wait for each container healthcheck. Default 180.

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack connect
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'kafka', 'all', 'connect', 'redis', 'elasticsearch')]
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
    '-f', (Join-Path $composeDir 'elasticsearch.yml'))

$services = @{
    postgres      = @('postgres')
    kafka         = @('kafka')
    all           = @('postgres', 'kafka')
    connect       = @('postgres', 'kafka', 'connect')
    redis         = @('redis')
    elasticsearch = @('elasticsearch')
}[$Stack]
$targets = @{
    postgres      = @{ Container = 'rota-postgres'; Address = '127.0.0.1:5432' }
    kafka         = @{ Container = 'rota-kafka'; Address = '127.0.0.1:9092' }
    connect       = @{ Container = 'rota-connect'; Address = 'http://127.0.0.1:8083' }
    redis         = @{ Container = 'rota-redis'; Address = '127.0.0.1:6379' }
    elasticsearch = @{ Container = 'rota-elasticsearch'; Address = 'http://127.0.0.1:9200' }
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
