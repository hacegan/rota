#requires -Version 7.0
<#
.SYNOPSIS
  P28: check docs/coverage.json (and docs/COVERAGE.md) against the repository.

.DESCRIPTION
  Fails (exit 1) when:
    - an evidence path in docs/coverage.json does not exist;
    - a used row has no verify phase, or names a phase that scripts/verify.ps1 does not register;
    - a required technology from the original stack list has no row;
    - docs/COVERAGE.md does not list every row (it is generated from the JSON).
  Reads files only; runs nothing else.

.EXAMPLE
  pwsh -NoProfile -File scripts/check-coverage.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$jsonPath = Join-Path $repoRoot 'docs/coverage.json'
$mdPath = Join-Path $repoRoot 'docs/COVERAGE.md'
$problems = [System.Collections.Generic.List[string]]::new()

# The original stack list (P28 brief), matched case-insensitively as a substring of a row name.
$required = @('Java', 'Maven', 'Spring Boot', 'PostgreSQL', 'Flyway', 'Timefold', 'Kafka', 'RabbitMQ', 'Redis', 'MongoDB',
    'Elasticsearch', 'Spring AI', 'gRPC', 'GraphQL', 'BFF', 'API gateway', 'Anti-corruption layer', 'MCP', 'Guardrail',
    'Langfuse', 'LangSmith', 'Istio', 'Debezium', 'Trivy', 'Mimir', 'Tempo', 'Jaeger', 'ELK', 'Argo CD', 'Helm', 'RBAC',
    'Saga', 'outbox', 'CQRS', 'Testcontainers', 'Gatling', 'Multithreading', 'JUnit', 'Mockito', 'ArchUnit', 'LocalStack',
    'Kubernetes', 'Next.js', 'Docker Compose', 'Bean Validation')

if (-not (Test-Path $jsonPath -PathType Leaf)) { Write-Host 'docs/coverage.json missing' -ForegroundColor Red; exit 1 }
$items = @((Get-Content $jsonPath -Raw | ConvertFrom-Json).items)
if ($items.Count -eq 0) { $problems.Add('docs/coverage.json has no items') }

$verifyText = Get-Content (Join-Path $repoRoot 'scripts/verify.ps1') -Raw
$registered = @([regex]::Matches($verifyText, "(?m)^\s*(p\d{2})\s*=\s*'scripts/verify_p\d{2}\.ps1'") | ForEach-Object { $_.Groups[1].Value })

$pathCount = 0
foreach ($item in $items) {
    if (-not $item.name) { $problems.Add('row without a name'); continue }
    if (@($item.evidence).Count -eq 0) { $problems.Add("$($item.name): no evidence") }
    foreach ($evidence in @($item.evidence)) {
        $pathCount++
        if ($evidence -match '^([A-Za-z]:|/|\\)') { $problems.Add("$($item.name): absolute path '$evidence'"); continue }
        if (-not (Test-Path (Join-Path $repoRoot $evidence))) { $problems.Add("$($item.name): evidence missing: $evidence") }
    }
    if ($item.status -eq 'used') {
        if (-not $item.verify) { $problems.Add("$($item.name): used but no verify phase") }
        elseif ($registered -notcontains $item.verify) { $problems.Add("$($item.name): verify '$($item.verify)' is not registered in scripts/verify.ps1") }
    }
    elseif ($item.status -ne 'not-used') { $problems.Add("$($item.name): status '$($item.status)' is not used/not-used") }
    elseif (-not $item.note) { $problems.Add("$($item.name): not-used without a reason") }
}

foreach ($name in $required) {
    if (-not ($items | Where-Object { $_.name -and $_.name.IndexOf($name, [StringComparison]::OrdinalIgnoreCase) -ge 0 })) {
        $problems.Add("required technology without a row: $name")
    }
}

$md = if (Test-Path $mdPath -PathType Leaf) { Get-Content $mdPath -Raw } else { $problems.Add('docs/COVERAGE.md missing'); '' }
foreach ($item in $items) {
    if ($md -and -not $md.Contains("| $($item.name) |")) { $problems.Add("docs/COVERAGE.md has no row for $($item.name)") }
}

if ($problems.Count -gt 0) {
    $problems | ForEach-Object { Write-Host "FAIL  $_" -ForegroundColor Red }
    Write-Host ("Coverage check FAILED: {0} problem(s)." -f $problems.Count) -ForegroundColor Red
    exit 1
}
Write-Host ("Coverage check passed: {0} rows, {1} evidence paths, {2} required technologies." -f $items.Count, $pathCount, $required.Count) -ForegroundColor Green
exit 0
