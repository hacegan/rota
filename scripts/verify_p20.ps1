#requires -Version 7.0
<#
.SYNOPSIS
  Rota P20 verifier: Kubernetes (kind) + Helm + Argo CD GitOps + RBAC (ADR 0007).

.DESCRIPTION
  Needs Docker running, kind/helm/kubectl on PATH, network (images, the argo-helm repo, GitHub), and the
  P20 files PUSHED to the revision Argo CD syncs (default main; -Revision to test a branch). Steps:
    static     manifests and scripts: VERSIONS.md pins (kindest/node, postgres, argo-cd chart), loopback
               port mappings, one control-plane node, GHCR API image, no secrets in values, no
               ClusterRole/ClusterRoleBinding/cluster-admin, per-workload ServiceAccount + Role with no
               rules, automountServiceAccountToken false, AppProject restricted to one repo and one
               namespace, automated prune + selfHeal, Argo CD RBAC default read-only, k8s-down deletes
               only "rota", no absolute machine paths
    1 lint     helm lint (defaults, and with web.enabled) + helm template renders       (blocking)
      trivy    trivy config on deploy/ (aquasec/trivy from VERSIONS.md): misconfiguration findings
               are reported by severity; CRITICAL fails, the rest is reported (WARN for HIGH)
    2 up       scripts/k8s-up.ps1 [-Revision]                                          (blocking)
    3 argocd   Application rota Synced + Healthy; argocd-rbac-cm policy.default = role:readonly
    4 solve    kubectl port-forward svc/rota-api 18080:8080; POST /api/rosters/solve?fixture=mini ->
               201 body with score.feasible = true and hard = 0; GET /api/rosters/{id}; the roster row
               is in the in-cluster PostgreSQL
    5 rbac     kubectl auth can-i as each workload ServiceAccount: delete pods, get secrets, create
               deployments, list configmaps -> "no"; control: the admin context can delete pods ->
               "yes"; no ClusterRoleBinding names a ServiceAccount of namespace rota
    6 selfheal delete Deployment rota-api; Argo CD recreates it (new uid, available, Synced + Healthy)
    7 down     scripts/k8s-down.ps1 (always, unless -KeepCluster)
  Writes work files to target/verify-p20/ (gitignored).

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p20
  pwsh -NoProfile -File scripts/verify_p20.ps1 -Revision my-branch -KeepCluster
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
$work = Join-Path $repoRoot 'target/verify-p20'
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
    Write-Host ("{0,-4}  {1,-9} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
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

# Manifest text without YAML comment lines and Helm {{/* */}} comment blocks.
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

Write-Host 'Rota P20 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}; Argo CD revision: {1}' -f (Get-Location).Path, $Revision)
Write-Host 'Note: Argo CD syncs from GitHub, so the P20 files must be pushed to that revision.' -ForegroundColor Yellow
Write-Host ''

$chart = 'deploy/helm/rota'
$p20Files = @("$chart/Chart.yaml", "$chart/values.yaml", "$chart/templates/_helpers.tpl", "$chart/templates/serviceaccounts.yaml",
    "$chart/templates/rbac.yaml", "$chart/templates/api-deployment.yaml", "$chart/templates/api-service.yaml",
    "$chart/templates/web-deployment.yaml", "$chart/templates/web-service.yaml", "$chart/templates/postgres-deployment.yaml",
    "$chart/templates/postgres-service.yaml", "$chart/templates/postgres-pvc.yaml", "$chart/templates/postgres-networkpolicy.yaml",
    'deploy/kind/kind-config.yaml', 'deploy/argocd/appproject.yaml', 'deploy/argocd/application.yaml', 'deploy/argocd/argocd-values.yaml',
    'scripts/k8s-up.ps1', 'scripts/k8s-down.ps1', 'scripts/verify_p20.ps1', 'docs/adr/0007-gitops-kind-in-cluster-scope.md')

