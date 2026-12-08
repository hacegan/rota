#requires -Version 7.0
<#
.SYNOPSIS
  P21: install Istio in ambient mode into the kind cluster "rota" and enroll namespace rota (ADR 0008).

.DESCRIPTION
  1. Tools on PATH (helm, kubectl); context kind-rota reachable (run scripts/k8s-up.ps1 -Istio, or
     scripts/k8s-up.ps1 first). Every helm and kubectl call is pinned to context kind-rota.
  2. Pins from VERSIONS.md: the Istio charts base, istiod, cni and ztunnel. All four must be the same
     GA version (X.Y.Z); nothing is hardcoded here.
  3. helm upgrade --install from https://istio-release.storage.googleapis.com/charts (no `helm repo add`,
     repo-local Helm config + cache like k8s-up.ps1), namespace istio-system, in the order of the Istio
     ambient Helm guide: base -> istiod (profile ambient) -> cni (profile ambient) -> ztunnel.
     Ambient only: no sidecar injector is used, and no namespace is labelled for sidecar injection.
  4. Waits until istiod, the istio-cni-node DaemonSet and the ztunnel DaemonSet are rolled out.
  5. Namespace rota: created if missing, refused if it carries the sidecar-injection label, then
     labelled istio.io/dataplane-mode=ambient (ztunnel then carries its pod traffic over mTLS).
  Idempotent: running it again converges.

.PARAMETER TimeoutSeconds
  How long to wait for each rollout. Default 300.

.EXAMPLE
  pwsh -NoProfile -File scripts/istio-up.ps1
#>
[CmdletBinding()]
param(
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$ctx = 'kind-rota'
$istioNamespace = 'istio-system'
$appNamespace = 'rota'
$chartRepo = 'https://istio-release.storage.googleapis.com/charts'

function Stop-WithError {
    param([string]$Message, [int]$Code = 1)
    Write-Host $Message -ForegroundColor Red
    exit $Code
}

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

# --- 1. tools and cluster ---
foreach ($tool in @('helm', 'kubectl')) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { Stop-WithError "$tool not on PATH." 2 }
}
& kubectl --context $ctx get nodes | Out-Host
if ($LASTEXITCODE -ne 0) { Stop-WithError "context $ctx is not reachable (start the cluster with scripts/k8s-up.ps1)." 2 }

# --- 2. pins (VERSIONS.md "P21 - Istio and test tooling versions") ---
$versions = [ordered]@{}
foreach ($name in @('base', 'istiod', 'cni', 'ztunnel')) { $versions[$name] = Get-VersionsValue $name }
$missing = @($versions.Keys | Where-Object { -not $versions[$_] })
if ($missing.Count -gt 0) { Stop-WithError "VERSIONS.md lacks the Istio chart row(s): $($missing -join ', ')." 2 }
$distinct = @($versions.Values | Sort-Object -Unique)
if ($distinct.Count -ne 1 -or $distinct[0] -notmatch '^\d+\.\d+\.\d+$') {
    Stop-WithError ("Istio charts must share one GA version in VERSIONS.md; found {0}." -f (($versions.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ', ')) 2
}
$istioVersion = $distinct[0]
Write-Host "Istio $istioVersion (ambient) into context $ctx" -ForegroundColor Cyan

# --- 3. charts (same hermetic Helm repo state as k8s-up.ps1, QUESTIONS.md P20 K12) ---
$env:HELM_REPOSITORY_CONFIG = Join-Path $repoRoot 'target/helm/repositories.yaml'
$env:HELM_REPOSITORY_CACHE = Join-Path $repoRoot 'target/helm/repository'
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $env:HELM_REPOSITORY_CONFIG) | Out-Null

$releases = @(
    @{ Release = 'istio-base'; Chart = 'base'; Set = @() }
    @{ Release = 'istiod'; Chart = 'istiod'; Set = @('--set', 'profile=ambient') }
    @{ Release = 'istio-cni'; Chart = 'cni'; Set = @('--set', 'profile=ambient') }
    @{ Release = 'ztunnel'; Chart = 'ztunnel'; Set = @() }
)
foreach ($r in $releases) {
    $helmArgs = @('upgrade', '--install', $r.Release, $r.Chart, '--repo', $chartRepo, '--version', $versions[$r.Chart],
        '--kube-context', $ctx, '--namespace', $istioNamespace, '--create-namespace') + $r.Set + @('--wait', '--timeout', '10m')
    & helm @helmArgs | Out-Host
    if ($LASTEXITCODE -ne 0) { Stop-WithError "helm install of Istio chart $($r.Chart) $istioVersion failed (exit $LASTEXITCODE)." }
}

# --- 4. readiness ---
foreach ($workload in @('deployment/istiod', 'daemonset/istio-cni-node', 'daemonset/ztunnel')) {
    & kubectl --context $ctx -n $istioNamespace rollout status $workload "--timeout=${TimeoutSeconds}s" | Out-Host
    if ($LASTEXITCODE -ne 0) { Stop-WithError "$istioNamespace/$workload not ready within $TimeoutSeconds s." }
}

# --- 5. namespace rota joins the ambient mesh (no sidecars) ---
& kubectl --context $ctx create namespace $appNamespace --dry-run=client -o yaml | & kubectl --context $ctx apply -f - | Out-Host
if ($LASTEXITCODE -ne 0) { Stop-WithError "namespace $appNamespace could not be applied." }
$labels = (& kubectl --context $ctx get namespace $appNamespace -o json | Out-String | ConvertFrom-Json).metadata.labels
if ($labels -and $labels.PSObject.Properties.Name -contains 'istio-injection') {
    Stop-WithError "namespace $appNamespace carries the sidecar-injection label (istio-injection); ambient only (ADR 0008). Remove it first." 2
}
& kubectl --context $ctx label namespace $appNamespace istio.io/dataplane-mode=ambient --overwrite | Out-Host
if ($LASTEXITCODE -ne 0) { Stop-WithError "could not label namespace $appNamespace for ambient." }

Write-Host "Istio $istioVersion ambient ready (istiod, istio-cni-node, ztunnel); namespace $appNamespace is istio.io/dataplane-mode=ambient." -ForegroundColor Green
exit 0
