# ADR 0010: LocalStack only, never real AWS, for the S3 artifact export; the web demo speaks REST or GraphQL

- Status: Accepted (P23 verified 2026-12-10); section 1 (LocalStack as the S3) **superseded by ADR 0011** (P24):
  MinIO is the default local S3, LocalStack is optional (profile `localstack`). Sections 2-3 stand.
- Date: 2026-12-08
- Context phase: P23 (LocalStack S3 artifact export + web GraphQL mode)
- Related:
  - ADR 0009 (gRPC internal, GraphQL BFF, REST for the current web);
  - ADR 0005 (gates);
  - `VERSIONS.md` P23 pins: `localstack/localstack` 2026.11.2, `software.amazon.awssdk:bom` 2.60.1;
  - `docs/contracts/openapi/rota.yaml`, `docs/contracts/graphql/rota.graphqls`.

## Context

Two needs arrive together in P23:
1. **A durable copy of a roster outside the API process,** as a file someone can download: the
   "dossier" export. Object storage (S3) is the standard place for that.
2. **The GraphQL BFF from P22 has no real client yet.** ADR 0009 kept the web on REST until the BFF is
   proven.

The project has no AWS account, and must not need one. VERSIONS.md says so explicitly: nothing in this
repository may call AWS.

## Decision

### 1. LocalStack only; real AWS is impossible by construction

- **S3 runs in LocalStack:**
  - `platform/compose/localstack.yml`: `SERVICES=s3`, 127.0.0.1:4566, volume `rota-localstackdata`,
    started with `scripts/dev-up.ps1 -Stack localstack`;
  - in tests, a throwaway LocalStack container (Testcontainers, same image tag).
- **The AWS SDK for Java v2** (BOM 2.60.1) is used programmatically in the new `aws` module, under
  Spring profile `aws` only. `AwsConfiguration`:
  - **always overrides the endpoint** (`rota.aws.endpoint`, default `http://127.0.0.1:4566`);
  - **refuses to start** if the endpoint is not an explicit http(s) URL, or if its host is an AWS
    domain (`amazonaws.com`, `amazonaws.com.cn`, `api.aws`);
  - forces path-style addressing (LocalStack's bucket-in-path URLs);
  - uses LocalStack's documented dummy credentials (`test` / `test`), with a static credentials
    provider, so the default AWS credential chain (env, profile files, instance metadata) is never
    consulted;
  - sets a per-call timeout (`rota.aws.timeout`, 10 s), so a stopped LocalStack fails fast.
- **No AWS endpoint, account id, access key or region-specific host** appears in any tracked file.
  `verify_p23` checks the configuration and the guard; `AwsEndpointGuardTest` tests the guard.

### 2. The export: a port in application, S3 in an adapter

- **Application owns the behaviour.** The `ArtifactStore` port (`put`, `presignedGet`) and two use
  cases:
  - `ExportRoster`: reads the roster, renders its dossier and writes it under a fresh artifact id;
  - `DownloadArtifact`: returns a presigned GET URL, and only for well-formed artifact ids.
- **Domain and application stay free of the AWS SDK** (ArchUnit, P23 test 5). The dossier bytes are
  rendered by bootstrap (`RosterResponse` through the API's JSON mapper), so the file is exactly the
  REST `Roster` JSON.
- **REST, profile `aws` only:**
  - `POST /api/rosters/{id}/export` → 201 `{artifactId, key, rosterId, sizeBytes}`;
  - `GET /api/artifacts/{id}/download` → 200 `{artifactId, key, url, expiresInSeconds}`;
  - we return JSON rather than a redirect, so clients and tests can read the URL and its lifetime;
    a browser can follow `url` directly.
- **Errors:**
  - unknown roster → 404 `roster_not_found`;
  - unknown or malformed artifact id → 404 `artifact_not_found`. Keys are `roster-dossiers/<uuid>.json`,
    and the id is the only variable part, so a caller cannot reach other objects;
  - LocalStack down or failing → 503 `artifact_store_unavailable`, with a fixed message; the SDK
    details go to the log only (ASVS V7.4, as in P18).
- **No data loss:**
  - the export only reads the roster store;
  - every export writes a new key, so nothing is overwritten or deleted;
  - a failed export can simply be repeated;
  - the bucket is created on the first write, so the API also starts while LocalStack is down.

### 3. The web demo speaks REST (default) or GraphQL

- **`NEXT_PUBLIC_API_MODE=rest|graphql`,** inlined at build time like `NEXT_PUBLIC_API_BASE`. Anything
  other than `graphql` is REST, so the default and every existing build stay REST.
- **REST mode is unchanged:** same calls, same page text, same P08 Playwright tests.
- **GraphQL mode** (`web/lib/graphql.ts`, native `fetch`, no new npm dependency):
  - the buttons run the BFF mutations `solve` / `repair`, then read the stored roster with
    `query roster(id)`, the same two steps as REST POST + GET;
  - the page shows `…/graphql (GraphQL BFF)` as its API.
- **CORS:** the API's CORS gains `/graphql` (POST, origins from `rota.web.origin`), and only under
  profile `bff`.
- **E2E:** a separate Playwright config (`e2e/playwright.graphql.config.ts`, tests in
  `e2e/tests-graphql/`):
  - it starts the API with profile `bff` on 8091 and the web in GraphQL mode on 3010;
  - it runs solve mini and sick repair, and asserts that every call went to `/graphql` and none to
    `/api/rosters`;
  - the REST config, its tests and its ports are untouched.
- **Why two modes rather than switching the web:**
  - REST stays the proven path, with its E2E as the regression guard;
  - GraphQL mode proves the BFF end to end with the same UI and the same expected outcomes;
  - the switch is a build flag, so reverting is a rebuild, not a code change.

## Consequences

- **Two more opt-in parts:** profile `aws` with the `aws` module, and compose stack `localstack`. The
  default profile and the default web build are unchanged; `DefaultProfileWiringTest` asserts no S3
  client, store, use cases or endpoints.
- **The bootstrap jar grows by the AWS SDK S3 client,** unused in the default profile.
- **`verify p23` needs Docker** (a LocalStack container), and on the first run network access for the
  LocalStack image, npm packages and Chromium.
- **Unconfirmed until the first local run:**
  - whether this LocalStack release needs an account token;
  - the health JSON shape;
  - the Boot 4 JSON mapper type;
  - the SDK calls;
  - CORS on the GraphQL route.

  These are listed as UNVERIFIED in `.agent/QUESTIONS.md` P23 A1–A9.
- **Never:** a real AWS endpoint, real credentials, or an AWS account id in this repository.
  Credentials for anything other than LocalStack are out of scope.
