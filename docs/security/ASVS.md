# OWASP ASVS checklist (P18)

Mapped against **OWASP ASVS 4.0.3, Level 1** (plus a few L2 items that P18 touches), for what is
actually in the repository after P18. Rota is a local demo: an API without users, run on 127.0.0.1
next to local-dev infrastructure. Many L1 items are therefore **GAP** by design, and they are listed
as such rather than marked not applicable. The threat model (`THREAT-MODEL.md`) explains which gaps
matter if the API is ever exposed. ADR 0005 says which automated gates enforce what.

Status: **DONE** implemented and tested · **PARTIAL** some of it · **GAP** missing · **N/A** no such
feature in Rota (with the reason).

Paths are repo-relative. `B/` = `bootstrap/src/main/java/dev/rota/bootstrap/`.

## V1 Architecture, design and threat modelling

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 1.1.2 | Threat model for design changes | PARTIAL | `docs/security/THREAT-MODEL.md` (P18); not yet updated per change by process |
| 1.1.4 | Trust boundaries documented | DONE | `THREAT-MODEL.md` §Trust boundaries |
| 1.4.1 | Access control enforced at a trusted service layer | GAP | no access control at all (no users) |
| 1.14.6 | No unsupported / insecure client tech | DONE | API is JSON only; web is Next (`web/`) |

## V2 Authentication / V3 Session management

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| V2 (all) | Authentication | GAP | every endpoint is anonymous: `B/RosterController.java`, `B/JobsController.java`, `B/SagaController.java`, `B/SearchController.java`. Acceptable only on 127.0.0.1 |
| V3 (all) | Session management | N/A | stateless API, no sessions or cookies |
| 2.10.4 | Service credentials not in source | DONE | infra credentials only via `.env` (gitignored, `.gitignore`); `.env.example` holds placeholders; `platform/compose/*.yml` use `${VAR}`; gitleaks gate (`scripts/security-scan.ps1`) |

## V4 Access control

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 4.1.1 | Access control on a trusted service | GAP | none; any caller can solve, repair, reindex (`POST /api/search/reindex`) and publish sagas |
| 4.2.1 | Protection against IDOR | GAP | roster, job and saga ids are server-generated but not tied to a caller |
| 4.3.1 | Admin interfaces protected | PARTIAL | actuator is off by default (`bootstrap/src/main/resources/application.properties`, `management.server.port=-1`); obs/quality UIs bind 127.0.0.1 only; SonarQube admin password is changed from the default by `scripts/sonar-scan.ps1` |

## V5 Validation, sanitisation and encoding

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 5.1.1 | HTTP parameter pollution defence | DONE | one value per query parameter, else 400 `invalid_parameter`: `B/ApiHardeningFilter.java` (`invalidParameter`); test `SecurityHardeningTest.invalidQueryParametersAreRefusedWithoutEcho` |
| 5.1.3 | All input validated (allow lists) | DONE | every `/api/**` query parameter: ≤256 chars, no control chars; `employeeId` `[A-Za-z0-9_.-]{1,64}`, `q` ≤200; path segments `[A-Za-z0-9._~-]{1,64}` (`B/ApiHardeningFilter.java`); `fixture` allow lists `application/src/main/java/dev/rota/application/SolveRoster.java` / `RepairSickCall.java` (`FIXTURES`); `from`/`to` ISO-8601 parse in `B/SearchController.java` |
| 5.1.4 | Structured data strongly typed | PARTIAL | ids are opaque strings checked by pattern, not parsed as UUIDs |
| 5.2.x | Sanitisation (HTML, SSRF, templates) | N/A | API returns JSON only; no outbound URLs from user input; no templates |
| 5.3.1 | Output encoding for the context | DONE | JSON via Jackson; filter rejections are built from constants and validated names only (`B/ApiHardeningFilter.java#reject`) |
| 5.3.4 | Parameterised queries | DONE | JPA in `persistence/` (`PostgresRosterRepository.java`); Elasticsearch query values JSON-escaped in `search/src/main/java/dev/rota/search/RosterSearch.java#queryJson` |
| 5.3.x | Reflected input | PARTIAL | `unknown_fixture` echoes the (length-capped) fixture name in a JSON message (`application/.../UnknownFixtureException.java`); JSON + `nosniff` limits impact |
| 5.5.x | Deserialisation | DONE | no request bodies are read; Kafka/RabbitMQ payloads are our own JSON (`persistence/.../EventPayloads.java`) on 127.0.0.1 brokers |

## V7 Error handling and logging

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 7.4.1 | Generic error message, no internals | DONE | catch-all `B/ApiExceptionHandler.java#unexpected` → 500 `internal_error` without message, class or trace; `server.error.include-*` = never/false in `application.properties`; test `SecurityHardeningTest.unexpectedExceptionHasNoInternals` |
| 7.4.2 | Exception handling across the code base | DONE | specific handlers in `B/ApiExceptionHandler.java`; Spring web errors keep their status with code `request_rejected` |
| 7.1.1 | No credentials / sensitive data in logs | PARTIAL | no secrets are logged by our code; no automated check |
| 7.1.3 / 7.2.x | Security event logging | GAP | rejections (400/413) are not logged as security events; there are no auth events |
| 7.3.x | Log protection | PARTIAL | `obs`/`obs2` ship logs to Loki/Elasticsearch on 127.0.0.1 without auth (`platform/compose/obs*.yml`) |

## V8 Data protection

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 8.1.1 | No caching of sensitive data | DONE | `Cache-Control: no-store` on `/api/**` (`B/ApiHardeningFilter.java`) |
| 8.3.1 | Sensitive data not in URLs | DONE | only fixture names, ids and search terms are in query strings; no personal data beyond fixture employee ids |
| 8.2.x | Client-side storage | N/A | API sets no cookies |
| 8.3.4 | Data at rest classified and protected | GAP | PostgreSQL / MongoDB / Elasticsearch / Redis volumes unencrypted, several without auth (local dev) |

