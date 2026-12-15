# Handoff — P28 addendum: verify-all tooling (company Claude sandbox → local Windows)

Date: 2026-12-15. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox; nothing was
compiled, run or committed. UNVERIFIED items: `.agent/QUESTIONS.md` P28 V1-V4; decisions D9-D11.
P28 stays **not DONE** until one full verify-all is green (FRESH or CACHED on every phase, no FAIL).

## What changed

- **`scripts/verify-all.ps1`** rewritten: `-Resume`, `-Fresh`, `-From pNN`, `-Only list`,
  `-Group core|platform|ai|all`, `-ContinueOnFailure` (on), `-Background`. State written atomically to
  `docs/verify-all.json` + `.md` after every phase; `target/verify-all.log`; console `[n/total] pNN ... OK`.
  One run at a time (`target/verify-all.lock`). Stops stacks with `dev-down.ps1 -Stack all` between
  executed phases; never deletes volumes; never touches a cluster.
- **`scripts/verify-manifest.json`**: group + path globs per phase. p18-p21 declare none and always run.
- **`scripts/verify-status.ps1`**: instant table, running phase + elapsed, log tail. Starts nothing.
- **Istio:** ADR 0019 (chart repo moved to `https://blob.istio.io/istio-release/charts`, never cache remote
  inputs) + ADR 0008 amendment; VERSIONS.md amendment kept as written.
- `verify_p28.ps1` verify-all check extended (manifest = registry, p18-p21 never cached, status script
  starts nothing). No phase verifier changed. Docs: CONTRIBUTING, DEMO, README sentence.

## Run (local Windows, after the PR is merged)

Use an ordinary PowerShell window if the agent shell has a time limit.

```powershell
git switch main
git pull --rebase origin main
pwsh -NoProfile -File scripts/dev-down.ps1 -Stack all
kind get clusters
pwsh -NoProfile -File scripts/verify.ps1 p28 *> .agent/verify_p28.out.txt; $LASTEXITCODE | Out-File .agent/verify_p28.exit.txt
pwsh -NoProfile -File scripts/verify-all.ps1 -Fresh -Background
pwsh -NoProfile -File scripts/verify-status.ps1
```

- `kind get clusters` must print nothing (else `scripts/k8s-down.ps1`, which deletes only `rota`).
- `-Fresh` on this first run: earlier attempts recorded nothing in the new format, and a full fresh run is
  the evidence P28 DONE needs. Check progress with `verify-status.ps1` as often as you like.
- If the run dies (shell, reboot): `pwsh -NoProfile -File scripts/verify-all.ps1 -Resume -Background`.
  Do not edit files while it runs: a changed tree makes -Resume re-run phases (correctly).
- Quick self-test of the tooling before the long run (optional, ~2 min):
  `pwsh -NoProfile -File scripts/verify-all.ps1 -Only p01` then the same again: the second must show
  `CACHED (proven at <sha> <time>)`, and `-Only p01 -Fresh` must show `OK` again.

On a complete run with no FAIL: STATE -> P28 DONE (with `docs/verify-all.md` as the evidence), commit on a
branch `chore: full regression green, coverage complete [P28]` with `docs/verify-all.json`,
`docs/verify-all.md`, `.agent/STATE.md`, and merge through a PR. If a phase fails, send its
`.agent/verify-all/<phase>.out.txt` and the tail of `target/verify-all.log`. Mechanical fixes only;
never loosen a gate or a test.
