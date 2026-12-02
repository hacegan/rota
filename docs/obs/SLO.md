# Rota SLOs (P16)

Two service level objectives for the Rota API, measured from the Prometheus metrics the API
exposes under Spring profile `obs` (`/actuator/prometheus`, scrape job `rota`, see
`platform/obs/prometheus.yml`). Both use a rolling **28-day** window. The dashboard
"Rota overview" (Grafana, http://127.0.0.1:3001) shows the inputs.

These are local/dev targets for a single instance; they become real only once the API runs in an
environment that is scraped continuously.

## SLO 1 — API availability

| | |
| --- | --- |
| **SLI** | Share of `/api/**` requests answered without a server error (HTTP status not 5xx). |
| **Target** | **99.5 %** over 28 days. |
| **Error budget** | 0.5 % of requests: for every 10 000 requests, 50 may fail with 5xx. |

Measurement (PromQL, ratio of good to all requests):

```promql
sum(rate(http_server_requests_seconds_count{job="rota", uri=~"/api/.*", status!~"5.."}[28d]))
/
sum(rate(http_server_requests_seconds_count{job="rota", uri=~"/api/.*"}[28d]))
```

Error budget left (1 = untouched, 0 = spent, negative = SLO broken):

```promql
1 - (
  (1 - (
    sum(rate(http_server_requests_seconds_count{job="rota", uri=~"/api/.*", status!~"5.."}[28d]))
    /
    sum(rate(http_server_requests_seconds_count{job="rota", uri=~"/api/.*"}[28d]))
  )) / 0.005
)
```

4xx answers (unknown fixture, missing parameter, not found) are caller errors and count as good.

## SLO 2 — Solve latency

| | |
| --- | --- |
| **SLI** | Share of solver runs for a full solve (`rota.solve.duration`) that finish within **35 s**. |
| **Target** | **95 %** over 28 days. |
| **Error budget** | 5 % of solves may take longer than 35 s: 1 in 20. |

Why 35 s: the solver's spent limit is 30 s (`rota.solver.spent-limit`, application.properties), plus
5 s for fixture loading and mapping. The timer has an exact 35 s bucket
(`MeteredSchedulingPort`, `serviceLevelObjectives(35s)`), so the measurement needs no interpolation.

Measurement (PromQL, ratio of fast to all solves):

```promql
sum(rate(rota_solve_duration_seconds_bucket{job="rota", le="35.0"}[28d]))
/
sum(rate(rota_solve_duration_seconds_count{job="rota"}[28d]))
```

Error budget left:

```promql
1 - (
  (1 - (
    sum(rate(rota_solve_duration_seconds_bucket{job="rota", le="35.0"}[28d]))
    /
    sum(rate(rota_solve_duration_seconds_count{job="rota"}[28d]))
  )) / 0.05
)
```

## Using the error budget

- More than half of a budget spent in the first half of the window: stop feature work on the
  affected path and fix reliability first.
- Budget spent: no releases that touch the affected path until the 28-day ratio is back above target.
- Fast burn (budget gone in under 2 days at the current rate) is worth an alert. Burn rate for
  SLO 1 over 1 h: `(1 - <1h ratio>) / 0.005`; alert above 14.4 (2 % of the 28-day budget in 1 h).
