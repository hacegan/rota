# Handoff — P27 gateway, ACL, concurrency, perf, chaos (company Claude sandbox → local Windows)

Date: 2026-12-11. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox; nothing
was compiled, run or committed. UNVERIFIED APIs are listed in `.agent/QUESTIONS.md` (P27 G1-G9).

## What changed

- **A. Gateway** `gateway/` (profile `gateway`, 127.0.0.1:8088, `scripts/run-gateway.ps1`): route `/api/**`
  to the API, Redis fixed-window rate limit (fail-open, D1), 64 KiB body limit (413/411), security
  headers, `X-Correlation-Id`, Resilience4j breaker without retry (503 `upstream_circuit_open`).
- **B. ACL** `acl/`: legacy HRX export (`fixtures/legacy/hr-roster.json`) -> `SchedulingProblem`;
  `AclContractTest`, `AclArchitectureTest`, ADR 0016.
- **C. Concurrency**: `SolverPool` (bounded platform threads, rejects when full, profile `resilience`),
  `RequestContext` (ScopedValue, re-bound on pool and virtual threads), BFF `rosters(ids)` fan-out on
  virtual threads, storage circuit breaker (`postgres` + `resilience`). No preview API, no
  `--enable-preview`. Default profile unchanged.
- **D. Perf** `perf/` (Gatling, not in the reactor), `scripts/perf-test.ps1` -> `docs/perf/results.json`;
  p95 targets solve 6000 / repair 6000 / read 250 ms.
- **E. Chaos** `scripts/chaos-{kafka,postgres,duplicates,retry}.ps1` + tests.
- **F/G.** `docs/HARD-PROBLEMS.md`, ADR 0017, `scripts/verify_p27.ps1` (registered as p27), ROADMAP.

## Rerun (local Windows, after the PR is merged)

```powershell
git switch main
git pull --rebase origin main
pwsh -NoProfile -File scripts/dev-down.ps1 -Stack obs2
pwsh -NoProfile -File scripts/dev-down.ps1 -Stack quality
kind get clusters
pwsh -NoProfile -File scripts/verify.ps1 p27 *> .agent/verify_p27.out.txt; $LASTEXITCODE | Out-File .agent/verify_p27.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p08 *> .agent/verify_p08.out.txt; $LASTEXITCODE | Out-File .agent/verify_p08.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p24 *> .agent/verify_p24.out.txt; $LASTEXITCODE | Out-File .agent/verify_p24.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p25 *> .agent/verify_p25.out.txt; $LASTEXITCODE | Out-File .agent/verify_p25.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p26 *> .agent/verify_p26.out.txt; $LASTEXITCODE | Out-File .agent/verify_p26.exit.txt
```

`kind get clusters` must print nothing (else `scripts/k8s-down.ps1`). Ports 8080 and 8088 must be free.
verify p27 needs Docker and takes long (full test suite, chaos tests, ~3 min of Gatling load).

On all five exit 0: STATE → P27 DONE, commit `chore: local verify P27 [P27]` on a branch
(STATE.md, `docs/perf/results.json`, the verify out/exit files you keep) and merge through a PR.
If p27 fails: send `.agent/verify_p27.out.txt`, plus the failing `*/target/surefire-reports/*.txt`,
`gateway/target/gw-smoke.out.txt` or `docs/perf/results.json` that the FAIL line names.
Never loosen a perf target or a test assertion to pass.
