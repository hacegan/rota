#requires -Version 7.0
<#
.SYNOPSIS
  Stop the local PostgreSQL and/or Kafka started by scripts/dev-up.ps1. Keeps the data.

.DESCRIPTION
  Runs docker compose down WITHOUT -v: the named volumes rota-pgdata and rota-kafkadata are never
  deleted, so the database, topics and offsets survive. Deleting a volume is a destructive action
  and needs Samet's explicit ONAY (AGENTS.md); this script never does it.

  The postgres compose file needs its variables only to parse; .env is used when present,
  otherwise .env.example (values are not used by "down"). kafka.yml needs no variables.

.PARAMETER Stack
  postgres | kafka | all. Default postgres (P09 behaviour).

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-down.ps1
  pwsh -NoProfile -File scripts/dev-down.ps1 -Stack all
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'kafka', 'all')]
    [string]$Stack = 'postgres'
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot '.env'
if (-not (Test-Path $envFile -PathType Leaf)) { $envFile = Join-Path $repoRoot '.env.example' }

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'docker not found on PATH.' -ForegroundColor Red
    exit 2
}

# Volumes are kept: no volume-removal flag is ever passed to "down".
if ($Stack -in @('kafka', 'all')) {
    & docker compose -f (Join-Path $repoRoot 'platform\compose\kafka.yml') down | Out-Host
    if ($LASTEXITCODE -ne 0) {
        Write-Host "docker compose down failed for Kafka (exit $LASTEXITCODE)." -ForegroundColor Red
        exit $LASTEXITCODE
    }
    Write-Host 'Kafka stopped; volume rota-kafkadata kept.' -ForegroundColor Green
}
if ($Stack -in @('postgres', 'all')) {
    & docker compose --env-file $envFile -f (Join-Path $repoRoot 'platform\compose\postgres.yml') down | Out-Host
    if ($LASTEXITCODE -ne 0) {
        Write-Host "docker compose down failed for PostgreSQL (exit $LASTEXITCODE)." -ForegroundColor Red
        exit $LASTEXITCODE
    }
    Write-Host 'PostgreSQL stopped; volume rota-pgdata kept.' -ForegroundColor Green
}
exit 0
