# ADR 0014: LLM observability with a self-hosted Langfuse; LangSmith opt-in only; what is never exported

- Status: Proposed (P26, code written, not verified yet)
- Date: 2026-12-11
- Context phase: P26
- Related: ADR 0013 (AI layer, cassette / mcp-host, guardrails, audit log), ADR 0004 (P17 obs2),
  ADR 0011 (MinIO), ADR 0015 (ClickHouse pin follows Langfuse), `VERSIONS.md` P26 (langfuse /
  langfuse-worker 4.97.0, clickhouse-server 26.3.62.3; 26.8.61.11 superseded), `platform/compose/llmobs.yml`,
  profile `llmobs`, `scripts/llm-eval-export.ps1`.

## Context

P25 added an AI layer whose every decision goes to an append-only audit log. That log answers "what was
decided"; it does not answer "where did the time go, which step blocked, how do the eval gates trend".
LLM tooling usually answers that with a hosted tracing product, which needs an account, a key, and sends
data out. The project rules stay: no account, no paid service, nothing personal leaves the machine,
default profile unchanged.

## Decision

1. **Self-hosted Langfuse** (`platform/compose/llmobs.yml`): langfuse-web (127.0.0.1:3400),
   langfuse-worker, ClickHouse, its own PostgreSQL and Redis; blobs in the existing MinIO (ADR 0011)
   reached through `host.docker.internal` + host-gateway. Headless init (`LANGFUSE_INIT_*`) creates the
   org, project, keys and one user, so no signup page is ever used. All secrets from `.env`.
   `dev-up.ps1 -Stack llmobs` refuses to start next to obs2, quality or a kind cluster (memory; SonarQube
   also owns 127.0.0.1:9000, the MinIO port) and needs MinIO running. `dev-down.ps1` never removes volumes.
2. **Profile `llmobs` only** (with `ai`: `ai,llmobs`). The AI layer records each interaction in an
   `AiTrace` and hands it to the `AiTelemetry` port; the OpenTelemetry adapter (`LlmObsTelemetry`) lives in
   bootstrap. It uses its **own** tracer provider, so only these curated spans are exported (never the
   application's HTTP spans), and the OTel trace id equals the interaction id returned as
   `X-Rota-Trace-Id`. The Langfuse endpoint must be a loopback address. Export is best-effort and never
   changes an answer; the audit log stays the record of truth.
3. **GenAI semantic conventions**: a root span per interaction (`rota.ai.<kind>`, `gen_ai.operation.name`
   invoke_agent / chat), a `chat <model>` span per model call, `execute_tool <name>` per tool call, a
   `rota.ai.guardrail` span per guardrail evaluation (stage input/output, PASS/FAIL, rule code).
4. **Eval export**: `scripts/llm-eval-export.ps1` pushes `docs/eval/ai-eval.json` as Langfuse scores
   (gate metrics, overall pass, one per case) linked to a trace: the given one (for example a smoke-test
   request) or an eval trace derived from the file's hash.
5. **LangSmith adapter, disabled by default**. It is added only with `rota.llmobs.langsmith.enabled=true`
   AND `LANGSMITH_API_KEY`; enabled without a key fails startup. It exports exactly the same curated spans.

## What is exported

Interaction kind, mode (cassette | mcp-host), model id, roster id, step count, tool names, prompt hashes
(the cassette key: a SHA-256, not the prompt), guardrail stage / result / rule code, final decision and
reason code, citation count, timings and latency. Eval metrics and per-case pass/fail.

## What is deliberately never exported

The question, the prompt, the model answer, retrieved policy text, tool results, roster contents,
employee data, PII of any kind (even redacted), API keys and passwords. No `gen_ai` input/output message
attributes are written; a test keeps the attribute keys on an allow-list and checks that no text leaks.
Hashes are enough to join a span to the audit log and to the cassette entry.

## Why LangSmith is opt-in only

LangSmith is a hosted service: it needs an account and a key, and anything sent leaves the machine and
the organization's control. Making it default would break the "no account" rule and turn every developer
run into a data export decision nobody made. Keeping the adapter means a team that already uses
LangSmith can switch it on deliberately, per environment, with its own key, and receives no more than
Langfuse does.

## Consequences

- Langfuse + ClickHouse need several GB of RAM; hence the refusal next to other heavy stacks.
- Langfuse 4.x configuration names come from the v3 self-hosting docs and are UNVERIFIED until the first
  local run (QUESTIONS.md P26).
- The REST AI endpoints gain an `X-Rota-Trace-Id` header in every profile (harmless without llmobs).
- Langfuse v4 runs in events_only mode: data is written with POST /api/public/scores, POST
  /api/public/ingestion and OTLP, but read back only through GET /api/public/v2/observations and
  GET /api/public/v3/scores (the legacy trace / observation / score reads answer 404). Tooling in this
  repository uses only those v4 reads (verify_p26).
