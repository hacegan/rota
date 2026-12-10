# ADR 0012: RAG foundation with local ONNX embeddings and pgvector; no external AI dependency

- Status: Proposed (P24, code written, not verified yet)
- Date: 2026-12-10
- Context phase: P24 (Part B)
- Related: `VERSIONS.md` P24 (`pgvector/pgvector` 1.0.0-pg19, `spring-ai-bom` 2.1.0, embedding model
  files with SHA-256), `platform/compose/vector.yml`, module `knowledge`, `fixtures/policies/`,
  `docs/eval/rag-recall.json`.

## Context

Planners ask policy questions ("how much rest between shifts?", "can a 17-year-old work nights?").
The answers live in shift and labour policy documents. A retrieval layer (RAG) is the foundation for
any later assistant: find the right policy passage for a question.

Constraints: no external AI API, no API key, no paid service; reproducible from a fresh clone; the
default profile must not change; domain and application stay framework-free (ADR 0001/0003 ArchUnit
rules).

## Decision

1. **Embeddings run locally**: Spring AI `TransformersEmbeddingModel` (ONNX Runtime + DJL tokenizer) with
   `all-MiniLM-L6-v2` (384 dimensions). `scripts/fetch-model.ps1` downloads `model.onnx` and
   `tokenizer.json` into `target/models/` (gitignored, never committed), checks SHA-256 against
   VERSIONS.md, and is idempotent. The hashes are recorded once with `-Record` and committed.
2. **Vectors in pgvector**, on a **separate** PostgreSQL instance (`platform/compose/vector.yml`,
   127.0.0.1:5433, volume `rota-vectordata`), not in the roster database: the RAG data has its own
   lifecycle and can be dropped and re-ingested at any time. Spring AI `PgVectorStore`, cosine distance,
   HNSW index, table `rota_knowledge`.
3. **Spring AI library modules only, no starters**, wired by hand in `KnowledgeConfiguration` under
   profile `rag`. Nothing is auto-configured, so other profiles do not change (DefaultProfileWiringTest).
   Spring AI versions come from the BOM in the root pom.
4. **Hexagonal split**: ports `KnowledgeStore`, `PolicySource` and use cases `IngestKnowledge`,
   `SearchKnowledge`, `RecallAtK` in `application` (pure Java); Spring AI lives only in `knowledge`.
   ArchUnit enforces "no Spring AI / ONNX / DJL in domain or application".
5. **Idempotent ingest**: chunk ids are name-based UUIDs of (document id, chunk index), and the store
   upserts by id, so a second ingest replaces rows instead of adding vectors.
6. **Quality gate**: recall@5 over `fixtures/policies/eval.json` (labelled query → expected documents),
   written to `docs/eval/rag-recall.json`; the gate is **0.8**, fixed in code (`RecallAtK.GATE`), not in
   the eval file. The gate is never lowered to pass; a miss means better chunking, data or model.

## Consequences

- The first build needs network once for the model (about 90 MB) and the DJL tokenizer native library;
  afterwards it runs offline. CI fetches the model in its own step.
- ONNX Runtime and DJL add native libraries to the build; the dependency gates (trivy) cover them.
- `all-MiniLM-L6-v2` is English-only and small. It is a baseline, swappable behind `KnowledgeStore`
  and the model directory; any swap re-runs the recall gate.
- Ingest is upsert-only: if a document shrinks, its trailing chunks remain until the table is dropped
  (`shortcut`, recorded in QUESTIONS.md; fix with a delete-by-documentId before upsert when documents
  start to change).

## Alternatives rejected

- **Hosted embedding API (OpenAI, etc.):** needs a key and an account, sends data out.
- **Ollama:** another daemon and model pull to manage; heavier than an in-process ONNX model.
- **Elasticsearch kNN (already in the stack, P13):** possible, but pgvector keeps RAG on plain
  PostgreSQL and SQL, and Spring AI's PgVectorStore is the most direct fit.
- **Same PostgreSQL as the roster store:** couples two lifecycles and needs the pgvector extension in the
  main image.
