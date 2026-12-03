# ADR 0004 — One collection pipeline, two backends per signal

## Status

Proposed (P17, 2026-12-03). Becomes Accepted when the local machine marks P17 DONE.
Builds on P16 (Prometheus, Tempo, Loki, Grafana; `docs/obs/SLO.md`).

## Context

P16 sends each signal straight from the API to one backend: traces over OTLP to Tempo, logs from
loki4j to Loki, metrics pulled by Prometheus. P17 adds a second backend for every signal: Jaeger for
traces, Logstash → Elasticsearch → Kibana for logs, and Mimir for metrics. Two things need deciding:

1. **How the data gets there.** Do we teach the API a second exporter per backend, or put one
   collection point in front of all of them?
2. **Which backend is the reference.** When two backends disagree or one is down, the SLOs, the
   dashboard and the verify smoke need one answer.

## Decision

**One pipeline.** Under profile `obs2`, the API exports exactly once to the OpenTelemetry Collector
(`platform/compose/obs2.yml`, `platform/obs2/collector-config.yaml`):

- traces: OTLP/HTTP to `127.0.0.1:4328`;
- logs: the existing loki4j push to the collector's Loki receiver on `127.0.0.1:3500`.

The collector fans each signal out:

| Signal | Receiver | Backend 1 (primary) | Backend 2 (secondary) |
| --- | --- | --- | --- |
| Traces | otlp (gRPC 4317 / HTTP 4318, host 4327 / 4328) | Tempo (otlphttp, P16) | Jaeger (otlp) |
| Logs | otlp + loki | Loki (otlphttp `/otlp`, P16) | Logstash (otlphttp JSON) → Elasticsearch `rota-logs` → Kibana |
| Metrics | otlp | Prometheus (exporter on :8889) | — |

The API's own metrics stay pull-based: Prometheus scrapes `/actuator/prometheus` (P16, unchanged)
and **remote-writes every sample to Mimir**. Prometheus is the single collection point for metrics,
just as the collector is for traces and logs.

**Primary: the Grafana stack (Prometheus, Tempo, Loki).** Secondary: Mimir, Jaeger and ELK.

## Why this primary

- **The SLOs and the dashboard are defined on it.** `docs/obs/SLO.md` evaluates PromQL on
  Prometheus, and the P16 dashboard, the traceId log ↔ trace links and the P16 smoke all use
  Prometheus, Tempo and Loki. Making a new backend primary would move every one of those.
- **It works without the second stack.** `obs` (P16) runs with no collector. `obs2` adds the
  secondary backends without taking anything away, and P16 stays green when obs2 is down:
  Prometheus only retries the remote write.
- **It is the lighter footprint** for a developer machine. Elasticsearch, Logstash and Kibana alone
  need about 3 GB, and Mimir monolithic adds more; the primary stack runs in a fraction of that.
- **Mimir is the long-term copy of the same data, not a different truth.** It receives exactly
  Prometheus's samples, so the comparison panel in Grafana (Prometheus vs Mimir) should show
  overlapping lines; a gap means a remote-write problem, not a metrics change.
- **Jaeger and Kibana serve other readers.** Jaeger is the reference trace UI many teams know, and
  Kibana is where Elastic users search logs. They get the same data at no extra cost to the API.

## Consequences

- **Good:**
  - Adding or removing a backend is a collector config change; the API is not touched (one
    exporter, one endpoint per signal).
  - The collector is the place for future processing (sampling, redaction, enrichment).
  - The P16 path stays as the fallback: profile `obs` without the collector.
- **Costs:**
  - The collector is a new single point of failure for `obs2`. If it is down, traces and logs are
    lost for that run (the API exporters only retry briefly); metrics are unaffected.
  - Two backends per signal can drift (retention, sampling, dropped batches). The primary wins
    for every decision; the secondary is for comparison and for its own users.
  - More moving parts locally: nine compose files, and a stack that needs Elasticsearch (P13) and
    the obs stack (P16) up for its exports.
  - Cross-file addressing goes through `host.docker.internal` and the 127.0.0.1 host ports, as
    the P17 brief prescribes. Service names on the shared `rota` network would also work, but they
    would couple the files' service names.

## Alternatives considered

- **Two exporters in the API** (Tempo and Jaeger, Loki and an Elasticsearch appender): duplicates
  configuration and dependencies in the app for each backend. Rejected.
- **Make the collector the only path for `obs` too:** would change P16 and make every local run
  depend on the collector. Rejected for now; it can follow once obs2 has proven itself.
- **Mimir as the primary metrics store:** possible later, for retention beyond Prometheus's 7 days.
  It would move the SLO queries to Mimir (same PromQL, different datasource); not needed locally.
