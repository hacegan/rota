# Handoff — P16 observability as code (company Claude sandbox → local Windows)

Date: 2026-12-02. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed, and no git or docker command was run. P15 is DONE (see
STATE.md). Do not mark P16 DONE until `verify p16` exits 0 and `verify p08` stays green.

## What it does

**Profile `obs`** works on top of any other profile, e.g. `obs` or `postgres,events,saga,obs`:

| Signal | How | Where |
| --- | --- | --- |
| Metrics | actuator + Micrometer Prometheus registry | `GET /actuator/prometheus`, scraped by Prometheus job `rota` |
| Traces | Micrometer tracing → OpenTelemetry bridge → OTLP/HTTP | Tempo `127.0.0.1:4318`, service `rota`, 100% sampled; /actuator not traced |
| Logs | JSON console (Boot structured, logstash) + loki4j | Loki `127.0.0.1:3100`, labels `app=rota`, `level`; line starts `traceId=<id> spanId=<id>` |

Custom meters:

| Meter | Prometheus name | Source |
| --- | --- | --- |
| Solve duration | `rota_solve_duration_seconds` (histogram, 35 s bucket) | `MeteredSchedulingPort` (`@Primary` SchedulingPort under obs) |
| Repair duration | `rota_repair_duration_seconds` | same |
| Unassigned seats | `rota_roster_unassigned_seats{operation}` | same (latest plan) |
| Job DLQ depth | `rota_jobs_dlq_depth` | `Jobs.deadLetterDepth()`, only with profile jobs |
| Saga compensations | `rota_saga_compensations_total` | `SagaStore.compensatedCount()`, only with profile saga |

**Default profile:** unchanged. Actuator HTTP is off (`management.server.port=-1`), there is no
export, and the console log uses Boot's default pattern. `DefaultProfileWiringTest` asserts
/actuator/** returns 404.

## Obs stack

- Start with `dev-up.ps1 -Stack obs`, stop with `dev-down.ps1 -Stack obs` (volumes kept).
- Services, all on 127.0.0.1:
  - Prometheus: http://127.0.0.1:9090
  - Loki: :3100
  - Tempo: :3200 (API) and :4318 (OTLP)
  - Grafana: http://127.0.0.1:3001 (anonymous viewer; admin password from `.env`
    `GRAFANA_ADMIN_PASSWORD`, default `admin`)
- The "Rota overview" dashboard (folder Rota) has five panels: HTTP rate, solve/repair duration,
  unassigned seats, DLQ depth and saga compensations.
- In Grafana, Loki lines link to their Tempo trace, and traces link back to their logs.
- SLOs are in `docs/obs/SLO.md`.

Running by hand:
1. `dev-up.ps1 -Stack obs`.
2. Build, then run `java -jar bootstrap/target/rota-bootstrap-*.jar --spring.profiles.active=obs
   --rota.fixtures-dir=fixtures`. Use port 8080: Prometheus scrapes `host.docker.internal:8080`.

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p16
pwsh -NoProfile -File scripts/verify.ps1 p08
```

`verify p16`:
1. **Static checks.**
2. **`docker compose config`** over all eight files.
3. **Build, tests, and the surefire/ArchUnit reports.**
4. **Smoke:**
   - starts `dev-up -Stack obs` and the jar with `obs` on 8080, and waits for `/actuator/health` UP;
   - runs `POST /api/rosters/solve?fixture=mini`;
   - checks Prometheus `up{job="rota"} == 1`;
   - checks that Tempo has a trace of service rota whose root span is the solve request;
   - checks that Loki has lines containing that traceId;
   - finally stops the API it started and runs `dev-down -Stack obs` (no `-v`).

Needs Docker and a free port 8080. API output goes to `bootstrap/target/obs-smoke.*.txt`.

## Files

- New:
  - `bootstrap/src/main/java/dev/rota/bootstrap/ObservabilityConfiguration.java`
  - `bootstrap/src/main/java/dev/rota/bootstrap/MeteredSchedulingPort.java`
  - `bootstrap/src/main/resources/application-obs.properties`
  - `bootstrap/src/main/resources/logback-spring.xml`
  - `bootstrap/src/test/java/dev/rota/bootstrap/ObservabilityProfileTest.java`
  - `platform/compose/obs.yml`
  - `platform/obs/prometheus.yml`, `platform/obs/tempo.yaml`, `platform/obs/loki-config.yaml`
  - `platform/obs/grafana/provisioning/datasources/datasources.yaml`
  - `platform/obs/grafana/provisioning/dashboards/dashboards.yaml`
  - `platform/obs/grafana/dashboards/rota-overview.json`
  - `docs/obs/SLO.md`
  - `scripts/verify_p16.ps1`
- Changed:
  - `bootstrap/pom.xml` (actuator, Prometheus registry, OpenTelemetry, loki4j)
  - `bootstrap/src/main/resources/application.properties` (observability off by default)
  - `saga/src/main/java/dev/rota/saga/SagaStore.java` (`compensatedCount()`)
  - `bootstrap/src/test/java/dev/rota/bootstrap/DefaultProfileWiringTest.java` (no obs beans, /actuator 404)
  - `scripts/dev-up.ps1`, `scripts/dev-down.ps1` (`-Stack obs`), `scripts/verify.ps1` (p16)
  - `.env.example`, `docs/plan/ROADMAP.md`
  - `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

## Risks / UNVERIFIED (details: QUESTIONS.md P16)

- **O1:** the `spring-boot-starter-opentelemetry` name, and the Boot 4 tracing auto-configuration module.
- **O2:** management/tracing property keys; both spellings are set.
- **O3:** StructuredLogEncoder in a custom `logback-spring.xml`.
- **O4:** loki4j 2.x `<labels>` / `<message>` syntax.
- **O5:** the Tempo 3.1.1 config schema.
- **O6:** wget inside the grafana, loki and tempo images.
- **O7:** Tempo runs as root (local dev only).
- **O8:** the Windows firewall may prompt for java.exe so Prometheus can scrape the host.