## V9 Communications

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 9.1.1 | TLS for all client connectivity | GAP | plain HTTP on 127.0.0.1:8080; no TLS termination; HSTS therefore not sent |
| 9.2.x | Server-to-server TLS | GAP | Kafka, RabbitMQ, PostgreSQL, Redis, Elasticsearch over plain TCP on 127.0.0.1 / compose network |

## V10 Malicious code / V11 Business logic

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 10.3.2 | Dependency integrity and known vulnerabilities | DONE | pinned versions (`VERSIONS.md`, root `pom.xml`, `web/package-lock.json`); Trivy fs + image, CRITICAL blocking (`scripts/security-scan.ps1`, `scripts/verify_p18.ps1`); SBOMs (CycloneDX) |
| 10.2.x | No secrets / back doors in code | DONE | gitleaks over the git history, blocking (`scripts/security-scan.ps1`) |
| 11.1.4 | Anti-automation / rate limits | GAP | no rate limiting; solver requests cost up to `rota.solver.spent-limit` (30 s) of CPU; P15 bulkhead limits concurrent saga work only (`saga/`) |

## V12 Files and resources

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 12.1.1 | Request size limits | DONE | declared bodies > 64 KB → 413 `payload_too_large` (`B/ApiHardeningFilter.java`, test `oversizedBodyIsRefused`); headers ≤16 KB, form posts ≤64 KB, swallow ≤1 MB, multipart off (`application.properties`) |
| 12.3.1 | No user-controlled file paths | DONE | fixture names from allow lists only; `FixturePort` implementations reject unsafe names (`application/.../FixturePort.java`) |
| 12.4.x / 12.5.x | Uploads, downloads | N/A | none |

## V13 API and web service

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 13.1.3 | No sensitive data in API URLs | DONE | see 8.3.1 |
| 13.2.1 | Only the needed HTTP methods | DONE | explicit `@GetMapping`/`@PostMapping`; CORS allows GET and POST only (`B/WebCorsConfiguration.java`) |
| 13.2.3 | CSRF protection for cookie-based APIs | N/A | no cookies or ambient credentials |
| 13.2.5 | Content-type checked | PARTIAL | no endpoint reads a body; `nosniff` on responses |
| 13.1.5 | Contract | DONE | `docs/contracts/openapi/rota.yaml` (Error enum includes the P18 codes) |

## V14 Configuration

| ASVS | Requirement (short) | Status | Where / why |
| --- | --- | --- | --- |
| 14.1.1 | Reproducible, automated build | DONE | `scripts/build.ps1`, multi-stage `Dockerfile` on the pinned JRE image |
| 14.1.5 | Integrity of deployed config | PARTIAL | image build only from the jar and fixtures (`.dockerignore` whitelist); no image signing |
| 14.2.1 | Components up to date, scanned | DONE | Trivy + SBOM (see 10.3.2); Sonar analysis recorded (`scripts/sonar-scan.ps1`) |
| 14.2.6 | Third-party components from trusted sources | DONE | Maven Central, npm registry, Docker Hub official / vendor images per `VERSIONS.md` |
| 14.3.2 | Debug modes off, no stack traces | DONE | `server.error.include-stacktrace=never` and related keys; actuator off by default |
| 14.3.3 | No version / tech disclosure in headers | PARTIAL | no `X-Powered-By`; Tomcat error pages not reachable for `/api/**` JSON errors; not checked by a test |
| 14.4.3 | Content-Security-Policy | DONE | `default-src 'none'; frame-ancestors 'none'` on every API response (`B/ApiHardeningFilter.java`); the web app (`web/`) sets no CSP: **GAP** for the UI |
| 14.4.4 | `X-Content-Type-Options: nosniff` | DONE | `B/ApiHardeningFilter.java`, test `securityHeadersOnApiResponses` |
| 14.4.5 | HSTS | GAP | no TLS (see 9.1.1) |
| 14.4.6 | Referrer-Policy | DONE | `no-referrer` |
| 14.4.7 | Framing protection | DONE | `X-Frame-Options: DENY` + CSP `frame-ancestors 'none'` |
| 14.5.3 | CORS allow list | DONE | `rota.web.origin` only (`B/WebCorsConfiguration.java`, `CorsTest`) |
| 14.1.x | Containers run unprivileged | DONE | `Dockerfile` `USER 10001:10001`, files root-owned |

## Dynamic and static testing (no ASVS ID; ADR 0005)

| Check | Status | Where / why |
| --- | --- | --- |
| DAST baseline | PARTIAL | `scripts/zap-baseline.ps1` (passive ZAP baseline); the API has no crawlable links, so only the target URL is covered: **GAP** for full API coverage (an OpenAPI-driven ZAP API scan is the follow-up). Non-blocking until P19 |
| SAST / code quality | PARTIAL | `scripts/sonar-scan.ps1`, quality gate recorded in `docs/security/reports/sonar-quality-gate.json`; non-blocking until P19 |
| Secrets | DONE | gitleaks, blocking |
| Dependencies / image | DONE | Trivy fs + image, CRITICAL blocking with `.trivyignore` justifications |

## Gaps to close before any non-local deployment

1. Authentication and authorization on every `/api/**` endpoint, at least for the write and reindex endpoints (V2, V4).
2. TLS everywhere and HSTS (V9, 14.4.5).
3. Rate limiting / quotas on solver-backed endpoints (11.1.4).
4. Auth and TLS on the infrastructure services (V8, 9.2).
5. Security event logging (7.2).
6. CSP for the web UI (14.4.3, `web/`).
