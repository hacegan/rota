# Handoff — P23 LocalStack S3 artifact export + web GraphQL mode (company Claude sandbox → local Windows)

Date: 2026-12-08. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was compiled, started, tested, committed or pushed. P22 is DONE (STATE.md). ADR 0010.

## What it does

- **LocalStack, never real AWS:**
  - `platform/compose/localstack.yml`: `localstack/localstack:2026.11.2`, `SERVICES=s3`,
    127.0.0.1:4566, volume `rota-localstackdata`, with a healthcheck;
  - `scripts/dev-up.ps1 -Stack localstack` starts it, and `dev-down.ps1 -Stack localstack` (or `all`)
    stops it; the volume is kept.
- **Application:**
  - the `ArtifactStore` port;
  - the use cases `ExportRoster` (roster → dossier JSON → S3 under a new UUID key) and
    `DownloadArtifact` (a presigned URL, for well-formed ids only).

  No AWS SDK in domain or application (ArchUnit).
- **Module `aws`**, profile `aws` only. `S3ArtifactStore` uses AWS SDK v2 (BOM 2.60.1) with:
  - endpoint override, path-style addressing, and the LocalStack test credentials (`test` / `test`);
  - an AWS domain as endpoint refused at startup;
  - a 10 s timeout per call;
  - the bucket created on the first write.
- **REST** (profile `aws`), OpenAPI updated:
  - `POST /api/rosters/{id}/export` → 201 `{artifactId, key, rosterId, sizeBytes}`;
  - `GET /api/artifacts/{id}/download` → 200 `{artifactId, key, url, expiresInSeconds}`;
  - missing roster → 404 `roster_not_found`;
  - unknown artifact → 404 `artifact_not_found`;
  - LocalStack down → 503 `artifact_store_unavailable`, with a fixed message; the roster is kept.
- **Web:** `NEXT_PUBLIC_API_MODE=rest|graphql` (default rest).
  - In GraphQL mode, `web/lib/graphql.ts` (native fetch, no new npm dependency) calls the BFF
    `solve` / `repair` mutations, then the `roster` query.
  - REST mode is unchanged.
  - CORS for `/graphql` applies only under profile `bff`.
- **E2E:**
  - REST is unchanged (`playwright.config.ts`, `tests/demo.spec.ts`).
  - New: `e2e/playwright.graphql.config.ts` (project `graphql`, tests in `e2e/tests-graphql/`) runs
    the API with profile bff on 8091 and the web in GraphQL mode on 3010.
  - Run it with `npm run test:graphql` in `e2e/`.
- **Tests:**
  1. `AwsArtifactApiTest` (LocalStack in Testcontainers): the export writes the object; the
     presigned URL returns the same bytes.
  2. Same class: a missing roster gives 404; unknown or malformed artifact ids give 404.
  3. `AwsArtifactStoreDownTest`: with a closed endpoint the export gives 503, and the roster is still
     readable.
  4. GraphQL E2E: solve mini and sick repair, with every call going to `/graphql`.
  5. ArchUnit: domain and application have no AWS SDK; `AwsArchitectureTest` keeps the adapter
     isolated.

  Extra: `ArtifactUseCasesTest` and `AwsEndpointGuardTest`.

## Before running

- Docker Desktop must be running (a LocalStack container for AwsArtifactApiTest, plus the older
  Testcontainers tests).
- **A1:** if the LocalStack container exits asking for an auth token, stop and ask Samet. A token would
  go only into `.env` or an environment variable, never into Git.
- Ports 8091 and 3010 must be free (GraphQL E2E). Do not run `verify p08` at the same time: both build
  `web/.next`.

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p23
pwsh -NoProfile -File scripts/verify.ps1 p08   # regression: REST browser E2E (unchanged)
pwsh -NoProfile -File scripts/verify.ps1 p22   # regression: gRPC + GraphQL BFF
pwsh -NoProfile -File scripts/verify.ps1 p19   # regression: xplat scan covers verify_p23.ps1
```

Optional manual try:

```powershell
pwsh -NoProfile -File scripts/dev-up.ps1 -Stack localstack
```

Then start the API with profiles `aws` and `bff`, solve a roster, `POST /api/rosters/{id}/export`, and
open the `url` from `/api/artifacts/{artifactId}/download`.

## Ship it (main is protected: branch → PR → CI green → merge in the browser)

See the step-by-step list in the chat answer; in short:

```powershell
git switch -c p23-localstack-graphql-web
git add -A
git commit -m "feat: localstack s3 export and web graphql mode [P23]"
git push -u origin p23-localstack-graphql-web
gh pr create --base main --head p23-localstack-graphql-web --title "feat: localstack s3 export and web graphql mode [P23]" --body "P23, ADR 0010"
```

Wait 1–2 minutes, then run `gh pr checks --watch` until all 8 checks are ✓. Merge in the browser with
**Create a merge commit**, then:

```powershell
git switch main
git pull --ff-only origin main
git branch -d p23-localstack-graphql-web
```

## Files to commit

- **New:**
  - `platform/compose/localstack.yml`;
  - six application classes and `ArtifactUseCasesTest`;
  - `aws/` (pom, 2 main classes, 2 tests);
  - `bootstrap/.../ArtifactController.java`, `application-aws.properties`, `AwsArtifactApiTest.java`,
    `AwsArtifactStoreDownTest.java`;
  - `web/lib/graphql.ts`;
  - `e2e/playwright.graphql.config.ts`, `e2e/tests-graphql/graphql.spec.ts`;
  - `scripts/verify_p23.ps1`, ADR 0010.
- **Changed:**
  - `pom.xml`, `bootstrap/pom.xml`, `RotaConfiguration.java`, `ApiExceptionHandler.java`,
    `ErrorResponse.java`, `WebCorsConfiguration.java`, `DefaultProfileWiringTest.java`;
  - both ArchUnit tests;
  - `rota.yaml`, `web/lib/api.ts`, `web/app/roster-demo.tsx`, `e2e/package.json`;
  - `scripts/dev-up.ps1`, `scripts/dev-down.ps1`, `scripts/verify.ps1`;
  - `ROADMAP.md`, `STATE.md`, `HANDOFF.md`, `QUESTIONS.md`.

## If something is red

- **s3tests, the container never becomes healthy:** A1 (token) or A2 (health JSON). Read
  `docker logs` of the Testcontainers LocalStack.
- **build, compile errors in `aws`:** A3 or A4 (SDK method names, HTTP client); a mechanical fix.
- **build, `JsonMapper` not found in RotaConfiguration:** A5. Inject the Boot 4.1 JSON mapper type; the
  dossier must stay the REST Roster JSON.
- **e2e-gql, a CORS error in the browser console:** A7.
- **e2e-gql, ports in use:** A9. Stop whatever runs on 8091 or 3010.
- **wiring:** something from profile `aws` leaked into the default profile. Check that every new bean
  and controller is `@Profile("aws")`.
- **archunit:** never relax a domain or application rule; move the dependency into `aws` instead.

## Risks

- **Nothing was compiled or run.** The SDK, Testcontainers, Boot 4 JSON mapper and CORS details are
  assumptions (A1–A9).
- **LocalStack may need an account token** (A1). CI runs AwsArtifactApiTest too, so CI might need a
  secret.
- **The GraphQL E2E is not in CI** (B6); only `verify p23` runs it.
