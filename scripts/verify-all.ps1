#requires -Version 7.0
<#
.SYNOPSIS
  P28: run every registered phase verifier in order. The one command that reproduces every claim.

.DESCRIPTION
  Reads the phase list from scripts/verify.ps1 (the same registry, so a new phase is picked up without
  editing this file) and runs `scripts/verify.ps1 <phase>` for each, in number order, each in its own pwsh.

  Between phases it stops the compose stacks with `scripts/dev-down.ps1 -Stack all`, which keeps every
  volume (no -v, no volume rm, no prune). The kind cluster is left alone: deleting it is a separate,
  explicit `scripts/k8s-down.ps1`. A failing phase is recorded and the run goes on, so the table is complete.

  Output (both overwritten by each full run):
    docs/verify-all.json   generatedAt, phases [{phase, exit, passed, seconds, log}], passed
    docs/verify-all.md     the same as a markdown table
  Each phase's console output goes to .agent/verify-all/<phase>.out.txt (gitignored).

  Needs everything the individual verifiers need: Docker, kind, Node, network on the first run, and
  memory for the heaviest stacks (it was sized on a 32 GB laptop). Expect several hours.

.PARAMETER Phases
  Optional subset, for example p08,p27. Default: every registered phase.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify-all.ps1
  pwsh -NoProfile -File scripts/verify-all.ps1 -Phases p08,p28
#>
[CmdletBinding()]
param(
    [string[]]$Phases
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$verifyText = Get-Content (Join-Path $PSScriptRoot 'verify.ps1') -Raw
$registered = @([regex]::Matches($verifyText, "(?m)^\s*(p\d{2})\s*=\s*'scripts/verify_p\d{2}\.ps1'") |
    ForEach-Object { $_.Groups[1].Value } | Sort-Object { [int]$_.Substring(1) })
if ($registered.Count -eq 0) { Write-Host 'No phases found in scripts/verify.ps1.' -ForegroundColor Red; exit 2 }

$selected = if ($Phases) {
    $wanted = @($Phases | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim().ToLowerInvariant() } | Where-Object { $_ })
    $unknown = @($wanted | Where-Object { $registered -notcontains $_ })
    if ($unknown.Count -gt 0) { Write-Host "Unknown phase(s): $($unknown -join ', ')" -ForegroundColor Red; exit 2 }
    @($registered | Where-Object { $wanted -contains $_ })
}
else { $registered }

$logDir = Join-Path $repoRoot '.agent/verify-all'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$results = [System.Collections.Generic.List[object]]::new()

Push-Location $repoRoot
try {
    foreach ($phase in $selected) {
        Write-Host ''
        Write-Host "=== verify $phase ===" -ForegroundColor Cyan
        $log = Join-Path $logDir "$phase.out.txt"
        $watch = [System.Diagnostics.Stopwatch]::StartNew()
        & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'verify.ps1') $phase *>&1 | Tee-Object -FilePath $log | Out-Host
        $exit = $LASTEXITCODE
        $watch.Stop()
        $results.Add([pscustomobject]@{
                phase   = $phase
                exit    = $exit
                passed  = ($exit -eq 0)
                seconds = [int]$watch.Elapsed.TotalSeconds
                log     = ".agent/verify-all/$phase.out.txt"
            })
        $color = if ($exit -eq 0) { 'Green' } else { 'Red' }
        Write-Host ("=== {0}: exit {1} in {2} s ===" -f $phase, $exit, [int]$watch.Elapsed.TotalSeconds) -ForegroundColor $color

        # Free memory for the next phase; volumes are always kept.
        & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'dev-down.ps1') -Stack all *>&1 | Out-Host
        if ($LASTEXITCODE -ne 0) { Write-Host "dev-down.ps1 -Stack all exit $LASTEXITCODE (continuing)" -ForegroundColor Yellow }
    }
}
finally {
    Pop-Location
}

$allPassed = @($results | Where-Object { -not $_.passed }).Count -eq 0
$report = [ordered]@{
    generatedAt = (Get-Date).ToUniversalTime().ToString('o')
    command     = 'pwsh -NoProfile -File scripts/verify-all.ps1' + $(if ($Phases) { ' -Phases ' + ($selected -join ',') } else { '' })
    phases      = $results
    passed      = $allPassed
}
$report | ConvertTo-Json -Depth 4 | Set-Content (Join-Path $repoRoot 'docs/verify-all.json') -Encoding utf8NoBOM

$md = [System.Collections.Generic.List[string]]::new()
$md.Add('# verify-all')
$md.Add('')
$md.Add("Written by ``scripts/verify-all.ps1`` at $($report.generatedAt). Command: ``$($report.command)``.")
$md.Add('')
$md.Add('| Phase | Result | Exit | Seconds |')
$md.Add('| --- | --- | --- | --- |')
foreach ($r in $results) { $md.Add("| $($r.phase) | $(if ($r.passed) { 'pass' } else { 'FAIL' }) | $($r.exit) | $($r.seconds) |") }
$md.Add('')
$md.Add("Overall: $(if ($allPassed) { 'all passed' } else { 'FAILED' }).")
($md -join "`n") + "`n" | Set-Content (Join-Path $repoRoot 'docs/verify-all.md') -Encoding utf8NoBOM -NoNewline

Write-Host ''
$results | Format-Table phase, exit, passed, seconds -AutoSize | Out-Host
if (-not $allPassed) { Write-Host 'verify-all FAILED.' -ForegroundColor Red; exit 1 }
Write-Host 'verify-all passed.' -ForegroundColor Green
exit 0
