#requires -Version 7.0
<#
.SYNOPSIS
  Rota P19 verifier: CI/CD on GitHub Actions (ci.yml, release.yml), cross-platform scripts, branch
  protection script, gates blocking in CI (ADR 0005).

.DESCRIPTION
  Needs Docker running (actionlint image, Testcontainers). Dot-sources scripts/env.ps1, then:
    placement  ci.yml and release.yml are in .github/workflows/ and no longer staged in platform/ci/
               (the company sandbox stages them there; the checks below read whichever copy exists)
    static     files exist; SECURITY.md / CONTRIBUTING.md / BRANCH-PROTECTION.md / ADR 0005 content;
               zap-rules.tsv format with at least one FAIL rule; no absolute machine paths and no
               token-like strings in the P19 files
    pins       every `uses:` in both workflows is owner/repo@<40-hex SHA> and that SHA is the one
               VERSIONS.md records for the action
    runners    every runs-on is a GitHub-hosted ubuntu-* label; no self-hosted anywhere
    perms      top-level permissions in both workflows; ci.yml grants no write at all; release.yml image job
               writes only packages + id-token and reads contents, the P28 github-release job writes only
               contents; no write-all/read-all; no
               pull_request_target
    ci         triggers (pull_request, push main), concurrency cancel-in-progress, the job names
               equal the required checks of scripts/apply-branch-protection.ps1, each gate script is
               called, caches and report uploads present
    release    v* tag trigger, ghcr.io with GITHUB_TOKEN, cosign sign + attest (SBOM)
    xplat      env.ps1 has a Windows (Adoptium, mvnw.cmd) and a Linux (/usr/lib/jvm, ./mvnw) branch
               and honours JAVA_HOME; in every script, Windows-only tools (mvnw.cmd, npm.cmd, npx.cmd,
               java.exe) appear only behind $IsWindows and Get-NetTCPConnection never; Maven callers
               use Invoke-Mvnw; no backslash separator in Join-Path arguments, path parameters or
               path-variable assignments of the Linux-run scripts (the detector self-tests first)
    actionlint docker run rhysd/actionlint (VERSIONS.md) on both workflow files       (blocking)
    protect    scripts/apply-branch-protection.ps1 -SelfTest (merge never weakens)    (blocking)
    build      scripts/build.ps1                                                      (blocking)
    test       scripts/test.ps1 (all modules, Testcontainers included)                (blocking)
    reports    SecurityHardeningTest, RosterApiTest, CorsTest, DefaultProfileWiringTest
    archunit   all ArchUnit reports green, rules unchanged
  The P08 E2E is a separate verifier (scripts/verify.ps1 p08) and must stay green. The workflows
  themselves only run on GitHub; the first green CI run is the evidence for the jobs.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p19
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$script:Results = [System.Collections.Generic.List[object]]::new()

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-11} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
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

