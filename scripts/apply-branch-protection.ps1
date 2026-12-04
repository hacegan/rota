#requires -Version 7.0
<#
.SYNOPSIS
  Require the P19 CI checks on main through `gh api`, without weakening existing protection.

.DESCRIPTION
  1. GET repos/<repo>/branches/<branch>/protection (404 "Branch not protected" = start from nothing).
  2. Merge: the required status checks become the union of the existing ones (their app_id kept) and
     $RequiredChecks (the job names of .github/workflows/ci.yml); strict (branch up to date) is turned
     on. Everything else is carried over as it is: enforce_admins, pull request reviews (incl.
     dismissal restrictions and bypass lists), push restrictions, linear history, force pushes,
     deletions, conversation resolution, lock, fork syncing. Nothing is removed or relaxed. On an
     unprotected branch the carried-over values are the GitHub defaults (force pushes and deletions
     off, no review requirement, admins not enforced).
  3. If the branch already requires every check with strict on, nothing is sent (idempotent).
     Otherwise PUT the merged protection.

  Needs the GitHub CLI (`gh auth login`, a token with admin rights on the repo). Works the same on
  Windows and Linux. The CI checks must have run at least once so GitHub knows their names.
  docs/ci/BRANCH-PROTECTION.md explains the settings.

.PARAMETER Repo
  owner/name. Default: the repo of the current folder (gh repo view).

.PARAMETER DryRun
  Print the merged protection JSON, do not PUT it.

.PARAMETER SelfTest
  Check the merge rules on built-in samples (no network); used by scripts/verify_p19.ps1.

.EXAMPLE
  pwsh -NoProfile -File scripts/apply-branch-protection.ps1 -DryRun
  pwsh -NoProfile -File scripts/apply-branch-protection.ps1
#>
[CmdletBinding()]
param(
    [string]$Repo,
    [string]$Branch = 'main',
    [switch]$DryRun,
    [switch]$SelfTest
)

$ErrorActionPreference = 'Stop'

# Job names of .github/workflows/ci.yml (verify_p19 checks they match).
$RequiredChecks = @('build-test-archunit', 'web-typecheck-build', 'e2e-playwright', 'gitleaks', 'trivy', 'sbom',
    'sonar-quality-gate', 'zap-baseline')

function Get-Names {
    param($List, [string]$Property)
    return @(@($List) | Where-Object { $_ } | ForEach-Object { $_.$Property })
}

# GET returns { enabled: bool } per flag; absent on an unprotected branch -> GitHub default.
function Get-Flag {
    param($Current, [string]$Name, [bool]$Default)
    if ($Current -and $null -ne $Current.$Name) { return [bool]$Current.$Name.enabled }
    return $Default
}

function Get-ActorLists {
    param($Source)
    if (-not $Source) { return $null }
    return [ordered]@{
        users = @(Get-Names $Source.users 'login')
        teams = @(Get-Names $Source.teams 'slug')
        apps  = @(Get-Names $Source.apps 'slug')
    }
}

function Merge-Protection {
    param($Current, [string[]]$Checks)
    $checksOut = [System.Collections.Generic.List[object]]::new()
    $rsc = if ($Current) { $Current.required_status_checks } else { $null }
    foreach ($c in @($rsc.checks)) {
        if (-not $c) { continue }
        $entry = [ordered]@{ context = $c.context }
        if ($null -ne $c.app_id) { $entry.app_id = $c.app_id }
        $checksOut.Add($entry)
    }
    # older protections list plain contexts only
    foreach ($ctx in @($rsc.contexts)) {
        if ($ctx -and -not ($checksOut | Where-Object { $_.context -eq $ctx })) { $checksOut.Add([ordered]@{ context = $ctx }) }
    }
    foreach ($name in $Checks) {
        if (-not ($checksOut | Where-Object { $_.context -eq $name })) { $checksOut.Add([ordered]@{ context = $name }) }
    }

    $reviews = $null
    $r = if ($Current) { $Current.required_pull_request_reviews } else { $null }
    if ($r) {
        $reviews = [ordered]@{
            dismiss_stale_reviews           = [bool]$r.dismiss_stale_reviews
            require_code_owner_reviews      = [bool]$r.require_code_owner_reviews
            required_approving_review_count = [int]$r.required_approving_review_count
            require_last_push_approval      = [bool]$r.require_last_push_approval
        }
        if ($r.dismissal_restrictions) { $reviews.dismissal_restrictions = Get-ActorLists $r.dismissal_restrictions }
        if ($r.bypass_pull_request_allowances) { $reviews.bypass_pull_request_allowances = Get-ActorLists $r.bypass_pull_request_allowances }
    }

    return [ordered]@{
        required_status_checks           = [ordered]@{ strict = $true; checks = @($checksOut) }
        enforce_admins                   = Get-Flag $Current 'enforce_admins' $false
        required_pull_request_reviews    = $reviews
        restrictions                     = Get-ActorLists $(if ($Current) { $Current.restrictions })
        required_linear_history          = Get-Flag $Current 'required_linear_history' $false
        allow_force_pushes               = Get-Flag $Current 'allow_force_pushes' $false
        allow_deletions                  = Get-Flag $Current 'allow_deletions' $false
        block_creations                  = Get-Flag $Current 'block_creations' $false
        required_conversation_resolution = Get-Flag $Current 'required_conversation_resolution' $false
        lock_branch                      = Get-Flag $Current 'lock_branch' $false
        allow_fork_syncing               = Get-Flag $Current 'allow_fork_syncing' $false
    }
}

