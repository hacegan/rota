# ADR 0007: Monorepo GitOps on a local kind cluster - what runs in Kubernetes, what stays in compose

- Status: Proposed (P20; code written, not yet verified)
- Date: 2026-12-04
- Context phase: P20 (Kubernetes + Helm + Argo CD + RBAC)
- Related: ADR 0005 (gates), ADR 0006 (CI artifacts), `docs/plan/STACK.md`, `VERSIONS.md` (P20 pins)

## Context

Up to P19 everything ran locally:
- the API as a jar or the signed image (`ghcr.io/hacegan/rota`, released by `release.yml`);
- the web demo with `next start`;
- the platform services as one compose project: PostgreSQL, Kafka, Debezium Connect, Redis,
  Elasticsearch, MongoDB, RabbitMQ, the P16/P17 observability stacks and SonarQube.

P20 adds a Kubernetes deployment path that:
- is declarative and reconciled from Git (GitOps);
- uses least-privilege RBAC;
- runs on the same developer laptop (32 GB, Docker Desktop), next to the compose stacks.

## Decision

### 1. Monorepo GitOps, path-based

- **The deployment source of truth lives in this repository,** next to the code: the Helm chart
  `deploy/helm/rota`.
- **One Argo CD Application** (`deploy/argocd/application.yaml`) points at
  `https://github.com/hacegan/rota.git`, path `deploy/helm/rota`, revision `main`, with automated sync
  (`prune: true`, `selfHeal: true`). A change to the chart or to `values.yaml` (for example a new
  image tag) is a reviewed commit; Argo CD applies it and reverts drift.
- **The AppProject `rota` limits the Application to:**
  - this one repository;
  - one destination: namespace `rota` on the in-cluster API server;
  - no cluster-scoped resources (`clusterResourceWhitelist: []`);
  - an explicit whitelist of the namespaced kinds the chart renders.
- **Two things are created by `scripts/k8s-up.ps1`, outside Git:**
  - the namespace (cluster-scoped, so not allowed in the project);
  - the PostgreSQL Secret, with a random password generated on the machine. ADR 0006 and AGENTS.md
    keep secrets out of Git, and P20 introduces no secret operator.

**Why not a separate config repository?** A second repository would be the classic split, keeping
deployment history apart from code history. For a single-maintainer project it doubles the PR flow,
the branch protection and the pins, for no gain. The path-based layout keeps one place to review. It
can be split later without changing the chart.

### 2. Only the API, the web demo and a minimal PostgreSQL run in the cluster

| Component | In kind? | Why |
| --- | --- | --- |
| API (`ghcr.io/hacegan/rota:<tag>`) | yes | The deliverable. Exercises the signed release image, probes, the non-root and read-only filesystem, and RBAC. Runs with Spring profile `postgres`. |
| PostgreSQL (official `postgres:19.0`, Deployment + PVC) | yes | The API's only hard dependency for persisted rosters. A minimal single-replica Deployment, not an operator or Bitnami chart: the pinned official image, the same tag as compose and Testcontainers. |
| Web demo | templates yes, **disabled** | No web image exists yet: `release.yml` builds only the API, and VERSIONS.md has no Node base image. The templates are linted (`web.enabled=true`) and are switched on when a signed web image is released (ROADMAP P22). |
| Kafka, Debezium, Redis, Elasticsearch, MongoDB, RabbitMQ, Mimir/Jaeger/ELK, SonarQube | no, compose only | See section 3. |

### 3. Why Kafka, Elasticsearch, MongoDB (and the rest) stay in compose for local development

- **Memory budget.** A 32 GB laptop already runs:
  - Docker Desktop;
  - the kind node, Argo CD (about 1–1.5 GiB with the sized values) and the Rota workloads (about
    3 GiB of limits).

  The compose stacks are heavy: Elasticsearch takes a 1 GB heap, Logstash and Kibana about 1 GB each,
  and Kafka, Mimir and SonarQube come on top. Running them twice, in compose for the P10–P18 verifiers
  and again in kind, does not fit. For that reason `k8s-up.ps1` refuses to start while the heaviest
  stacks (obs2, quality) run.
