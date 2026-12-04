#requires -Version 7.0
<#
.SYNOPSIS
  Build Rota with the Maven wrapper.

.DESCRIPTION
  Dot-sources scripts/env.ps1 (JDK 27 on the session PATH), then runs the Maven wrapper through
  Invoke-Mvnw: mvnw.cmd on Windows, ./mvnw on Linux (CI).

.EXAMPLE
  pwsh -NoProfile -File scripts/build.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

Invoke-Mvnw -q -DskipTests package
exit $LASTEXITCODE
