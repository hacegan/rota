# Handoff — P26 LLM observability + eval export (company Claude sandbox → local Windows)

Date: 2026-12-11. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was compiled, started, tested, committed or pushed. P25 is DONE. ADR 0014.

## First: verify_p24 review (resolved)

opencode's "nokey" harmonization in verify_p24 was reviewed (QUESTIONS.md P26 R0). The properties part is
correct. The POM pattern had lost P24's "no starters" rule; it is now
`spring-ai-starter-(?!mcp-server-webmvc(?![\w-]))|spring-ai-(<providers>|google)` in verify_p24 AND
verify_p25: exactly one starter (MCP server) allowed, everything else still fails.

## What P26 adds

- **Stack** `platform/compose/llmobs.yml` (`dev-up.ps1 -Stack llmobs`): langfuse-web 127.0.0.1:3400,
  langfuse-worker 127.0.0.1:3030, clickhouse, langfuse-db (postgres 19.0), langfuse-redis (redis 8.12.0),
  one-shot `langfuse-bucket` (creates bucket `langfuse` in the existing MinIO). Images from VERSIONS.md.
  Headless init via LANGFUSE_INIT_* (UNVERIFIED L1). Secrets from .env (new keys in .env.example).
  dev-up refuses llmobs while obs2, quality or a kind cluster runs, and needs MinIO up. dev-down never -v.
- **App, profile llmobs** (use `ai,llmobs`): every AI interaction → `AiTrace` (no text) → `LlmObsTelemetry`
  → OTLP to Langfuse (`/api/public/otel/v1/traces`, Basic auth with the project keys, loopback only).
  Spans: `rota.ai.<kind>` root, `chat <model>` per step, `execute_tool <name>`, `rota.ai.guardrail`
  (stage/result/code). Attributes: prompt hash, model id, mode, steps, decision, citations, latency.
  Never: question, prompt, answer, policy text, tool results, roster content, keys.
- **LangSmith** adapter: off; on only with `rota.llmobs.langsmith.enabled=true` + `LANGSMITH_API_KEY`.
- **REST**: /api/ai/explain and /api/ai/propose-rule return `X-Rota-Trace-Id` (= Langfuse trace id).
- **Eval export**: `scripts/llm-eval-export.ps1 [-TraceId <32 hex>]` → scores `rota.eval.*` on that trace.

## Tests

- `ai` AiTraceTest: traces for accepted, blocked (input), blocked (retrieved policy), failing exporter,
  trace id shape.
- `bootstrap` LlmObsTelemetryTest: in-memory exporter; one trace per request under the request's trace id,
  guardrail spans, allow-listed attribute keys only, no text; LangSmith opt-in; Langfuse loopback + keys.
- DefaultProfileWiringTest: no telemetry beans by default. AiArchitectureTest: no OpenTelemetry in `ai`.

## Local steps

1. Stop obs2 / quality / kind if running. `.env` must have the P26 keys (copy from .env.example, change values).
2. `pwsh -NoProfile -File scripts/verify.ps1 p26` (starts minio, vector, llmobs only if not running,
   stops them again; first run pulls ClickHouse/Langfuse images).
3. Then `verify p08`, `verify p24`, `verify p25`.
4. Failures in Langfuse config / API names: QUESTIONS.md P26 L1-L9, fix in the named file only.
5. On green: STATE → P26 DONE.
