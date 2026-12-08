#requires -Version 7.0
<#
.SYNOPSIS
  Rota P22 verifier: internal gRPC SolverService + GraphQL BFF (contract-first; build, tests, ArchUnit).

.DESCRIPTION
  Needs Docker running: the full test run (scripts/test.ps1) includes the earlier Testcontainers tests.
  This script never starts, stops or deletes the compose stack and never touches any rota-* volume.

  Dot-sources scripts/env.ps1, then checks:
    layout     grpc and bff registered (before bootstrap); contracts, classes, profile properties and tests
               exist; no gRPC / protobuf / GraphQL in the domain and application poms
    contracts  docs/contracts/proto/rota.proto: SolverService with Solve and Repair;
               docs/contracts/graphql/rota.graphqls: Query.roster(id), Mutation.solve / repair(fixture)
    stubs      nothing generated is committed (no dev/rota/grpc/v1 sources under grpc/src)
    pins       VERSIONS.md: grpc-bom, protobuf-java and protobuf-maven-plugin versions are the ones in the
               poms; protoc = protobuf-java, protoc-gen-grpc-java = grpc-bom
    profiles   gRPC only under profile grpc, bound to the loopback address; GraphQL schema, /graphql and
               GraphiQL only under profile bff (nothing in application.properties, no classpath:graphql/)
    docker     docker info
    build      scripts/build.ps1
    test       scripts/test.ps1 (all modules)
    generated  grpc/target/generated-sources holds SolverServiceGrpc.java (stubs come from the contract)
    resolved   bootstrap resolves every io.grpc artifact at the grpc-bom version and protobuf-java at the
               pinned version (mvnw dependency:list, after package)
    grpctests  GrpcProfileTest (tests 1-2: Solve mini feasible, Repair sick changes; loopback; errors)
    bfftests   BffProfileTest (tests 3-4: mutation solve score, query roster from the in-memory store)
    wiring     default profile unchanged (DefaultProfileWiringTest incl. no gRPC/GraphQL; RosterApiTest)
    archunit   test 5: domain/application pure (incl. gRPC + GraphQL); grpc and bff adapters isolated
    archrules  those rules exist in the domain/application ArchUnit sources

  P08 (browser E2E against the default profile) is verified by its own script: verify p08.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p22
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$script:Results = [System.Collections.Generic.List[object]]::new()

function Add-Result {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][ValidateSet('OK', 'WARN', 'FAIL')][string]$Status,
        [string]$Detail = ''
    )
    $script:Results.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail })
    $color = @{ OK = 'Green'; WARN = 'Yellow'; FAIL = 'Red' }[$Status]
    Write-Host ("{0,-4}  {1,-10} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
}

function Add-Check {
    param([string]$Name, [string[]]$Problems, [string]$OkDetail)
    if (@($Problems).Count -gt 0) { Add-Result -Name $Name -Status FAIL -Detail ($Problems -join '; ') }
    else { Add-Result -Name $Name -Status OK -Detail $OkDetail }
}

function Get-FileText {
    param([Parameter(Mandatory)][string]$RelativePath)
    $path = Join-Path $repoRoot $RelativePath
    if (Test-Path $path -PathType Leaf) { return Get-Content $path -Raw }
    return ''
}

# Version column of a VERSIONS.md table row whose first cell is `<name>` (backticks included).
function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

# Surefire .txt report check: returns $null when OK, otherwise a problem description.
function Test-SurefireReport {
    param([Parameter(Mandatory)][string]$Module, [Parameter(Mandatory)][string]$Pattern)
    $report = Get-ChildItem (Join-Path $repoRoot "$Module/target/surefire-reports") -Filter $Pattern -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $report) { return "$Module $Pattern surefire report missing" }
    $text = Get-Content $report.FullName -Raw
    if ($text -notmatch 'Tests run:\s*([0-9]+)' -or [int]$Matches[1] -lt 1) { return "$Module $($report.Name): no tests ran" }
    if ($text -match 'Failures:\s*0' -and $text -match 'Errors:\s*0' -and $text -notmatch 'Skipped:\s*[1-9]') { return $null }
    return "$Module $($report.Name): " + (($text -replace '\r?\n', ' ').Trim())
}

Write-Host 'Rota P22 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker running (the full test run includes the earlier Testcontainers tests).' -ForegroundColor Yellow
Write-Host ''

$grpcSrc = 'grpc/src/main/java/dev/rota/grpc'
$bffSrc = 'bff/src/main/java/dev/rota/bff'
$bootTest = 'bootstrap/src/test/java/dev/rota/bootstrap'

