# ADR 0005: Security and quality gates — what blocks now, what blocks in CI

- Status: Proposed (P18, code written, not yet verified locally)
- Date: 2026-12-03
- Context phase: P18; follow-up in P19 (CI)

## Context

P18 adds a container image, app hardening and a set of scanners:
- gitleaks;
- Trivy (filesystem and image);
- CycloneDX SBOMs for Java and web;
- a SonarQube analysis;
- an OWASP ZAP baseline.

There is no CI yet. Everything runs locally through `scripts/verify.ps1 p18`, on a developer machine,
with Docker and the network.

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

### Blocking now (local `verify_p18.ps1`; any failure fails the phase)

| Gate | Rule | Why now |
| --- | --- | --- |
| Build + all tests + ArchUnit | green, incl. `SecurityHardeningTest` | existing contract; hardening must not break behaviour (P08 E2E stays green) |
| Docker build | `Dockerfile` builds from the built jar | the image is a P18 deliverable and the input of the image scan |
| gitleaks | zero findings over the git history | a leaked secret is never acceptable and is cheap to detect |
| Trivy fs + image | zero CRITICAL findings | CRITICAL means fix or justify; an exception is only allowed in `.trivyignore`, with a written justification comment that verify checks |
| SBOM | `sbom-java.json` and `sbom-web.json` exist and are CycloneDX | deterministic; needed for any later supply-chain check |
| Static checks | VERSIONS.md images and plugin versions, non-root image, no secrets in the image or in tracked files, no absolute machine paths, `.trivyignore` justifications | cheap, deterministic, guard the rules of AGENTS.md |

### Recorded now, blocking in CI (P19)

| Gate | P18 behaviour | P19 CI behaviour |
| --- | --- | --- |
| SonarQube quality gate | `scripts/sonar-scan.ps1` writes `sonar-quality-gate.json`; verify is OK when the report exists (status recorded), WARN otherwise | quality gate status must be OK (new-code conditions) on every pull request |
| ZAP baseline | `scripts/zap-baseline.ps1` writes HTML + JSON; verify is OK when the reports exist, WARN otherwise | no FAIL rules; triaged false positives go into a committed ZAP rules file |

Why these two wait for CI:
1. **Baseline:** CI holds a persistent Sonar project with history, so "new code" conditions are
   meaningful. A first local run has no baseline.
2. **Tuning:** the first recorded P18 reports let us tune the Sonar quality profile and the ZAP
   rules (for example ignoring HTML-only rules for a JSON API) before they can fail a build.
3. **Environment:** CI runs with a known, sized environment. Locally, a SonarQube start-up failure
   (memory, a WSL `vm.max_map_count` setting, an image quirk) would otherwise block unrelated work.

### Not gated (yet)

- **Trivy HIGH/MEDIUM:** reported in the JSON, not blocking. To revisit in P19 once the CRITICAL
  baseline is clean.
- **Image signing, provenance, licence policy on the SBOM:** later phases.

## Consequences

- **Gates block from the start:** a committed secret or an unpatched CRITICAL dependency fails P18
  immediately, and the fix is clear: remove or rotate the secret, upgrade the dependency, or add a
  justified `.trivyignore` entry.
- **Sonar and ZAP evidence exists from P18 on** without holding the phase hostage. P19 must turn them
  into hard gates; the ROADMAP P19 entry records this.
- **Exceptions are explicit and reviewable:** `.trivyignore` with comments. Reports stay out of git
  (`docs/security/reports/*`).
- **Verify needs more than before:** Docker, network access for pulls and the Trivy DB, npm, and port
  8080 free for ZAP.
- **Uncertain flags:** the tool flags not yet confirmed on this machine are listed as UNVERIFIED in
  `.agent/QUESTIONS.md` (P18). The first local verify confirms or corrects them.

## Alternatives considered

- **Everything blocking now.** Rejected: an uncalibrated Sonar gate and a noisy ZAP baseline would
  block for the wrong reasons; see Context.
- **Everything report-only until CI.** Rejected: secrets and CRITICAL CVEs are unambiguous, and
  detecting them is cheap. Waiting would allow them in for a whole phase.
- **Docker socket mount for the Trivy image scan.** Rejected in favour of `docker save` +
  `trivy image --input`: there is no socket path that differs per OS, and the scanner gets no
  daemon access.
