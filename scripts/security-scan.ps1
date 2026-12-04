#requires -Version 7.0
<#
.SYNOPSIS
  P18 security scan: gitleaks, Trivy (filesystem + API image) and CycloneDX SBOMs (Java + web).

.DESCRIPTION
  Every scanner runs through "docker run" with the VERSIONS.md image; nothing is installed locally.
  The Java SBOM uses the Maven wrapper (cyclonedx-maven-plugin from the root pom) and the web SBOM uses
  the host Node/npm through "npm run sbom" in web/ (@cyclonedx/cyclonedx-npm via npx; VERSIONS.md has no
  Node image, QUESTIONS.md P18 S10).

  Reports, all under docs/security/reports/ (gitignored):
    gitleaks.json        gitleaks detect over the git history (redacted)
    trivy-fs.json        trivy fs of the repo (vulnerabilities + secrets), .trivyignore applied
    trivy-image.json     trivy image of the API image (docker build of the repo-root Dockerfile)
    sbom-java.json       CycloneDX JSON, aggregate over all Maven modules
    sbom-web.json        CycloneDX JSON from web/package-lock.json
    security-scan-summary.json

  Gates (ADR 0005): exit 1 if gitleaks found a leak, a Trivy report has a CRITICAL finding (exceptions
  only through .trivyignore), a step failed or an SBOM is missing; otherwise exit 0. Trivy itself runs
  with --exit-code 0; this script counts CRITICAL findings from the JSON.

  Needs: Docker running, the Maven wrapper, Node/npm on PATH, network for image pulls and the Trivy DB
  (cached in the named volume rota-trivycache). The image tarball for Trivy is written to
  bootstrap/target/ and deleted afterwards.

.PARAMETER ImageTag
  Tag for the API image. Default rota-api:p18.

.PARAMETER SkipImageBuild
  Scan an existing image with that tag instead of running docker build.

.PARAMETER Only
  P19: run only these steps (gitleaks, trivy-fs, trivy-image, sbom-java, sbom-web); default all. The
  CI jobs use it to run one gate each (.github/workflows/ci.yml); the gate rules are unchanged.

  Windows (local) and Linux (CI): Maven through Invoke-Mvnw (scripts/env.ps1); on Linux the reports
  folder is made writable for the non-root gitleaks container user.

.EXAMPLE
  pwsh -NoProfile -File scripts/security-scan.ps1
  pwsh -NoProfile -File scripts/security-scan.ps1 -Only gitleaks