# --- static ---
$problems = @()
foreach ($file in $p20Files) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing"; continue }
    if ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}
$nodeTag = Get-VersionsValue 'kindest/node'
$pgTag = Get-VersionsValue 'postgres'
$argoChart = Get-VersionsValue 'argo-cd'
foreach ($pin in @(@{ N = 'kindest/node'; V = $nodeTag }, @{ N = 'postgres'; V = $pgTag }, @{ N = 'argo-cd'; V = $argoChart })) {
    if (-not $pin.V) { $problems += "VERSIONS.md has no $($pin.N) row" }
}
$kind = Get-ManifestCode (Get-FileText 'deploy/kind/kind-config.yaml')
if ($kind -notmatch '(?m)^name:\s*rota\s*$') { $problems += 'kind-config: cluster name is not rota' }
if ($nodeTag -and $kind -notmatch "(?m)^\s*image:\s*kindest/node:$([regex]::Escape($nodeTag))\s*$") { $problems += "kind-config: image is not kindest/node:$nodeTag" }
if (([regex]::Matches($kind, '(?m)^\s*-\s*role:')).Count -ne 1 -or $kind -notmatch '(?m)^\s*-\s*role:\s*control-plane\s*$') { $problems += 'kind-config: not exactly one control-plane node' }
$hostPorts = ([regex]::Matches($kind, '(?m)^\s*hostPort:')).Count
$loopback = ([regex]::Matches($kind, '(?m)^\s*listenAddress:\s*"?127\.0\.0\.1"?\s*$')).Count
if ($hostPorts -eq 0 -or $loopback -ne $hostPorts -or ([regex]::Matches($kind, '(?m)^\s*listenAddress:')).Count -ne $hostPorts) { $problems += 'kind-config: every extraPortMapping needs listenAddress 127.0.0.1' }