# YAML / PowerShell text without full-line comments.
function Get-CodeText {
    param([string]$Text)
    return ($Text -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
}

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

# VERSIONS.md P19 table: | `owner/repo` | tag | `sha` |
function Get-VersionsSha {
    param([Parameter(Mandatory)][string]$Action)
    $pattern = '^\|\s*`' + [regex]::Escape($Action) + '`\s*\|[^|]*\|\s*`([0-9a-f]{40})`'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

# PowerShell code without <# ... #> help blocks and full-line comments.
function Get-ScriptCode {
    param([string]$Text)
    return Get-CodeText ([regex]::Replace($Text, '(?s)<#.*?#>', ''))
}

# Backslash path separators where a PATH is built: Join-Path arguments, path parameters given a literal,
# and assignments of a literal to a path-like variable. Other string literals (regexes, messages) on
# the same line are not inspected, so `Join-Path ... -Pattern '^\|...'` is not a hit.
function Get-BackslashPathHits {
    param([string]$Code)
    $quoted = '(''[^''\r\n]*''|"[^"\r\n]*")'
    $hits = @()
    # groups: 1 = parent argument (2 = its quoted form), 3 = quoted child argument
    foreach ($m in [regex]::Matches($Code, "Join-Path\s+(?:-Path\s+)?($quoted|\([^()\r\n]*\)|\S+)\s+(?:-ChildPath\s+)?$quoted")) {
        foreach ($value in @($m.Groups[1].Value, $m.Groups[3].Value)) {
            if ($value -match '^[''"]' -and $value.Contains('\')) { $hits += $m.Value; break }
        }
    }
    foreach ($m in [regex]::Matches($Code, "(?<![\w-])-(?:Path|LiteralPath|FilePath|Destination|ChildPath|WorkingDirectory)\s+$quoted")) {
        if ($m.Groups[1].Value.Contains('\')) { $hits += $m.Value }
    }
    foreach ($m in [regex]::Matches($Code, "(?im)^\s*\`$\w*(?:path|dir|file|folder|root|report|log|jar|tar)\w*\s*=\s*$quoted")) {
        if ($m.Groups[1].Value.Contains('\')) { $hits += $m.Value.Trim() }
    }
    return $hits
}

function Test-SurefireReport {
    param([Parameter(Mandatory)][string]$Module, [Parameter(Mandatory)][string]$Pattern)
    $report = Get-ChildItem (Join-Path $repoRoot "$Module/target/surefire-reports") -Filter $Pattern -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $report) { return "$Module $Pattern surefire report missing" }
    $text = Get-Content $report.FullName -Raw
    if ($text -notmatch 'Tests run:\s*([0-9]+)' -or [int]$Matches[1] -lt 1) { return "$Module $($report.Name): no tests ran" }
    if ($text -match 'Failures:\s*0' -and $text -match 'Errors:\s*0' -and $text -notmatch 'Skipped:\s*[1-9]') { return $null }
    return "$Module $($report.Name): " + (($text -replace '\r?\n', ' ').Trim())
}

Write-Host 'Rota P19 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host ''

# Workflows live in .github/workflows/. The company sandbox cannot write there and stages them in
# platform/ci/; local moves them with git mv (.agent/HANDOFF.md). Every check below runs on whichever
# copy exists; "placement" fails until they are in .github/workflows/ and the staging copies are gone.
$finalDir = '.github/workflows'
$stageDir = 'platform/ci'
$names = @('ci.yml', 'release.yml')
$inFinal = @($names | Where-Object { Test-Path (Join-Path $repoRoot "$finalDir/$_") -PathType Leaf })
$inStage = @($names | Where-Object { Test-Path (Join-Path $repoRoot "$stageDir/$_") -PathType Leaf })
$wfDir = if ($inFinal.Count -gt 0 -or $inStage.Count -eq 0) { $finalDir } else { $stageDir }
$workflows = @($names | ForEach-Object { "$wfDir/$_" })
$p19Files = $workflows + @('scripts/env.ps1', 'scripts/build.ps1', 'scripts/test.ps1', 'scripts/security-scan.ps1',
    'scripts/sonar-scan.ps1', 'scripts/zap-baseline.ps1', 'scripts/apply-branch-protection.ps1', 'scripts/verify_p19.ps1',
    'docs/ci/BRANCH-PROTECTION.md', 'docs/security/zap-rules.tsv', 'docs/adr/0005-security-quality-gates.md',
    'SECURITY.md', 'CONTRIBUTING.md')
$ciText = Get-CodeText (Get-FileText $workflows[0])
$releaseText = Get-CodeText (Get-FileText $workflows[1])

# --- placement ---
if ($inFinal.Count -eq 2 -and $inStage.Count -eq 0) { Add-Result -Name 'placement' -Status OK -Detail "$finalDir/ci.yml and release.yml in place" }
elseif ($inFinal.Count -eq 0 -and $inStage.Count -eq 2) { Add-Result -Name 'placement' -Status FAIL -Detail "workflows still staged in $stageDir/; run the git mv commands in .agent/HANDOFF.md (checks below use the staged copies)" }
else { Add-Result -Name 'placement' -Status FAIL -Detail ("expected both workflows only in {0}/ (found there: [{1}], in {2}/: [{3}])" -f $finalDir, ($inFinal -join ', '), $stageDir, ($inStage -join ', ')) }

# --- static ---
$problems = @()
foreach ($file in $p19Files) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing"; continue }
    $text = Get-FileText $file
    if ($text -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
    if ($text -match '(ghp_|gho_|github_pat_)[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----') { $problems += "$file has a token-like string" }
}
$security = Get-FileText 'SECURITY.md'
if ($security -notmatch '(?i)report' -or $security -notmatch '(?i)private') { $problems += 'SECURITY.md does not say how to report privately' }
$contributing = Get-FileText 'CONTRIBUTING.md'
foreach ($needle in @('Windows', 'Linux', 'verify.ps1', 'Reproduce CI')) {
    if (-not $contributing.Contains($needle)) { $problems += "CONTRIBUTING.md lacks '$needle'" }
}
if (-not (Get-FileText 'docs/ci/BRANCH-PROTECTION.md').Contains('apply-branch-protection.ps1')) { $problems += 'BRANCH-PROTECTION.md does not reference the script' }
$adr = Get-FileText 'docs/adr/0005-security-quality-gates.md'
if ($adr -notmatch 'ci\.yml' -or $adr -notmatch 'rota-ci' -or $adr -notmatch 'zap-rules\.tsv') { $problems += 'ADR 0005 does not record the CI enforcement (ci.yml, rota-ci gate, zap-rules.tsv)' }
$zapRules = @((Get-FileText 'docs/security/zap-rules.tsv') -split '\r?\n' | Where-Object { $_.Trim() })
foreach ($line in $zapRules) { if ($line -notmatch '^\d+\t(FAIL|WARN|IGNORE|INFO|OUTOFSCOPE)\t') { $problems += "zap-rules.tsv bad line '$line'" } }
if (-not ($zapRules | Where-Object { $_ -match '^\d+\tFAIL\t' })) { $problems += 'zap-rules.tsv has no FAIL rule (the CI gate would be empty)' }
if (-not (Get-FileText 'scripts/zap-baseline.ps1').Contains('-c zap-rules.tsv')) { $problems += 'zap-baseline.ps1 does not pass the rules file' }
if (-not (Get-FileText 'scripts/sonar-scan.ps1').Contains("'rota-ci'")) { $problems += 'sonar-scan.ps1 does not set quality gate rota-ci' }
Add-Check 'static' $problems 'files, docs, ADR 0005, zap rules, no machine paths or tokens'

# --- pins: every uses: is owner/repo@<sha> recorded in VERSIONS.md ---
$problems = @()
$pinCount = 0
foreach ($wf in $workflows) {
    $code = Get-CodeText (Get-FileText $wf)
    foreach ($m in [regex]::Matches($code, '(?m)^\s*(?:-\s+)?uses:\s*(\S+)')) {
        $pinCount++
        $ref = $m.Groups[1].Value.Trim('"', "'")
        if ($ref -notmatch '^([\w.-]+/[\w.-]+)(?:/[\w./-]+)?@([0-9a-f]{40})$') { $problems += "${wf}: '$ref' is not pinned to a 40-char commit SHA"; continue }
        $action = $Matches[1]
        $sha = $Matches[2]
        $recorded = Get-VersionsSha $action
        if (-not $recorded) { $problems += "${wf}: $action has no SHA row in VERSIONS.md" }
        elseif ($recorded -ne $sha) { $problems += "${wf}: $action@$sha differs from VERSIONS.md $recorded" }
    }
}
if ($pinCount -eq 0) { $problems += 'no uses: found' }
Add-Check 'pins' $problems "$pinCount uses: pinned to the VERSIONS.md SHAs"

# --- runners ---
$problems = @()
foreach ($wf in $workflows) {
    $code = Get-CodeText (Get-FileText $wf)
    if ($code -match '(?i)self-hosted') { $problems += "$wf mentions self-hosted" }
    $labels = @([regex]::Matches($code, '(?m)^\s*runs-on:\s*(.+?)\s*$') | ForEach-Object { $_.Groups[1].Value })
    if ($labels.Count -eq 0) { $problems += "$wf has no runs-on" }
    foreach ($label in $labels) { if ($label -notmatch '^ubuntu-[\w.]+$') { $problems += "$wf runs-on '$label' is not a GitHub-hosted ubuntu label" } }
}
Add-Check 'runners' $problems 'GitHub-hosted ubuntu runners only'

# --- permissions ---
$problems = @()
foreach ($wf in $workflows) {
    $code = Get-CodeText (Get-FileText $wf)
    if ($code -notmatch '(?m)^permissions:') { $problems += "$wf has no top-level permissions" }
    if ($code -match '(?i)write-all|read-all') { $problems += "$wf uses write-all/read-all" }
    if ($code -match 'pull_request_target') { $problems += "$wf uses pull_request_target" }
}
$ciWrites = @([regex]::Matches($ciText, '(?m)^\s+([a-z-]+):\s*write\s*$') | ForEach-Object { $_.Groups[1].Value })
if ($ciWrites.Count -gt 0) { $problems += "ci.yml grants write: $($ciWrites -join ', ')" }
if ($ciText -notmatch '(?m)^permissions:\s*\n\s+contents:\s*read\s*$') { $problems += 'ci.yml top-level permissions are not contents: read' }
if ($releaseText -notmatch '(?m)^permissions:\s*\{\}\s*$') { $problems += 'release.yml top-level permissions are not {}' }
# P28: the github-release job (CHANGELOG notes + SBOMs) is the only one that writes contents; the image job
# keeps contents read, packages + id-token write.
$releaseParts = [regex]::Split($releaseText, '(?m)^  github-release:')
$imageWrites = @([regex]::Matches($releaseParts[0], '(?m)^\s+([a-z-]+):\s*write\s*$') | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
if (($imageWrites -join ',') -ne 'id-token,packages') { $problems += "release.yml image job writes '$($imageWrites -join ',')', expected id-token,packages" }
if ($releaseParts[0] -notmatch '(?m)^\s+contents:\s*read\s*$') { $problems += 'release.yml image job does not read contents' }
if ($releaseParts.Count -ne 2) { $problems += 'release.yml has no single github-release job' }
else {
    $notesWrites = @([regex]::Matches($releaseParts[1], '(?m)^\s+([a-z-]+):\s*write\s*$') | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
    if (($notesWrites -join ',') -ne 'contents') { $problems += "release.yml github-release job writes '$($notesWrites -join ',')', expected contents" }
}
Add-Check 'perms' $problems 'ci: contents read only; release image: contents read, packages + id-token write; github-release: contents write'

# --- ci.yml structure ---
$problems = @()
if ($ciText -notmatch '(?m)^\s+pull_request:' -or $ciText -notmatch '(?m)^\s+push:\s*\n\s+branches:\s*\[\s*main\s*\]') { $problems += 'triggers are not pull_request + push to main' }
if ($ciText -notmatch '(?m)^\s+cancel-in-progress:\s*true\s*$') { $problems += 'concurrency cancel-in-progress is not true' }
$jobNames = @([regex]::Matches($ciText, '(?m)^    name:\s*(\S+)\s*$') | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
$required = @()
if ((Get-FileText 'scripts/apply-branch-protection.ps1') -match '(?s)\$RequiredChecks\s*=\s*@\(([^)]*)\)') {
    $required = @([regex]::Matches($Matches[1], "'([^']+)'") | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
}
if ($jobNames.Count -eq 0 -or ($jobNames -join ',') -ne ($required -join ',')) { $problems += "ci.yml jobs [$($jobNames -join ', ')] differ from required checks [$($required -join ', ')]" }
foreach ($needle in @('scripts/build.ps1', 'scripts/test.ps1', 'scripts/verify.ps1 p08', 'security-scan.ps1 -Only gitleaks', 'trivy-fs, trivy-image',
        'sbom-java, sbom-web', 'scripts/sonar-scan.ps1', 'scripts/zap-baseline.ps1', 'npm run typecheck', 'npm run build', 'fetch-depth: 0',
        'cache: maven', 'cache: npm', 'actions/upload-artifact@')) {
    if (-not $ciText.Contains($needle)) { $problems += "ci.yml lacks '$needle'" }
}
Add-Check 'ci' $problems ("{0} jobs = required checks; gates call the local scripts" -f $jobNames.Count)

# --- release.yml structure ---
$problems = @()
foreach ($needle in @("tags: ['v*']", 'registry: ghcr.io', 'secrets.GITHUB_TOKEN', 'cosign sign --yes', 'cosign attest --yes --type cyclonedx', 'sbom-java', 'push: true')) {
    if (-not $releaseText.Contains($needle)) { $problems += "release.yml lacks '$needle'" }
}
Add-Check 'release' $problems 'v* -> ghcr.io (GITHUB_TOKEN), cosign keyless sign + SBOM attestation'

# --- cross-platform scripts ---
$problems = @()
$envText = Get-FileText 'scripts/env.ps1'
foreach ($needle in @('$IsWindows', 'Eclipse Adoptium', '/usr/lib/jvm', '$env:JAVA_HOME', "'mvnw.cmd'", "'mvnw'", 'function Invoke-Mvnw')) {
    if (-not $envText.Contains($needle)) { $problems += "env.ps1 lacks $needle" }
}
# The backslash detector checks itself first: it must flag real path separators and must not flag
# regex literals next to a Join-Path (the dev-up.ps1 VERSIONS.md lookup).
$detectorCases = @(
    @{ Code = 'Join-Path $repoRoot ''bootstrap\target'''; Hits = 1 },
    @{ Code = 'Join-Path ''C:\tools'' ''x'''; Hits = 1 },
    @{ Code = '$reports = ''docs\security\reports'''; Hits = 1 },
    @{ Code = 'Get-ChildItem -Path ''bootstrap\target'''; Hits = 1 },
    @{ Code = '$esRow = Select-String -Path (Join-Path $repoRoot ''VERSIONS.md'') -Pattern ''^\|\s*x\s*\|'''; Hits = 0 },
    @{ Code = '$pattern = ''^\|\s*\w'''; Hits = 0 })
foreach ($case in $detectorCases) {
    $n = @(Get-BackslashPathHits $case.Code).Count
    if ($n -ne $case.Hits) { $problems += "backslash detector self-test: expected $($case.Hits) hit(s), got $n for <$($case.Code)>" }
}
# Every script: Windows-only tools only inside an $IsWindows branch; Windows-only cmdlets never.
# verify_p19.ps1 is the checker and holds these names as patterns.
foreach ($file in Get-ChildItem (Join-Path $repoRoot 'scripts') -Filter '*.ps1' | Where-Object Name -ne 'verify_p19.ps1') {
    $code = Get-ScriptCode (Get-Content $file.FullName -Raw)
    foreach ($line in $code -split "`n") {
        if ($line -match 'mvnw\.cmd|npm\.cmd|npx\.cmd|java\.exe' -and $line -notmatch '\$IsWindows') {
            $problems += "$($file.Name): Windows-only tool outside an `$IsWindows branch: $($line.Trim())"
        }
    }
    if ($code -match 'Get-NetTCPConnection') { $problems += "$($file.Name) uses the Windows-only Get-NetTCPConnection" }
}
# Maven callers go through Invoke-Mvnw (mvnw.cmd on Windows, ./mvnw on Linux).
foreach ($script in @('build.ps1', 'test.ps1', 'security-scan.ps1', 'sonar-scan.ps1', 'run-api.ps1', 'run-api-postgres.ps1')) {
    if (-not (Get-ScriptCode (Get-FileText "scripts/$script")).Contains('Invoke-Mvnw')) { $problems += "$script does not call Invoke-Mvnw" }
}
# No backslash path separators in the scripts that run on Linux (CI) or are documented for both.
foreach ($script in @('env.ps1', 'build.ps1', 'test.ps1', 'security-scan.ps1', 'sonar-scan.ps1', 'zap-baseline.ps1', 'dev-up.ps1',
        'dev-down.ps1', 'run-api.ps1', 'run-api-postgres.ps1', 'apply-branch-protection.ps1')) {
    foreach ($hit in Get-BackslashPathHits (Get-ScriptCode (Get-FileText "scripts/$script"))) { $problems += "${script}: backslash path <$hit>" }
}
Add-Check 'xplat' $problems 'env.ps1 Windows + Linux branches; Windows-only tools only behind $IsWindows in all scripts; Invoke-Mvnw; no backslash paths'

# --- actionlint ---
$dockerOk = $false
if (Get-Command docker -ErrorAction SilentlyContinue) { & docker info *> $null; $dockerOk = ($LASTEXITCODE -eq 0) }
$actionlintTag = Get-VersionsValue 'rhysd/actionlint'
if (-not $dockerOk) { Add-Result -Name 'actionlint' -Status FAIL -Detail 'Docker not reachable' }
elseif (-not $actionlintTag) { Add-Result -Name 'actionlint' -Status FAIL -Detail 'VERSIONS.md has no rhysd/actionlint row' }
else {
    & docker run --rm -v "${repoRoot}:/repo" --workdir /repo "rhysd/actionlint:$actionlintTag" -color @workflows | Out-Host
    if ($LASTEXITCODE -eq 0) { Add-Result -Name 'actionlint' -Status OK -Detail "rhysd/actionlint:$actionlintTag, both workflows clean" }
    else { Add-Result -Name 'actionlint' -Status FAIL -Detail "actionlint exit $LASTEXITCODE" }
}

# --- branch protection merge rules ---
& pwsh -NoProfile -File (Join-Path $PSScriptRoot 'apply-branch-protection.ps1') -SelfTest | Out-Host
if ($LASTEXITCODE -eq 0) { Add-Result -Name 'protect' -Status OK -Detail 'apply-branch-protection.ps1 -SelfTest (union, nothing relaxed, idempotent)' }
else { Add-Result -Name 'protect' -Status FAIL -Detail "self-test exit $LASTEXITCODE" }

# --- build + tests + ArchUnit (no regression) ---
& (Join-Path $PSScriptRoot 'build.ps1')
$buildExit = $LASTEXITCODE
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'scripts/build.ps1' }
else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }

if ($buildExit -eq 0 -and $dockerOk) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'scripts/test.ps1' }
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
    Add-Check $group.Name $problems $group.Detail
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P19 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P19 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P19 verify passed. Next: push, let ci.yml run green, then scripts/apply-branch-protection.ps1.' -ForegroundColor Green
exit 0
