# Handoff — P21 Istio ambient + mTLS + L4 authorization (company Claude sandbox → local Windows)

Date: 2026-12-08. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was rendered, installed, applied, committed or pushed. P20 is DONE (STATE.md).

## What it does

- **`scripts/istio-up.ps1` (new):**
  - installs Istio **ambient** into context `kind-rota` with Helm, in this order: `base` → `istiod`
    (profile ambient) → `cni` (profile ambient) → `ztunnel`;
  - the version comes from VERSIONS.md (all four must be the same GA version, today 1.30.9), the
    repo is `https://istio-release.storage.googleapis.com/charts`, the Helm config and cache are
    repo-local (`target/helm/`), and there is no `helm repo add`;
  - it waits for `istiod`, `istio-cni-node` and `ztunnel`;
  - it labels namespace `rota` `istio.io/dataplane-mode=ambient`, and refuses if the namespace has
    an `istio-injection` label. There are no sidecars.
- **`scripts/k8s-up.ps1 -Istio`:**
  - runs kind → `istio-up.ps1` → Argo CD → app;
  - still refuses while obs2/quality containers run;
  - patches the Application with the Helm parameter `istioTest.enabled=true`.
  - Without `-Istio` it behaves as in P20.
- **Chart:**
  - `values.yaml` gets `istioTest.enabled: false` (the default);
  - `templates/istio-test.yaml` renders, only when enabled:
    - ServiceAccounts `rota-test-allowed` and `rota-test-denied`, with no Role and no token;
    - AuthorizationPolicy `rota-api`: ALLOW, selector on the API pods, the single principal
      `cluster.local/ns/rota/sa/rota-test-allowed`, port 8080. L4, enforced by ztunnel, with no
      waypoint.
  - The PostgreSQL NetworkPolicy also admits HBONE port 15008, from the API pods only.
- **`deploy/argocd/appproject.yaml`:** also admits `security.istio.io/AuthorizationPolicy`.
  The cluster-scoped whitelist stays empty.
- **`scripts/verify_p21.ps1`** (registered as `p21`) and ADR 0008 (ambient vs sidecar, L4 principal
  authorization as the mTLS evidence, no mesh HTTP retry). ROADMAP P21 is rewritten.

## Before running

1. **Ship through a PR** (`main` is protected; a direct push is rejected):
   ```powershell
   git pull --rebase origin main
   git switch -c p21-istio
   git add -A
   git commit -m "feat: istio ambient, mtls, l4 authorization [P21]"
   git push -u origin p21-istio
   gh pr create --base main --head p21-istio --title "feat: istio ambient, mtls, l4 authorization [P21]" --body "P21, ADR 0008"
   ```
   Argo CD reads the chart from GitHub. To verify before merging, pass `-Revision p21-istio`.
2. **Stop heavy compose stacks** (k8s-up refuses otherwise; volumes are kept):
   ```powershell
   pwsh -NoProfile -File scripts/dev-down.ps1 -Stack obs2
   pwsh -NoProfile -File scripts/dev-down.ps1 -Stack quality
   ```
3. **Have these ready:**
   - Docker Desktop running;
   - kind/helm/kubectl on PATH;
   - network access to `istio-release.storage.googleapis.com`, Docker Hub (`curlimages/curl`,
     Istio images), GHCR, `argoproj.github.io` and GitHub;
   - no kind cluster named `rota` left over (verify deletes it at the end).

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify_p21.ps1 -Revision p21-istio   # before merge
pwsh -NoProfile -File scripts/verify.ps1 p21                       # after merge (main)
pwsh -NoProfile -File scripts/verify.ps1 p20                       # regression: plain path, no Istio
pwsh -NoProfile -File scripts/verify.ps1 p19                       # regression: xplat scan covers the new scripts
```

`verify p21` steps:
- **static:**
  - Istio charts pinned to one GA version; curl image pinned;
  - the ambient label is set and nothing enables sidecar injection;
  - no ALLOW-all, no ClusterRoleBinding or cluster-admin;
  - the policy has one principal, the AppProject admits it, and k8s-up runs in the right order;
- **render:** `helm template` with defaults has no Istio resources; with `istioTest.enabled` it has
  the 2 ServiceAccounts and 1 policy, whose only principal is `cluster.local/ns/rota/sa/rota-test-allowed`;
- **up:** `k8s-up -Istio`;
- **mesh:** istiod, istio-cni-node and ztunnel ready; `rota` ambient, not injected; pods without
  `istio-proxy` and with `ambient.istio.io/redirection: enabled`;
- **argocd:** Synced + Healthy; AuthorizationPolicy `rota-api` is live with the one principal;
- **allowed:** curl pod as `rota-test-allowed` → `POST /api/rosters/solve?fixture=mini` → 201,
  feasible, hard 0;
- **denied:** curl pod as `rota-test-denied` → must fail (reset, timeout or 403). This counts only
  if `allowed` passed and the pod ran;
- **down:** curl pods deleted, then `k8s-down` (cluster `rota` only), unless `-KeepCluster`.

Work files: `target/verify-p21/` (pod manifests, curl logs, rendered chart).

## Files to commit

- **New:**
  - `scripts/istio-up.ps1`, `scripts/verify_p21.ps1`;
  - `deploy/helm/rota/templates/istio-test.yaml`;
  - `docs/adr/0008-istio-ambient-l4-authorization.md`.
- **Changed:**
  - `scripts/k8s-up.ps1`, `scripts/verify.ps1`;
  - `deploy/helm/rota/values.yaml`, `deploy/helm/rota/templates/postgres-networkpolicy.yaml`,
    `deploy/argocd/appproject.yaml`;
  - `docs/plan/ROADMAP.md`;
  - `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`.

## If something is red

- **`helm upgrade` of an Istio chart fails:** M1 (values key) or M2 (order). Read the error, then
  fix `istio-up.ps1`; this is a mechanical fix.
- **`istio-cni-node` or `ztunnel` is not ready:** M4. Check
  `kubectl --context kind-rota -n istio-system logs ds/istio-cni-node`.
- **mesh: the redirection annotation is missing:** M8. Confirm the real key with
  `kubectl get pod -o yaml`; fix the check, do not drop it.
- **argocd: OutOfSync with "resource not permitted":** the AppProject was not re-applied, or M10.
- **rota-api is unready after the policy:** M5 (probes). Stop and hand back to Opus; do not widen
  the policy.
- **allowed: HTTP 500 or a DB error:** M6 (HBONE behind the NetworkPolicy). Check
  `kubectl logs deploy/rota-api`.
- **allowed: the curl pod fails to start:** M7 (uid or entrypoint).
- **denied passes with 2xx:** the policy is not enforced. This is a real failure; hand back to Opus.

## Risks

- **None of this has been run.** M1–M12 list every unconfirmed field and value.
- **While `-Istio` is on, the API NodePort is refused** (only `rota-test-allowed` may call the API),
  by design (N4).
- **Istio itself is not GitOps-managed** (N1, ROADMAP P24), and its charts carry their own
  cluster-wide RBAC.
- **The verify depends on GitHub, the Istio chart repo, Docker Hub and GHCR,** and on the P21 files
  being pushed to the revision Argo CD syncs.
