#requires -Version 7.0
<#
.SYNOPSIS
  Stop the local PostgreSQL, Kafka, Kafka Connect, Redis, Elasticsearch, MongoDB, RabbitMQ, the obs stacks and/or the quality stack started by scripts/dev-up.ps1. Keeps the data.

.DESCRIPTION
  Never removes volumes: no -v / --volumes is ever passed, so rota-pgdata, rota-kafkadata,
  rota-redisdata, rota-esdata, rota-mongodata, rota-rabbitdata and the obs volumes
  rota-prometheusdata, rota-lokidata, rota-tempodata, rota-grafanadata and the obs2 volumes
  rota-mimirdata, rota-jaegerdata, rota-logstashdata, rota-kibanadata and the quality volumes
  rota-sonardata, rota-sonarextensions, rota-sonarlogs, rota-sonardbdata (database, topics, offsets,
  Connect's config/offset/status topics and therefore the registered connector, cache, search index,
  job dossiers, job queues, metrics, logs, traces, Grafana state) survive. Deleting a volume is a
  destructive action and needs Samet's explicit ONAY (AGENTS.md); this script never does it.

  All ten compose files (project "rota") are always passed, with compose profile "quality" active so
  stop/rm/down also see the on-demand quality services; the model is complete:
    -Stack all           docker compose down                (all containers + network; volumes kept)
    -Stack elasticsearch stop + remove elasticsearch only   (P13)
    -Stack mongodb  stop + remove mongodb only               (P14)
    -Stack rabbitmq stop + remove rabbitmq only              (P14)
    -Stack jobs     stop + remove mongodb and rabbitmq       (P14)
    -Stack obs      stop + remove prometheus, loki, tempo, grafana (P16)
    -Stack obs2     stop + remove mimir, jaeger, otel-collector, logstash, kibana (P17)
    -Stack quality  stop + remove sonarqube and sonar-db     (P18)
    -Stack localstack stop + remove localstack only          (P23)
    -Stack minio    stop + remove minio only                 (P24)
    -Stack vector   stop + remove vector-db only             (P24)
    -Stack llmobs   stop + remove langfuse-web, langfuse-worker, langfuse-bucket, clickhouse, langfuse-redis,
                    langfuse-db (P26); MinIO and its bucket stay; volumes rota-langfusedbdata,
                    rota-langfuseredisdata, rota-clickhousedata, rota-clickhouselogs kept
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
  postgres | kafka | connect | redis | elasticsearch | mongodb | rabbitmq | jobs | obs | obs2 | quality | localstack | minio | vector | llmobs | all. Default postgres (P09 behaviour).

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-down.ps1
  pwsh -NoProfile -File scripts/dev-down.ps1 -Stack all
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'kafka', 'connect', 'redis', 'elasticsearch', 'mongodb', 'rabbitmq', 'jobs', 'obs', 'obs2', 'quality', 'localstack', 'minio', 'vector', 'llmobs', 'all')]
    [string]$Stack = 'postgres'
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
    # its image tag is not needed here: stop/rm/down never pull
    '-f', (Join-Path $composeDir 'elasticsearch.yml'),
    '-f', (Join-Path $composeDir 'mongodb.yml'),
    '-f', (Join-Path $composeDir 'rabbitmq.yml'),
    '-f', (Join-Path $composeDir 'obs.yml'),
    '-f', (Join-Path $composeDir 'obs2.yml'),
    '-f', (Join-Path $composeDir 'quality.yml'),
    '-f', (Join-Path $composeDir 'localstack.yml'),
    '-f', (Join-Path $composeDir 'minio.yml'),
    '-f', (Join-Path $composeDir 'vector.yml'),
    '-f', (Join-Path $composeDir 'llmobs.yml'),
    # P18: activating the profile starts nothing here (stop/rm/down only); it makes the quality services visible
    '--profile', 'quality')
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
    Write-Host 'All stopped; volumes rota-pgdata, rota-kafkadata, rota-redisdata, rota-esdata, rota-mongodata, rota-rabbitdata, rota-localstackdata, rota-miniodata, rota-vectordata, the obs, obs2, quality and llmobs volumes kept.' -ForegroundColor Green
    exit 0
}

$services = @{
    connect  = @('connect')
    redis    = @('redis')
    elasticsearch = @('elasticsearch')
    mongodb  = @('mongodb')
    rabbitmq = @('rabbitmq')
    jobs     = @('mongodb', 'rabbitmq')
    obs      = @('prometheus', 'loki', 'tempo', 'grafana')
    obs2     = @('kibana-setup', 'kibana', 'otel-collector', 'logstash', 'jaeger', 'mimir')
    quality  = @('sonarqube', 'sonar-db')
    localstack = @('localstack')
    minio    = @('minio')
    vector   = @('vector-db')
    llmobs   = @('langfuse-web', 'langfuse-worker', 'langfuse-bucket', 'clickhouse', 'langfuse-redis', 'langfuse-db')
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
