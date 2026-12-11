#requires -Version 7.0
<#
.SYNOPSIS
  P27 chaos drill "duplicates": duplicate delivery storm (one event id delivered 64 times at once).

.DESCRIPTION
  Expected: exactly one effect: one processed_event row, read model applied once.
  Runs the drill's tests (ChaosDuplicateDeliveryTest, module bootstrap) with the Maven wrapper; Docker is needed
  for the Testcontainers. Nothing outside throwaway containers is touched: no compose stack, no named volume.
  The same tests run in scripts/test.ps1 and are checked by scripts/verify.ps1 p27; this script runs one
  drill on its own. Exit code 0 = the drill passed.

.EXAMPLE
  pwsh -NoProfile -File scripts/chaos-duplicates.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

Write-Host 'P27 chaos drill: duplicates - duplicate delivery storm (one event id delivered 64 times at once)' -ForegroundColor Cyan
& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host 'Docker is not reachable (start Docker Desktop): the drill needs Testcontainers.' -ForegroundColor Red
    exit 2
}
Invoke-Mvnw -q -pl bootstrap -am "-Dtest=ChaosDuplicateDeliveryTest" '-Dsurefire.failIfNoSpecifiedTests=false' test
$exit = $LASTEXITCODE
if ($exit -eq 0) { Write-Host 'Drill duplicates PASSED: exactly one effect: one processed_event row, read model applied once.' -ForegroundColor Green }
else { Write-Host "Drill duplicates FAILED (exit $exit); see bootstrap/target/surefire-reports." -ForegroundColor Red }
exit $exit
