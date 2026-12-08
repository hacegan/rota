#requires -Version 7.0
<#
.SYNOPSIS
  Rota P21 verifier: Istio ambient + mTLS + L4 principal authorization (ADR 0008).

.DESCRIPTION
  Needs Docker running, kind/helm/kubectl on PATH, network (images, the Istio and argo-helm chart repos,
  GitHub), and the P21 files PUSHED to the revision Argo CD syncs (default main; -Revision for a branch).
  Steps:
    1 static  VERSIONS.md pins (base/istiod/cni/ztunnel one GA version, curlimages/curl); istio-up.ps1
              installs the four charts from the pinned repo with profile ambient and a repo-local Helm
              cache and labels rota istio.io/dataplane-mode=ambient; no sidecar injection anywhere; no
              ALLOW-all; no ClusterRoleBinding/cluster-admin; the AuthorizationPolicy is ALLOW with a
              selector and exactly one principal; the AppProject admits AuthorizationPolicy; k8s-up runs
              Istio before Argo CD; no absolute machine paths
      render  helm template: defaults render no Istio resource; istioTest.enabled renders the two
              ServiceAccounts and one AuthorizationPolicy whose only principal is
              cluster.local/ns/rota/sa/rota-test-allowed
    2 up      scripts/k8s-up.ps1 -Istio [-Revision]                                     (blocking)
    3 mesh    istiod, istio-cni-node, ztunnel rolled out; namespace rota ambient and not sidecar
              injected; rota pods have no istio-proxy container and are ambient-redirected
    4 argocd  Application rota Synced + Healthy; AuthorizationPolicy rota-api in the cluster with the
              single principal
    5 allowed curl pod as rota-test-allowed: POST http://rota-api:8080/api/rosters/solve?fixture=mini ->
              201 (the API's create status, P20) with score.feasible true and hard 0
    6 denied  curl pod as rota-test-denied, same request: must fail (reset/timeout/403). Counts only
              if the pod really ran and the allowed call succeeded (control)
    7 down    delete the curl pods; scripts/k8s-down.ps1 (cluster rota only) unless -KeepCluster
  Writes work files to target/verify-p21/ (gitignored).

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p21
  pwsh -NoProfile -File scripts/verify_p21.ps1 -Revision my-branch -KeepCluster
#>
[CmdletBinding()]
param(
    [string]$Revision = 'main',
    [switch]$KeepCluster
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$ctx = 'kind-rota'
$namespace = 'rota'
$allowedSa = 'rota-test-allowed'
$deniedSa = 'rota-test-denied'
$expectedPrincipal = "cluster.local/ns/$namespace/sa/$allowedSa"
$curlPods = @('p21-curl-allowed', 'p21-curl-denied')
$work = Join-Path $repoRoot 'target/verify-p21'
New-Item -ItemType Directory -Force -Path $work | Out-Null
$script:Results = [System.Collections.Generic.List[object]]::new()

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-8} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
}

function Add-Check {
    param([string]$Name, [string[]]$Problems, [string]$OkDetail)
    if (@($Problems).Count -gt 0) { Add-Result -Name $Name -Status FAIL -Detail ($Problems -join '; ') }
    else { Add-Result -Name $Name -Status OK -Detail $OkDetail }
}

function Get-FileText {
    param([Parameter(Mandatory)][string]$RelativePath)
    $path = Join-Path $repoRoot $RelativePath
    if (Test-Path $path -PathType Leaf) { return Get-Content $path -Raw }
    return ''
}

