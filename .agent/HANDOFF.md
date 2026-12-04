# Handoff — P19 CI/CD on GitHub Actions (company Claude sandbox → local Windows)

Date: 2026-12-04. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, linted, committed or pushed, and no git or docker command was run. P18 is
DONE (see STATE.md).

Do not mark P19 DONE until all of these hold:
1. `verify p19` exits 0;
2. `verify p08` stays green;
3. the first `ci.yml` run on GitHub is green.

ROADMAP P19 was "Observability & release"; Samet's brief replaces it. The reason is recorded in
ROADMAP P19. `CHANGELOG.md` and a versioning policy need a new phase, if they are still wanted.

## What it does

- **Cross-platform scripts.**
  - `scripts/env.ps1` finds JDK 27 in this order:
    1. `JAVA_HOME`, if its `release` file says 27;
    2. `.agent/MACHINE.md`;
    3. the Windows Adoptium folders;
    4. Linux `/usr/lib/jvm/*27*`.
  - It defines `Invoke-Mvnw`: `mvnw.cmd` on Windows, `sh ./mvnw` on Linux.
  - `build`, `test`, `security-scan` and `sonar-scan` use `Invoke-Mvnw`.
  - `security-scan`, `sonar-scan`, `zap-baseline`, `dev-up` and `dev-down` use `/` paths.
  - `zap-baseline` checks the port with a TCP connect instead of `Get-NetTCPConnection`.
- **`security-scan.ps1 -Only <steps>`** runs single gates (gitleaks, trivy-fs, trivy-image,
  sbom-java, sbom-web). The default still runs all of them, so `verify p18` is unchanged.
- **`.github/workflows/ci.yml`** runs on pull_request and on push to main. It has 8 jobs, which are
  the required checks:
  - `build-test-archunit`;
  - `web-typecheck-build`;
  - `e2e-playwright` (runs `verify p08`);
  - `gitleaks`;
  - `trivy`;
  - `sbom`;
  - `sonar-quality-gate`;
  - `zap-baseline`.

  Other settings:
  - The token is `contents: read`. Concurrency cancels in-progress runs, with Maven and npm caches.
  - Reports are uploaded as artifacts.
  - Runners: `ubuntu-24.04` only.
  - Actions are pinned by the VERSIONS.md SHAs.
- **`.github/workflows/release.yml`** runs on a `v*` tag:
  1. builds the jar and the Java SBOM;
  2. builds and pushes `ghcr.io/<owner>/<repo>:<tag>` with `GITHUB_TOKEN`;
  3. runs `cosign sign` keyless (OIDC) and `cosign attest --type cyclonedx`.

  Permissions: top level `{}`; the job has `contents: read`, `packages: write`, `id-token: write`.
- **Gates blocking in CI (ADR 0005 amended):**
  - **Sonar:** a throw-away SonarQube per run, with a generated, masked `.env`. `sonar-scan.ps1` now
    creates and selects quality gate `rota-ci`: reliability A and security A on overall code. This
    gate is also used locally.
  - **ZAP:** `docs/security/zap-rules.tsv` sets 5 rules to FAIL (10021, 10020, 10038, 10037, 90022)
    and IGNOREs 10049.
  - Locally, both stay report-only in `verify p18`.
- **Branch protection:** `scripts/apply-branch-protection.ps1` (with `-DryRun` and `-SelfTest`) and
  `docs/ci/BRANCH-PROTECTION.md`.
  - It adds the union of the existing and the 8 CI checks, and turns on strict.
  - It keeps everything else.
  - It is idempotent: it sends nothing when protection is already complete.
- **`SECURITY.md`** (private vulnerability reporting) and **`CONTRIBUTING.md`** (Windows run,
  "Reproduce CI" table, PR and pinning rules, releases).

## Before the first run

1. **Docker Desktop running.** `verify p19` pulls `rhysd/actionlint:1.7.12` and runs the
   Testcontainers tests.
2. **Node version (QUESTIONS P19 U2).** ci.yml has `NODE_VERSION: '26'`, which is not a VERSIONS.md
   row. Resolve a Node row with evidence, put it in ci.yml, then verify.

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p19
pwsh -NoProfile -File scripts/verify.ps1 p08
pwsh -NoProfile -File scripts/verify.ps1 p18   # regression: security-scan / sonar-scan / zap-baseline changed
```

`verify p19` runs these steps:
1. **static:** files, docs, ADR, zap rules, no machine paths or tokens;
2. **pins:** every `uses:` pinned to a 40-character SHA that matches VERSIONS.md;
3. **runners:** ubuntu only, never self-hosted;
4. **perms:** least privilege, no `pull_request_target`;
5. **ci:** triggers, concurrency, job names = required checks, scripts, caches, uploads;
6. **release:** tag trigger, ghcr, cosign;
7. **xplat:** Windows and Linux branches in the scripts;
8. **actionlint** (docker);
9. **protect:** the branch-protection self-test;
10. **build, test, reports and ArchUnit.**

## After local green (company PowerShell: commit and push)

1. Push. The `ci.yml` run on `main` must be green. Check the artifacts, in particular
   `sonar-quality-gate.json` (gate `rota-ci`) and `zap-baseline.json`.
2. `gh auth login` (admin on the repo).
3. `pwsh -NoProfile -File scripts/apply-branch-protection.ps1 -DryRun`, then without `-DryRun`.
4. Optional:
   - enable private vulnerability reporting (Settings, Code security), as SECURITY.md relies on it;
   - after the first `v*` tag, make the GHCR package public if wanted.

## If something is red

- **actionlint:** fix the reported line. Never unpin an action.
- **`setup-java` cannot find 27.0.1:** try `'27'` (U1).
- **A Linux job fails with "permission denied" on `docs/security/reports`:** the gitleaks or zap
  container user cannot write there (U5).
- **`sonar-quality-gate`:**
  - stack not healthy: U7, see `docker logs rota-sonarqube` in the job log;
  - API 400/404 on the gate calls: U4;
  - gate ERROR: a real reliability or security issue, see the artifact. Do not loosen `rota-ci`
    without an ADR note.
- **`zap-baseline` exit 1:** a FAIL rule was raised. That is a real header or error-disclosure issue,
  or a false positive, which is triaged to IGNORE with a justification in ADR 0005.
- **`trivy` flaky with 429 / DB download errors:** U12; re-run the job.
- **release `cosign attest` or digest empty:** U8.

## Risks / UNVERIFIED (details: QUESTIONS.md P19 U1–U12, decisions V1–V7)

- **The Sonar path has never run end to end.** Locally it had no `.env`. The overall-code gate could
  be red on the first CI run, and that would be a real finding.
- **env.ps1 now prefers `JAVA_HOME` over `MACHINE.md`.** Locally, a different JDK 27 in `JAVA_HOME`
  now wins.
- **Only the CI-used scripts are cross-platform.** The older `verify_p01`–`p18` and `run-api*.ps1` stay
  Windows-oriented.
- **Every Java CI job builds the jar itself.** No download-artifact action is pinned in VERSIONS.md.
  This costs runner time, not correctness.
- **Node version not in VERSIONS.md** (U2).