# --- layout ---
$problems = @()
$rootPom = Get-FileText 'pom.xml'
foreach ($module in @('grpc', 'bff')) {
    if ($rootPom -notmatch "<module>$module</module>") { $problems += "root pom missing <module>$module</module>" }
    elseif ($rootPom -match "(?s)<module>bootstrap</module>.*<module>$module</module>") { $problems += "$module must be listed before bootstrap" }
}
foreach ($file in @('docs/contracts/proto/rota.proto', 'docs/contracts/graphql/rota.graphqls', 'grpc/pom.xml', 'bff/pom.xml',
        "$grpcSrc/GrpcConfiguration.java", "$grpcSrc/SolverGrpcService.java", "$grpcSrc/GrpcRosterMapper.java",
        "$bffSrc/BffConfiguration.java", "$bffSrc/RosterGraphQlController.java", "$bffSrc/GraphQlRoster.java",
        'grpc/src/test/java/dev/rota/grpc/GrpcArchitectureTest.java', 'bff/src/test/java/dev/rota/bff/BffArchitectureTest.java',
        "$bootTest/GrpcProfileTest.java", "$bootTest/BffProfileTest.java",
        'bootstrap/src/main/resources/application-grpc.properties', 'bootstrap/src/main/resources/application-bff.properties',
        'docs/adr/0009-grpc-internal-graphql-bff-rest-stays.md')) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing" }
    elseif ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}
foreach ($pure in @('domain', 'application')) {
    if ((Get-FileText "$pure/pom.xml") -match '(?i)grpc|protobuf|graphql') { $problems += "$pure/pom.xml references gRPC, protobuf or GraphQL" }
}
$bootPom = Get-FileText 'bootstrap/pom.xml'
foreach ($artifact in @('rota-grpc', 'rota-bff')) {
    if ($bootPom -notmatch "<artifactId>$artifact</artifactId>") { $problems += "bootstrap/pom.xml lacks $artifact" }
}
$rotaConfig = Get-FileText 'bootstrap/src/main/java/dev/rota/bootstrap/RotaConfiguration.java'
if ($rotaConfig -notmatch 'GrpcConfiguration\.class' -or $rotaConfig -notmatch 'BffConfiguration\.class') { $problems += 'RotaConfiguration does not import GrpcConfiguration and BffConfiguration' }
Add-Check 'layout' $problems 'grpc + bff modules before bootstrap; contracts, adapters, profile properties, tests, ADR 0009'

# --- contracts ---
$problems = @()
$proto = Get-FileText 'docs/contracts/proto/rota.proto'
foreach ($needle in @('syntax = "proto3";', 'service SolverService', 'rpc Solve(SolveRequest) returns (Roster);',
        'rpc Repair(RepairRequest) returns (Roster);', 'option java_package = "dev.rota.grpc.v1";')) {
    if (-not $proto.Contains($needle)) { $problems += "rota.proto lacks '$needle'" }
}
$schema = Get-FileText 'docs/contracts/graphql/rota.graphqls'
foreach ($pattern in @('(?s)type\s+Query\s*\{[^}]*roster\(id:\s*ID!\):\s*Roster\b',
        '(?s)type\s+Mutation\s*\{[^}]*solve\(fixture:\s*String!\):\s*Roster\b',
        '(?s)type\s+Mutation\s*\{[^}]*repair\(fixture:\s*String!\):\s*Roster\b', '(?s)type\s+Score\s*\{[^}]*feasible:\s*Boolean!')) {
    if ($schema -notmatch $pattern) { $problems += "rota.graphqls does not match $pattern" }
}
Add-Check 'contracts' $problems 'proto SolverService.Solve/Repair; GraphQL Query.roster, Mutation.solve/repair'

# --- stubs are generated, never committed ---
$problems = @()
$committed = @(Get-ChildItem (Join-Path $repoRoot 'grpc/src') -Recurse -File -ErrorAction SilentlyContinue |
        Where-Object { $_.FullName -match '[\\/]dev[\\/]rota[\\/]grpc[\\/]v1[\\/]' -or $_.Name -match 'Grpc\.java$|OrBuilder\.java$|^RotaProto\.java$' })
if ($committed.Count -gt 0) { $problems += 'generated stubs under grpc/src: ' + (($committed | ForEach-Object { $_.Name }) -join ', ') }
if ((Get-FileText '.gitignore') -notmatch '(?m)^target/\s*$') { $problems += '.gitignore does not ignore target/' }
Add-Check 'stubs' $problems 'no generated sources under grpc/src; target/ is ignored'

