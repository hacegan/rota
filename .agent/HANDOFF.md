# Handoff — P13 Elasticsearch search projection (company Claude sandbox → local Windows)

Date: 2026-12-01. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed; no git or docker command was run. P12 is DONE (see
STATE.md). Do not mark P13 DONE until `verify p13` exits 0 and p08/p12 stay green.

## P13 fix: searchByEmployeeAndDateRange returned empty (latest)

Status **CODE_WRITTEN_UNVERIFIED**. Nothing was run, nothing was committed.

**Root cause: a test race.** The search logic was not wrong for this case.
- `awaitDocument` polls `GET /rota-rosters/_doc/<id>`. That GET is realtime (it reads the
  translog), so it returns 200 while the listener's `PUT ...?refresh=wait_for` is still waiting
  for the refresh.
- `_search` sees only refreshed documents (default refresh interval: 1 s).
- Test 3 searched immediately and got `[]`. Tests 1, 2 and 4 never search right after
  `awaitDocument`. (Test 4 searches after a bulk with `refresh=wait_for` has returned.)

**The likely causes the brief listed, checked:**
- `employeeId` mapping: already `keyword` (strict mapping in `SearchIndex.MAPPING`). Unchanged.
- `assignments`: already `nested`, and the query is a `nested` query on the same path. A flat
  mapping would make the query fail with HTTP 400, not return empty. Unchanged.
- `must` / `filter`: every criterion is in `bool.filter`, an AND that does not affect scoring.
  Correct, unchanged.
- **Refresh not awaited: the root cause.** The test fix is described below.
- **Date format / time zone: hardened.** This could break other environments.
  - Documents used to carry `timestamptz` rendered by jsonb in the PostgreSQL *session* time zone.
  - Queries sent `OffsetDateTime.toString()`, e.g. `2026-11-23T04:30Z` (no seconds).
  - Both are now UTC with seconds: SQL `to_char(x at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')`
    in `RosterSearch.ASSIGNMENTS`, and `RosterSearch.utc(t)` = `t.toInstant().toString()`.

**Changed files:**
- `search/src/main/java/dev/rota/search/RosterSearch.java`: UTC dates in documents and query bounds.
- `search/src/test/java/dev/rota/search/SearchQueryTest.java`: range expectations now in UTC
  (`...07:00:00Z`, `...05:00:00Z`).
- `bootstrap/src/test/java/dev/rota/bootstrap/SearchApiTest.java`:
  - new `awaitSearchable` (polls `_count` by rosterId until 1);
  - test 3 uses `awaitSearchable`, all of its assertions are kept;
  - new regression tests `searchByEmployeeOnly`, `searchByDateRangeOnly` and
    `searchByEmployeeAndDateRangeCombined`. The combined test sends bounds in -05:00 and +09:00
    offsets to prove the bounds are instants.
- `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md` (P13 §Z).

**Default profile:** unchanged. No new beans, properties or profiles.

**Existing index:** documents indexed before this fix keep their old date strings. Elasticsearch
stores dates as epoch millis, so ranges still work. Run `POST /api/search/reindex` only if you
want the `_source` normalized.

**Local verify:**

```
verify p08
verify p12
verify p13
```

Mark P13 DONE only if all three exit 0.

## (Resolved) Elasticsearch tag: now 9.5.7 in VERSIONS.md

VERSIONS.md has no Elasticsearch image row, and AGENTS.md forbids invented versions, so **no tag
is written anywhere**:
- `elasticsearch.yml` uses `elasticsearch:${ELASTICSEARCH_TAG:-unresolved-...}`;
- `dev-up.ps1` reads the tag from VERSIONS.md;
- `SearchApiTest` reads VERSIONS.md at run time.

Add this one row to VERSIONS.md (highest stable tag of Docker Hub `library/elasticsearch`, resolved
like the redis tag in "P12 — Debezium audit + Redis"):

```
| `elasticsearch` (Docker image) | <tag> | https://hub.docker.com/v2/repositories/library/elasticsearch/tags |
```

No other file needs to change. Until then `verify p13` fails `versions` and SearchApiTest fails
with "VERSIONS.md has no `elasticsearch` (Docker image) row".

## Scope

- **Compose:** `platform/compose/elasticsearch.yml`.
  - Project `rota`, container `rota-elasticsearch`.
  - `discovery.type=single-node`, `xpack.security.enabled=false`,
    `ES_JAVA_OPTS=-Xms512m -Xmx1g`.
  - `127.0.0.1:9200:9200`, volume `rota-esdata`, healthcheck `_cluster/health?wait_for_status=yellow`.
  - No `version:` key. **DEV ONLY** warning at the top: security off, never expose it.
