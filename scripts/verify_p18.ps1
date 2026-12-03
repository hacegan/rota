#requires -Version 7.0
<#
.SYNOPSIS
  Rota P18 verifier: security and quality gates (ADR 0005).

.DESCRIPTION
  Needs Docker running, Node/npm on PATH, network for image pulls, and port 8080 free. Dot-sources
  scripts/env.ps1, then:
    static      Dockerfile (VERSIONS.md JRE in both stages, non-root USER, no secrets, no COPY of .env),
                .dockerignore whitelist, quality.yml (no "version:", VERSIONS.md images, 127.0.0.1 ports,
                profile quality, healthchecks, named volumes), .env.example keys, .gitignore (.env and
                reports), pom plugins and npm sbom script on VERSIONS.md versions, scanner images in the
                scripts, hardening code, ASVS / threat model / ADR 0005, dev scripts handle -Stack quality
                and never remove volumes, no absolute machine paths in the P18 files
    trivyignore every .trivyignore entry has a comment line directly above it          (blocking)
    config      docker compose config --quiet, all ten files, profile quality (.env.example)
    1 build     scripts/build.ps1                                                   (blocking)
      test      scripts/test.ps1 (all modules, Testcontainers included)            (blocking)
      reports   SecurityHardeningTest, RosterApiTest, CorsTest, DefaultProfileWiringTest (blocking)
      archunit  all ArchUnit reports green, rules unchanged                        (blocking)
    2 image     docker build -t rota-api:p18 . (repo-root Dockerfile)              (blocking)
    3-5 scan    scripts/security-scan.ps1 -SkipImageBuild, then from its reports:
      gitleaks  no finding                                                         (blocking)
      trivy     trivy-fs.json and trivy-image.json exist, 0 CRITICAL               (blocking)
      sbom      sbom-java.json and sbom-web.json exist, bomFormat CycloneDX        (blocking)
    6 sonar     scripts/sonar-scan.ps1: report produced -> OK (gate status recorded), else WARN
      zap       scripts/zap-baseline.ps1: reports produced -> OK, else WARN
                (non-blocking in P18; CI enforces both from P19, ADR 0005)
  Writes docs/security/reports/verify-p18-summary.json. The P08 E2E is a separate verifier
  (scripts/verify.ps1 p08) and is expected to stay green.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p18
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$composeDir = Join-Path $repoRoot 'platform\compose'
$envExample = Join-Path $repoRoot '.env.example'
$reports = Join-Path $repoRoot 'docs\security\reports'
$imageTag = 'rota-api:p18'
$script:Results = [System.Collections.Generic.List[object]]::new()

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-12} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
}

function Test-SurefireReport {
    param(
        [Parameter(Mandatory)][string]$Module,
        [Parameter(Mandatory)][string]$Pattern
    )
    $report = Get-ChildItem (Join-Path $repoRoot "$Module\target\surefire-reports") -Filter $Pattern -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $report) { return "$Module $Pattern surefire report missing" }
    $text = Get-Content $report.FullName -Raw
    if ($text -notmatch 'Tests run:\s*([0-9]+)' -or [int]$Matches[1] -lt 1) { return "$Module $($report.Name): no tests ran" }
    if ($text -match 'Failures:\s*0' -and $text -match 'Errors:\s*0' -and $text -notmatch 'Skipped:\s*[1-9]') { return $null }
    return "$Module $($report.Name): " + (($text -replace '\r?\n', ' ').Trim())
}

function Get-FileText {
    param([Parameter(Mandatory)][string]$RelativePath)
    $path = Join-Path $repoRoot $RelativePath
    if (Test-Path $path -PathType Leaf) { return Get-Content $path -Raw }
    return $null
}

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

function Get-CodeText {
    param([string]$Text)
    if ($null -eq $Text) { return $null }
    return ($Text -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
}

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

Write-Host 'Rota P18 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker, npm and port 8080 free; Sonar starts and stops the quality stack (volumes kept).' -ForegroundColor Yellow
Write-Host ''

# --- Static checks ---
$staticProblems = @()
$p18Files = @('Dockerfile', '.dockerignore', '.trivyignore', 'platform\compose\quality.yml',
    'docs\security\ASVS.md', 'docs\security\THREAT-MODEL.md', 'docs\security\reports\README.md',
    'docs\adr\0005-security-quality-gates.md',
    'scripts\security-scan.ps1', 'scripts\sonar-scan.ps1', 'scripts\zap-baseline.ps1', 'scripts\verify_p18.ps1',
    'bootstrap\src\main\java\dev\rota\bootstrap\ApiHardeningFilter.java',
    'bootstrap\src\test\java\dev\rota\bootstrap\SecurityHardeningTest.java')
foreach ($file in $p18Files) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $staticProblems += "$($file -replace '\\', '/') missing" }
}