# --- pins (VERSIONS.md P22) ---
$problems = @()
$grpcBom = Get-VersionsValue 'io.grpc:grpc-bom'
$protobuf = Get-VersionsValue 'com.google.protobuf:protobuf-java'
$protoPlugin = Get-VersionsValue 'io.github.ascopes:protobuf-maven-plugin'
if (-not $grpcBom -or -not $protobuf -or -not $protoPlugin) { $problems += "VERSIONS.md lacks a P22 row (grpc-bom '$grpcBom', protobuf-java '$protobuf', protobuf-maven-plugin '$protoPlugin')" }
else {
    if ($rootPom -notmatch "(?s)<artifactId>grpc-bom</artifactId>\s*<version>$([regex]::Escape($grpcBom))</version>\s*<type>pom</type>\s*<scope>import</scope>") { $problems += "root pom does not import grpc-bom $grpcBom" }
    if ($rootPom -notmatch "(?s)<artifactId>protobuf-java</artifactId>\s*<version>$([regex]::Escape($protobuf))</version>") { $problems += "root pom does not pin protobuf-java $protobuf" }
    if ($rootPom -notmatch "(?s)<artifactId>protobuf-maven-plugin</artifactId>\s*<version>$([regex]::Escape($protoPlugin))</version>") { $problems += "root pom does not pin protobuf-maven-plugin $protoPlugin" }
    $grpcPom = Get-FileText 'grpc/pom.xml'
    if ($grpcPom -notmatch "<protoc>$([regex]::Escape($protobuf))</protoc>") { $problems += "grpc/pom.xml protoc is not $protobuf" }
    if ($grpcPom -notmatch "(?s)<artifactId>protoc-gen-grpc-java</artifactId>\s*<version>$([regex]::Escape($grpcBom))</version>") { $problems += "grpc/pom.xml protoc-gen-grpc-java is not $grpcBom" }
    if ($grpcPom -notmatch '\.\./docs/contracts/proto') { $problems += 'grpc/pom.xml does not compile docs/contracts/proto' }
    if ((Get-FileText 'bff/pom.xml') -notmatch '\.\./docs/contracts/graphql') { $problems += 'bff/pom.xml does not package docs/contracts/graphql' }
    foreach ($pom in @('grpc/pom.xml', 'bff/pom.xml', 'bootstrap/pom.xml')) {
        if ((Get-FileText $pom) -match '(?s)<groupId>io\.grpc</groupId>\s*<artifactId>grpc-(?!bom)[\w-]+</artifactId>\s*<version>') { $problems += "$pom overrides a gRPC version (grpc-bom only)" }
    }
}
Add-Check 'pins' $problems "grpc-bom $grpcBom, protobuf-java $protobuf (protoc), protobuf-maven-plugin $protoPlugin"

# --- profiles ---
$problems = @()
$grpcConfig = Get-FileText "$grpcSrc/GrpcConfiguration.java"
if ($grpcConfig -notmatch '@Profile\("grpc"\)') { $problems += 'GrpcConfiguration is not @Profile("grpc")' }
if (-not $grpcConfig.Contains('InetAddress.getLoopbackAddress()')) { $problems += 'gRPC server is not bound to the loopback address' }
if ((Get-FileText 'bootstrap/src/main/resources/application-grpc.properties') -notmatch '(?m)^rota\.grpc\.port=9090\s*$') { $problems += 'application-grpc.properties: rota.grpc.port is not 9090' }
if ((Get-FileText "$bffSrc/BffConfiguration.java") -notmatch '@Profile\("bff"\)') { $problems += 'BffConfiguration is not @Profile("bff")' }
$bffProps = Get-FileText 'bootstrap/src/main/resources/application-bff.properties'
foreach ($needle in @('spring.graphql.schema.locations=classpath:bff/graphql/', 'spring.graphql.graphiql.enabled=true')) {
    if (-not $bffProps.Contains($needle)) { $problems += "application-bff.properties lacks $needle" }
}
$defaultProps = Get-FileText 'bootstrap/src/main/resources/application.properties'
if ($defaultProps -match '(?m)^\s*spring\.graphql\.|(?m)^\s*rota\.grpc\.') { $problems += 'application.properties configures GraphQL or gRPC (default profile must stay unchanged)' }
foreach ($dir in @('bootstrap/src/main/resources/graphql', 'bff/src/main/resources/graphql')) {
    if (Test-Path (Join-Path $repoRoot $dir)) { $problems += "$dir exists (Spring Boot's default schema location would enable GraphQL in every profile)" }
}
if ((Get-FileText "$bffSrc/RosterGraphQlController.java") -notmatch 'GraphQlExceptionHandler') { $problems += 'RosterGraphQlController has no UnknownFixtureException handler' }
Add-Check 'profiles' $problems 'gRPC: profile grpc, 127.0.0.1:9090; GraphQL + GraphiQL: profile bff only'

