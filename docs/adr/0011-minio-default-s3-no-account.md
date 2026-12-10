# ADR 0011: MinIO-compatible server is the default local S3; LocalStack is optional

- Status: Proposed (P24, code written, not verified yet)
- Date: 2026-12-10
- Context phase: P24 (Part A, a correction to P23)
- Supersedes: ADR 0010 section 1 (LocalStack as the S3). ADR 0010 sections 2-3 stand.
- Related: `VERSIONS.md` P24 (`pgsty/silo` RELEASE.2026-12-07T07-00-00Z, the MinIO fork; see the
  provenance note there), `platform/compose/minio.yml`, `aws/.../AwsConfiguration.java`.

## Context

P23 used LocalStack as the S3 for the roster dossier export. Getting it green in CI showed that the
current LocalStack image is tied to an account: it wants a personal auth token, and its startup path
depends on LocalStack's licensing service. A token is a secret that lives in GitHub, in every
developer's `.env`, and it can expire or be revoked. A test that needs a vendor account is not a
self-contained test.

The project rule is that nothing needs a paid service, a signup or a key to build, test or run.

## Decision

1. **Default S3 = a local MinIO-compatible server** (`pgsty/silo`, the community fork of MinIO; the
   official `minio/minio` image was removed from Docker Hub, VERSIONS.md P24(a)). No account, no token,
   no licence check; root credentials are local values from `.env` (`MINIO_ROOT_USER`,
   `MINIO_ROOT_PASSWORD`).
   - Compose: `platform/compose/minio.yml`, 127.0.0.1:9000 (S3 API) and :9001 (console), volume
     `rota-miniodata`, healthcheck; `scripts/dev-up.ps1 -Stack minio`.
   - Profile `aws` now points at `http://127.0.0.1:9000`, path-style addressing (unchanged); presigned
     GET works the same way (SigV4 against the endpoint override).
   - Tests: `AwsArtifactApiTest` runs against a throwaway MinIO container (Testcontainers). No token
     anywhere in the default test path or in CI.
2. **LocalStack stays supported, behind explicit opt-in only:**
   - runtime: profiles `aws,localstack` (`application-localstack.properties`, 127.0.0.1:4566);
   - test: `LocalStackArtifactApiTest` runs only with `ROTA_LOCALSTACK_TESTS=true`;
   - `LOCALSTACK_AUTH_TOKEN` stays in `.env.example` as an **empty, optional** key.
3. The "never real AWS" guard from ADR 0010 is unchanged: an `amazonaws.com` endpoint is refused at
   startup, whatever the profile.

## Consequences

- CI and a fresh clone need Docker and nothing else for the S3 tests. The GitHub secret
  `LOCALSTACK_AUTH_TOKEN` is no longer read by CI and can be deleted.
- Port 9000 is also SonarQube's port (`-Stack quality`). Do not run `minio` and `quality` at the same
  time, or change one host port in `.env`-driven overrides later if that becomes a real need.
- MinIO is not AWS: IAM, events and lifecycle rules differ. The export only uses put/get/presign, which
  MinIO implements; anything wider must be re-checked against MinIO.
- The fork is a provenance change (VERSIONS.md P24(a)): its image is pinned by tag and scanned by the
  existing image gates like any other image.

## Alternatives rejected

- **Keep LocalStack as default with a token in CI:** a secret and an account for a local test.
- **An S3 mock in-process (e.g. a fake ArtifactStore):** would not test the SDK, signing or presigned
  URLs, which were the point of P23.
- **Chainguard MinIO image:** only a `latest` tag is free, which breaks pinning.
