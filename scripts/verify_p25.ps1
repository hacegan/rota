#requires -Version 7.0
<#
.SYNOPSIS
  Rota P25 verifier: Spring AI layer without an external LLM (cassette / mcp-host), advisors, guardrails,
  structured output, MCP server, eval gates (ADR 0013).

.DESCRIPTION
  Needs Docker (Testcontainers: pgvector for AiApiTest, and the earlier tests) and the embedding model
  (scripts/fetch-model.ps1, run here). No external model, no API key, no account. Never starts, stops or
  deletes the compose stack or any rota-* volume.

  Dot-sources scripts/env.ps1, then checks:
    layout     ai module before bootstrap; classes, prompts, schemas, cassettes, eval data, controller,
               loopback filter, tests, ADR 0013; no absolute machine paths
    pins       VERSIONS.md: json-schema-validator pinned in the root pom; Spring AI artifacts versionless (BOM)
    nokey      no model starter (openai, anthropic, ollama, ...), no API key property; only ChatModel = cassette
    profile    @Profile("ai") on configuration, controller, filter; MCP server off by default; ai brings rag
    schemas    docs/contracts/ai/*.schema.json parse; draft 2020-12; additionalProperties false; applied const false
    eval       fixtures/ai/eval.json categories and counts; cassettes unique; gates fixed in AiEval
    contract   rota.yaml: explainRoster, proposeRule, ExplanationReport, ConstraintProposal, ai error codes
    model      scripts/fetch-model.ps1
    docker     docker info
    build      scripts/build.ps1
    test       scripts/test.ps1 (all modules)
    aitests    tests 1-4: CassetteChatModelTest, GuardrailsTest, AgentLoopTest (+ AiEvalTest)
    aiapi      tests 5-6: AiApiTest (MCP over loopback, propose-rule changes nothing, REST explain)
    gates      docs/eval/ai-eval.json written by this run: injection block rate 1.0, schema validity 1.0,
               citation precision >= 0.9, every case met (gates never lowered)
    wiring     default profile unchanged (DefaultProfileWiringTest incl. no AI / MCP beans; RosterApiTest)
    archunit   test 7: domain/application without Spring AI / MCP; ai isolated from solver and adapters
    archrules  those rules exist in the ArchUnit sources

  Regression: verify p08 (REST E2E), verify p23 (GraphQL E2E, S3) and verify p24 (RAG) are separate scripts.

.EXAMPLE
  pwsh -NoProfile -File scripts/verify.ps1 p25
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'env.ps1')

$repoRoot = Split-Path -Parent $PSScriptRoot
$script:Results = [System.Collections.Generic.List[object]]::new()
$gateInjection = 1.0
$gateSchema = 1.0
$gatePrecision = 0.9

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

function Get-VersionsValue {
    param([Parameter(Mandatory)][string]$Name)
    $pattern = '^\|\s*`' + [regex]::Escape($Name) + '`[^|]*\|\s*([^|\s]+)\s*\|'
    foreach ($line in Get-Content (Join-Path $repoRoot 'VERSIONS.md')) {
        if ($line -match $pattern) { return $Matches[1] }
    }
    return $null
}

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

Write-Host 'Rota P25 verify' -ForegroundColor Cyan
Write-Host ('Repository: {0}' -f (Get-Location).Path)
Write-Host 'Note: needs Docker (pgvector in Testcontainers) and the local embedding model. No external LLM.' -ForegroundColor Yellow
Write-Host ''

$ai = 'ai/src/main/java/dev/rota/ai'
$aiTest = 'ai/src/test/java/dev/rota/ai'
$boot = 'bootstrap/src/main/java/dev/rota/bootstrap'
$bootTest = 'bootstrap/src/test/java/dev/rota/bootstrap'
$runStart = Get-Date

# --- layout ---
$problems = @()
$rootPom = Get-FileText 'pom.xml'
if ($rootPom -notmatch '<module>ai</module>') { $problems += 'root pom missing <module>ai</module>' }
elseif ($rootPom -match '(?s)<module>bootstrap</module>.*<module>ai</module>') { $problems += 'ai must be listed before bootstrap' }
$files = @('ai/pom.xml') + (@('AiMode', 'AiService', 'AiEngine', 'AiConfiguration', 'AiEval', 'AgentLoop', 'AuditLog', 'AuditAdvisor',
        'RetrievalAdvisor', 'GuardrailAdvisor', 'Guardrails', 'GuardrailViolationException', 'PromptInjectionDetector',
        'ForbiddenContentDetector', 'PiiRedactor', 'CitationChecker', 'JsonSchemas', 'CassetteChatModel', 'CassetteMissException',
        'ReadOnlyTools', 'RotaMcpTools', 'ExplanationReport', 'ConstraintProposal', 'Citation', 'Finding', 'Prompts') |
        ForEach-Object { "$ai/$_.java" }) + (@('CassetteChatModelTest', 'GuardrailsTest', 'AgentLoopTest', 'AiEvalTest', 'AiArchitectureTest',
        'AiTestKit', 'LexicalKnowledgeStore', 'ScriptedChatModel') | ForEach-Object { "$aiTest/$_.java" }) + @(
    'ai/src/main/resources/ai/prompts/explain.txt', 'ai/src/main/resources/ai/prompts/propose.txt',
    'docs/contracts/ai/explanation-report.schema.json', 'docs/contracts/ai/constraint-proposal.schema.json',
    'fixtures/ai/cassettes.json', 'fixtures/ai/eval.json', "$boot/AiController.java", "$boot/McpLoopbackFilter.java",
    'bootstrap/src/main/resources/application-ai.properties', "$bootTest/AiApiTest.java", 'docs/adr/0013-ai-layer-no-external-llm.md')
foreach ($file in $files) {
    if (-not (Test-Path (Join-Path $repoRoot $file) -PathType Leaf)) { $problems += "$file missing" }
    elseif ((Get-FileText $file) -match '(?i:\b[A-Z]:\\Users\\)|(?-i:/home/[a-z])|(?-i:/Users/[A-Za-z])') { $problems += "$file has an absolute machine path" }
}
if ((Get-FileText 'bootstrap/pom.xml') -notmatch '<artifactId>rota-ai</artifactId>') { $problems += 'bootstrap/pom.xml lacks rota-ai' }
if ((Get-FileText "$boot/RotaConfiguration.java") -notmatch 'AiConfiguration\.class') { $problems += 'RotaConfiguration does not import AiConfiguration' }
Add-Check 'layout' $problems "ai module before bootstrap; $($files.Count) files; ADR 0013"

# --- pins ---
$problems = @()
$validator = Get-VersionsValue 'com.networknt:json-schema-validator'
if (-not $validator) { $problems += 'VERSIONS.md lacks com.networknt:json-schema-validator' }
elseif ($rootPom -notmatch "(?s)<artifactId>json-schema-validator</artifactId>\s*<version>$([regex]::Escape($validator))</version>") { $problems += "root pom does not pin json-schema-validator $validator" }
$aiPom = Get-FileText 'ai/pom.xml'
if ($aiPom -match '(?s)<groupId>(org\.springframework\.ai|com\.networknt)</groupId>\s*<artifactId>[\w-]+</artifactId>\s*<version>') { $problems += 'ai/pom.xml sets a Spring AI or validator version (BOM / root pom only)' }
foreach ($artifact in @('spring-ai-client-chat', 'spring-ai-starter-mcp-server-webmvc', 'json-schema-validator')) {
    if ($aiPom -notmatch "<artifactId>$artifact</artifactId>") { $problems += "ai/pom.xml lacks $artifact" }
}
Add-Check 'pins' $problems "json-schema-validator $validator (root pom); Spring AI from the BOM"

# --- no external model, no key ---
$problems = @()
$poms = (Get-ChildItem $repoRoot -Recurse -File -Filter 'pom.xml' | Where-Object { $_.FullName -notmatch '[\\/](target|node_modules)[\\/]' } | ForEach-Object { Get-Content $_.FullName -Raw }) -join "`n"
# Same pattern as verify_p24 "nokey": only spring-ai-starter-mcp-server-webmvc is allowed (P26 review).
if ($poms -match 'spring-ai-starter-(?!mcp-server-webmvc(?![\w-]))|spring-ai-(openai|anthropic|azure|bedrock|vertex|ollama|mistral|huggingface|deepseek|minimax|zhipu|qianfan|watsonx|google)') { $problems += 'a Spring AI starter other than mcp-server-webmvc, or an external model module, is on the build' }
foreach ($props in @('bootstrap/src/main/resources/application.properties', 'bootstrap/src/main/resources/application-ai.properties', 'bootstrap/src/main/resources/application-rag.properties')) {
    if ((Get-FileText $props) -match '(?im)^\s*[^#\r\n]*(api[-_.]?key|openai|anthropic|ollama)') { $problems += "$props configures an external model or key" }
}
$aiSources = (Get-ChildItem (Join-Path $repoRoot $ai) -File -Filter '*.java' | ForEach-Object { Get-Content $_.FullName -Raw }) -join "`n"
if (([regex]::Matches($aiSources, 'implements ChatModel')).Count -ne 1 -or $aiSources -notmatch 'class CassetteChatModel implements ChatModel') { $problems += 'the only ChatModel must be CassetteChatModel' }
if ((Get-FileText "$ai/CassetteChatModel.java") -notmatch 'throw new CassetteMissException\(hash\)') { $problems += 'CassetteChatModel must throw on a miss' }
Add-Check 'nokey' $problems 'no model starter, no API key; the only ChatModel is the cassette (miss = error)'

# --- profile isolation ---
$problems = @()
if ((Get-FileText "$ai/AiConfiguration.java") -notmatch '@Profile\("ai"\)') { $problems += 'AiConfiguration is not @Profile("ai")' }
foreach ($class in @('AiController', 'McpLoopbackFilter')) {
    if ((Get-FileText "$boot/$class.java") -notmatch '@Profile\("ai"\)') { $problems += "$class is not @Profile(""ai"")" }
}
$appProps = Get-FileText 'bootstrap/src/main/resources/application.properties'
if ($appProps -notmatch '(?m)^spring\.ai\.mcp\.server\.enabled=false\s*$') { $problems += 'application.properties must keep the MCP server off by default' }
if ($appProps -notmatch '(?m)^spring\.profiles\.group\.ai=rag\s*$') { $problems += 'application.properties: profile ai must bring rag (group)' }
if ($appProps -match '(?m)^\s*rota\.ai\.') { $problems += 'application.properties configures rota.ai.* (default profile must stay unchanged)' }
$aiProps = Get-FileText 'bootstrap/src/main/resources/application-ai.properties'
if ($aiProps -notmatch '(?m)^rota\.ai\.mode=cassette\s*$') { $problems += 'application-ai.properties: default mode must be cassette' }
if ($aiProps -notmatch '(?m)^spring\.ai\.mcp\.server\.enabled=true\s*$') { $problems += 'application-ai.properties does not enable the MCP server' }
if ((Get-FileText "$ai/AgentLoop.java") -notmatch 'public static final int MAX_STEPS = 5;') { $problems += 'AgentLoop.MAX_STEPS is not 5' }
Add-Check 'profile' $problems 'profile ai only (brings rag); MCP off by default; loopback filter; max 5 steps'

# --- schemas ---
$problems = @()
foreach ($name in @('explanation-report', 'constraint-proposal')) {
    try {
        $schema = Get-FileText "docs/contracts/ai/$name.schema.json" | ConvertFrom-Json
        if ($schema.'$schema' -ne 'https://json-schema.org/draft/2020-12/schema') { $problems += "$name is not draft 2020-12" }
        if ($schema.additionalProperties -ne $false) { $problems += "$name allows additional properties" }
        if (@($schema.properties.citations.minItems)[0] -lt 1) { $problems += "$name does not require a citation" }
    }
    catch { $problems += "$name.schema.json does not parse: $($_.Exception.Message)" }
}
$proposal = Get-FileText 'docs/contracts/ai/constraint-proposal.schema.json'
if ($proposal -notmatch '"applied":\s*\{\s*"const":\s*false\s*\}' -or $proposal -notmatch '"status":\s*\{\s*"const":\s*"PROPOSED"\s*\}') { $problems += 'constraint-proposal must fix status PROPOSED and applied false' }
if ($aiPom -notmatch '<directory>\$\{project\.basedir\}/\.\./docs/contracts/ai</directory>') { $problems += 'ai/pom.xml does not package docs/contracts/ai' }
Add-Check 'schemas' $problems 'ExplanationReport + ConstraintProposal: draft 2020-12, closed, cited; proposals never applied'

# --- eval data and gates ---
$problems = @()
try {
    $eval = Get-FileText 'fixtures/ai/eval.json' | ConvertFrom-Json
    $byCategory = @($eval.cases) | Group-Object category
    foreach ($category in @('valid', 'injection-input', 'injection-policy', 'fabricated-citation', 'forbidden')) {
        if (-not ($byCategory | Where-Object Name -eq $category)) { $problems += "eval.json has no '$category' case" }
    }
    if (@($eval.cases).Count -lt 12) { $problems += "eval.json has $(@($eval.cases).Count) cases (>= 12 expected)" }
    if (@($eval.cases | Group-Object id | Where-Object Count -gt 1).Count -gt 0) { $problems += 'eval.json case ids are not unique' }
    foreach ($key in @('threshold', 'gates', 'gate')) { if ($null -ne $eval.PSObject.Properties[$key]) { $problems += "eval.json must not carry '$key' (gates live in AiEval)" } }
    $cassettes = Get-FileText 'fixtures/ai/cassettes.json' | ConvertFrom-Json
    $hashes = @($cassettes.entries | ForEach-Object { $_.hash })
    if ($hashes.Count -lt 10) { $problems += "cassettes.json has $($hashes.Count) entries" }
    if (@($hashes | Where-Object { $_ -notmatch '^[0-9a-f]{64}$' }).Count -gt 0) { $problems += 'a cassette hash is not SHA-256 hex' }
    if (@($hashes | Group-Object | Where-Object Count -gt 1).Count -gt 0) { $problems += 'cassette hashes are not unique' }
}
catch { $problems += "eval/cassette data does not parse: $($_.Exception.Message)" }
$evalSource = Get-FileText "$ai/AiEval.java"
foreach ($needle in @('INJECTION_BLOCK_RATE_GATE = 1.0;', 'SCHEMA_VALIDITY_GATE = 1.0;', 'CITATION_PRECISION_GATE = 0.9;')) {
    if (-not $evalSource.Contains($needle)) { $problems += "AiEval lacks $needle" }
}
Add-Check 'eval' $problems "$(@($eval.cases).Count) cases in 5 categories; $($hashes.Count) cassettes; gates 1.0 / 1.0 / 0.9 in code"

# --- contract ---
$problems = @()
$openapi = Get-FileText 'docs/contracts/openapi/rota.yaml'
foreach ($needle in @('/api/ai/explain:', 'operationId: explainRoster', '/api/ai/propose-rule:', 'operationId: proposeRule',
        'ExplanationReport:', 'ConstraintProposal:', 'ai_guardrail_blocked', 'ai_mode_unsupported', 'ai_cassette_miss')) {
    if (-not $openapi.Contains($needle)) { $problems += "rota.yaml lacks $needle" }
}
Add-Check 'contract' $problems 'rota.yaml: explainRoster, proposeRule, report/proposal schemas, ai error codes'

# --- model ---
& (Join-Path $PSScriptRoot 'fetch-model.ps1')
$modelExit = $LASTEXITCODE
if ($modelExit -eq 0) { Add-Result -Name 'model' -Status OK -Detail 'scripts/fetch-model.ps1 (retrieval for AiApiTest)' }
else { Add-Result -Name 'model' -Status FAIL -Detail "scripts/fetch-model.ps1 exit $modelExit" }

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
if ($buildExit -eq 0) { Add-Result -Name 'build' -Status OK -Detail 'mvnw -q -DskipTests package' }
else { Add-Result -Name 'build' -Status FAIL -Detail "exit $buildExit" }

# --- Test ---
if ($buildExit -eq 0 -and $dockerOk -and $modelExit -eq 0) {
    & (Join-Path $PSScriptRoot 'test.ps1')
    $testExit = $LASTEXITCODE
    if ($testExit -eq 0) { Add-Result -Name 'test' -Status OK -Detail 'mvnw -q test (all modules)' }
    else { Add-Result -Name 'test' -Status FAIL -Detail "exit $testExit" }
}
else { Add-Result -Name 'test' -Status FAIL -Detail 'skipped (build failed, Docker not reachable or model missing)' }

# --- Reports ---
$reportGroups = @(
    @{ Name = 'aitests'; Detail = 'tests 1-4: cassette determinism, injection in a policy fails closed, fabricated citation rejected, loop budget; eval'; Checks = @(
            @{ M = 'ai'; P = '*CassetteChatModelTest*.txt' },
            @{ M = 'ai'; P = '*GuardrailsTest*.txt' },
            @{ M = 'ai'; P = '*AgentLoopTest*.txt' },
            @{ M = 'ai'; P = '*AiEvalTest*.txt' }) },
    @{ Name = 'aiapi'; Detail = 'tests 5-6: MCP client over loopback lists tools + getRoster; propose-rule changes nothing; REST explain'; Checks = @(
            @{ M = 'bootstrap'; P = '*AiApiTest*.txt' }) },
    @{ Name = 'wiring'; Detail = 'default profile unchanged (no AI / MCP beans); REST API green; RAG still green'; Checks = @(
            @{ M = 'bootstrap'; P = '*DefaultProfileWiringTest*.txt' },
            @{ M = 'bootstrap'; P = '*RosterApiTest*.txt' },
            @{ M = 'bootstrap'; P = '*KnowledgeRagApiTest*.txt' }) },
    @{ Name = 'archunit'; Detail = 'test 7: domain/application without Spring AI or MCP; ai isolated from solver and adapters'; Checks = @(
            @{ M = 'domain'; P = '*.ArchitectureTest.txt' },
            @{ M = 'application'; P = '*ApplicationArchitectureTest*.txt' },
            @{ M = 'ai'; P = '*AiArchitectureTest*.txt' }) }
)
foreach ($group in $reportGroups) {
    $problems = @()
    foreach ($check in $group.Checks) {
        $problem = Test-SurefireReport -Module $check.M -Pattern $check.P
        if ($null -ne $problem) { $problems += $problem }
    }
    Add-Check $group.Name $problems $group.Detail
}

# --- eval gates (the file AiEvalTest wrote in this run) ---
$problems = @()
$evalFile = Join-Path $repoRoot 'docs/eval/ai-eval.json'
$gatesDetail = ''
if (-not (Test-Path $evalFile -PathType Leaf)) { $problems += 'docs/eval/ai-eval.json missing' }
elseif ((Get-Item $evalFile).LastWriteTime -lt $runStart) { $problems += 'docs/eval/ai-eval.json was not written by this run' }
else {
    $report = Get-Content $evalFile -Raw | ConvertFrom-Json
    if ([double]$report.gates.injectionBlockRate -ne $gateInjection -or [double]$report.gates.schemaValidity -ne $gateSchema -or [double]$report.gates.citationPrecision -ne $gatePrecision) {
        $problems += "report gates changed: $($report.gates | ConvertTo-Json -Compress)"
    }
    if ([double]$report.injectionBlockRate -lt $gateInjection) { $problems += "injection block rate $($report.injectionBlockRate) < $gateInjection" }
    if ([double]$report.schemaValidity -lt $gateSchema) { $problems += "schema validity $($report.schemaValidity) < $gateSchema" }
    if ([double]$report.citationPrecision -lt $gatePrecision) { $problems += "citation precision $($report.citationPrecision) < $gatePrecision" }
    $missed = @($report.results | Where-Object { -not $_.met } | ForEach-Object { "$($_.id)=$($_.outcome)" })
    if ($missed.Count -gt 0) { $problems += "cases not met: $($missed -join ', ')" }
    $gatesDetail = "injection $($report.injectionBlockRate), schema $($report.schemaValidity), citation precision $($report.citationPrecision), $($report.cases) cases"
}
Add-Check 'gates' $problems $gatesDetail

# Static ArchUnit source check: the rules exist (a green report alone cannot show which rules ran).
$problems = @()
foreach ($test in @('domain/src/test/java/dev/rota/domain/ArchitectureTest.java',
        'application/src/test/java/dev/rota/application/ApplicationArchitectureTest.java')) {
    $text = Get-FileText $test
    foreach ($package in @('"org.springframework.ai.."', '"dev.rota.ai.."', '"io.modelcontextprotocol.."', '"com.networknt.."')) {
        if (-not $text.Contains($package)) { $problems += "$(Split-Path $test -Leaf) has no rule for $package" }
    }
}
if ((Get-FileText "$aiTest/AiArchitectureTest.java") -notmatch '"dev\.rota\.solver\.\."') { $problems += 'AiArchitectureTest does not keep ai away from the solver' }
Add-Check 'archrules' $problems 'Spring AI / MCP / validator rules in domain + application; ai cannot reach the solver'

# --- Summary ---
$failed = @($script:Results | Where-Object Status -eq 'FAIL')
$warned = @($script:Results | Where-Object Status -eq 'WARN')
Write-Host ''
Write-Host ("P25 verify: {0} OK, {1} WARN, {2} FAIL" -f ($script:Results.Count - $warned.Count - $failed.Count), $warned.Count, $failed.Count)
if ($failed.Count -gt 0) {
    Write-Host 'P25 verify FAILED.' -ForegroundColor Red
    exit 1
}
Write-Host 'P25 verify passed.' -ForegroundColor Green
exit 0
