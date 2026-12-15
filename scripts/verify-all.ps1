#requires -Version 7.0
<#
.SYNOPSIS
  P28: run every registered phase verifier in order, with progress, resumable state and an honest cache.
  The one command that reproduces every claim.

.DESCRIPTION
  Phases come from the registry in scripts/verify.ps1; groups and cache inputs from
  scripts/verify-manifest.json. Every registered phase must have a manifest entry, otherwise the run stops
  before starting (no phase is ever skipped silently). Each phase runs `scripts/verify.ps1 <phase>` in its
  own pwsh; nothing in a verifier is changed or bypassed.

  After EVERY phase (and when a phase starts) the state is written atomically to:
    docs/verify-all.json   per phase: status FRESH | CACHED | FAIL | PENDING, exit, seconds, times, HEAD,
                           cache key, and for CACHED the commit and time it was proven at
    docs/verify-all.md     the same as a table
  Timestamped lines are appended to target/verify-all.log; each phase's output goes to
  .agent/verify-all/<phase>.out.txt. scripts/verify-status.ps1 reads these without running anything.

  Status meaning:
    FRESH    the verifier ran on this working tree and exited 0
    CACHED   not run now: a green proof with the SAME cache key exists (key = content of every input file,
             the verify script, the global inputs and the toolchain). Shows the commit and time it was
             proven at. Never reported as FRESH.
    FAIL     the verifier ran and exited non-zero
    PENDING  not run (yet)
  A phase with no declared paths (p18-p21: external databases, clusters and chart repositories) is never
  cached. Cache proofs are machine-local (target/verify-cache.json) and made on this machine only.

  Between executed phases the compose stacks are stopped with scripts/dev-down.ps1 -Stack all, which keeps
  every volume. This script never deletes a volume and never touches a kind cluster or any other cluster;
  the verifiers of p20/p21 manage their own `rota` cluster as before.

.PARAMETER Resume
  Keep the state of docs/verify-all.json. A phase whose green record (FRESH or CACHED) was made on the
  current HEAD and the identical working tree is kept as it is; the run continues from the first phase
  without such a record.
.PARAMETER Fresh
  Ignore earlier records and the cache: every selected phase is executed. Green results still record proofs.
.PARAMETER From
  Start at this phase (for example p13); earlier phases are not selected.
.PARAMETER Only
  Comma-separated phases, for example p08,p27 (alias -Phases).
.PARAMETER Group
  core | platform | ai | all (default all), as declared in scripts/verify-manifest.json.
.PARAMETER ContinueOnFailure
  On by default: a failing phase is recorded and the run goes on. -ContinueOnFailure:$false stops at the
  first failure (the rest stay PENDING). The exit code is 1 whenever a selected phase failed.
.PARAMETER Background
  Start the same run detached (Start-Process) and return at once; watch it with scripts/verify-status.ps1.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify-all.ps1 -Background
  pwsh -NoProfile -File scripts/verify-all.ps1 -Resume -Background
  pwsh -NoProfile -File scripts/verify-all.ps1 -Only p08,p28
  pwsh -NoProfile -File scripts/verify-all.ps1 -Group ai -Fresh
  pwsh -NoProfile -File scripts/verify-status.ps1
