# Handoff — P26 read-back fix (company Claude sandbox → local Windows)

Date: 2026-12-11. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox; nothing
was run or committed. Follows the local BLOCKED diagnosis (STATE.md "P26 BLOCKED after 3 attempts",
attempt 4: ingestion and export proven, read-back 404).

## What changed

- `scripts/verify_p26.ps1` smoke read-back uses only the proven Langfuse v4 reads:
  `GET /api/public/v2/observations?traceId=<id>` (must contain `rota.ai.guardrail`) and
  `GET /api/public/v3/scores?traceId=<id>` (must contain `rota.eval.passed`). Bounded polling kept
  (180 s / 120 s). Same three assertions; items that carry another traceId are ignored (stricter).
- `Get-EnvFileValues`: `.env.example` first, `.env` overlays, but an empty `.env` value does not
  overlay (same as compose `${VAR:-default}`).
- `scripts/llm-eval-export.ps1`: header only (v4 write vs read endpoints). Writes unchanged and proven.
- VERSIONS.md P26 c: c1 active 26.3.62.3 with evidence, c2 history 26.8.61.11 with Code 36 /
  migration 48. ADR 0015 (pin the Langfuse-tested ClickHouse line). ADR 0014 cross-reference.
- QUESTIONS.md: L4 and the four local fixes F1-F4 recorded as resolved.

## Rerun (local Windows, after the PR is merged)

```powershell
git switch main
git pull --rebase origin main
pwsh -NoProfile -File scripts/dev-down.ps1 -Stack obs2
pwsh -NoProfile -File scripts/dev-down.ps1 -Stack quality
kind get clusters
pwsh -NoProfile -File scripts/verify.ps1 p26 *> .agent/verify_p26.out.txt; $LASTEXITCODE | Out-File .agent/verify_p26.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p08 *> .agent/verify_p08.out.txt; $LASTEXITCODE | Out-File .agent/verify_p08.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p24 *> .agent/verify_p24.out.txt; $LASTEXITCODE | Out-File .agent/verify_p24.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p25 *> .agent/verify_p25.out.txt; $LASTEXITCODE | Out-File .agent/verify_p25.exit.txt
```

`kind get clusters` must print nothing (else `scripts/k8s-down.ps1`). No `.env` change is needed: the
smoke falls back per key to `.env.example`, which matches the compose defaults the stacks start with.
The existing `rota-clickhousedata` volume is already on 26.3.62.3 (attempt 4) and is reused.

On all four exit 0: STATE → P26 DONE, then on a branch commit `chore: local verify P26 [P26]`
(STATE.md + the .agent/verify_*.out/exit files you keep) and merge through a PR.
If p26 fails again: send `.agent/verify_p26.out.txt` and `bootstrap/target/llmobs-smoke.out.txt`.
