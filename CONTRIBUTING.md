# Contributing to Rota

Rota is a shift scheduling engine: a Java 27 / Spring Boot API with a Timefold solver, and a Next.js
demo UI. `docs/plan/STACK.md` is binding (Java backend). `AGENTS.md` has the rules for AI agents and
the phase workflow (`docs/plan/ROADMAP.md`).

## Prerequisites

| Tool | Windows (local) | Linux (CI, or a Linux workstation) |
| --- | --- | --- |
| JDK 27 | Eclipse Temurin 27 (Adoptium installer, per-user or machine) | Temurin 27 via `JAVA_HOME` or under `/usr/lib/jvm` |
| PowerShell 7 | `pwsh` | `pwsh` (preinstalled on GitHub runners) |
| Docker | Docker Desktop (Testcontainers, scanners, compose stacks) | Docker Engine with compose v2 |
| Node.js + npm | for `web/`, `e2e/` and the web SBOM | same |

Versions are pinned in `VERSIONS.md`. Do not upgrade one without recording the evidence there.

`scripts/env.ps1` finds the JDK, and every script dot-sources it. It tries these in order:
1. an existing `JAVA_HOME`, if it is JDK 27;
2. `java_home:` in `.agent/MACHINE.md` (gitignored);
3. the Adoptium folders on Windows, or `/usr/lib/jvm` on Linux.

Maven always runs through the wrapper: `mvnw.cmd` on Windows, `./mvnw` on Linux. Nothing is installed
globally.

## Run locally (Windows)

From the repo root in PowerShell 7:

```powershell
pwsh -NoProfile -File scripts/build.ps1          # jar, tests skipped
pwsh -NoProfile -File scripts/test.ps1           # all tests (needs Docker for Testcontainers)
pwsh -NoProfile -File scripts/run-api.ps1        # API on http://localhost:8080 (default profile, in-memory)
cd web; npm ci; npm run dev                      # demo UI on http://localhost:3000
```

The optional stacks (PostgreSQL, Kafka, observability, SonarQube, ...) start with
`scripts/dev-up.ps1 -Stack <name>` and stop with `scripts/dev-down.ps1 -Stack <name>`. Volumes are
always kept. Copy `.env.example` to `.env` first, and never commit `.env`.

A roadmap phase is checked with its verifier, for example `pwsh -NoProfile -File scripts/verify.ps1 p19`.
`verify.ps1` lists the supported phases.

## Reproduce every claim (verify-all)

`scripts/verify-all.ps1` runs every registered phase verifier in order. A full run takes hours (most
phases run the whole test suite), so start it detached and check on it instead of keeping a shell open:

```powershell
pwsh -NoProfile -File scripts/verify-all.ps1 -Background          # start; returns at once
pwsh -NoProfile -File scripts/verify-status.ps1                   # table, running phase + elapsed, log tail
pwsh -NoProfile -File scripts/verify-all.ps1 -Resume -Background  # continue an interrupted run
```

- **State after every phase:** `docs/verify-all.json` and `docs/verify-all.md` are rewritten atomically
  after each phase, so a killed run loses at most the phase it was in. `target/verify-all.log` has one
  timestamped line per step; each phase's output is in `.agent/verify-all/<phase>.out.txt`.
- **Status per phase:** `FRESH` (ran green now), `CACHED` (not run: a green proof with an identical cache
  key exists; the table shows the commit and time it was proven at), `FAIL`, `PENDING`.
- **Cache:** `scripts/verify-manifest.json` lists, per phase, the paths it depends on. The key is the
  content of those files, every path the phase's verify script names, the verify script itself, the global
  inputs (`VERSIONS.md`, root `pom.xml`, `scripts/env.ps1`, `scripts/verify.ps1`, `.github/workflows/`) and
  the JDK, Node and Docker versions. p18-p21 declare no paths and always run (scanner databases, clusters
  and remote chart repositories change without a commit; ADR 0019). Proofs are kept per machine in
  `target/verify-cache.json`. `-Fresh` ignores them and runs everything.