#>
[CmdletBinding()]
param(
    [switch]$Resume,
    [switch]$Fresh,
    [string]$From,
    [Alias('Phases')][string[]]$Only,
    [ValidateSet('core', 'platform', 'ai', 'all')][string]$Group = 'all',
    [switch]$ContinueOnFailure = $true,
    [switch]$Background
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$stateJson = Join-Path $repoRoot 'docs/verify-all.json'
$stateMd = Join-Path $repoRoot 'docs/verify-all.md'
$targetDir = Join-Path $repoRoot 'target'
$runLog = Join-Path $targetDir 'verify-all.log'
$cacheFile = Join-Path $targetDir 'verify-cache.json'
$lockFile = Join-Path $targetDir 'verify-all.lock'
$logDir = Join-Path $repoRoot '.agent/verify-all'
New-Item -ItemType Directory -Force -Path $targetDir, $logDir | Out-Null

function Get-UtcNow { (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }

function Format-Duration([double]$Seconds) {
    $t = [TimeSpan]::FromSeconds([Math]::Round($Seconds))
    if ($t.TotalHours -ge 1) { return '{0}h{1:00}m{2:00}s' -f [int][Math]::Floor($t.TotalHours), $t.Minutes, $t.Seconds }
    return '{0}m{1:00}s' -f $t.Minutes, $t.Seconds
}

function Write-RunLog([string]$Line) {
    Add-Content -Path $runLog -Value ("{0} {1}" -f (Get-UtcNow), $Line) -Encoding utf8NoBOM
}

# Write to a temp file in target/ and rename over the destination, so a reader never sees half a file.
function Write-Atomic([string]$Path, [string]$Text) {
    $tmp = Join-Path $targetDir ('.' + (Split-Path -Leaf $Path) + ".$PID.tmp")
    [System.IO.File]::WriteAllText($tmp, $Text, [System.Text.UTF8Encoding]::new($false))
    for ($attempt = 1; ; $attempt++) {
        try { [System.IO.File]::Move($tmp, $Path, $true); return }
        catch [System.IO.IOException] {
            # a reader (verify-status, an editor) may hold the file for a moment
            if ($attempt -ge 10) { throw }
            Start-Sleep -Milliseconds 200
        }
    }
}

function Test-ProcessAlive([int]$ProcessId) {
    return $null -ne (Get-Process -Id $ProcessId -ErrorAction SilentlyContinue)
}

# ConvertFrom-Json turns ISO timestamps into [datetime]; keep them as the same UTC text when read back.
function ConvertTo-UtcText($Value) {
    if ($Value -is [datetime]) { return $Value.ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
    return $Value
}

function Get-Short([string]$Sha) {
    if (-not $Sha) { return '' }
    return $Sha.Substring(0, [Math]::Min(12, $Sha.Length))
}

# --- -Background: start the same command detached and return ---
if ($Background) {
    $forward = [System.Collections.Generic.List[string]]::new()
    foreach ($entry in $PSBoundParameters.GetEnumerator()) {
        if ($entry.Key -eq 'Background') { continue }
        $value = $entry.Value
        if ($value -is [System.Management.Automation.SwitchParameter]) { $forward.Add("-$($entry.Key):`$$($value.IsPresent.ToString().ToLowerInvariant())") }
        elseif ($value -is [array]) { $forward.Add("-$($entry.Key)"); $forward.Add(($value -join ',')) }
        else { $forward.Add("-$($entry.Key)"); $forward.Add([string]$value) }
    }
    $pwshPath = (Get-Process -Id $PID).Path
    # Start-Process joins the arguments with spaces, so the script path is quoted here.
    $arguments = @('-NoProfile', '-File', ('"' + (Join-Path $PSScriptRoot 'verify-all.ps1') + '"')) + $forward
    $start = @{
        FilePath               = $pwshPath
        ArgumentList           = $arguments
        WorkingDirectory       = $repoRoot
        RedirectStandardOutput = (Join-Path $targetDir 'verify-all.console.log')
        RedirectStandardError  = (Join-Path $targetDir 'verify-all.console.err.log')
        PassThru               = $true
    }
    if ($IsWindows) { $start.WindowStyle = 'Hidden' }
    $process = Start-Process @start
    Write-Host ("verify-all started in the background (pid {0}) {1}" -f $process.Id, ($forward -join ' '))
    Write-Host 'Watch it with: pwsh -NoProfile -File scripts/verify-status.ps1'
    Write-Host 'Console output: target/verify-all.console.log'
    exit 0
}

if ($Resume -and $Fresh) { Write-Host '-Resume and -Fresh exclude each other.' -ForegroundColor Red; exit 2 }

# --- one run at a time ---
if (Test-Path $lockFile) {
    $lockPid = 0
    [void][int]::TryParse(([string](Get-Content $lockFile -Raw)).Trim(), [ref]$lockPid)
    if ($lockPid -gt 0 -and $lockPid -ne $PID -and (Test-ProcessAlive $lockPid)) {
        Write-Host "verify-all is already running (pid $lockPid). Watch it with scripts/verify-status.ps1." -ForegroundColor Red
        exit 3
    }
}
Set-Content -Path $lockFile -Value $PID -Encoding ascii

try {
    # --- registry + manifest: every registered phase must be declared ---
    $verifyText = Get-Content (Join-Path $PSScriptRoot 'verify.ps1') -Raw
    $registered = @([regex]::Matches($verifyText, "(?m)^\s*(p\d{2})\s*=\s*'scripts/verify_p\d{2}\.ps1'") |
        ForEach-Object { $_.Groups[1].Value } | Sort-Object { [int]$_.Substring(1) })
    if ($registered.Count -eq 0) { Write-Host 'No phases found in scripts/verify.ps1.' -ForegroundColor Red; exit 2 }
    $manifest = Get-Content (Join-Path $PSScriptRoot 'verify-manifest.json') -Raw | ConvertFrom-Json
    $declared = @($manifest.phases.PSObject.Properties.Name)
    $undeclared = @($registered | Where-Object { $declared -notcontains $_ })
    $unknownDeclared = @($declared | Where-Object { $registered -notcontains $_ })
    if ($undeclared.Count -gt 0 -or $unknownDeclared.Count -gt 0) {
        Write-Host ("scripts/verify-manifest.json does not match scripts/verify.ps1 (missing: [{0}], not registered: [{1}])." -f ($undeclared -join ', '), ($unknownDeclared -join ', ')) -ForegroundColor Red
        exit 2
    }

    # --- selection ---
    $selected = @($registered)
    if ($Group -ne 'all') { $selected = @($selected | Where-Object { $manifest.phases.$_.group -eq $Group }) }
    if ($Only) {
        $wanted = @($Only | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim().ToLowerInvariant() } | Where-Object { $_ })
        $unknown = @($wanted | Where-Object { $registered -notcontains $_ })
        if ($unknown.Count -gt 0) { Write-Host "Unknown phase(s): $($unknown -join ', ')" -ForegroundColor Red; exit 2 }
        $selected = @($selected | Where-Object { $wanted -contains $_ })
    }
    if ($From) {
        $fromKey = $From.Trim().ToLowerInvariant()
        if ($registered -notcontains $fromKey) { Write-Host "Unknown phase for -From: $From" -ForegroundColor Red; exit 2 }
        $selected = @($selected | Where-Object { [int]$_.Substring(1) -ge [int]$fromKey.Substring(1) })
    }
    if ($selected.Count -eq 0) { Write-Host 'No phase selected.' -ForegroundColor Red; exit 2 }

    # --- repository identity: HEAD, dirty, file list (tracked + untracked, not ignored) ---
    $head = 'unknown'
    $dirty = $true
    $files = @()
    $gitOk = $false
    if (Get-Command git -ErrorAction SilentlyContinue) {
        $headOut = & git -C $repoRoot rev-parse HEAD 2>$null
        if ($LASTEXITCODE -eq 0) {
            $head = ([string]$headOut).Trim()
            $dirty = @(& git -C $repoRoot status --porcelain 2>$null).Count -gt 0
            $files = @(& git -C $repoRoot -c core.quotepath=off ls-files -co --exclude-standard 2>$null | Where-Object { $_ })
            $gitOk = ($LASTEXITCODE -eq 0 -and $files.Count -gt 0)
        }
    }
    if (-not $gitOk) { Write-Host 'git not usable: cache and resume are off for this run, every phase is executed.' -ForegroundColor Yellow }
    $fileSet = [System.Collections.Generic.HashSet[string]]::new([string[]]$files)

    # --- glob matching and content hashing ---
    $regexCache = @{}
    function Test-Glob([string]$Path, [string]$Glob) {
        if (-not $regexCache.ContainsKey($Glob)) {
            $sb = [System.Text.StringBuilder]::new('^')
            for ($i = 0; $i -lt $Glob.Length; $i++) {
                $c = $Glob[$i]
                if ($c -eq '*' -and $i + 1 -lt $Glob.Length -and $Glob[$i + 1] -eq '*') {
                    $i++
                    if ($i + 1 -lt $Glob.Length -and $Glob[$i + 1] -eq '/') { $i++; [void]$sb.Append('(?:.*/)?') } else { [void]$sb.Append('.*') }
                }
                elseif ($c -eq '*') { [void]$sb.Append('[^/]*') }
                elseif ($c -eq '?') { [void]$sb.Append('[^/]') }
                else { [void]$sb.Append([regex]::Escape([string]$c)) }
            }
            [void]$sb.Append('$')
            $regexCache[$Glob] = [regex]::new($sb.ToString())
        }
        return $regexCache[$Glob].IsMatch($Path)
    }

    $hashCache = @{}
    function Get-ContentHash([string]$RelativePath) {
        $full = Join-Path $repoRoot $RelativePath
        $item = Get-Item -LiteralPath $full -Force -ErrorAction SilentlyContinue
        if (-not $item -or $item.PSIsContainer) { return 'missing' }
        $stamp = "$($item.Length)|$($item.LastWriteTimeUtc.Ticks)"
        $known = $hashCache[$RelativePath]
        if ($known -and $known.Stamp -eq $stamp) { return $known.Hash }
        $hash = (Get-FileHash -LiteralPath $full -Algorithm SHA256).Hash.ToLowerInvariant()
        $hashCache[$RelativePath] = @{ Stamp = $stamp; Hash = $hash }
        return $hash
    }

    function Get-TextHash([string]$Text) {
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($Text)
        return ([System.Convert]::ToHexString([System.Security.Cryptography.SHA256]::HashData($bytes))).ToLowerInvariant()
    }

    $outputs = @($manifest.outputs)
    function Test-Output([string]$Path) {
        foreach ($o in $outputs) { if (Test-Glob $Path $o) { return $true } }
        return $false
    }

    # Expands @sets; returns include and exclude glob lists.
    function Get-PhaseGlobs([string]$Phase) {
        $include = [System.Collections.Generic.List[string]]::new()
        $exclude = [System.Collections.Generic.List[string]]::new()
        foreach ($p in @($manifest.phases.$Phase.paths)) {
            $expanded = if ($p.StartsWith('@')) { @($manifest.sets.($p.Substring(1))) } else { @($p) }
            foreach ($g in $expanded) { if ($g.StartsWith('!')) { $exclude.Add($g.Substring(1)) } else { $include.Add($g) } }
        }
        # Safety net: every repository path the verify script names literally is an input too.
        $scriptText = Get-Content (Join-Path $PSScriptRoot "verify_$Phase.ps1") -Raw
        $literal = "['""]((?:docs|scripts|platform|deploy|fixtures|e2e|web|perf|\.github|\.mvn|[a-z]+[\\/]src)[\\/][^'""`$\s]*|[A-Z][A-Za-z-]*\.md|\.[a-z][\w.-]*)['""]"
        foreach ($m in [regex]::Matches($scriptText, $literal)) {
            $path = $m.Groups[1].Value.Replace('\', '/').TrimEnd('/')
            if (-not $path) { continue }
            if ($path.Contains('*')) { $include.Add($path) }
            elseif ($fileSet.Contains($path)) { $include.Add($path) }
            elseif (@($files | Where-Object { $_.StartsWith("$path/") } | Select-Object -First 1).Count -gt 0) { $include.Add("$path/**") }
        }
        return @{ Include = @($include | Sort-Object -Unique); Exclude = @($exclude | Sort-Object -Unique) }
    }

    # Toolchain fingerprint: a new JDK, Node or Docker engine invalidates every proof.
    $toolchain = [System.Collections.Generic.List[string]]::new()
    # env.ps1 runs in a child pwsh (it exits 1 without a JDK) and prints `java -version`; only those lines are kept,
    # never the JDK path, and only a hash of the fingerprint is written to the state.
    $envOut = & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'env.ps1') 2>&1 | Out-String
    $javaLines = @($envOut -split '\r?\n' | Where-Object { $_ -match '(?i)version|runtime environment|server vm' })
    $toolchain.Add('java=' + $(if ($javaLines.Count -gt 0) { ($javaLines -join ' ').Trim() } else { 'unavailable' }))
    $nodeVersion = if (Get-Command node -ErrorAction SilentlyContinue) { (& node --version 2>$null | Out-String).Trim() } else { '' }
    $toolchain.Add('node=' + $(if ($nodeVersion) { $nodeVersion } else { 'unavailable' }))
    $dockerVersion = if (Get-Command docker -ErrorAction SilentlyContinue) { (& docker version --format '{{.Server.Version}}' 2>$null | Out-String).Trim() } else { '' }
    $toolchain.Add('docker=' + $(if ($dockerVersion) { $dockerVersion } else { 'unavailable' }))
    $toolchainText = $toolchain -join "`n"

    function Get-GlobalHash {
        $lines = foreach ($f in $files) {
            foreach ($g in @($manifest.global)) { if (Test-Glob $f $g) { "$f $(Get-ContentHash $f)"; break } }
        }
        return Get-TextHash ((@($lines) -join "`n") + "`n" + $toolchainText)
    }

    # Hash of the whole working tree except outputs: Resume keeps a record only on an identical tree.
    function Get-TreeHash {
        $lines = foreach ($f in $files) { if (-not (Test-Output $f)) { "$f $(Get-ContentHash $f)" } }
        return Get-TextHash ((@($lines) -join "`n") + "`n" + $toolchainText)
    }

    # $null = never cached (no declared paths, or git not usable).
    function Get-CacheKey([string]$Phase) {
        if (-not $gitOk -or @($manifest.phases.$Phase.paths).Count -eq 0) { return $null }
        $globs = Get-PhaseGlobs $Phase
        $lines = [System.Collections.Generic.List[string]]::new()
        foreach ($f in $files) {
            if (Test-Output $f) { continue }
            $in = $false
            foreach ($g in $globs.Include) { if (Test-Glob $f $g) { $in = $true; break } }
            if (-not $in) { continue }
            foreach ($g in $globs.Exclude) { if (Test-Glob $f $g) { $in = $false; break } }
            if ($in) { $lines.Add("$f $(Get-ContentHash $f)") }
        }
        $lines.Add("verify-script $(Get-ContentHash "scripts/verify_$Phase.ps1")")
        $lines.Add("globs $($globs.Include -join ',') ! $($globs.Exclude -join ',')")
        $lines.Add("global $(Get-GlobalHash)")
        return Get-TextHash ($lines -join "`n")
    }

    # --- state ---
    function New-Record([string]$Phase) {
        [ordered]@{
            phase = $Phase; group = $manifest.phases.$Phase.group; status = 'PENDING'; exit = $null; seconds = $null
            startedAt = $null; finishedAt = $null; head = $null; dirty = $null; tree = $null
            cacheable = (@($manifest.phases.$Phase.paths).Count -gt 0); cacheKey = $null
            provenHead = $null; provenAt = $null; provenDirty = $null; log = ".agent/verify-all/$Phase.out.txt"
        }
    }

    $previous = @{}
    if (-not $Fresh -and (Test-Path $stateJson)) {
        try {
            foreach ($r in @((Get-Content $stateJson -Raw | ConvertFrom-Json).phases)) {
                $h = [ordered]@{}
                foreach ($p in $r.PSObject.Properties) { $h[$p.Name] = ConvertTo-UtcText $p.Value }
                # a record from the older format (no status) or a phase no longer registered is not reused
                if ($h.status -in 'FRESH', 'CACHED', 'FAIL', 'PENDING' -and $registered -contains $r.phase) { $previous[$r.phase] = $h }
            }
        }
        catch { Write-Host 'docs/verify-all.json unreadable; starting from PENDING.' -ForegroundColor Yellow }
    }
    $records = [ordered]@{}
    foreach ($phase in $registered) {
        if ($selected -contains $phase) {
            $records[$phase] = if ($Resume -and $previous.ContainsKey($phase)) { $previous[$phase] } else { New-Record $phase }
        }
        elseif ($previous.ContainsKey($phase)) { $records[$phase] = $previous[$phase] }   # not selected: earlier record kept as it was
        else { $records[$phase] = New-Record $phase }
    }

    $cache = @{}
    if (-not $Fresh -and (Test-Path $cacheFile)) {
        try {
            foreach ($p in (Get-Content $cacheFile -Raw | ConvertFrom-Json).PSObject.Properties) {
                $entry = [ordered]@{}
                foreach ($q in $p.Value.PSObject.Properties) { $entry[$q.Name] = ConvertTo-UtcText $q.Value }
                $cache[$p.Name] = $entry
            }
        }
        catch { $cache = @{} }
    }

    $mode = if ($Fresh) { 'fresh' } elseif ($Resume) { 'resume' } else { 'cached' }
    $run = [ordered]@{
        startedAt = Get-UtcNow; head = $head; dirty = $dirty; mode = $mode; group = $Group
        selected = $selected; continueOnFailure = [bool]$ContinueOnFailure; pid = $PID; toolchainHash = (Get-TextHash $toolchainText)
    }
    $script:running = $null

    function Save-State {
        $list = @($records.Values)
        $summary = [ordered]@{}
        foreach ($s in 'FRESH', 'CACHED', 'FAIL', 'PENDING') { $summary[$s] = @($list | Where-Object { $_.status -eq $s }).Count }
        $state = [ordered]@{
            updatedAt = Get-UtcNow
            run       = $run
            running   = $script:running
            summary   = $summary
            complete  = ($summary.FAIL -eq 0 -and $summary.PENDING -eq 0)
            phases    = $list
        }
        Write-Atomic $stateJson (($state | ConvertTo-Json -Depth 6) + "`n")

        $md = [System.Collections.Generic.List[string]]::new()
        $md.Add('# verify-all')
        $md.Add('')
        $md.Add("Written by ``scripts/verify-all.ps1`` after every phase. Updated $($state.updatedAt). Run: mode ``$mode``, group ``$Group``, HEAD ``$(Get-Short $head)``$(if ($dirty) { ' (uncommitted changes)' }).")
        $md.Add('')
        $md.Add("FRESH $($summary.FRESH), CACHED $($summary.CACHED), FAIL $($summary.FAIL), PENDING $($summary.PENDING)." + $(if ($script:running) { " Running: $($script:running.phase) since $($script:running.startedAt)." } else { '' }))
        $md.Add('')
        $md.Add('| Phase | Group | Status | Proven at (commit) | Proven at (UTC) | Duration | Exit |')
        $md.Add('| --- | --- | --- | --- | --- | --- | --- |')
        foreach ($r in $list) {
            $sha = if ($r.provenHead) { (Get-Short $r.provenHead) + $(if ($r.provenDirty) { '+dirty' } else { '' }) } else { '' }
            $dur = if ($null -ne $r.seconds -and $r.status -ne 'CACHED') { Format-Duration $r.seconds } else { '' }
            $md.Add("| $($r.phase) | $($r.group) | $($r.status) | $sha | $($r.provenAt) | $dur | $($r.exit) |")
        }
        $md.Add('')
        $md.Add('FRESH = executed green on this tree. CACHED = not executed; a green proof with the identical cache key')
        $md.Add('(inputs from scripts/verify-manifest.json, the verify script, global inputs, toolchain) was made at the')
        $md.Add('commit and time shown. p18-p21 are never cached.')
        Write-Atomic $stateMd (($md -join "`n") + "`n")
    }

    function Save-Cache { Write-Atomic $cacheFile (([pscustomobject]$cache | ConvertTo-Json -Depth 4) + "`n") }

    $tree = if ($gitOk) { Get-TreeHash } else { $null }
    Save-State
    Write-RunLog ("RUN start mode={0} group={1} head={2}{3} phases={4} pid={5}" -f $mode, $Group, $head, $(if ($dirty) { '+dirty' } else { '' }), ($selected -join ','), $PID)
    Write-Host ("verify-all: {0} phase(s), mode {1}, HEAD {2}{3}" -f $selected.Count, $mode, (Get-Short $head), $(if ($dirty) { ' (uncommitted changes)' } else { '' })) -ForegroundColor Cyan

    $total = $selected.Count
    $n = 0
    $stopped = $false
    Push-Location $repoRoot
    try {
        foreach ($phase in $selected) {
            $n++
            $tag = "[{0}/{1}] {2}" -f $n, $total, $phase
            $record = $records[$phase]

            # Resume: a green record made on this HEAD and this exact tree stays as it is (label unchanged).
            if ($Resume -and $gitOk -and ($record.status -in 'FRESH', 'CACHED') -and $record.head -eq $head -and $record.tree -eq $tree) {
                Write-Host ("{0} ... {1} (kept: recorded on this tree {2})" -f $tag, $record.status, $record.finishedAt) -ForegroundColor DarkGreen
                Write-RunLog "$tag KEPT $($record.status) recorded=$($record.finishedAt)"
                continue
            }

            $key = Get-CacheKey $phase
            $proof = if (-not $Fresh -and $key) { $cache[$key] } else { $null }
            if ($proof -and $proof.phase -eq $phase) {
                $record = New-Record $phase
                $record.status = 'CACHED'; $record.exit = 0; $record.seconds = $proof.seconds
                $record.startedAt = Get-UtcNow; $record.finishedAt = $record.startedAt
                $record.head = $head; $record.dirty = $dirty; $record.tree = $tree; $record.cacheKey = $key
                $record.provenHead = $proof.head; $record.provenAt = $proof.finishedAt; $record.provenDirty = $proof.dirty
                $records[$phase] = $record
                Save-State
                Write-Host ("{0} ... CACHED (proven at {1}{2} {3})" -f $tag, (Get-Short $proof.head), $(if ($proof.dirty) { '+dirty' } else { '' }), $proof.finishedAt) -ForegroundColor DarkGreen
                Write-RunLog "$tag CACHED key=$key proven=$($proof.head) at=$($proof.finishedAt)"
                continue
            }

            $record = New-Record $phase
            $record.startedAt = Get-UtcNow; $record.head = $head; $record.dirty = $dirty; $record.tree = $tree; $record.cacheKey = $key
            $records[$phase] = $record
            $script:running = [ordered]@{ phase = $phase; index = $n; total = $total; startedAt = $record.startedAt; pid = $PID; log = $record.log }
            Save-State
            Write-RunLog ("{0} START{1}" -f $tag, $(if ($key) { " key=$key" } else { ' (never cached)' }))
            Write-Host ("{0} ... running (output: {1})" -f $tag, $record.log) -ForegroundColor Cyan

            $phaseLog = Join-Path $repoRoot $record.log
            $watch = [System.Diagnostics.Stopwatch]::StartNew()
            & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'verify.ps1') $phase *> $phaseLog
            $exit = $LASTEXITCODE
            $watch.Stop()

            $record.exit = $exit
            $record.seconds = [int]$watch.Elapsed.TotalSeconds
            $record.finishedAt = Get-UtcNow
            if ($exit -eq 0) {
                $record.status = 'FRESH'
                $record.provenHead = $head; $record.provenAt = $record.finishedAt; $record.provenDirty = $dirty
                if ($key) {
                    $cache[$key] = [ordered]@{ phase = $phase; head = $head; dirty = $dirty; finishedAt = $record.finishedAt; seconds = $record.seconds }
                    Save-Cache
                }
            }
            else {
                $record.status = 'FAIL'
                # the latest evidence for this key is a failure
                if ($key -and $cache.ContainsKey($key)) { $cache.Remove($key); Save-Cache }
            }
            $script:running = $null
            Save-State

            $elapsed = Format-Duration $watch.Elapsed.TotalSeconds
            $word = if ($exit -eq 0) { 'OK' } else { "FAIL (exit $exit)" }
            Write-Host ("{0} ... {1} ({2})" -f $tag, $word, $elapsed) -ForegroundColor $(if ($exit -eq 0) { 'Green' } else { 'Red' })
            Write-RunLog ("{0} {1} seconds={2}" -f $tag, $(if ($exit -eq 0) { 'OK' } else { "FAIL exit=$exit" }), $record.seconds)

            # Free memory for the next phase; volumes are always kept.
            & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'dev-down.ps1') -Stack all *> $null
            if ($LASTEXITCODE -ne 0) { Write-RunLog "$tag dev-down.ps1 -Stack all exit=$LASTEXITCODE (continuing)" }

            if ($exit -ne 0 -and -not $ContinueOnFailure) {
                Write-Host 'Stopping at the first failure (-ContinueOnFailure:$false); later phases stay PENDING.' -ForegroundColor Yellow
                Write-RunLog 'RUN stopped at first failure'
                $stopped = $true
                break
            }
        }
    }
    finally {
        Pop-Location
        $script:running = $null
        Save-State
    }

    $selectedRecords = @($selected | ForEach-Object { $records[$_] })
    $failed = @($selectedRecords | Where-Object { $_.status -eq 'FAIL' })
    $pending = @($selectedRecords | Where-Object { $_.status -eq 'PENDING' })
    $counts = foreach ($s in 'FRESH', 'CACHED', 'FAIL', 'PENDING') { "$s $(@($selectedRecords | Where-Object { $_.status -eq $s }).Count)" }
    Write-RunLog ("RUN end {0}" -f ($counts -join ', '))
    Write-Host ''
    Write-Host ("verify-all: {0}. State: docs/verify-all.json, docs/verify-all.md; log: target/verify-all.log" -f ($counts -join ', '))
    if ($failed.Count -gt 0 -or $stopped -or $pending.Count -gt 0) {
        Write-Host ("verify-all FAILED: {0}" -f (@($failed | ForEach-Object { $_.phase }) -join ', ')) -ForegroundColor Red
        exit 1
    }
    Write-Host 'verify-all passed.' -ForegroundColor Green
    exit 0
}
finally {
    Remove-Item $lockFile -ErrorAction SilentlyContinue
}
