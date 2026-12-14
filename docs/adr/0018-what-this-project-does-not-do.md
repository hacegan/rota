# ADR 0018: What this project deliberately does not do

- Status: Proposed (P28, code written, not verified yet)
- Date: 2026-12-14
- Context phase: P28
- Related: ADR 0007 (GitOps scope), ADR 0011 (MinIO, no account), ADR 0013 (no external LLM), ADR 0017
  (modular monolith), `docs/HARD-PROBLEMS.md` ("What these do not prove"), `docs/security/THREAT-MODEL.md`.

## Context

A repository that touches this many technologies invites the wrong reading: that it is a production
system, or that every tool is used at production depth. P28 is the page a stranger reads first, so the
gaps have to be as easy to find as the claims. This ADR collects the things Rota does not do on purpose,
with the reason, so nobody has to infer them from what is missing.

## Decision

Rota does not do the following. Each item says why, and what would change the decision.

1. **No split into services.** One API process plus the gateway (ADR 0017). Reason: one team, one
   release train, and the hard parts (repair, explainability, atomic events) do not get easier across a
   network. Changes when a second team or a second runtime profile needs its own release pace.
2. **No live language model.** The AI layer replays recorded answers and guards them (ADR 0013). Reason:
   no key, no account, deterministic tests, and nothing about a roster leaves the machine. Changes when
   there is a reviewed data-processing agreement and an eval set large enough to gate a real model.
3. **No real cloud account.** S3 is MinIO by default and LocalStack in tests (ADR 0010, ADR 0011).
   Reason: anyone can clone and run it without a card. The AWS SDK calls are the real ones, so the code
   path is the same; IAM, KMS and real latency are not exercised.
4. **No real personal data.** Every employee, contract and absence in `fixtures/` is invented. Reason:
   privacy and reproducibility. Consequence: the eval sets and fixtures do not reflect messy real
   rosters.
5. **No authentication or authorization on the API.** Every endpoint is anonymous and bound to
   localhost (threat model A1, ASVS V2/V4 marked GAP). Reason: the project is about scheduling
   correctness, and a half-built login would be worse than an honest gap. This is the first thing to
   build before any shared deployment.
6. **No production deployment.** Kubernetes runs in kind on one laptop; Argo CD syncs from this
   repository; there is no high availability, backup, disaster recovery or on-call (ADR 0007). Reason:
   cost and scope. The manifests, RBAC and mesh policy are real; the operations around them are not.
7. **No large-scale solving claims.** The fixtures have three employees and fourteen seats; the perf
   gate runs on one machine (`docs/perf/README.md`). Reason: correctness and explainability came first.
   Benchmarks at 1k, 10k and 100k shifts are ROADMAP P29.
8. **No real-time incremental solving.** A sick call is repaired as a batch solve with past seats
   pinned and the published roster as a warm start, not as a live `ProblemChange` stream. Reason: a
   batch repair is reproducible and testable. Changes if repairs need sub-second latency on large
   rosters.
9. **No calibrated soft weights.** Fairness, stability and preference weights follow a written order
   (`docs/design/CONSTRAINT-MODEL.md`), but the numbers are placeholders
   (`solver/src/main/java/dev/rota/solver/SoftWeights.java`). Reason: calibration needs real
   preferences from real people. Hard rules do not depend on them.
10. **No manual roster editing, payroll or time tracking.** The UI shows solve, repair and why; it does
    not let a planner drag shifts. Reason: out of scope for the engine.
11. **No stack items used for show.** Every item in `docs/plan/STACK.md` has a real use and a verify in
    `docs/COVERAGE.md`. Mockito and Bean Validation were the last two; they were added in P28 only where
    they are the right tool (mocked ports in use-case and saga orchestration tests; constraints at the REST
    boundary), not spread across every test and class.

## Consequences

- README "Honest limits" links here; `verify p28` checks that this file exists and that every README link
  resolves.
- A reviewer can hold each item against the code: if a later phase builds one of these, this ADR gets a
  superseding entry instead of a quiet edit.
- The list is a scope statement, not a roadmap. Only items 5 and 7 have a planned phase or an explicit
  "first thing to fix".
