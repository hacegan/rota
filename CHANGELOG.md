# Changelog

All notable changes to Rota. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and versions follow [Semantic Versioning](https://semver.org/). The `release` workflow publishes the
section of the tag being released as the GitHub Release notes.

## [1.0.0] - 2026-12-15

First release. Everything below was built phase by phase (`docs/plan/ROADMAP.md`), and each phase has a
verifier in `scripts/verify_pNN.ps1`; `scripts/verify-all.ps1` runs them all.

### Scheduling engine

- Domain model for employees, shifts, availability and sick calls, with no framework dependency (P01, P03).
- Timefold solver with a HardMediumSoft score: legal rules hard, coverage medium, preferences, fairness,
  stability and contract hours soft (P03, P04; ADR 0001).
- Capacity-weighted quadratic fairness for nights and weekends (P04).
- Sick-call repair: past seats pinned, published roster as warm start, change list, never more changes
  than a full re-solve (P05).
- Unassigned seats explained per employee and per blocking rule.
- Use-case and saga orchestration tests with Mockito-mocked ports: call order, exact arguments and every
  failure path, including which compensations run (P28).

### API and UI

- REST API v1 with an OpenAPI contract (P06); Next.js demo UI with the week grid, score, unassigned seats
  and the repair diff (P07); Playwright end-to-end smoke against the real API (P08).
- Internal gRPC on loopback and a GraphQL backend-for-frontend, both over the same use cases (P22).
- API gateway with Redis rate limit, size limit, security headers, correlation id and a breaker without
  retry (P27).
- Anti-corruption layer for a legacy HR roster export (P27).
- Bean Validation on REST query parameters, path ids and AI request bodies: one 400 `invalid_parameter`
  body, checked before any use case or the solver runs; constraints mirrored in the OpenAPI contract (P28).

### Data and events

- PostgreSQL persistence with Flyway migrations (P09).
- Transactional outbox with a polling relay to Kafka (P10) and Debezium CDC as an alternative relay (P11).
- CQRS read model with an idempotent consumer and Redis cache-aside (P12); Elasticsearch search
  projection (P13).
- Background jobs on RabbitMQ with MongoDB dossiers and a dead-letter queue (P14).
- Publish-repair saga with persisted steps, compensation and Resilience4j guards (P15).
- S3 artifact export: LocalStack in tests, MinIO by default (P23, P24).

### AI

- Retrieval over policy documents with local ONNX embeddings and pgvector, recall gate (P24).
- Spring AI layer without an external model: recorded answers, structured output, guardrails that fail
  closed, MCP server on loopback, eval gates (P25).
- LLM observability to a self-hosted Langfuse; LangSmith adapter off by default (P26).

### Operations

- Observability as code: Prometheus, Grafana, Loki, Tempo, SLOs (P16); one OpenTelemetry Collector with a
  second backend per signal: Mimir, Jaeger, ELK (P17).
- Security and quality gates: gitleaks, Trivy, CycloneDX SBOMs, SonarQube gate, ZAP baseline, ASVS
  self-assessment and threat model (P18).
- CI on GitHub Actions with SHA-pinned actions; signed release images with an SBOM attestation (P19).
- Kubernetes in kind with Helm, Argo CD GitOps and least-privilege RBAC (P20); Istio ambient with mTLS and
  L4 authorization (P21).
- Bounded solver pool, virtual-thread fan-out, ScopedValue request context, storage circuit breaker,
  Gatling performance gate and four chaos drills (P27).

### Documentation

- README, coverage map, interview guide, architecture diagrams, reproducible demo GIF, this changelog,
  `scripts/verify-all.ps1` and ADR 0018 on what the project does not do (P28).
- GitHub Releases carry notes from this file and both SBOMs (P28).

### Known limits

- No authentication on the API; localhost only (`docs/security/THREAT-MODEL.md`).
- Small synthetic fixtures; performance numbers come from one machine.
- See `docs/adr/0018-what-this-project-does-not-do.md`.

[1.0.0]: https://github.com/hacegan/rota/releases/tag/v1.0.0
