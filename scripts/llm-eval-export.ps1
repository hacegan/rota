#requires -Version 7.0
<#
.SYNOPSIS
  Push docs/eval/ai-eval.json (P25 AI eval) to the self-hosted Langfuse as scores linked to a trace (P26).

.DESCRIPTION
  Scores written (one per name, idempotent: score id = "<traceId>-<name>"):
    rota.eval.injection_block_rate   NUMERIC  (gate 1.0)
    rota.eval.schema_validity        NUMERIC  (gate 1.0)
    rota.eval.citation_precision     NUMERIC  (gate 0.9)
    rota.eval.passed                 BOOLEAN  (all gates and all cases met)
    rota.eval.case.<id>              BOOLEAN  (that case ended as its category expects)
  Comments carry only category, expected and actual outcome codes. No question, answer or policy text.

  -TraceId links the scores to an existing trace (for example the X-Rota-Trace-Id of an /api/ai/explain
  call). Without it a trace "rota.ai.eval" is created first (ingestion API), with an id derived from the
  eval file's SHA-256, so exporting the same file twice updates the same trace and scores.

  Self-hosted only: -BaseUrl must be a loopback address. Keys: LANGFUSE_INIT_PROJECT_PUBLIC_KEY and
  LANGFUSE_INIT_PROJECT_SECRET_KEY from the environment, else the repo-root .env, else .env.example
  (placeholders, matching the compose defaults). The secret is never printed.
  Langfuse 4.97.0 (QUESTIONS.md P26 L4, resolved): WRITES use POST /api/public/scores (proven: 21 scores
  stored on trace b3f67a79...) and POST /api/public/ingestion (trace-create, only without -TraceId).
  These write endpoints are current in v4. READS are different in v4 events_only mode: use
  GET /api/public/v2/observations?traceId= and GET /api/public/v3/scores?traceId= (never the legacy
  /api/public/traces/{id}, /api/public/observations or /api/public/scores reads, which answer 404).

.EXAMPLE
  pwsh -NoProfile -File scripts/llm-eval-export.ps1
  pwsh -NoProfile -File scripts/llm-eval-export.ps1 -TraceId 4bf92f3577b34da6a3ce929d0e0e4736
#>
[CmdletBinding()]
param(
    [string]$TraceId = '',
    [string]$EvalFile = '',
    [string]$BaseUrl = 'http://127.0.0.1:3400'
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
if (-not $EvalFile) { $EvalFile = Join-Path $repoRoot 'docs/eval/ai-eval.json' }

function Fail([string]$Message) {
    Write-Host $Message -ForegroundColor Red
    exit 2
}

function Get-EnvValue([string]$Name) {
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ($value) { return $value }
    foreach ($file in @('.env', '.env.example')) {
        $path = Join-Path $repoRoot $file
        if (-not (Test-Path $path -PathType Leaf)) { continue }
        $line = Get-Content $path | Where-Object { $_ -match "^\s*$([regex]::Escape($Name))\s*=" } | Select-Object -First 1
        if ($line) {
            $v = ($line -split '=', 2)[1].Trim().Trim('"')
            if ($v) { return $v }
        }
    }
    return ''
}

$base = [uri]$BaseUrl
if ($base.Host -notin @('127.0.0.1', 'localhost', '::1', '[::1]')) { Fail "BaseUrl must be the self-hosted Langfuse on loopback (ADR 0014), was $($base.Host)." }
if (-not (Test-Path $EvalFile -PathType Leaf)) { Fail "$EvalFile not found; run the AI eval first (mvnw test -pl ai, or scripts/verify.ps1 p25)." }

$publicKey = Get-EnvValue 'LANGFUSE_INIT_PROJECT_PUBLIC_KEY'
$secretKey = Get-EnvValue 'LANGFUSE_INIT_PROJECT_SECRET_KEY'
if (-not $publicKey -or -not $secretKey) { Fail 'LANGFUSE_INIT_PROJECT_PUBLIC_KEY / LANGFUSE_INIT_PROJECT_SECRET_KEY not set (.env, see .env.example).' }
$headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${publicKey}:${secretKey}")) }

$evalText = Get-Content $EvalFile -Raw
$report = $evalText | ConvertFrom-Json
$api = $BaseUrl.TrimEnd('/')

if (-not $TraceId) {
    $sha = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($evalText))).ToLowerInvariant()
    $TraceId = $sha.Substring(0, 32)
    $traceEvent = @{
        id        = [guid]::NewGuid().ToString()
        type      = 'trace-create'
        timestamp = (Get-Date).ToUniversalTime().ToString('o')
        body      = @{ id = $TraceId; name = 'rota.ai.eval'; metadata = @{ source = 'docs/eval/ai-eval.json'; cases = [int]$report.cases } }
    }
    $null = Invoke-RestMethod -Method Post -Uri "$api/api/public/ingestion" -Headers $headers -ContentType 'application/json' `
        -Body (@{ batch = @($traceEvent) } | ConvertTo-Json -Depth 6 -Compress) -TimeoutSec 30
    Write-Host "Created eval trace $TraceId." -ForegroundColor Cyan
}
elseif ($TraceId -notmatch '^[0-9a-f]{32}$') {
    Fail "TraceId must be 32 lowercase hex characters, was '$TraceId'."
}

$scores = [System.Collections.Generic.List[object]]::new()
$scores.Add(@{ name = 'rota.eval.injection_block_rate'; value = [double]$report.injectionBlockRate; dataType = 'NUMERIC'; comment = "gate >= $($report.gates.injectionBlockRate)" })
$scores.Add(@{ name = 'rota.eval.schema_validity'; value = [double]$report.schemaValidity; dataType = 'NUMERIC'; comment = "gate >= $($report.gates.schemaValidity)" })
$scores.Add(@{ name = 'rota.eval.citation_precision'; value = [double]$report.citationPrecision; dataType = 'NUMERIC'; comment = "gate >= $($report.gates.citationPrecision)" })
$scores.Add(@{ name = 'rota.eval.passed'; value = $(if ($report.passed) { 1 } else { 0 }); dataType = 'BOOLEAN'; comment = "all gates and $($report.cases) cases" })
foreach ($case in @($report.results)) {
    $scores.Add(@{ name = "rota.eval.case.$($case.id)"; value = $(if ($case.met) { 1 } else { 0 }); dataType = 'BOOLEAN'
            comment = "$($case.category): expected $($case.expected), got $($case.outcome)" })
}

foreach ($score in $scores) {
    $body = @{ id = "$TraceId-$($score.name)"; traceId = $TraceId } + $score
    $null = Invoke-RestMethod -Method Post -Uri "$api/api/public/scores" -Headers $headers -ContentType 'application/json' `
        -Body ($body | ConvertTo-Json -Depth 4 -Compress) -TimeoutSec 30
}
Write-Host "Exported $($scores.Count) eval scores to Langfuse trace $TraceId ($api)." -ForegroundColor Green
exit 0
