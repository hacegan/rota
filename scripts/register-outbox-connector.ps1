#requires -Version 7.0
<#
.SYNOPSIS
  Register (create or update) the Debezium outbox connector in the local Kafka Connect (P11).

.DESCRIPTION
  Reads platform/connect/outbox-connector.json, fills the __POSTGRES_*__ placeholders (database
  name, user and password from the repo-root .env; host and port as seen from the Connect
  container) and PUTs the config to Connect's REST API:
    PUT <ConnectUrl>/connectors/<Name>/config
  PUT is idempotent: the first call creates the connector, later calls update it.
  Then waits until the connector and its task report RUNNING.

  The password is never printed and never written to a file. Exit codes: 0 RUNNING;
  1 Connect rejected the config or the connector/task FAILED or did not start in time;
  2 missing prerequisites (.env, config file, Connect unreachable).

  Start the stack first: scripts/dev-up.ps1 -Stack connect. Run the API with
  rota.outbox.relay=cdc (scripts/run-api-postgres.ps1 -Events -Relay cdc), so the poller does not
  publish the same rows as well.

.PARAMETER ConnectUrl
  Kafka Connect REST base URL. Default http://localhost:8083.

.PARAMETER Name
  Connector name. Default rota-outbox.

.PARAMETER DatabaseHost
  PostgreSQL host as seen from the Connect container. Default postgres (compose service name).

.PARAMETER DatabasePort
  PostgreSQL port as seen from the Connect container. Default 5432.

.PARAMETER TimeoutSeconds
  How long to wait for RUNNING. Default 120.

.EXAMPLE
  pwsh -NoProfile -File scripts/dev-up.ps1 -Stack connect
  pwsh -NoProfile -File scripts/register-outbox-connector.ps1
#>
[CmdletBinding()]
param(
    [string]$ConnectUrl = 'http://localhost:8083',
    [string]$Name = 'rota-outbox',
    [string]$DatabaseHost = 'postgres',
    [int]$DatabasePort = 5432,
    [int]$TimeoutSeconds = 120
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot '.env'
$configFile = Join-Path $repoRoot 'platform\connect\outbox-connector.json'

if (-not (Test-Path $envFile -PathType Leaf)) {
    Write-Host '.env not found in the repo root. Copy .env.example to .env and set POSTGRES_PASSWORD.' -ForegroundColor Red
    exit 2
}
if (-not (Test-Path $configFile -PathType Leaf)) {
    Write-Host 'platform/connect/outbox-connector.json not found.' -ForegroundColor Red
    exit 2
}

# KEY=VALUE lines; blank lines and # comments ignored. Kept in this script's memory only.
$envValues = @{}
foreach ($line in Get-Content $envFile) {
    $trimmed = $line.Trim()
    if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }
    $eq = $trimmed.IndexOf('=')
    if ($eq -lt 1) { continue }
    $envValues[$trimmed.Substring(0, $eq).Trim()] = $trimmed.Substring($eq + 1).Trim().Trim('"')
}
foreach ($required in @('POSTGRES_DB', 'POSTGRES_USER', 'POSTGRES_PASSWORD')) {
    if (-not $envValues[$required]) {
        Write-Host "$required is not set in .env." -ForegroundColor Red
        exit 2
    }
}

$placeholders = @{
    '__POSTGRES_HOST__'     = $DatabaseHost
    '__POSTGRES_PORT__'     = [string]$DatabasePort
    '__POSTGRES_DB__'       = $envValues['POSTGRES_DB']
    '__POSTGRES_USER__'     = $envValues['POSTGRES_USER']
    '__POSTGRES_PASSWORD__' = $envValues['POSTGRES_PASSWORD']
}

# Replace placeholders in values (not in the raw text), then re-serialize: ConvertTo-Json escapes
# any special characters in the password correctly.
$config = Get-Content $configFile -Raw | ConvertFrom-Json -AsHashtable
foreach ($key in @($config.Keys)) {
    $value = [string]$config[$key]
    foreach ($placeholder in $placeholders.Keys) {
        $value = $value.Replace($placeholder, $placeholders[$placeholder])
    }
    $config[$key] = $value
}
$leftover = @($config.Values | Where-Object { $_ -match '__POSTGRES_[A-Z]+__' })
if ($leftover.Count -gt 0) {
    Write-Host 'outbox-connector.json still has unfilled placeholders.' -ForegroundColor Red
    exit 2
}
$body = $config | ConvertTo-Json -Depth 3

$base = $ConnectUrl.TrimEnd('/')
try {
    $response = Invoke-WebRequest -Method Put -Uri "$base/connectors/$Name/config" -ContentType 'application/json' `
        -Body $body -SkipHttpErrorCheck -UseBasicParsing
}
catch {
    Write-Host "Kafka Connect not reachable at $base ($($_.Exception.Message)). Start it: scripts/dev-up.ps1 -Stack connect" -ForegroundColor Red
    exit 2
}
if ($response.StatusCode -ne 200 -and $response.StatusCode -ne 201) {
    # Connect error bodies describe the rejected option; they do not echo the password.
    Write-Host "Connect rejected the config: HTTP $($response.StatusCode) $($response.Content)" -ForegroundColor Red
    exit 1
}
$verb = if ($response.StatusCode -eq 201) { 'created' } else { 'updated' }
Write-Host "Connector $Name $verb (HTTP $($response.StatusCode)); waiting for RUNNING..." -ForegroundColor Cyan

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$last = ''
while ((Get-Date) -lt $deadline) {
    try {
        $status = Invoke-RestMethod -Method Get -Uri "$base/connectors/$Name/status" -UseBasicParsing
        $connectorState = $status.connector.state
        $taskStates = @($status.tasks | ForEach-Object { $_.state })
        $last = "connector=$connectorState tasks=$($taskStates -join ',')"
        if ($connectorState -eq 'FAILED' -or $taskStates -contains 'FAILED') {
            $trace = @($status.tasks | Where-Object { $_.state -eq 'FAILED' } | ForEach-Object { $_.trace }) -join "`n"
            Write-Host "Connector $Name FAILED: $last" -ForegroundColor Red
            if ($trace) { Write-Host $trace }
            exit 1
        }
        if ($connectorState -eq 'RUNNING' -and $taskStates.Count -gt 0 -and -not ($taskStates | Where-Object { $_ -ne 'RUNNING' })) {
            Write-Host "Connector $Name is RUNNING ($last)." -ForegroundColor Green
            exit 0
        }
    }
    catch {
        $last = "status not available yet ($($_.Exception.Message))"
    }
    Start-Sleep -Seconds 2
}
Write-Host "Connector $Name not RUNNING after $TimeoutSeconds s ($last)." -ForegroundColor Red
exit 1
