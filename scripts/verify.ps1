#requires -Version 7.0
<#
.SYNOPSIS
  Rota phase verify dispatcher.

.DESCRIPTION
  Dispatches a phase id (p01..p28) to its phase-specific verifier. Unknown or
  unimplemented phases fail clearly with a non-zero exit code.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p01
  pwsh -NoProfile -File scripts/verify.ps1 p99
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$Phase
)

$ErrorActionPreference = 'Stop'

$verifiers = @{
    p01 = 'scripts/verify_p01.ps1'
    p02 = 'scripts/verify_p02.ps1'
    p03 = 'scripts/verify_p03.ps1'
    p04 = 'scripts/verify_p04.ps1'
    p05 = 'scripts/verify_p05.ps1'
    p06 = 'scripts/verify_p06.ps1'
    p07 = 'scripts/verify_p07.ps1'
    p08 = 'scripts/verify_p08.ps1'
    p09 = 'scripts/verify_p09.ps1'
    p10 = 'scripts/verify_p10.ps1'
    p11 = 'scripts/verify_p11.ps1'
    p12 = 'scripts/verify_p12.ps1'
    p13 = 'scripts/verify_p13.ps1'
    p14 = 'scripts/verify_p14.ps1'
    p15 = 'scripts/verify_p15.ps1'
    p16 = 'scripts/verify_p16.ps1'
    p17 = 'scripts/verify_p17.ps1'
    p18 = 'scripts/verify_p18.ps1'
    p19 = 'scripts/verify_p19.ps1'
    p20 = 'scripts/verify_p20.ps1'
    p21 = 'scripts/verify_p21.ps1'
    p22 = 'scripts/verify_p22.ps1'
    p23 = 'scripts/verify_p23.ps1'
    p24 = 'scripts/verify_p24.ps1'
    p25 = 'scripts/verify_p25.ps1'
    p26 = 'scripts/verify_p26.ps1'
    p27 = 'scripts/verify_p27.ps1'
    p28 = 'scripts/verify_p28.ps1'
}

$key = $Phase.ToLowerInvariant()
if (-not $verifiers.ContainsKey($key)) {
    Write-Host ("Unknown or unimplemented phase: {0}" -f $Phase) -ForegroundColor Red
    Write-Host ("Supported phases: {0}" -f (($verifiers.Keys | Sort-Object) -join ', ')) -ForegroundColor Yellow
    exit 2
}

$scriptPath = $verifiers[$key]
if (-not (Test-Path $scriptPath -PathType Leaf)) {
    Write-Host ("Verifier not found: {0}" -f $scriptPath) -ForegroundColor Red
    exit 2
}

& pwsh -NoProfile -File $scriptPath
exit $LASTEXITCODE
