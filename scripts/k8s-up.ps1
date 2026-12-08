#requires -Version 7.0
<#
.SYNOPSIS
  P20: start the local kind cluster "rota", install Argo CD and let it sync the Rota chart from Git.

.DESCRIPTION
  1. Tools on PATH (docker, kind, helm, kubectl) and Docker running. Pins from VERSIONS.md: the argo-cd
     chart version; deploy/kind/kind-config.yaml must use the VERSIONS.md kindest/node tag.
  2. Refuses to start while a heavy compose stack runs (obs2: mimir, jaeger, logstash, otel-collector,
     kibana; quality: sonarqube, sonar-db). Stop them with scripts/dev-down.ps1 -Stack obs2|quality.
  3. kind cluster "rota" from deploy/kind/kind-config.yaml (reused if it already exists). Every kubectl
     and helm call below is pinned to context kind-rota; no other cluster or context is touched.
  4. Argo CD: helm upgrade --install from https://argoproj.github.io/argo-helm at the pinned chart
     version, values deploy/argocd/argocd-values.yaml (RBAC default read-only). No `helm repo add`.
  5. Namespace "rota" and Secret "rota-postgres" (POSTGRES_DB/USER/PASSWORD; random password, never
     printed, never written to disk or Git). An existing Secret is kept.
  6. AppProject + Application (deploy/argocd/). -Revision patches the Application's targetRevision.
  7. Waits until the Application is Synced and Healthy.

  -Istio (P21, ADR 0008): order kind -> Istio -> Argo CD -> app. After step 3 it runs scripts/istio-up.ps1
  (Istio ambient from the VERSIONS.md charts, namespace rota labelled istio.io/dataplane-mode=ambient),
  and step 6 sets the Application's Helm parameter istioTest.enabled=true (test ServiceAccounts and the
  principal-scoped AuthorizationPolicy on rota-api). With it, the API NodePort on 127.0.0.1:30080 is
  refused by the policy (plaintext from the host has no mesh identity); use an in-cluster client.

  Argo CD pulls the chart from GitHub (https://github.com/hacegan/rota.git, path deploy/helm/rota), so the
  revision must be pushed first. Idempotent: running it again reuses the cluster and converges.

.PARAMETER Revision
  Git revision Argo CD syncs (branch, tag or commit). Default main.

.PARAMETER TimeoutSeconds
  How long to wait for Synced + Healthy. Default 900.

.PARAMETER Istio
  Install Istio ambient before Argo CD and enable the chart's istioTest resources (P21).

.EXAMPLE
  pwsh -NoProfile -File scripts/k8s-up.ps1
  pwsh -NoProfile -File scripts/k8s-up.ps1 -Revision my-branch
  pwsh -NoProfile -File scripts/k8s-up.ps1 -Istio
#>
[CmdletBinding()]
param(
    [string]$Revision = 'main',
    [int]$TimeoutSeconds = 900,
    [switch]$Istio
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$cluster = 'rota'
$ctx = "kind-$cluster"
$namespace = 'rota'
$secretName = 'rota-postgres'
$kindConfig = Join-Path $repoRoot 'deploy/kind/kind-config.yaml'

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

# --- 1. tools and pins ---
foreach ($tool in @('docker', 'kind', 'helm', 'kubectl')) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { Stop-WithError "$tool not on PATH." 2 }
}
& docker info *> $null
if ($LASTEXITCODE -ne 0) { Stop-WithError 'Docker daemon not reachable (start Docker Desktop).' 2 }

$argoChart = Get-VersionsValue 'argo-cd'
$nodeTag = Get-VersionsValue 'kindest/node'
if (-not $argoChart -or -not $nodeTag) { Stop-WithError 'VERSIONS.md lacks the argo-cd chart or the kindest/node row (P20).' 2 }
if (-not (Get-Content $kindConfig -Raw).Contains("kindest/node:$nodeTag")) {
    Stop-WithError "deploy/kind/kind-config.yaml does not use kindest/node:$nodeTag (VERSIONS.md)." 2
}

# --- 2. heavy compose stacks must be down (memory) ---
$heavy = [ordered]@{
    obs2    = @('rota-mimir', 'rota-jaeger', 'rota-logstash', 'rota-otel-collector', 'rota-kibana', 'rota-kibana-setup')
    quality = @('rota-sonarqube', 'rota-sonar-db')
}
$running = @(& docker ps --format '{{.Names}}')
$busy = @(foreach ($stack in $heavy.Keys) {
        $hit = @($heavy[$stack] | Where-Object { $running -contains $_ })
        if ($hit.Count -gt 0) { "$stack ($($hit -join ', '))" }
    })
if ($busy.Count -gt 0) {
    Stop-WithError ("Heavy compose stacks are running: {0}. Stop them first (scripts/dev-down.ps1 -Stack obs2 / -Stack quality); volumes are kept." -f ($busy -join '; ')) 2
}

# --- 3. kind cluster "rota" ---
$clusters = @(& kind get clusters 2>$null)
if ($clusters -contains $cluster) {
    Write-Host "kind cluster '$cluster' already exists; reusing it." -ForegroundColor Yellow
}
else {
    & kind create cluster --config $kindConfig --wait 180s | Out-Host
    if ($LASTEXITCODE -ne 0) { Stop-WithError "kind create cluster failed (exit $LASTEXITCODE)." }
}
& kubectl --context $ctx cluster-info | Out-Host
if ($LASTEXITCODE -ne 0) { Stop-WithError "context $ctx is not reachable." }

# --- 3b. Istio ambient (P21; before Argo CD so the AuthorizationPolicy kind exists when the app syncs) ---
if ($Istio) {
    & (Join-Path $PSScriptRoot 'istio-up.ps1')
    if ($LASTEXITCODE -ne 0) { Stop-WithError "scripts/istio-up.ps1 failed (exit $LASTEXITCODE)." }
}

# --- 4. Argo CD (pinned chart, read-only default RBAC) ---
# Hermetic Helm repo state: Helm 4 fails to resolve --repo when the user's repositories.yaml lists a
# repo whose cached index is missing. A repo-local config + cache keeps this install independent of
# the machine (QUESTIONS.md P20 K12).
$env:HELM_REPOSITORY_CONFIG = Join-Path $repoRoot 'target/helm/repositories.yaml'
$env:HELM_REPOSITORY_CACHE = Join-Path $repoRoot 'target/helm/repository'
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $env:HELM_REPOSITORY_CONFIG) | Out-Null
& helm upgrade --install argocd argo-cd --repo https://argoproj.github.io/argo-helm --version $argoChart `
    --kube-context $ctx --namespace argocd --create-namespace `
    --values (Join-Path $repoRoot 'deploy/argocd/argocd-values.yaml') --wait --timeout 10m | Out-Host
if ($LASTEXITCODE -ne 0) { Stop-WithError "helm install of argo-cd $argoChart failed (exit $LASTEXITCODE)." }

# --- 5. namespace and the PostgreSQL Secret (outside Git) ---
& kubectl --context $ctx create namespace $namespace --dry-run=client -o yaml | & kubectl --context $ctx apply -f - | Out-Host
if ($LASTEXITCODE -ne 0) { Stop-WithError "namespace $namespace could not be applied." }
& kubectl --context $ctx -n $namespace get secret $secretName *> $null
if ($LASTEXITCODE -ne 0) {
    # 24 random bytes, base64 without +/= so it needs no quoting anywhere.
    $password = [Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(24)) -replace '[+/=]', ''
    & kubectl --context $ctx -n $namespace create secret generic $secretName `
        --from-literal=POSTGRES_DB=rota --from-literal=POSTGRES_USER=rota "--from-literal=POSTGRES_PASSWORD=$password" | Out-Host
    $createExit = $LASTEXITCODE
    $password = $null
    if ($createExit -ne 0) { Stop-WithError "Secret $secretName could not be created." }
    Write-Host "Secret $namespace/$secretName created (random password, kept only in the cluster)." -ForegroundColor Green
}
else {
    Write-Host "Secret $namespace/$secretName exists; kept." -ForegroundColor Yellow
}

