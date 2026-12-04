# Security policy

## Reporting a vulnerability

Please report vulnerabilities **privately**. Do not open a public issue, pull request or discussion.

1. Open the repository's **Security** tab and choose **Report a vulnerability**. This uses GitHub's
   private vulnerability reporting: only the maintainers see the report, and the fix can be prepared
   in a private advisory.
2. Include:
   - the affected component: API endpoint, container image tag, workflow, or script;
   - steps or a minimal request to reproduce it;
   - the impact you expect;
   - the commit or image digest you tested.
3. Do not include real personal data. The fixtures in `fixtures/` are synthetic and are enough to
   reproduce any API issue.

If the **Report a vulnerability** button is missing, private reporting is not enabled yet. In that
case, open a public issue that only says "please contact me about a security issue" (no details), and
a maintainer will reach out.

This is a small project maintained on a best-effort basis. Reports are acknowledged and triaged as
soon as possible, and fixes are released as a new `v*` tag.

## Supported versions

Only the latest commit on `main` and the most recent `v*` release receive security fixes.

## What is already in place

- **API hardening** (`ApiHardeningFilter`, `ApiExceptionHandler`):
  - security headers;
  - request size limits;
  - query parameter and path validation;
  - no stack traces in error responses.

  The coverage is described in `docs/security/ASVS.md`, including the honest GAPs (for example no
  authentication, no TLS), and in `docs/security/THREAT-MODEL.md`.
- **CI gates on every pull request** (`.github/workflows/ci.yml`, ADR 0005):
  - gitleaks secret scanning over the full history;
  - Trivy filesystem and image scans (no CRITICAL findings);
  - CycloneDX SBOMs;
  - a SonarQube quality gate;
  - an OWASP ZAP baseline.
- **Release images** on `ghcr.io`:
  - built from `Dockerfile`, which runs as a non-root user;
  - signed keyless with cosign (GitHub OIDC);
  - a CycloneDX SBOM attestation attached.

  To verify an image:

  ```text
  cosign verify ghcr.io/<owner>/<repo>@<digest> \
    --certificate-identity-regexp 'https://github.com/<owner>/<repo>/.github/workflows/release.yml@refs/tags/v.*' \
    --certificate-oidc-issuer https://token.actions.githubusercontent.com
  ```

- **Supply chain:**
  - GitHub Actions are pinned by commit SHA (`VERSIONS.md`);
  - workflows run with least-privilege tokens, on GitHub-hosted runners only.

## Secrets

The repository holds no secrets. Local credentials live in `.env`, which is gitignored; `.env.example`
contains placeholders only. CI uses no repository secrets: the Sonar job generates throw-away
credentials per run, and the release job uses the built-in `GITHUB_TOKEN` and OIDC.
