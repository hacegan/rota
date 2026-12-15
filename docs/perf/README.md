# Performance (P27)

`scripts/perf-test.ps1` starts the API (bootstrap jar, profile `resilience`, solver pool of 2 platform
threads, in-memory store) on 127.0.0.1:8080, runs three Gatling simulations (`perf/`), and writes
`target/perf/results.json` (gitignored build output) with p50, p95, throughput, request counts and
the gate result per path. The committed `docs/perf/results.json` is the curated reference copy,
refreshed only by deliberately copying a generated result over it.

| Path | Request | Load | p95 target |
| --- | --- | --- | --- |
| solve | `POST /api/rosters/solve?fixture=mini` | 0.2 new users/s for 60 s | 6000 ms |
| repair | `POST /api/rosters/repair?fixture=sick` | 0.2 new users/s for 60 s | 6000 ms |
| read | `GET /api/rosters/{id}` | 20 new users/s for 30 s | 250 ms |

Targets and load live in `perf/src/test/resources/perf-targets.properties` (one source for the Gatling
assertions and the script's gate). The ceilings above are fixed: `scripts/verify_p27.ps1` fails if a target
is raised above them. A missed target is a finding to fix or record, never a number to loosen.

Why solve/repair targets are seconds, not milliseconds: the solver terminates on "3 s without improvement"
(P04 configuration), so a solve takes about 3 s of CPU by design. The gate catches queueing, pool
saturation and regressions on top of that, not the solver's own budget.

These numbers are from one developer machine, single API instance, no network hop. They are a regression
gate, not a capacity statement.
