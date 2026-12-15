# Reproduce the demo

The GIF in the README is not drawn by hand. It is five screenshots taken by the browser test while it runs
the real sick-call repair against the real API and solver, then stitched together.

Windows, PowerShell, a JDK and Node.js; ports 8080 and 3000 free. No Docker needed.

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p08      # builds, starts API + web, runs Playwright, writes docs/demo/frames/
pwsh -NoProfile -File scripts/make-demo-gif.ps1   # frames -> docs/demo/rota-demo.gif (under 2 MB)
Start-Process docs/demo/rota-demo.gif             # look at it
```

The first run downloads npm packages and a Chromium build for Playwright, which takes a few minutes.

## What the frames show

| Frame | Moment |
| --- | --- |
| `01-start` | The demo page before anything runs. |
| `02-requested` | Right after pressing **Sick repair**: the API repairs the published `fixtures/sick` roster. |
| `03-repaired` | The week grid with the repaired roster and its score. |
| `04-changed-cell` | The one changed seat, highlighted: S06#0 moved from E2 to E3. |
| `05-changes` | The change list: `S06#0: E2 → E3 (reassigned)`. |

The same test asserts every one of those facts (`e2e/tests/demo.spec.ts`), so a GIF can only be produced
from a run where they hold.

## Notes

- `scripts/make-demo-gif.ps1` is dev-only. It installs `gifenc` and `upng-js` (pinned in `VERSIONS.md`)
  into `scripts/demo-gif/node_modules`; the web app gets no new dependency.
- Frames are gitignored; only `docs/demo/rota-demo.gif` is committed. If the GIF would be over 2 MB, the
  script halves the frames once and fails if that is still too big.
- To try the UI by hand instead, follow "Run it" in the README and press **Sick repair**.

## Beyond the demo: every claim

The demo proves one flow. To rerun every phase's verifier (hours; Docker needed), start it detached and
check on it:

```powershell
pwsh -NoProfile -File scripts/verify-all.ps1 -Background           # start, returns at once
pwsh -NoProfile -File scripts/verify-status.ps1                    # per-phase table, running phase, log tail
pwsh -NoProfile -File scripts/verify-all.ps1 -Resume -Background   # continue after an interruption
```

Only the demo phase, without the rest: `pwsh -NoProfile -File scripts/verify-all.ps1 -Only p08`. Results
land in `docs/verify-all.md` after every phase; `CACHED` rows were not rerun and name the commit they were
proven at. Details: "Reproduce every claim" in `CONTRIBUTING.md`.
