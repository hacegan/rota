# ADR 0008: Istio ambient mesh, L4 principal authorization as the mTLS evidence, HTTP retry stays in the application

- Status: Proposed (P21; code written, not yet verified)
- Date: 2026-12-08
- Context phase: P21 (Istio ambient + mTLS + L4 authorization)
- Related: ADR 0007 (kind + Argo CD scope), ADR 0005 (gates), `VERSIONS.md` (P21 pins: Istio charts
  `base`, `istiod`, `cni`, `ztunnel` 1.30.9; `curlimages/curl` 8.23.0)

## Context

P20 runs the API and PostgreSQL in the local kind cluster `rota`, reconciled by Argo CD. Traffic between
the pods is plaintext, and the only network control is the P20 NetworkPolicy (only the API reaches
PostgreSQL on 5432). That policy is based on pod IPs and labels, not on a cryptographic identity.

P21 adds a service mesh for three things:
- **mTLS between workloads,** with no change to the application;
- **authorization by workload identity** (the Kubernetes ServiceAccount);
- **a test that proves both,** instead of trusting that "the mesh is installed".

The P21 ROADMAP draft left two choices open: sidecar or ambient, and whether the mesh should add HTTP
retries and timeouts.

## Decision

### 1. Ambient mode, not sidecars

Istio is installed in **ambient** mode with Helm, in the order of the ambient Helm guide:
1. `base`;
2. `istiod` (profile `ambient`);
3. `cni` (profile `ambient`);
4. `ztunnel`.

All four charts come from `https://blob.istio.io/istio-release/charts` at the single GA version in
VERSIONS.md (1.30.9). (Until 2026-12-14 this read `https://istio-release.storage.googleapis.com/charts`,
which Istio retired; see the amendment below and ADR 0019.) `scripts/istio-up.ps1` installs them; `scripts/k8s-up.ps1 -Istio` runs it right
after the kind cluster and before Argo CD.

Namespace `rota` is labelled `istio.io/dataplane-mode=ambient`. It is **never** labelled
`istio-injection=enabled`, and no pod carries a sidecar. `verify_p21` fails on either.

Why ambient:
- **No change to the pods.** The P20 pods stay as they are: no injected `istio-proxy` container, no
  init container with `NET_ADMIN`, no restart to join or leave the mesh. The P20 security context
  (non-root, read-only root filesystem, all capabilities dropped) stays true for every container
  in namespace `rota`. With sidecars, the injected proxy and its init container need their own
  exceptions.
- **Cost.** One `ztunnel` per node (a DaemonSet) instead of one Envoy per pod. This matters on the
  32 GB laptop that already runs Docker Desktop, Argo CD and, at times, compose stacks (ADR 0007).
- **Scope.** P21 needs L4 only: mTLS plus identity-based allow/deny. Ztunnel does both. L7 features
  (HTTP routes, retries, header matching) would need a waypoint proxy. P21 does not deploy one
  (section 3).

What ambient costs:
- **A node-level CNI agent** (`istio-cni-node`) and `ztunnel` run in `istio-system`. They need more
  privileges than our workloads; that is the Istio charts' business, not our chart's.
- **The Istio CRDs and their cluster-wide RBAC** are installed by `istio-up.ps1` with Helm, outside
  Argo CD. This keeps ADR 0007's rule that the `rota` AppProject manages no cluster-scoped resources
  (`clusterResourceWhitelist: []`). Moving Istio itself under Argo CD, with its own project, stays an
  option for ROADMAP P24.
- **NetworkPolicy has to admit HBONE.** In ambient the API's connection to PostgreSQL arrives as
  mTLS (HBONE) on port 15008 of the PostgreSQL pod, from the API pod's IP. The P20 NetworkPolicy
  therefore admits 15008 as well as 5432, from the API pods only. Nothing listens on 15008 without
  Istio.

### 2. L4 principal authorization is the mTLS evidence

"mTLS is on" is not shown by reading a setting. P21 shows it by behaviour: **a request is accepted or
refused only because of the caller's mTLS identity.**

- **The chart** (`deploy/helm/rota/templates/istio-test.yaml`, rendered only with
  `istioTest.enabled=true`) adds:
  - two ServiceAccounts, `rota-test-allowed` and `rota-test-denied`, with no Role and no token;
  - one `AuthorizationPolicy` (`security.istio.io/v1`) named `rota-api`. It selects the API pods,
    has `action: ALLOW`, and has exactly one rule: source principal
    `cluster.local/ns/rota/sa/rota-test-allowed`, destination port 8080.
- **Enforcement:** the policy uses a `selector` (not `targetRefs`) and only L4 attributes (principal,
  port), so `ztunnel` enforces it, with no waypoint. An ALLOW policy that matches a workload denies
  everything it does not list.
