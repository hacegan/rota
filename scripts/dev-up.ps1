#requires -Version 7.0
<#
.SYNOPSIS
  Start the local PostgreSQL and/or Kafka and wait until they are healthy.

.DESCRIPTION
  -Stack postgres (default, P09 behaviour): platform/compose/postgres.yml, using the repo-root .env
  (copy .env.example to .env first; never commit .env) through docker compose --env-file. Data
  lives in the named volume rota-pgdata.

  -Stack kafka (P10): platform/compose/kafka.yml, single-node KRaft broker on 127.0.0.1:9092.
  Needs no .env. Data lives in the named volume rota-kafkadata.

  -Stack all: both. Volumes survive scripts/dev-down.ps1. The first run pulls the images.

.PARAMETER Stack
  postgres | kafka | all. Default postgres.

.PARAMETER TimeoutSeconds
  How long to wait for each container healthcheck. Default 120.

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack all
#>
[CmdletBinding()]
param(
    [ValidateSet('postgres', 'kafka', 'all')]
    [string]$Stack = 'postgres',
    [int]$TimeoutSeconds = 120
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot '.env'

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'docker not found on PATH.' -ForegroundColor Red
    exit 2
}

$targets = @()
if ($Stack -in @('postgres', 'all')) {
    if (-not (Test-Path $envFile -PathType Leaf)) {
        Write-Host '.env not found in the repo root. Copy .env.example to .env and set POSTGRES_PASSWORD.' -ForegroundColor Red
        exit 2
    }
    $targets += [pscustomobject]@{
        Name = 'PostgreSQL'; File = (Join-Path $repoRoot 'platform\compose\postgres.yml')
        Container = 'rota-postgres'; Address = '127.0.0.1:5432'; UseEnv = $true
    }
}
if ($Stack -in @('kafka', 'all')) {
    $targets += [pscustomobject]@{
        Name = 'Kafka'; File = (Join-Path $repoRoot 'platform\compose\kafka.yml')
        Container = 'rota-kafka'; Address = '127.0.0.1:9092'; UseEnv = $false
    }
}

foreach ($t in $targets) {
    if ($t.UseEnv) {
        & docker compose --env-file $envFile -f $t.File up -d | Out-Host
    } else {
        & docker compose -f $t.File up -d | Out-Host
    }
    if ($LASTEXITCODE -ne 0) {
        Write-Host "docker compose up failed for $($t.Name) (exit $LASTEXITCODE)." -ForegroundColor Red
        exit $LASTEXITCODE
    }
}

foreach ($t in $targets) {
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
exit 0
