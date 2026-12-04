# Handoff — P20 Kubernetes + Helm + Argo CD GitOps + RBAC (company Claude sandbox → local Windows)

Date: 2026-12-04. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was linted, rendered, scanned, applied, committed or pushed. P19 is DONE (STATE.md).

## What it does

- **Chart `deploy/helm/rota`:**
  - API `ghcr.io/hacegan/rota:v0.1.0`: profile `postgres`, NodePort 30080, probes on
    `/api/health`, requests 500m/768Mi and limits 2/1536Mi;
  - PostgreSQL: the official `postgres:19.0`, as a Deployment (Recreate) with a 2Gi PVC, a ClusterIP
    Service, and a NetworkPolicy that admits only the API on 5432;
  - web: templates only, `web.enabled=false`, because no web image exists (QUESTIONS P20 L1).
  - **Pods:** non-root, seccomp RuntimeDefault, read-only root filesystem, all capabilities dropped,
    no service-account token.
  - **RBAC:** one ServiceAccount + Role (`rules: []`) + RoleBinding per workload; no cluster-wide
    RBAC.
  - **Credentials:** from Secret `rota-postgres`, referenced by name only.
- **`deploy/kind/kind-config.yaml`:** cluster `rota`, one control-plane node on
  `kindest/node:v1.37.0`, API server and NodePorts 30080/30300 on 127.0.0.1.
- **`deploy/argocd/`:**
  - AppProject `rota`: repo `https://github.com/hacegan/rota.git` only, namespace `rota` only, no
    cluster-scoped kinds;
  - Application `rota`: path `deploy/helm/rota`, revision `main`, automated prune + selfHeal;
  - Argo CD values: `policy.default: role:readonly`, no dex, no notifications, no ApplicationSet,
    sized resources.
- **Scripts:**
  - `scripts/k8s-up.ps1`:
    1. refuses while obs2/quality containers run;
    2. creates kind, then Argo CD via Helm (chart 10.20.4 from VERSIONS.md, `--repo`, no `helm repo
       add`);
    3. creates namespace `rota` and Secret `rota-postgres` (random password, never printed);
    4. applies the AppProject and Application, and waits for Synced + Healthy.
  - `scripts/k8s-down.ps1`: `kind delete cluster --name rota` only.
  - `scripts/verify_p20.ps1`, registered as `p20`.
- **Docs:** ADR 0007 (monorepo GitOps, what runs in-cluster, why the rest stays in compose); ROADMAP
  P20 plus proposed P21–P25.

## Before running

1. **Push first.** Argo CD reads the chart from GitHub `main`, not from this disk.
   ```powershell
   git pull --rebase origin main
   ```
   Then commit the P20 files (list below) and `git push`. Without the push, `k8s-up` waits until it
   times out and verify fails at `up`.
   To try a branch instead: push the branch and run `verify_p20.ps1 -Revision <branch>`.
2. **Stop heavy compose stacks** (k8s-up refuses otherwise; volumes are kept):
   ```powershell
   pwsh -NoProfile -File scripts/dev-down.ps1 -Stack obs2
   pwsh -NoProfile -File scripts/dev-down.ps1 -Stack quality
   ```
3. **Have these ready:**
   - Docker Desktop running;
   - kind/helm/kubectl on PATH (VERSIONS.md: 0.33.0 / v4.3.2 / v1.36.1);
   - host ports 30080/30300 and 18080 free;
   - network access to Docker Hub, GHCR, `argoproj.github.io` and GitHub.

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p20
pwsh -NoProfile -File scripts/verify.ps1 p19   # regression (verify.ps1 changed; p19 xplat now also scans k8s-*.ps1)
```

`verify p20` steps:
- **static:** pins, loopback, no secrets, namespaced RBAC only, restricted AppProject, prune +
  selfHeal, read-only Argo CD;
- **lint:** `helm lint` (defaults and web enabled), `helm template`;
- **trivy:** `trivy config deploy/`; CRITICAL fails, HIGH is a WARN listing rule IDs;
- **up:** `k8s-up`;
- **argocd:** Synced + Healthy, and `policy.default` is `role:readonly`;
- **solve:** port-forward 18080, `POST /api/rosters/solve?fixture=mini` → 201, feasible, hard 0; GET
  the roster; at least one row in PostgreSQL;
- **rbac:** `can-i` delete pods / get secrets / create deployments / list configmaps as `rota-api`
  and `rota-postgres` → no; admin control → yes; no ClusterRoleBinding for namespace `rota`;
- **selfheal:** delete Deployment `rota-api` → Argo CD recreates it (new uid, available);
- **down:** `k8s-down`, always, unless `-KeepCluster`.

Debug run that leaves the cluster up: `pwsh -NoProfile -File scripts/verify_p20.ps1 -KeepCluster`,
then `scripts/k8s-down.ps1`.

## Files to commit

- **New:**
  - `deploy/helm/rota/` (Chart.yaml, values.yaml, .helmignore, templates/*: 11 files);
  - `deploy/kind/kind-config.yaml`;
  - `deploy/argocd/appproject.yaml`, `application.yaml`, `argocd-values.yaml`;
  - `scripts/k8s-up.ps1`, `scripts/k8s-down.ps1`, `scripts/verify_p20.ps1`;
  - `docs/adr/0007-gitops-kind-in-cluster-scope.md`.
- **Changed:** `scripts/verify.ps1`, `docs/plan/ROADMAP.md`, `.agent/STATE.md`, `.agent/HANDOFF.md`,
  `.agent/QUESTIONS.md`.

## If something is red

- **The kind node does not start:** K1. Take the node image kind 0.33.0 lists, resolve it into
  VERSIONS.md, and update the kind config.
- **`helm lint` fails:** fix the template; it is mechanical if a typo, Opus if semantic.
- **trivy CRITICAL:** fix the chart. HIGH (WARN) findings go to Opus for a chart change or an ADR'd
  exception.
- **`up` times out:**
  - `kubectl --context kind-rota -n argocd get application rota -o yaml`, and check
    `status.conditions`;
  - was the revision pushed?
  - is the image pull allowed (public GHCR)?
- **postgres CrashLoop on permissions:** K7. Set `readOnlyRootFilesystem: false` for postgres only,
  and record it in QUESTIONS.
- **api CrashLoop:** check `kubectl logs deploy/rota-api`. A read-only filesystem write is K8; a DB
  connection error means checking the Secret keys and the postgres Service name.
- **`policy.default` is not `role:readonly`:** K3, a values key mismatch for chart 10.20.4.
- **The psql or patch quoting fails on Windows:** K10.
- **selfheal times out:** check the Application's `syncPolicy.automated` (K5; v3.x may need
  `enabled: true`).

## Risks

- **None of the manifests or scripts have been run.** K1–K11 list every unconfirmed field.
- **The web demo is not deployed in the cluster** (L1): there is no image yet (ROADMAP P22).
- **The Argo CD application controller keeps the chart's cluster-wide ClusterRole** (K4,
  ROADMAP P24).
- **The verify depends on GitHub, GHCR and Docker Hub being reachable,** and on the P20 files being
  pushed.