# --- Docker ---
$dockerOk = $false
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Add-Result -Name 'docker' -Status FAIL -Detail 'docker not on PATH' }
else {
    & docker info *> $null
    if ($LASTEXITCODE -eq 0) { $dockerOk = $true; Add-Result -Name 'docker' -Status OK -Detail 'daemon reachable' }
    else { Add-Result -Name 'docker' -Status FAIL -Detail "docker info exit $LASTEXITCODE (start Docker Desktop)" }
}

# --- Build ---
& (Join-Path $PSScriptRoot 'build.ps1')
$buildExit = $LASTEXITCODE
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'mvnw -q -DskipTests package (protoc ran from the contract)' }
else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }

# --- Test ---
if ($buildExit -eq 0 -and $dockerOk) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test (all modules)' }
    else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed or Docker not reachable)' }

# --- generated stubs exist in target ---
$generated = @(Get-ChildItem (Join-Path $repoRoot 'grpc/target/generated-sources') -Recurse -File -Filter 'SolverServiceGrpc.java' -ErrorAction SilentlyContinue)
if ($generated.Count -gt 0) { Add-Result -Name 'generated' -Status OK -Detail ('SolverServiceGrpc.java in ' + (Split-Path -Parent $generated[0].FullName).Substring($repoRoot.Length + 1)) }
else { Add-Result -Name 'generated' -Status FAIL -Detail 'grpc/target/generated-sources has no SolverServiceGrpc.java' }

# --- resolved gRPC / protobuf versions in bootstrap ---
$problems = @()
if ($buildExit -ne 0) { $problems += 'skipped (build failed)' }
else {
    # package + dependency:list in one reactor run, so the sibling modules resolve; outputFile is per module.
    $depsFile = Join-Path $repoRoot 'bootstrap/target/p22-deps.txt'
    Remove-Item $depsFile -ErrorAction SilentlyContinue
    # Quoted: PowerShell splits an unquoted -Dname=value token at the dot.
    Invoke-Mvnw -q -DskipTests package dependency:list '-DoutputFile=target/p22-deps.txt'
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $depsFile)) { $problems += "mvnw dependency:list exit $LASTEXITCODE or no bootstrap/target/p22-deps.txt" }
    else {
        $deps = Get-Content $depsFile -Raw
        $grpcHits = @([regex]::Matches($deps, 'io\.grpc:([\w.-]+):jar:([^:\s]+)') | ForEach-Object { [pscustomobject]@{ A = $_.Groups[1].Value; V = $_.Groups[2].Value } })
        if ($grpcHits.Count -eq 0) { $problems += 'no io.grpc artifact on the bootstrap classpath' }
        $wrong = @($grpcHits | Where-Object V -ne $grpcBom | ForEach-Object { "$($_.A):$($_.V)" })
        if ($wrong.Count -gt 0) { $problems += "io.grpc not at $grpcBom`: $($wrong -join ', ')" }
        if ($deps -notmatch "com\.google\.protobuf:protobuf-java:jar:$([regex]::Escape($protobuf))\b") { $problems += "protobuf-java is not $protobuf in bootstrap" }
    }
}
Add-Check 'resolved' $problems "bootstrap: io.grpc:* = $grpcBom, protobuf-java = $protobuf"

# --- Reports ---
$reportGroups = @(
    @{ Name = 'grpctests'; Detail = 'tests 1-2: Solve mini feasible, Repair sick 1 change; INVALID_ARGUMENT; loopback only'; Checks = @(
            @{ M = 'bootstrap'; P = '*GrpcProfileTest*.txt' }) },
    @{ Name = 'bfftests'; Detail = 'tests 3-4: mutation solve score, query roster (in-memory); repair; errors; GraphiQL'; Checks = @(
            @{ M = 'bootstrap'; P = '*BffProfileTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged (no gRPC server, no /graphql, no GraphiQL); REST API green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'test 5: domain/application pure; grpc + bff adapters isolated'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'grpc'; P = '*GrpcArchitectureTest*.txt' },
            @{ M = 'bff'; P = '*BffArchitectureTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    Add-Check $group.Name $problems $group.Detail
}

# Static ArchUnit source check: the rules exist (a green report alone cannot show which rules ran).
$problems = @()
foreach ($test in @('domain/src/test/java/dev/rota/domain/ArchitectureTest.java',
        'application/src/test/java/dev/rota/application/ApplicationArchitectureTest.java')) {
    $text = Get-FileText $test
    foreach ($package in @('"io.grpc.."', '"com.google.protobuf.."', '"dev.rota.grpc.."', '"graphql.."', '"org.springframework.graphql.."', '"dev.rota.bff.."')) {
        if (-not $text.Contains($package)) { $problems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
Add-Check 'archrules' $problems 'gRPC, protobuf, GraphQL, grpc and bff module rules present in domain + application'

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P22 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P22 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P22 verify passed.' -ForegroundColor Green
exit 0
