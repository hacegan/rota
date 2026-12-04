# ADR 0005: Security and quality gates — what blocks now, what blocks in CI

- Status: Accepted (P18, verified locally 2026-12-03). Amended in P19: Sonar and ZAP now block in CI
  (code written, not yet verified).
- Date: 2026-12-03; amended 2026-12-04
- Context phase: P18; CI enforcement in P19 (`.github/workflows/ci.yml`)
- Decision in one line: **the Sonar quality gate (`rota-ci`) and the ZAP FAIL rules
  (`docs/security/zap-rules.tsv`) are blocking in CI**; locally they stay report-only.
- Workflow location: the company sandbox cannot write `.github/`, so it staged both workflows in
  `platform/ci/` (`ci.yml`, `release.yml`). They take effect only after local moves them with
  `git mv` into `.github/workflows/` (`.agent/HANDOFF.md`); `verify p19` fails until then.

## Context

P18 adds a container image, app hardening and a set of scanners:
- gitleaks;
- Trivy (filesystem and image);
- CycloneDX SBOMs for Java and web;
- a SonarQube analysis;
- an OWASP ZAP baseline.

In P18 there was no CI yet, so everything ran locally through `scripts/verify.ps1 p18`, on a developer
machine, with Docker and the network.

The tools differ in two ways that matter for gating: whether a red result is deterministic and
actionable now, and what the tool needs in order to run.

- gitleaks, Trivy and the SBOM generators are fast, stateless `docker run` / Maven / npm calls. A
  red result points at one concrete item: a committed secret, a CRITICAL CVE, or a missing SBOM.
- SonarQube needs a server with its own database, an admin bootstrap and a token, and minutes of
  start-up. Its quality gate needs a baseline, which a first analysis on a new server does not
  have, and its default rules have not been tuned for this code base.
- The ZAP baseline is passive. Against a JSON API without links it sees little beyond the target URL
  (ASVS.md). Its rules were written for web pages, so its first results are expected to be mostly
  noise to triage.

Blocking a local verify on a gate that is not yet calibrated would either keep P18 red for reasons
unrelated to the change, or push people to weaken the gate ad hoc. Neither is acceptable.

## Decision

### Blocking locally (`verify_p18.ps1`) and in CI

| Gate | Rule | CI job |
| --- | --- | --- |
| Build + all tests + ArchUnit | green, incl. `SecurityHardeningTest` | `build-test-archunit` |
| Web | `npm run typecheck` and `npm run build` | `web-typecheck-build` |
| P08 E2E | `scripts/verify.ps1 p08` green | `e2e-playwright` |
| Docker build | `Dockerfile` builds from the built jar | `trivy` (builds the image it scans) |
| gitleaks | zero findings over the git history | `gitleaks` |
| Trivy fs + image | zero CRITICAL findings; an exception only in `.trivyignore`, with a justification comment that verify checks | `trivy` |
| SBOM | `sbom-java.json` and `sbom-web.json` exist and are CycloneDX | `sbom` |
| Static checks | VERSIONS.md images, plugin versions and action SHAs; non-root image; no secrets or absolute machine paths in tracked files; least-privilege workflows | local `verify p18` / `verify p19` |

### Recorded locally, blocking in CI (P19)

| Gate | Local `verify_p18` | CI (`.github/workflows/ci.yml`) |
| --- | --- | --- |
| SonarQube quality gate | `sonar-scan.ps1` writes `sonar-quality-gate.json`; OK when the report exists, WARN otherwise | job `sonar-quality-gate`: `sonar-scan.ps1` must exit 0, i.e. quality gate `rota-ci` is OK |
| ZAP baseline | `zap-baseline.ps1` writes HTML + JSON; OK when the reports exist, WARN otherwise | job `zap-baseline`: `zap-baseline.ps1` must exit 0, i.e. no rule set to FAIL in `docs/security/zap-rules.tsv` was raised |

All eight CI jobs are required status checks on `main` (`docs/ci/BRANCH-PROTECTION.md`,
`scripts/apply-branch-protection.ps1`).

#### P19 amendment: how the two gates are made meaningful in CI

