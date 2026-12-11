# ADR 0015: Pin the ClickHouse line Langfuse is tested with, not the newest tag

- Status: Accepted (Samet, 2026-12-11; verified once P26 verify is green)
- Date: 2026-12-11
- Context phase: P26
- Related: ADR 0014 (self-hosted Langfuse), `VERSIONS.md` P26 c (c1 active pin 26.3.62.3, c2 history
  26.8.61.11), `platform/compose/llmobs.yml`, `.agent/STATE.md` "P26 BLOCKED after 3 attempts".

## Context

The project's default version rule is "newest stable tag, recorded with evidence in VERSIONS.md"
(AGENTS.md rule 1). For ClickHouse, Samet chose the LTS line over the newest regular line, and the newest
LTS tag was **26.8.61.11**.

ClickHouse is not used by Rota directly. It is Langfuse's storage, and Langfuse owns its schema: at
start it runs its own ClickHouse migrations. On the first local `verify p26` run, Langfuse 4.97.0
migration **0048**
(`ALTER TABLE ... MODIFY SETTING enable_block_number_column = 1, enable_block_offset_column = 1`) was
rejected by 26.8.61.11 with **Code 36** ("these settings can be set only when the table is created").
The migration table stayed dirty at 48 and langfuse-web refused to start. The same statement succeeds on
**26.3.62.3**, which is the exact ClickHouse tag in Langfuse v4.97.0's own `docker-compose.yml`.

## Decision

For a dependency that is the internal store of another pinned product, pin the version **that product
is released and tested with**, not the newest tag. Concretely:

- ClickHouse for Langfuse = the tag in the official Langfuse compose file of the pinned Langfuse release
  (today 26.3.62.3, an LTS `YY.3` line, also >= 25.12 as Langfuse v4 requires).
- When Langfuse is upgraded, ClickHouse moves to the tag of that release's compose file, in the same
  change, and VERSIONS.md records both with evidence.
- The superseded resolution stays in VERSIONS.md as history with its failure evidence (P26 c2), so the
  choice can be re-checked later.

"Newest is not always compatible" is the decision: compatibility with the owning product beats recency.

## Alternatives rejected

- **Keep 26.8.61.11 (newest LTS) and work around migration 48** (pre-create tables with the settings,
  skip or patch the migration, or edit `schema_migrations`): it forks Langfuse's schema management,
  breaks on the next Langfuse upgrade, and makes local state differ from what Langfuse supports.
- **Newest regular tag (26.11.x)**: further from what Langfuse tests, shorter support, same risk class.
- **Pin Langfuse to an older release that might accept 26.8**: trades a storage pin for an
  application pin chosen by guesswork, with no upstream evidence.

## Consequences

- VERSIONS.md P26 c shows 26.3.62.3 as active (c1) and 26.8.61.11 as superseded (c2) with Code 36
  evidence; verify_p26 "pins" checks llmobs.yml against the active row.
- 26.3 LTS support ends earlier (March 2027) than 26.8; the next Langfuse upgrade is the moment to move.
- Rule for future phases: when a pinned product ships a reference compose / Helm values file, its
  pins for that product's own backing services are the starting point, and a deviation needs evidence.
