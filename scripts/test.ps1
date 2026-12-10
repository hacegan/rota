#requires -Version 7.0
<#
.SYNOPSIS
  Run Rota tests (all modules, Testcontainers and ArchUnit included) with the Maven wrapper.

.DESCRIPTION
  Dot-sources scripts/env.ps1 (JDK 27 on the session PATH), then runs the Maven wrapper through
  Invoke-Mvnw: mvnw.cmd on Windows, ./mvnw on Linux (CI).

.EXAMPLE
  pwsh -NoProfile -File scripts/test.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

# P23 A1: AwsArtifactApiTest reads the LocalStack token from the environment only. The documented local
# place for it is the repo-root .env (never committed): compose reads .env itself, so export it here for
# the Maven test JVM when it is not already set (CI injects the secret instead).
if (-not $env:LOCALSTACK_AUTH_TOKEN) {
    $envFile = Join-Path $repoRoot '.env'
    if (Test-Path $envFile -PathType Leaf) {
        $tokenLine = Get-Content $envFile | Where-Object { $_ -match '^\s*LOCALSTACK_AUTH_TOKEN\s*=\s*\S' } | Select-Object -First 1
        if ($tokenLine -match '^\s*LOCALSTACK_AUTH_TOKEN\s*=\s*(.+?)\s*$') {
            $env:LOCALSTACK_AUTH_TOKEN = $Matches[1].Trim('"').Trim("'")
        }
    }
}

Invoke-Mvnw -q test
exit $LASTEXITCODE
