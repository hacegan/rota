#requires -Version 7.0
<#
.SYNOPSIS
  P18 SonarQube scan: start the quality stack, bootstrap the admin password and an analysis token,
  run the Sonar Maven plugin, wait for the quality gate, write the report, stop the stack.

.DESCRIPTION
  1. scripts/dev-up.ps1 -Stack quality (sonarqube + sonar-db, platform/compose/quality.yml) and wait
     until /api/system/status is UP.
  2. Admin password: if SONAR_ADMIN_PASSWORD (repo-root .env) does not log in yet, change it from the
     image default admin/admin (first run only).
  3. Token: if SONAR_TOKEN in .env is empty or no longer valid, generate a user token and write it into
     .env (gitignored). The token is never printed and never written to a tracked file.
  P19 (ADR 0005): before the analysis, ensure project rota exists and uses quality gate "rota-ci":
     reliability rating A and security rating A on OVERALL code (the CI server is fresh on every
     run, so new-code conditions would never be evaluated). MQR metric keys first, classic keys as
     fallback (UNVERIFIED, QUESTIONS.md P19 U4). Idempotent: an existing rota-ci gate is reused.
  4. Maven wrapper (Invoke-Mvnw: mvnw.cmd on Windows, ./mvnw on Linux)
     -DskipTests package org.sonarsource.scanner.maven:sonar-maven-plugin:sonar against
     http://127.0.0.1:9000, project key rota (root pom). The token goes in through the SONAR_TOKEN
     environment variable of this process only, not on the command line.
  5. Poll the compute-engine task from target/sonar/report-task.txt, then read the quality gate.
  6. Write docs/security/reports/sonar-quality-gate.json, plus sonar-issues.json (open bugs and
     vulnerabilities) and sonar-hotspots.json (hotspots to review), all paginated in full.
  7. scripts/dev-down.ps1 -Stack quality (volumes kept; never with a volume-removal flag).

  Exit 0: report written and quality gate OK. Exit 1: report written, gate not OK. Exit 2: no report.
  Local verify_p18 records the result only; the CI job "sonar" fails on exit != 0 (P19, ADR 0005).
  CI creates a throw-away .env from .env.example with generated SONAR_* values (.github/workflows/ci.yml).
  Web API paths and the token type are UNVERIFIED for this SonarQube release (QUESTIONS.md P18 S5).

.EXAMPLE
  pwsh -NoProfile -File scripts/sonar-scan.ps1
