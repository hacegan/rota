# Hard problems this repository actually solves

The spine of the project. Ten problems that are hard in real rostering systems, each with one sentence on
what is solved and the test or script that proves it. No claim without a path: if a file below is renamed
or deleted, `scripts/verify_p27.ps1` fails.

| # | Problem | What is solved | Proof |
| --- | --- | --- | --- |
| 1 | Repair without chaos | A sick call reassigns only the affected seats, keeps every other published assignment and never moves past seats. | `solver/src/test/java/dev/rota/solver/SickRepairTest.java` |
| 2 | Explainable infeasibility | When a seat cannot be filled, the roster stays hard-feasible and every empty seat lists, per employee, the hard rule that blocks them. | `solver/src/test/java/dev/rota/solver/TightFixtureSolveTest.java` |
| 3 | Time in the site's zone | Night shifts across midnight and weekend keys by ISO week are computed in the site zone, not in UTC or server time. | `solver/src/test/java/dev/rota/solver/PlanningMapperCalendarTest.java` |
| 4 | State change and event atomically | A roster and its event are written in one transaction (outbox); a failure after the roster write rolls both back. | `persistence/src/test/java/dev/rota/persistence/OutboxTransactionTest.java` |
| 5 | Broker death without data loss | With Kafka frozen mid-flow the roster is saved, its event waits unpublished, and is published once the broker returns. | `bootstrap/src/test/java/dev/rota/bootstrap/ChaosKafkaDownTest.java`, `scripts/chaos-kafka.ps1` |
| 6 | Exactly one effect under redelivery | The same event delivered 64 times at once changes the read model exactly once. | `bootstrap/src/test/java/dev/rota/bootstrap/ChaosDuplicateDeliveryTest.java`, `scripts/chaos-duplicates.ps1` |
| 7 | Failure containment without retry storms | A database outage opens a breaker and fails fast with a clean 503; the gateway makes one upstream attempt per request and the mesh adds none (amplification factor 1); the saga compensates a failed publish. | `bootstrap/src/test/java/dev/rota/bootstrap/ChaosPostgresDownTest.java`, `gateway/src/test/java/dev/rota/gateway/RetryAmplificationTest.java`, `gateway/src/test/java/dev/rota/gateway/GatewayBreakerTest.java`, `bootstrap/src/test/java/dev/rota/bootstrap/SagaApiTest.java` |
| 8 | Bounded concurrency | CPU-bound solving runs on a fixed platform-thread pool that rejects instead of queueing forever; I/O fan-out runs on virtual threads with the request context re-bound and no thread growth. | `application/src/test/java/dev/rota/application/SolverPoolTest.java`, `bff/src/test/java/dev/rota/bff/RosterFanOutTest.java` |
| 9 | Language features that fail closed | AI answers without an external model are deterministic, cite only real policy text, block prompt injection, and must pass fixed eval gates. | `ai/src/test/java/dev/rota/ai/GuardrailsTest.java`, `ai/src/test/java/dev/rota/ai/AiEvalTest.java` |
| 10 | Boundaries that are enforced, not drawn | Every module's dependencies are checked by ArchUnit, and a legacy HR export is translated by an anti-corruption layer whose model cannot leak inward. | `domain/src/test/java/dev/rota/domain/ArchitectureTest.java`, `acl/src/test/java/dev/rota/acl/AclContractTest.java`, `acl/src/test/java/dev/rota/acl/AclArchitectureTest.java` |

## What these do not prove

- Numbers in `docs/perf/results.json` come from one machine and one API instance; they are a regression
  gate (`scripts/perf-test.ps1`), not a capacity claim.
- Chaos drills run against throwaway containers on one host. Network partitions between hosts, clock skew
  and disk failure are not exercised.
- The AI layer has no external model by design (ADR 0013); its quality is bounded by the recorded cassettes
  and the eval set.
