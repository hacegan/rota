# ADR 0019: Istio Helm charts come from blob.istio.io; remote chart inputs are never cached

- Status: Accepted (2026-12-15). The repository change itself was verified on local Windows on
  2026-12-14: standalone `verify p21` passed (9 OK) against the new repository.
- Date: 2026-12-15
- Context phase: P21 (Istio ambient), found during the P28 full regression (`scripts/verify-all.ps1`)
- Amends: ADR 0008 (chart source URL). Related: `VERSIONS.md` P21 amendment (2026-12-14),
  `scripts/istio-up.ps1`, `scripts/verify_p21.ps1`, `scripts/verify-manifest.json`.

## Context

ADR 0008 installs Istio's `base`, `istiod`, `cni` and `ztunnel` charts (1.30.9) with
`helm upgrade --install --repo https://istio-release.storage.googleapis.com/charts`. P21 was verified green
that way.

During the P28 full regression (verify-all attempt 2, 2026-12-14) p21 failed with no change in this
repository: `helm install base` got `403 Forbidden` on
`https://istio-release.storage.googleapis.com/charts/index.yaml`, so the mesh, Argo CD and the
allowed/denied checks were skipped. The Istio project had retired its Google Cloud Storage release hosting:
access was cut during shutdown tests in December 2026, and the charts are removed there on 2026-12-16. The
charts, at the same versions, are now published at `https://blob.istio.io/istio-release/charts`.

## Decision

1. **Chart repository:** `https://blob.istio.io/istio-release/charts`. `scripts/istio-up.ps1` sets it in
   `$chartRepo`, and `scripts/verify_p21.ps1` requires exactly that string (the needle replaced the old
   URL; nothing was loosened).
2. **Nothing else changes.** Same four charts, same version 1.30.9 from `VERSIONS.md`, same ambient order,
   still no `helm repo add` (the repository stays per command, so no machine-wide Helm config is touched).
   The version table in `VERSIONS.md` keeps the original source URL it was resolved from, followed by the
   2026-12-14 amendment that records the move, the 403 and the check against the new index
   (`base` 1.30.9 listed; `helm show chart base --repo https://blob.istio.io/istio-release/charts --version
   1.30.9` succeeds).
3. **Remote inputs are never cached.** `scripts/verify-all.ps1` can reuse an earlier green result when
   nothing a phase depends on has changed. This failure is the counter-example that sets the rule: p21's
   outcome depended on a remote chart repository, which changed while the repository did not. So p21, like
   p18, p19 and p20, has no declared paths in `scripts/verify-manifest.json` and is executed on every run.

## Consequences

- A machine that cached Helm repository indexes for the old URL keeps nothing from it: `--repo` is resolved
  per command.
- A future move of the chart host breaks p21 the same way, loudly, and is fixed the same way: change the
  URL in `istio-up.ps1` and the needle in `verify_p21.ps1`, record it in `VERSIONS.md`, rerun p21.
- The GA versions available on the new host may differ from the old index in future; a version bump is a
  separate `VERSIONS.md` resolution, not part of this ADR.

## Rejected alternatives

- **Mirroring the charts into this repository** (vendored `.tgz`): it would make p21 independent of the
  host, but adds binary artifacts to review and a second copy to keep in step with security releases.
- **`helm repo add` with a named repository:** changes the user's global Helm configuration, which the
  machine rules forbid, and would have hidden the URL inside local state instead of the script.