$jre = Get-VersionsValue 'eclipse-temurin'
$dockerfile = Get-CodeText (Get-FileText 'Dockerfile')
if ($dockerfile) {
    $froms = [regex]::Matches($dockerfile, '(?m)^FROM\s+(\S+)') | ForEach-Object { $_.Groups[1].Value }
    if (-not $jre) { $staticProblems += 'VERSIONS.md has no eclipse-temurin row' }
    elseif (@($froms).Count -lt 2 -or @($froms | Where-Object { $_ -ne "eclipse-temurin:$jre" }).Count -gt 0) { $staticProblems += "Dockerfile stages are not all eclipse-temurin:$jre (multi-stage)" }
    $user = [regex]::Matches($dockerfile, '(?m)^USER\s+(\S+)') | Select-Object -Last 1
    if (-not $user -or $user.Groups[1].Value -match '^(root|0)(:|$)') { $staticProblems += 'Dockerfile has no non-root USER' }
    if ($dockerfile -match '(?im)^(ENV|ARG)\s+\S*(PASSWORD|SECRET|TOKEN)') { $staticProblems += 'Dockerfile sets a secret-like ENV/ARG' }
    if ($dockerfile -match '(?im)^COPY\s+.*\.env\b') { $staticProblems += 'Dockerfile copies .env' }
    if ($dockerfile -notmatch 'extract --layers') { $staticProblems += 'Dockerfile does not use the layered jar' }
    if ($dockerfile -match 'server\.address') { $staticProblems += 'Dockerfile pins server.address' }
}
$dockerignore = Get-FileText '.dockerignore'
if ($dockerignore -notmatch '(?m)^\*\s*$') { $staticProblems += '.dockerignore is not a whitelist (starts from *)' }