function Test-UpToDate {
    param($Current, [string[]]$Checks)
    if (-not $Current -or -not $Current.required_status_checks) { return $false }
    if (-not $Current.required_status_checks.strict) { return $false }
    $have = @(Get-Names $Current.required_status_checks.checks 'context') + @($Current.required_status_checks.contexts)
    return -not ($Checks | Where-Object { $have -notcontains $_ })
}

if ($SelfTest) {
    function Assert {
        param([bool]$Condition, [string]$Message)
        if (-not $Condition) { throw "self-test: $Message" }
    }
    # 1. unprotected branch
    $b = Merge-Protection $null $RequiredChecks
    Assert ($b.required_status_checks.strict) 'strict on'
    Assert (@($b.required_status_checks.checks).Count -eq $RequiredChecks.Count) 'all checks added'
    Assert (-not $b.allow_force_pushes -and -not $b.allow_deletions) 'force push and deletion stay off'
    Assert ($null -eq $b.required_pull_request_reviews -and $null -eq $b.restrictions) 'nothing invented'
    # 2. existing protection is kept
    $current = '{"required_status_checks":{"strict":false,"contexts":["legacy","plain"],"checks":[{"context":"legacy","app_id":1}]},
      "enforce_admins":{"enabled":true},"required_linear_history":{"enabled":true},"allow_force_pushes":{"enabled":false},
      "required_pull_request_reviews":{"required_approving_review_count":2,"dismiss_stale_reviews":true,
        "dismissal_restrictions":{"users":[{"login":"alice"}],"teams":[],"apps":[]}},
      "restrictions":{"users":[{"login":"bob"}],"teams":[{"slug":"core"}],"apps":[]}}' | ConvertFrom-Json
    $b = Merge-Protection $current $RequiredChecks
    $contexts = @($b.required_status_checks.checks | ForEach-Object { $_.context })
    Assert ($contexts -contains 'legacy' -and $contexts -contains 'plain') 'existing checks kept'
    Assert ((@($b.required_status_checks.checks | Where-Object { $_.context -eq 'legacy' })[0].app_id) -eq 1) 'app_id kept'
    Assert ($contexts.Count -eq $RequiredChecks.Count + 2) 'union without duplicates'
    Assert ($b.required_status_checks.strict) 'strict turned on'
    Assert ($b.enforce_admins -and $b.required_linear_history) 'flags kept'
    Assert ($b.required_pull_request_reviews.required_approving_review_count -eq 2 -and $b.required_pull_request_reviews.dismiss_stale_reviews) 'reviews kept'
    Assert ($b.required_pull_request_reviews.dismissal_restrictions.users -contains 'alice') 'dismissal restrictions kept'
    Assert ($b.restrictions.users -contains 'bob' -and $b.restrictions.teams -contains 'core') 'push restrictions kept'
    # 3. idempotent
    Assert (-not (Test-UpToDate $current $RequiredChecks)) 'update needed while checks are missing'
    $done = ([ordered]@{ required_status_checks = [ordered]@{ strict = $true; checks = @($RequiredChecks | ForEach-Object { @{ context = $_ } }) } } |
        ConvertTo-Json -Depth 5 | ConvertFrom-Json)
    Assert (Test-UpToDate $done $RequiredChecks) 'no update when everything is required'
    Write-Host 'apply-branch-protection self-test passed.' -ForegroundColor Green
    exit 0
}

if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    Write-Host 'GitHub CLI (gh) not on PATH.' -ForegroundColor Red
    exit 2
}
if (-not $Repo) {
    $Repo = (& gh repo view --json nameWithOwner -q .nameWithOwner | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or -not $Repo) { Write-Host 'Could not resolve the repo; pass -Repo owner/name.' -ForegroundColor Red; exit 2 }
}
$endpoint = "repos/$Repo/branches/$Branch/protection"

$raw = (& gh api -H 'Accept: application/vnd.github+json' $endpoint 2>&1 | Out-String)
$current = $null
if ($LASTEXITCODE -eq 0) { $current = $raw | ConvertFrom-Json }
elseif ($raw -notmatch 'Branch not protected|HTTP 404') {
    Write-Host "gh api GET $endpoint failed: $raw" -ForegroundColor Red
    exit 1
}

if (Test-UpToDate $current $RequiredChecks) {
    Write-Host "$Repo/$Branch already requires all CI checks (strict). Nothing changed." -ForegroundColor Green
    exit 0
}

$body = Merge-Protection $current $RequiredChecks | ConvertTo-Json -Depth 10
if ($DryRun) {
    Write-Host "Dry run: would PUT $endpoint with:" -ForegroundColor Yellow
    Write-Output $body
    exit 0
}

$body | & gh api --method PUT -H 'Accept: application/vnd.github+json' $endpoint --input - | Out-Null
if ($LASTEXITCODE -ne 0) {
    Write-Host "gh api PUT $endpoint failed (exit $LASTEXITCODE)." -ForegroundColor Red
    exit 1
}
Write-Host ("{0}/{1} now requires: {2}" -f $Repo, $Branch, ($RequiredChecks -join ', ')) -ForegroundColor Green
exit 0