# Text without YAML/PowerShell comment lines and Helm {{/* */}} comment blocks.
function Get-ManifestCode {
    param([string]$Text)
    $noTemplateComments = [regex]::Replace($Text, '(?s)\{\{-?\s*/\*.*?\*/\s*-?\}\}', '')
    return ($noTemplateComments -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
}

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

function Get-AppState {
    return (& kubectl --context $ctx -n argocd get application rota -o 'jsonpath={.status.sync.status} {.status.health.status}' 2>$null | Out-String).Trim()
}

# Source principals of rendered AuthorizationPolicy text (list items that look like trust-domain/ns/x/sa/y).
function Get-Principals {
    param([string]$Text)
    return @([regex]::Matches($Text, '(?m)^\s*-\s*"?([^\s"]+/ns/[^\s"]+/sa/[^\s"]+)"?\s*$') | ForEach-Object { $_.Groups[1].Value })
}

# ALLOW-all shapes: an empty rule, a "*" principal/namespace, or a namespace-wide source.
function Get-AllowAllProblems {
    param([string]$Code, [string]$Where)
    $found = @()
    if ($Code -match '(?m)^\s*rules:\s*\[\s*\{\s*\}\s*\]') { $found += "$Where has rules: [{}] (ALLOW-all)" }
    if ($Code -match '(?m)^\s*-\s*\{\s*\}\s*$') { $found += "$Where has an empty rule {} (ALLOW-all)" }
    if ($Code -match '(?m)^\s*(principals|namespaces|ipBlocks|remoteIpBlocks):\s*\[\s*"?\*"?\s*\]' -or $Code -match '(?m)^\s*-\s*"\*"\s*$') { $found += "$Where has a '*' source (ALLOW-all)" }
    if ($Code -match '(?m)^\s*(namespaces|notPrincipals|notNamespaces|ipBlocks|remoteIpBlocks|requestPrincipals):') { $found += "$Where has a source other than one principal" }
    return $found
}

# Runs a throw-away curl pod in namespace rota as $ServiceAccount; returns phase, exit code, HTTP status, body.
function Invoke-CurlPod {
    param([Parameter(Mandatory)][string]$Name, [Parameter(Mandatory)][string]$ServiceAccount, [Parameter(Mandatory)][string]$Image)
    & kubectl --context $ctx -n $namespace delete pod $Name --ignore-not-found --wait=true | Out-Null
    $pod = [ordered]@{
        apiVersion = 'v1'
        kind       = 'Pod'
        metadata   = [ordered]@{ name = $Name; namespace = $namespace; labels = @{ 'app.kubernetes.io/name' = 'rota-verify-p21' } }
        spec       = [ordered]@{
            serviceAccountName           = $ServiceAccount
            automountServiceAccountToken = $false
            restartPolicy                = 'Never'
            # curlimages/curl runs as curl_user uid 100 (QUESTIONS.md P21 M7).
            securityContext              = [ordered]@{ runAsNonRoot = $true; runAsUser = 100; runAsGroup = 101; seccompProfile = @{ type = 'RuntimeDefault' } }
            containers                   = @(
                [ordered]@{
                    name            = 'curl'
                    image           = $Image
                    imagePullPolicy = 'IfNotPresent'
                    args            = @('-sS', '--connect-timeout', '10', '--max-time', '180', '-X', 'POST',
                        '-w', '\nHTTP_STATUS=%{http_code}\n', "http://rota-api:8080/api/rosters/solve?fixture=mini")
                    securityContext = [ordered]@{ allowPrivilegeEscalation = $false; readOnlyRootFilesystem = $true; capabilities = @{ drop = @('ALL') } }
                    resources       = [ordered]@{ requests = @{ cpu = '10m'; memory = '16Mi' }; limits = @{ cpu = '200m'; memory = '64Mi' } }
                }
            )
        }
    }
    $manifest = Join-Path $work "$Name.json"
    $pod | ConvertTo-Json -Depth 10 | Set-Content -Path $manifest -Encoding utf8
    & kubectl --context $ctx create -f $manifest | Out-Host
    if ($LASTEXITCODE -ne 0) { return [pscustomobject]@{ Phase = 'NotCreated'; ExitCode = ''; Status = ''; Body = ''; Log = '' } }

    $deadline = (Get-Date).AddSeconds(300)
    $phase = ''
    while ((Get-Date) -lt $deadline) {
        $phase = (& kubectl --context $ctx -n $namespace get pod $Name -o 'jsonpath={.status.phase}' 2>$null | Out-String).Trim()
        if ($phase -in @('Succeeded', 'Failed')) { break }
        Start-Sleep -Seconds 3
    }
    $exitCode = (& kubectl --context $ctx -n $namespace get pod $Name -o 'jsonpath={.status.containerStatuses[0].state.terminated.exitCode}' 2>$null | Out-String).Trim()
    $log = (& kubectl --context $ctx -n $namespace logs $Name 2>&1 | Out-String)
    Set-Content -Path (Join-Path $work "$Name.log") -Value $log -Encoding utf8
    $status = if ($log -match 'HTTP_STATUS=(\d{3})') { $Matches[1] } else { '' }
    $body = ($log -split 'HTTP_STATUS=')[0].Trim()
    return [pscustomobject]@{ Phase = $phase; ExitCode = $exitCode; Status = $status; Body = $body; Log = $log.Trim() }
}

Write-Host 'Rota P21 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}; Argo CD revision: {1}' -f (Get-Location).Path, $Revision)
Write-Host 'Note: Argo CD syncs from GitHub, so the P21 chart changes must be pushed to that revision.' -ForegroundColor Yellow
Write-Host ''

