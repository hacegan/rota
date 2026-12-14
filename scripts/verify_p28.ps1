#requires -Version 7.0
<#
.SYNOPSIS
  Rota P28 verifier: the showcase (README, coverage map, interview guide, architecture, demo GIF,
  changelog, GitHub Release workflow, verify-all, ADR 0018).

.DESCRIPTION
  Needs Docker for actionlint only. Builds nothing, starts no stack, deletes nothing.
    layout      every P28 file exists; p28 registered; no absolute machine paths, no token-like strings
    coverage    scripts/check-coverage.ps1 exits 0 (every evidence path exists, every verify registered)
    readme      the opening hook verbatim; sections; CI/license/release badges; one Mermaid diagram;
                no emoji; no version numbers; the honest limits (monolith, cassette, MinIO, synthetic)
    links       every relative link in README.md and docs/{COVERAGE,interview,architecture,DEMO}.md, and every
                backticked repository path in docs/interview.md, resolves
    interview   exactly 20 questions, each answer cites at least one existing path
    architecture five Mermaid diagrams
    demo-gif    docs/demo/rota-demo.gif is a GIF (GIF89a) under 2 MB; make-demo-gif.ps1 uses gifenc + upng-js
                at the VERSIONS.md P28 versions
    changelog   CHANGELOG.md has a [1.0.0] section
    release     release.yml: cosign sign + attest kept, both SBOMs built and attached, notes from
                CHANGELOG.md, gh release create; every uses: pinned to a 40-char SHA
    verify-all  reads the registry from verify.ps1, writes docs/verify-all.json + .md, stops stacks with
                dev-down.ps1 -Stack all, never removes volumes
    adr         ADR 0018 exists and README links it
    actionlint  docker run rhysd/actionlint (VERSIONS.md) on both workflows

  Producing the GIF is not part of this check (docs/DEMO.md): run verify p08, then scripts/make-demo-gif.ps1.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p28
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
    Write-Host ("{0,-4}  {1,-13} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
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

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

# Relative markdown link targets of a file that must exist (http(s), mailto and #anchors are skipped).
function Get-BrokenLinks {
    param([Parameter(Mandatory)][string]$RelativePath)
    $broken = @()
    $baseDir = Split-Path -Parent (Join-Path $repoRoot $RelativePath)
    $text = Get-FileText $RelativePath
    foreach ($m in [regex]::Matches($text, '\]\(([^)\s]+)\)')) {
        $target = $m.Groups[1].Value
        if ($target -match '^(https?:|mailto:|#)') { continue }
        $target = ($target -split '#')[0]
        if (-not $target) { continue }
        if (-not (Test-Path (Join-Path $baseDir $target))) { $broken += "${RelativePath}: $target" }
    }
    return $broken
}

Write-Host 'Rota P28 verify' -ForegroundColor Cyan
Write-Host ''

$p28Files = @('README.md', 'CHANGELOG.md', 'docs/COVERAGE.md', 'docs/coverage.json', 'docs/interview.md', 'docs/architecture.md',
    'docs/DEMO.md', 'docs/adr/0018-what-this-project-does-not-do.md', 'scripts/check-coverage.ps1', 'scripts/make-demo-gif.ps1',
    'scripts/demo-gif/package.json', 'scripts/demo-gif/make-gif.cjs', 'scripts/verify-all.ps1', 'scripts/verify_p28.ps1',
    '.github/workflows/release.yml', 'e2e/tests/demo.spec.ts')

# --- layout ---
$problems = @()
foreach ($file in $p28Files) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing"; continue }
    $text = Get-FileText $file
    if ($text -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
    if ($text -match '(ghp_|gho_|github_pat_)[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----') { $problems += "$file has a token-like string" }
}
if ((Get-FileText 'scripts/verify.ps1') -notmatch "(?m)^\s*p28\s*=\s*'scripts/verify_p28\.ps1'") { $problems += 'p28 not registered in scripts/verify.ps1' }
if ((Get-FileText '.gitignore') -notmatch '(?m)^docs/demo/frames/\s*$') { $problems += '.gitignore does not ignore docs/demo/frames/' }
Add-Check 'layout' $problems ("{0} files, p28 registered" -f $p28Files.Count)

# --- coverage ---
& pwsh -NoProfile -File (Join-Path $PSScriptRoot 'check-coverage.ps1') | Out-Host
if ($LASTEXITCODE -eq 0) { Add-Result -Name 'coverage' -Status OK -Detail 'scripts/check-coverage.ps1' }
else { Add-Result -Name 'coverage' -Status FAIL -Detail "check-coverage.ps1 exit $LASTEXITCODE" }

# --- readme ---
$problems = @()
$readme = Get-FileText 'README.md'
$hook = "Someone calls in sick at 06:40. The roster for 40 people is already published.`nRota rebuilds it in seconds — legally, fairly, with the smallest possible change —`nand tells you why."
if (-not ($readme -replace '\r\n', "`n").Contains($hook)) { $problems += 'opening hook not verbatim' }
foreach ($section in @('## What it does', '## Run it', '## Architecture', '## Where to look', '## Honest limits')) {
    if (-not $readme.Contains($section)) { $problems += "missing section '$section'" }
}
$bullets = [regex]::Match($readme, '(?s)## What it does\s*\n(.*?)\n## ').Groups[1].Value
$bulletCount = @([regex]::Matches($bullets, '(?m)^- ')).Count
if ($bulletCount -ne 5) { $problems += "What it does has $bulletCount bullets, expected 5" }
$runBlock = [regex]::Match($readme, '(?s)## Run it.*?```powershell\s*\n(.*?)```').Groups[1].Value
$runLines = @($runBlock -split '\r?\n' | Where-Object { $_.Trim() })
if ($runLines.Count -ne 3) { $problems += "Run it has $($runLines.Count) command lines, expected 3" }
if ([regex]::Match($readme, '(?s)## Run it(.*?)## ').Groups[1].Value -notmatch '(?i)\bGB\b.*RAM|RAM') { $problems += 'Run it does not state the RAM needed' }
foreach ($badge in @('actions/workflows/ci.yml/badge.svg', 'img.shields.io/github/license/', 'img.shields.io/github/v/release/')) {
    if (-not $readme.Contains($badge)) { $problems += "badge missing: $badge" }
}
if (@([regex]::Matches($readme, '```mermaid')).Count -ne 1) { $problems += 'expected exactly one Mermaid diagram' }
if ($readme -notmatch 'docs/demo/rota-demo\.gif') { $problems += 'demo GIF not linked' }
if ($readme -match '[\u2600-\u27BF]|[\uD83C-\uDBFF][\uDC00-\uDFFF]') { $problems += 'emoji found' }
$versionHits = @([regex]::Matches($readme, '\b\d+\.\d+(?:\.\d+)?\b') | ForEach-Object { $_.Value })
if ($versionHits.Count -gt 0) { $problems += "version-like numbers: $($versionHits -join ', ')" }
if ($readme -notmatch 'VERSIONS\.md') { $problems += 'does not link VERSIONS.md' }
foreach ($limit in @('(?i)modular monolith', '(?i)cassette', 'MinIO', '(?i)synthetic')) {
    if ($readme -notmatch $limit) { $problems += "honest limits lack $limit" }
}
foreach ($target in @('docs/HARD-PROBLEMS.md', 'docs/COVERAGE.md', 'docs/adr/', 'docs/interview.md', 'docs/perf/', 'docs/eval/', 'docs/security/')) {
    if (-not $readme.Contains("]($target")) { $problems += "Where to look does not link $target" }
}
Add-Check 'readme' $problems 'hook, 5 bullets, 3 commands + RAM, badges, one Mermaid, no emoji/versions, limits'

# --- links ---
$problems = @()
foreach ($doc in @('README.md', 'docs/COVERAGE.md', 'docs/interview.md', 'docs/architecture.md', 'docs/DEMO.md', 'CHANGELOG.md')) {
    $problems += @(Get-BrokenLinks $doc)
}
Add-Check 'links' $problems 'every relative link resolves'

# --- interview ---
$problems = @()
$interview = Get-FileText 'docs/interview.md'
$questions = @([regex]::Split($interview, '(?m)^## ') | Select-Object -Skip 1)
if ($questions.Count -ne 20) { $problems += "$($questions.Count) questions, expected 20" }
$n = 0
foreach ($q in $questions) {
    $n++
    $paths = @([regex]::Matches($q, '`([\w.-]+/[\w./-]+)`') | ForEach-Object { $_.Groups[1].Value })
    if ($paths.Count -eq 0) { $problems += "question $n cites no file path" }
    foreach ($path in $paths) { if (-not (Test-Path (Join-Path $repoRoot $path))) { $problems += "question ${n}: $path missing" } }
}
foreach ($topic in @('(?i)microservices', '(?i)Kafka and RabbitMQ', '(?i)polling first, then CDC', 'HardMediumSoft', '(?i)fairness', '(?i)retry storms', '(?i)differently')) {
    if ($interview -notmatch $topic) { $problems += "no question on $topic" }
}
Add-Check 'interview' $problems '20 questions, every cited path exists'

# --- architecture ---
$problems = @()
$arch = Get-FileText 'docs/architecture.md'
$diagrams = @([regex]::Matches($arch, '```mermaid')).Count
if ($diagrams -ne 5) { $problems += "$diagrams Mermaid diagrams, expected 5" }
foreach ($view in @('(?i)context map', '(?i)outbox', '(?i)saga', '(?i)gitops', '(?i)observability')) {
    if ($arch -notmatch "(?m)^## .*$view") { $problems += "no section for $view" }
}
Add-Check 'architecture' $problems '5 Mermaid diagrams: context map, outbox/CDC, saga, GitOps, observability'

# --- demo-gif ---
$problems = @()
$gif = Join-Path $repoRoot 'docs/demo/rota-demo.gif'
if (-not (Test-Path $gif -PathType Leaf)) { $problems += 'docs/demo/rota-demo.gif missing (docs/DEMO.md: verify p08, then scripts/make-demo-gif.ps1)' }
else {
    $bytes = [System.IO.File]::ReadAllBytes($gif)
    if ($bytes.Length -ge 2MB) { $problems += "GIF is $($bytes.Length) bytes, limit 2 MB" }
    if ([System.Text.Encoding]::ASCII.GetString($bytes, 0, [Math]::Min(6, $bytes.Length)) -ne 'GIF89a') { $problems += 'not a GIF89a file' }
}
$pkg = Get-FileText 'scripts/demo-gif/package.json' | ConvertFrom-Json
foreach ($name in @('gifenc', 'upng-js')) {
    $pinned = Get-VersionsValue $name
    $declared = $pkg.devDependencies.$name
    if (-not $pinned) { $problems += "VERSIONS.md has no $name row" }
    elseif ($declared -ne $pinned) { $problems += "scripts/demo-gif/package.json $name '$declared' differs from VERSIONS.md $pinned" }
}
if ((Get-FileText 'web/package.json') -match 'gifenc|upng-js') { $problems += 'GIF tooling leaked into web/package.json' }
if ((Get-FileText 'e2e/tests/demo.spec.ts') -notmatch 'docs", "demo", "frames"') { $problems += 'demo.spec.ts does not write the frames' }
$gifDetail = if (Test-Path $gif) { "{0} bytes" -f (Get-Item $gif).Length } else { '' }
Add-Check 'demo-gif' $problems "docs/demo/rota-demo.gif $gifDetail, gifenc + upng-js dev-only"

# --- changelog ---
$problems = @()
$changelog = Get-FileText 'CHANGELOG.md'
if ($changelog -notmatch '(?m)^## \[1\.0\.0\]') { $problems += 'no ## [1.0.0] section' }
if ($readme -notmatch '\]\(CHANGELOG\.md\)') { $problems += 'README does not link CHANGELOG.md' }
Add-Check 'changelog' $problems 'CHANGELOG.md [1.0.0]'

# --- release ---
$problems = @()
$release = ((Get-FileText '.github/workflows/release.yml') -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
foreach ($needle in @('cosign sign --yes', 'cosign attest --yes --type cyclonedx', 'sbom-java, sbom-web', 'docs/security/reports/sbom-web.json',
        'gh release create', '--notes-file release-notes.md', 'CHANGELOG.md', 'sboms/sbom-java.json sboms/sbom-web.json', 'needs: release-image')) {
    if (-not $release.Contains($needle)) { $problems += "release.yml lacks '$needle'" }
}
foreach ($m in [regex]::Matches($release, '(?m)^\s*(?:-\s+)?uses:\s*(\S+)')) {
    if ($m.Groups[1].Value -notmatch '@[0-9a-f]{40}$') { $problems += "unpinned: $($m.Groups[1].Value)" }
}
Add-Check 'release' $problems 'signing kept, notes from CHANGELOG, both SBOMs attached, SHA pins'

# --- verify-all ---
$problems = @()
$all = ((Get-FileText 'scripts/verify-all.ps1') -replace '(?s)<#.*?#>', '' -split '\r?\n' | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
foreach ($needle in @("'verify.ps1'", 'dev-down.ps1', "-Stack all", 'docs/verify-all.json', 'docs/verify-all.md')) {
    if (-not $all.Contains($needle)) { $problems += "verify-all.ps1 lacks $needle" }
}
if ($all -match '(?i)\s-v\b|--volumes|volume\s+rm|system\s+prune|k8s-down|kind\s+delete') { $problems += 'verify-all.ps1 removes volumes or clusters' }
Add-Check 'verify-all' $problems 'registry-driven, stops stacks, keeps volumes, writes json + md'

# --- adr ---
$problems = @()
$adr = Get-FileText 'docs/adr/0018-what-this-project-does-not-do.md'
if ($adr -notmatch '(?m)^## Decision') { $problems += 'ADR 0018 has no Decision section' }
if ($readme -notmatch '0018-what-this-project-does-not-do\.md') { $problems += 'README does not link ADR 0018' }
Add-Check 'adr' $problems 'ADR 0018'

# --- actionlint ---
$actionlintTag = Get-VersionsValue 'rhysd/actionlint'
$dockerOk = $false
if (Get-Command docker -ErrorAction SilentlyContinue) { & docker info *> $null; $dockerOk = ($LASTEXITCODE -eq 0) }
if (-not $dockerOk) { Add-Result -Name 'actionlint' -Status FAIL -Detail 'Docker not reachable' }
elseif (-not $actionlintTag) { Add-Result -Name 'actionlint' -Status FAIL -Detail 'VERSIONS.md has no rhysd/actionlint row' }
else {
    & docker run --rm -v "${repoRoot}:/repo" --workdir /repo "rhysd/actionlint:$actionlintTag" -color .github/workflows/ci.yml .github/workflows/release.yml | Out-Host
    if ($LASTEXITCODE -eq 0) { Add-Result -Name 'actionlint' -Status OK -Detail "rhysd/actionlint:$actionlintTag, both workflows clean" }
    else { Add-Result -Name 'actionlint' -Status FAIL -Detail "actionlint exit $LASTEXITCODE" }
}

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P28 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P28 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P28 verify passed.' -ForegroundColor Green
exit 0
