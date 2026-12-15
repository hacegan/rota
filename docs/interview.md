# Interview guide

Twenty questions a senior interviewer would ask about this repository, with the answers I would give.
Each answer names the file that backs it, so you can check me instead of trusting me. `verify p28` fails if
a path below stops existing.

## 1. Why is this not microservices?

Because nothing in it needs a separate release pace or a separate runtime yet. There is one team and one
release train, and the hard parts (repair quality, explainability, atomic events) are just as hard in a
monolith; a split would add network failures on top. What I did instead is enforce the boundaries a split
would need: every module has an ArchUnit test, and events, idempotent consumers and compensation already
exist. The reasoning and the triggers for a split are in `docs/adr/0017-modular-monolith-enforced-boundaries.md`.

## 2. Why both Kafka and RabbitMQ?

They do different jobs. Kafka carries domain events: a durable, ordered log per roster that several
consumers (read model, search) read at their own pace with their own consumer group, and can replay. RabbitMQ
carries work: a solve or repair job is one message that exactly one worker takes and acknowledges; it is
tried three times and then dead-lettered. Using Kafka for jobs would mean rebuilding per-message acks and a DLQ;
using RabbitMQ for events would lose replay. The job side is `jobs/src/main/java/dev/rota/jobs/JobQueue.java`.

## 3. Why polling first, then CDC?

Polling needs nothing but the database, so the outbox pattern could be proven before Kafka Connect existed:
`select ... for update skip locked`, publish, mark published (`docs/adr/0002-transactional-outbox-polling.md`).
Debezium then reads the same table from the WAL with the same headers, so consumers never noticed the swap
(`docs/adr/0003-debezium-cdc-outbox.md`). Polling is still the default because it has fewer moving parts on a
laptop; `rota.outbox.relay=cdc` switches, and the poller is then built disabled so no row is sent twice.

## 4. Why a HardMediumSoft score instead of HardSoft?

Because coverage is neither legal nor a preference. Hard means law and safety: rest time, weekly hours,
skills, availability. If coverage were hard, the small fixture would be infeasible and the solver would trade
a rest violation for a filled seat; if it were soft, quadratic fairness could outweigh an empty seat on a
large roster. Medium sits between: empty seats always cost more than any soft penalty, and never more than a
broken law. See `docs/adr/0001-coverage-as-medium.md`.

## 5. How is fairness computed?

Per employee, the penalty is the number of night seats (or weekends touched) squared, times 1000, divided by
that person's weekly hour limit. Squaring makes the shape convex, so moving work from a heavy to a light
employee always improves the score; dividing by the hour limit makes it proportional rather than equal.
The constants are in `solver/src/main/java/dev/rota/solver/SoftWeights.java` and the tests that pin the
behaviour (balanced beats skewed, a weekend counts once) are in
`solver/src/test/java/dev/rota/solver/SoftConstraintProviderTest.java`. The weights themselves are not
calibrated, and I say so in the code.

## 6. How do you make a repair "the smallest possible change"?

Three mechanisms. Seats that started before the sick call was reported are pinned and cannot move. The
published roster is the warm start and the stability reference, and every seat that differs from it costs
1000 soft points, far above fairness. And a test checks that a repair never has more changes than a full
re-solve of the same problem. All three are in `solver/src/test/java/dev/rota/solver/SickRepairTest.java`.

## 7. How do you avoid retry storms?

By allowing exactly one layer to retry on any path, and testing it. The gateway has no retry filter, the
mesh is ambient L4 with no waypoint and therefore no L7 retries, and the storage circuit breaker does not
retry; the product of attempts on the HTTP path is 1. A test reads the gateway sources and the deploy YAML and
fails if a retry appears: `gateway/src/test/java/dev/rota/gateway/RetryAmplificationTest.java`. The only
retries left are the saga's asynchronous ones, which are alone on their path.

## 8. What happens when PostgreSQL goes down mid-request?

The storage circuit breaker opens and the API answers 503 with a fixed message, without the driver's text
and without retrying. Nothing half-written is left, because the roster and its event share one transaction.
When the database returns, the breaker half-opens and requests succeed again. The drill is
`bootstrap/src/test/java/dev/rota/bootstrap/ChaosPostgresDownTest.java`, with
`scripts/chaos-postgres.ps1` as the runnable version.

## 9. How do you guarantee an event has exactly one effect?

I do not guarantee exactly-once delivery; delivery is at-least-once. The effect is made idempotent: the
projection inserts the event id into `processed_event` in the same transaction as the read-model change,
so a duplicate is a no-op. The drill delivers the same event 64 times concurrently and checks for one effect:
`bootstrap/src/test/java/dev/rota/bootstrap/ChaosDuplicateDeliveryTest.java`.

## 10. How is concurrency bounded?

