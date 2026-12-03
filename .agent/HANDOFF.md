# Handoff — P18 Security and quality gates (company Claude sandbox → local Windows)

Date: 2026-12-03. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, scanned or committed, and no git or docker command was run. P17 is DONE
(see STATE.md). Do not mark P18 DONE until `verify p18` exits 0 and `verify p08` stays green.

ROADMAP P18 was "Scale & performance"; Samet's P18 brief replaces it. The reason is recorded in
ROADMAP P18, and benchmarks need a new phase if they are still wanted.

## What it does

- **API image:** `Dockerfile`.
  - Built on the host jar, with two stages on `eclipse-temurin:27.0.1.1_4-jre`. Spring Boot layers
    are extracted with jarmode tools.
  - Runs as uid 10001, listens on all container interfaces, and contains no secrets.
  - `.dockerignore` whitelists only the jar and `fixtures/`.
  - Run it: `docker run --rm -p 127.0.0.1:8080:8080 rota-api:p18`.
- **Hardening (all profiles; valid requests unchanged):**
  - `ApiHardeningFilter`:
    - security headers (nosniff, `X-Frame-Options` DENY, CSP `default-src 'none'`,
      `Referrer-Policy`, `Permissions-Policy`), plus `Cache-Control: no-store` on `/api/**`;
    - 413 `payload_too_large` over 64 KB;
    - 400 `invalid_parameter` for bad query parameters or path segments; values are never echoed.
  - `ApiExceptionHandler.unexpected` returns 500 `internal_error` with no internals.
  - New `server.error.*` and request-limit keys.
  - `fixture` keeps its allow-list error, `unknown_fixture`.
- **Quality stack:** `platform/compose/quality.yml`.
  - sonarqube on `127.0.0.1:9000`, plus sonar-db (postgres, no host port), in compose profile
    `quality`.
  - Started and stopped with `dev-up.ps1` / `dev-down.ps1 -Stack quality` (volumes kept).
- **Scanners, all via `docker run` except the SBOMs** (reports go to `docs/security/reports/`,
  which is gitignored):
  - `scripts/security-scan.ps1`:
    - gitleaks;
    - trivy fs;
    - docker build + `docker save` + trivy image;
    - Java SBOM (cyclonedx-maven-plugin);
    - web SBOM (`npm run sbom`).
  - `scripts/sonar-scan.ps1`:
    1. Bring the quality stack up.
    2. Change the admin password, generate a token into `.env`, run the Maven Sonar plugin and
       poll the quality gate.
    3. Write `sonar-quality-gate.json` and bring the stack down.
  - `scripts/zap-baseline.ps1`:
    1. Start the jar on 8080.
    2. Run the ZAP baseline against `host.docker.internal:8080/api/health`.
    3. Write the HTML and JSON reports and stop the API.
- **Gates (ADR 0005):**
  - Blocking: build/tests/ArchUnit, docker build, gitleaks, Trivy CRITICAL (fs + image; exceptions
    only via `.trivyignore` with a comment), SBOMs, static checks.
  - Recorded only, until P19 CI: Sonar and ZAP.

## Before the first run

1. Add the new keys to the local `.env` (see `.env.example`): `SONAR_DB_USER`, `SONAR_DB_PASSWORD`,
   `SONAR_ADMIN_PASSWORD` and an empty `SONAR_TOKEN=`.
   - `SONAR_ADMIN_PASSWORD` must meet SonarQube's policy (12+ characters, upper, lower, digit,
     special).
   - `sonar-scan.ps1` writes `SONAR_TOKEN` itself.
2. Docker Desktop must be running, with network access for image pulls, the Trivy DB, Maven Central
   and npm. Node/npm must be on PATH, and port 8080 free.

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p18
pwsh -NoProfile -File scripts/verify.ps1 p08
```

`verify p18` runs these steps:
1. **Static checks.**
2. **`.trivyignore` justification check.**
3. **`docker compose config`** over all ten files, with profile quality.
4. **Build, tests, and the surefire reports:** SecurityHardeningTest, RosterApiTest, CorsTest and
   DefaultProfileWiringTest, plus all ArchUnit reports.
5. **`docker build -t rota-api:p18 .`**
6. **`security-scan.ps1 -SkipImageBuild`.** Then, from the reports: gitleaks has 0 findings, both
   Trivy reports have 0 CRITICAL, and both SBOMs are CycloneDX.
7. **`sonar-scan.ps1` and `zap-baseline.ps1`.** OK when their reports exist, WARN otherwise
   (non-blocking).
8. **`verify-p18-summary.json`.**

## If something is red

- **docker build fails at `COPY --from ... snapshot-dependencies`:** that layer folder was not
  created (QUESTIONS P18 S1). Remove that COPY line.
- **gitleaks exits with code 2 or later, or writes no report:** see S3. The safe.directory or
  report-path handling in the container is the likely cause.
- **SonarQube does not get healthy:** see S6 (PostgreSQL 19 support), S7 (`vm.max_map_count`) and
  S8. Logs: `docker logs rota-sonarqube`.
- **A Trivy CRITICAL finding:** upgrade the dependency or base image (re-resolve it into
  VERSIONS.md), or add a `.trivyignore` entry with a justification comment directly above it.
- **SBOM web missing:** check `npm run sbom` in `web/` (S10).

## Files

- New:
  - Image and scanner config: `Dockerfile`, `.dockerignore`, `.trivyignore`,
    `platform/compose/quality.yml`.
  - Hardening code: `bootstrap/src/main/java/dev/rota/bootstrap/ApiHardeningFilter.java`,
    `bootstrap/src/test/java/dev/rota/bootstrap/SecurityHardeningTest.java`.
  - Docs: `docs/security/ASVS.md`, `docs/security/THREAT-MODEL.md`,
    `docs/security/reports/README.md`, `docs/adr/0005-security-quality-gates.md`.
  - Scripts: `scripts/security-scan.ps1`, `scripts/sonar-scan.ps1`, `scripts/zap-baseline.ps1`,
    `scripts/verify_p18.ps1`.
- Changed:
  - Build: `pom.xml` (pluginManagement: cyclonedx 2.9.3, sonar 5.9.0.7382; `sonar.projectKey`),
    `web/package.json` (`sbom`).
  - Error handling: `bootstrap/.../ApiExceptionHandler.java`, `bootstrap/.../ErrorResponse.java`,
    `bootstrap/src/main/resources/application.properties`, `docs/contracts/openapi/rota.yaml`.
  - Repo config: `.env.example`, `.gitignore`.
  - Scripts: `scripts/dev-up.ps1`, `scripts/dev-down.ps1`, `scripts/verify.ps1`.
  - Docs: `docs/plan/ROADMAP.md`, `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`.

## Risks / UNVERIFIED (details: QUESTIONS.md P18 S1–S12)

- Boot 4 jarmode layout (S1). Boot 4 spelling of the error and limit keys (S2); a wrong name fails
  silently.
- gitleaks, Trivy and ZAP container flags and mounts on Windows (S3, S4, S9). The Sonar web API and
  PostgreSQL 19 support (S5, S6).
- The web SBOM relies on host npm, because VERSIONS.md has no Node image (S10).
- The filter refuses previously accepted odd requests on `/api/**`: repeated parameters, values over
  256 characters, `employeeId` outside `[A-Za-z0-9_.-]`, and unusual characters in a path segment.
  The demo UI is not affected.
- `verify p18` takes long: Sonar starts a server. Its first run downloads several images.
