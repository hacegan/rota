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
  4. mvnw -DskipTests package org.sonarsource.scanner.maven:sonar-maven-plugin:sonar against
     http://127.0.0.1:9000, project key rota (root pom). The token goes in through the SONAR_TOKEN
     environment variable of this process only, not on the command line.
  5. Poll the compute-engine task from target/sonar/report-task.txt, then read the quality gate.
  6. Write docs/security/reports/sonar-quality-gate.json.
  7. scripts/dev-down.ps1 -Stack quality (volumes kept; never with a volume-removal flag).

  Exit 0: report written and quality gate OK. Exit 1: report written, gate not OK. Exit 2: no report.
  P18 records the result only (non-blocking in verify_p18); CI enforces it from P19 (ADR 0005).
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
$reports = Join-Path $repoRoot 'docs\security\reports'
New-Item -ItemType Directory -Force -Path $reports | Out-Null
$reportFile = Join-Path $reports 'sonar-quality-gate.json'
Remove-Item $reportFile -ErrorAction SilentlyContinue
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

    # --- analysis ---
    $env:SONAR_TOKEN = $token
    try {
        & (Join-Path $repoRoot 'mvnw.cmd') -q -DskipTests package org.sonarsource.scanner.maven:sonar-maven-plugin:sonar `
            "-Dsonar.host.url=$sonar" "-Dsonar.projectKey=$projectKey"
        if ($LASTEXITCODE -ne 0) { throw "sonar-maven-plugin exit $LASTEXITCODE" }
    }
    finally { Remove-Item Env:SONAR_TOKEN -ErrorAction SilentlyContinue }

    $taskFile = Join-Path $repoRoot 'target\sonar\report-task.txt'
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

    [ordered]@{
        generatedAt = (Get-Date).ToUniversalTime().ToString('o')
        projectKey  = $projectKey
        analysisId  = $task.analysisId
        qualityGate = $gate.status
        conditions  = $gate.conditions
        dashboard   = "$sonar/dashboard?id=$projectKey"
        enforcement = 'recorded only in P18; CI enforces from P19 (ADR 0005)'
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
