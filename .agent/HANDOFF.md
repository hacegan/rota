# Handoff — P19 gitleaks false positive (company Claude sandbox → local Windows)

Date: 2026-12-04. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was run, scanned, committed or pushed.

**Where P19 stands.**
- The Sonar gate is green, locally and in CI.
- `ci.yml` run 47309951749 (head `e11f4b1`) failed only in **gitleaks**: 5 `generic-api-key`
  findings in `docs/security/reports/sonar-issues.json` at commit `1ec8b3a`.
- The findings are Sonar issue UUIDs, in a report that was force-added (`git add -f`) against the
  P18 policy.

**Samet's decision:** no history rewrite, no force push, no removed check, no threshold change.
Untrack the reports and add a narrow allowlist.

## What was written

- **`.gitleaks.toml` (new):**
  - `[extend] useDefault = true` (the full built-in rule set);
  - ONE `[[allowlists]]` entry = rule `generic-api-key` **AND** path
    `^docs/security/reports/sonar-issues\.json$` **AND** one of 5 exact anchored secret values
    (`regexTarget = "secret"`);
  - a justification comment per entry.

  No directory exclusion, no commit allowlist.
- **`docs/adr/0006-scanner-reports-are-ci-artifacts.md` (new):** the decision, the false-positive
  evidence, the exact allowlist scope, and why the history rewrite was rejected.
- **`AGENTS.md`:** hard rule 9 (no `git add -f` of scanner reports; narrow, justified allowlists).
- **`.agent/QUESTIONS.md` P19 X1–X4:** the schema is UNVERIFIED for gitleaks v8.30.1, plus
  fallbacks, config discovery, where the values came from, and the probe.
- **Unchanged:** `.gitignore` (already ignores `docs/security/reports/*` except README),
  `scripts/security-scan.ps1`, `.github/workflows/ci.yml`, the gitleaks pin.

## Local steps (repo root, PowerShell, in this order)

### 1. Pull and untrack the generated reports (the files stay on disk)

```powershell
git pull --rebase origin main
git rm --cached docs/security/reports/sonar-issues.json
git rm --cached docs/security/reports/sonar-hotspots.json
git rm --cached docs/security/reports/sonar-quality-gate.json
git ls-files docs/security/reports        # expected: only docs/security/reports/README.md
Test-Path docs/security/reports/sonar-issues.json   # expected: True (kept locally, now ignored)
git status --short docs/security/reports  # expected: D for the 3 files, and no "??" (they are ignored)
```

Do not delete the files from disk. Do not `git add -f` anything under `docs/security/reports/`
(AGENTS.md rule 9).

### 2. Confirm the 5 allowlisted values (QUESTIONS X3)

The company sandbox could not read `.agent/gitleaks-ci/gitleaks.json`; it is not on that device. It
took the values from the same analysis' `sonar-issues.json`, at the finding lines.

```powershell
(Get-Content .agent/gitleaks-ci/gitleaks.json -Raw | ConvertFrom-Json) | Select-Object -Property StartLine, Secret
```

Expected, by line:
- 8 → `ca16d022-b2c7-4566-a82f-cfe5a89e1c9e`
- 78 → `3a5b2146-5032-4e0b-8097-2055a21cdc7c`
- 148 → `89916053-8e3a-40e9-9042-dc43f5eaa0c4`
- 192 → `393fcf8e-6338-4a57-87ab-79a12a786e0f`
- 242 → `b3fff374-1bbc-4ef3-870c-78f5edc5ded3`

If a value differs, put the reported one into `.gitleaks.toml`, as an exact anchored value. Never
widen the regexes.

### 3. gitleaks with the config, then the narrowness probe

```powershell
pwsh -NoProfile -File scripts/security-scan.ps1 -Only gitleaks   # expected: exit 0, "no leaks"
```

Probe (proves the default rules still run and the allowlist covers nothing else). It scans a temp
folder with a fresh random UUID under a `key` field. The value is generated at run time, so no fake
secret is ever written into the repo.

```powershell
$probe = Join-Path ([IO.Path]::GetTempPath()) 'rota-gitleaks-probe'
New-Item -ItemType Directory -Force $probe | Out-Null
$fake = [guid]::NewGuid().ToString()
Set-Content (Join-Path $probe 'probe.json') ('{ "key": "' + $fake + '" }')
docker run --rm -v "${probe}:/probe:ro" -v "${PWD}/.gitleaks.toml:/cfg/gitleaks.toml:ro" `
  zricethezav/gitleaks:v8.30.1 dir /probe --config /cfg/gitleaks.toml --no-banner --exit-code 1
"probe exit: $LASTEXITCODE"   # expected: 1 (one generic-api-key finding)
Remove-Item -Recurse -Force $probe
```

If `dir` is unknown in v8.30.1, use `detect --no-git --source /probe` instead (QUESTIONS X4).

### 4. Verify, commit, push

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p19
```

Commit:
- the untracking (the 3 `git rm --cached`);
- `.gitleaks.toml`;
- `docs/adr/0006-scanner-reports-are-ci-artifacts.md`;
- `AGENTS.md`;
- `.agent/STATE.md`, `HANDOFF.md`, `QUESTIONS.md`.

Push. `ci.yml` must be **8/8 green**, gitleaks included. Only then:
1. mark P19 DONE;
2. run `pwsh -NoProfile -File scripts/apply-branch-protection.ps1 -DryRun`, then without `-DryRun`.

## If gitleaks is still red

- **The same 5 findings:**
  1. the config was not loaded (X2): look for the config path in the gitleaks log. If it was not
     picked up, add `--config /repo/.gitleaks.toml` in `security-scan.ps1` (a mechanical fix);
  2. or the schema keys were ignored (X1): use the per-rule `[[rules.allowlists]]` fallback with the
     same scope;
  3. or the values differ (step 2).
- **A config load error:** a schema problem (X1). Use the same fallbacks; never a path-only or a
  commit allowlist.
- **A new finding elsewhere:** a real finding. Handle it on its own merits.

## Risks

- **The `[[allowlists]]` schema is unconfirmed for v8.30.1.** It fails safe: the job stays red, it
  does not open.
- **The allowlisted values come from the same analysis, not from the CI artifact** (X3). Step 2
  confirms them.
- **The 5 UUIDs stay in public history (`1ec8b3a`).** They are not secrets (ADR 0006).
