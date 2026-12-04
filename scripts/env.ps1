#requires -Version 7.0
<#
.SYNOPSIS
  Resolve JDK 27 for the current session (Windows local and Linux CI) and define Invoke-Mvnw.

.DESCRIPTION
  JDK lookup, first match wins (each candidate must have a `release` file with JAVA_VERSION="27..."):
    1. an existing JAVA_HOME (CI: actions/setup-java sets it);
    2. `java_home:` recorded in .agent/MACHINE.md (gitignored, Windows local);
    3. Windows: the per-user and machine Eclipse Adoptium dirs (`jdk-27*`), the pick is recorded
       in .agent/MACHINE.md;
    4. Linux: /usr/lib/jvm/*27*.
  Sets JAVA_HOME and puts its bin first on the session PATH only. Idempotent; no network; no admin.

  Invoke-Mvnw runs the Maven wrapper: mvnw.cmd on Windows, ./mvnw through sh on Linux/macOS (sh,
  because a checkout from Windows may not carry the executable bit).

.EXAMPLE
  . ./scripts/env.ps1
  Invoke-Mvnw -q -DskipTests package
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$machineFile = Join-Path $repoRoot '.agent/MACHINE.md'
$javaExeName = if ($IsWindows) { 'java.exe' } else { 'java' }

function Test-Jdk27 {
    param([string]$JavaHome)
    if (-not $JavaHome) { return $false }
    if (-not (Test-Path (Join-Path $JavaHome "bin/$javaExeName") -PathType Leaf)) { return $false }
    $release = Join-Path $JavaHome 'release'
    if (-not (Test-Path $release -PathType Leaf)) { return $false }
    return [bool](Select-String -Path $release -Pattern '^JAVA_VERSION="27(\.|")' -Quiet)
}

function Get-RecordedJavaHome {
    if (-not (Test-Path $machineFile -PathType Leaf)) { return $null }
    $line = Get-Content $machineFile | Where-Object { $_ -match '^\s*java_home\s*:' } | Select-Object -First 1
    if ($line -match '^\s*java_home\s*:\s*(.+?)\s*$') { return $Matches[1].Trim().Trim('"') }
    return $null
}

function Find-Jdk27 {
    $candidates = if ($IsWindows) {
        $roots = @((Join-Path $env:LOCALAPPDATA 'Programs/Eclipse Adoptium'), (Join-Path $env:ProgramFiles 'Eclipse Adoptium'))
        foreach ($root in $roots) {
            if (Test-Path $root -PathType Container) { Get-ChildItem $root -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue }
        }
    }
    elseif (Test-Path '/usr/lib/jvm' -PathType Container) {
        Get-ChildItem '/usr/lib/jvm' -Directory -Filter '*27*' -ErrorAction SilentlyContinue
    }
    $valid = @($candidates | Where-Object { Test-Jdk27 $_.FullName })
    if ($valid.Count -eq 0) { return $null }
    return ($valid | Sort-Object Name -Descending | Select-Object -First 1).FullName
}

$javaHome = $null
if (Test-Jdk27 $env:JAVA_HOME) { $javaHome = $env:JAVA_HOME }
if (-not $javaHome) {
    $recorded = Get-RecordedJavaHome
    if (Test-Jdk27 $recorded) { $javaHome = $recorded }
}
if (-not $javaHome) {
    $javaHome = Find-Jdk27
    # Only the Windows dev machine records its pick; CI never writes into the checkout.
    if ($javaHome -and $IsWindows) { Add-Content -Path $machineFile -Value "java_home: $javaHome" }
}

if (-not $javaHome) {
    Write-Host 'No JDK 27 found (checked JAVA_HOME, .agent/MACHINE.md, the Adoptium dirs on Windows, /usr/lib/jvm on Linux).' -ForegroundColor Red
    exit 1
}

$env:JAVA_HOME = $javaHome
$bin = Join-Path $javaHome 'bin'
$sep = [IO.Path]::PathSeparator
$trim = [char[]]@('\', '/')
# JDK 27 bin first, even if an older JDK already wins on PATH.
$entries = $env:PATH -split [regex]::Escape($sep) | Where-Object { $_ -and ($_.TrimEnd($trim) -ine $bin.TrimEnd($trim)) }
$env:PATH = (@($bin) + $entries) -join $sep

function Invoke-Mvnw {
    $root = Split-Path -Parent $PSScriptRoot
    if ($IsWindows) { & (Join-Path $root 'mvnw.cmd') @args }
    else { & sh (Join-Path $root 'mvnw') @args }
}

Write-Host ("JAVA_HOME: {0}" -f $env:JAVA_HOME)
& (Join-Path $bin $javaExeName) -version 2>&1 | ForEach-Object { Write-Host $_ }
