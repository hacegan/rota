#requires -Version 7.0
<#
.SYNOPSIS
  P20: delete the kind cluster named "rota". Nothing else.

.DESCRIPTION
  The cluster name is fixed in this script (no parameter), so no other kind cluster, kube context or
  Docker resource can be targeted. If no cluster named "rota" exists, it does nothing and exits 0.
  Compose stacks and their volumes are not touched (they are not part of the cluster).

.EXAMPLE
  pwsh -NoProfile -File scripts/k8s-down.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$cluster = 'rota'

if (-not (Get-Command kind -ErrorAction SilentlyContinue)) {
    Write-Host 'kind not on PATH.' -ForegroundColor Red
    exit 2
}

$clusters = @(& kind get clusters 2>$null)
if ($clusters -notcontains $cluster) {
    Write-Host "No kind cluster named '$cluster'; nothing to delete." -ForegroundColor Yellow
    exit 0
}

& kind delete cluster --name $cluster | Out-Host
if ($LASTEXITCODE -ne 0) {
    Write-Host "kind delete cluster --name $cluster failed (exit $LASTEXITCODE)." -ForegroundColor Red
    exit $LASTEXITCODE
}
Write-Host "kind cluster '$cluster' deleted (other clusters untouched)." -ForegroundColor Green
exit 0