#>
[CmdletBinding()]
param(
    [string]$ImageTag = 'rota-api:p18',
    [switch]$SkipImageBuild,
    [ValidateSet('gitleaks', 'trivy-fs', 'trivy-image', 'sbom-java', 'sbom-web')]
    [string[]]$Only = @('gitleaks', 'trivy-fs', 'trivy-image', 'sbom-java', 'sbom-web')
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$reports = Join-Path $repoRoot 'docs/security/reports'
New-Item -ItemType Directory -Force -Path $reports | Out-Null
# Linux: bind-mounted folders keep host permissions; the gitleaks image user is not the runner user.
if (-not $IsWindows) { & chmod a+rwx $reports }

# Images from VERSIONS.md (P18 rows); keep in step (verify_p18 checks).
$gitleaksImage = 'zricethezav/gitleaks:v8.30.1'
$trivyImage = 'aquasec/trivy:0.77.0'
$npm = if ($IsWindows) { 'npm.cmd' } else { 'npm' }

$script:Steps = [ordered]@{}
function Set-Step {
    param([string]$Name, [ValidateSet('OK', 'FAIL')][string]$Status, [string]$Detail = '')
    $script:Steps[$Name] = [ordered]@{ status = $Status; detail = $Detail }
    $color = if ($Status -eq 'OK') { 'Green' } else { 'Red' }
    Write-Host ("{0,-4}  {1,-12} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
}

# CRITICAL findings in a Trivy JSON report (vulnerabilities, secrets, misconfigurations).
function Get-TrivyCriticalCount {
    param([string]$Path)
    $json = Get-Content $Path -Raw | ConvertFrom-Json
    $count = 0
    foreach ($result in @($json.Results)) {
        foreach ($list in @($result.Vulnerabilities, $result.Secrets, $result.Misconfigurations)) {
            $count += @($list | Where-Object { $_ -and $_.Severity -eq 'CRITICAL' }).Count
        }
    }
    return $count
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'docker not found on PATH.' -ForegroundColor Red
    exit 2
}
& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host 'Docker daemon not reachable (start Docker Desktop).' -ForegroundColor Red
    exit 2
}

# --- gitleaks: git history, redacted; exit 1 = leaks found ---
$leaks = $null
if ($Only -contains 'gitleaks') {
    $gitleaksReport = Join-Path $reports 'gitleaks.json'
    Remove-Item $gitleaksReport -ErrorAction SilentlyContinue
    # safe.directory: the bind mount is owned by another uid than the container user (UNVERIFIED, P18 S3)
    & docker run --rm -v "${repoRoot}:/repo" --entrypoint sh $gitleaksImage -c `
        'git config --global --add safe.directory /repo && gitleaks detect --source /repo --redact --no-banner --report-format json --report-path /repo/docs/security/reports/gitleaks.json --exit-code 1' | Out-Host
    $gitleaksExit = $LASTEXITCODE
    $leaks = if (Test-Path $gitleaksReport) { @(Get-Content $gitleaksReport -Raw | ConvertFrom-Json).Count } else { -1 }
    if ($gitleaksExit -eq 0 -and $leaks -eq 0) { Set-Step 'gitleaks' OK 'no leaks' }
    elseif ($gitleaksExit -eq 1 -and $leaks -gt 0) { Set-Step 'gitleaks' FAIL "$leaks finding(s), see docs/security/reports/gitleaks.json" }
    else { Set-Step 'gitleaks' FAIL "gitleaks exit $gitleaksExit, report entries $leaks" }
}

# --- Trivy common arguments: shared DB cache volume, .trivyignore, JSON, never fail by itself ---
# Local Maven cache: Trivy resolves pom.xml parent/BOM versions from ~/.m2/repository when it is
# present. Without it the scan queries Maven Central, which rate-limits this host (HTTP 429).
$m2 = Join-Path $HOME '.m2/repository'
$trivyMounts = @('-v', 'rota-trivycache:/cache', '-v', "${repoRoot}:/repo:ro", '-v', "${reports}:/reports")
if (Test-Path $m2) { $trivyMounts += @('-v', "${m2}:/root/.m2/repository:ro") }
$trivyRun = @('run', '--rm') + $trivyMounts
# 30m: the first image scan also downloads the Java DB; the default 5m deadline is too short.
$trivyCommon = @('--cache-dir', '/cache', '--ignorefile', '/repo/.trivyignore', '--format', 'json', '--exit-code', '0', '--no-progress', '--timeout', '30m')

# --- trivy fs ---
$fsCritical = $null
if ($Only -contains 'trivy-fs') {
    & docker @trivyRun $trivyImage fs @trivyCommon --scanners vuln,secret `
        --skip-dirs '**/target' --skip-dirs '**/node_modules' --skip-dirs '**/.next' --skip-dirs '.git' --skip-dirs 'docs/security/reports' `
        --output /reports/trivy-fs.json /repo | Out-Host
    $fsReport = Join-Path $reports 'trivy-fs.json'
    if ($LASTEXITCODE -eq 0 -and (Test-Path $fsReport)) {
        $fsCritical = Get-TrivyCriticalCount $fsReport
        if ($fsCritical -eq 0) { Set-Step 'trivy-fs' OK 'no CRITICAL' }
        else { Set-Step 'trivy-fs' FAIL "$fsCritical CRITICAL finding(s), see docs/security/reports/trivy-fs.json" }
    }
    else { Set-Step 'trivy-fs' FAIL "trivy fs exit $LASTEXITCODE or no report" }
}

# --- API image: docker build, docker save, trivy image --input ---
$imageCritical = $null
$imageOk = $Only -contains 'trivy-image'
if ($imageOk -and -not $SkipImageBuild) {
    $jar = Get-ChildItem (Join-Path $repoRoot 'bootstrap/target') -Filter 'rota-bootstrap-*.jar' -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notlike '*.original' }
    if (@($jar).Count -ne 1) {
        Set-Step 'image-build' FAIL "expected one bootstrap/target/rota-bootstrap-*.jar, found $(@($jar).Count); run scripts/build.ps1 first"
        $imageOk = $false
    }
    else {
        & docker build -t $ImageTag $repoRoot | Out-Host
        if ($LASTEXITCODE -eq 0) { Set-Step 'image-build' OK "docker build -t $ImageTag" }
        else { Set-Step 'image-build' FAIL "docker build exit $LASTEXITCODE"; $imageOk = $false }
    }
}
if ($imageOk) {
    $tar = Join-Path $repoRoot 'bootstrap/target/rota-api-image.tar'
    try {
        & docker save -o $tar $ImageTag
        if ($LASTEXITCODE -ne 0) { throw "docker save exit $LASTEXITCODE" }
        $tarDir = Split-Path -Parent $tar
        & docker run --rm -v 'rota-trivycache:/cache' -v "${repoRoot}:/repo:ro" -v "${reports}:/reports" -v "${tarDir}:/input:ro" `
            $trivyImage image @trivyCommon --scanners vuln,secret --input /input/rota-api-image.tar --output /reports/trivy-image.json | Out-Host
        if ($LASTEXITCODE -ne 0) { throw "trivy image exit $LASTEXITCODE" }
        $imageCritical = Get-TrivyCriticalCount (Join-Path $reports 'trivy-image.json')
        if ($imageCritical -eq 0) { Set-Step 'trivy-image' OK "no CRITICAL in $ImageTag" }
        else { Set-Step 'trivy-image' FAIL "$imageCritical CRITICAL finding(s), see docs/security/reports/trivy-image.json" }
    }
    catch { Set-Step 'trivy-image' FAIL $_.Exception.Message }
    finally { Remove-Item $tar -ErrorAction SilentlyContinue }
}
elseif ($Only -contains 'trivy-image') { Set-Step 'trivy-image' FAIL 'skipped (no image)' }