$quality = Get-CodeText (Get-FileText 'platform\compose\quality.yml')
if ($quality) {
    if ($quality -match '(?m)^version\s*:') { $staticProblems += 'quality.yml has a top-level "version:" key' }
    foreach ($image in @(@{ Name = 'sonarqube'; Row = 'sonarqube' }, @{ Name = 'postgres'; Row = 'postgres' })) {
        $tag = Get-VersionsValue $image.Row
        if (-not $tag) { $staticProblems += "VERSIONS.md has no $($image.Row) row" }
        elseif ($quality -notmatch "(?m)^\s*image:\s*$([regex]::Escape($image.Name)):$([regex]::Escape($tag))\s*$") { $staticProblems += "quality.yml does not use $($image.Name):$tag" }
    }
    $ports = [regex]::Matches($quality, '(?m)^\s*-\s*"([^"]+)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -match ':\d+:\d+$|^\d+:\d+$' }
    foreach ($port in $ports) { if ($port -notmatch '^127\.0\.0\.1:') { $staticProblems += "quality.yml port $port is not bound to 127.0.0.1" } }
    if (([regex]::Matches($quality, '(?m)^\s*profiles:\s*\[quality\]\s*$')).Count -ne 2) { $staticProblems += 'quality.yml: both services need profiles: [quality]' }
    if (([regex]::Matches($quality, '(?m)^\s*healthcheck:')).Count -lt 2) { $staticProblems += 'quality.yml: both services need a healthcheck' }
    foreach ($volume in @('rota-sonardata', 'rota-sonarextensions', 'rota-sonarlogs', 'rota-sonardbdata')) {
        if ($quality -notmatch "(?m)^\s*${volume}:\s*$") { $staticProblems += "named volume $volume missing" }
    }
    if ($quality -match '(?im)^\s*\w*PASSWORD:\s*(?!\$\{)\S') { $staticProblems += 'quality.yml has a literal password' }
}
$envText = Get-FileText '.env.example'
foreach ($key in @('SONAR_TOKEN', 'SONAR_DB_USER', 'SONAR_DB_PASSWORD', 'SONAR_ADMIN_PASSWORD')) {
    if ($envText -notmatch "(?m)^$key=") { $staticProblems += ".env.example lacks $key" }
}
if ($envText -notmatch '(?m)^SONAR_TOKEN=\s*$') { $staticProblems += '.env.example has a SONAR_TOKEN value' }
$gitignore = Get-FileText '.gitignore'
if ($gitignore -notmatch '(?m)^\.env\s*$') { $staticProblems += '.gitignore does not ignore .env' }
if ($gitignore -notmatch '(?m)^docs/security/reports/\*\s*$') { $staticProblems += '.gitignore does not ignore docs/security/reports/*' }

$pom = Get-FileText 'pom.xml'
foreach ($plugin in @(@{ A = 'cyclonedx-maven-plugin'; Row = 'org.cyclonedx:cyclonedx-maven-plugin' },
        @{ A = 'sonar-maven-plugin'; Row = 'org.sonarsource.scanner.maven:sonar-maven-plugin' })) {
    $version = Get-VersionsValue $plugin.Row
    if (-not $version) { $staticProblems += "VERSIONS.md has no $($plugin.Row) row" }
    elseif ($pom -notmatch "(?s)<artifactId>$($plugin.A)</artifactId>\s*<version>$([regex]::Escape($version))</version>") { $staticProblems += "pom.xml does not pin $($plugin.A) $version" }
}
$npmSbom = Get-VersionsValue '@cyclonedx/cyclonedx-npm'
if (-not $npmSbom -or (Get-FileText 'web\package.json') -notmatch [regex]::Escape("@cyclonedx/cyclonedx-npm@$npmSbom")) { $staticProblems += "web/package.json sbom script does not use @cyclonedx/cyclonedx-npm@$npmSbom" }
foreach ($image in @(@{ Name = 'zricethezav/gitleaks'; Script = 'security-scan.ps1' }, @{ Name = 'aquasec/trivy'; Script = 'security-scan.ps1' },
        @{ Name = 'zaproxy/zap-stable'; Script = 'zap-baseline.ps1' })) {
    $tag = Get-VersionsValue $image.Name
    if (-not $tag -or -not (Get-FileText "scripts\$($image.Script)").Contains("'$($image.Name):$tag'")) { $staticProblems += "$($image.Script) does not use $($image.Name):$tag" }
}
$filter = Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\ApiHardeningFilter.java'
foreach ($needle in @('X-Content-Type-Options', 'Content-Security-Policy', 'MAX_BODY_BYTES', 'invalidParameter')) {
    if (-not $filter -or -not $filter.Contains($needle)) { $staticProblems += "ApiHardeningFilter lacks $needle" }
}
if ((Get-FileText 'bootstrap\src\main\java\dev\rota\bootstrap\ApiExceptionHandler.java') -notmatch 'ExceptionHandler\(RuntimeException\.class\)') { $staticProblems += 'ApiExceptionHandler has no catch-all' }
if ((Get-FileText 'bootstrap\src\main\resources\application.properties') -notmatch '(?m)^server\.error\.include-stacktrace=never') { $staticProblems += 'application.properties lacks server.error.include-stacktrace=never' }
$asvs = Get-FileText 'docs\security\ASVS.md'
if ($asvs -notmatch '\bGAP\b') { $staticProblems += 'ASVS.md marks no GAP' }
$adr = Get-FileText 'docs\adr\0005-security-quality-gates.md'
if ($adr -notmatch 'P19' -or $adr -notmatch '(?i)blocking') { $staticProblems += 'ADR 0005 does not state blocking now vs CI (P19)' }
foreach ($script in @('dev-up.ps1', 'dev-down.ps1')) {
    $text = Get-FileText "scripts\$script"
    if ($text -notmatch 'quality\.yml' -or $text -notmatch "'quality'") { $staticProblems += "$script does not handle -Stack quality" }
}
$downCode = Get-CodeText (Get-FileText 'scripts\dev-down.ps1')
if ($downCode -match 'compose[^\n]*\b(down|rm)\b[^\n]*\s(-v\b|--volumes)') { $staticProblems += 'dev-down.ps1 removes volumes' }
if ((Get-CodeText (Get-FileText 'scripts\sonar-scan.ps1')) -match '\s-v\b|--volumes') { $staticProblems += 'sonar-scan.ps1 removes volumes' }
foreach ($file in $p18Files) {
    $text = Get-FileText $file
    if ($text -and $text -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $staticProblems += "$($file -replace '\\', '/') has an absolute machine path" }
}
if ($staticProblems.Count -gt 0) { Add-Result -Name 'static' -Status FAIL -Detail ($staticProblems -join '; ') }
else { Add-Result -Name 'static' -Status OK -Detail 'Dockerfile, quality.yml, env keys, SBOM plugins, scanner images, hardening, docs, dev scripts' }

# .trivyignore: every entry needs a justification comment directly above it
$entryProblems = @()
$previous = ''
foreach ($line in @(Get-Content (Join-Path $repoRoot '.trivyignore'))) {
    $trimmed = $line.Trim()
    if ($trimmed -and -not $trimmed.StartsWith('#') -and -not $previous.StartsWith('#')) { $entryProblems += $trimmed }
    $previous = $trimmed
}
if ($entryProblems.Count -gt 0) { Add-Result -Name 'trivyignore' -Status FAIL -Detail ('entries without justification: ' + ($entryProblems -join ', ')) }
else { Add-Result -Name 'trivyignore' -Status OK -Detail 'every exception has a justification comment' }

# --- Docker ---
$dockerOk = $false
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Add-Result -Name 'docker' -Status FAIL -Detail 'docker not on PATH' }
else {
    & docker info *> $null
    if ($LASTEXITCODE -eq 0) { $dockerOk = $true; Add-Result -Name 'docker' -Status OK -Detail 'daemon reachable' }
    else { Add-Result -Name 'docker' -Status FAIL -Detail "docker info exit $LASTEXITCODE (start Docker Desktop)" }
}

