# Rota threat model (P18)

Scope: the repository as of P18. That covers:
- the Spring Boot API (`bootstrap/`) in every profile;
- the Next.js demo UI (`web/`);
- the local infrastructure in `platform/compose/`;
- the build and scan tooling in `scripts/`.

The intended deployment is a developer machine, with every port bound to 127.0.0.1. Method: STRIDE
per trust boundary, kept short. Findings link to `ASVS.md` and the gates in ADR 0005.

## Assets

| Asset | Where | Why it matters |
| --- | --- | --- |
| Rosters, assignments, repair diffs | memory (default), PostgreSQL `rota-pgdata`, read model, Elasticsearch `rota-rosters`, Redis | employee names/ids and schedules are personal data in a real deployment |
| Fixtures (employees, availability, preferences) | `fixtures/`, copied into the image | same; demo data only |
| Domain events | PostgreSQL outbox, Kafka topic `rota.Roster.events` | integrity of downstream read models |
| Job dossiers, saga state | MongoDB, PostgreSQL (V7) | integrity / audit of async work |
| Infrastructure credentials | repo-root `.env` (gitignored): PostgreSQL, RabbitMQ, Grafana, sonar-db, SonarQube admin password and token | would let an attacker read or change all data |
| Source and history | git repository | secrets accidentally committed would be public with the repo |
| Container image `rota-api` | built locally from `Dockerfile` | supply-chain target |
| Solver CPU time | API process | availability (each solve may run up to 30 s) |
| Scan reports | `docs/security/reports/` (gitignored) | list weaknesses; must not be published casually |

## Trust boundaries

1. **Browser ↔ API**: the demo UI on `localhost:3000` calls `127.0.0.1:8080/api/**` (CORS allow-list
   `rota.web.origin`). Any local process can call the API directly as well.
2. **API ↔ infrastructure**: PostgreSQL, Kafka, Connect, Redis, Elasticsearch, MongoDB and RabbitMQ
   over plain TCP on 127.0.0.1, with credentials from `.env` where the service has them.
3. **Infrastructure ↔ infrastructure**: Debezium/Connect, the OTel Collector, Logstash, Prometheus and
   Mimir reach each other over the compose network and `host.docker.internal`.
4. **Developer machine ↔ registries**: Maven Central, npm, Docker Hub (pinned versions,
   `VERSIONS.md`).
5. **Container ↔ host**: the API image runs as uid 10001. Scanner containers mount the repository:
   gitleaks read-write, so that it can write its report; Trivy read-only, with a separate reports
   mount.
6. **Repository ↔ the public**: whatever is committed and pushed.

## Abuse cases and mitigations

| # | Abuse case (STRIDE) | Boundary | Mitigation now | Residual / gap |
| --- | --- | --- | --- | --- |
| A1 | Anyone who reaches port 8080 solves, repairs, reindexes or publishes sagas (Spoofing, Elevation) | 1 | loopback-only exposure by convention (`scripts/run-api*.ps1`, docker `-p 127.0.0.1:...`); CORS allow-list | **GAP** no authentication or authorization (ASVS V2/V4). Blocker for any shared deployment |
| A2 | Flood of solve / job requests exhausts CPU (DoS) | 1 | solver time limits (`rota.solver.*`); bulkhead / circuit breaker on the saga (P15); jobs queue with 3 attempts + DLQ (P14) | **GAP** no rate limiting on synchronous `/api/rosters/solve` |
| A3 | Oversized or malformed requests (DoS, Tampering) | 1 | `ApiHardeningFilter`: 413 over 64 KB, one value per parameter, length and character limits, path-segment pattern; Tomcat header/form/swallow limits; multipart off | slow-loris style attacks are left to Tomcat defaults |
| A4 | Path traversal through `fixture` (`../fixtures/mini`) (Information disclosure) | 1 | allow-lists `SolveRoster.FIXTURES` / `RepairSickCall.FIXTURES`; `FixturePort` rejects unsafe names; covered by `RosterApiTest` and `SecurityHardeningTest` | — |
| A5 | Query injection into Elasticsearch through `q` / `employeeId` (Tampering, Disclosure) | 1→2 | values JSON-escaped (`RosterSearch.queryJson`); `q` goes into `simple_query_string` (no scripting); `employeeId` pattern-checked | Elasticsearch runs without auth (local dev) |
| A6 | Error responses leak stack traces, class names or SQL (Disclosure) | 1 | catch-all `ApiExceptionHandler.unexpected`; `server.error.include-*` never; ZAP baseline recorded | `unknown_fixture` echoes the capped input in JSON (low) |
| A7 | Clickjacking / MIME sniffing / content injection through API responses | 1 | `X-Frame-Options`, CSP `default-src 'none'; frame-ancestors 'none'`, `nosniff`, `Referrer-Policy`, `Cache-Control: no-store` | the Next.js UI sends no CSP (**GAP**) |
| A8 | Credentials committed to git (Disclosure) | 6 | `.env` gitignored; `.env.example` placeholders only; gitleaks over the history is **blocking** | gitleaks rules can miss custom formats |
| A9 | Vulnerable dependency or base image (Tampering, Elevation) | 4, 5 | pinned versions; Trivy fs + image, CRITICAL **blocking**, exceptions only in `.trivyignore` with justification; CycloneDX SBOMs for Java and web | HIGH findings are reported, not blocking; no image signing |
| A10 | Secrets baked into the image (Disclosure) | 5 | `.dockerignore` whitelist (jar + fixtures); no `ENV`/`ARG` secrets (static check in `verify_p18.ps1`); Trivy image secret scan | — |
| A11 | Container break-out impact (Elevation) | 5 | non-root user, root-owned read-only app files | no seccomp/read-only rootfs settings shipped |
| A12 | Local process reads infra data without credentials (Disclosure) | 2, 3 | ports on 127.0.0.1 only; passwords from `.env` for PostgreSQL, RabbitMQ, Grafana, sonar-db | **GAP** Elasticsearch, Redis, MongoDB, Kafka, Loki, Jaeger, Kibana have no auth; no TLS anywhere |
| A13 | Event forgery on Kafka / RabbitMQ (Tampering) | 2 | brokers on 127.0.0.1; consumers idempotent (P12 `processed_event`, P14 job ids) | no message authentication |
| A14 | SonarQube left with default admin credentials (Spoofing) | 2 | `scripts/sonar-scan.ps1` replaces `admin/admin` with `SONAR_ADMIN_PASSWORD` on first run; port on 127.0.0.1; token kept in `.env` only | sonar-db credentials are `.env.example` placeholders until changed |
| A15 | Scan reports published with the repo (Disclosure) | 6 | `docs/security/reports/*` gitignored (only README tracked) | CI (P19) must keep them as restricted artifacts |
| A16 | Tampering with the gates (e.g. a silent `.trivyignore` entry) | 6 | entries need a justification comment (verify check); changes are visible in review | review discipline; CI enforcement in P19 |

## Out of scope

- Multi-tenant or internet-facing deployment (would require closing A1, A2 and A12 first).
- Physical access to the developer machine, and malware on it.
- The Timefold solver's internal correctness, which is a quality concern rather than a security one.

## Review

Update this file whenever a profile, endpoint, compose service or trust boundary is added. ADR 0005
lists the automated gates; `ASVS.md` lists the requirement-level status.
