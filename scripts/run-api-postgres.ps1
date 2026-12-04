#requires -Version 7.0
<#
.SYNOPSIS
  Start the Rota REST API with Spring profile "postgres" (rosters stored in PostgreSQL).

.DESCRIPTION
  Dot-sources scripts/env.ps1, loads POSTGRES_* from the repo-root .env into this process only
  (never printed, never written anywhere), packages the modules with the Maven wrapper (tests
  skipped; never 'clean') unless -SkipBuild, then runs the bootstrap jar with
  --spring.profiles.active=postgres. Start the database first: scripts/dev-up.ps1.
  Flyway migrates the schema on startup. Stop with Ctrl+C.

.PARAMETER Port
  HTTP port. Default 8080.

.PARAMETER SkipBuild
  Run the existing bootstrap jar without packaging first.

.PARAMETER Events
  P10: also activate Spring profile "events" (outbox + Kafka relay). Start Kafka first:
  scripts/dev-up.ps1 -Stack all. KAFKA_BOOTSTRAP_SERVERS / ROTA_EVENTS_TOPIC / ROTA_OUTBOX_RELAY
  are read from .env when present (defaults localhost:9092 / rota.Roster.events / polling).

.PARAMETER Relay
  P11, with -Events: polling (P10 poller, default) or cdc (Debezium publishes, poller off).
  Overrides ROTA_OUTBOX_RELAY from .env. For cdc start the stack with scripts/dev-up.ps1 -Stack
  connect and register the connector with scripts/register-outbox-connector.ps1.

.PARAMETER Projection
  P12: also activate Spring profile "projection" (Kafka consumer -> read_roster, Redis cache,
  GET /api/read/rosters/{id}). Start Kafka and Redis first: scripts/dev-up.ps1 -Stack all, then
  -Stack redis. REDIS_HOST / REDIS_PORT are read from .env when present (localhost / 6379).

.PARAMETER Search
  P13: also activate Spring profile "search" (own Kafka consumer group -> Elasticsearch index
  rota-rosters, GET /api/search/rosters, POST /api/search/reindex). Start Kafka and Elasticsearch
  first: scripts/dev-up.ps1 -Stack all, then -Stack elasticsearch. ELASTICSEARCH_URL is read from
  .env when present (http://localhost:9200). Reindex reads the P12 read model: add -Projection.

.PARAMETER Jobs
  P14: also activate Spring profile "jobs" (async solve/repair jobs over RabbitMQ, dossiers in
  MongoDB; POST /api/jobs/solve|repair, GET /api/jobs/{id}, GET /api/jobs/dlq). Start them first:
  scripts/dev-up.ps1 -Stack jobs. RABBITMQ_DEFAULT_USER / RABBITMQ_DEFAULT_PASSWORD (and optional
  RABBITMQ_HOST / RABBITMQ_PORT / MONGODB_URI) are read from .env.

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack jobs
  pwsh -NoProfile -File scripts/run-api-postgres.ps1 -Jobs

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack all
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack elasticsearch
  pwsh -NoProfile -File scripts/run-api-postgres.ps1 -Events -Search

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack all
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack redis
  pwsh -NoProfile -File scripts/run-api-postgres.ps1 -Events -Projection

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1
  pwsh -NoProfile -File scripts/run-api-postgres.ps1

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack all
  pwsh -NoProfile -File scripts/run-api-postgres.ps1 -Events

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack connect
  pwsh -NoProfile -File scripts/register-outbox-connector.ps1
  pwsh -NoProfile -File scripts/run-api-postgres.ps1 -Events -Relay cdc
#>
[CmdletBinding()]
param(
    [int]$Port = 8080,
    [switch]$SkipBuild,
    [switch]$Events,
    [switch]$Projection,
    [switch]$Search,
    [switch]$Jobs,
    [ValidateSet('polling', 'cdc')]
    [string]$Relay = ''
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot '.env'

if (-not (Test-Path $envFile -PathType Leaf)) {
    Write-Host '.env not found in the repo root. Copy .env.example to .env and set POSTGRES_PASSWORD.' -ForegroundColor Red
    exit 2
}

# KEY=VALUE lines; blank lines and # comments ignored. Process scope only.
foreach ($line in Get-Content $envFile) {
    $trimmed = $line.Trim()
    if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }
    $eq = $trimmed.IndexOf('=')
    if ($eq -lt 1) { continue }
    $name = $trimmed.Substring(0, $eq).Trim()
    $value = $trimmed.Substring($eq + 1).Trim().Trim('"')
    if ($name -like 'POSTGRES_*' -or $name -in @('KAFKA_BOOTSTRAP_SERVERS', 'ROTA_EVENTS_TOPIC', 'ROTA_OUTBOX_RELAY', 'REDIS_HOST', 'REDIS_PORT', 'ELASTICSEARCH_URL', 'MONGODB_URI', 'RABBITMQ_HOST', 'RABBITMQ_PORT', 'RABBITMQ_DEFAULT_USER', 'RABBITMQ_DEFAULT_PASSWORD')) {
        [Environment]::SetEnvironmentVariable($name, $value, 'Process')
    }
}
foreach ($required in @('POSTGRES_DB', 'POSTGRES_USER', 'POSTGRES_PASSWORD')) {
    if (-not [Environment]::GetEnvironmentVariable($required, 'Process')) {
        Write-Host "$required is not set in .env." -ForegroundColor Red
        exit 2
    }
}

if (-not $SkipBuild) {
    # Invoke-Mvnw (scripts/env.ps1): mvnw.cmd on Windows, ./mvnw on Linux
    Invoke-Mvnw -q -DskipTests package
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Build failed (exit $LASTEXITCODE)." -ForegroundColor Red
        exit $LASTEXITCODE
    }
}

$jar = Get-ChildItem (Join-Path $repoRoot 'bootstrap/target') -Filter 'rota-bootstrap-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike '*.original' } |
    Select-Object -First 1
if (-not $jar) {
    Write-Host 'bootstrap/target/rota-bootstrap-*.jar not found; run without -SkipBuild.' -ForegroundColor Red
    exit 2
}

$fixtures = Join-Path $repoRoot 'fixtures'
$profiles = if ($Events) { 'postgres,events' } else { 'postgres' }
if ($Projection) { $profiles += ',projection' }
if ($Search) { $profiles += ',search' }
if ($Jobs) { $profiles += ',jobs' }
Write-Host ("Starting {0} (profile {1}, database {2} on localhost:5432) on http://localhost:{3}" -f `
        $jar.Name, $profiles, $env:POSTGRES_DB, $Port) -ForegroundColor Cyan
$javaArgs = @('-jar', $jar.FullName, "--server.port=$Port", "--rota.fixtures-dir=$fixtures", "--spring.profiles.active=$profiles")
if ($Events -and $Relay) {
    $javaArgs += "--rota.outbox.relay=$Relay"
    Write-Host "Outbox relay: $Relay" -ForegroundColor Cyan
}
& java @javaArgs
exit $LASTEXITCODE