if ($dockerOk) {
    $esTag = Get-VersionsValue 'elasticsearch'
    if ($esTag) { $env:ELASTICSEARCH_TAG = $esTag }
    $files = @('postgres.yml', 'kafka.yml', 'connect.yml', 'redis.yml', 'elasticsearch.yml', 'mongodb.yml', 'rabbitmq.yml', 'obs.yml', 'obs2.yml', 'quality.yml') |
        ForEach-Object { '-f'; (Join-Path $composeDir $_) }
    & docker compose --env-file $envExample @files --profile quality config --quiet | Out-Host
    if ($LASTEXITCODE -eq 0) { Add-Result -Name 'config' -Status OK -Detail 'docker compose config --quiet (all ten files, profile quality)' }
    else { Add-Result -Name 'config' -Status FAIL -Detail "docker compose config exit $LASTEXITCODE" }
}
else { Add-Result -Name 'config' -Status FAIL -Detail 'skipped (Docker not reachable)' }

# --- 1. build + tests + ArchUnit ---
& (Join-Path $PSScriptRoot 'build.ps1')
$buildExit = $LASTEXITCODE
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'mvnw -q -DskipTests package' }
else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }

if ($buildExit -eq 0 -and $dockerOk) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test' }
    else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed or Docker not reachable)' }