# --- SBOM Java: aggregate CycloneDX over the reactor (package first so module artifacts resolve) ---
if ($Only -contains 'sbom-java') {
    $javaSbom = Join-Path $reports 'sbom-java.json'
    Remove-Item $javaSbom -ErrorAction SilentlyContinue
    Invoke-Mvnw -q -DskipTests package org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom
    $built = Join-Path $repoRoot 'target/rota-sbom-java.json'
    if ($LASTEXITCODE -eq 0 -and (Test-Path $built)) {
        Copy-Item $built $javaSbom -Force
        Set-Step 'sbom-java' OK 'docs/security/reports/sbom-java.json'
    }
    else { Set-Step 'sbom-java' FAIL "cyclonedx-maven-plugin exit $LASTEXITCODE or target/rota-sbom-java.json missing" }
}

# --- SBOM web: npm run sbom (web/package.json) from package-lock.json, production dependencies ---
$webSbom = Join-Path $reports 'sbom-web.json'
if ($Only -notcontains 'sbom-web') { }
elseif (-not (Get-Command $npm -ErrorAction SilentlyContinue)) { Remove-Item $webSbom -ErrorAction SilentlyContinue; Set-Step 'sbom-web' FAIL 'npm not on PATH' }
else {
    Remove-Item $webSbom -ErrorAction SilentlyContinue
    Push-Location (Join-Path $repoRoot 'web')
    try { & $npm run --silent sbom | Out-Host; $npmExit = $LASTEXITCODE }
    finally { Pop-Location }
    if ($npmExit -eq 0 -and (Test-Path $webSbom)) { Set-Step 'sbom-web' OK 'docs/security/reports/sbom-web.json' }
    else { Set-Step 'sbom-web' FAIL "npm run sbom exit $npmExit or report missing" }
}

# --- Summary ---
$failed = @($script:Steps.Keys | Where-Object { $script:Steps[$_].status -eq 'FAIL' })
[ordered]@{
    generatedAt     = (Get-Date).ToUniversalTime().ToString('o')
    image           = $ImageTag
    gitleaksFindings = $leaks
    trivyFsCritical = $fsCritical
    trivyImageCritical = $imageCritical
    steps           = $script:Steps
    passed          = ($failed.Count -eq 0)
} | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $reports 'security-scan-summary.json') -Encoding utf8

if ($failed.Count -gt 0) {
    Write-Host ("Security scan FAILED: {0}" -f ($failed -join ', ')) -ForegroundColor Red
    exit 1
}
Write-Host 'Security scan passed.' -ForegroundColor Green
exit 0