# --- 6. AppProject + Application ---
foreach ($file in @('deploy/argocd/appproject.yaml', 'deploy/argocd/application.yaml')) {
    & kubectl --context $ctx apply -f (Join-Path $repoRoot $file) | Out-Host
    if ($LASTEXITCODE -ne 0) { Stop-WithError "kubectl apply $file failed." }
}
$source = @{}
if ($Revision -ne 'main') { $source.targetRevision = $Revision }
# JSON merge patch: helm.releaseName and helm.valueFiles from application.yaml are kept.
if ($Istio) { $source.helm = @{ parameters = @(@{ name = 'istioTest.enabled'; value = 'true' }) } }
if ($source.Count -gt 0) {
    $patch = @{ spec = @{ source = $source } } | ConvertTo-Json -Depth 8 -Compress
    & kubectl --context $ctx -n argocd patch application rota --type merge -p $patch | Out-Host
    if ($LASTEXITCODE -ne 0) { Stop-WithError "could not patch the Application (revision $Revision, istio $Istio)." }
}

# --- 7. wait for Synced + Healthy ---
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$state = ''
$last = ''
while ((Get-Date) -lt $deadline) {
    $state = (& kubectl --context $ctx -n argocd get application rota -o 'jsonpath={.status.sync.status} {.status.health.status}' 2>$null | Out-String).Trim()
    if ($state -eq 'Synced Healthy') { break }
    if ($state -ne $last) { Write-Host "  argocd application rota: '$state'"; $last = $state }
    Start-Sleep -Seconds 10
}
if ($state -ne 'Synced Healthy') {
    & kubectl --context $ctx -n argocd get application rota -o 'jsonpath={.status.conditions}' | Out-Host
    Stop-WithError "Application rota not Synced + Healthy after $TimeoutSeconds s (last '$state'). Was revision '$Revision' pushed?"
}
Write-Host "Argo CD application rota is Synced and Healthy (revision $Revision, context $ctx)." -ForegroundColor Green
if ($Istio) {
    Write-Host 'Istio ambient: rota-api admits only principal cluster.local/ns/rota/sa/rota-test-allowed (ADR 0008); the NodePort is refused.' -ForegroundColor Cyan
}
else {
    Write-Host 'API: http://127.0.0.1:30080/api/health (NodePort on loopback) or kubectl port-forward svc/rota-api.' -ForegroundColor Cyan
}
exit 0
