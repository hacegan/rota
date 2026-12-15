# Rota

[![ci](https://github.com/hacegan/rota/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/hacegan/rota/actions/workflows/ci.yml)
[![license](https://img.shields.io/github/license/hacegan/rota)](LICENSE)
[![release](https://img.shields.io/github/v/release/hacegan/rota)](https://github.com/hacegan/rota/releases)

Someone calls in sick at 06:40. The roster for 40 people is already published.
Rota rebuilds it in seconds — legally, fairly, with the smallest possible change —
and tells you why.

![Sick-call repair in the demo UI](docs/demo/rota-demo.gif)

I built Rota to find out how much of a real rostering system I could make correct, explainable and
testable on one laptop. It is a shift scheduling engine: a Java API around a constraint solver, a
small web UI, and the usual production machinery around it. The claims below are backed by tests and
scripts; [docs/HARD-PROBLEMS.md](docs/HARD-PROBLEMS.md) and [docs/COVERAGE.md](docs/COVERAGE.md) point at them.

## What it does

- **Repairs a published roster after a sick call.** Seats that already started never move. Only the
  affected seats are reassigned, and the repair never makes more changes than a full re-solve would.
  The answer is a change list: `S06#0: E2 → E3 (reassigned)`.
- **Never breaks a hard rule to fill a seat.** Rest time, weekly hours, skills and availability are hard.
  Coverage is softer: if a seat cannot be filled legally it stays empty, and the roster says, per
  employee, which rule blocks them.
- **Spreads nights and weekends fairly.** Fairness is weighted by each person's weekly hour limit, so
  someone on 30 hours is not pushed to the same load as someone on 40.
- **Publishes every change as an event, exactly once in effect.** The roster and its event commit in
  one transaction; Kafka, a read model, a search index, background jobs and a saga with compensation
  hang off that event.
- **Explains itself without an external model.** Explanations are recorded, cited against real policy
  text and checked by guardrails that fail closed. Nothing leaves the machine.

## Run it

Windows, PowerShell, a JDK and Node.js (see [CONTRIBUTING.md](CONTRIBUTING.md) for setup and
[VERSIONS.md](VERSIONS.md) for exact versions). The default profile needs about 2 GB of free RAM and
no Docker.

```powershell
pwsh -NoProfile -File scripts/run-api.ps1   # builds the jar, API on http://localhost:8080
cd web; npm ci                              # in a second terminal
npm run dev                                 # demo UI on http://localhost:3000
```

Open the UI and press **Sick repair**. To reproduce the GIF above, see [docs/DEMO.md](docs/DEMO.md).

Everything else (PostgreSQL, Kafka, Elasticsearch, observability stacks, a kind cluster with Argo CD
and Istio) is opt-in. `pwsh -NoProfile -File scripts/verify-all.ps1 -Background` runs every phase's
verifier in order and reproduces every claim in this repository; `scripts/verify-status.ps1` shows where it
is. That needs Docker, takes hours, and was sized on a 32 GB laptop ([CONTRIBUTING.md](CONTRIBUTING.md)).

## Architecture

```mermaid
flowchart LR
    web[Next.js demo UI] -->|REST| api
    gw[API gateway<br>rate limit, breaker] -->|REST| api
    client[Internal client] -->|gRPC| api
    bffc[GraphQL client] -->|GraphQL BFF| api

    subgraph api[Rota API: one deployable, modules enforced by ArchUnit]
        app[Application use cases] --> solver[Timefold solver]
        app --> domain[Domain model]
        acl[Anti-corruption layer] --> app
        ai[AI explanations<br>cassette model + guardrails] --> app
    end

    api -->|roster + outbox, one transaction| pg[(PostgreSQL)]
    pg -->|polling relay or Debezium CDC| kafka[(Kafka)]
    kafka --> proj[Read model<br>PostgreSQL + Redis]
    kafka --> es[(Elasticsearch)]
    api -->|jobs| rmq[(RabbitMQ)] --> mongo[(MongoDB dossiers)]
    api -->|artifacts| s3[(MinIO / LocalStack S3)]
    api -.->|OTLP| otel[OpenTelemetry Collector]
```

More diagrams (context map, outbox to CDC, saga, GitOps, observability) are in
[docs/architecture.md](docs/architecture.md).

## Where to look

| If you want to see | Read |
| --- | --- |
| The ten hard problems and the test that proves each | [docs/HARD-PROBLEMS.md](docs/HARD-PROBLEMS.md) |
| Every technology, its phase and the verify that proves it | [docs/COVERAGE.md](docs/COVERAGE.md) |
| Why things are the way they are | [docs/adr/](docs/adr/) |
| Questions a reviewer would ask, answered with file paths | [docs/interview.md](docs/interview.md) |
| Latency numbers and how they were measured | [docs/perf/README.md](docs/perf/README.md), [docs/perf/results.json](docs/perf/results.json) |
| AI and retrieval eval results | [docs/eval/ai-eval.json](docs/eval/ai-eval.json), [docs/eval/rag-recall.json](docs/eval/rag-recall.json) |
| Threat model and ASVS self-assessment | [docs/security/THREAT-MODEL.md](docs/security/THREAT-MODEL.md), [docs/security/ASVS.md](docs/security/ASVS.md) |
| How the project was built, phase by phase | [docs/plan/ROADMAP.md](docs/plan/ROADMAP.md), [CHANGELOG.md](CHANGELOG.md) |

## Honest limits

- **It is a modular monolith, not nine services.** One deployable API with boundaries enforced by tests,
  plus a separate gateway process. I explain why in
  [ADR 0017](docs/adr/0017-modular-monolith-enforced-boundaries.md).
- **The language model is a cassette, not a live model.** Answers are recorded by hand and replayed; a
  prompt that was not recorded is an error, not an invention
  ([ADR 0013](docs/adr/0013-ai-layer-no-external-llm.md)).
- **The cloud is MinIO and LocalStack, not real AWS.** No account, no keys, no bill
  ([ADR 0011](docs/adr/0011-minio-default-s3-no-account.md)).
- **All data is synthetic.** The fixtures are invented people with invented contracts.
- **The fixtures are small.** The demo has three employees and fourteen seats in a week. The 40-person
  morning above is the problem Rota is built for; no test runs at that size yet.
- **There is no login.** Every endpoint is anonymous and bound to localhost. That is the first thing
  to fix before anyone else uses it ([threat model](docs/security/THREAT-MODEL.md)).
- **Performance numbers come from one machine.** They are a regression gate, not a capacity claim.

What I deliberately left out, and why, is in
[ADR 0018](docs/adr/0018-what-this-project-does-not-do.md).

## License

[Apache License](LICENSE).
