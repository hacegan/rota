#requires -Version 7.0
<#
.SYNOPSIS
  P27 chaos drill "kafka": Kafka killed mid-solve (broker frozen with docker pause).

.DESCRIPTION
  Expected: roster saved, outbox row stays unpublished while the broker is down, then the same event is published: no data loss.
  Runs the drill's tests (ChaosKafkaDownTest, module bootstrap) with the Maven wrapper; Docker is needed
  for the Testcontainers. Nothing outside throwaway containers is touched: no compose stack, no named volume.
  The same tests run in scripts/test.ps1 and are checked by scripts/verify.ps1 p27; this script runs one
  drill on its own. Exit code 0 = the drill passed.

.EXAMPLE
  pwsh -NoProfile -File scripts/chaos-kafka.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

Write-Host 'P27 chaos drill: kafka - Kafka killed mid-solve (broker frozen with docker pause)' -ForegroundColor Cyan
& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host 'Docker is not reachable (start Docker Desktop): the drill needs Testcontainers.' -ForegroundColor Red
    exit 2
}
Invoke-Mvnw -q -pl bootstrap -am "-Dtest=ChaosKafkaDownTest" '-Dsurefire.failIfNoSpecifiedTests=false' test
$exit = $LASTEXITCODE
if ($exit -eq 0) { Write-Host 'Drill kafka PASSED: roster saved, outbox row stays unpublished while the broker is down, then the same event is published: no data loss.' -ForegroundColor Green }
else { Write-Host "Drill kafka FAILED (exit $exit); see bootstrap/target/surefire-reports." -ForegroundColor Red }
exit $exit
