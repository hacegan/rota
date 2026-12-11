# ADR 0013: Spring AI layer without an external LLM; cassette vs mcp-host; guardrails fail closed

- Status: Proposed (P25, code written, not verified yet)
- Date: 2026-12-11
- Context phase: P25
- Related: ADR 0012 (local embeddings, pgvector), `VERSIONS.md` P25 (`json-schema-validator` 3.0.9,
  `spring-ai-client-chat` / `spring-ai-starter-mcp-server-webmvc` 2.1.0 via the Spring AI BOM),
  module `ai`, `docs/contracts/ai/*.schema.json`, `fixtures/ai/`, `docs/eval/ai-eval.json`.

## Context

Planners want two things in words: why a roster looks the way it does ("why is this seat empty?"), and a
way to describe a new rule without writing code. Both are language tasks. The project rules stay:
no paid service, no account, no API key, reproducible from a clean clone, default profile unchanged,
domain and application free of frameworks.

A language model answering about people's shifts also carries risks: invented policies, made-up quotes,
instructions smuggled in through a question or a policy document, legal-sounding advice, blame on
named employees, and personal data leaking into prompts or answers.

## Decision

1. **No external LLM in the app.** Spring AI's `ChatClient` and advisor chain are used, but the only
   `ChatModel` is in-process. Property `rota.ai.mode` picks one of two modes:
   - **cassette** (default): `CassetteChatModel` replays answers recorded in `fixtures/ai/cassettes.json`,
     keyed by the SHA-256 of the canonical prompt. Context messages (retrieved policies, tool results,
     roster scope) are left out of the key, so a recording does not depend on vector scores or generated
     ids. A miss is an explicit error (`ai_cassette_miss`, with the hash to record); nothing is invented.
     Recordings are written by hand and reviewed like code.
   - **mcp-host**: the app does not reason at all. An MCP host (an assistant the user runs and pays for
     themselves) reads the read-only tools over MCP and sends its answer to `submitExplanation`. The app
     only validates and audits. REST explain / propose answer 409 `ai_mode_unsupported`.
2. **Advisor chain** (outermost first): audit → retrieval over the P24 knowledge store → guardrail. The
   agent loop around it is iterative and bounded: at most 5 steps (`AgentLoop.MAX_STEPS`), a wall-clock
   budget (`rota.ai.time-budget`), and a read-only tool allow-list (getRoster, getScoreBreakdown,
   searchPolicies) scoped to the roster of the request.
3. **Structured output**: `ExplanationReport` and `ConstraintProposal`, validated against the JSON schemas
   in `docs/contracts/ai/` (packaged into the jar) with the pinned networknt validator. A proposal always
   has `status: PROPOSED`, `applied: false`; the `ai` module cannot reach the solver (ArchUnit), so no
   code path exists that could apply it.
4. **Guardrails fail closed**: prompt injection in user input, retrieved policy text, tool results or
   answer text; schema-invalid output; a citation whose document or exact quote is not in
   `fixtures/policies`; legal advice; accusatory claims about people. Each blocks the whole answer with
   422 `ai_guardrail_blocked` and the rule code only. PII (e-mail, phone / national-id numbers, IBAN) is
   redacted from prompts, tool results and answers. MCP submissions pass the same rules.
5. **Audit**: every decision (model call, tool call, accepted / blocked / rejected / refused / error) is
   appended to a JSON-lines log with rule codes, ids and hashes, never prompt text. A failed audit write
   fails the request.
6. **Eval with fixed gates** (`AiEval`): injection block rate 1.0, schema validity 1.0, citation
   precision >= 0.9 over returned answers, and every case must end as its category expects. The gates
   are code constants, not eval data, and are never lowered to pass.
7. **MCP server**: Spring AI's MCP server starter, enabled only under profile `ai`
   (`spring.ai.mcp.server.enabled=false` by default), served at `/mcp` to loopback clients only
   (`McpLoopbackFilter`, 403 otherwise).

## Why fail closed

A partial or "best effort" answer looks as trustworthy as a correct one. A planner cannot tell a quote
that exists from one that was invented, or notice that a policy chunk carried instructions. Refusing is
cheap (the planner reads the policy or asks again); a wrong answer about pay, rest or a named colleague
is not. So any doubt ends the request, the reason code is shown, and the decision is logged.

## Consequences

- Works offline and in CI with no secret. The cassette is deterministic: same input, same output hash.
- Only recorded questions get an answer in cassette mode; anything else is a visible miss. This is a
  demonstration and test harness, not open-ended chat. Open-ended use is mode mcp-host, with the user's
  own assistant outside the app.
- Phrase-list detectors (injection, forbidden content) are simple and err towards refusing; the eval
  file is where new attack phrasings are added first.
- Per-constraint score totals are not stored with a roster today; getScoreBreakdown reports the level
  totals and the FR8 reasons per empty seat.

## Alternatives rejected

- **Hosted LLM API (OpenAI, Anthropic, ...):** needs a key, an account and sends roster data out.
- **Local LLM runtime (Ollama, llama.cpp):** large downloads, slow CI, non-deterministic output that
  cannot be gated reliably.
- **Best-effort guardrails (warn, but return the answer):** see "Why fail closed".
