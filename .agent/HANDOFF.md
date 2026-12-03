# Handoff — P17 Mimir + Jaeger + ELK behind one OTel Collector (company Claude sandbox → local Windows)

Date: 2026-12-03. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed, and no git or docker command was run. P16 is DONE (see
STATE.md). Do not mark P17 DONE until `verify p17` exits 0 and `verify p16` / `verify p08` stay green.

## What it does

Profile `obs2` is the `obs` group. All of P16 applies, but the API exports once to the
OpenTelemetry Collector, which fans out to two backends per signal (ADR 0004; the Grafana stack is
primary):

```
API (obs2) --OTLP/HTTP 127.0.0.1:4328--> collector --> Tempo (host.docker.internal:4318)   [primary]
                                                   \-> Jaeger (jaeger:4317)                 UI :16686
API loki4j --127.0.0.1:3500 (Loki push)--> collector --> Loki (host.docker.internal:3100/otlp) [primary]
                                                   \-> Logstash (logstash:8080) --> Elasticsearch rota-logs --> Kibana :5601
Prometheus (scrapes the API, P16) --remote_write host.docker.internal:9009--> Mimir          query :9009/prometheus
collector metrics pipeline (OTLP in) --> Prometheus exporter 127.0.0.1:8889 (exposed, not scraped)
```

- **Grafana (P16, :3001):**
  - new datasources: Mimir (`uid mimir`) and Jaeger (`uid jaeger`);
  - new panel in "Rota overview": "HTTP request rate: Prometheus vs Mimir" (the same query on both
    backends).
- **Kibana:** data view `rota-logs` (time field `@timestamp`), created by the one-shot
  `kibana-setup` container.
- **Unchanged:** `default` and `obs`. In P16 files only Prometheus `remote_write` was added; without
  Mimir it just retries.

## Run by hand

1. Start the stacks in this order:
   - `dev-up.ps1 -Stack elasticsearch`
   - `dev-up.ps1 -Stack obs`
   - `dev-up.ps1 -Stack obs2`
2. Build, then run `java -jar bootstrap/target/rota-bootstrap-*.jar --spring.profiles.active=obs2
   --rota.fixtures-dir=fixtures` on port 8080.
   - Do not have `OTLP_TRACES_URL` / `LOKI_URL` in the shell's environment: they would win over the
     profile.
3. Stop with `dev-down.ps1 -Stack obs2`, then `-Stack obs`, then `-Stack elasticsearch` (no `-v`).

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p17
pwsh -NoProfile -File scripts/verify.ps1 p16
pwsh -NoProfile -File scripts/verify.ps1 p08
```

`verify p17`:
1. **Static checks.**
2. **`docker compose config`** over all nine files.
3. **Build, tests, and the surefire/ArchUnit reports.**
4. **Smoke:**
   - starts elasticsearch, obs and obs2 and the jar with obs2 on 8080; waits for health;
   - runs `POST /api/rosters/solve?fixture=mini`;
   - checks Mimir `up{job="rota"} == 1`, Jaeger `/api/services` ∋ rota, Elasticsearch
     `rota-logs/_count > 0`, Kibana `/api/status` available, and that data view `rota-logs` exists;
   - stops the API and the three stacks (volumes kept).

API output goes to `bootstrap/target/obs2-smoke.*.txt`.

## Files

- New:
  - `platform/compose/obs2.yml`
  - `platform/obs2/collector-config.yaml`, `platform/obs2/logstash.conf`, `platform/obs2/mimir.yaml`
  - `platform/obs2/kibana/rota-logs-data-view.json`
  - `bootstrap/src/main/resources/application-obs2.properties`
  - `bootstrap/src/test/java/dev/rota/bootstrap/ObservabilityObs2ProfileTest.java`
  - `docs/adr/0004-single-collector-dual-backends.md`
  - `scripts/verify_p17.ps1`
- Changed:
  - `platform/obs/prometheus.yml` (`remote_write` to Mimir; everything else identical)
  - `platform/obs/grafana/provisioning/datasources/datasources.yaml` (Mimir, Jaeger)
  - `platform/obs/grafana/dashboards/rota-overview.json` (panel "HTTP request rate: Prometheus vs Mimir")
  - `bootstrap/src/main/resources/application.properties` (`spring.profiles.group.obs2=obs`)
  - `scripts/dev-up.ps1` (`-Stack obs2`, HTTP readiness for distroless services, kibana-setup exit check)
  - `scripts/dev-down.ps1` (`-Stack obs2`), `scripts/verify.ps1` (p17)
  - `docs/plan/ROADMAP.md`
  - `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

## Risks / UNVERIFIED (details: QUESTIONS.md P17)

- **C1:** collector 0.166.0 component names and keys, and the Loki receiver.
- **C2:** reaching another file's 127.0.0.1-published ports via host.docker.internal (Docker
  Desktop). Grafana relies on Docker Desktop resolving that name.
- **C3:** the Mimir 3.2.7 monolithic config.
- **C4:** Logstash split and output options.
- **C5:** curl inside the logstash and kibana images.
- **C9:** about 6 GB of Docker memory for the full smoke.
- **Stack shutdown:** the smoke stops elasticsearch, obs and obs2 at the end, even if one of them
  was already running before.