$chart = 'deploy/helm/rota'
$p21Files = @('scripts/istio-up.ps1', 'scripts/k8s-up.ps1', 'scripts/k8s-down.ps1', 'scripts/verify_p21.ps1', "$chart/values.yaml",
    "$chart/templates/istio-test.yaml", "$chart/templates/postgres-networkpolicy.yaml", 'deploy/argocd/appproject.yaml',
    'deploy/argocd/application.yaml', 'docs/adr/0008-istio-ambient-l4-authorization.md')

# --- 1. static ---
$problems = @()
foreach ($file in $p21Files) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing"; continue }
    if ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}

$istioVersions = [ordered]@{}
foreach ($name in @('base', 'istiod', 'cni', 'ztunnel')) { $istioVersions[$name] = Get-VersionsValue $name }
$istioPins = ($istioVersions.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ', '
if (@($istioVersions.Values | Where-Object { -not $_ }).Count -gt 0) { $problems += "VERSIONS.md lacks an Istio chart row ($istioPins)" }
elseif (@($istioVersions.Values | Sort-Object -Unique).Count -ne 1 -or @($istioVersions.Values)[0] -notmatch '^\d+\.\d+\.\d+$') { $problems += "Istio charts are not one GA version ($istioPins)" }
$curlTag = Get-VersionsValue 'curlimages/curl'
if (-not $curlTag -or $curlTag -notmatch '^\d+\.\d+\.\d+$') { $problems += "VERSIONS.md has no GA curlimages/curl row ('$curlTag')" }

$istioUp = Get-FileText 'scripts/istio-up.ps1'
foreach ($needle in @("@('base', 'istiod', 'cni', 'ztunnel')", 'Get-VersionsValue $name', "--repo', `$chartRepo", "'https://istio-release.storage.googleapis.com/charts'",
        "'profile=ambient'", 'HELM_REPOSITORY_CACHE', "'target/helm/repository'", "'--kube-context', `$ctx", 'istio.io/dataplane-mode=ambient',
        'daemonset/ztunnel', 'daemonset/istio-cni-node', 'deployment/istiod')) {
    if (-not $istioUp.Contains($needle)) { $problems += "istio-up.ps1 lacks $needle" }
}
if ($istioUp -match '--version\W+\d' -or $istioUp -match "(?m)^\s*\`$\w*[Vv]ersion\w*\s*=\s*'\d") { $problems += 'istio-up.ps1 hardcodes a chart version (VERSIONS.md only)' }

$up = Get-FileText 'scripts/k8s-up.ps1'
foreach ($needle in @('[switch]$Istio', "'istio-up.ps1'", "name = 'istioTest.enabled'; value = 'true'", 'rota-sonarqube', 'rota-mimir')) {
    if (-not $up.Contains($needle)) { $problems += "k8s-up.ps1 lacks $needle" }
}
$istioAt = $up.IndexOf("& (Join-Path `$PSScriptRoot 'istio-up.ps1')")
$argoAt = $up.IndexOf('helm upgrade --install argocd')
$kindAt = $up.IndexOf('kind create cluster')
$heavyAt = $up.IndexOf('Heavy compose stacks are running')
if ($istioAt -lt 0 -or $argoAt -lt 0 -or -not ($heavyAt -lt $kindAt -and $kindAt -lt $istioAt -and $istioAt -lt $argoAt)) { $problems += 'k8s-up.ps1 order is not heavy-stack refusal -> kind -> Istio -> Argo CD' }

$scanned = @{}
foreach ($f in (Get-ChildItem (Join-Path $repoRoot 'deploy') -Recurse -File)) { $scanned[$f.FullName.Substring($repoRoot.Length + 1)] = Get-ManifestCode (Get-Content $f.FullName -Raw) }
foreach ($f in @('scripts/istio-up.ps1', 'scripts/k8s-up.ps1')) { $scanned[$f] = Get-ManifestCode (Get-FileText $f) }
foreach ($entry in $scanned.GetEnumerator()) {
    if ($entry.Value -match '(?i)istio-injection\W{0,3}[=:]\W{0,3}enabled|sidecar\.istio\.io/inject\W{0,3}[=:]\W{0,3}"?true') { $problems += "$($entry.Key) enables sidecar injection" }
    if ($entry.Value -match '(?i)cluster-admin|ClusterRoleBinding|kind:\s*ClusterRole\b') { $problems += "$($entry.Key) has cluster-wide RBAC" }
    if ($entry.Value -match '(?m)^kind:\s*AuthorizationPolicy\s*$') { $problems += Get-AllowAllProblems $entry.Value $entry.Key }
}

$ap = Get-ManifestCode (Get-FileText "$chart/templates/istio-test.yaml")
foreach ($needle in @('{{- if .Values.istioTest.enabled }}', 'kind: AuthorizationPolicy', 'action: ALLOW', 'selector:', 'rota.selectorLabels" (dict "ctx" . "component" "api")',
        'principals:', '- cluster.local/ns/{{ .Release.Namespace }}/sa/{{ include "rota.fullname" . }}-test-allowed', 'automountServiceAccountToken: false')) {
    if (-not $ap.Contains($needle)) { $problems += "istio-test.yaml lacks $needle" }
}
if (([regex]::Matches($ap, '(?m)^\s*principals:')).Count -ne 1 -or ([regex]::Matches($ap, '(?m)^\s*-\s*cluster\.local/')).Count -ne 1) { $problems += 'istio-test.yaml: exactly one principal expected' }
if ($ap -match '(?m)^\s*action:\s*(DENY|AUDIT|CUSTOM)') { $problems += 'istio-test.yaml: only one ALLOW policy expected' }
if ($ap -match '(?m)^\s*kind:\s*(Role|RoleBinding)\s*$') { $problems += 'istio-test.yaml: the test ServiceAccounts get no Role' }
if ((Get-ManifestCode (Get-FileText "$chart/values.yaml")) -notmatch '(?ms)^istioTest:\s*\n\s+enabled:\s*false\s*$') { $problems += 'values: istioTest.enabled must default to false' }

$project = Get-ManifestCode (Get-FileText 'deploy/argocd/appproject.yaml')
if ($project -notmatch '(?m)^\s*-\s*group:\s*security\.istio\.io\s*\n\s*kind:\s*AuthorizationPolicy\s*$') { $problems += 'AppProject does not admit security.istio.io AuthorizationPolicy' }
if ($project -match '(?m)^\s*-?\s*(group|kind):\s*"?\*"?\s*$') { $problems += "AppProject whitelists '*'" }
if ($project -notmatch '(?m)^\s*clusterResourceWhitelist:\s*\[\]\s*$') { $problems += 'AppProject: cluster-scoped resources must stay denied' }
if ((Get-ManifestCode (Get-FileText "$chart/templates/postgres-networkpolicy.yaml")) -notmatch '(?m)^\s*port:\s*15008\s*$') { $problems += 'postgres NetworkPolicy does not admit HBONE 15008 from the API' }
$down = Get-FileText 'scripts/k8s-down.ps1'
if ($down -notmatch "\`$cluster = 'rota'" -or $down -notmatch 'delete cluster --name \$cluster') { $problems += 'k8s-down.ps1 must delete only the fixed cluster rota' }
Add-Check 'static' $problems "Istio $(@($istioVersions.Values)[0]) x4 pinned, ambient label, no sidecar injection, no ALLOW-all, no cluster RBAC, one-principal policy"

# --- tools ---
$toolsOk = $true
foreach ($tool in @('docker', 'kind', 'helm', 'kubectl')) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { Add-Result -Name 'tools' -Status FAIL -Detail "$tool not on PATH"; $toolsOk = $false }
}
$dockerOk = $false
if ($toolsOk) {
    & docker info *> $null
    $dockerOk = ($LASTEXITCODE -eq 0)
    if ($dockerOk) { Add-Result -Name 'tools' -Status OK -Detail ((& kind --version) + '; ' + ((& helm version --short) -join ' ')) }
    else { Add-Result -Name 'tools' -Status FAIL -Detail 'Docker daemon not reachable' }
}

