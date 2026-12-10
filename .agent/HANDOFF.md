# Handoff — P24 MinIO default S3 + RAG foundation (company Claude sandbox → local Windows)

Date: 2026-12-10. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was compiled, started, tested, committed or pushed. P23 is DONE. ADR 0011, ADR 0012.

## Part A — no account on the S3 path (correction to P23)

- `platform/compose/minio.yml`: `pgsty/silo:RELEASE.2026-12-07T07-00-00Z` (MinIO fork), 127.0.0.1:9000
  (S3) / 9001 (console), volume `rota-miniodata`, healthcheck, creds from `.env`
  (`MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD`). `dev-up.ps1 -Stack minio`, `dev-down.ps1 -Stack minio`.
- Profile `aws` → MinIO `http://127.0.0.1:9000` by default (path-style, presigned GET unchanged).
  LocalStack: profiles `aws,localstack` (`application-localstack.properties`).
- Tests: `AbstractS3ArtifactApiTest` (shared tests 1-2), `AwsArtifactApiTest` (MinIO container, no token,
  runs in CI), `LocalStackArtifactApiTest` (only with `ROTA_LOCALSTACK_TESTS=true`).
- CI: no `LOCALSTACK_AUTH_TOKEN` any more; new step `Embedding model (scripts/fetch-model.ps1)`.
- `.env.example`: MinIO + vector DB keys; `LOCALSTACK_AUTH_TOKEN=` empty, optional.
- `verify_p23.ps1` checks the MinIO default and the LocalStack opt-in.

## Part B — RAG foundation

- `platform/compose/vector.yml`: `pgvector/pgvector:1.0.0-pg19`, 127.0.0.1:5433, volume `rota-vectordata`.
  `dev-up.ps1 -Stack vector`.
- Root pom imports `spring-ai-bom` 2.1.0; module `knowledge` (before bootstrap) uses
  `spring-ai-pgvector-store` + `spring-ai-transformers` (no starters), wired by hand under profile `rag`.
- Embeddings: all-MiniLM-L6-v2 ONNX (384 dims) in `target/models/all-MiniLM-L6-v2/` via
  `scripts/fetch-model.ps1` (SHA-256 checked against VERSIONS.md; `-Record` writes the hashes once).
- Application (pure Java): `KnowledgeStore`, `PolicySource`, `TextChunker`, `IngestKnowledge`,
  `SearchKnowledge`, `RecallAtK` (gate 0.8 constant).
- REST (profile `rag`, OpenAPI updated): `POST /api/knowledge/ingest` → `{documents, chunks}`;
  `GET /api/knowledge/search?q=&k=5` → `{query, k, results[{documentId,title,chunkId,text,score}]}`;
  bad q/k → 400 `invalid_parameter`.
- Corpus: 12 synthetic policies in `fixtures/policies/*.md`; `eval.json` 15 labelled queries, k = 5.
- Tests: `KnowledgeRagApiTest` (Testcontainers pgvector; 1 ingest+search, 2 no duplicate vectors,
  3 recall@5 >= 0.8 → `docs/eval/rag-recall.json`), `KnowledgeUseCasesTest`, `PolicyFilesTest`,
  ArchUnit (domain/application: no Spring AI/ONNX/DJL; `KnowledgeArchitectureTest`),
  `DefaultProfileWiringTest` (no knowledge beans by default).

## Local steps

1. `git pull --rebase origin main` (on the work branch).
2. `pwsh -NoProfile -File scripts/fetch-model.ps1 -Record` → VERSIONS.md gets the two SHA-256 values.
3. `pwsh -NoProfile -File scripts/verify.ps1 p24`, then `verify p08`, `verify p23`.
4. If an UNVERIFIED API (QUESTIONS.md P24 R1-R7) fails, fix in `knowledge/` and record the answer.
5. On green: STATE → P24 DONE, commit `docs/eval/rag-recall.json` + VERSIONS.md with the code.

## Known limits

- Port 9000 shared with SonarQube (`quality` stack).
- Ingest is upsert-only (stale chunks if a document shrinks).
- First run needs network for the model and the DJL tokenizer native library.
