#requires -Version 7.0
<#
.SYNOPSIS
  P24: download the local embedding model (all-MiniLM-L6-v2, ONNX + tokenizer) into target/models/,
  verified against the SHA-256 pins in VERSIONS.md. Idempotent.

.DESCRIPTION
  Reads the rows of VERSIONS.md "P24 — Local embedding model files": | `<model>/<file>` | <sha256> | <url> |.
  For each file:
    - present in target/models/<model>/ with the pinned hash -> kept, nothing downloaded;
    - otherwise downloaded to a .part file, hashed, and moved into place only if the hash matches the pin.
  A row whose hash is still `pending` is recorded only with -Record (writes the hash into VERSIONS.md, once,
  replacing `pending`); without -Record such a row fails, so CI and verify never use an unpinned file.
  target/ is gitignored: the model is never committed. No API key; public download only (ADR 0012).

.PARAMETER Record
  Record the SHA-256 of rows that still say `pending` (first local run only). Never overwrites a recorded hash.

.EXAMPLE
  pwsh -NoProfile -File scripts/fetch-model.ps1 -Record    # once, then commit VERSIONS.md
  pwsh -NoProfile -File scripts/fetch-model.ps1            # verify / fetch (CI, verify_p24)
#>
[CmdletBinding()]
param(
    [switch]$Record
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$versionsPath = Join-Path $repoRoot 'VERSIONS.md'
$modelsDir = Join-Path $repoRoot 'target/models'

# | `all-MiniLM-L6-v2/model.onnx` | <sha256|pending> | https://... |
$rowPattern = '^\|\s*`(?<file>all-MiniLM-L6-v2/[A-Za-z0-9._-]+)`\s*\|\s*(?<sha>pending|[0-9a-f]{64})\s*\|\s*(?<url>https://\S+)\s*\|\s*$'
$rows = @(Get-Content $versionsPath | ForEach-Object { if ($_ -match $rowPattern) { [pscustomobject]@{ File = $Matches.file; Sha = $Matches.sha; Url = $Matches.url } } })
if ($rows.Count -ne 2) {
    Write-Host "VERSIONS.md must list exactly 2 embedding model rows (model.onnx, tokenizer.json); found $($rows.Count)." -ForegroundColor Red
    exit 2
}

$failed = $false
foreach ($row in $rows) {
    $target = Join-Path $modelsDir $row.File
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $target) | Out-Null

    if ($row.Sha -ne 'pending' -and (Test-Path $target -PathType Leaf) -and
            ((Get-FileHash -Algorithm SHA256 $target).Hash.ToLowerInvariant() -eq $row.Sha)) {
        Write-Host "OK    $($row.File) (present, sha256 matches)" -ForegroundColor Green
        continue
    }
    if ($row.Sha -eq 'pending' -and -not $Record) {
        Write-Host "FAIL  $($row.File): SHA-256 not recorded in VERSIONS.md yet. Run once locally: scripts/fetch-model.ps1 -Record, then commit VERSIONS.md." -ForegroundColor Red
        $failed = $true
        continue
    }

    $part = "$target.part"
    Remove-Item $part -ErrorAction SilentlyContinue
    Write-Host "GET   $($row.Url)"
    try {
        Invoke-WebRequest -Uri $row.Url -OutFile $part -UseBasicParsing
    }
    catch {
        Remove-Item $part -ErrorAction SilentlyContinue
        Write-Host "FAIL  $($row.File): download failed ($($_.Exception.Message))" -ForegroundColor Red
        $failed = $true
        continue
    }
    $actual = (Get-FileHash -Algorithm SHA256 $part).Hash.ToLowerInvariant()

    if ($row.Sha -eq 'pending') {
        # -Record: pin what was downloaded, in its own row only.
        $text = Get-Content $versionsPath -Raw
        $needle = '| `' + $row.File + '` | pending |'
        if (-not $text.Contains($needle)) {
            Remove-Item $part -ErrorAction SilentlyContinue
            Write-Host "FAIL  $($row.File): could not find its pending row to record" -ForegroundColor Red
            $failed = $true
            continue
        }
        Set-Content -Path $versionsPath -Value $text.Replace($needle, '| `' + $row.File + '` | ' + $actual + ' |') -NoNewline -Encoding utf8
        Write-Host "REC   $($row.File) sha256=$actual (written to VERSIONS.md; commit it)" -ForegroundColor Yellow
    }
    elseif ($actual -ne $row.Sha) {
        Remove-Item $part -ErrorAction SilentlyContinue
        Write-Host "FAIL  $($row.File): sha256 $actual does not match the pin $($row.Sha) (upstream changed?). Nothing replaced." -ForegroundColor Red
        $failed = $true
        continue
    }
    Move-Item -Force $part $target
    Write-Host "OK    $($row.File) ($((Get-Item $target).Length) bytes)" -ForegroundColor Green
}

if ($failed) { exit 1 }
Write-Host "Embedding model ready in target/models/all-MiniLM-L6-v2 (VERSIONS.md pins)." -ForegroundColor Green
exit 0
