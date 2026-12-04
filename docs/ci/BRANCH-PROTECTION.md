# Branch protection for `main` (P19)

`main` must only move when the CI gates of `.github/workflows/ci.yml` are green. The checks are
applied by `scripts/apply-branch-protection.ps1` through the GitHub CLI (`gh api`), so the setting is
code-reviewed and repeatable instead of being clicked together.

## Required status checks

The check names are the job names in `ci.yml`. The script lists them in `$RequiredChecks`, and
`verify p19` fails if the two lists differ.

| Check | What it proves | Blocking rule |
| --- | --- | --- |
| `build-test-archunit` | `scripts/build.ps1` + `scripts/test.ps1` (all modules, Testcontainers, ArchUnit) | any compile error or red test |
| `web-typecheck-build` | `npm ci`, `npm run typecheck`, `npm run build` in `web/` | any type or build error |
| `e2e-playwright` | `scripts/verify.ps1 p08` (real API + web app, Chromium) | any failed E2E test |
| `gitleaks` | `security-scan.ps1 -Only gitleaks` over the full git history | any finding |
| `trivy` | `security-scan.ps1 -Only trivy-fs, trivy-image` | any CRITICAL (exceptions only in `.trivyignore`, with a justification) |
| `sbom` | `security-scan.ps1 -Only sbom-java, sbom-web` | an SBOM missing or not CycloneDX |
| `sonar-quality-gate` | `scripts/sonar-scan.ps1` on a throw-away SonarQube, gate `rota-ci` | gate status not OK |
| `zap-baseline` | `scripts/zap-baseline.ps1` with `docs/security/zap-rules.tsv` | any rule marked FAIL raised |

"Require branches to be up to date before merging" (`strict`) is turned on, so a pull request is
re-checked against the current `main` before it merges.

The release workflow (`release.yml`, tags `v*`) is not a required check: it runs after the merge.

## Apply

1. Push the P19 workflows and let `ci.yml` run once on `main`. GitHub only offers check names it has
   seen.
2. Sign in the GitHub CLI with an account that has admin rights on the repository: `gh auth login`.
3. Preview, then apply (Windows PowerShell or Linux `pwsh`, from the repo root):

   ```powershell
   pwsh -NoProfile -File scripts/apply-branch-protection.ps1 -DryRun
   pwsh -NoProfile -File scripts/apply-branch-protection.ps1
   ```

   `-Repo owner/name` and `-Branch` override the defaults (the current repo, `main`).

## What the script guarantees

- **Idempotent:** if `main` already requires every check with `strict` on, it sends nothing. Running
  it twice changes nothing the second time.
- **Never weakens:** it reads the current protection first and writes back the union.
  - Required checks: existing checks stay, with their `app_id`; the CI checks are added.
  - Kept as they are: `enforce_admins`, pull request review rules (approvals, stale-review dismissal,
    code-owner reviews, dismissal restrictions, bypass lists), push restrictions, linear history,
    force-push and deletion settings, conversation resolution, branch lock and fork syncing.
  - On an unprotected branch these start from the GitHub defaults: force pushes and deletions off,
    no review requirement, admins not enforced.
- Self-tested without network by `scripts/apply-branch-protection.ps1 -SelfTest`, which `verify p19`
  runs.

## Deliberately not set by the script (decide by hand)

- **Enforce for administrators.** Off by default. The company PowerShell workflow pushes straight to
  `main` (AGENTS.md); with admins enforced, every direct push would need green checks first. Turn
  it on once all changes go through pull requests.
- **Required reviews.** A single-maintainer repository cannot approve its own pull requests.
- **Signed commits** and **private vulnerability reporting** (`SECURITY.md`) are repository settings.

## Fork pull requests

The repository is public. `ci.yml` runs on `pull_request` (never `pull_request_target`), with a
read-only token and no repository secrets, on GitHub-hosted runners only. A fork PR therefore runs
every required check without access to secrets or to a self-hosted machine. The Sonar job generates
its throw-away credentials inside the job.
