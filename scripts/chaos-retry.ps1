#requires -Version 7.0
<#
.SYNOPSIS
  P27 chaos drill "retry": retry amplification across gateway, mesh and app layers.

.DESCRIPTION
  Expected: factor 1: one upstream attempt per client request; no mesh L7 retries; no retry in front of the store.
  Runs the drill's tests (RetryAmplificationTest, GatewayBreakerTest, module gateway) with the Maven wrapper; Docker is needed
  for the Testcontainers. Nothing outside throwaway containers is touched: no compose stack, no named volume.
  The same tests run in scripts/test.ps1 and are checked by scripts/verify.ps1 p27; this script runs one
  drill on its own. Exit code 0 = the drill passed.

.EXAMPLE
  pwsh -NoProfile -File scripts/chaos-retry.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

Write-Host 'P27 chaos drill: retry - retry amplification across gateway, mesh and app layers' -ForegroundColor Cyan
& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host 'Docker is not reachable (start Docker Desktop): the drill needs Testcontainers.' -ForegroundColor Red
    exit 2
}
Invoke-Mvnw -q -pl gateway -am "-Dtest=RetryAmplificationTest,GatewayBreakerTest" '-Dsurefire.failIfNoSpecifiedTests=false' test
$exit = $LASTEXITCODE
if ($exit -eq 0) { Write-Host 'Drill retry PASSED: factor 1: one upstream attempt per client request; no mesh L7 retries; no retry in front of the store.' -ForegroundColor Green }
else { Write-Host "Drill retry FAILED (exit $exit); see gateway/target/surefire-reports." -ForegroundColor Red }
exit $exit