$reportGroups = @(
    @{ Name = 'reports'; Detail = 'hardening, synchronous API, CORS and default wiring green'; Checks = @(
            @{ M = 'bootstrap'; P = '*SecurityHardeningTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*CorsTest*.txt' },
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'all ArchUnit rules (unchanged) green'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'persistence'; P = '*PersistenceArchitectureTest*.txt' },
            @{ M = 'messaging'; P = '*MessagingArchitectureTest*.txt' },
            @{ M = 'projection'; P = '*ProjectionArchitectureTest*.txt' },
            @{ M = 'search'; P = '*SearchArchitectureTest*.txt' },
            @{ M = 'jobs'; P = '*JobsArchitectureTest*.txt' },
            @{ M = 'saga'; P = '*SagaArchitectureTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    if ($problems.Count -eq 0) { Add-Result -Name $group.Name -Status OK -Detail $group.Detail }
    else { Add-Result -Name $group.Name -Status FAIL -Detail ($problems -join '; ') }
}

# --- 2. Dockerfile builds ---
$imageOk = $false
if ($dockerOk -and $buildExit -eq 0) {
    & docker build -t $imageTag $repoRoot | Out-Host
    if ($LASTEXITCODE -eq 0) { $imageOk = $true; Add-Result -Name 'image' -Status OK -Detail "docker build -t $imageTag ." }
    else { Add-Result -Name 'image' -Status FAIL -Detail "docker build exit $LASTEXITCODE" }
}
else { Add-Result -Name 'image' -Status FAIL -Detail 'skipped (Docker not reachable or build failed)' }

# --- 3-5. security scan (gitleaks, trivy fs + image, SBOMs); gates evaluated from the reports ---
if ($dockerOk -and $imageOk) {
    & (Join-Path $PSScriptRoot 'security-scan.ps1') -ImageTag $imageTag -SkipImageBuild
    Write-Host "security-scan.ps1 exit $LASTEXITCODE"
}

$gitleaksReport = Join-Path $reports 'gitleaks.json'
if (-not (Test-Path $gitleaksReport)) { Add-Result -Name 'gitleaks' -Status FAIL -Detail 'docs/security/reports/gitleaks.json missing' }
else {
    $leaks = @(Get-Content $gitleaksReport -Raw | ConvertFrom-Json).Count
    if ($leaks -eq 0) { Add-Result -Name 'gitleaks' -Status OK -Detail 'no leaks in the git history' }
    else { Add-Result -Name 'gitleaks' -Status FAIL -Detail "$leaks finding(s) (docs/security/reports/gitleaks.json)" }
}

$trivyProblems = @()
$trivyCounts = @()
foreach ($name in @('trivy-fs.json', 'trivy-image.json')) {
    $path = Join-Path $reports $name
    if (-not (Test-Path $path)) { $trivyProblems += "$name missing"; continue }
    try {
        $critical = Get-TrivyCriticalCount $path
        $trivyCounts += "$name CRITICAL=$critical"
        if ($critical -gt 0) { $trivyProblems += "$name has $critical CRITICAL (fix, or justify in .trivyignore)" }
    }
    catch { $trivyProblems += "$name does not parse: $($_.Exception.Message)" }
}
if ($trivyProblems.Count -gt 0) { Add-Result -Name 'trivy' -Status FAIL -Detail ($trivyProblems -join '; ') }
else { Add-Result -Name 'trivy' -Status OK -Detail ($trivyCounts -join ', ') }

$sbomProblems = @()
foreach ($name in @('sbom-java.json', 'sbom-web.json')) {
    $path = Join-Path $reports $name
    if (-not (Test-Path $path)) { $sbomProblems += "$name missing"; continue }
    try {
        $bom = Get-Content $path -Raw | ConvertFrom-Json
        if ($bom.bomFormat -ne 'CycloneDX') { $sbomProblems += "$name is not CycloneDX" }
        elseif (@($bom.components).Count -lt 1) { $sbomProblems += "$name lists no components" }
    }
    catch { $sbomProblems += "$name does not parse" }
}
if ($sbomProblems.Count -gt 0) { Add-Result -Name 'sbom' -Status FAIL -Detail ($sbomProblems -join '; ') }
else { Add-Result -Name 'sbom' -Status OK -Detail 'sbom-java.json and sbom-web.json (CycloneDX)' }

# --- 6. Sonar + ZAP: produced and recorded, non-blocking until P19 CI ---
$sonarGate = $null
if ($dockerOk -and $buildExit -eq 0) {
    & (Join-Path $PSScriptRoot 'sonar-scan.ps1')
    $sonarExit = $LASTEXITCODE
    $sonarReport = Join-Path $reports 'sonar-quality-gate.json'
    if (Test-Path $sonarReport) {
        $sonarGate = (Get-Content $sonarReport -Raw | ConvertFrom-Json).qualityGate
        Add-Result -Name 'sonar' -Status OK -Detail "report recorded, quality gate $sonarGate (non-blocking until P19)"
    }
    else { Add-Result -Name 'sonar' -Status WARN -Detail "no report (sonar-scan.ps1 exit $sonarExit; non-blocking until P19)" }

    & (Join-Path $PSScriptRoot 'zap-baseline.ps1')
    $zapExit = $LASTEXITCODE
    if ((Test-Path (Join-Path $reports 'zap-baseline.html')) -and (Test-Path (Join-Path $reports 'zap-baseline.json'))) {
        $zapState = if ($zapExit -eq 0) { 'no FAIL rules' } else { "zap-baseline.ps1 exit $zapExit" }
        Add-Result -Name 'zap' -Status OK -Detail "reports recorded, $zapState (non-blocking until P19)"
    }
    else { Add-Result -Name 'zap' -Status WARN -Detail "no report (zap-baseline.ps1 exit $zapExit; non-blocking until P19)" }
}
else {
    Add-Result -Name 'sonar' -Status WARN -Detail 'skipped (Docker not reachable or build failed)'
    Add-Result -Name 'zap' -Status WARN -Detail 'skipped (Docker not reachable or build failed)'
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
New-Item -ItemType Directory -Force -Path $reports | Out-Null
[ordered]@{
    generatedAt = (Get-Date).ToUniversalTime().ToString('o')
    sonarQualityGate = $sonarGate
    results = $script:Results
    passed = ($failed.Count -eq 0)
} | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $reports 'verify-p18-summary.json') -Encoding utf8

Write-Host ''
Write-Host ("P18 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)

if ($failed.Count -gt 0) {
    Write-Host 'P18 verify FAILED.' -ForegroundColor Red
    exit 1
}

Write-Host 'P18 verify passed.' -ForegroundColor Green
exit 0