- **Module `search`** (`dev.rota.search`, depends on no other Rota module):
  - `SearchIndex`: JDK HttpClient to the REST API, index `rota-rosters`.
    - Strict mapping: keyword ids, dates, nested `assignments` {seatId, employeeId, skill, start, end}.
    - `ensureIndex`, `put(id)` with `refresh=wait_for`, `bulk`, `search` (with `filter_path`),
      `deleteIndex`.
  - `RosterSearch`:
    - `onEvent(rosterId)`: document from `roster` + `assignment` (PostgreSQL `jsonb_build_object`),
      `PUT _doc/<rosterId>`; an unknown roster is skipped with a warning.
    - `reindex()`: delete index, recreate, one bulk NDJSON from `read_roster` + `assignment`;
      returns the count.
    - `search(q, employeeId, from, to)`: query DSL (escaped), reply reshaped by PostgreSQL into
      `{total, rosters}`.
    - `onEvent` / `reindex` are synchronized.
  - `SearchListener`: record key = roster id → `onEvent`.
  - `SearchConfiguration` (`@Profile("search")`):
    - listener container on `rota[.].+[.]events`, group `rota-search` (own group), earliest,
      commit per record, `metadata.max.age.ms=5000`;
    - properties `rota.search.elasticsearch-url`, `rota.search.group-id`,
      `rota.search.topic-pattern`, `rota.kafka.bootstrap-servers`.
  - pom: spring-kafka 4.2.0 and spring-jdbc (Boot-managed). No Elasticsearch library.
- **Bootstrap:**
  - `SearchController` (`@Profile("search")`):
    - `GET /api/search/rosters` (from/to as ISO-8601 offset date-times; `from < to`; else 400
      `invalid_parameter`);
    - `POST /api/search/reindex` → `{"indexed": n}`.
  - `ErrorResponse.INVALID_PARAMETER`.
  - `RotaConfiguration` imports `SearchConfiguration`; `search & !postgres` fails at startup.
  - `application-search.properties`.
  - pom: `rota-search`.
- **Contract:** `rota.yaml`:
  - paths `/api/search/rosters` (`searchRosters`, query q/employeeId/from/to) and
    `/api/search/reindex` (`reindexSearch`);
  - schemas `SearchResult`, `SearchRoster`, `ReindexResult`; Error enum `invalid_parameter`.
- **Scripts:**
  - `dev-up.ps1 -Stack elasticsearch`: sets `ELASTICSEARCH_TAG` from VERSIONS.md and refuses
    without the row.
  - `dev-down.ps1 -Stack elasticsearch`. Both pass all five compose files; never `-v`.
  - `run-api-postgres.ps1 -Search`.
  - `.env.example`: `ELASTICSEARCH_URL`.
- **Tests:**
  - `bootstrap/SearchApiTest` (Testcontainers postgres:19.0, apache/kafka:4.4.0,
    elasticsearch:<VERSIONS.md>; profiles `postgres,events,search`; rosters solved through the
    API, published by the P10 poller):
    1. The document `_id = rosterId` exists with lastEventType, employeeIds and assignments.
    2. The roster's outbox event is re-sent with the same eventId. The document `_version` rises,
       and `_count` for the rosterId is 1.
    3. employeeId plus a ±30 min window around one of its shifts finds the roster; a window in 2000
       does not; `from=yesterday` gives 400 `invalid_parameter`.
    4. The read model is filled with the real P12 `ReadRosterStore` from the outbox rows. Then:
       `DELETE rota-rosters` → 404; `POST /api/search/reindex` returns indexed = read_roster count;
       both documents are back; `q=<rosterId>` finds it.
  - `search/SearchQueryTest` (4, no Docker): match-all, one nested query for employee + range,
    escaping of quotes/backslashes/newlines/control characters.
  - `search/SearchArchitectureTest` (2).
  - `DefaultProfileWiringTest` +1: no RosterSearch, SearchIndex or SearchController.
  - ArchUnit: `domainMustNotDependOnElasticsearch`, `applicationMustNotDependOnElasticsearch`;
    application must not depend on `dev.rota.search`.
- **`scripts/verify_p13.ps1`** (registered as `p13`):
  - static checks: layout, compose, versions (incl. the VERSIONS.md row), search (own group, id),
    profile, contract;
  - then docker, `compose config` for all five files, build, test;
  - reports: searchtests, wiring, archunit, plus the static archrules check.

## What local must run

