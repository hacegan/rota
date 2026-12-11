# Handoff — P25 Spring AI layer without an external LLM (company Claude sandbox → local Windows)

Date: 2026-12-11. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was compiled, started, tested, committed or pushed. P24 is DONE. ADR 0013.

## What it does

- **Module `ai`, profile `ai`** (profile group: `ai` also activates `rag`). No external LLM, no key.
  - `rota.ai.mode=cassette` (default): `CassetteChatModel` replays `fixtures/ai/cassettes.json`, keyed by
    the SHA-256 of the canonical prompt (context messages left out). Miss = 503 `ai_cassette_miss`.
  - `rota.ai.mode=mcp-host`: no reasoning in the app; explain / propose answer 409; the MCP host submits
    with `submitExplanation`.
- **Advisor chain**: `AuditAdvisor` → `RetrievalAdvisor` (P24 SearchKnowledge, top 3) → `GuardrailAdvisor`
  (injection in user input and retrieved context, PII redaction).
- **Agent loop** (`AgentLoop`): max 5 steps, wall-clock budget, tools getRoster / getScoreBreakdown /
  searchPolicies only, roster scope enforced ("$rosterId").
- **Structured output**: `ExplanationReport`, `ConstraintProposal` validated against
  `docs/contracts/ai/*.schema.json` (packaged into the ai jar) with json-schema-validator 3.0.9.
- **Guardrails** (`Guardrails`, fail closed): schema, citations must exist in fixtures/policies (document
  and exact quote), no legal advice, no accusations, no injection in output; PII redacted everywhere.
- **Audit**: `AuditLog` appends JSON lines (`rota.ai.audit-log`, default `target/ai-audit.jsonl`), codes
  and ids only.
- **MCP server** (Spring AI starter): `/mcp`, loopback only (`McpLoopbackFilter`), tools getRoster,
  getScoreBreakdown, searchPolicies, submitExplanation. Off in every other profile.
- **REST** (rota.yaml): `POST /api/ai/explain {rosterId, question}`, `POST /api/ai/propose-rule {text}`.
- **Eval**: `fixtures/ai/eval.json` (17 cases: 7 valid, 4 injection-input, 2 injection-policy,
  2 fabricated-citation, 2 forbidden) → `docs/eval/ai-eval.json`; gates in `AiEval` (1.0 / 1.0 / 0.9).

## Tests

| # | Test | Where |
| --- | --- | --- |
| 1 | cassette determinism, miss = error | `ai` CassetteChatModelTest |
| 2 | injection in a policy document fails closed | `ai` GuardrailsTest |
| 3 | fabricated citation rejected | `ai` GuardrailsTest (+ eval f01/f02) |
| 4 | agent loop stops at step and time budgets | `ai` AgentLoopTest |
| 5 | MCP client lists tools, calls getRoster over loopback | `bootstrap` AiApiTest (pgvector, RANDOM_PORT) |
| 6 | propose-rule returns a proposal, changes nothing | `bootstrap` AiApiTest |
| 7 | ArchUnit: domain/application without Spring AI / MCP | domain + application + `ai` AiArchitectureTest |

## Local steps

1. On the PR branch: `git pull --rebase origin main`.
2. `pwsh -NoProfile -File scripts/verify.ps1 p25`, then `verify p08`, `verify p23`, `verify p24`.
3. If an UNVERIFIED API fails (QUESTIONS.md P25 Q1-Q9), fix it in the named class (mechanical).
   A cassette miss prints the real hash: update only that entry's `hash` (Q3).
4. On green: STATE → P25 DONE; commit `docs/eval/ai-eval.json` with the checkpoint.

## Also in this change

- `verify_p23.ps1` now scans the same files with the same pattern as `verify_p24.ps1` "noaccount"
  (`LOCALSTACK_AUTH_TOKEN|ROTA_LOCALSTACK_TESTS|localstack/localstack`, tests + ci.yml).
- ROADMAP: proposed "Scale & performance + release hygiene" renumbered P25 → P29.
