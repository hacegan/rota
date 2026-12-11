# ADR 0017: A modular monolith with enforced boundaries, not nine services

- Status: Proposed (P27, code written, not verified yet)
- Date: 2026-12-11
- Context phase: P27
- Related: ADR 0001/0003 (hexagonal layers, ArchUnit), ADR 0002 (outbox), ADR 0009 (gRPC internal, GraphQL
  BFF), ADR 0016 (ACL), `docs/HARD-PROBLEMS.md`, every `*ArchitectureTest.java`.

## Context

Rota has grown to seventeen Maven modules: domain, solver, application, persistence, messaging,
projection, search, jobs, saga, grpc, bff, aws, knowledge, ai, acl, bootstrap, gateway. Several of them
look like natural services: solving, the read side, search, jobs, the saga, the BFF, the AI layer, the
gateway, the knowledge base. Splitting along those lines would give about nine deployables.

The question this ADR answers: why is it still one API process (plus the separate gateway), and what
would change that?

## Decision

1. **One deployable API, many enforced modules.** Each module is a hexagonal adapter or a core layer.
   Boundaries are build-time facts, not diagrams: every module has an ArchUnit test (domain and application
   may not see any adapter, Spring AI, Timefold, AWS, Kafka, the ACL or the gateway; adapters may not see
   each other). A forbidden import fails the build.
2. **Processes only where the runtime differs.** The gateway is a separate process because the edge has a
   different job (rate limit, size limit, headers, breaker) and must survive an API restart. The perf module
   is a separate build. Everything else shares one JVM and one transaction boundary.
3. **Asynchrony where it buys something, inside the monolith.** Outbox + Kafka (P10/P11), the read model
   (P12), jobs (P14) and the saga (P15) already use the same contracts a split would need (events with ids,
   idempotent consumers, compensation). They are proven by tests (HARD-PROBLEMS 4-7), not by a network hop.
4. **Profiles instead of deployments.** Each capability is switched on by a Spring profile; the default
   profile is unchanged phase after phase (DefaultProfileWiringTest).

## Why not nine services (honestly)

- **One team, one release train.** There is no second team whose pace a monolith would block, which is
  the strongest real reason to split.
- **The hard parts are not the boundaries.** Repair quality, explainability, time zones, atomic events
  and idempotency (HARD-PROBLEMS 1-6) are equally hard in a monolith; a split adds network failure modes
  on top of them without solving any.
- **Consistency is cheaper here.** "Roster and event commit together" is one database transaction today.
  Across services it would need a distributed protocol for every write path.
- **Operational cost is real.** Nine deployables would mean nine images, nine health/readiness contracts,
  service-to-service auth, nine sets of dashboards and a mesh doing L7 work. The local stack is already
  heavy (ClickHouse, Kafka, Elasticsearch, ...); a split would make it heavier for no user-visible gain.
- **What we give up:** independent scaling of the solver (CPU) and the read side (I/O), independent
  failure (a solver crash takes the API with it), and independent deploys. The bounded solver pool and the
  storage breaker (P27) contain some of that inside one process; they do not remove it.

## What would trigger a split

Any one of these, measured, not assumed:

1. **Solver CPU starves reads.** p95 of the read path (`docs/perf/results.json`) misses its target while
   solve load is within its target, and a bigger pool or machine does not fix it -> extract the solver
   behind the existing gRPC contract (ADR 0009, `docs/contracts/proto/rota.proto`).
2. **A second team** owns a capability with its own release cadence (most likely the AI layer or search).
3. **A different availability requirement**: e.g. the read side must stay up while solving is down for
   maintenance, and profiles on separate instances of the same jar are not enough.
4. **Data ownership**: a capability needs a store the API must not have credentials for (e.g. HR data
   behind the ACL in another security zone).

When a trigger fires, the module that splits already has its port, its contract and its ArchUnit fence;
the change is deployment and transport, not a redesign.

## Consequences

- Boundary erosion is caught in CI, so the "modular" part stays true without a network to enforce it.
- Claims about scale stay modest: one instance, one machine (docs/perf/README.md).
- This ADR is revisited when a trigger above is measured, or at the latest when a second team joins.