- **One owner per service.** The P09–P19 verifiers, the Testcontainers tests and the dev scripts
  already pin, start and health-check these services through compose. A second, in-cluster copy
  would duplicate configuration and pins without testing anything new about Rota.
- **Operators, not raw manifests.** Stateful brokers and search clusters belong behind operators
  (Strimzi, ECK, the MongoDB operator) in a real cluster. Hand-written single-pod manifests would
  model them wrongly, and the operators are a separate decision with their own pins.
- **The default and postgres profiles do not need them.** The in-cluster API runs profile `postgres`
  only. The event, projection, search, jobs and saga profiles stay compose-backed until a later
  phase decides how to run them in Kubernetes (ROADMAP P23).

### 4. RBAC and pod security

- **One ServiceAccount per workload,** with `automountServiceAccountToken: false`: no workload calls
  the Kubernetes API.
- **One namespaced Role + RoleBinding per workload, with `rules: []`.** The grant is explicit and
  currently empty. No ClusterRole, no ClusterRoleBinding, no `cluster-admin`. `verify_p20` checks
  with `kubectl auth can-i --as=system:serviceaccount:rota:<sa>` that, for example, `delete pods` and
  `get secrets` are denied, and checks that the admin context *can* delete pods, so the negative test
  is meaningful.
- **Pods:**
  - `runAsNonRoot` (API uid 10001, PostgreSQL uid 999), `seccompProfile: RuntimeDefault`;
  - containers with `allowPrivilegeEscalation: false`, `readOnlyRootFilesystem: true` (emptyDirs for
    `/tmp` and the PostgreSQL socket folder) and `capabilities: drop [ALL]`;
  - resource requests and limits on every container;
  - a NetworkPolicy that lets only the API reach PostgreSQL.
- **Argo CD RBAC:** `policy.default: role:readonly` with an empty `policy.csv`. Changes come through
  Git, not through the Argo CD UI or CLI.
- **Known breadth (QUESTIONS P20 K4):** the Argo CD application controller itself gets the argo-cd
  chart's default cluster-wide ClusterRole. It needs it to manage resources. Restricting it to
  namespace `rota` is possible but is a separate hardening step (ROADMAP P24).

### 5. Local-only exposure

- **kind:** `apiServerAddress: 127.0.0.1`, and every `extraPortMappings` entry has
  `listenAddress: 127.0.0.1`. That gives API NodePort 30080 and web NodePort 30300.
- **PostgreSQL** has only a ClusterIP Service.
- **Argo CD** is reached only through `kubectl port-forward`.

## Consequences

- **The new path:** `scripts/k8s-up.ps1` creates the kind cluster `rota`, installs Argo CD (pinned
  chart), creates the namespace and Secret, and applies the AppProject and Application.
  `scripts/k8s-down.ps1` deletes only that cluster. `scripts/verify.ps1 p20` checks the whole loop:
  lint, Trivy config, sync, solve, RBAC, selfHeal, teardown.
- **Argo CD reads from GitHub.** A chart change is only visible in the cluster after it is pushed.
  The verifier takes `-Revision` to test a branch.
- **The web demo in the cluster waits for a web image** (P22).
- **Pins:** `kindest/node`, the argo-cd chart, kind, helm and kubectl are in VERSIONS.md (P20). The
  workload images are the existing pins (`postgres:19.0`, the released API tag).

## Alternatives considered

- **Everything in kind (all compose services as manifests or charts):** rejected for memory and
  duplication; see section 3.
- **The Bitnami PostgreSQL chart:** rejected. It brings another image line and many knobs; one
  Deployment with the pinned official image is enough for local development.
- **A StatefulSet for PostgreSQL:** possible. A single-replica Deployment with `Recreate` and one
  ReadWriteOnce PVC is simpler, and there is no scaling story here.
- **Flux instead of Argo CD:** both fit. Argo CD was chosen for its UI and application health
  model, and its chart is pinned.
- **Sealed Secrets or an external secrets operator:** not yet. There is one generated local
  password. To revisit when a shared or remote cluster appears.
