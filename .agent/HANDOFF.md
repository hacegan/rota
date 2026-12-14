# Handoff — P28 showcase (company Claude sandbox → local Windows)

Date: 2026-12-14. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox; nothing was
compiled, run, rendered or committed. UNVERIFIED items: `.agent/QUESTIONS.md` P28 S1-S3; decisions D1-D5.

## What changed

- **README.md** (new): hook, five bullets, three Windows commands + RAM, one Mermaid diagram, "Where to
  look", honest limits (monolith, cassette, MinIO, synthetic, small fixtures, no login), badges.
- **Coverage:** `docs/coverage.json` + `docs/COVERAGE.md` (60 rows), `scripts/check-coverage.ps1`.
- **Docs:** `docs/interview.md` (20 Q&A), `docs/architecture.md` (5 Mermaid views), `docs/DEMO.md`,
  `CHANGELOG.md` (1.0.0), ADR 0018.
- **Demo GIF:** `e2e/tests/demo.spec.ts` writes 5 viewport frames to `docs/demo/frames/` (gitignored; no
  assertion changed); `scripts/make-demo-gif.ps1` + `scripts/demo-gif/` (dev-only gifenc 1.0.3 + upng-js
  2.1.0) write `docs/demo/rota-demo.gif`, under 2 MB or fail.
- **Release:** `release.yml` builds both SBOMs and a new `github-release` job (only job with
  `contents: write`) creates the GitHub Release with the tag's CHANGELOG section and both SBOMs. cosign and
  SHA pins untouched. `verify_p19.ps1` "perms" checks the two jobs separately.
- **`scripts/verify-all.ps1`** + `scripts/verify_p28.ps1` (registered as p28). ROADMAP: P28 added, old
  P28 renamed P32.

## Run (local Windows, after the PR is merged)

```powershell
git switch main
git pull --rebase origin main
pwsh -NoProfile -File scripts/verify.ps1 p08 *> .agent/verify_p08.out.txt; $LASTEXITCODE | Out-File .agent/verify_p08.exit.txt
pwsh -NoProfile -File scripts/make-demo-gif.ps1 *> .agent/make_demo_gif.out.txt; $LASTEXITCODE | Out-File .agent/make_demo_gif.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p28 *> .agent/verify_p28.out.txt; $LASTEXITCODE | Out-File .agent/verify_p28.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p19 *> .agent/verify_p19.out.txt; $LASTEXITCODE | Out-File .agent/verify_p19.exit.txt
```

Ports 8080 and 3000 must be free for p08. Docker must run for p28 (actionlint) and p19.
`make-demo-gif.ps1` runs `npm install` the first time and writes `scripts/demo-gif/package-lock.json`:
commit that file. Open `docs/demo/rota-demo.gif` and check it shows the repair (frames 01-05, docs/DEMO.md).

Optional, long (hours; the one command behind every claim):
`pwsh -NoProfile -File scripts/verify-all.ps1` -> `docs/verify-all.json`, `docs/verify-all.md`.

On all exit 0: STATE → P28 DONE, commit on a branch `chore: local verify P28 [P28]` with
`docs/demo/rota-demo.gif`, `scripts/demo-gif/package-lock.json`, `.agent/STATE.md` (and
`docs/verify-all.*` if run), merge through a PR. Then tag `v1.0.0` to exercise the release job (S1).

If something fails, send the out file of the failing step. Mechanical fixes only (AGENTS.md); never
loosen a check to pass. If the GIF is over 2 MB even at half size, stop and report (S3).