$values = Get-ManifestCode (Get-FileText "$chart/values.yaml")
if ($values -notmatch '(?ms)^api:.*?repository:\s*ghcr\.io/hacegan/rota\s*$') { $problems += 'values: api image is not ghcr.io/hacegan/rota' }
if ($values -notmatch '(?ms)^api:.*?tag:\s*v\d+\.\d+\.\d+\s*$') { $problems += 'values: api image tag is not a release tag vX.Y.Z' }
if ($pgTag -and $values -notmatch "(?ms)^postgres:.*?repository:\s*postgres\s*\n\s*tag:\s*`"?$([regex]::Escape($pgTag))`"?\s*$") { $problems += "values: postgres image is not postgres:$pgTag" }
if ($values -match '(?im)^\s*(\w*(password|passwd|token)\w*|secret)\s*:\s*\S') { $problems += 'values: a password/token/secret value is set' }
if ($values -notmatch '(?m)^postgresSecretName:\s*\S') { $problems += 'values: postgresSecretName missing' }

$templates = Get-ChildItem (Join-Path $repoRoot "$chart/templates") -File
$allDeploy = (Get-ChildItem (Join-Path $repoRoot 'deploy') -Recurse -File | ForEach-Object { Get-ManifestCode (Get-Content $_.FullName -Raw) }) -join "`n"
if ($allDeploy -match '(?i)cluster-admin|kind:\s*ClusterRole|kind:\s*ClusterRoleBinding') { $problems += 'deploy/ grants cluster-wide RBAC (ClusterRole/ClusterRoleBinding/cluster-admin)' }
foreach ($t in $templates) {
    $code = Get-ManifestCode (Get-Content $t.FullName -Raw)
    if ($code -match '(?m)^kind:\s*Secret\s*$') { $problems += "$($t.Name) renders a Secret (secrets stay outside Git)" }
    if ($code -match '(?m)^kind:\s*Deployment\s*$') {
        foreach ($needle in @('serviceAccountName:', 'automountServiceAccountToken: false', 'rota.podSecurityContext', 'rota.containerSecurityContext', 'resources:')) {
            if (-not $code.Contains($needle)) { $problems += "$($t.Name) lacks $needle" }
        }
    }
}
$rbac = Get-ManifestCode (Get-FileText "$chart/templates/rbac.yaml")
if ($rbac -notmatch '(?m)^kind:\s*Role\s*$' -or $rbac -notmatch '(?m)^kind:\s*RoleBinding\s*$' -or $rbac -notmatch '(?m)^rules:\s*\[\]\s*$') { $problems += 'rbac.yaml: per-workload Role (rules: []) + RoleBinding expected' }
if ((Get-ManifestCode (Get-FileText "$chart/templates/serviceaccounts.yaml")) -notmatch 'automountServiceAccountToken:\s*false') { $problems += 'serviceaccounts.yaml: token automount not disabled' }
if ((Get-FileText "$chart/templates/postgres-deployment.yaml") -match '(?i)bitnami') { $problems += 'postgres must not use Bitnami' }

$project = Get-ManifestCode (Get-FileText 'deploy/argocd/appproject.yaml')
$app = Get-ManifestCode (Get-FileText 'deploy/argocd/application.yaml')
$repoUrls = @([regex]::Matches($project, '(?ms)sourceRepos:\s*\n((?:\s*-\s*\S+\s*\n)+)') | ForEach-Object { [regex]::Matches($_.Groups[1].Value, '-\s*(\S+)') } | ForEach-Object { $_.Groups[1].Value })
if ($repoUrls.Count -ne 1 -or $repoUrls[0] -eq '*') { $problems += 'AppProject: sourceRepos must be exactly one repository' }
elseif ($app -notmatch "(?m)^\s*repoURL:\s*$([regex]::Escape($repoUrls[0]))\s*$") { $problems += 'Application repoURL differs from the AppProject sourceRepos' }
if (@([regex]::Matches($project, '(?m)^\s*namespace:\s*(\S+)\s*$') | Where-Object { $_.Groups[1].Value -notin @('rota', 'argocd') }).Count -gt 0 -or $project -notmatch '(?m)^\s*namespace:\s*rota\s*$') { $problems += 'AppProject: destination namespace must be rota only' }
if ($project -notmatch '(?m)^\s*clusterResourceWhitelist:\s*\[\]\s*$') { $problems += 'AppProject: cluster-scoped resources must be denied (clusterResourceWhitelist: [])' }
foreach ($needle in @('path: deploy/helm/rota', 'project: rota', 'prune: true', 'selfHeal: true', 'namespace: rota')) {
    if (-not $app.Contains($needle)) { $problems += "Application lacks '$needle'" }
}
if ((Get-ManifestCode (Get-FileText 'deploy/argocd/argocd-values.yaml')) -notmatch '(?m)^\s*policy\.default:\s*role:readonly\s*$') { $problems += 'argocd-values: policy.default is not role:readonly' }
$up = Get-FileText 'scripts/k8s-up.ps1'
foreach ($needle in @("Get-VersionsValue 'argo-cd'", '--repo https://argoproj.github.io/argo-helm', '--kube-context $ctx', 'rota-sonarqube', 'rota-mimir')) {
    if (-not $up.Contains($needle)) { $problems += "k8s-up.ps1 lacks $needle" }
}
$down = Get-FileText 'scripts/k8s-down.ps1'
if ($down -notmatch "\`$cluster = 'rota'" -or $down -notmatch 'delete cluster --name \$cluster' -or $down -match '(?m)^\s*param\(\s*\[') { $problems += 'k8s-down.ps1 must delete only the fixed cluster rota' }
Add-Check 'static' $problems 'pins, loopback kind, GHCR image, no secrets, namespaced RBAC only, restricted AppProject, selfHeal+prune, read-only Argo CD'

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

# --- 1. helm lint + template, trivy config ---
$lintProblems = @()
if ($toolsOk) {
    $chartPath = Join-Path $repoRoot $chart
    & helm lint $chartPath | Out-Host
    if ($LASTEXITCODE -ne 0) { $lintProblems += "helm lint (defaults) exit $LASTEXITCODE" }
    & helm lint $chartPath --set web.enabled=true --set web.image.tag=lint | Out-Host
    if ($LASTEXITCODE -ne 0) { $lintProblems += "helm lint (web enabled) exit $LASTEXITCODE" }
    $rendered = & helm template rota $chartPath --namespace $namespace 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0) { $lintProblems += "helm template exit $LASTEXITCODE" }
    else {
        Set-Content -Path (Join-Path $work 'rendered.yaml') -Value $rendered -Encoding utf8
        foreach ($kindName in @('Deployment', 'Service', 'PersistentVolumeClaim', 'ServiceAccount', 'Role', 'RoleBinding', 'NetworkPolicy')) {
            if ($rendered -notmatch "(?m)^kind:\s*$kindName\s*$") { $lintProblems += "rendered chart has no $kindName" }
        }
    }
}
else { $lintProblems += 'skipped (tools missing)' }
Add-Check 'lint' $lintProblems 'helm lint (defaults + web enabled), helm template renders all kinds'

