#requires -Version 7.0
<#
.SYNOPSIS
  Run the Rota edge gateway (P27) in the foreground: 127.0.0.1:8088 -> API 127.0.0.1:8080.

.DESCRIPTION
  Dot-sources scripts/env.ps1, then starts gateway/target/rota-gateway-*.jar with Spring profile
  "gateway" (routes, Redis rate limit, size limit, security headers, circuit breaker, correlation id).
  Loopback only: the gateway refuses to listen on or forward to anything but this machine.

  Needs: the jar (scripts/build.ps1), Redis for the rate-limit counters (scripts/dev-up.ps1 -Stack redis;
  without Redis the limiter fails open and marks responses X-RateLimit-Status: degraded), and the API on
  8080 (scripts/run-api.ps1) for the route to answer.

.PARAMETER ApiUri
  Downstream API. Default http://127.0.0.1:8080. Must be loopback.

.PARAMETER Port
  Gateway port on 127.0.0.1. Default 8088.

.EXAMPLE
  pwsh -NoProfile -File scripts/run-gateway.ps1
  curl.exe -i http://127.0.0.1:8088/api/health
#>
[CmdletBinding()]
param(
    [string]$ApiUri = 'http://127.0.0.1:8080',
    [int]$Port = 8088
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$jar = Get-ChildItem (Join-Path $repoRoot 'gateway/target') -Filter 'rota-gateway-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike '*.original' } | Select-Object -First 1
if (-not $jar) {
    Write-Host 'gateway/target/rota-gateway-*.jar not found; run scripts/build.ps1 first.' -ForegroundColor Red
    exit 2
}
$apiHost = ([uri]$ApiUri).Host
if ($apiHost -notin @('127.0.0.1', 'localhost', '::1', '[::1]')) {
    Write-Host "ApiUri must be loopback (P27), was $apiHost." -ForegroundColor Red
    exit 2
}
$redis = [System.Net.Sockets.TcpClient]::new()
try { $redisUp = $redis.ConnectAsync('127.0.0.1', 6379).Wait(500) -and $redis.Connected } catch { $redisUp = $false } finally { $redis.Dispose() }
if (-not $redisUp) {
    Write-Host 'Redis is not on 127.0.0.1:6379: the rate limit will fail open (scripts/dev-up.ps1 -Stack redis).' -ForegroundColor Yellow
}

Write-Host "Gateway on http://127.0.0.1:$Port -> $ApiUri (Ctrl+C to stop)" -ForegroundColor Cyan
& java -jar $jar.FullName --spring.profiles.active=gateway "--server.port=$Port" "--rota.gateway.api-uri=$ApiUri"
exit $LASTEXITCODE