The P18 text assumed a persistent Sonar project with history in CI. P19 does not have one. The
repository is public and uses no repository secrets, so fork pull requests run every check. That
excludes a hosted Sonar service that needs a token secret. Instead, each CI run starts a throw-away
SonarQube from `platform/compose/quality.yml`, the same VERSIONS.md image as locally. Its credentials
are generated in the job and masked.

- **Sonar quality gate `rota-ci`.** A fresh server has no new-code baseline, and Community Edition
  analyses neither pull requests nor branches, so the default "new code" conditions would never be
  evaluated. `sonar-scan.ps1` therefore creates and selects its own gate `rota-ci`, with two
  conditions on **overall** code:
  - reliability rating A;
  - security rating A.

  It uses the MQR metric keys, with the classic keys as a fallback (QUESTIONS.md P19 U4). The gate is
  idempotent, and the same gate is used locally, so a local run reproduces CI. Maintainability,
  coverage and duplication are not gated: there is no coverage report yet, and smells need tuning
  first.
- **ZAP FAIL rules.** Without a rules file, `zap-baseline.py` treats every rule as WARN and never
  fails. `docs/security/zap-rules.tsv` (passed with `-c`) sets five rules to FAIL, all of them
  guarantees of `ApiHardeningFilter` / `ApiExceptionHandler`:
  - 10021 X-Content-Type-Options;
  - 10020 anti-clickjacking;
  - 10038 CSP;
  - 10037 X-Powered-By;
  - 90022 application error disclosure.

  It sets one rule to IGNORE: 10049 "Non-Storable Content". `Cache-Control: no-store` on `/api/**` is
  intended (P18 T3), and the P18 local run reported this rule as WARN.

  Every other rule stays WARN. A new FAIL or IGNORE entry needs a pull request, with its
  justification recorded here.

### Not gated (yet)

- **Trivy HIGH/MEDIUM:** reported in the JSON, not blocking.
- **Licence policy on the SBOM.**
- **Sonar maintainability, coverage, duplication, hotspots** (see above).

Image signing and the SBOM attestation are done by `release.yml` (cosign keyless). They run on `v*`
tags and are not a pull request gate.

## Consequences

- **Gates block from the start:** a committed secret or an unpatched CRITICAL dependency fails P18
  locally and every pull request in CI. The fix is clear: remove or rotate the secret, upgrade the
  dependency, or add a justified `.trivyignore` entry.
- **Sonar and ZAP block in CI** with explicit rules (`rota-ci`, `zap-rules.tsv`). Locally they stay
  report-only, so a SonarQube start-up problem on a laptop does not block unrelated work.
- **Exceptions are explicit and reviewable:** `.trivyignore` and `zap-rules.tsv`, with comments here.
  Reports stay out of git (`docs/security/reports/*`), and CI uploads them as artifacts.
- **Cost:** every CI run starts SonarQube and pulls the scanner images. The Sonar job takes several
  minutes.
- **Uncertain flags:** those not yet confirmed on a runner are listed as UNVERIFIED in
  `.agent/QUESTIONS.md` (P18 S*, P19 U*). The first green CI run confirms or corrects them.

## Alternatives considered

- **Everything blocking from P18 on, locally.** Rejected: an uncalibrated Sonar gate and a noisy ZAP
  baseline would block for the wrong reasons; see Context.
- **Everything report-only until CI.** Rejected: secrets and CRITICAL CVEs are unambiguous, and
  detecting them is cheap.
- **Hosted Sonar service with a token secret (P19).** Rejected for now:
  - fork pull requests get no secrets, so the gate could not be required;
  - it adds an external account.

  It can replace the throw-away server later. With a real new-code baseline, the gate could then
  move to "new code" conditions.
- **Marketplace actions for gitleaks, Trivy, ZAP and Sonar (P19).** Rejected: they would be more
  third-party code to pin and trust, and they would diverge from the local scripts. CI calls the
  same scripts with the VERSIONS.md images.
- **Docker socket mount for the Trivy image scan.** Rejected in favour of `docker save` +
  `trivy image --input`: there is no socket path that differs per OS, and the scanner gets no
  daemon access.