#>
[CmdletBinding()]
param(
    [int]$TimeoutSeconds = 600
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$reports = Join-Path $repoRoot 'docs/security/reports'
New-Item -ItemType Directory -Force -Path $reports | Out-Null
$reportFile = Join-Path $reports 'sonar-quality-gate.json'
$issuesFile = Join-Path $reports 'sonar-issues.json'
$hotspotsFile = Join-Path $reports 'sonar-hotspots.json'
Remove-Item $reportFile, $issuesFile, $hotspotsFile -ErrorAction SilentlyContinue
$envFile = Join-Path $repoRoot '.env'
$sonar = 'http://127.0.0.1:9000'
$projectKey = 'rota'

function Get-EnvValue {
    param([string]$Name)
    foreach ($line in Get-Content $envFile) {
        if ($line -match "^\s*$Name\s*=\s*(.*?)\s*$") { return $Matches[1] }
    }
    return ''
}

# Replaces (or appends) NAME=value in .env, keeping every other line as it is.
function Set-EnvValue {
    param([string]$Name, [string]$Value)
    $lines = @(Get-Content $envFile)
    $found = $false
    $lines = foreach ($line in $lines) {
        if ($line -match "^\s*$Name\s*=") { $found = $true; "$Name=$Value" } else { $line }
    }
    if (-not $found) { $lines = @($lines) + "$Name=$Value" }
    Set-Content -Path $envFile -Value $lines -Encoding utf8
}

function New-BasicHeader {
    param([string]$User, [string]$Password)
    $bytes = [Text.Encoding]::UTF8.GetBytes("${User}:${Password}")
    return @{ Authorization = 'Basic ' + [Convert]::ToBase64String($bytes) }
}

function Test-Login {
    param([hashtable]$Headers)
    try { return [bool](Invoke-RestMethod -Uri "$sonar/api/authentication/validate" -Headers $Headers -TimeoutSec 10).valid }
    catch { return $false }
}

# Collects every page of a Sonar search endpoint (p is 1-based, ps is capped at 500).
function Get-SonarSearch {
    param([string]$Path, [string]$ItemName)
    $items = @()
    $total = 0
    $page = 1
    while ($true) {
        $response = Invoke-RestMethod -Uri "$sonar$Path&p=$page&ps=500" -Headers $auth -TimeoutSec 30
        $total = [int]$response.paging.total
        $pageItems = @($response.$ItemName)
        if ($pageItems.Count -gt 0) { $items += $pageItems }
        if ($items.Count -ge $total -or $pageItems.Count -eq 0) { break }
        $page++
    }
    return @{ total = $total; items = $items }
}

if (-not (Test-Path $envFile -PathType Leaf)) {
    Write-Host '.env not found in the repo root. Copy .env.example to .env and fill the SONAR_* values.' -ForegroundColor Red
    exit 2
}
$adminPassword = Get-EnvValue 'SONAR_ADMIN_PASSWORD'
if (-not $adminPassword) {
    Write-Host 'SONAR_ADMIN_PASSWORD is empty in .env (see .env.example for the password policy).' -ForegroundColor Red
    exit 2
}

$exitCode = 2
try {
    & (Join-Path $PSScriptRoot 'dev-up.ps1') -Stack quality -TimeoutSeconds $TimeoutSeconds
    if ($LASTEXITCODE -ne 0) { throw "dev-up.ps1 -Stack quality exit $LASTEXITCODE" }

    # --- admin password (first run: admin/admin -> SONAR_ADMIN_PASSWORD) ---
    $admin = New-BasicHeader 'admin' $adminPassword
    if (-not (Test-Login $admin)) {
        $form = @{ login = 'admin'; previousPassword = 'admin'; password = $adminPassword }
        Invoke-RestMethod -Method Post -Uri "$sonar/api/users/change_password" -Headers (New-BasicHeader 'admin' 'admin') -Body $form -TimeoutSec 30 | Out-Null
        if (-not (Test-Login $admin)) { throw 'admin login failed after changing the password (check SONAR_ADMIN_PASSWORD against the policy)' }
        Write-Host 'SonarQube admin password set from .env.' -ForegroundColor Green
    }

    # --- analysis token (kept in .env only) ---
    $token = Get-EnvValue 'SONAR_TOKEN'
    if (-not $token -or -not (Test-Login @{ Authorization = "Bearer $token" })) {
        $name = 'rota-local-' + (Get-Date).ToUniversalTime().ToString('yyyyMMddHHmmss')
        $generated = Invoke-RestMethod -Method Post -Uri "$sonar/api/user_tokens/generate" -Headers $admin -Body @{ name = $name } -TimeoutSec 30
        if (-not $generated.token) { throw 'token generation returned no token' }
        $token = $generated.token
        Set-EnvValue 'SONAR_TOKEN' $token
        Write-Host "New SonarQube token '$name' written to .env." -ForegroundColor Green
    }
    $auth = @{ Authorization = "Bearer $token" }

    # --- P19: project + quality gate rota-ci (overall code; ADR 0005) ---
    $found = Invoke-RestMethod -Uri "$sonar/api/projects/search?projects=$projectKey" -Headers $admin -TimeoutSec 10
    if (@($found.components).Count -eq 0) {
        Invoke-RestMethod -Method Post -Uri "$sonar/api/projects/create" -Headers $admin -Body @{ project = $projectKey; name = $projectKey } -TimeoutSec 30 | Out-Null
    }
    $gateName = 'rota-ci'
    $gateExists = $true
    try { Invoke-RestMethod -Uri "$sonar/api/qualitygates/show?name=$gateName" -Headers $admin -TimeoutSec 10 | Out-Null }
    catch { $gateExists = $false }
    if (-not $gateExists) {
        Invoke-RestMethod -Method Post -Uri "$sonar/api/qualitygates/create" -Headers $admin -Body @{ name = $gateName } -TimeoutSec 30 | Out-Null
        # rating 1 = A; GT 1 fails on anything worse than A
        foreach ($pair in @(@('software_quality_reliability_rating', 'reliability_rating'), @('software_quality_security_rating', 'security_rating'))) {
            $added = $false
            foreach ($metric in $pair) {
                try {
                    Invoke-RestMethod -Method Post -Uri "$sonar/api/qualitygates/create_condition" -Headers $admin `
                        -Body @{ gateName = $gateName; metric = $metric; op = 'GT'; error = '1' } -TimeoutSec 30 | Out-Null
                    $added = $true; break
                }
                catch { Write-Host "Metric $metric not accepted, trying the next key." -ForegroundColor Yellow }
            }
            if (-not $added) { throw "no condition could be added for $($pair -join ' / ')" }
        }
        Write-Host "Quality gate $gateName created." -ForegroundColor Green
    }
    Invoke-RestMethod -Method Post -Uri "$sonar/api/qualitygates/select" -Headers $admin -Body @{ gateName = $gateName; projectKey = $projectKey } -TimeoutSec 30 | Out-Null

    # --- analysis ---
    $env:SONAR_TOKEN = $token
    try {
        Invoke-Mvnw -q -DskipTests package org.sonarsource.scanner.maven:sonar-maven-plugin:sonar `
            "-Dsonar.host.url=$sonar" "-Dsonar.projectKey=$projectKey"
        if ($LASTEXITCODE -ne 0) { throw "sonar-maven-plugin exit $LASTEXITCODE" }
    }
    finally { Remove-Item Env:SONAR_TOKEN -ErrorAction SilentlyContinue }

    $taskFile = Join-Path $repoRoot 'target/sonar/report-task.txt'
    if (-not (Test-Path $taskFile)) { throw 'target/sonar/report-task.txt missing after the analysis' }
    $ceTaskId = (Get-Content $taskFile | Where-Object { $_ -like 'ceTaskId=*' } | Select-Object -First 1) -replace '^ceTaskId=', ''
    if (-not $ceTaskId) { throw 'no ceTaskId in report-task.txt' }

    # --- wait for the background task, then read the quality gate ---
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $task = $null
    while ((Get-Date) -lt $deadline) {
        $task = (Invoke-RestMethod -Uri "$sonar/api/ce/task?id=$ceTaskId" -Headers $auth -TimeoutSec 10).task
        if ($task.status -in @('SUCCESS', 'FAILED', 'CANCELED')) { break }
        Start-Sleep -Seconds 3
    }
    if ($task.status -ne 'SUCCESS') { throw "compute-engine task $ceTaskId ended as '$($task.status)'" }
    $gate = (Invoke-RestMethod -Uri "$sonar/api/qualitygates/project_status?analysisId=$($task.analysisId)" -Headers $auth -TimeoutSec 10).projectStatus

    # --- P19: export open bugs/vulnerabilities and security hotspots for triage ---
    $issueResult = Get-SonarSearch -Path "/api/issues/search?componentKeys=$projectKey&types=BUG,VULNERABILITY&statuses=OPEN,CONFIRMED,REOPENED" -ItemName 'issues'
    [ordered]@{
        generatedAt = (Get-Date).ToUniversalTime().ToString('o')
        projectKey  = $projectKey
        analysisId  = $task.analysisId
        total       = $issueResult.total
        issues      = $issueResult.items
    } | ConvertTo-Json -Depth 10 | Set-Content $issuesFile -Encoding utf8

    $hotspotResult = Get-SonarSearch -Path "/api/hotspots/search?project=$projectKey&status=TO_REVIEW" -ItemName 'hotspots'
    [ordered]@{
        generatedAt = (Get-Date).ToUniversalTime().ToString('o')
        projectKey  = $projectKey
        analysisId  = $task.analysisId
        total       = $hotspotResult.total
        hotspots    = $hotspotResult.items
    } | ConvertTo-Json -Depth 10 | Set-Content $hotspotsFile -Encoding utf8

    Write-Host "Sonar issues: $($issueResult.total) open bugs/vulnerabilities (docs/security/reports/sonar-issues.json)" -ForegroundColor Yellow
    Write-Host "Sonar hotspots: $($hotspotResult.total) to review (docs/security/reports/sonar-hotspots.json)" -ForegroundColor Yellow

    # P27: the rota-ci ratings count every issue with a reliability or security impact, including code
    # smells that the BUG/VULNERABILITY export above leaves out; print them so a failed gate names its cause.
    # UNVERIFIED (QUESTIONS.md P27 G10): parameter impactSoftwareQualities on SonarQube 26.x.
    try {
        $impactResult = Get-SonarSearch -Path "/api/issues/search?componentKeys=$projectKey&impactSoftwareQualities=RELIABILITY,SECURITY&statuses=OPEN,CONFIRMED,REOPENED" -ItemName 'issues'
        Write-Host "Sonar issues with a reliability/security impact: $($impactResult.total)" -ForegroundColor Yellow
        foreach ($issue in @($impactResult.items)) {
            $impacts = (@($issue.impacts) | ForEach-Object { "$($_.softwareQuality)/$($_.severity)" }) -join ','
            Write-Host ("  {0} [{1}] {2}:{3} {4}" -f $issue.rule, $impacts, ($issue.component -replace '^[^:]+:', ''), $issue.line, $issue.message)
        }
    }
    catch { Write-Host "Impact issue listing failed: $($_.Exception.Message)" -ForegroundColor Yellow }

    [ordered]@{
        generatedAt = (Get-Date).ToUniversalTime().ToString('o')
        projectKey  = $projectKey
        analysisId  = $task.analysisId
        qualityGateName = $gateName
        qualityGate = $gate.status
        conditions  = $gate.conditions
        dashboard   = "$sonar/dashboard?id=$projectKey"
        enforcement = 'recorded only by local verify_p18; blocking in the CI job sonar (P19, ADR 0005)'
    } | ConvertTo-Json -Depth 6 | Set-Content $reportFile -Encoding utf8

    $color = if ($gate.status -eq 'OK') { 'Green' } else { 'Yellow' }
    Write-Host "Sonar quality gate: $($gate.status) (docs/security/reports/sonar-quality-gate.json)" -ForegroundColor $color
    $exitCode = if ($gate.status -eq 'OK') { 0 } else { 1 }
}
catch {
    Write-Host "Sonar scan failed: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 2
}
finally {
    # volumes kept: dev-down.ps1 never passes -v
    & (Join-Path $PSScriptRoot 'dev-down.ps1') -Stack quality
}
exit $exitCode