```powershell
# 1. add the elasticsearch row to VERSIONS.md (see Blocker), commit it with the local verify
git pull --rebase origin main
# Docker Desktop must be running (Testcontainers); Elasticsearch needs ~1 GB heap
pwsh -NoProfile -File scripts/verify.ps1 p08   # default profile unchanged (E2E)
pwsh -NoProfile -File scripts/verify.ps1 p12   # projection unchanged; dev-up/down now pass elasticsearch.yml
pwsh -NoProfile -File scripts/verify.ps1 p13
```

Then:

1. Record the exact outputs and exit codes in `.agent/STATE.md`.
2. Optional manual check:
   - `dev-up.ps1 -Stack all`, then `dev-up.ps1 -Stack elasticsearch`, then
     `run-api-postgres.ps1 -Events -Projection -Search` (projection needs `-Stack redis` too).
   - `POST /api/rosters/solve?fixture=mini`, then `GET /api/search/rosters?q=mini`.
   - `dev-down.ps1 -Stack all`.
3. Failures:
   - Mechanical fixes are allowed:
     - a REST detail for the resolved Elasticsearch major (X2);
     - the healthcheck probe (X3);
     - script plumbing and timeouts.
   - These go back to Opus:
     - document shape or mapping;
     - search semantics;
     - test expectations.
4. Mark P13 DONE only if `verify p13` exits 0 and p08/p12 stay green.

## Expected result (predicted, not observed)

| Check | Prediction |
| --- | --- |
| p08 | Green; the default profile has no search beans |
| p12 | Green; projection unchanged |
| p13 versions | FAIL until the VERSIONS.md row exists, then OK |
| p13 other static checks, docker, config | OK |
| p13 build, test | OK if X2/X3 hold. SearchApiTest adds about 1-2 min (Elasticsearch startup) |
| p13 searchtests, wiring, archunit, archrules | OK |

## Known risks

- **Version blocker** (X1): nothing runs Elasticsearch until the VERSIONS.md row exists.
- **REST API differences in the resolved major** (X2), e.g. a 9.x change to a parameter.
- **Index deleted outside the app** (X4): the next event auto-creates a dynamic mapping; run
  reindex.
- **Search documents read write-side assignment rows** (Y2): a deliberate coupling, because
  neither the events nor the read model carry employees or times.
- **Elasticsearch is dev-only and insecure** (Y9).
- **ROADMAP:** P13 "Persistence (SQLite)" was replaced (Y1).

## Changed files

Modified:

- `pom.xml`: module `search` (before `bootstrap`)
- `.env.example`: `ELASTICSEARCH_URL`
- `domain/src/test/java/dev/rota/domain/ArchitectureTest.java`: Elasticsearch rule
- `application/src/test/java/dev/rota/application/ApplicationArchitectureTest.java`: Elasticsearch
  rule, search package
- `bootstrap/pom.xml`: `rota-search`
- `bootstrap/src/main/java/dev/rota/bootstrap/RotaConfiguration.java`: import
  `SearchConfiguration`, fail-fast bean
- `bootstrap/src/main/java/dev/rota/bootstrap/ErrorResponse.java`: `INVALID_PARAMETER`
- `bootstrap/src/test/java/dev/rota/bootstrap/DefaultProfileWiringTest.java`: +1 test
- `docs/contracts/openapi/rota.yaml`: search + reindex endpoints, schemas, error code
- `scripts/dev-up.ps1`, `scripts/dev-down.ps1`: `-Stack elasticsearch`, `elasticsearch.yml`,
  tag from VERSIONS.md
- `scripts/run-api-postgres.ps1`: `-Search`
- `scripts/verify.ps1`: register `p13`
- `docs/plan/ROADMAP.md`: P13 row and section, with the reason
- `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

New:

- `platform/compose/elasticsearch.yml`
- `search/pom.xml`
- `search/src/main/java/dev/rota/search/`: `RosterSearch.java`, `SearchConfiguration.java`,
  `SearchIndex.java`, `SearchListener.java`
- `search/src/test/java/dev/rota/search/`: `SearchArchitectureTest.java`, `SearchQueryTest.java`
- `bootstrap/src/main/java/dev/rota/bootstrap/SearchController.java`
- `bootstrap/src/main/resources/application-search.properties`
- `bootstrap/src/test/java/dev/rota/bootstrap/SearchApiTest.java`
- `scripts/verify_p13.ps1`

Not changed: VERSIONS.md (the tag must be resolved locally), messaging, persistence (no migration),
projection, other compose files, STACK.md, AGENTS.md, earlier verify scripts, P09-P12 tests.