$trivyTag = Get-VersionsValue 'aquasec/trivy'
if (-not $dockerOk -or -not $trivyTag) { Add-Result -Name 'trivy' -Status FAIL -Detail 'skipped (Docker not reachable or no aquasec/trivy row)' }
else {
    $report = Join-Path $work 'trivy-config.json'
    Remove-Item $report -ErrorAction SilentlyContinue
    if (-not $IsWindows) { & chmod a+rwx $work }
    & docker run --rm -v 'rota-trivycache:/cache' -v "$(Join-Path $repoRoot 'deploy'):/deploy:ro" -v "${work}:/out" "aquasec/trivy:$trivyTag" `
        config --cache-dir /cache --format json --exit-code 0 --output /out/trivy-config.json /deploy | Out-Host
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $report)) { Add-Result -Name 'trivy' -Status FAIL -Detail "trivy config exit $LASTEXITCODE or no report" }
    else {
        $findings = @((Get-Content $report -Raw | ConvertFrom-Json).Results | ForEach-Object { $_.Misconfigurations } | Where-Object { $_ -and $_.Status -eq 'FAIL' })
        $bySeverity = $findings | Group-Object Severity | ForEach-Object { "$($_.Name)=$($_.Count)" }
        $summary = if ($findings.Count -eq 0) { 'no misconfigurations' } else { ($bySeverity -join ', ') + ' (target/verify-p20/trivy-config.json)' }
        $critical = @($findings | Where-Object Severity -eq 'CRITICAL')
        $high = @($findings | Where-Object Severity -eq 'HIGH')
        if ($critical.Count -gt 0) { Add-Result -Name 'trivy' -Status FAIL -Detail ("CRITICAL: " + (($critical | ForEach-Object { "$($_.ID) $($_.Title)" }) -join '; ')) }
        elseif ($high.Count -gt 0) { Add-Result -Name 'trivy' -Status WARN -Detail ("$summary; HIGH: " + (($high | ForEach-Object { $_.ID } | Sort-Object -Unique) -join ', ')) }
        else { Add-Result -Name 'trivy' -Status OK -Detail $summary }
    }
}

# --- 2-6 need the cluster; 7 always tears it down ---
try {
    $upOk = $false
    if ($dockerOk) {
        & (Join-Path $PSScriptRoot 'k8s-up.ps1') -Revision $Revision
        $upOk = ($LASTEXITCODE -eq 0)
        if ($upOk) { Add-Result -Name 'up' -Status OK -Detail "scripts/k8s-up.ps1 -Revision $Revision" }
        else { Add-Result -Name 'up' -Status FAIL -Detail "k8s-up.ps1 exit $LASTEXITCODE" }
    }
    else { Add-Result -Name 'up' -Status FAIL -Detail 'skipped (Docker or tools missing)' }

    if (-not $upOk) {
        foreach ($name in @('argocd', 'solve', 'rbac', 'selfheal')) { Add-Result -Name $name -Status FAIL -Detail 'skipped (cluster not up)' }
    }
    else {
        # --- 3. Argo CD state and RBAC default ---
        $problems = @()
        $state = Get-AppState
        if ($state -ne 'Synced Healthy') { $problems += "application rota is '$state'" }
        $policy = (& kubectl --context $ctx -n argocd get configmap argocd-rbac-cm -o 'jsonpath={.data.policy\.default}' | Out-String).Trim()
        if ($policy -ne 'role:readonly') { $problems += "argocd-rbac-cm policy.default is '$policy'" }
        Add-Check 'argocd' $problems 'application rota Synced + Healthy; Argo CD RBAC default role:readonly'

        # --- 4. port-forward + solve mini ---
        $problems = @()
        $solveDetail = ''
        $pfOut = Join-Path $work 'port-forward.out.txt'
        $pfErr = Join-Path $work 'port-forward.err.txt'
        $pf = Start-Process -FilePath 'kubectl' -PassThru -NoNewWindow -RedirectStandardOutput $pfOut -RedirectStandardError $pfErr `
            -ArgumentList @('--context', $ctx, '-n', $namespace, 'port-forward', 'svc/rota-api', '18080:8080')
        try {
            $base = 'http://127.0.0.1:18080'
            $deadline = (Get-Date).AddSeconds(60)
            $up = $false
            while (-not $up -and (Get-Date) -lt $deadline) {
                try { $up = (Invoke-WebRequest -Uri "$base/api/health" -TimeoutSec 5 -SkipHttpErrorCheck).StatusCode -eq 200 } catch { }
                if (-not $up) { Start-Sleep -Seconds 2 }
            }
            if (-not $up) { $problems += 'port-forward: /api/health not reachable on 127.0.0.1:18080' }
            else {
                $response = Invoke-WebRequest -Method Post -Uri "$base/api/rosters/solve?fixture=mini" -TimeoutSec 180 -SkipHttpErrorCheck
                if ($response.StatusCode -ne 201) { $problems += "solve mini returned HTTP $($response.StatusCode)" }
                else {
                    $roster = $response.Content | ConvertFrom-Json
                    if ($roster.score.feasible -ne $true -or $roster.score.hard -ne 0) { $problems += "solve mini not feasible: score $($roster.score | ConvertTo-Json -Compress)" }
                    if (@($roster.assignments).Count -lt 1) { $problems += 'solve mini returned no assignments' }
                    $loaded = Invoke-RestMethod -Uri "$base/api/rosters/$($roster.id)" -TimeoutSec 30
                    if ($loaded.id -ne $roster.id) { $problems += "GET /api/rosters/$($roster.id) returned another roster" }
                    $rows = (& kubectl --context $ctx -n $namespace exec deploy/rota-postgres -- sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc "select count(*) from roster"' | Out-String).Trim()
                    if ($rows -notmatch '^\d+$' -or [int]$rows -lt 1) { $problems += "PostgreSQL roster rows: '$rows' (expected >= 1)" }
                    $solveDetail = "roster $($roster.id): feasible, hard 0, medium $($roster.score.medium), $(@($roster.assignments).Count) assignments; $rows row(s) in PostgreSQL"
                }
            }
        }
        finally {
            if ($pf -and -not $pf.HasExited) { Stop-Process -Id $pf.Id -Force -ErrorAction SilentlyContinue }
        }
        Add-Check 'solve' $problems $solveDetail

        # --- 5. RBAC negative test ---
        $problems = @()
        foreach ($sa in @('rota-api', 'rota-postgres')) {
            foreach ($verb in @(@('delete', 'pods'), @('get', 'secrets'), @('create', 'deployments'), @('list', 'configmaps'))) {
                $answer = (& kubectl --context $ctx auth can-i $verb[0] $verb[1] -n $namespace "--as=system:serviceaccount:${namespace}:$sa" 2>$null | Out-String).Trim()
                if ($answer -ne 'no') { $problems += "$sa can $($verb -join ' ') ('$answer')" }
            }
        }
        $admin = (& kubectl --context $ctx auth can-i delete pods -n $namespace 2>$null | Out-String).Trim()
        if ($admin -ne 'yes') { $problems += "control failed: the admin context cannot delete pods ('$admin'), so the negative test proves nothing" }
        $bindings = (& kubectl --context $ctx get clusterrolebindings -o json | Out-String | ConvertFrom-Json).items
        $leaks = @($bindings | Where-Object { @($_.subjects | Where-Object { $_ -and $_.kind -eq 'ServiceAccount' -and $_.namespace -eq $namespace }).Count -gt 0 } | ForEach-Object { $_.metadata.name })
        if ($leaks.Count -gt 0) { $problems += "ClusterRoleBinding(s) for namespace ${namespace}: $($leaks -join ', ')" }
        Add-Check 'rbac' $problems 'rota-api, rota-postgres: delete pods / get secrets / create deployments / list configmaps denied; no ClusterRoleBinding'

        # --- 6. selfHeal ---
        $problems = @()
        $uidBefore = (& kubectl --context $ctx -n $namespace get deployment rota-api -o 'jsonpath={.metadata.uid}' | Out-String).Trim()
        & kubectl --context $ctx -n $namespace delete deployment rota-api --wait=true | Out-Host
        $deadline = (Get-Date).AddSeconds(300)
        $healed = $false
        $uidAfter = ''
        while (-not $healed -and (Get-Date) -lt $deadline) {
            Start-Sleep -Seconds 5
            $uidAfter = (& kubectl --context $ctx -n $namespace get deployment rota-api -o 'jsonpath={.metadata.uid}' 2>$null | Out-String).Trim()
            $available = (& kubectl --context $ctx -n $namespace get deployment rota-api -o 'jsonpath={.status.availableReplicas}' 2>$null | Out-String).Trim()
            $healed = $uidAfter -and $uidAfter -ne $uidBefore -and $available -match '^[1-9]' -and (Get-AppState) -eq 'Synced Healthy'
        }
        if (-not $healed) { $problems += "Deployment rota-api not recreated and available within 300 s (uid before '$uidBefore', after '$uidAfter', app '$(Get-AppState)')" }
        Add-Check 'selfheal' $problems 'deleted Deployment rota-api was recreated by Argo CD (new uid, available, Synced + Healthy)'
    }
}
finally {
    # --- 7. tear down (only the kind cluster "rota") ---
    if ($KeepCluster) { Add-Result -Name 'down' -Status WARN -Detail '-KeepCluster: cluster rota left running (scripts/k8s-down.ps1)' }
    elseif (Get-Command kind -ErrorAction SilentlyContinue) {
        & (Join-Path $PSScriptRoot 'k8s-down.ps1')
        $downExit = $LASTEXITCODE
        $gone = @(& kind get clusters 2>$null) -notcontains 'rota'
        if ($downExit -eq 0 -and $gone) { Add-Result -Name 'down' -Status OK -Detail 'scripts/k8s-down.ps1: cluster rota deleted' }
        else { Add-Result -Name 'down' -Status FAIL -Detail "cluster rota still exists after k8s-down.ps1 (exit $downExit)" }
    }
    else { Add-Result -Name 'down' -Status WARN -Detail 'kind not on PATH; nothing to tear down' }
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P20 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P20 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P20 verify passed.' -ForegroundColor Green
exit 0
