#requires -Version 7.0
<#
.SYNOPSIS
  Stop the local PostgreSQL, Kafka, Kafka Connect, Redis and/or Elasticsearch started by scripts/dev-up.ps1. Keeps the data.

.DESCRIPTION
  Never removes volumes: no -v / --volumes is ever passed, so rota-pgdata, rota-kafkadata,
  rota-redisdata and rota-esdata (database, topics, offsets, Connect's config/offset/status topics
  and therefore the registered connector, cache, search index) survive. Deleting a volume is a
  destructive action and needs Samet's explicit ONAY (AGENTS.md); this script never does it.

  All five compose files (project "rota") are always passed, so the model is complete:
    -Stack all           docker compose down                (all containers + network; volumes kept)
    -Stack elasticsearch stop + remove elasticsearch only   (P13)
    -Stack redis    stop + remove redis only                 (P12)
    -Stack connect  stop + remove connect only
    -Stack kafka    stop + remove connect and kafka          (connect cannot run without Kafka)
    -Stack postgres stop + remove connect and postgres       (connect cannot run without PostgreSQL)
  "rm -s -f <service>" removes containers only; it never touches named volumes.

  The compose files need their variables only to parse; .env is used when present, otherwise
  .env.example (values are not used by stop/rm/down).

  The Debezium replication slot rota_outbox stays in PostgreSQL while Connect is stopped, so the
  WAL is retained until Connect resumes (QUESTIONS.md P11 T6).

.PARAMETER Stack
  postgres | kafka | connect | redis | elasticsearch | all. Default postgres (P09 behaviour).

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-down.ps1
  pwsh -NoProfile -File scripts/dev-down.ps1 -Stack all
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'kafka', 'connect', 'redis', 'elasticsearch', 'all')]
    [string]$Stack = 'postgres'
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
    # its image tag is not needed here: stop/rm/down never pull
    '-f', (Join-Path $composeDir 'elasticsearch.yml'))
$envFile = Join-Path $repoRoot '.env'
if (-not (Test-Path $envFile -PathType Leaf)) { $envFile = Join-Path $repoRoot '.env.example' }

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'docker not found on PATH.' -ForegroundColor Red
    exit 2
}

# Volumes are kept: no volume-removal flag is ever passed to "down" or "rm".
if ($Stack -eq 'all') {
    & docker compose --env-file $envFile @composeArgs down | Out-Host
    if ($LASTEXITCODE -ne 0) {
        Write-Host "docker compose down failed (exit $LASTEXITCODE)." -ForegroundColor Red
        exit $LASTEXITCODE
    }
    Write-Host 'All stopped; volumes rota-pgdata, rota-kafkadata, rota-redisdata and rota-esdata kept.' -ForegroundColor Green
    exit 0
}

$services = @{
    connect  = @('connect')
    redis    = @('redis')
    elasticsearch = @('elasticsearch')
    kafka    = @('connect', 'kafka')
    postgres = @('connect', 'postgres')
}[$Stack]
& docker compose --env-file $envFile @composeArgs rm -s -f @services | Out-Host
if ($LASTEXITCODE -ne 0) {
    Write-Host "docker compose rm failed for $($services -join ', ') (exit $LASTEXITCODE)." -ForegroundColor Red
    exit $LASTEXITCODE
}
Write-Host "Stopped $($services -join ', '); volumes kept." -ForegroundColor Green
exit 0