# --- 1b. render ---
$problems = @()
if ($toolsOk) {
    $chartPath = Join-Path $repoRoot $chart
    $plain = & helm template rota $chartPath --namespace $namespace 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0) { $problems += "helm template (defaults) exit $LASTEXITCODE" }
    elseif ($plain -match '(?m)^kind:\s*AuthorizationPolicy\s*$' -or $plain -match "(?m)name:\s*$allowedSa\s*$") { $problems += 'defaults render Istio test resources (istioTest must be off by default)' }
    $mesh = & helm template rota $chartPath --namespace $namespace --set istioTest.enabled=true 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0) { $problems += "helm template (istioTest.enabled) exit $LASTEXITCODE" }
    else {
        Set-Content -Path (Join-Path $work 'rendered-istio.yaml') -Value $mesh -Encoding utf8
        $policies = @(($mesh -split '(?m)^---\s*$') | Where-Object { $_ -match '(?m)^kind:\s*AuthorizationPolicy\s*$' })
        if ($policies.Count -ne 1) { $problems += "expected 1 AuthorizationPolicy, rendered $($policies.Count)" }
        else {
            $principals = @(Get-Principals $policies[0])
            if ($principals.Count -ne 1 -or $principals[0] -ne $expectedPrincipal) { $problems += "principals are '$($principals -join ', ')', expected only $expectedPrincipal" }
            if ($policies[0] -notmatch '(?m)^\s*action:\s*ALLOW\s*$' -or $policies[0] -notmatch '(?m)^\s*app\.kubernetes\.io/component:\s*api\s*$') { $problems += 'policy is not an ALLOW selecting the API pods' }
            $problems += Get-AllowAllProblems $policies[0] 'rendered policy'
        }
        foreach ($sa in @($allowedSa, $deniedSa)) {
            if ($mesh -notmatch "(?ms)^kind:\s*ServiceAccount\s*\nmetadata:\s*\n\s*name:\s*$sa\s*$") { $problems += "ServiceAccount $sa not rendered" }
        }
        if ($mesh -match '(?m)^kind:\s*(ClusterRole|ClusterRoleBinding)\s*$') { $problems += 'chart renders cluster-wide RBAC' }
    }
}
else { $problems += 'skipped (tools missing)' }
Add-Check 'render' $problems "defaults: no Istio resources; istioTest: $allowedSa + $deniedSa, one ALLOW policy, principal $expectedPrincipal"