- **Selection:** `-Only p08,p27`, `-From p13`, `-Group core|platform|ai|all`. `-ContinueOnFailure` is on
  by default (the exit code is still 1 if any phase failed); `-ContinueOnFailure:$false` stops at the first
  failure.
- Between phases the compose stacks are stopped with `scripts/dev-down.ps1 -Stack all`; volumes are always
  kept, and no cluster is touched except by the p20/p21 verifiers themselves. One run at a time
  (`target/verify-all.lock`).

## Reproduce CI

Every job in `.github/workflows/ci.yml` calls the same script you can run locally. The same commands
work on Windows and on Linux (`pwsh`).

| CI job | Local command |
| --- | --- |
| `build-test-archunit` | `pwsh -NoProfile -File scripts/build.ps1`, then `scripts/test.ps1` |
| `web-typecheck-build` | in `web/`: `npm ci`, `npm run typecheck`, `npm run build` |
| `e2e-playwright` | `pwsh -NoProfile -File scripts/verify.ps1 p08` (ports 8080 and 3000 free) |
| `gitleaks` | `pwsh -NoProfile -File scripts/security-scan.ps1 -Only gitleaks` |
| `trivy` | `scripts/build.ps1`, then in pwsh: `./scripts/security-scan.ps1 -Only trivy-fs, trivy-image` |
| `sbom` | in pwsh: `./scripts/security-scan.ps1 -Only sbom-java, sbom-web` |
| `sonar-quality-gate` | `pwsh -NoProfile -File scripts/sonar-scan.ps1` (needs the `SONAR_*` keys in `.env`) |
| `zap-baseline` | `scripts/build.ps1`, then `pwsh -NoProfile -File scripts/zap-baseline.ps1` (port 8080 free) |

Notes:

- Reports are written to `docs/security/reports/`, which is gitignored. CI uploads the same files as
  workflow artifacts.
- **Sonar:** locally, `sonar-scan.ps1` keeps a persistent SonarQube in the `quality` compose stack. CI
  starts a throw-away one per run. Both use the quality gate `rota-ci` (reliability and security
  rating A on overall code; ADR 0005).
- **ZAP:** the rules that fail the scan are in `docs/security/zap-rules.tsv`. To silence a false
  positive, set that rule to `IGNORE` in a pull request, and write the justification in the PR and in
  ADR 0005.
- **Trivy:** an unavoidable CRITICAL finding goes into `.trivyignore`, with a justification comment on
  the line above. `verify p18` checks for it.
- **The workflow files:** run `actionlint` through Docker, as `verify p19` does:
  `docker run --rm -v "${PWD}:/repo" --workdir /repo rhysd/actionlint:<VERSIONS.md tag> .github/workflows/ci.yml .github/workflows/release.yml`.

## Pull requests

- Keep each pull request to one roadmap phase or one fix. Write minimal code and match the style
  around it.
- Every required check must be green (`docs/ci/BRANCH-PROTECTION.md`). The CI runs on GitHub-hosted
  runners with a read-only token, so fork PRs need no secrets.
- **New GitHub Actions or tool versions:**
  1. Resolve them first and record the evidence in `VERSIONS.md` (tag and full commit SHA for an
     action).
  2. Pin the action by that SHA, with the tag as a comment.
  3. `verify p19` rejects any other pin.
- Never commit secrets, `.env`, or absolute paths from your machine.

## Releases

Push a tag `v<major>.<minor>.<patch>`. `.github/workflows/release.yml` then does three things:
1. builds the image and pushes it to `ghcr.io/<owner>/<repo>:<tag>`;
2. signs it keyless with cosign;
3. attaches the Java CycloneDX SBOM as an attestation.

## Security

Report vulnerabilities privately, as described in `SECURITY.md`. Do not report them in public issues.