Solving is CPU-bound, so it runs on a fixed pool of platform threads with a small queue; when both are
full, the call fails at once with 503 and `Retry-After` instead of piling up threads
(`application/src/main/java/dev/rota/application/SolverPool.java`). I/O fan-out in the BFF runs on virtual
threads, with the request context re-bound through `ScopedValue`. I did not use `StructuredTaskScope`
because it is still a preview API in the JDK I target.

## 11. Why is the AI layer a cassette and not a real model?

Because I wanted the guardrails to be testable and the tests to be deterministic. Answers are recorded by
hand, keyed by a hash of the prompt, and replayed; a prompt with no recording is an explicit error, never an
invention (`ai/src/main/java/dev/rota/ai/CassetteChatModel.java`). Every answer still passes schema
validation, citation checks against real policy text, injection detection and PII redaction. Nothing about a
roster leaves the machine, and nobody needs an API key to run it.

## 12. How do the guardrails fail?

Closed. A prompt injection in user input, retrieved text, tool output or the answer itself; a schema
violation; a citation whose quote is not in the policy corpus; legal advice; an accusation about a person:
each blocks the whole answer with 422 and a rule code. The cases are in
`ai/src/test/java/dev/rota/ai/GuardrailsTest.java`, and an eval set with fixed gates (injection block rate
1.0, schema validity 1.0, citation precision at least 0.9) writes `docs/eval/ai-eval.json`.

## 13. Why gRPC and GraphQL when REST already works?

They answer different callers. REST is the public contract for the UI and scripts. gRPC is internal only,
on loopback, contract-first from `docs/contracts/proto/rota.proto`. GraphQL is a backend-for-frontend that
lets a screen ask for several rosters in one call. All three call the same use cases and only map, so they
reject the same input with the same message (`docs/adr/0009-grpc-internal-graphql-bff-rest-stays.md`).

## 14. What does the anti-corruption layer protect?

The domain model from a legacy HR export with different names, local-time strings and its own absence
codes. The translator turns that export into a scheduling problem and rejects what it cannot map, and an
ArchUnit test makes sure no legacy type leaks past it. Without it, every quirk of the old system would end up
as an `if` in the solver. See `acl/src/main/java/dev/rota/acl/LegacyHrRosterTranslator.java` and
`docs/adr/0016-anti-corruption-layer-legacy-hr.md`.

## 15. Why Istio ambient instead of sidecars?

Because ambient does not change the pods. The workloads keep their non-root, read-only, no-capabilities
security context; there is no injected proxy and no init container that needs `NET_ADMIN`. One ztunnel per
node is also cheaper on a laptop than one Envoy per pod. The trade-off is L4 only, which is also why the mesh
adds no retries. See `docs/adr/0008-istio-ambient-l4-authorization.md`.

## 16. How do you know the performance numbers are real?

`scripts/perf-test.ps1` starts the API, runs three Gatling simulations, parses the report and writes
`target/perf/results.json` with the p95 per path and the target it was held against; the verifier checks
that file was written by that run. The committed `docs/perf/results.json` is a curated reference copy. The targets are ceilings that may not be raised to pass. The honest part: the
numbers come from one machine and one instance, and solve latency is mostly the solver's fixed time limit,
so they are a regression gate, not a capacity claim.

## 17. How would someone tamper with what you ship, and what stops them?

Every action in CI is pinned to a commit SHA recorded in `VERSIONS.md`, so a moved tag cannot change a
build. Release images are signed keyless with cosign from the workflow's OIDC identity and carry the SBOM as
a signed attestation; each GitHub Release also attaches the Java and web SBOMs
(`.github/workflows/release.yml`). gitleaks scans the whole history and Trivy blocks on any critical finding.
What is missing: the cluster does not yet refuse unsigned images; that admission policy is a later phase.

## 18. Where is the authentication?

There is none, and that is the biggest gap. Every endpoint is anonymous; the API, MCP endpoint, gRPC and
brokers bind to localhost, which is acceptable for a laptop demo and for nothing else. The threat model marks
it as a blocker for any shared deployment: `docs/security/THREAT-MODEL.md`. I chose to leave an honest gap
instead of a half-built login.

## 19. How did you keep AI coding agents from faking progress?

By separating who writes from who verifies. The rules are in `AGENTS.md`: no invented versions (every
version is read from a registry and recorded with the command in `VERSIONS.md`), read back every file
written, and a phase is only done when its verifier has run on the local machine with the real output
recorded. The sandbox that writes most of the code cannot run builds or tests at all. Each phase has a
verifier such as `scripts/verify_p27.ps1`, and `scripts/verify-all.ps1` runs them all.

## 20. What would you do differently?

I would build authentication in the first API phase instead of documenting the gap. I would start with
realistic fixture sizes, because three employees hide performance and fairness problems that forty would
show. I would calibrate the soft weights against planner judgements early rather than carry placeholders
(`docs/design/CONSTRAINT-MODEL.md`). And I would add fewer technologies and go deeper on the ones that matter
for rostering; some of the stack is here to show it can be done, and `docs/adr/0018-what-this-project-does-not-do.md`
says where that depth stops.
