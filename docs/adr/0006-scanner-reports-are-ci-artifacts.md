# ADR 0006: Generated scanner reports are CI artifacts, never repository content

- Status: Proposed (P19; code written, not yet verified by a local gitleaks run or CI)
- Date: 2026-12-04
- Decision by: Samet. No history rewrite, no force push, no removed check, no changed threshold.
- Related: ADR 0005 (security and quality gates), `.gitleaks.toml`, `.gitignore` (P18 rule
  `docs/security/reports/*`)

## Context

The scanners write their output to `docs/security/reports/`: gitleaks, Trivy, the SBOMs, Sonar and
ZAP. Since P18, `.gitignore` ignores everything there except `README.md`, because reports can
contain findings, paths and identifiers. CI uploads the same files as workflow artifacts
(ADR 0005).

During P19 the local agent committed three Sonar exports with `git add -f`, in commit `1ec8b3a`
("chore: export sonar issues for P19"):
- `sonar-issues.json`;
- `sonar-hotspots.json`;
- `sonar-quality-gate.json`.

The next CI run (47309951749, head `e11f4b1`) failed in the `gitleaks` job with 5 findings:
- rule `generic-api-key`;
- file `docs/security/reports/sonar-issues.json`, commit `1ec8b3a`, lines 8, 78, 148, 192 and 242.

Each finding is the `"key": "<uuid>"` field of a Sonar issue. Local reproduced it with
`security-scan.ps1 -Only gitleaks`, exit 1.

**The findings are false positives.** A Sonar issue key is a random UUID that identifies an issue on
the SonarQube server. It grants no access and is not a credential. These keys come from a
throw-away analysis (`c627af70-f601-49f4-8198-2c9989cc4f09`) on a local server. The rule fires only
because a field named `key` holds a long token.

## Decision

1. **Generated scanner reports are never committed.** They are CI artifacts (workflow uploads) or
   local files under the gitignored `docs/security/reports/`. `git add -f` on a report is
   forbidden (AGENTS.md hard rule 9).
2. **The three Sonar exports are untracked, not deleted:** `git rm --cached` on each. The files stay
   on disk, and the `.gitignore` rule applies to them again. The exact commands are in
   `.agent/HANDOFF.md`.
3. **The 5 findings stay in history** (commit `1ec8b3a`) and are accepted through **one**
   allowlist entry in `.gitleaks.toml`.
   - **`[extend] useDefault = true`:** every built-in gitleaks rule stays active. Without it, a
     config file would replace the rule set.
   - **`targetRules = ["generic-api-key"]`:** only that rule is affected.
   - **`paths`:** only the exact file `^docs/security/reports/sonar-issues\.json$`.
   - **`regexTarget = "secret"` + `regexes`:** only the five exact anchored values below.
   - **`condition = "AND"`:** a finding is ignored only when the rule, the path and the value all
     match.

   | Line @ `1ec8b3a` | Secret (Sonar issue key) | Sonar issue |
   | --- | --- | --- |
   | 8 | `ca16d022-b2c7-4566-a82f-cfe5a89e1c9e` | java:S2077, `RosterSearch.java:97` |
   | 78 | `3a5b2146-5032-4e0b-8097-2055a21cdc7c` | java:S2077, `RosterSearch.java:113` |
   | 148 | `89916053-8e3a-40e9-9042-dc43f5eaa0c4` | java:S2789, `PostgresRosterRepository.java:47` |
   | 192 | `393fcf8e-6338-4a57-87ab-79a12a786e0f` | java:S8696, `PlanningMapper.java:121` |
   | 242 | `b3fff374-1bbc-4ef3-870c-78f5edc5ded3` | java:S8696, `PlanningMapper.java:121` |

   Any other value in that file, any other rule on that file, and the same values in any other file
   are still reported.
4. **Explicitly not allowed:**
   - excluding `docs/security/reports/` (or any directory) from gitleaks;
   - commit allowlists (`commits = ["1ec8b3a..."]`), which would hide any future finding in that
     commit;
   - stopwords;
   - `--no-git`, a shallower history scan, or removing or relaxing the `gitleaks` CI job.

## Why the history is not rewritten

- **It would cost more than it removes.** Rewriting `main` (filter-repo or BFG, then a force push)
  changes every later commit id, breaks existing clones, CI run links and the commit references in
  STATE.md, and needs a force push. AGENTS.md forbids force pushes without explicit approval, and
  Samet declined it.
- **There is no secret to contain.** Rewriting history is the remedy for a leaked credential that
  must disappear (after rotating it). Here nothing is sensitive, nothing needs rotating, and the
  repository is already public: the blob may already be cloned or cached, so a rewrite would not
  make it unknown anyway.
- **The allowlist is reviewable and minimal.** Five exact values, one file, one rule. It documents
  the false positive in the repository instead of hiding it.

## Consequences

- **The `gitleaks` CI job stays blocking, with the full rule set.** A real secret anywhere, including
  in `sonar-issues.json` at any commit, still fails the job.
- **There is one more file to review:** every future `.gitleaks.toml` entry needs the same scoping
  (rule + path + exact secret, AND) and a justification comment, and must be recorded here or in a
  later ADR.
- **If a future report is force-added again,** its findings will not match this allowlist (different
  issue keys) and CI will fail. That is intended.
- **UNVERIFIED** (`.agent/QUESTIONS.md` P19 X1–X4): the `[[allowlists]]` schema in gitleaks v8.30.1,
  auto-discovery of `.gitleaks.toml` from `--source`, and the exact `Secret` value of each finding.
  The next local `security-scan.ps1 -Only gitleaks` run settles them: it must report 0 findings,
  and it must still find a planted test secret (HANDOFF).

## Alternatives considered

- **History rewrite + force push:** rejected; see above.
- **Directory exclusion for `docs/security/reports/`:** rejected. Too broad: a real secret in a
  future report (for example a Trivy secret finding copied into a report) would be hidden.
- **Commit allowlist for `1ec8b3a`:** rejected. It would hide every rule on every file in that
  commit.
- **`.gitleaksignore` with finding fingerprints** (`commit:file:rule:line`): this would also be
  narrow, but it pins line numbers and commit ids rather than the reviewed values, and the brief asks
  for a value-plus-path-plus-rule allowlist. It stays a fallback if the `[[allowlists]]` schema
  turns out to be unsupported (QUESTIONS X1).