# --- 2-6 need the cluster; 7 always cleans up ---
try {
    $upOk = $false
    if ($dockerOk) {
        & (Join-Path $PSScriptRoot 'k8s-up.ps1') -Istio -Revision $Revision
        $upOk = ($LASTEXITCODE -eq 0)
        if ($upOk) { Add-Result -Name 'up' -Status OK -Detail "scripts/k8s-up.ps1 -Istio -Revision $Revision" }
        else { Add-Result -Name 'up' -Status FAIL -Detail "k8s-up.ps1 -Istio exit $LASTEXITCODE" }
    }
    else { Add-Result -Name 'up' -Status FAIL -Detail 'skipped (Docker or tools missing)' }

    if (-not $upOk) {
        foreach ($name in @('mesh', 'argocd', 'allowed', 'denied')) { Add-Result -Name $name -Status FAIL -Detail 'skipped (cluster not up)' }
    }
    else {
        # --- 3. mesh ---
        $problems = @()
        foreach ($workload in @('deployment/istiod', 'daemonset/istio-cni-node', 'daemonset/ztunnel')) {
            & kubectl --context $ctx -n istio-system rollout status $workload --timeout=120s | Out-Host
            if ($LASTEXITCODE -ne 0) { $problems += "istio-system/$workload not ready" }
        }
        $labels = (& kubectl --context $ctx get namespace $namespace -o json | Out-String | ConvertFrom-Json).metadata.labels
        if ($labels.'istio.io/dataplane-mode' -ne 'ambient') { $problems += "namespace $namespace istio.io/dataplane-mode is '$($labels.'istio.io/dataplane-mode')'" }
        if ($labels.PSObject.Properties.Name -contains 'istio-injection') { $problems += "namespace $namespace has istio-injection='$($labels.'istio-injection')'" }
        $pods = @((& kubectl --context $ctx -n $namespace get pods -o json | Out-String | ConvertFrom-Json).items | Where-Object { $_.status.phase -eq 'Running' })
        if ($pods.Count -eq 0) { $problems += "no running pods in $namespace" }
        foreach ($p in $pods) {
            $containers = @($p.spec.containers.name) + @($p.spec.initContainers | Where-Object { $_ } | ForEach-Object { $_.name })
            if ($containers -contains 'istio-proxy') { $problems += "$($p.metadata.name) has an istio-proxy sidecar" }
            $redirect = $p.metadata.annotations.'ambient.istio.io/redirection'
            if ($redirect -ne 'enabled') { $problems += "$($p.metadata.name) ambient.istio.io/redirection is '$redirect'" }
        }
        Add-Check 'mesh' $problems "istiod, istio-cni-node, ztunnel ready; $namespace ambient; $($pods.Count) pod(s) redirected, no sidecars"

        # --- 4. Argo CD + policy in the cluster ---
        $problems = @()
        $state = Get-AppState
        if ($state -ne 'Synced Healthy') { $problems += "application rota is '$state'" }
        $live = (& kubectl --context $ctx -n $namespace get authorizationpolicies.security.istio.io rota-api -o 'jsonpath={.spec.action} {.spec.rules[*].from[*].source.principals[*]}' 2>&1 | Out-String).Trim()
        if ($live -ne "ALLOW $expectedPrincipal") { $problems += "AuthorizationPolicy rota-api in the cluster: '$live'" }
        foreach ($sa in @($allowedSa, $deniedSa)) {
            & kubectl --context $ctx -n $namespace get serviceaccount $sa *> $null
            if ($LASTEXITCODE -ne 0) { $problems += "ServiceAccount $sa missing" }
        }
        Add-Check 'argocd' $problems "application rota Synced + Healthy; AuthorizationPolicy rota-api ALLOW $expectedPrincipal"

        # --- 5. allowed principal ---
        $image = "curlimages/curl:$curlTag"
        $allowed = Invoke-CurlPod -Name $curlPods[0] -ServiceAccount $allowedSa -Image $image
        $problems = @()
        $allowedOk = $false
        $allowedDetail = ''
        if ($allowed.Phase -ne 'Succeeded' -or $allowed.ExitCode -ne '0') { $problems += "curl as $allowedSa phase '$($allowed.Phase)', exit '$($allowed.ExitCode)': $($allowed.Log)" }
        elseif ($allowed.Status -ne '201') { $problems += "curl as $allowedSa got HTTP '$($allowed.Status)' (expected 201)" }
        else {
            try { $roster = $allowed.Body | ConvertFrom-Json } catch { $roster = $null }
            if (-not $roster -or $roster.score.feasible -ne $true -or $roster.score.hard -ne 0) { $problems += "solve mini not feasible: $($allowed.Body.Substring(0, [Math]::Min(300, $allowed.Body.Length)))" }
            else {
                $allowedOk = $true
                $allowedDetail = "$allowedSa -> HTTP 201, roster $($roster.id) feasible, hard 0, $(@($roster.assignments).Count) assignments"
            }
        }
        Add-Check 'allowed' $problems $allowedDetail

        # --- 6. denied principal ---
        $denied = Invoke-CurlPod -Name $curlPods[1] -ServiceAccount $deniedSa -Image $image
        $problems = @()
        if (-not $allowedOk) { $problems += 'control failed: the allowed call did not succeed, so a denial proves nothing' }
        if ($denied.Phase -notin @('Succeeded', 'Failed') -or $denied.ExitCode -notmatch '^\d+$') { $problems += "curl as $deniedSa never ran to completion (phase '$($denied.Phase)'); a denial is not proven" }
        elseif ($denied.ExitCode -eq '0' -and $denied.Status -match '^2') { $problems += "curl as $deniedSa got HTTP $($denied.Status): the policy did not deny it" }
        elseif ($denied.ExitCode -eq '0' -and $denied.Status -ne '403') { $problems += "curl as $deniedSa got HTTP '$($denied.Status)', expected a reset, timeout or 403" }
        $deniedHow = if ($denied.ExitCode -ne '0') { "curl exit $($denied.ExitCode) ($((($denied.Log -split '\r?\n') | Where-Object { $_ -match '^curl: \(' } | Select-Object -First 1)))" } else { "HTTP $($denied.Status)" }
        Add-Check 'denied' $problems "$deniedSa refused: $deniedHow"
    }
}
finally {
    # --- 7. clean up: curl pods, then only the kind cluster "rota" ---
    if (Get-Command kubectl -ErrorAction SilentlyContinue) {
        foreach ($name in $curlPods) { & kubectl --context $ctx -n $namespace delete pod $name --ignore-not-found --wait=false *> $null }
    }
    if ($KeepCluster) { Add-Result -Name 'down' -Status WARN -Detail '-KeepCluster: curl pods deleted, cluster rota left running (scripts/k8s-down.ps1)' }
    elseif (Get-Command kind -ErrorAction SilentlyContinue) {
        & (Join-Path $PSScriptRoot 'k8s-down.ps1')
        $downExit = $LASTEXITCODE
        $gone = @(& kind get clusters 2>$null) -notcontains 'rota'
        if ($downExit -eq 0 -and $gone) { Add-Result -Name 'down' -Status OK -Detail 'curl pods deleted; scripts/k8s-down.ps1: cluster rota deleted' }
        else { Add-Result -Name 'down' -Status FAIL -Detail "cluster rota still exists after k8s-down.ps1 (exit $downExit)" }
    }
    else { Add-Result -Name 'down' -Status WARN -Detail 'kind not on PATH; nothing to tear down' }
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P21 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P21 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P21 verify passed.' -ForegroundColor Green
exit 0