- **What `verify_p21` runs:** two throw-away `curl` pods in namespace `rota`, identical except for
  their ServiceAccount, both calling `POST http://rota-api:8080/api/rosters/solve?fixture=mini`:
  - as `rota-test-allowed` → 201 with a feasible roster;
  - as `rota-test-denied` → refused (connection reset or timeout at L4; a 403 is also accepted).
- **Why this proves mTLS:** the principal exists only inside the mTLS certificate that ztunnel issues
  for the pod's ServiceAccount. Plaintext carries no principal. So a call that succeeds for one
  identity and fails for the other is proof that the traffic was mTLS and that the identity was
  checked.
- **The control:** the denial counts only if the allowed call succeeded and the denied pod really
  ran. An image pull failure is not mistaken for a denial.
- **Least privilege:**
  - no ALLOW-all (`rules: [{}]`, `"*"`, namespace-wide sources): `verify_p21` checks the template and
    the rendered policy;
  - no cluster-wide RBAC in our files;
  - the test ServiceAccounts get no Role.
  - The AppProject whitelist gains exactly one namespaced kind, `security.istio.io/AuthorizationPolicy`.
- **Off by default:**
  - `istioTest.enabled` is `false` in `values.yaml`, because a cluster without Istio has no
    `AuthorizationPolicy` kind; the plain P20 path (`k8s-up.ps1`, `verify p20`) is unchanged.
  - `k8s-up.ps1 -Istio` turns it on as a Helm parameter of the Argo CD Application.
- **Side effect while it is on:** the API admits only `rota-test-allowed`. The NodePort
  (`127.0.0.1:30080`) carries plaintext from the host with no identity and is refused. This is
  intended in the test cluster, and k8s-up says so.

No `PeerAuthentication` STRICT is added in this phase. The ALLOW-by-principal policy already refuses
every caller without the listed identity, plaintext included, for the one workload under test.
Namespace-wide STRICT, and the policies for the real callers (web → API once the web image exists,
ingress → API), come with P22.

### 3. The application owns HTTP retry; the mesh adds none in this phase

- **No waypoint, no `VirtualService`, no `DestinationRule`,** and no mesh-level retry or timeout.
  Ambient L4 has no HTTP retries anyway; this decision says we do not add a waypoint to get them.
- **Why the application owns retry:**
  - **The calls are not idempotent.** `POST /api/rosters/solve` creates a roster each time; a
    mesh-level retry after a lost response would store a second roster. Only the caller knows
    whether an operation may be repeated.
  - **The solver runs for up to 30 s per solve** (`rota.solver.spent-limit`). Mesh-level timeouts and
    retries stacked on top of the application's own make the worst case hard to reason about
    (retries × timeout).
  - **The application already owns its retries where they are safe:** the P15 saga uses Resilience4j
    retry (`rota.saga.retry.max-attempts=3`, `rota.saga.retry.wait=PT0.5S`, `SagaResilience`), with
    compensation. A second retry layer in the mesh would multiply those attempts without the saga
    knowing.
- **What the mesh does in P21:** transport security and identity only. Connection-level behaviour
  (ztunnel re-establishing a TCP/HBONE connection) is not an HTTP retry and is not configured by us.
- **Revisit** if a waypoint is introduced for L7 policy, which is ROADMAP P22 or later: any route
  timeout or retry goes there only with an ADR that names the idempotent routes.

## Consequences

- `k8s-up.ps1` without `-Istio` behaves as in P20. `verify p20` stays a regression check of the
  plain path.
- **`verify p21` needs** the P21 chart changes pushed (Argo CD reads GitHub), network access to the
  Istio chart repo and the image registries, and memory for istiod, istio-cni and ztunnel (not yet
  measured; the first local run records it).
- **Fields not confirmed by a run** (chart values, DaemonSet names, the redirection annotation,
  probe handling, HBONE behind NetworkPolicy, the curl image uid) are listed as UNVERIFIED in
  `.agent/QUESTIONS.md` P21 M1–M12.
- **P22 builds on this:** a web image, ingress, PeerAuthentication STRICT for the namespace, and
  ALLOW policies for the real callers.

## Amendment (2026-12-15): chart repository moved

The Helm chart repository named in the Decision was retired by the Istio project.
`istio-release.storage.googleapis.com` answered `403 Forbidden` on `charts/index.yaml` during the
December 2026 shutdown tests, and the charts are removed there on 2026-12-16. The same chart versions are
served from `https://blob.istio.io/istio-release/charts`. Only the repository URL changed: the charts, the
version (1.30.9), the ambient install order and every check in `verify_p21` stay as decided above. The
details, the evidence and what the move teaches about remote inputs are in ADR 0019.
