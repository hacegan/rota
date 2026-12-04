# Handoff — P19 CI/CD on GitHub Actions, redo (company Claude sandbox → local Windows)

Date: 2026-12-04. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, linted, committed or pushed, and no git or docker command was run.

**Why there is a redo.** The first P19 run (commit `2b81044`) delivered no workflow: the sandbox's
remote tools refuse `.github/` as a protected path. The workflows are now **staged in
`platform/ci/`**, and local must move them. Every file of this redo was written to the device, then
staged back and read again (AGENTS.md hard rule 8).

## 1. Move the workflows (exact commands, repo root, PowerShell)

```powershell
git pull --rebase origin main
New-Item -ItemType Directory -Force .github/workflows | Out-Null
git mv platform/ci/ci.yml .github/workflows/ci.yml
git mv platform/ci/release.yml .github/workflows/release.yml
git status --short .github platform/ci
```

Expected `git status`: `R  platform/ci/ci.yml -> .github/workflows/ci.yml`, and the same for
`release.yml`. `platform/ci/` is then empty; git does not track empty folders.

Size check after the move (bytes as written by the sandbox, LF line endings):

```powershell
(Get-Item .github/workflows/ci.yml).Length        # 9872
(Get-Item .github/workflows/release.yml).Length   # 3061
```

If `.gitattributes` turns them into CRLF on checkout, each file grows by its number of lines. That
is fine.

## 2. Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p19
pwsh -NoProfile -File scripts/verify.ps1 p08
pwsh -NoProfile -File scripts/verify.ps1 p16   # port probe changed (Get-NetTCPConnection -> TCP connect)
pwsh -NoProfile -File scripts/verify.ps1 p17   # same change
```

`verify p19` steps:
1. **placement:** FAIL while the workflows are still in `platform/ci/`;
2. **static**, **pins**, **runners** (`ubuntu-latest` passes), **perms**, **ci**, **release**;
3. **xplat:** the detector self-test, Windows-only tools only behind `$IsWindows` in every script,
   `Invoke-Mvnw`, no backslash paths;
4. **actionlint** (docker), **protect** (self-test), build, test, reports, ArchUnit.

## 3. Commit, push, CI

1. Commit the moved workflows together with the redo files (company PowerShell, or local).
2. Push. The first `ci.yml` run on `main` must be green. Check the artifacts, in particular
   `sonar-quality-gate.json` (gate `rota-ci`) and `zap-baseline.json`.
3. `gh auth login` (admin on the repo).
4. `pwsh -NoProfile -File scripts/apply-branch-protection.ps1 -DryRun`, then without `-DryRun`.
5. Optional:
   - enable private vulnerability reporting, which SECURITY.md relies on;
   - after the first `v*` tag, make the GHCR package public if wanted.

Do not mark P19 DONE until all of these hold:
1. `verify p19` exits 0;
2. `verify p08` stays green;
3. the first `ci.yml` run on GitHub is green.

**Still open:** Node is not in VERSIONS.md. ci.yml has `NODE_VERSION: '26'` (QUESTIONS P19 U2).
Resolve a Node row with evidence and update ci.yml.

## What changed in this redo

- **New:**
  - `platform/ci/ci.yml`: 8 jobs = the required checks, `runs-on: ubuntu-latest`, actions pinned to
    the VERSIONS.md SHAs, `contents: read`, concurrency with cancel-in-progress, Maven and npm
    caches, report artifacts, Temurin 27 via setup-java;
  - `platform/ci/release.yml`: on `v*` tags, ghcr.io with `GITHUB_TOKEN`, cosign keyless sign plus
    an SBOM attestation; job permissions `contents: read`, `packages: write`, `id-token: write`.
- **`scripts/verify_p19.ps1`:**
  - a `placement` check;
  - the `xplat` false positive on `dev-up.ps1:118` is fixed. The detector now looks only at Join-Path
    arguments, path parameters and path-variable assignments, and self-tests first.
  - the Windows-only-tool rule covers every script (QUESTIONS V9).
- **Scripts:**
  - `run-api.ps1`, `run-api-postgres.ps1`: `Invoke-Mvnw`, `/` paths;
  - `verify_p16.ps1`, `verify_p17.ps1`: TCP port probe;
  - `env.ps1`: the Adoptium path uses `/`.
- **Docs:** `AGENTS.md` (rule 8), ADR 0005 (decision line and staging note), `.agent/STATE.md`,
  `.agent/QUESTIONS.md` (U3 `ubuntu-latest`, V8, V9).
- **Unchanged from the first P19 run** (already on disk):
  - `scripts/apply-branch-protection.ps1`, `docs/ci/BRANCH-PROTECTION.md`;
  - `SECURITY.md`, `CONTRIBUTING.md`;
  - `docs/security/zap-rules.tsv`;
  - `security-scan.ps1`, `sonar-scan.ps1`, `zap-baseline.ps1`, `build.ps1`, `test.ps1`, `dev-up.ps1`,
    `dev-down.ps1`, `verify.ps1`.

## If something is red

- **placement FAIL:** run section 1.
- **xplat FAIL "detector self-test":** the detector's regex is wrong. Do not delete the cases; fix
  the detector (a semantic change, for Opus).
- **xplat FAIL naming a script and a line:** a real Windows-only call or backslash path. Fix the
  script.
- **actionlint:** fix the reported line. Never unpin an action.
- **`setup-java` cannot resolve `27.0.1`:** try `'27'` (U1).
- **Permission denied on `docs/security/reports` in a Linux job:** U5.
- **sonar-quality-gate red:** stack health is U7, API calls are U4, and a gate ERROR is a real
  finding. Do not loosen `rota-ci` without an ADR note.
- **zap-baseline exit 1:** a FAIL rule fired. Fix it, or triage it to IGNORE with an ADR 0005
  justification.

## Risks (details: QUESTIONS.md P19 U1–U12, V1–V9)

- **The Sonar CI path has never run end to end.** The overall-code gate can be red on the first run,
  and that would be a real finding.
- **`ubuntu-latest` moves with GitHub's image updates** (U3).
- **env.ps1 prefers `JAVA_HOME` over `MACHINE.md`.**
- **The older `verify_p01`–`p18` keep backslash paths.** They run only on local Windows; PowerShell
  on Linux tolerates them in provider cmdlets.
