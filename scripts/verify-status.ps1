#requires -Version 7.0
<#
.SYNOPSIS
  P28: show the state of scripts/verify-all.ps1 at once. Starts nothing: no container, no build, no git.

.DESCRIPTION
  Reads docs/verify-all.json (written after every phase), target/verify-all.log and target/verify-all.lock,
  and prints:
    - the run (mode, group, HEAD) and the counts FRESH / CACHED / FAIL / PENDING;
    - the per-phase table; CACHED rows show the commit and time they were proven at;
    - the running phase with its elapsed time and the last lines of its output, or a note that the run
      was interrupted (its process is gone: continue with -Resume);
    - the tail of target/verify-all.log.

.PARAMETER Tail
  Lines of target/verify-all.log to show (default 15).

.EXAMPLE
  pwsh -NoProfile -File scripts/verify-status.ps1
  pwsh -NoProfile -File scripts/verify-status.ps1 -Tail 40
#>
[CmdletBinding()]
param(
    [ValidateRange(0, 1000)][int]$Tail = 15
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$stateJson = Join-Path $repoRoot 'docs/verify-all.json'
$runLog = Join-Path $repoRoot 'target/verify-all.log'
$lockFile = Join-Path $repoRoot 'target/verify-all.lock'

function Format-Duration([double]$Seconds) {
    $t = [TimeSpan]::FromSeconds([Math]::Max(0, [Math]::Round($Seconds)))
    if ($t.TotalHours -ge 1) { return '{0}h{1:00}m{2:00}s' -f [int][Math]::Floor($t.TotalHours), $t.Minutes, $t.Seconds }
    return '{0}m{1:00}s' -f $t.Minutes, $t.Seconds
}

# ConvertFrom-Json turns ISO timestamps into [datetime]; show them as the UTC text they were written as.
function ConvertTo-UtcText($Value) {
    if ($Value -is [datetime]) { return $Value.ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
    return $Value
}

function Get-Short([string]$Sha) {
    if (-not $Sha) { return '' }
    return $Sha.Substring(0, [Math]::Min(12, $Sha.Length))
}

function Test-ProcessAlive($ProcessId) {
    if (-not $ProcessId) { return $false }
    return $null -ne (Get-Process -Id ([int]$ProcessId) -ErrorAction SilentlyContinue)
}

if (-not (Test-Path $stateJson)) {
    Write-Host 'No docs/verify-all.json yet. Start a run: pwsh -NoProfile -File scripts/verify-all.ps1 -Background' -ForegroundColor Yellow
    exit 0
}

$state = $null
for ($attempt = 1; $attempt -le 5 -and -not $state; $attempt++) {
    # the writer renames a finished file into place; a read during the rename is retried
    try { $state = Get-Content $stateJson -Raw | ConvertFrom-Json }
    catch { Start-Sleep -Milliseconds 200 }
}
if (-not $state) { Write-Host 'docs/verify-all.json could not be read.' -ForegroundColor Red; exit 1 }

$run = $state.run
Write-Host ("verify-all  updated {0}  mode {1}  group {2}  HEAD {3}{4}" -f (ConvertTo-UtcText $state.updatedAt), $run.mode, $run.group, (Get-Short $run.head), $(if ($run.dirty) { ' (uncommitted changes)' } else { '' })) -ForegroundColor Cyan
$s = $state.summary
Write-Host ("FRESH {0}  CACHED {1}  FAIL {2}  PENDING {3}" -f $s.FRESH, $s.CACHED, $s.FAIL, $s.PENDING)
Write-Host ''

$rows = foreach ($r in @($state.phases)) {
    $proven = if ($r.provenHead) { "$(Get-Short $r.provenHead)$(if ($r.provenDirty) { '+dirty' }) $(ConvertTo-UtcText $r.provenAt)" } else { '' }
    $duration = if ($null -ne $r.seconds -and $r.status -ne 'CACHED') { Format-Duration $r.seconds } else { '' }
    $status = if ($state.running -and $state.running.phase -eq $r.phase) { 'RUNNING' } else { $r.status }
    [pscustomobject]@{ Phase = $r.phase; Group = $r.group; Status = $status; 'Proven at' = $proven; Duration = $duration; Exit = $r.exit }
}
$rows | Format-Table -AutoSize | Out-Host

$running = $state.running
if ($running) {
    $startedAt = ConvertTo-UtcText $running.startedAt
    $startUtc = [datetime]::Parse($startedAt, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::AdjustToUniversal)
    $elapsed = ((Get-Date).ToUniversalTime() - $startUtc).TotalSeconds
    if (Test-ProcessAlive $running.pid) {
        Write-Host ("Running: [{0}/{1}] {2} for {3} (pid {4}, output {5})" -f $running.index, $running.total, $running.phase, (Format-Duration $elapsed), $running.pid, $running.log) -ForegroundColor Cyan
        $phaseLog = Join-Path $repoRoot $running.log
        if (Test-Path $phaseLog) {
            Write-Host '--- last lines of the running phase ---'
            Get-Content $phaseLog -Tail 5 | Out-Host
        }
    }
    else {
        Write-Host ("Interrupted: {0} started {1} but its process (pid {2}) is gone. Continue with: pwsh -NoProfile -File scripts/verify-all.ps1 -Resume -Background" -f $running.phase, $startedAt, $running.pid) -ForegroundColor Yellow
    }
}
elseif (Test-Path $lockFile) {
    $lockPid = ([string](Get-Content $lockFile -Raw)).Trim()
    if (Test-ProcessAlive $lockPid) { Write-Host "A run is active (pid $lockPid) between phases." -ForegroundColor Cyan }
    else { Write-Host "Stale lock target/verify-all.lock (pid $lockPid gone); the next run replaces it." -ForegroundColor Yellow }
}
else {
    Write-Host ("No run active. Complete: {0}." -f $(if ($state.complete) { 'yes, every phase FRESH or CACHED' } else { 'no' }))
}

if ($Tail -gt 0 -and (Test-Path $runLog)) {
    Write-Host ''
    Write-Host "--- target/verify-all.log (last $Tail) ---"
    Get-Content $runLog -Tail $Tail | Out-Host
}
exit 0
