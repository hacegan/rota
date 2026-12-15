# Open questions — Rota

Written by company Claude sandbox, 2026-11-25 (P03). Nothing here was compiled or run.

## F1 — RESOLVED (2026-11-25): `fixtures/mini` infeasibility was genuine, not a config bug

Resolved by adding one E3 availability window on Friday 2026-11-27 08:00-14:00
(Europe/Istanbul) so E3 covers S09 (barista), reducing E1 to 24 h weekdays + 12 h weekend = 36 h.
Mini now assigns all 14 seats with 0 hard violations. `fixtures/tight` unchanged and stays
infeasible by design (0 hard, 3 unassigned with reasons). No constraint/weight/hard rule
changed. See `fixtures/mini/README.md` and `docs/design/TIMEFOLD-VERIFIED.md` (F1 section).

D1 says mini = every shift assigned, 0 hard violations. Under the hard rules as written,
that is impossible. `MiniFixtureSolveTest` and `verify p03 / solve-mini` are expected to
**fail with 1 empty seat (medium -360)**.

Derivation (week 2026-W48, all shifts 6 h):

- Weekday barista S01, S03, S05, S07, S09: only E1 has `barista` and weekday availability
  (E3 is Sat/Sun only). So E1 = 30 h on weekdays.
- Weekday cashier S02..S10: E2 = 5 × 6 h = 30 h = E2 max. Fine.
- Weekend S11, S12 (Sat) and S13, S14 (Sun): E2 has no weekend availability. Same-day
  08-14 + 14-20 gives 0 h rest, so H4 allows **one seat per person per day**. That means
  2 people per day: E1 and E3 on both days.
- E1 would then reach 30 + 12 = **42 h > 40 h** (H5). Only 3 of the 4 weekend seats can be filled.

Ways to fix it (Samet decides; nothing changed here):

1. Give E3 one weekday barista window (e.g. Fri 08-14). E1 drops to 24 h on weekdays plus 12 h at the weekend = 36 h.
2. Raise E1 `max_hours_per_week` to 42.
3. Exempt same-day double shifts from H4. Not recommended: it changes a hard (legal) rule.

## A — Timefold API used but not in the CONFIRMED list of TIMEFOLD-VERIFIED.md

These can't be avoided if the solver is to run. Each is confined to the file named.
The local compile settles the signatures (A1-A8); the local test run settles behaviour.
After a green local run, move each item to CONFIRMED in TIMEFOLD-VERIFIED.md with the
command and output.

| # | Item | Used in | How to settle |
| --- | --- | --- | --- |
| A1 | `ConstraintProvider` interface, `defineConstraints(ConstraintFactory)` returning `Constraint[]`, type `Constraint` | `RotaConstraintProvider`, `TimefoldBehaviourTest` | compile; `javap ai.timefold.solver.core.api.score.stream.ConstraintProvider` |
| A2 | Stream ops: `filter`, `groupBy(Function, UniConstraintCollector)`, `penalize(Score)`, `penalize(Score, ToIntFunction)`, `penalize(Score, ToIntBiFunction)`, `asConstraint(String)` | `RotaConstraintProvider` | compile; javap `UniConstraintStream`, `BiConstraintStream` |
| A3 | `ConstraintCollectors.sum(ToIntFunction)`: the name is CONFIRMED, the parameter type is not | `RotaConstraintProvider.maxHoursPerWeek` | compile |
| A4 | `new HardMediumSoftScore(structural, hard, medium, soft)`: canonical record constructor. Order comes from the javap field order; it is public by JLS. The meaning of `structuralScore` is unknown, so 0 is assumed neutral | `Scores` | compile; test that `H1` on an unqualified seat yields `-360hard` in a solve |
| A5 | `ConstraintVerifier.build(provider, solutionClass, entityClass...)`, `verifyThat(BiFunction)`, `given(Object...)`, `penalizesBy(int)` | `RotaConstraintProviderTest`, `TimefoldBehaviourTest` | compile + test run |
| A6 | `SolverFactory.create(SolverConfig)`, `buildSolver()`, `Solver.solve(solution)`; `SolverConfig.withSolutionClass/withEntityClasses/withConstraintProviderClass/withTerminationConfig` | `RosterSolver` | compile + solve tests |
| A7 | `TerminationConfig.withSpentLimit(Duration)`, `withUnimprovedSpentLimit(Duration)`. Wall-clock limits were chosen because step-count limits may be phase-only (unverified). **NFR1 risk:** the stopping point is time-based, so results may differ between runs if the optimum isn't reached within 3 s unimproved | `RosterSolver` | compile; run the solve tests twice and compare the reports |
| A8 | `@ValueRangeProvider` / `@PlanningVariable` linked by type, without `id` / `valueRangeProviderRefs` | `RotaSchedule`, `ShiftSeat` | solve test runs without a "no value range" error |

Status after the green local P03 run (STATE.md, "Local verify (green, 2026-11-25)"): A1-A8
all compiled and their tests passed. They are not yet listed as CONFIRMED in
TIMEFOLD-VERIFIED.md; local should move them there with that run as evidence.

## B — Existing UNVERIFIED items (TIMEFOLD-VERIFIED.md) and how P03 handles them

| # | Item | P03 handling |
| --- | --- | --- |
| 2 | Records as facts / entity needs no-arg ctor + mutable fields | Avoided: `PlanningEmployee` is a final class; `ShiftSeat` and `RotaSchedule` have public no-arg constructors and setters |
| 3 | Does `forEach` skip unassigned? | Probed by `TimefoldBehaviourTest.forEachSkipsUnassignedSeats` (expects yes). The hard constraints also filter `employee != null` themselves, so they are correct either way |
| 5 | Termination names / determinism | See A7 |
| 7 | Does the construction heuristic fill empty seats in its first pass? | **Not answered in P03.** It needs a construction-heuristic-only phase config (`ConstructionHeuristicPhaseConfig`, unverified), which is outside this scope |
| 1, 4, 6, 8 | non-annotation metadata, loadBalance, ProblemChange, ConstraintWeightOverrides | Not used in P03 |

## C — Assumptions made in code (not decided in DECISIONS.md)

- **C1 Week for H5:** ISO Mon-Sun in the site zone. A shift crossing the week boundary counts in its **start** week (`PlanningMapper.weekKey`). CONSTRAINT-MODEL Q3 is still open.
- **C2 H4 counts every pair**, not only consecutive shifts. With 3+ shifts close together it overcounts, but hard must reach 0 anyway.
- **C3 tight has no timezone** and uses the `day + HH:mm` format. The test loader defaults it to Europe/Istanbul (D3).

## P04 (2026-11-25, company Claude sandbox; nothing compiled or run)

### D — Timefold API used in P04 that is neither CONFIRMED nor exercised by the green P03 run

Each item is confined to one or two constraint methods, so a failure is local.

| # | Item | Used in | How to settle |
| --- | --- | --- | --- |
| D1 | `UniConstraintStream.ifNotExists(Class, BiJoiner...)` | `RotaConstraintProvider.preferredDateMissed`, `contractUnused` | compile; `SoftConstraintProviderTest.s1_*Preferred*`, `s4_*Seat` |
| D2 | Two-mapping `Joiners.equal(Function<A,T>, Function<B,T>)` (the one-mapping form is proven) | same two methods | compile |
| D3 | `ConstraintCollectors.toSet(Function)` signature and result type `Set<Integer>` (name CONFIRMED) | `RotaConstraintProvider.weekendFairness` | compile; `s2w_*` tests |
| D4 | `ConstraintFactory.forEach` over a **problem fact** class (`PlanningEmployee`, `PlanningPreference`), not an entity | `contractUnused`, `preferredDateMissed` | `s4_penalizesEmployeeWithNoSeat`, `s1_penalizesMissedPreferredDate` |
| D5 | A second `@ProblemFactCollectionProperty` on the solution (`preferences`) next to the value-range one | `RotaSchedule` | solve tests run |

If D1 or D2 does not compile, it is **not** a mechanical fix: the zero-seat and missed-preference
cases need another stream shape (Opus decides). If only an import or type name differs, it is
mechanical.

### E — `loadBalance` is not used

`ConstraintCollectors.loadBalance` exists (CONFIRMED) but its exact formula is UNVERIFIED
(TIMEFOLD-VERIFIED.md #4). P04 does not use it. Fairness uses our own convex formula from
CONSTRAINT-MODEL §4: per employee `count² × 1000 / max hours` (integer division), summed. The
constant `−A²/C` term is dropped, which is exact when the total count A is the same between
compared rosters. Because it is our formula, ConstraintVerifier tests assert exact values. If a
later phase switches to `loadBalance`, its tests must become relative (balanced < skewed) until
the formula is verified.

### F — Assumptions made in P04 code (please confirm or correct)

- **F1 Previous roster matched by shift id.** `previous-roster.json` covers 2026-11-16/22 but names
  shift ids (S02, S04) that also exist in the current week. P04 treats a shift id as a recurring
  slot: seat i of shift X compares with the i-th previous entry for X. If previous ids are meant to
  be different shifts, S3 needs a date-shift or pattern rule instead.
- **F2 `pinned` ignored.** Carried in `PreviousAssignment` but unused until incremental repair.
- **F3 Contract 0 = no target.** S4 applies only when `contract_hours_per_week > 0`. A missing field
  (tight) loads as 0.
- **F4 S4 zero-seat case is per horizon, not per week.** An employee with no seat at all gets
  `contract × weeks in horizon`. An employee with seats in some weeks but not others is not
  penalized for the empty weeks. Fixtures are one week, so this does not show yet.
- **F5 S1 PREFER/AVOID target is a date** (D4 fixture format). Matching uses the seat's start date in
  the site zone. A night shift starting 23:00 counts for its start date.
- **F6 Weekend unit = weekends touched**, not seats (CONSTRAINT-MODEL §4.5). Night = overlaps
  00:00-06:00 local on any day the seat spans (D3).
- **F7 Soft weights are placeholders** (`SoftWeights`): stability 1000/seat, contract 1/min,
  fairness 1 × scaled formula, preference 50. Order follows CONSTRAINT-MODEL §2; numbers are not
  calibrated.
- **F8 REQUIREMENTS mismatch.** REQUIREMENTS.md lists S2 as "balance scheduled hours" and S4 as
  "out of scope: cost". P04 implements night/weekend fairness and contract-hours deviation as
  instructed. REQUIREMENTS.md was not edited; Samet should decide whether to update it.

P04 status after the green local run (STATE.md, "Local verify (green, 2026-11-25, P04)"): D1-D5
compiled and their tests passed. Local should move them to CONFIRMED in TIMEFOLD-VERIFIED.md.

## P05 (2026-11-25, company Claude sandbox; nothing compiled or run)

### G — Timefold usage in P05

- **G1 `@PlanningPin` on a `boolean` field** (`ShiftSeat.pinned`). The annotation is CONFIRMED
  (marker, TIMEFOLD-VERIFIED.md corrected #3). That the solver never changes a pinned entity is
  **behaviour**, not shown by the jar. `SickRepairTest.pastPinnedAssignmentsNeverMove` proves or
  refutes it.
- **G2 Warm start.** `Solver.solve(schedule)` with seats already holding employees (proven API,
  same call as P03/P04). The assumption is that the solver keeps those values as its starting
  point instead of rebuilding from scratch. `SickRepairTest.unaffectedAssignmentsStayUnchanged`
  checks the outcome. Even a cold start would be pulled back by S3 stability, so that test proves
  the result, not the mechanism.
- **G3 Determinism: UNVERIFIED** (TIMEFOLD-VERIFIED.md #5, termination is wall-clock).
  `SickRepairTest.repeatedRepairIsDeterministic` is written but `@Disabled`. Enable it only after
  determinism is CONFIRMED.
- **No `ProblemChange`.** The repair is a batch re-solve (`RosterRepairer`).

### H — Assumptions in P05 code (please confirm or correct)

- **H1 "Now" = report time.** `SickCall.reportedAt` is the cut: a seat whose start is before it is
  pinned (in-progress seats included). There is no separate `now` input.
- **H2 The past is not rewritten.** Availability is removed only for the part of the sick period from
  the report onward (`SickCall.effectivePeriod`). Otherwise pinned past seats of the sick employee
  would show as H2 violations.
- **H3 Freed seats have no stability reference.** Reassigning them is the point of the repair, so
  they don't count as changes for S3. They do count in the change list.
- **H4 Stability reference = published roster**, not `previous-roster.json` (dropped during repair).
- **H5 No repair window** (CONSTRAINT-MODEL §5.2) and **no urgency weighting** (§5.4). All future seats
  can move, each change costs a flat 1000 (P04 `SoftWeights.STABILITY`).
- **H6 Pinned empty seats stay empty.** A seat published empty in the past keeps its medium penalty.
- **H7 `fixtures/sick` adds one E3 window (Wed 14-20).** Without it the repair is impossible
  (`fixtures/sick/README.md`).
- **H8 ROADMAP P05 was Ingestion.** It is now sick-call repair; ingestion is deferred, to be
  scheduled by Samet before P11 CLI.

## P06 — REST API v1 (2026-11-25)

No new Timefold API. The bootstrap adapter only calls the solver module's own public classes
(`RosterSolver(Duration, Duration)`, `RosterSolver.solve`, `RosterRepairer(RosterSolver)`,
`RosterRepairer.repair`, `SolveResult`, `RepairResult`), all proven by the green P03-P05 runs.

### J. Spring Boot 4.1.2: UNVERIFIED (no sandbox build; confirm on the local run)

- **J1 Jackson major version.** Boot 4 is expected to ship Jackson 3 (`tools.jackson.*`), not
  Jackson 2 (`com.fasterxml.jackson.*`). Isolation:
  - No code imports Jackson.
  - The DTOs are plain records with String/long/boolean/List fields only.
  - Times are pre-formatted ISO strings.
  - Fixtures are parsed by `FixtureJson` (a copy of the test `MiniJson`), not by Jackson.

  Assumption: Spring MVC serializes records via their accessors, and `null` fields are written as
  JSON `null` (the default inclusion). If `changes[].before`/`after` nulls are omitted instead, the
  contract (required, nullable) and a future LEFT_EMPTY test need adjusting; current tests do not
  hit a null.
- **J2 Starter name.** `bootstrap/pom.xml` uses `spring-boot-starter-webmvc` (the Boot 4 name). If
  Maven cannot resolve it, the mechanical fix is `spring-boot-starter-web`. That is the same
  dependency set, so local opencode may make that change.
- **J3 Test setup.** `RosterApiTest` uses `@SpringBootTest` plus
  `MockMvcBuilders.webAppContextSetup(WebApplicationContext)` from spring-test.
  `@AutoConfigureMockMvc` is not used, because its package and module changed in Boot 4.

  Assumptions:
  - `spring-boot-starter-test` still brings spring-test, JUnit Jupiter, Hamcrest and json-path.
  - `@SpringBootTest` with the default `webEnvironment` gives a `WebApplicationContext` when
    webmvc is on the classpath.
- **J4 JUnit version mix.** domain, solver and application pin `junit-jupiter` 6.1.3. bootstrap
  takes JUnit from the Boot parent (`spring-boot-starter-test`). If surefire reports a JUnit
  Platform version clash, the mechanical fix is to align bootstrap on 6.1.3.

### K. P06 assumptions and decisions

- **K1 ROADMAP P06 was "Scheduler v1 (greedy)".** It was replaced by the REST API because Timefold
  already produces complete legal rosters. P07 "Scoring" and P08 "Search (beats greedy)" still
  describe a hand-written engine and probably need re-scoping by Samet too. Not changed here.
- **K2 Fixture reading is duplicated.** The main code has `bootstrap/FixtureFiles` + `FixtureJson`;
  the tests have `solver/src/test/.../fixture/FixtureLoader` + `MiniJson`.
  - Main code cannot use test classes.
  - The test copy sits 8 folders deep, which the company sandbox's file bridge cannot stage, so it
    was left untouched.
  - The later ingestion phase (H8) should replace both copies with one production reader.
- **K3 Fixture allowlist.** Solve accepts `mini` and `tight`; repair accepts `sick`. This is checked
  in the use cases (`SolveRoster.FIXTURES`, `RepairSickCall.FIXTURES`). `FixtureFiles` also rejects
  any name outside `[a-z0-9][a-z0-9-]*` and any path leaving `fixtures/`.
- **K4 Fixtures folder.** `rota.fixtures-dir` if set. Otherwise the first `fixtures/` found walking
  up from the working directory, which covers surefire in `bootstrap/` and the repo root.
  `run-api.ps1` passes it explicitly.
- **K5 Solve is synchronous.** A request blocks for the solver run: about 3-30 s, with the same
  termination as the solver tests (PT30S spent, PT3S unimproved). An async job API is a later phase.
- **K6 In-memory store.** Ids are `r1`, `r2`, … per process. Rosters are lost on restart; P13
  adds persistence.
- **K7 Status codes.** Solve and repair return **201 Created** with `Location: /api/rosters/{id}`.
  Errors use a simple `{error, message}` body, not problem+json; problem+json stays in P14.
- **K8 `feasible` = hard score 0.** Empty seats (medium < 0) do not make a roster infeasible.
  Tight is "feasible" with 3 unassigned seats, which are listed with reasons.

## P07 — Calendar demo UI (2026-11-27)

### L. Frontend toolchain: UNVERIFIED (no sandbox install or build; confirm on the local run)

- **L1 TypeScript 7.0.2 with Next.js 16.4.6.** TypeScript 7 is the native (Go) compiler. Two risks:
  - Whether its `tsc` accepts this `tsconfig.json` unchanged. Only long-standing options are used:
    `target ES2022`, `module esnext`, `moduleResolution bundler`, `strict`, `jsx preserve`, the
    `next` plugin. No `baseUrl`/`paths`, `esModuleInterop` or `downlevelIteration`.
  - Whether Next's own build-time type check can drive TypeScript 7. Isolation:
    `next.config.mjs` sets `typescript.ignoreBuildErrors: true`, and type checking runs as its own
    verify step (`npm run typecheck`) before `next build`. Next still needs the `typescript`
    package installed and may rewrite `tsconfig.json` on first build (`jsx`, `include`); such a
    rewrite is expected, not an error.

  Fallback if `tsc` 7 or `next build` refuses: Samet records a TypeScript 5.x/6.x GA version in
  VERSIONS.md and local changes the one pin in `web/package.json`. That is a mechanical change.
- **L2 `next typegen`.** The typecheck script runs `next typegen && tsc --noEmit`. `next typegen`
  writes `next-env.d.ts` (and the route types) without a full build, so `tsc` knows the CSS-import
  and Next types on a clean checkout. `next-env.d.ts` is gitignored because Next regenerates it.
  If `next typegen` does not exist in 16.4.6, the mechanical fix is to swap the order in
  `verify_p07.ps1` (build first, which also writes `next-env.d.ts`, then `tsc --noEmit`).
- **L3 `@types/react-dom` is not in the allowed list.** The app never imports `react-dom`
  directly (App Router renders it), so no types for it are needed. If Next's setup check insists
  on `@types/react-dom`, that is a new dependency: ask Samet, don't add it silently.
- **L4 package-lock.json.** It is not written by the sandbox. The first `npm install` on local
  creates `web/package-lock.json`; commit it from company Windows.

### M. P07 assumptions and decisions

- **M1 ROADMAP P07 was "Scoring".** It was replaced because the Timefold score (P03/P04) is that
  scoring function and the API already returns it. P08 "Search (beats greedy)" still describes a
  hand-written engine (K1); not changed here.
- **M2 CORS added to the backend** (`WebCorsConfiguration`, `rota.cors.allowed-origins`, default
  `http://localhost:3000`, GET/POST on `/api/**`, `Location` exposed). Without it the browser blocks
  every call from the Next dev server (port 3000) to the API (port 8080). The alternative was a
  Next rewrite proxy. It was not chosen because the task asks for a browser-side
  `NEXT_PUBLIC_API_BASE`. Covered by `CorsTest` (allowed origin passes, other origin 403).
- **M3 Columns come from the API only.** The API returns employee ids, not names, and no employee
  list. Columns are every employee with a seat plus every employee who lost a seat in a repair.
  An employee with no seat at all does not appear. A names/employees endpoint would be an API
  change (P14).
- **M4 Days use the local date of the seat's start, in the roster's zone.** The API already formats
  times in that zone, so the UI reads the date and time from the string prefix. There is no
  browser-timezone conversion. A seat ending after midnight shows "+1".
- **M5 Diff marking.** Changes come from the API's `changes` list.
  - In the new employee's cell, a seat with a change is "changed" (highlighted, note "was E2").
  - In the old employee's cell, the same seat is shown "removed" (struck through, note "now E3").
  - A whole cell is highlighted when it holds either.
  - LEFT_EMPTY seats appear in the Unassigned column and the change list.
  - Pinned seats show "pinned".
- **M6 No JS unit tests.** Only the six packages are allowed, so there is no test runner. The pure
  functions in `web/lib` are ready for one; adding it is a dependency decision for Samet.
- **M7 One request at a time.** Buttons are disabled while a solve runs (3-30 s, K5); a new click
  after it ends aborts nothing. Unmounting aborts the in-flight request.

## P08 — Browser E2E demo smoke (2026-11-27)

### N. Playwright toolchain: UNVERIFIED (no sandbox install or run; confirm on the local run)

- **N1 `@playwright/test` 1.65.1 config API.** The config uses long-standing options:
  `defineConfig`, `devices["Desktop Chrome"]`, `webServer` as an array with `command`, `cwd`, `url`,
  `timeout`, `reuseExistingServer`, `env`, `stdout`, `stderr`, and `expect.timeout`.
  - Playwright transpiles `playwright.config.ts` and the spec itself; no `typescript` package is
    needed in `e2e/`.
  - `__dirname` assumes the CommonJS loading Playwright uses when `package.json` has no
    `"type": "module"`.
- **N2 webServer commands on Windows.** Playwright runs each command through the shell:
  - API: `pwsh -NoProfile -File scripts/run-api.ps1 -SkipBuild -Port 8080` (cwd: repo root);
  - Web: `npm run build && npm run start -- --port 3000` (cwd `web/`).

  Playwright stops both when the run ends. Assumption: on Windows it kills the whole process tree,
  including the `java` child of `pwsh`. If a `java` process is left on port 8080, the next run's
  port check fails clearly. Stop it by hand (that is not a repo change).
- **N3 Chromium download.** `npx playwright install chromium` downloads into the user's
  Playwright cache (`%LOCALAPPDATA%\ms-playwright`), outside the repo. A proxy or offline machine
  makes this step fail. That is an environment problem, not a code one.

### O. P08 assumptions and decisions

- **O1 ROADMAP P08 was "Search (beats greedy)".** It was replaced because Timefold is the search
  engine and P06 removed the greedy baseline (K1, M1).
- **O2 Separate `e2e/` package.** It is separate rather than a devDependency in `web/`, so:
  - the P07-verified `web/package.json` (exactly six packages, checked by `verify_p07.ps1`) stays
    unchanged;
  - the browser tooling stays out of the app.
- **O3 Property rename `rota.cors.allowed-origins` → `rota.web.origin`.** This follows the P08
  instruction. Same default (`http://localhost:3000`), same behaviour, and a comma-separated list
  is still accepted. Anyone who set the old property in a local override must rename it; the
  repo has no other use of it.
- **O4 Tests use the page's existing classes and ARIA labels**: `table.week`, `.entry-assigned`,
  `.entry-empty`, `.entry-changed`, `.entry-removed`, `td.cell.changed`, the regions "Score",
  "Unassigned seats" and "Changes", and the button names. No `data-testid` was added, so the web
  app is unchanged apart from one error-hint string.
- **O5 Expected numbers come from the solver/API tests:**
  - mini: 14 seats, all assigned (P03);
  - tight: 3 unassigned (P03);
  - sick: exactly one change, S06#0 E2 → E3 (P05/P06), which gives 2 highlighted cells.

  If the solver ever finds a different equally good repair, test 3 fails. That is a solver
  question for Opus, not a test to loosen.
- **O6 `CI=1` in `verify_p08.ps1`.** Playwright then always starts fresh servers and never reuses
  a stale API or web app. Running `npx playwright test` by hand reuses running ones.
- **O7 Screenshot `docs/demo/rota-demo.png`** is full-page at 1440×900 after the sick repair. It
  is not gitignored: commit it from company Windows after a green run.

## P09 — PostgreSQL persistence (2026-11-27)

### P. UNVERIFIED (no sandbox build, no Docker; confirm on the local run)

- **P1 Boot-managed library versions.** Versions not in VERSIONS.md come from the Spring Boot
  4.1.2 parent's dependency management, like `spring-boot-starter-test` before:
  `spring-data-jpa`, `hibernate-core`, `HikariCP`, `org.postgresql:postgresql`.

  Explicit versions from VERSIONS.md: Flyway 13.13.0 (core + database-postgresql) and Testcontainers
  2.0.5. If the parent does not manage one of the four, the build names it. The mechanical fix is
  adding the version Samet records in VERSIONS.md.
- **P2 No Spring Boot persistence auto-configuration, on purpose.** `persistence` depends on plain
  libraries, not `spring-boot-starter-data-jpa`/`-flyway`. `PersistenceConfiguration`
  (`@Profile("postgres")`) builds:
  - a HikariDataSource;
  - Flyway (migrate at startup);
  - a `LocalContainerEntityManagerFactoryBean` with `HibernateJpaVendorAdapter`;
  - a `JpaTransactionManager`;
  - `@EnableJpaRepositories`.

  Assumption: Boot 4's auto-configuration is modular (JDBC/JPA/Flyway auto-config only with their
  `spring-boot-*` modules), so the default profile creates no DataSource even though Hikari,
  Hibernate and Spring Data are on the classpath. `DefaultProfileWiringTest` asserts exactly that.

  If Boot still auto-configures a DataSource in the default profile, the fix is an Opus decision:
  exclude it or restructure. It is not mechanical.
- **P3 Flyway 13.13.0 with PostgreSQL 19.0.** It uses only `Flyway.configure().dataSource(…)
  .locations(…).load().migrate()`, an API stable for many releases.
  - Flyway may warn that PostgreSQL 19 is newer than it was tested with. A warning is fine.
  - A hard "unsupported version" error needs Samet: Flyway or postgres versions in VERSIONS.md.
- **P4 Postgres image data path.** postgres 18+ images moved `PGDATA` under a versioned
  subdirectory of `/var/lib/postgresql`, so the volume `rota-pgdata` is mounted at
  `/var/lib/postgresql`. If the 19.0 image still uses `/var/lib/postgresql/data` directly, data
  still persists (it is inside the mount). Confirm the healthcheck passes with `dev-up.ps1`.
- **P5 Testcontainers 2.0.5 API.** Only core classes are used: `GenericContainer`,
  `DockerImageName`, `Wait.forLogMessage`, `getHost`, `getMappedPort`, and the started-in-static-init
  pattern. They come from the `testcontainers` artifact with no module artifacts, because 2.0
  renamed modules and moved `PostgreSQLContainer`. Spring wiring uses spring-test's
  `@DynamicPropertySource`. Containers are removed by Ryuk at JVM exit.
- **P6 Hibernate mapping.**
  - `Instant` → `timestamptz`.
  - `@ElementCollection` + `@OrderColumn(name = "position")` → collection tables with primary key
    `(roster_id, position)`.
  - Field access on `@Embeddable` row classes.
  - Hibernate never touches the schema (`hibernate.hbm2ddl.auto=none`); Flyway owns it.

  The round-trip tests compare full records, so a mapping mismatch fails loudly.
- **P7 Docker on local Windows.** verify_p09 needs Docker Desktop running: Testcontainers, then
  `docker compose config`. Without Docker, `test` is skipped and reported FAIL, not silently
  passed.

### Q. P09 assumptions and decisions

- **Q1 ROADMAP P09 was "Optimization (CP-SAT/ILP)".** It is not in the stack. P13 "Persistence
  (SQLite)" conflicts with STACK.md (PostgreSQL). Persistence moved to P09; P13 needs re-scoping.
- **Q2 Storage shape.**
  - Four tables (V1-V4) plus `roster_id_seq`; roster ids are `r<seq>`.
  - Reasons and pinned seat ids are stored as newline-separated text, keeping four tables as asked.
    A reason containing a newline is rejected, not split.
  - Order of seats, changes and reasons is preserved.
  - Saving an existing id replaces it.
- **Q3 `rota.datasource.*` properties**, not `spring.datasource.*`, because there is no Boot
  auto-configuration (P2). `application-postgres.properties` reads `POSTGRES_HOST/PORT/DB/USER/PASSWORD`
  from the environment. `run-api-postgres.ps1` loads them from `.env` into its own process only.
- **Q4 STACK.md modules list** does not name `persistence` yet. Adding a module inside the
  existing stack (Spring Data JPA, Flyway, PostgreSQL) is not a stack change, but Samet may want
  STACK.md updated. Not edited here.
- **Q5 Separate test databases.** Testcontainers uses throwaway containers with test-only
  credentials (`rota-test-only`). The dev database (`dev-up.ps1`, volume `rota-pgdata`) is never
  touched by tests or verify.

## P10 — Transactional outbox + Kafka (2026-11-30)

### R. UNVERIFIED (no sandbox build, no Docker; confirm on the local run)

- **R1 Testcontainers Kafka module.** The tests use `org.testcontainers.kafka.KafkaContainer` with
  the `apache/kafka:4.4.0` image, from artifact `org.testcontainers:testcontainers-kafka`.
  - Version: 2.0.5, assumed to be the same release train as `testcontainers`. VERSIONS.md has no
    separate row for it.
  - Assumed: `getBootstrapServers()` returns `host:port`, usable as `bootstrap.servers`.
  - If the artifact name or class differs in 2.0.5, the fix is mechanical: use the name the build
    reports. Record the version in VERSIONS.md.
- **R2 spring-kafka 4.2.0 vs the Boot 4.1.2 parent.**
  - `messaging/pom.xml` pins spring-kafka 4.2.0 (VERSIONS.md).
  - `kafka-clients` comes from the Boot parent's dependency management. If spring-kafka 4.2.0
    needs a newer kafka-clients than Boot 4.1.2 manages, compile or startup fails with a
    `NoSuchMethodError` or `ClassNotFoundException`.
  - The fix needs a version that is not in VERSIONS.md (a `kafka.version` override), so it needs
    Samet, not opencode.
- **R3 spring-kafka API.** Used:
  - `DefaultKafkaProducerFactory(Map)`, `destroy()`;
  - `new KafkaTemplate<>(factory)`;
  - `template.send(ProducerRecord)` returning a `CompletableFuture`, then
    `.get(timeout, MILLISECONDS)`.

  Producer config: `acks=all`, `enable.idempotence=true`, `max.block.ms`, `request.timeout.ms`,
  `delivery.timeout.ms = 2 x request timeout`.
- **R4 JdbcTemplate inside the JPA transaction.** `OutboxEventWriter` and `OutboxRelay` use
  `JdbcTemplate` on the same DataSource that the `JpaTransactionManager` (`rotaTransactionManager`)
  manages.
  - Assumed: `JpaTransactionManager` detects the EntityManagerFactory's DataSource and binds the
    JDBC connection, so roster rows (JPA) and the outbox row (JDBC) commit together.
  - `OutboxTransactionTest.failureAfterTheRosterWriteRollsBackBoth` proves it.
  - If it fails, the fix is an Opus decision (e.g. `setDataSource` on the transaction manager).
- **R5 Kafka compose file.**
  - Single-node KRaft env names for the `apache/kafka` image: `KAFKA_PROCESS_ROLES`,
    `KAFKA_CONTROLLER_QUORUM_VOTERS`, and the other `KAFKA_*` settings.
  - A fixed 22-character base64 `CLUSTER_ID`, used to format storage on first start.
  - Healthcheck script path `/opt/kafka/bin/kafka-broker-api-versions.sh`.
  - Volume `rota-kafkadata` at `/var/lib/kafka/data`. The image runs as a non-root user, and a
    fresh named volume on a path missing from the image may be root-owned.
  - If the broker logs a permission error on that path: mechanical fix, set `KAFKA_LOG_DIRS` and
    the mount to a directory the image already owns (the image default log dir). Never `down -v`.
- **R6 Spring profile expression.** `@Profile("events & !postgres")` is used for the fail-fast bean
  (Spring 5.1+ syntax).
- **R7 Topic creation.** `EventsProfileApiTest` relies on broker topic auto-creation (apache/kafka
  default `auto.create.topics.enable=true`, and `kafka.yml` sets it). `OutboxRelayKafkaTest`
  creates its topic with `Admin`.
- **R8 Kafka-down timing.** `OutboxRelayKafkaTest` points a producer at a closed local port with
  `max.block.ms=2s`. The send fails within about 3 s and the relay increments `attempts`. If a
  slower failure shows up, raise only the test timeouts (mechanical).

### S. P10 assumptions and decisions

- **S1 ROADMAP P10 was "Validation".** Replaced by Samet's P10 brief (outbox + Kafka). Validation
  moves to a later phase; Samet schedules it before P11 CLI, whose `validate` command depends on it.
- **S2 Profiles.**
  - `events` requires `postgres` (outbox is a PostgreSQL table). `events` alone fails at startup
    with a clear message.
  - `postgres` alone: transactions per write, events discarded, outbox stays empty (asserted).
  - Default: in-memory store, `UnitOfWork.direct()`, events discarded, no Kafka beans (asserted).
- **S3 Payload JSON is built by hand** (`EventPayloads`), not with Jackson.
  - Persistence has no JSON library of its own.
  - The field set is small and fixed.
  - Envelope: `eventId`, `eventType`, `aggregateType`, `aggregateId`, `occurredAt`, then the
    event fields.
- **S4 Delivery is at-least-once.** `eventId` = outbox row id is sent as a header and in the
  payload, so consumers can deduplicate.
- **S5 A batch stops at the first failure.** The failed row keeps its place (`occurred_at` order), so
  later events of the same roster never overtake it. `attempts` counts failures; there is no
  dead-letter or max-attempts cutoff in P10.
- **S6 Separate compose project.** `kafka.yml` uses project name `rota-kafka`, so `dev-up`/`dev-down
  -Stack postgres|kafka|all` start and stop each stack independently (no orphan warnings, no
  shared network). Default `-Stack postgres` keeps the P09 behaviour.
- **S7 messaging is isolated.**
  - It depends on JDBC + spring-kafka only, with no other Rota module (ArchUnit), so Debezium
    can replace it later (ADR 0002).
  - It reads outbox rows as plain columns.
- **S8 STACK.md** already lists Kafka and Testcontainers-with-Kafka; no stack change. STACK.md's
  module list still does not name `persistence` or `messaging` (see Q4); not edited.

## P11 — Debezium CDC outbox routing (2026-11-30)

### T. UNVERIFIED (no sandbox build, no Docker; confirm on the local run)

- **T1 Testcontainers Kafka on a shared network.** `CdcOutboxApiTest` uses
  `KafkaContainer.withNetwork(...).withNetworkAliases("kafka").withListener("kafka:19092")`, so the
  Connect container can reach the broker as `kafka:19092`.
  - Assumed: `org.testcontainers.kafka.KafkaContainer` 2.0.5 has `withListener(String)` and
    advertises that listener on the network.
  - If the method is missing or renamed, the fix is mechanical: use the 2.0.5 name for an extra
    network listener.
- **T2 debezium/connect 3.0.0.Final image.**
  - Assumed env names: `BOOTSTRAP_SERVERS`, `GROUP_ID`, `CONFIG_STORAGE_TOPIC`,
    `OFFSET_STORAGE_TOPIC`, `STATUS_STORAGE_TOPIC`.
  - `CONNECT_*` variables are assumed to map to worker properties (replication factor 1).
  - The `connect.yml` healthcheck assumes `curl` is in the image.
  - If the healthcheck fails while `http://127.0.0.1:8083/connectors` answers on the host:
    mechanical fix, switch to a probe the image has.
- **T3 Connector options for Debezium 3.0.** Unconfirmed against 3.0 docs:
  - `snapshot.mode=no_data`: the 2.x+ name of the old `never`; streaming only, no initial copy.
  - `publication.autocreate.mode=filtered` with `table.include.list=public.outbox`.
  - EventRouter keys: `table.field.event.id`, `.event.key`, `.event.payload`,
    `route.by.field`, `route.topic.replacement` (`${routedByValue}`),
    `table.fields.additional.placement` (`column:header:alias`), `table.expand.json.payload`,
    `route.tombstone.on.empty.payload`.

  Assumed: no `type` column is required (removed in 2.0). An option Connect rejects is reported
  by the register script and the test with the option name. Renaming that option to the 3.0
  name is mechanical; changing what it does needs Opus.
- **T4 Header encoding.** `eventId` / `eventType` / `aggregateType` headers go through the worker's
  default header converter (`SimpleHeaderConverter`).
  - Assumed: a string column becomes its plain UTF-8 bytes, the same as the poller's headers.
  - The test tolerates a JSON-quoted string. Consumers rely on plain text; if Connect quotes the
    value, set `header.converter=org.apache.kafka.connect.storage.StringConverter` in the
    connector (mechanical).
- **T5 jsonb payload under pgoutput + StringConverter.**
  - Assumed: Debezium hands the jsonb column to the EventRouter as a JSON string
    (`io.debezium.data.Json`).
  - With `table.expand.json.payload=false` and StringConverter, the record value is that text, in
    PostgreSQL's jsonb text form (`"key": "value"`, as local saw in P10).
  - The tests only check that the value contains the event type and roster id.
- **T6 Replication slot and WAL retention.** While Connect is stopped, slot `rota_outbox` keeps WAL
  on the `rota-pgdata` volume. Locally that is small. If disk grows, drop the slot
  (ADR 0003 fallback, step 4): a manual, reviewed database operation, never done by a script.
- **T7 Kafka 4.4 broker with the Kafka Connect inside debezium/connect 3.0.** Assumed: the older
  Connect/clients bundled in the image talk to a 4.x KRaft broker (Kafka 4.0 removed only very old
  protocol versions). A protocol error here needs Samet: an image version from VERSIONS.md.
- **T8 Compose migration from P10.** Kafka moved from project `rota-kafka` to `rota`.
  - `dev-up.ps1` runs `docker compose -p rota-kafka -f kafka.yml down` once when it finds the old
    container. It never passes `-v`; the volume is kept.
  - The named volume `rota-kafkadata` then belongs to project `rota`. Compose may warn that the
    volume "was created for project rota-kafka". A warning is fine; it keeps the data.

### U. P11 assumptions and decisions

- **U1 ROADMAP P11 was "CLI".** Replaced by Samet's P11 brief (Debezium CDC). The CLI moves
  unscheduled to a later phase, after the Validation phase it depends on (see S1).
- **U2 One compose project.**
  - `depends_on` with `service_healthy` works only inside one project, so `postgres.yml`,
    `kafka.yml` and `connect.yml` all use `name: rota`. This reverses P10 S6.
  - The scripts always pass all three files and start or stop only the services of `-Stack`.
  - Kafka gets a second listener `DOCKER://kafka:29092` (compose network only, not published);
    host clients keep `localhost:9092`.
- **U3 Secrets.**
  - `outbox-connector.json` holds `__POSTGRES_*__` placeholders, never a password.
  - `register-outbox-connector.ps1` fills them from `.env` in memory and PUTs the result.
  - Connect then stores the password in its config topic, in the local Kafka volume only.
  - A Connect config provider (`${env:...}`) was not used: it is one more unverified option.
- **U4 Same topic for both relays.** CDC routes by `aggregate_type` to `rota.${routedByValue}.events`
  (`rota.Roster.events`). The poller's default `rota.events.topic` changed from `rota.roster-events`
  to `rota.Roster.events`, so switching relays never moves consumers. Key, payload and the
  `eventId` / `eventType` / `aggregateType` headers match the poller's.
- **U5 `snapshot.mode=no_data`.** Rows written before the slot existed are not streamed.
  Switching polling → cdc: drain the poller first (ADR 0003). The test waits for an active slot
  before writing.
- **U6 Relay selection.**
  - `rota.outbox.relay=polling|cdc` (default `polling`); an unknown value fails startup.
  - `cdc` builds `OutboxPollingLoop` disabled. The relay, producer and writer beans still exist
    (harmless and lazy).
  - `rota.outbox.polling-enabled` stays for tests; the poller runs only when both allow it.
- **U7 Exactly once on the topic** is asserted in the test (one record per outbox row, no
  duplicates). In general the delivery is still at-least-once (Connect replays after a crash
  before an offset commit), so consumers keep deduplicating on `eventId`.
- **U8 No Debezium dependency in any Maven module.** Debezium runs only inside Kafka Connect; the
  tests talk to it over REST. ArchUnit rules are unchanged.

## P12 — CQRS read model + Redis cache + idempotent consumer (2026-12-01)

### V. UNVERIFIED (no sandbox build, no Docker; confirm on the local run)

- **V1 Redis client versions.** VERSIONS.md lists only the `redis` image (8.12.0). The projection pom
  declares `org.springframework.data:spring-data-redis` and `io.lettuce:lettuce-core` without
  versions, taking them from the Boot 4.1.2 parent's dependency management (as P10 did for
  `spring-jdbc` and `kafka-clients`).
  - If the build reports a missing version, Samet adds the versions to VERSIONS.md and they go in
    the pom (mechanical once the numbers exist).
- **V2 Spring Data Redis API.** Used:
  - `new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port))` as a bean
    (InitializingBean + SmartLifecycle, started by the context);
  - `new StringRedisTemplate(factory)`;
  - `opsForValue().get/set(key, value, Duration)`, `delete(key)`, `hasKey`, and
    `getExpire(key, TimeUnit)` in the test.
- **V3 No Boot Redis/Kafka auto-configuration.** The projection module uses plain
  spring-data-redis + spring-kafka, not the Boot starters, so Boot creates no
  `RedisConnectionFactory` in the default profile. `DefaultProfileWiringTest` asserts this. If Boot
  4.1.2 does auto-configure Redis from spring-data-redis on the classpath, that test fails: exclude
  the auto-configuration in `RotaApplication` (Opus decision).
- **V4 spring-kafka listener container.** Used:
  - `new ContainerProperties(Pattern)`, `setAckMode(AckMode.RECORD)`,
    `setMessageListener(MessageListener)`;
  - `new KafkaMessageListenerContainer<>(DefaultKafkaConsumerFactory, ContainerProperties)` as a
    bean, started by the context (SmartLifecycle);
  - the default error handler (DefaultErrorHandler: about 10 attempts, then log and skip).
  - Pattern subscription with `metadata.max.age.ms=5000`, so new routed topics are picked up within
    seconds.
- **V5 PostgreSQL jsonb handling.**
  - `cast(? as jsonb)` with a String parameter, `->>` / `->`, `insert ... on conflict do nothing
    returning ...` through `JdbcTemplate.query`.
  - `jsonb_build_object(...)::text` with timestamptz values gives ISO-8601 strings
    (`2026-12-01T08:00:00+00:00`, in the session time zone).
- **V6 Placeholder escaping.** The topic pattern default is written `rota[.].+[.]events` (no
  backslash), because Spring 6.2+ placeholders and `.properties` files both treat backslash as an
  escape character.
- **V7 Redis container readiness.** `ProjectionApiTest` waits for the log line "Ready to accept
  connections" (redis 8.x). If the line differs, use the new line or a port wait (mechanical).

### W. P12 assumptions and decisions

- **W1 ROADMAP P12 was "Export".** Replaced by Samet's P12 brief (CQRS read side). Export moves
  unscheduled to a later phase.
- **W2 Where the read side lives.**
  - Module `projection` (`dev.rota.projection`) depends on no other Rota module (ArchUnit
    `ProjectionArchitectureTest`). It sees only Kafka records, its two tables and Redis.
  - The read side does not go through application ports: a CQRS read model bypasses the domain on
    purpose. Domain and application stay pure (new Redis ArchUnit rules).
  - The HTTP endpoint is in bootstrap (`ReadRosterController`, profile `projection`), because
    Spring MVC lives there.
- **W3 Profiles.**
  - `projection` requires `postgres` (V6 tables, DataSource, transaction manager); `projection`
    alone fails at startup.
  - `projection` is independent of `events`. Run `postgres,events,projection` for one process
    that writes and reads, or the read side alone.
  - Default profile: no consumer, no Redis client, no endpoint (asserted).
- **W4 No JSON library.**
  - PostgreSQL parses the event JSON (`->>`) and builds the API JSON (`jsonb_build_object`).
  - Redis stores that JSON text, and the controller returns it unchanged.
  - No Jackson-version coupling (same reasoning as EventPayloads, P09 J1).
- **W5 Idempotency.**
  - `insert into processed_event ... on conflict (event_id) do nothing returning ...` and the
    `read_roster` upsert run in one transaction. A duplicate returns no row and changes nothing.
  - A failure rolls back both, so the event is retried, never half-applied.
  - The event id comes from the `eventId` header (both relays set it) or else the payload envelope.
  - Unknown event types are recorded as processed but not projected.
- **W6 Ordering.** The upsert only replaces a row when the event's `occurred_at` is not older than
  the stored one, so a late redelivered older event cannot roll the read model back. `assigned_seats`
  is kept from RosterSolved when a RosterRepaired (which has no such field) is applied.
- **W7 Cache.**
  - Key `rota:read-roster:<rosterId>`, value = API JSON, TTL `rota.projection.cache-ttl` (PT10M).
  - Misses (404) are not cached.
  - Eviction only on RosterRepaired, as the brief says (a RosterSolved always creates a new roster
    id, so nothing is cached for it yet). The eviction runs after the database transaction
    committed.
  - A Redis error is logged and treated as a miss or a no-op: reads fall back to PostgreSQL, and
    event processing never fails because of Redis.
- **W8 Remaining staleness.** A read that loads the old row just before a repair commits can put it
  back into the cache after the eviction. It stays stale until the TTL expires. Accepted for now
  (`shortcut:` comment in `ReadRosters.find`); a versioned key or delete-after-delay would close it.
- **W9 Compose.** `redis.yml` joins project `rota`. The scripts pass all four files.
  `dev-up/dev-down -Stack redis`; `dev-down -Stack all` stops Redis too, never with `-v`. No Redis
  password: loopback only, local dev.
- **W10 Consumer group.** `rota-projection`, `auto.offset.reset=earliest`, commit per record. A new
  group replays every routed event into the read model, and processed_event keeps the replay
  idempotent.

## P13 — Elasticsearch search projection (2026-12-01)

### X. Blocker + UNVERIFIED (no sandbox build, no Docker; confirm on the local run)

- **X1 BLOCKER: Elasticsearch image tag is not in VERSIONS.md.** The brief says "image tag from
  VERSIONS.md", and AGENTS.md forbids invented versions, so no tag is written anywhere.
  - `elasticsearch.yml` uses `elasticsearch:${ELASTICSEARCH_TAG:-unresolved-...}`.
  - `dev-up.ps1` reads the tag from VERSIONS.md into `ELASTICSEARCH_TAG`, and `-Stack
    elasticsearch` stops when the row is missing.
  - `SearchApiTest` reads VERSIONS.md at run time and fails with a clear message without the row.
  - `verify_p13` fails `versions` until the row exists.

  **Action for local/Samet:** resolve the highest stable tag of the Docker Hub official image
  `elasticsearch` (as was done for redis in "P12 — Debezium audit + Redis"). Add the row
  `| \`elasticsearch\` (Docker image) | <tag> | https://hub.docker.com/v2/repositories/library/elasticsearch/tags |`.
  No other file changes are needed.
- **X2 Elasticsearch REST API** (version-dependent details, plain HTTP).
  - Calls used: `HEAD /rota-rosters`; `PUT /rota-rosters` with a mapping (`dynamic: strict`,
    nested `assignments`); `PUT /rota-rosters/_doc/<id>?refresh=wait_for`;
    `POST /rota-rosters/_bulk?refresh=wait_for` (NDJSON, checked for `"errors":false`);
    `DELETE /rota-rosters`; `POST /rota-rosters/_search?filter_path=hits.total.value,hits.hits._source`;
    `_count` in the test.
  - Query DSL: `bool.filter`, `simple_query_string` on keyword fields, `nested` with `term` + `range`.
  - Assumed stable across 8.x/9.x. If a newer major changes one of them, adapting the
    request is mechanical; changing the semantics needs Opus.
- **X3 Image defaults.**
  - `curl` in the official image (compose healthcheck).
  - `discovery.type=single-node` skips the production bootstrap checks (vm.max_map_count) on
    Docker Desktop.
  - The data dir `/usr/share/elasticsearch/data` is writable through the named volume.
  - If the healthcheck probe is missing: mechanical fix, use another probe.
- **X4 Elasticsearch auto-create.** If the index is deleted outside the app (not through
  reindex), the next event PUT auto-creates `rota-rosters` with a dynamic mapping. Nested queries
  then fail until `POST /api/search/reindex`. In-app reindex holds a lock, so it cannot race its own
  consumer (Y6).
- **X5 Timestamps.** jsonb renders timestamptz as `2026-11-23T05:00:00+00:00`, which Elasticsearch's
  default `date` format accepts. The `from` / `to` query values are `OffsetDateTime.toString()`
  (e.g. `2026-11-23T07:00+03:00`), also accepted.

### Y. P13 assumptions and decisions

- **Y1 ROADMAP P13 was "Persistence (SQLite)".** It was already superseded by P09 and marked for
  re-scoping on 2026-11-27. Replaced by Samet's P13 brief.
- **Y2 Where employees and times come from.**
  - Neither the events (RosterSolved/RosterRepaired payload) nor `read_roster` contain employees
    or shift times. The document's assignments therefore come from the write-side `assignment`
    rows of that roster.
  - Event path: roster + assignment rows, which are committed in the same transaction as the
    outbox row, so they exist before the event can be read.
  - Reindex path: `read_roster` (fixture, scores, last event type) + assignment rows.
  - Alternative not taken: adding assignments to the events/read model (changes domain events,
    P10-P12 payloads and tests).
- **Y3 Idempotency by document id.** Document `_id` = roster id. The event is only a trigger and
  the document is rebuilt from committed state, so duplicates and reordering converge to the same
  document. No processed-event table is needed.
- **Y4 Own consumer group.** `rota-search` (property `rota.search.group-id`), independent of
  `rota-projection`, so each side gets every event and can be replayed separately.
- **Y5 No client library, no JSON library.**
  - Elasticsearch is called over HTTP with the JDK HttpClient.
  - PostgreSQL builds the documents and the bulk NDJSON (`jsonb_build_object`, `string_agg`) and
    reshapes the search reply into `{total, rosters}`.
  - The query DSL is built in Java with a small JSON string escaper (unit-tested in
    `SearchQueryTest`, user input escaped).
  - Same reasoning as P12 W4: no Jackson or client-version coupling.
- **Y6 Reindex.**
  - Drops `rota-rosters`, recreates the mapping, and bulk-loads one document per `read_roster` row.
  - `onEvent` and `reindex` are `synchronized` (one JVM), so an event cannot auto-create the
    index mid-reindex.
  - Code comments mark the shortcuts: one bulk request for the whole read model; a per-JVM lock
    only.
  - Reindex needs the read model filled (profile `projection` somewhere, or P12 replay).
- **Y7 Search semantics.**
  - All parameters are optional and combined with AND.
  - `employeeId` / `from` / `to` share one nested query, so they must match the same assignment:
    an overlap `start < to` and `end > from`.
  - `q` is a `simple_query_string` over rosterId, fixture, lastEventType and employeeIds.
  - At most 50 hits sorted by rosterId (shortcut: no paging).
  - A bad `from`/`to` or `from >= to` gives 400 `invalid_parameter` (new Error code in rota.yaml).
- **Y8 Profiles.** `search` requires `postgres`; `search` alone fails at startup. It is independent
  of `events` and `projection`. The default profile has no search beans (asserted).
- **Y9 Dev-only Elasticsearch.**
  - `xpack.security.enabled=false`, bound to 127.0.0.1, with a DEV ONLY warning in the compose file
    and in `.env.example`.
  - Never use it exposed. Production would need security, TLS and credentials (not in scope).

## P13 §Z — search fix (searchByEmployeeAndDateRange empty), 2026-12-01

- **Z1 Root cause (decision, test-side).**
  - Realtime `GET _doc` is not a readiness signal for `_search`.
  - Integration tests that search wait with `awaitSearchable` (`_count` by rosterId == 1).
  - The listener keeps `refresh=wait_for`. Production is unchanged.
- **Z2 Date normalization (decision).**
  - Index documents and query bounds are both written as UTC ISO-8601 with seconds and `Z`.
  - UNVERIFIED (not run):
    - PostgreSQL `to_char(timestamptz at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')` should
      produce e.g. `2026-11-23T05:00:00Z`.
    - The `"T"`/`"Z"` quoted literals should survive inside a Java text block (no escaping
      needed).
- **Z3 If test 3 still fails (UNVERIFIED path).**
  - Capture the query JSON (`RosterSearch.queryJson`) and the raw `_search` reply for the roster.
  - Capture `GET /rota-rosters/_mapping`.
  - Attach all three to STATE.md.
  - Remaining suspects: the nested `range` on `assignments.start`/`end` vs the stored values, and
    `filter_path` hiding an error body.
- **Z4 Not done (deliberate).**
  - No explicit `format` on the date fields: the default `strict_date_optional_time||epoch_millis`
    already parses the UTC form.
  - No nested-mapping check in `ensureIndex`: the mapping is created explicitly before any write,
    and a flat mapping would make the nested query fail loudly (400), not return empty.

## P14 — Async jobs: RabbitMQ + MongoDB dossier (2026-12-02)

Written by the company Claude sandbox; nothing was compiled or run. UNVERIFIED items:

- **M1 Dependencies.**
  - `org.mongodb:mongodb-driver-sync` has no `<version>` and relies on the Boot 4.1.2 BOM, per the
    VERSIONS.md P14 note. If the build reports a missing version, add the BOM's version, read from
    the build, never guessed.
  - `spring-rabbit` is pinned to 4.2.0 (VERSIONS.md).
  - No Boot starters are used, so RabbitMQ / MongoDB auto-configuration should not run in the
    default profile. `DefaultProfileWiringTest.noJobsBeansInDefaultProfile` asserts this.
  - UNVERIFIED that Boot 4's modular auto-configuration needs the starters (spring-boot-amqp /
    spring-boot-mongodb modules) to activate.
- **M2 MongoDB healthcheck.** `mongosh --quiet --eval "db.adminCommand('ping').ok"` assumes
  `mongosh` ships in the `mongo:9.0.8` image. If it doesn't, the container never turns healthy in
  `dev-up`; the tests are unaffected because they wait for the port.
- **M3 Spring AMQP 4.2 API.** These classes are used as in 3.x and are UNVERIFIED in 4.2:
  - `CachingConnectionFactory(host, port)`;
  - `RabbitAdmin` auto-declaring the `Declarables` bean on the first connection;
  - `QueueBuilder.durable(..).deadLetterExchange("").deadLetterRoutingKey(..)`;
  - `RabbitAdmin.getQueueInfo(..).getMessageCount()`;
  - `SimpleMessageListenerContainer` with `setDefaultRequeueRejected(true)`.

  Also UNVERIFIED: whether `AmqpRejectAndDontRequeueException` found in the cause chain still
  rejects without requeue (that is what sends the message to the DLQ).
- **M4 RabbitMQ readiness in tests.** `JobsApiTest` waits for the log line `Server startup complete`
  (4.x image). If the line changed, switch to `Wait.forListeningPort()`.
- **M5 BSON JSON.** `Document.toJson` with `JsonMode.RELAXED` should print int32/int64 as plain
  numbers, which `GET /api/jobs/{id}` relies on. Times are stored as ISO strings, so no `$date`.
- **M6 Retry semantics (decision).**
  - Every exception is retried (also a permanent one such as an unknown fixture, which test 3 uses).
  - Retries requeue immediately, with no back-off.
  - The attempt counter lives in the dossier, not in a broker header.
  - While MongoDB is unreachable, the claim itself throws, so the message is requeued without
    counting an attempt (a hot loop until MongoDB is back).
  - Shortcut comments mark the upgrade path: a TTL retry queue and a lease for jobs stuck RUNNING.
- **M7 Idempotency (decision).**
  - `findOneAndUpdate(status == QUEUED && attempts < 3)` claims the job atomically.
  - A delivery for a RUNNING / SUCCEEDED / FAILED / unknown job is acked and skipped (counter
    `JobProcessor.duplicatesSkipped`).
  - A job left RUNNING by a crash stays RUNNING (not in scope).
- **M8 Profiles (decision).** `jobs` does not need `postgres`: it runs the same use cases against
  whichever roster store is active (in memory by default, PostgreSQL with `postgres,jobs`).
- **M9 .env names (decision).**
  - The brief says `RABBITMQ_DEFAULT_USER/PASSWORD`. `.env` uses `RABBITMQ_DEFAULT_USER` and
    `RABBITMQ_DEFAULT_PASSWORD`, and `rabbitmq.yml` maps the latter to the image's
    `RABBITMQ_DEFAULT_PASS`.
  - The values only apply when `rota-rabbitdata` is first created.
- **M10 MongoDB auth (decision).** None: loopback only, local dev. Production would need users,
  TLS and a secret store (not in scope).
- **M11 Existing contract issue (not changed).** `rota.yaml` line ~317, UnassignedSeat.reasons
  description: an unquoted `` `<employeeId>: <why not>` `` makes strict YAML parsers fail
  ("mapping values are not allowed"). It predates P14, and verify only greps the file. Quote that
  description if a validator is added.

## P15 — Publish-repair saga + compensation + Resilience4j (2026-12-02)

Written by the company Claude sandbox; nothing was compiled or run. UNVERIFIED items and decisions:

- **S1 Resilience4j 2.4.0 API (UNVERIFIED).** Used as in the 2.x docs:
  - `Bulkhead.of` / `BulkheadConfig.custom().maxConcurrentCalls().maxWaitDuration()` /
    `Bulkhead.decorateSupplier`;
  - `CircuitBreaker.of` / `CircuitBreakerConfig.custom()` with a COUNT_BASED window,
    `minimumNumberOfCalls`, `failureRateThreshold`, `waitDurationInOpenState`, and
    `CircuitBreaker.decorateRunnable`;
  - `Retry.of` / `RetryConfig.custom().maxAttempts().waitDuration().ignoreExceptions(CallNotPermittedException.class)` /
    `Retry.decorateRunnable`;
  - exceptions `BulkheadFullException` and `CallNotPermittedException`.

  The module artifacts (`resilience4j-bulkhead`, `-circuitbreaker`, `-retry`) take their version
  from the imported `resilience4j-bom` 2.4.0 (VERSIONS.md). UNVERIFIED that the BOM manages all three.
- **S2 Step meaning (decision).**
  - **LOAD_DOSSIER:** reads the fixture's problem, published roster and sick call.
  - **VALIDATE_REPAIR:** runs the repair behind the bulkhead. It rejects hard != 0, and any pinned
    seat whose employee differs from the published roster. It then holds the pins
    (`saga_instance.pinned_seat_ids`).
  - **PERSIST_READ_MODEL:** stores the roster through the RosterRepository port and upserts the
    MongoDB repair dossier `rota.repair_dossiers` (READY).
  - **EMIT_ROSTER_REPAIRED:** sends RosterRepaired directly to Kafka through the messaging
    EventSender, with the same JSON and headers as the outbox relay. A retry resends the same
    eventId, and consumers deduplicate on it.
  - **MARK_PUBLISHED:** sets the dossier to PUBLISHED.
- **S3 Compensation (decision).** Compensation runs newest first and covers only the completed steps:
  - VALIDATE_REPAIR releases the pins (emptied, `pins_released_at` set);
  - PERSIST_READ_MODEL sets the dossier to COMPENSATED; the roster row is kept;
  - LOAD_DOSSIER and MARK_PUBLISHED have nothing to undo.
  - EMIT cannot be retracted: a later failure only records that. It is a shortcut, and the upgrade
    is a compensating event.
  - Nothing is deleted. If PERSIST_READ_MODEL fails after the roster row was saved, that roster
    row stays (it is not a completed step, so it is not compensated).
- **S4 Direct Kafka emit vs outbox (decision).** The saga emits directly; the brief wraps that emit
  in a circuit breaker and retry. That is a dual write by design: the saga, not a transaction,
  provides consistency. Saga runs write no outbox rows, so no event is duplicated.
- **S5 Profiles (decision).** `saga` needs `postgres` (V7, roster store) and `events` (the
  KafkaEventSender bean). Without either one, startup fails fast in RotaConfiguration.
- **S6 Executor (UNVERIFIED).**
  - The `sagaExecutor` bean (fixed pool, `rota.saga.executor-threads`) is a
    `java.util.concurrent.Executor`. Boot's task-execution auto-configuration backs off when an
    `Executor` bean exists, so under profile `saga` there is no `applicationTaskExecutor`.
  - Nothing in Rota uses it today. If something does later, give the saga pool a non-Executor
    wrapper.
  - A saga interrupted by shutdown stays RUNNING (shortcut comment in `Sagas`).
- **S7 Bulkhead default (decision).** `rota.saga.solver.max-concurrent=1` with
  `rota.saga.solver.max-wait=PT0S`. A second saga solving at the same time fails VALIDATE_REPAIR
  at once with `BulkheadFullException`, and its LOAD_DOSSIER is compensated. Raise max-wait if
  sagas should queue for the solver instead.
- **S8 EventPayloads made public (decision).** The persistence class and its `toJson` became
  public, so the saga reuses the exact outbox payload format instead of duplicating it.
- **S9 Test split.**
  - Tests 1–2 run in bootstrap `SagaApiTest` (PostgreSQL + Kafka + MongoDB). Test 2 runs the real
    orchestrator, store and steps, with only `emitRosterRepaired` replaced by a failing one.
  - Tests 3–5 are Docker-free unit tests in `SagaResilienceTest`.

## P16 — Observability as code (2026-12-02)

Written by the company Claude sandbox; nothing was compiled or run. UNVERIFIED items and decisions:

- **O1 Boot 4 tracing starter (UNVERIFIED).**
  - `bootstrap/pom.xml` adds `spring-boot-starter-actuator`, `micrometer-registry-prometheus`,
    `spring-boot-starter-opentelemetry`, `micrometer-tracing-bridge-otel` and
    `opentelemetry-exporter-otlp`, all versioned by the Boot BOM.
  - The assumption: in Boot 4 the tracing / OTLP auto-configuration comes with
    `spring-boot-starter-opentelemetry`, and the actuator starter alone does not bring it.
  - If the build cannot resolve that starter, remove it. If the smoke then finds no Tempo trace,
    add whichever Boot 4 module carries the Micrometer-tracing OpenTelemetry auto-configuration.
- **O2 Property keys (UNVERIFIED).** Several keys are set in both their Boot 3 and Boot 4 spelling;
  Spring ignores the unknown one:
  - `management.otlp.tracing.endpoint` and `management.opentelemetry.tracing.export.otlp.endpoint`;
  - `management.tracing.enabled`;
  - `management.otlp.metrics.export.enabled`;
  - `management.prometheus.metrics.export.enabled`.

  `management.server.port=-1` (default profile) and `${server.port}` (obs) are long-standing keys.
  If a default-profile key is wrong, the default only gains in-memory meters; no endpoint is opened
  (`DefaultProfileWiringTest.noObservabilityInDefaultProfile` asserts /actuator/** is 404).
- **O3 JSON console (UNVERIFIED).** `logback-spring.xml` uses Boot's
  `org.springframework.boot.logging.logback.StructuredLogEncoder` with `<format>logstash</format>`
  (Boot 3.4+ structured logging). The logstash format writes the MDC (traceId, spanId) as fields.
  The non-obs branch uses the same `defaults.xml` and `console-appender.xml` includes that Boot
  uses without a custom config.
- **O4 loki4j 2.1.0 config (UNVERIFIED).** The appender `com.github.loki4j.logback.Loki4jAppender`
  is configured with `<http><url>`, a `<labels>` block (`app = rota`, `level = %level`) and a
  `<message><pattern>` block, as in the 2.x docs. Every Loki line starts with `traceId=<32 hex>`,
  which is empty for lines logged outside a request (startup).
- **O5 Tempo 3.1.1 config (UNVERIFIED).**
  - `tempo.yaml` uses the long-standing single-binary local schema: an OTLP/HTTP receiver on 4318,
    local block storage under `/var/tempo`, `server.http_listen_port: 3200`.
  - Tempo 3.x reworked its architecture. If it rejects this config or needs Kafka, take the
    3.1.1 release's own local example.
  - Trace search is TraceQL `GET /api/search?q={resource.service.name="rota"}`.
- **O6 Healthchecks (UNVERIFIED).**
  - All four use `wget --spider` inside the image. This is safe for prom/prometheus (busybox), but
    unverified for the grafana 13.3.2, loki 3.7.11 and tempo 3.1.1 images.
  - If one of them lacks wget, its container never turns healthy and dev-up fails. The fix is to
    use that image's own tool, or to drop that healthcheck and probe readiness from dev-up.
- **O7 Tempo runs as root (decision).** `user: "0:0"`, because the image's unprivileged user cannot
  write a fresh named volume. This is acceptable only because the stack is local dev on loopback.
- **O8 Prometheus reaching the host (decision).**
  - Scrape target `host.docker.internal:8080`, with `extra_hosts: host-gateway`.
  - The API listens on all interfaces (Boot default), so the Windows firewall may prompt for
    java.exe the first time.
  - The smoke needs port 8080 free and fails clearly if it is in use.
- **O9 Trace id matching (decision).**
  - Tempo search can drop leading zeros from traceID, so the smoke pads it to 32 hex digits before
    querying Loki.
  - Actuator requests are excluded from observations (an `ObservationPredicate` in obs), so the
    5-second scrapes do not flood Tempo.
  - The smoke picks the trace whose root span name contains "solve".
- **O10 Custom meters (decision).** No Micrometer in domain, application, jobs or saga:
  - `MeteredSchedulingPort` (bootstrap, `@Primary` under obs) wraps the solver adapter, which
    gives `rota.solve.duration`, `rota.repair.duration` (histogram plus an exact 35 s bucket for
    the SLO) and `rota.roster.unassigned.seats{operation}`;
  - `rota.jobs.dlq.depth` is a gauge over `Jobs.deadLetterDepth()` (only with profile jobs);
  - `rota.saga.compensations` is a FunctionCounter over the new
    `SagaStore.compensatedCount()` query (only with profile saga).
- **O11 Ports (decision).** Grafana runs on 127.0.0.1:3001, because 3000 is the web demo. The other
  ports are Prometheus 9090, Loki 3100, Tempo 3200 (API) and 4318 (OTLP).

## P17 — Mimir + Jaeger + ELK behind one OTel Collector (2026-12-03)

Written by the company Claude sandbox; nothing was run. UNVERIFIED items and decisions:

- **C1 Collector 0.166.0 components (UNVERIFIED).**
  - Receivers: `otlp` (grpc/http) and `loki` (contrib lokireceiver, `protocols.http.endpoint`,
    `use_incoming_timestamp`).
  - Processors: `batch`, and `resource` with `attributes[].action: upsert`.
  - Exporters: `otlphttp` (with `encoding: json` and `compression: none` for Logstash), `otlp`,
    and `prometheus` (`endpoint`).
  - Extension: `health_check`.
  - If 0.166 renamed the `otlp`/`otlphttp` exporter types (there were proposals for
    `otlp_grpc`/`otlp_http`), rename them in the config only.
- **C2 Cross-file addressing (decision + UNVERIFIED).**
  - Per the brief, the collector reaches Tempo (`host.docker.internal:4318`) and Loki
    (`:3100/otlp`), Logstash and Kibana reach Elasticsearch (`:9200`), and Grafana reaches Mimir
    and Jaeger, all through `host.docker.internal` and the 127.0.0.1 host ports, with
    `extra_hosts: host-gateway` in obs2.yml.
  - UNVERIFIED on the local Docker Desktop: that a container reaches another container's
    127.0.0.1-published port via host.docker.internal. On a plain Linux engine it would not.
  - Grafana (obs.yml, not rewritten) has no extra_hosts. It relies on Docker Desktop resolving
    host.docker.internal for its new Mimir and Jaeger datasources.
  - Fallback if needed: the service names `tempo`, `loki`, `elasticsearch`, `mimir`, `jaeger` on
    the shared `rota` network.
- **C3 Mimir 3.2.7 monolithic config (UNVERIFIED).** It follows the long-standing filesystem
  example: `target: all`, memberlist rings, replication 1, no multitenancy. If 3.x requires a
  different (e.g. ingest-storage) setup for monolithic mode, take that release's local example.
  The query path is `/prometheus/api/v1/query` and remote write is `/api/v1/push`.
- **C4 Logstash 9.5.7 pipeline (UNVERIFIED).**
  - `http` input on 8080 with the json codec; `split` over
    `resourceLogs/scopeLogs/logRecords`; mutate renames; grok for the traceId.
  - Elasticsearch output with `data_stream => "false"` and `manage_template => false`.
  - The OTLP/JSON field names are camelCase (`resourceLogs`, `logRecords`, `body.stringValue`).
  - If the collector's otlphttp exporter rejects Logstash's plain "ok" response body, it is a
    warning only, or switch the exporter's response handling.
- **C5 Healthchecks (decision).** Mimir, Jaeger and the collector images are distroless (the P16
  Loki/Tempo lesson), so they have no in-container healthcheck. dev-up.ps1 probes their HTTP ready
  endpoints instead: Mimir `/ready`, Jaeger UI `/`, collector health_check `:13133`. Logstash
  (`:9600`) and Kibana (`/api/status` `"level":"available"`) use curl inside the image (UNVERIFIED,
  as for Elasticsearch in P13).
- **C6 Kibana data view (decision).** Kibana has no file provisioning for data views. A one-shot
  `kibana-setup` service (same kibana image, curl entrypoint) POSTs
  `platform/obs2/kibana/rota-logs-data-view.json` to `/api/data_views/data_view` with
  `override: true`, once Kibana is healthy. dev-up checks it exited 0.
- **C7 Profile obs2 (decision).**
  - `application.properties` gets `spring.profiles.group.obs2=obs`.
    `application-obs2.properties` sets `OTLP_TRACES_URL` / `LOKI_URL`, which the unchanged
    `application-obs.properties` reads through placeholders.
  - An OS environment variable of the same name wins. P16's `.env.example` lists both keys, so a
    `.env` loaded into the shell would point obs2 back to Tempo and Loki; `verify_p17` clears them
    for its run.
  - Logs reach the collector through its Loki receiver (loki4j unchanged), not through a new
    OTLP log appender (no new dependency).
- **C8 user 0:0 (decision).** Mimir and Jaeger (badger) write fresh named volumes; root, like
  Tempo in P16. Local dev only.
- **C9 Memory.** Elasticsearch (1 GB heap), Logstash (512m heap, 1g limit) and Kibana (512m Node
  heap, 1g limit), plus Mimir and the P16 stack: the smoke needs about 6 GB for Docker.
- **C10 Metrics pipeline.** The API's metrics stay Prometheus-scraped (P16) and reach Mimir by
  remote_write. The collector's metrics pipeline (OTLP in, Prometheus exporter on :8889) is
  exposed for Prometheus but not scraped: prometheus.yml must otherwise stay identical.

## P18 — Security and quality gates (2026-12-03)

Company Claude sandbox, files only. Nothing was built, run or scanned; confirm on the first local
`verify p18`.

### S. UNVERIFIED (confirm on the local run)

- **S1 Boot 4 layered extraction.** The `Dockerfile` runs
  `java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted`, then
  `java org.springframework.boot.loader.launch.JarLauncher`. Check two things for Boot 4.1.2:
  - the folder names `dependencies`, `spring-boot-loader`, `snapshot-dependencies` and `application`;
  - the launcher class.

  If `snapshot-dependencies` is missing (no snapshot deps), `COPY --from` fails. In that case drop
  that line or create the folder in stage 1.
- **S2 Error and limit keys.** `server.error.include-stacktrace|include-message|include-exception|
  include-binding-errors`, `server.error.whitelabel.enabled`, `server.max-http-request-header-size`,
  `server.tomcat.max-swallow-size`, `server.tomcat.max-http-form-post-size` and
  `spring.servlet.multipart.enabled`.
  - Spelling: Boot 3 spellings are assumed. Unknown keys are ignored, so a wrong name fails silently.
    `SecurityHardeningTest` covers the API path (handler and filter), not these keys.
- **S3 gitleaks in Docker.** Run with `--entrypoint sh` and
  `git config --global --add safe.directory /repo`, then
  `gitleaks detect --source /repo --redact --no-banner --report-format json --report-path ...
  --exit-code 1`.
  - Things to confirm: that the image has `sh` and `git`; that the container user can write the
    global git config and the report into the bind mount; and that `detect` still exists in 8.30
    (it may be a hidden alias of `gitleaks git`).
  - An empty result is assumed to be `[]`.
- **S4 Trivy flags.** These options are used: `--cache-dir`, `--ignorefile`, `--format json`,
  `--output`, `--exit-code 0`, `--no-progress`, `--scanners vuln,secret` and glob
  `--skip-dirs '**/target'`.
  - Mode: image scanning uses `trivy image --input <docker save tar>`.
  - Network: the first run downloads the vulnerability DB into volume `rota-trivycache`.
  - Java: `trivy fs` on `pom.xml` may need Maven Central to resolve versions.
- **S5 SonarQube API (26.x).** These calls are used:
  - `GET /api/authentication/validate`;
  - `POST /api/users/change_password` (login, previousPassword, password);
  - `POST /api/user_tokens/generate` (name; default type);
  - Bearer-token auth, `GET /api/ce/task?id=` and `GET /api/qualitygates/project_status?analysisId=`.

  The scanner reads `SONAR_TOKEN` from the environment and writes `target/sonar/report-task.txt` at
  the root.
- **S6 sonar-db on postgres:19.0.** SonarQube documents support for older PostgreSQL majors. If 19
  is refused, a supported postgres tag must be resolved into VERSIONS.md (not invented here).
- **S7 Embedded Elasticsearch.** `SONAR_SEARCH_JAVAADDITIONALOPTS=-Dnode.store.allow_mmap=false`
  avoids `vm.max_map_count` on Docker Desktop / WSL2. Otherwise, set `vm.max_map_count=262144` in
  WSL.
- **S8 Healthcheck.** curl or wget inside the sonarqube image. dev-up also probes
  `http://127.0.0.1:9000/api/system/status` from the host and waits for `"status":"UP"` (new
  `Match` field in dev-up `$targets`), so dev-up does not depend on it.
- **S9 ZAP.** `zap-baseline.py -t ... -r zap-baseline.html -J zap-baseline.json -I` writes to
  `/zap/wrk` (bind-mounted reports folder). Things to confirm:
  - that the zap user can write there on Windows;
  - that `--add-host host.docker.internal:host-gateway` reaches the API on 8080;
  - exit codes 0/1/2/3.
- **S10 Web SBOM via host Node.** VERSIONS.md has no Node Docker image, so the web SBOM runs
  `npm run sbom` in `web/`, which is `npx --yes @cyclonedx/cyclonedx-npm@7.0.1 --package-lock-only
  --omit dev --output-format JSON --output-file ../docs/security/reports/sbom-web.json`.
  - This needs Node/npm on the host and npm registry access.
  - Fallback: use Trivy's CycloneDX output for `web/package-lock.json`.
- **S11 CycloneDX Maven.** The scan runs `mvnw -DskipTests package
  org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom` (version from root `pluginManagement`).
  Output is expected at `target/rota-sbom-java.json` (`outputName` rota-sbom-java,
  `outputFormat` json).
- **S12 Compose profile in dev-down.** dev-down always passes `--profile quality`, so `rm`/`down`
  see the profile services. Check that this starts nothing and that `-Stack all` also removes the
  quality containers.

### T. P18 decisions

- **T1 Scope.** The ROADMAP P18 ("Scale & performance") was replaced by Samet's P18 brief. The
  reason is recorded in ROADMAP P18. Benchmarks need a new phase if still wanted.
- **T2 Image without a JDK image.** The jar is built on the host. The Dockerfile only extracts the
  layers on the JRE image (both stages use `eclipse-temurin:27.0.1.1_4-jre`). The image runs as
  uid 10001 and the files are root-owned. Neither `server.address` nor secrets are set.
- **T3 Hardening filter scope.** `ApiHardeningFilter` covers every response:
  - Headers on every response; `Cache-Control: no-store` on `/api/**`.
  - Validation on `/api/**`: one value per parameter, at most 256 characters and no control
    characters; `employeeId` `[A-Za-z0-9_.-]{1,64}`; `q` at most 200 characters; path segments
    `[A-Za-z0-9._~-]{1,64}`.
  - `fixture` is deliberately not pattern-checked, so `../fixtures/mini` still gets
    `unknown_fixture` (`RosterApiTest`).
  - `from`/`to` stay with `SearchController`.
  - 413 for a declared Content-Length over 64 KB. Chunked bodies without a length are not counted:
    the API reads no bodies, and Tomcat's swallow limit applies.
- **T4 Catch-all.** `ApiExceptionHandler.unexpected(RuntimeException)`:
  - Spring web exceptions (`org.springframework.web.ErrorResponse`) keep their status with code
    `request_rejected`;
  - anything else is logged and becomes 500 `internal_error` with the fixed message
    "internal error".
  - The new codes are in `ErrorResponse` and the rota.yaml Error enum.
- **T5 Reports gitignored.** `docs/security/reports/*`, except README.
- **T6 HSTS not sent.** There is no TLS. This is an ASVS GAP, not a misconfiguration.
- **T7 MockMvc and filters.** Existing tests build MockMvc without filters, so they are unaffected.
  `SecurityHardeningTest` adds the filter explicitly. The P08 E2E runs the real server with the
  filter (valid requests unchanged).

## P19 — CI/CD on GitHub Actions (2026-12-04)

Company Claude sandbox, files only. Nothing was built, run, linted or pushed. The local
`verify p19` confirms the static parts and actionlint. The first GitHub run confirms the rest.

### U. UNVERIFIED (confirm on the local verify / first CI run)

- **U1 setup-java version string.** `java-version: '27.0.1'` with `distribution: temurin` is
  expected to resolve to the VERSIONS.md JDK `27.0.1+100000004`. If setup-java v6.3.0 cannot match
  it, use `'27'`.
- **U2 Node version (not in VERSIONS.md).** `NODE_VERSION: '26'` in ci.yml is the major of the local
  verify (`node v26.13.1`, STATE P18). It is not a resolved VERSIONS.md row: resolve a Node row
  (with evidence) and update ci.yml before DONE.
- **U3 Runner label `ubuntu-latest`** (Samet's P19 redo brief; the first draft used `ubuntu-24.04`).
  Assumed on the image `ubuntu-latest` points to in Dec 2026:
  - preinstalled pwsh 7, Docker with compose v2, and `sh`;
  - `npx playwright install --with-deps chromium` works there.

  The trade-off: `ubuntu-latest` moves to a new Ubuntu release without a change in this repository.
  If a job breaks after such a move, pin an `ubuntu-<version>` label (verify_p19 accepts any
  `ubuntu-*` label).
- **U4 Sonar quality-gate API (26.x).** These calls are used by `sonar-scan.ps1`:
  - `GET /api/projects/search?projects=`;
  - `POST /api/projects/create` (project, name);
  - `GET /api/qualitygates/show?name=` (fails when the gate is missing);
  - `POST /api/qualitygates/create` (name);
  - `POST /api/qualitygates/create_condition` (gateName, metric, op=GT, error=1);
  - `POST /api/qualitygates/select` (gateName, projectKey).

  Metric keys: MQR `software_quality_reliability_rating` / `software_quality_security_rating`, then
  classic `reliability_rating` / `security_rating` as fallback.

  **Risk:** if the current code has a bug or vulnerability rated worse than A, the CI gate is red on
  the first run. That is a real finding, not a setup error. Fix it, or decide (with an ADR note)
  whether to relax a condition.
- **U5 Linux bind mounts.** On a Linux runner, folder permissions are real:
  - `security-scan.ps1` and `zap-baseline.ps1` run `chmod a+rwx docs/security/reports`, because the
    gitleaks and zap container users differ from the runner user.
  - Trivy runs as root, so its reports are root-owned. They are still readable for the artifact
    upload.
  - gitleaks still needs `safe.directory` (P18 S3).
- **U6 ZAP rules file.** `zap-baseline.py -c zap-rules.tsv` reads the file relative to `/zap/wrk`;
  the script copies it into the reports folder. Things to confirm:
  - the tab-separated format `id<TAB>ACTION<TAB>(name)`;
  - the rule IDs 10021, 10020, 10038, 10037, 90022 and 10049 in ZAP 2.17.1;
  - that `--add-host host.docker.internal:host-gateway` reaches the API on a Linux runner.

  If 10020/10038 only fire on HTML responses, they never trigger for the JSON API. That is
  harmless.
- **U7 SonarQube on a runner.** A throw-away stack per run (`dev-up.ps1 -Stack quality` with a
  generated `.env`). Things to confirm:
  - start-up within the 600 s timeout;
  - memory on the standard runner;
  - `SONAR_SEARCH_JAVAADDITIONALOPTS` still avoiding `vm.max_map_count` (P18 S7).

  The local run has never produced a Sonar report (STATE P18: no `.env`), so this whole path is
  untested.
- **U8 Release.**
  - build-push-action v7.4.0 on the default docker driver, with `provenance: false` and `sbom: false`
    and `outputs.digest` set after the push;
  - cosign from cosign-installer v4.1.4 (its default cosign release), with `sign --yes` and
    `attest --yes --type cyclonedx --predicate`;
  - a new GHCR package is private by default. Make it public by hand if wanted.
- **U9 Branch protection API.** The PUT body shape:
  - `checks` with and without `app_id`;
  - `restrictions: null` on a user-owned repository;
  - `lock_branch`, `allow_fork_syncing` and `block_creations` accepted;
  - the 404 text "Branch not protected";
  - required signatures (a separate endpoint) untouched by the PUT.
- **U10 actionlint in Docker.** `docker run --rm -v <repo>:/repo --workdir /repo
  rhysd/actionlint:1.7.12 -color <files>`, assuming the image entrypoint is actionlint. The `run:`
  blocks are pwsh, so shellcheck does not apply.
- **U11 `sh mvnw`.** The Maven Wrapper 3.3.4 only-script `mvnw` is POSIX sh. It is run through `sh`,
  because the exec bit may be missing on a checkout made from Windows. On first use in CI it
  downloads Maven from `distributionUrl`.
- **U12 Rate limits.** In CI, Trivy downloads its DB per run, and `trivy fs` resolves pom versions.
  `~/.m2/repository` is mounted after `build.ps1` (P18 fix). Maven Central or GHCR rate limits could
  make a job flaky.

### V. P19 decisions

- **V1 Scripts, not marketplace actions.**
  - CI calls the local scripts with the VERSIONS.md images. Only the 7 actions recorded in
    VERSIONS.md are used.
  - No download-artifact action is pinned, so each Java job builds the jar itself (cached Maven
    repository).
- **V2 Throw-away Sonar with an overall-code gate `rota-ci`** (ADR 0005 amendment). There are no
  repository secrets, so fork PRs can run every required check.
- **V3 Cross-platform scope.**
  - Changed: `env.ps1`, `build.ps1`, `test.ps1`, `security-scan.ps1`, `sonar-scan.ps1`,
    `zap-baseline.ps1`, and `dev-up.ps1` / `dev-down.ps1` (compose path only).
  - `verify_p08.ps1` was already cross-platform; it is unchanged and runs in CI as is.
  - Left Windows-oriented: the older `verify_p01`–`verify_p18`, `run-api*.ps1`, `preflight.ps1` and
    `register-outbox-connector.ps1`. They run only on local Windows.
- **V4 env.ps1 order.**
  1. `JAVA_HOME`, if it is JDK 27 (checked with the `release` file);
  2. `.agent/MACHINE.md`;
  3. the Windows Adoptium folders;
  4. Linux `/usr/lib/jvm/*27*`.

  `MACHINE.md` is written only on Windows. Before, `MACHINE.md` came first, so a different JDK 27 in
  `JAVA_HOME` now wins locally.
- **V5 Branch protection.**
  - Added: the 8 checks and strict mode.
  - Not changed: `enforce_admins` and reviews. The company PowerShell pushes to `main` directly, and
    a single maintainer cannot approve his own PRs. Both are listed as manual options in
    `docs/ci/BRANCH-PROTECTION.md`.
- **V6 Release.**
  - Image tag = the git tag only (no `latest`).
  - The attested SBOM is the Java aggregate (`sbom-java.json`), not an OS-package SBOM of the image.
  - Signing and attestation go through cosign. The BuildKit attestations are off.
- **V7 Node version.** The `NODE_VERSION` value in ci.yml is an exception to "versions only from
  VERSIONS.md", pending U2.
- **V8 Workflow staging (2026-12-04, P19 redo).** The company sandbox cannot write `.github/`: the
  remote tools report it as a protected path. The first P19 run therefore never delivered the
  workflows (STATE "P19 local verify (BLOCKED)").
  - Both workflows are now staged in `platform/ci/ci.yml` and `platform/ci/release.yml`. Local moves
    them with `git mv` (HANDOFF).
  - `verify_p19` reads whichever copy exists, and its new `placement` check fails until both are in
    `.github/workflows/` and the staging copies are gone.
- **V9 verify_p19 `xplat` (P19 redo).**
  - **The false positive:** the old regex flagged any backslash in a quoted literal on a line with
    `Join-Path`, which caught the VERSIONS.md regex in `dev-up.ps1:118`.
  - **The new detector** inspects only Join-Path arguments, path parameters given a literal (`-Path`,
    `-LiteralPath`, `-FilePath`, `-Destination`, `-ChildPath`, `-WorkingDirectory`), and literal
    assignments to path-like variables. It self-tests on six cases, including that dev-up line,
    before it runs.
  - **Wider scope:** every `scripts/*.ps1` is now checked for Windows-only tools outside an
    `$IsWindows` branch and for `Get-NetTCPConnection`. Before, only four scripts were checked.
  - **Changes this needed:** `run-api.ps1` and `run-api-postgres.ps1` now use `Invoke-Mvnw`, and
    `verify_p16` / `verify_p17` use a TCP probe.
  - **Not converted:** the backslash paths inside the older `verify_p01`–`p18`. PowerShell on Linux
    accepts `\` in provider cmdlets, and those verifiers run only on local Windows.

### W. Sonar gate `rota-ci` fixes (2026-12-04)

Input: the local Sonar run of 2026-12-04 (analysis `c627af70-f601-49f4-8198-2c9989cc4f09`,
`docs/security/reports/sonar-*.json`).
- Gate ERROR: `software_quality_reliability_rating` 4 and `software_quality_security_rating` 3, both
  with threshold `GT 1`.
- 5 issues: 3 BUG, 2 VULNERABILITY. 0 hotspots (`sonar-hotspots.json` total 0).
- The gate (conditions, thresholds) is unchanged. No rule is suppressed, there is no `NOSONAR`, and
  no ignore multicriteria was added.

- **W1 `java:S8696` × 2 (BUG, CRITICAL), `PlanningMapper.java:121`:** `dow == DayOfWeek.SATURDAY ||
  dow == DayOfWeek.SUNDAY`.
  - **Probably a false positive.** `java.time.DayOfWeek` is an `enum`, and enum constants are
    singletons, so `==` is the correct and idiomatic comparison. JLS §8.9 explicitly permits `==` for
    enum constants. Unlike `LocalDate` or `Instant`, `DayOfWeek` is not one of the `@ValueBased`
    java.time classes. The rule's "value-based types" list seems to include it.
  - **Fixed anyway**, with an equivalent exhaustive `switch` in a new `PlanningMapper.isWeekend`
    (no `==`, no suppression).
    - **Behaviour unchanged:** `PlanningMapperCalendarTest.onlySaturdayAndSundayAreWeekend` checks
      all 7 days, plus `weekendKey` for every day of ISO week 2026-W48.
    - **Existing tests unchanged:** the weekend test and the mini fixture mapping.
  - **Proposed ADR (not written; Samet decides):** "Sonar S8696 on enums". If S8696 keeps flagging
    `==` on enum constants elsewhere, accept the rule as written and use `switch`/`EnumSet` in new
    code, rather than deactivating it in the quality profile. Deactivating a rule needs an ADR,
    because it weakens what `rota-ci` measures. To confirm with SonarSource: whether S8696 is meant
    to include enums.
- **W2 `java:S2789` (BUG, MAJOR), `PostgresRosterRepository.java:47`:** a null-check on an `Optional`.
  - **Real code smell.** `TransactionTemplate.execute` is `@Nullable`, so a `null` `Optional` was
    possible in principle.
  - **Fix:** the transaction returns a nullable `Roster` (`orElse(null)`), and `findById` builds the
    `Optional` once with `Optional.ofNullable`. Same results: present when found, empty when
    unknown or when the id is null.
  - **Covered by existing Testcontainers tests:** `PostgresRosterRepositoryTest`
    (`solveRosterRoundTripsUnchanged`, `repairRosterRoundTrips…`, `unknownIdIsEmpty`,
    `multiLineReasonIsRejectedNotSplit`). No new test was needed.
- **W3 `java:S2077` × 2 (VULNERABILITY, MAJOR), `RosterSearch.java:97` and `:113`:** a dynamically
  formatted SQL query.
  - **Not exploitable before.** The `.formatted(..)` arguments were compile-time constants (`"r.id"`,
    `"rr.roster_id"`), and the roster id from the event is a JDBC bind parameter (`?`). Sonar cannot
    prove the format arguments constant, so it reports the pattern.
  - **Fix (not a suppression):** `DOC_FROM_WRITE_SIDE` and `BULK_FROM_READ_MODEL` are now plain
    constant text blocks, with the assignment subquery spelled out in each. The SQL is the same
    statement as before, so the documents and the API are unchanged.
  - **Tests (`SearchQueryTest`, no Docker):**
    - `indexQueriesAreConstantWithOnlyTheRosterIdBound`: one `?` on the write side, none in bulk,
      no `%` left.
    - `writeSideAndBulkShareTheSameAssignmentSubquery`: the two embedded subqueries are identical
      apart from the outer roster id column, so the duplication cannot drift.
  - **End to end:** the existing P13 search tests (Testcontainers) still exercise both queries.
- **W4 To confirm on the next local Sonar run:**
  - 0 BUG and 0 VULNERABILITY;
  - reliability and security rating 1 (A);
  - gate `rota-ci` OK.

  If S8696 still fires on `PlanningMapper` (the switch has no `==`), that would confirm the rule
  misreads enums. Then write the ADR from W1. Do not suppress the issue.

  **Coverage gap in the export (UNVERIFIED).** `sonar-scan.ps1` exports only
  `types=BUG,VULNERABILITY`. In MQR mode the `software_quality_*_rating` metrics are driven by
  issue *impacts*, and an issue of type CODE_SMELL can also carry a RELIABILITY or SECURITY impact.
  - **The 5 exported issues fully explain both ratings.** In MQR, a rating of 4 (D) means at least
    one HIGH impact, and a rating of 3 (C) means at least one MEDIUM impact. Here, S8696 carries a
    HIGH reliability impact and S2077 a MEDIUM security impact.
  - **But** a CODE_SMELL-typed issue with such an impact would not appear in the export, and would
    keep the gate red after these fixes.
  - **Fix for next time:** the export should query
    `impactSoftwareQualities=RELIABILITY,SECURITY` (all types) instead of `types=...`. That is a
    script change for the next Sonar run, not done here (UNVERIFIED parameter name for this
    SonarQube version).

### X. gitleaks false positive and `.gitleaks.toml` (2026-12-04, ADR 0006)

Company Claude sandbox, files only. The gitleaks pin is `zricethezav/gitleaks:v8.30.1` (VERSIONS.md
P18). The allowlist is one `[[allowlists]]` entry: `generic-api-key` AND path
`^docs/security/reports/sonar-issues\.json$` AND 5 exact anchored secrets, with
`[extend] useDefault = true`.

- **X1 Schema (UNVERIFIED for v8.30.1).** The config uses:
  - `[extend] useDefault = true`;
  - a top-level `[[allowlists]]` array (plural) with `description`, `targetRules`,
    `condition = "AND"`, `regexTarget = "secret"`, `paths` and `regexes`.

  This follows the gitleaks README for the v8.2x line, where `[[allowlists]]` and `targetRules`
  replaced the single `[allowlist]` table. If v8.30.1 rejects or ignores a key, gitleaks either fails
  to load the config (gitleaks exit is not 0 or 1, so the job fails), or it ignores the key and the
  5 findings remain (exit 1). The job stays red either way, so the gate never opens silently. Use
  the fallbacks in this order:
  1. per-rule `[[rules]] id = "generic-api-key"` + `[[rules.allowlists]]` with the same
     `condition`, `regexTarget`, `paths` and `regexes`;
  2. a `.gitleaksignore` with the 5 finding fingerprints (`<commit>:<file>:<rule>:<line>`),
     recorded in ADR 0006.

  **Never** fall back to a path-only or a commit allowlist.
- **X2 Config discovery (UNVERIFIED).** `security-scan.ps1` runs
  `gitleaks detect --source /repo` without `--config`. gitleaks is expected to load
  `/repo/.gitleaks.toml` from the source root. If the local run still reports the 5 findings,
  check the log for the config it loaded before touching the allowlist. Adding
  `--config /repo/.gitleaks.toml` to `security-scan.ps1` would then be a mechanical fix.
- **X3 Secret values not re-read from `gitleaks.json`.**
  - **The gap:** the brief points at `.agent/gitleaks-ci/gitleaks.json`, but that file does not
    exist on the company device. `.agent/*` is gitignored and the folder holds only
    STATE/HANDOFF/QUESTIONS/MACHINE.
  - **Where the 5 values come from instead:** `sonar-issues.json` of analysis
    `c627af70-f601-49f4-8198-2c9989cc4f09`, staged earlier on 2026-12-04, which is the analysis that
    was committed in `1ec8b3a`. Its lines 8, 78, 148, 192 and 242 are exactly the five
    `"key": "<uuid>"` lines that STATE lists for the findings. For `generic-api-key` the reported
    value is the captured group, i.e. the UUID.
  - **Confirm locally:** read the `Secret` and `StartLine` properties of every entry in
    `.agent/gitleaks-ci/gitleaks.json` (PowerShell `ConvertFrom-Json`). They must be exactly the 5
    values in `.gitleaks.toml`. Any difference: correct `.gitleaks.toml` to the reported values.
    Never widen the regexes.
- **X4 Narrowness probe (UNVERIFIED subcommand).** `gitleaks dir` (v8.19+) is assumed to exist in
  v8.30.1.
  - **What the probe does:** HANDOFF step 3 scans a temp folder with a fresh random UUID under a
    `"key"` field, using this config.
  - **Expected result:** 1 `generic-api-key` finding. That proves the default rules are still
    active and that the allowlist does not cover other values.
  - **If `dir` is not available:** use `detect --no-git --source <folder>` for the probe only. The
    CI scan itself keeps `detect` with the git history.

## P20 — Kubernetes + Helm + Argo CD GitOps + RBAC (2026-12-04)

Company Claude sandbox, files only. Nothing was linted, rendered, scanned or applied. Pins from
VERSIONS.md:
- kind 0.33.0, helm v4.3.2, kubectl v1.36.1;
- `kindest/node` v1.37.0;
- argo-cd chart 10.20.4 (app v3.6.4);
- workloads: `postgres:19.0`, `ghcr.io/hacegan/rota:v0.1.0`.

### K. UNVERIFIED (confirm on the first local `verify p20`)

- **K1 kind 0.33.0 + `kindest/node:v1.37.0`.** Each kind release lists the node images it was
  built for. v1.37.0 is the newest stable tag (VERSIONS.md), but it is not confirmed as supported by
  kind 0.33.0. If the node does not come up, take the image that kind 0.33.0's release notes list
  (with its digest), resolve it into VERSIONS.md, and update `deploy/kind/kind-config.yaml`.
- **K2 kind config fields:**
  - `networking.apiServerAddress`;
  - `nodes[].extraPortMappings[].listenAddress` / `containerPort` / `hostPort` / `protocol`;
  - `name` at the top level.

  These are the long-standing `kind.x-k8s.io/v1alpha4` fields. NodePorts 30080/30300 must be free on
  127.0.0.1.
- **K3 argo-cd chart 10.20.4 values keys:**
  - `configs.rbac."policy.default"` / `"policy.csv"`, `configs.params."server.insecure"`;
  - `dex.enabled`, `notifications.enabled`, `applicationSet.replicas`;
  - `controller|repoServer|server|redis.resources`.

  These keys follow the chart's long-standing values layout. An unknown key is ignored, so a wrong
  RBAC key would leave the default role. verify_p20 step 3 reads `argocd-rbac-cm` `policy.default`
  and fails if it is not `role:readonly`.
- **K4 Argo CD controller breadth (decision + known gap).** The chart's default ClusterRole for the
  application controller is cluster-wide. Only Rota's own RBAC is namespaced. Narrowing the
  controller is deferred to ROADMAP P24 (ADR 0007).
- **K5 Argo CD Application/AppProject fields (v3.6):**
  - Application: `spec.source.helm.releaseName`, `valueFiles`,
    `syncPolicy.automated.prune/selfHeal`, `syncOptions: CreateNamespace=false`;
  - AppProject: `clusterResourceWhitelist: []`, `namespaceResourceWhitelist`, `roles: []`.

  If v3.x needs `syncPolicy.automated.enabled: true` explicitly, add it.
- **K6 NetworkPolicy enforcement.** kind's default CNI (kindnet) enforces NetworkPolicy only in
  recent kind releases. If it is not enforced, the policy is inert, not harmful. verify_p20 does not
  test denial (the API → PostgreSQL path must work).
- **K7 PostgreSQL as uid 999 with a read-only root filesystem.** Assumed:
  - the official image's entrypoint runs non-root when the data directory is writable;
  - kind's local-path volumes are world-writable;
  - `/var/run/postgresql` and `/tmp` emptyDirs are enough.

  If initdb or startup fails on permissions:
  1. set `readOnlyRootFilesystem: false` for postgres only;
  2. if still failing, add an init step, recorded here.
- **K8 API with a read-only root filesystem.** The JVM and Tomcat write only to `/tmp` (emptyDir).
  The `JarLauncher` layout reads from `/app`. If Spring Boot needs another writable path, add an
  emptyDir; do not drop the read-only root.
- **K9 Helm v4.** `helm upgrade --install ... --repo <url> --version <v>` and `helm lint` /
  `helm template` behave as in v3 (no `helm repo add` needed). Argo CD renders the chart with its
  own bundled Helm.
- **K10 PowerShell → native quoting.** Two calls pass embedded double quotes to native commands:
  - `kubectl exec ... -- sh -c 'psql -U "$POSTGRES_USER" ...'` (verify step 4);
  - the JSON `kubectl patch -p` in k8s-up.

  This relies on PowerShell 7.3+ native argument passing. If the patch or psql call fails on
  Windows, pass the JSON through a temp file (`--patch-file`), or run psql with fixed arguments
  (`-U rota -d rota`), since both values come from k8s-up.
- **K11 Trivy config on a Helm chart.** `trivy config /deploy` is expected to render the chart with
  default values (web disabled) and to scan the kind and Argo CD YAML as plain files. CRITICAL fails
  the step, HIGH is a WARN listing rule IDs, and the rest is reported. The first run decides whether
  any HIGH finding needs a chart change or a justified exception in a new ADR (no `.trivyignore`
  entry without one).

### L. P20 decisions

- **L1 Web disabled by default.** No web image exists: `release.yml` builds only the API, and
  VERSIONS.md has no Node image. The web templates are linted with `web.enabled=true` but not
  deployed. They are enabled in ROADMAP P22. The brief's "API + web + PostgreSQL" is therefore
  delivered for API + PostgreSQL in the cluster and web as templates only. **Samet to confirm.**
- **L2 Secret outside Git.** `k8s-up.ps1` creates `rota/rota-postgres` with a random password, which
  is never printed or written to disk. The chart only references the name. A re-run keeps the
  existing Secret, so PostgreSQL data on the PVC stays readable.
- **L3 Namespace outside the AppProject.** The AppProject allows no cluster-scoped resources, so
  `k8s-up.ps1` creates namespace `rota`, and the Application has `CreateNamespace=false`.
- **L4 Roles with `rules: []`.** No workload calls the Kubernetes API, so least privilege means no
  permissions. The empty Role/RoleBinding pair makes that explicit, and it is where a future
  permission would go.
- **L5 NodePorts on loopback.** The API is on 127.0.0.1:30080 (and web on 30300 once enabled) via
  kind `extraPortMappings` with `listenAddress: 127.0.0.1`. verify_p20 still uses
  `kubectl port-forward` (18080), as the brief requires.
- **L6 Argo CD syncs from GitHub `main`.** The P20 files must be pushed before `verify p20` can pass.
  `-Revision <branch>` tests a branch.
- **L7 ROADMAP P21–P25 are proposals.** They are marked "(proposed)" and need Samet's scope before
  any brief.

## P21 — Istio ambient + mTLS + L4 authorization (2026-12-08)

Company Claude sandbox, files only. Nothing was rendered, installed, applied or run. Pins from
VERSIONS.md: Istio charts `base`, `istiod`, `cni`, `ztunnel` 1.30.9 (GA; `[0]` is `1.31.0-rc.0`,
Samet's decision 2026-12-05); `curlimages/curl` 8.23.0. ADR 0008.

### M. UNVERIFIED (confirm on the first local `verify p21`)

- **M1 chart values `profile=ambient`.** Set on `istiod` and `cni` (Istio ambient Helm guide). `base`
  and `ztunnel` get no values. If 1.30.9 rejects `profile`, take the key from
  `helm show values istiod --repo https://istio-release.storage.googleapis.com/charts --version 1.30.9`
  and fix `scripts/istio-up.ps1` (mechanical).
- **M2 install order.** The brief lists base, cni, istiod, ztunnel; `istio-up.ps1` uses the guide's
  base → istiod → cni → ztunnel. If `helm --wait` on `cni` hangs before istiod is ready (or the
  reverse), swap the two entries in `$releases`.
- **M3 workload names.** `deployment/istiod`, `daemonset/istio-cni-node`, `daemonset/ztunnel` in
  `istio-system`, as the charts name them by default. Used by istio-up (rollout status) and
  verify_p21 step 3.
- **M4 kind + kindnet with istio-cni.** No `global.platform` value is set for kind. If
  `istio-cni-node` crash-loops, check its logs for a CNI config path and record the fix.
- **M5 kubelet probes under the ALLOW policy.** In ambient, istio-cni marks kubelet probe traffic
  (SNAT to 169.254.7.127) and ztunnel lets it through without a principal. If `rota-api` turns
  unready once `rota-api` AuthorizationPolicy is live, this is the cause; do not widen the policy -
  stop and hand back to Opus.
- **M6 HBONE behind the PostgreSQL NetworkPolicy.** Assumed: the API's connection reaches the
  PostgreSQL pod on 15008 from the API pod IP (in-pod ztunnel), so the P20 podSelector still matches.
  Symptom if wrong: step 5 gets HTTP 500 / a DB connection error in `kubectl logs deploy/rota-api`.
- **M7 curl image user and entrypoint.** `curlimages/curl` runs as `curl_user` uid 100 / gid 101 and
  its entrypoint prefixes `curl` when the first argument starts with `-`. If the pod fails with
  "permission denied" or "executable not found", fix `Invoke-CurlPod` (uid, or `command: ["curl"]`).
- **M8 redirection annotation.** verify_p21 step 3 expects `ambient.istio.io/redirection: enabled` on
  every running pod in `rota`. If 1.30.9 uses another key, record the real one and fix the check
  (mechanical); do not drop the check.
- **M9 how the denial looks.** Expected: ztunnel resets the connection (curl exit 56, "Connection reset
  by peer", HTTP_STATUS=000). Any non-zero curl exit or a 403 passes; HTTP 2xx fails.
- **M10 Argo CD merge patch.** `spec.source.helm.parameters` is added with a JSON merge patch; it is
  assumed to keep `releaseName` and `valueFiles`. selfHeal does not touch the Application object
  itself. Argo CD reports an AuthorizationPolicy as Healthy (no health check for the kind).
- **M11 API version and port.** `security.istio.io/v1` is served by 1.30.9; `operation.ports` matches
  the destination container port (8080, which is also the Service port).
- **M12 HTTP status.** The brief says "-> 200 feasible"; the API answers `POST /api/rosters/solve`
  with **201** (P20 verify, OpenAPI). verify_p21 asserts 201; the API contract is not changed.

### N. P21 decisions

- **N1 Istio is installed by script, not by Argo CD.** Its CRDs, webhooks and cluster-wide RBAC are
  cluster-scoped; the `rota` AppProject keeps `clusterResourceWhitelist: []` (ADR 0007). A separate
  Argo CD project for Istio is a P24 option.
- **N2 istioTest is enabled by a Helm parameter, not in `values.yaml`.** `k8s-up.ps1 -Istio` patches
  the Application (`istioTest.enabled=true`); the default stays `false` so `verify p20` (no Istio)
  keeps syncing.
- **N3 no PeerAuthentication STRICT in P21.** The principal-scoped ALLOW policy already refuses
  callers without that identity for the API; namespace STRICT and real-caller policies are P22
  (ROADMAP).
- **N4 NodePort refused while istioTest is on.** Plaintext from the host has no principal; intended.
  `verify_p21` uses in-cluster curl pods only. `k8s-up -Istio` prints this.
- **N5 NetworkPolicy port 15008 is unconditional.** Nothing listens on it without Istio, and only the
  API pods are admitted; one template instead of a mesh switch.
- **N6 no mesh HTTP retry or timeout** (ADR 0008 section 3): no waypoint, no VirtualService.

## P22 — internal gRPC + GraphQL BFF (2026-12-08)

Company Claude sandbox, files only. Nothing was compiled, generated or run. Pins from VERSIONS.md (P22):
`io.grpc:grpc-bom` 1.86.0, `com.google.protobuf:protobuf-java` 4.36.2,
`io.github.ascopes:protobuf-maven-plugin` 5.1.13; Spring GraphQL from the Spring Boot 4.1.2 BOM. ADR 0009.

### G. UNVERIFIED (confirm on the first local `verify p22`)

- **G1 protobuf-maven-plugin 5.x parameters** (`grpc/pom.xml`): `<protoc>4.36.2</protoc>`,
  `<sourceDirectories>`, `<plugins><plugin kind="binary-maven">` for `io.grpc:protoc-gen-grpc-java`, and
  `<options>`. Older lines used `<protocVersion>` and `<binaryMavenPlugins><binaryMavenPlugin>`. If the
  build reports an unknown parameter, take the names from
  `mvnw help:describe -Dplugin=io.github.ascopes:protobuf-maven-plugin:5.1.13 -Ddetail` and fix the pom
  (mechanical; versions stay).
- **G2 who manages io.grpc / protobuf.** The root pom imports `grpc-bom` and pins `protobuf-java`. If the
  Spring Boot 4.1.2 parent also manages these artifacts, the parent's versions win over an import.
  `verify_p22` step `resolved` lists what bootstrap really resolves; if it is red, pin the artifacts it
  names explicitly in the root `<dependencyManagement>` (versions from VERSIONS.md only) and record it.
- **G3 os-maven-plugin 1.7.1** is in VERSIONS.md but not used: the ascopes plugin detects the OS and pulls
  the matching protoc / protoc-gen-grpc-java itself. Add it only if the build asks for `${os.detected.classifier}`.
- **G4 Boot 4 GraphQL starter.** `spring-boot-starter-graphql` (bff/pom.xml) is assumed to bring Spring
  GraphQL plus the Spring MVC transport auto-configuration, served by bootstrap's
  `spring-boot-starter-webmvc`. If `/graphql` is 404 under profile bff, look for a separate Boot 4 module
  for the MVC transport.
- **G5 property keys** (application-bff.properties): `spring.graphql.schema.locations`,
  `spring.graphql.http.path`, `spring.graphql.graphiql.enabled`, `spring.graphql.graphiql.path`.
  Unknown keys are ignored silently; BffProfileTest fails if the schema is not found or GraphiQL is off.
- **G6 GraphQL Int is 32-bit.** Score levels are Java `long` (proto `int64`); in GraphQL they are `Int`.
  The fixtures' scores are small (mini 0/0, tight medium -1080); a value outside the int range would be a
  GraphQL error, not a wrong number. A custom Long scalar is the fix if that ever happens.
- **G7 Sonar and generated code.** `grpc/pom.xml` sets `sonar.exclusions=**/generated-sources/**` so the
  protobuf/gRPC stubs are not analysed. This excludes generated code only; no rule, threshold or
  condition of the `rota-ci` gate changes. Samet: confirm, or ask for ADR 0005 to list it.
- **G8 `@generated=omit`.** Passed to protoc-gen-grpc-java so the stubs carry no
  `javax.annotation.Generated` (not on Java 27). If the option is not applied, compilation of
  `SolverServiceGrpc` fails on that annotation; then add the option in the form G1's describe output
  shows (do not add a javax.annotation dependency without recording it).
- **G9 HTTP details in the tests:**
  - DefaultProfileWiringTest expects POST `/graphql` to be a 4xx (404, or 405 from the static-resource
    fallback) and GET `/graphiql` to be 404;
  - BffProfileTest expects GET `/graphiql` to be anything but 404 (200 or a redirect);
  - BffProfileTest expects `errors[0].extensions.classification` to be `BAD_REQUEST`;
  - with `Accept: application/json`, execution errors come back as HTTP 200.

### H. P22 decisions

- **H1 ROADMAP renumbering.** The proposed "P22 — Web image + ingress" becomes **P26** (same content).
  ADR 0008 mentions P22 for namespace STRICT and the web/ingress callers; read that as P26.
- **H2 no gRPC Spring Boot starter.** The server is wired by hand (GrpcConfiguration, grpc-netty-shaded),
  like P10–P15; VERSIONS.md pins grpc-java, not a starter.
- **H3 gRPC has Solve and Repair only** (the brief). Reading a roster stays on REST / GraphQL.
- **H4 three small mapping classes** (RosterResponse, GrpcRosterMapper, GraphQlRoster), one per transport,
  instead of a shared DTO module: each transport owns its contract shape.
- **H5 test 4 uses the default in-memory store.** The BFF calls the same GetRoster as REST, whose
  PostgreSQL path is already covered by PostgresProfileApiTest; no extra Testcontainers run for P22.

## P23 — LocalStack S3 artifact export + web GraphQL mode (2026-12-08)

Company Claude sandbox, files only. Nothing was compiled, started, tested or run. Pins from VERSIONS.md
(P23): `localstack/localstack` 2026.11.2, `software.amazon.awssdk:bom` 2.60.1; Testcontainers 2.0.5
(GenericContainer, no LocalStack module). ADR 0010.

### A. UNVERIFIED (confirm on the first local `verify p23`)

- **A1 LocalStack account token.** Recent LocalStack releases may require `LOCALSTACK_AUTH_TOKEN` even for
  S3. localstack.yml passes `${LOCALSTACK_AUTH_TOKEN:-}` (repo-root .env, never committed) and
  AwsArtifactApiTest passes the environment variable if set. If the container exits asking for a token,
  Samet decides: provide a token locally (and as a CI secret) or pin an image that runs without one -
  then record it in VERSIONS.md. Never commit a token.
  **Update 2026-12-08 (CI run 48047087466):** AwsArtifactApiTest failed in its static initializer (the
  LocalStack container did not start); AwsArtifactStoreDownTest passed (its "Connection refused" lines are
  expected). Samet has a LocalStack account and chose the token path: CI passes the repository secret
  `LOCALSTACK_AUTH_TOKEN` to the test step (.github/workflows/ci.yml); locally it is
  `$env:LOCALSTACK_AUTH_TOKEN` / `.env` (placeholder in .env.example). The test now fails with the last
  container log lines and a token hint if the container does not start. Still UNVERIFIED that the token was
  the only cause - the next CI run shows it.
- **A2 health endpoint.** `/_localstack/health` is assumed to answer 200 with JSON containing
  `"s3": "available"` (or `"running"`). The compose healthcheck also assumes `curl` inside the image;
  dev-up.ps1 probes from the host instead, so only `docker compose ps` health depends on it.
- **A3 AWS SDK v2 API.** `S3Client.builder().forcePathStyle(true)`, `overrideConfiguration(c ->
  c.apiCallTimeout(..).apiCallAttemptTimeout(..))`, `S3Presigner.builder().serviceConfiguration(
  S3Configuration.builder().pathStyleAccessEnabled(true))`, `presignGetObject(p -> p.signatureDuration(..)
  .getObjectRequest(..))`, `headObject` → `S3Exception.statusCode() == 404` for a missing key.
- **A4 HTTP client choice.** The `s3` artifact brings its default sync HTTP client (Apache) and the
  async Netty client; the store uses the sync client only. If the SDK reports several sync
  implementations, set `.httpClient(...)` explicitly (mechanical) and record it.
- **A5 JSON mapper.** RotaConfiguration injects `tools.jackson.databind.json.JsonMapper` (Spring Boot 4 =
  Jackson 3) to render the dossier exactly like the REST body. If Boot 4.1 exposes another type, inject
  that (mechanical); the dossier must stay the REST `Roster` JSON.
- **A6 Testcontainers 2.0.5 API.** `Wait.forHttp(..).forPort(..).forResponsePredicate(..)` and
  `org.testcontainers.containers.GenericContainer` as in the earlier tests (JobsApiTest).
- **A7 CORS for /graphql.** WebCorsConfiguration adds a `/graphql` mapping (POST, rota.web.origin) only
  under profile `bff`. Assumed: Spring MVC's global CORS applies to Spring GraphQL's router-function
  route. If the GraphQL E2E fails with a CORS error, Boot's `spring.graphql.cors.*` properties are the
  fallback (record which one works).
- **A8 one web/.next.** The REST and the GraphQL Playwright configs both run `next build` in `web/`,
  so they must not run at the same time (verify p08 and verify p23 run one after another). Each run
  rebuilds before it starts, so the mode of the previous build never leaks.
- **A9 ports.** GraphQL E2E: API 8091, web 3010 (3000 = REST E2E, 3001 = Grafana, 8080 = REST API).
  verify_p23 refuses to start the E2E if either port is taken.

### B. P23 decisions

- **B1 download returns JSON** `{artifactId, key, url, expiresInSeconds}` instead of a 302: clients and
  tests can read the URL and its lifetime; a browser can follow `url`.
- **B2 a separate Playwright config** (`playwright.graphql.config.ts`, project `graphql`, tests in
  `tests-graphql/`) instead of a second project in playwright.config.ts: Playwright's webServer list is
  global, so a second project there would start the bff API and the GraphQL web build for every REST
  run too. The REST config and tests stay byte-for-byte unchanged.
- **B3 ROADMAP renumbering:** the proposed "P23 — Event-driven profiles in Kubernetes" becomes **P27**.
- **B4 dev-up / dev-down** gain `-Stack localstack` (additive: one more compose file, no volume removal).
- **B5 the bucket is created on the first write** (not at startup), so the API starts while LocalStack is
  down and test 3 can show the clean 503.
- **B6 CI unchanged.** The `e2e-playwright` CI job still runs `verify p08` (REST). The GraphQL E2E runs
  in `verify p23` locally. AwsArtifactApiTest does run in CI (build-test-archunit) and needs the
  LocalStack image there (and A1). Samet: decide whether CI should also run the GraphQL E2E.
- **B7 extra tests beyond the five:** ArtifactUseCasesTest (pure use cases) and AwsEndpointGuardTest
  (the "no real AWS" guard).

## P24 — MinIO default S3 + RAG foundation (2026-12-10)

Written by the company Claude sandbox without compiling or running anything. UNVERIFIED items first;
the local verify (`verify p24`, then `verify p08`, `verify p23`) settles them.

### R. UNVERIFIED (check on the first local run)

- **R1 Spring AI 2.1.0 artifacts and API.** Assumed: artifacts `spring-ai-pgvector-store` and
  `spring-ai-transformers` (no starters); `PgVectorStore.builder(JdbcTemplate, EmbeddingModel)` with
  `.dimensions/.distanceType(PgDistanceType.COSINE_DISTANCE)/.indexType(PgIndexType.HNSW)/.schemaName/
  .vectorTableName/.initializeSchema(true)` and `afterPropertiesSet()`; `TransformersEmbeddingModel(MetadataMode)`
  with `setTokenizerResource/setModelResource/setResourceCacheDirectory` (file: URIs);
  `Document(id, text, metadata)`, `getText()`, `getScore()`, `SearchRequest.builder().query().topK()`.
  If a name moved, fix it in `knowledge/` only (the ports do not change).
- **R2 ONNX model output.** The HF `onnx/model.onnx` of all-MiniLM-L6-v2 outputs `last_hidden_state`,
  which TransformersEmbeddingModel mean-pools by default. If it complains about the output name, set
  `setModelOutputName(...)` in KnowledgeConfiguration.
- **R3 DJL tokenizer native library** is downloaded on first use (into the DJL cache, network once).
  If the company/CI network blocks it, CI fails in KnowledgeRagApiTest; record the host.
- **R4 pgsty/silo** healthcheck `mc ready local` (minio.yml) and `/minio/health/live` (test wait):
  assumed unchanged from MinIO. If the fork has no `mc` in the image, switch the compose healthcheck to
  `curl -f http://localhost:9000/minio/health/live`.
- **R5 pgvector 1.0.0-pg19** data dir: volume mounted at `/var/lib/postgresql` (PG 18+ layout, same as
  P19's postgres.yml). Readiness waits for the second "ready to accept connections" log line.
- **R6 trivy gate** on the new jars (onnxruntime, djl, spring-ai): if a CRITICAL appears, record it;
  do not weaken the gate.
- **R7 Jackson 3** `SerializationFeature.INDENT_OUTPUT` in `tools.jackson.databind` (KnowledgeRagApiTest
  writes docs/eval/rag-recall.json with it).

### S. P24 decisions

- **S1** LocalStack opt-in: runtime `aws,localstack`; test flag `ROTA_LOCALSTACK_TESTS=true`.
  `LOCALSTACK_AUTH_TOKEN` empty and optional in `.env.example`. CI no longer reads the secret; Samet may
  delete the GitHub secret.
- **S2** Port 9000 (MinIO) collides with SonarQube (`-Stack quality`): do not run both at once.
- **S3** Model hash pinning: VERSIONS.md rows start as `pending`; Samet runs
  `scripts/fetch-model.ps1 -Record` once on the local machine and commits VERSIONS.md. Without hashes
  fetch-model fails (and so CI) on purpose.
- **S4** Ingest is upsert-only (chunk id = UUID of document + index). Shortcut: shrinking a document
  leaves stale trailing chunks; add delete-by-documentId when documents start to change.
- **S5** Search over-fetches chunks (k*4, max 50) and returns distinct documents for recall; the REST
  search returns raw chunks with scores.
- **S6** The recall gate 0.8 is a constant in `RecallAtK.GATE`, not in eval.json, so data edits cannot
  move it.
- **S7** ROADMAP: proposed "P24 — Supply-chain admission and platform hardening" renumbered to **P28**.

## P25 — Spring AI layer without an external LLM (2026-12-11)

Written by the company Claude sandbox without compiling or running anything. The local verify
(`verify p25`, then `verify p08`, `verify p23`, `verify p24`) settles the UNVERIFIED items. Fixes for
Q1-Q7 are mechanical and stay inside the named class.

### Q. UNVERIFIED (check on the first local run)

- **Q1 Spring AI 2.1 chat API** (ai module): `ChatModel` with one abstract `call(Prompt)`;
  `new ChatResponse(List.of(new Generation(new AssistantMessage(text))))`; public constructors
  `new SystemMessage/UserMessage/AssistantMessage(String)`; `Message.getText()`, `getMessageType()`;
  `new Prompt(List<Message>[, ChatOptions])`, `prompt.getInstructions()`, `getOptions()`;
  `ChatClient.builder(model).defaultAdvisors(Advisor...)`; `chat.prompt(Prompt).advisors(a -> a.param(k, v))
  .call().chatClientResponse()`; `CallAdvisor.adviseCall(ChatClientRequest, CallAdvisorChain)`,
  `chain.nextCall(...)`, `request.context()`, `request.prompt()`, `request.mutate().prompt(p).build()`;
  `response.chatResponse().getResult().getOutput().getText()`. If a constructor became builder-only, use
  the builder (e.g. `AssistantMessage.builder().content(text).build()`).
- **Q2 networknt json-schema-validator 3.0.9 API** (`JsonSchemas` only): assumed the 2.x+ names
  `SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)`,
  `registry.getSchema(String, InputFormat.JSON)`, `schema.validate(String, InputFormat.JSON)` returning a
  list of errors. If 3.x differs, adapt this one class; keep validating the JSON text.
- **Q3 Cassette keys.** The 14 hashes in `fixtures/ai/cassettes.json` were computed by hand from the prompt
  files and `CassetteChatModel.promptHash` (type name, normalized text, "\n---\n"; context messages left
  out). If ChatClient changes the message list (extra or merged messages), a test fails with
  `ai_cassette_miss` and prints the real hash: replace the hash of that entry (the `note` names the case
  and step). Never change a recorded response to make a test pass.
- **Q4 MCP tools**: assumed Spring AI 2.1 still exports `ToolCallbackProvider` beans
  (`MethodToolCallbackProvider` over `@Tool` / `@ToolParam(required = false)` methods) as MCP tools. If
  2.1 only scans `@McpTool`, switch the annotations in `RotaMcpTools`.
- **Q5 MCP server properties** (`application-ai.properties`): `spring.ai.mcp.server.enabled|name|version|
  type|protocol=STREAMABLE`, `spring.ai.mcp.server.streamable-http.mcp-endpoint=/mcp`. If the endpoint
  differs, keep `McpLoopbackFilter` paths and `AiApiTest` in step.
- **Q6 MCP Java client in AiApiTest**: `HttpClientStreamableHttpTransport.builder(url).endpoint("/mcp")`,
  `McpClient.sync(t).requestTimeout(..).build()`, `initialize()`, `listTools().tools()`, `Tool.name()`,
  `callTool(new McpSchema.CallToolRequest(name, Map))`, `CallToolResult.isError()/content()`,
  `TextContent.text()`, `closeGracefully()`.
- **Q7 Jackson 3**: `ObjectNode.put(String, String|boolean)`, `mapper.treeToValue`, record
  deserialization with `JsonNode` / `Map<String,Object>` components (AgentLoop.Step).
- **Q8 Default profile**: the MCP starter is on the classpath of every profile; `spring.ai.mcp.server
  .enabled=false` must keep it fully off (DefaultProfileWiringTest checks no `io.modelcontextprotocol`
  bean). If other Spring AI auto-configurations still create beans, record which and exclude them.
- **Q9 trivy**: new jars (spring-ai-client-chat, MCP SDK, json-schema-validator). Record CRITICALs; do not
  weaken the gate.

### T. P25 decisions

- **T1 No external LLM**: cassette (recorded by hand, deterministic) or mcp-host (the user's own assistant
  outside the app reasons and submits). ADR 0013.
- **T2 Cassette key leaves context out** (retrieved policies, tool results, roster scope): those carry
  vector scores and roster ids that differ per machine and run. They are still scanned by the guardrails.
  Consequence: one recording answers the same question for any roster id.
- **T3 Profile group** `spring.profiles.group.ai=rag`: ai needs retrieval and the citation corpus.
- **T4 Status codes**: guardrail 422 `ai_guardrail_blocked` (rule code only), mode 409
  `ai_mode_unsupported`, cassette miss 503 `ai_cassette_miss`, bad input 400 `invalid_parameter`.
- **T5 getScoreBreakdown** uses what a stored roster keeps (level totals, FR8 reasons per empty seat).
  Per-constraint totals need Timefold score analysis stored with the plan (follow-up, not P25).
- **T6 Citation precision** is measured over answers that were returned (what a planner sees);
  fabricated-citation cases must additionally be rejected (case expectation).
- **T7 Detectors are phrase lists** (shortcut comments in code): new attacks go into
  `fixtures/ai/eval.json` first.
- **T8 verify_p23 / verify_p24 harmonized**: both scan the default-path S3 tests and ci.yml for
  `LOCALSTACK_AUTH_TOKEN|ROTA_LOCALSTACK_TESTS|localstack/localstack`.
- **T9 ROADMAP**: the proposed "P25 — Scale & performance + release hygiene" becomes **P29**.

## P26 — LLM observability, self-hosted Langfuse, eval export (2026-12-11)

### R0. RESOLVED: opencode's verify_p24 "nokey" harmonization (commit 4372845), reviewed 2026-12-11

opencode changed `scripts/verify_p24.ps1` "nokey" in two places. Review by the company Claude sandbox:

1. **Base properties check: confirmed correct.** It removes exactly the line
   `spring.ai.mcp.server.enabled=false` (anchored, whole line) before testing application.properties for
   `rota.knowledge.` / `spring.ai.`. Every other such line still fails; the removed line is itself
   required by verify_p25 "profile". Not weakened. Kept unchanged.
2. **POM pattern: correct in intent, but it dropped the blanket `spring-ai-starter` ban.** The new
   pattern `spring-ai-(starter-model|openai|...|google)` let any non-model starter through (for example a
   vector-store or MCP-client starter, which would auto-configure in the default profile, exactly what
   P24 / ADR 0012 forbid). Tightened, not weakened: both verify_p24 and verify_p25 now use
   `spring-ai-starter-(?!mcp-server-webmvc(?![\w-]))|spring-ai-(openai|anthropic|azure|bedrock|vertex|ollama|mistral|huggingface|deepseek|minimax|zhipu|qianfan|watsonx|google)`:
   exactly one starter is allowed (the MCP server, ADR 0013), every other starter and every named
   provider module still fails; `google` from opencode's version is kept. Current poms contain only
   `spring-ai-starter-mcp-server-webmvc`, so both scripts stay green.

Status: **resolved** (harmonization confirmed; the pattern is now the same in both scripts and at least
as strict as P24's original).

### L. UNVERIFIED (check on the first local run of verify p26)

- **L1 Langfuse 4.97.0 configuration** (llmobs.yml), taken from the Langfuse v3 self-hosting docs:
  `LANGFUSE_INIT_ORG_ID|ORG_NAME|PROJECT_ID|PROJECT_NAME|PROJECT_PUBLIC_KEY|PROJECT_SECRET_KEY|USER_EMAIL|
  USER_NAME|USER_PASSWORD`, `AUTH_DISABLE_SIGNUP`, `NEXTAUTH_URL|SECRET`, `SALT`, `ENCRYPTION_KEY` (64 hex),
  `CLICKHOUSE_MIGRATION_URL|URL|USER|PASSWORD|CLUSTER_ENABLED`, `LANGFUSE_S3_EVENT_UPLOAD_*`,
  `LANGFUSE_S3_MEDIA_UPLOAD_*`, `LANGFUSE_S3_BATCH_EXPORT_ENABLED`, `REDIS_HOST|PORT|AUTH|TLS_ENABLED`,
  `TELEMETRY_ENABLED`. If 4.x renamed one, fix llmobs.yml only. Also: does init accept a secret key
  without the `sk-lf-` prefix (placeholder `change-me-langfuse-secret`)? If not, put an `sk-lf-...` value
  in .env (never in tracked files).
- **L2 Bucket init**: the pgsty/silo image has `/bin/sh` and `mc` (`mc alias set`, `mc mb --ignore-existing`).
  If not, create bucket `langfuse` once through the MinIO console (127.0.0.1:9001) and record it.
- **L3 Healthchecks**: busybox `wget` inside langfuse / langfuse-worker images; worker `/api/health` on
  3030; web `/api/public/health`. dev-up.ps1 probes web and worker from the host, so only
  `docker compose ps` depends on the in-container checks. ClickHouse `wget` from the official compose.
- **L4 Langfuse public API** (verify_p26, llm-eval-export.ps1): `GET /api/public/traces/{id}` with
  `observations` and `scores`, `GET /api/public/observations?traceId=`, `POST /api/public/scores`
  (`id`, `traceId`, `name`, `value`, `dataType` NUMERIC|BOOLEAN, `comment`), `POST /api/public/ingestion`
  (`trace-create`). verify_p26 also tries `/api/public/v2/scores`.
- **L5 OTLP ingestion**: `POST /api/public/otel/v1/traces` with Basic auth (public:secret), protobuf;
  span attributes `langfuse.trace.name` and `langfuse.observation.type` (agent, generation, tool,
  guardrail) and `gen_ai.request.model` mapped by Langfuse; the OTel trace id becomes the Langfuse trace id.
- **L6 LangSmith OTLP**: endpoint `https://api.smith.langchain.com/otel/v1/traces`, headers `x-api-key`,
  `Langsmith-Project`. Only relevant when someone opts in; never exercised by verify.
- **L7 OpenTelemetry SDK** (bootstrap): `SdkTracerProviderBuilder.setIdGenerator`, `SpanBuilder.setStartTimestamp(Instant)`,
  `Span.end(Instant)`, `OtlpHttpSpanExporter.builder().addHeader(..)`; `opentelemetry-sdk-testing`
  managed by Spring Boot's OpenTelemetry BOM (LlmObsTelemetryTest).
- **L8 Postgres 19 for Langfuse**: Langfuse's Prisma migrations on PostgreSQL 19 (VERSIONS.md pin shared
  with postgres.yml). If they fail, record it; do not pin an unlisted image.
- **L9 Port 3400 / 3030** free on the local machine (3000 web demo, 3001 Grafana, 3010 GraphQL E2E, 3100 Loki).

### M. P26 decisions

- **M1** OpenTelemetry stays out of the `ai` module: `AiTrace` (no text fields at all) + `AiTelemetry`
  port; adapter `LlmObsTelemetry` in bootstrap, component-scanned like ObservabilityConfiguration.
- **M2** Own SdkTracerProvider, not Boot's tracing: only curated spans leave; HTTP spans never do.
- **M3** Trace id = interaction id = `X-Rota-Trace-Id` (new response header on /api/ai/explain and
  /api/ai/propose-rule in every ai profile), so verify and people can find a request in Langfuse.
- **M4** Langfuse endpoint must be loopback (self-hosted only); LangSmith = enabled flag AND key, else off;
  enabled without key fails startup.
- **M5** Telemetry export is best-effort (failure logged, answer unchanged); the audit log stays fail-closed.
  Audit entries now carry `traceId` too.
- **M6** application-llmobs.properties has no secret defaults: keys only from the environment / .env.
  Compose files keep `${VAR:-placeholder}` defaults like minio.yml so other stacks still parse.
- **M7** verify_p26 smoke starts only the stacks that were not already running and stops only those.
- **M8** ROADMAP: proposed "Web image + ingress" renumbered P26 -> P30.

### P26 follow-up (2026-12-11, company Claude sandbox): read-back endpoints + review of the local fixes

- **L4 RESOLVED — Langfuse v4 public API.** Proven live by local Windows (trace
  `b3f67a7971bc53ccde367644207dd984`): Langfuse 4.97.0 runs in events_only mode; the legacy READ
  endpoints `GET /api/public/traces/{id}`, `GET /api/public/observations?traceId=`,
  `GET /api/public/scores?traceId=` and `GET /api/public/v2/scores?traceId=` answer 404. The working reads
  are `GET /api/public/v2/observations?traceId=` (4 observations incl. `rota.ai.guardrail`) and
  `GET /api/public/v3/scores?traceId=` (21 scores incl. `rota.eval.passed`).
  Repo audit (every tracked file, `api/public/`): the only legacy reads were in `scripts/verify_p26.ps1`
  (smoke read-back); replaced by the two v4 reads, legacy calls removed (no fallback to known 404s).
  Assertions unchanged: trace exists (observations stored under exactly that trace id; an item with a
  different traceId is ignored, which is stricter), guardrail span present, eval score
  `rota.eval.passed` attached; bounded polling kept (180 s / 120 s).
  Kept on purpose: `POST /api/public/scores` and `POST /api/public/ingestion` in llm-eval-export.ps1 —
  these are the v4 WRITE endpoints (proven: the 21 scores were stored through POST /api/public/scores);
  `/api/public/otel/v1/traces` (OTLP, proven) and `/api/public/health` (proven, HTTP 200). Docs updated:
  llm-eval-export.ps1 header, verify_p26.ps1 header, ADR 0014 consequences.
  Still unexercised: the `trace-create` ingestion path of llm-eval-export.ps1 (only used without
  -TraceId; verify always passes -TraceId).
- **F1 RESOLVED — VERSIONS row format** (local fix in 9452c87). `(LTS line)` moved from the version cell
  to the artifact cell, so `Get-VersionsValue 'clickhouse/clickhouse-server'` captures the bare tag.
  Confirmed: the row reads `| \`clickhouse/clickhouse-server\` (Docker image, LTS line) | 26.3.62.3 | ...|`
  and the parser regex (artifact cell `[^|]*`, then `([^|\s]+)`) captures `26.3.62.3`. Correct, mechanical.
- **F2 RESOLVED — ClickHouse repin 26.8.61.11 -> 26.3.62.3** (Samet decision). Confirmed consistent:
  llmobs.yml image, VERSIONS.md row and the verify_p26 "pins" check agree. Now documented properly:
  VERSIONS.md P26 c1 (active, evidence) / c2 (history, Code 36 / migration 48 evidence) and ADR 0015.
- **F3 RESOLVED — `sk-lf-` secret-key placeholder** (Langfuse init: "Secret keys must start with
  'sk-lf-'"). Confirmed: `.env.example` and the llmobs.yml default hold `sk-lf-rota-local-change-me`,
  an obvious placeholder (literal "rota-local-change-me", same value in both, not a generated secret);
  application-llmobs.properties still has no default for the key (environment only); the public key
  placeholder `pk-lf-rota-local` is unchanged. Real values belong only in the untracked `.env`.
  Watch: gitleaks runs on the PR; if it flags the placeholder, allowlist exactly that literal (ADR 0006),
  never a pattern.
- **F4 RESOLVED — `Get-EnvFileValues` per-key fallback** (verify_p26). Confirmed: `.env.example` is read
  first and `.env` overlays it, so a `.env` without the newer VECTOR_DB_* / LANGFUSE_* keys no longer
  starves the API process (attempt 3 root cause: empty VECTOR_DB_PASSWORD -> SCRAM error). Refined in this
  pass: an EMPTY value in `.env` no longer overlays a non-empty example value, matching how compose reads
  `${VAR:-default}`, so the API always gets the value the containers started with. Values are never printed.

## P27 — Gateway, ACL, concurrency, perf, chaos (2026-12-11)

Written by the company Claude sandbox without compiling or running anything. Each item is checked on
the first local run of `verify p27`; fix the code (never the assertion or the target) if one is wrong.

### G. UNVERIFIED

- **G1 Gateway Server WebMVC API (2025.1.5 train):** `GatewayRouterFunctions.route(String)`,
  `HandlerFunctions.http()` (no-arg, target taken from `BeforeFilterFunctions.uri(URI)`),
  `RouterFunctions.Builder.route(RequestPredicate, HandlerFunction).filter(...).build()`
  (`gateway/.../GatewayConfiguration.java`, `UpstreamFilter.java`). If `http()` needs the URI, pass
  `apiUri` and drop the `uri(...)` filter.
- **G2 Proxy behavior:** that an upstream 5xx comes back as a `ServerResponse` with that status (so the
  breaker counts it) and a connection refusal throws (mapped to 502 `upstream_unreachable`).
- **G3 Spring Cloud 2025.1.5 with Boot 4.1.2:** declared compatible by start.spring.io; the BOM-managed
  gateway starter version and its transitive Spring Framework must not clash with Boot's.
- **G4 Gatling 3.16.1 / plugin 4.22.4 on JDK 27:** runs the Java DSL simulations from `perf/src/test/java`;
  `stats.json` at `perf/target/gatling/<simulation-lowercase>-<timestamp>/js/stats.json` with
  `stats.percentiles1` (p50), `stats.percentiles3` (p95), `stats.meanNumberOfRequestsPerSecond.total`,
  `stats.numberOfRequests.ko` (`scripts/perf-test.ps1`). Check `percentiles3` is p95 under the default
  `gatling.conf` percentiles (50/75/95/99).
- **G5 Gatling Java DSL names:** `constantUsersPerSec(double).during(Duration)`,
  `global().responseTime().percentile(95.0).lt(int)`, `global().successfulRequests().percent().gte(double)`,
  `Simulation.before()`, `-Dgatling.simulationClass`.
- **G6 Testcontainers 2.0.5 docker client pause:** `getDockerClient().pauseContainerCmd(id).exec()` /
  `unpauseContainerCmd` (ChaosKafkaDownTest).
- **G7 Postgres outage exceptions:** with Hikari `connectionTimeout` PT2S the stopped database surfaces as
  `CannotCreateTransactionException` (a `TransactionException`) or a `DataAccessException`; both are
  recorded by `StorageCircuitBreaker`. If another type appears, add it there, not in the test.
- **G8 `ScopedValue.where(...).call(...)`:** generic inference with a lambda that throws checked
  exceptions (`RequestContextFilter`, `SolverPool`, `RosterFanOut`); final API since JDK 25.
- **G9 Redis rate limiter:** `StringRedisTemplate.opsForValue().increment` + `expire` per fixed window.

### D. Decisions (recorded, not questions)

- **D1 Rate limiter fails open** when Redis is down (header `X-RateLimit-Status: degraded`): edge
  availability beats strict limiting for a loopback-only gateway. `verify p27` gw-smoke fails if the
  live smoke sees the degraded header.
- **D2 Profile `resilience`** carries the solver pool, the request-context filter and (with `postgres`)
  the storage breaker decorators, so the default profile and the existing concrete-bean assertions stay
  unchanged (DefaultProfileWiringTest).
- **D3 No retry at the gateway or the storage breaker.** Retry amplification is the product of attempts
  per layer: gateway 1 x mesh (ambient, L4, no waypoint) 1 x API 1 = 1 (RetryAmplificationTest).
- **D4 Kafka "killed" = container pause**, because a restarted Testcontainers container gets a new
  mapped port.
- **D5 Perf targets** (p95 ms: solve 6000, repair 6000, read 250) are ceilings recorded in ADR 0017 and
  enforced by verify p27; never raised to pass.

### P27 CI round 1 (PR run 48791874963, 2026-12-11)

- **F1 RESOLVED (code):** ChaosPostgresDownTest failed to load the context: bean name
  `requestContextFilter` collides with Boot's `WebMvcAutoConfiguration` bean of the same name. The
  `ResilienceConfiguration` bean method is now `correlationIdFilter()`. No assertion changed.
- **F2 OPEN:** Sonar gate `rota-ci` ERROR, `software_quality_reliability_rating` = 3 (C) with 0 open
  BUG-type issues, so the cause is an issue with a reliability impact of another type (code smell).
  `scripts/sonar-scan.ps1` now prints every open issue with a reliability/security impact (rule, impact,
  file:line) so the next CI run names it. The gate is not changed.
- **G10 UNVERIFIED:** `/api/issues/search` parameter `impactSoftwareQualities` on SonarQube 26.11
  (the listing is wrapped in try/catch; a rejection only prints a warning).
- **F2 RESOLVED (code):** the reliability issue was `java:S8786` (super-linear regex backtracking) in
  `RetryAmplificationTest`: `retries:\s*\n\s*attempts:` (overlapping `\s*` around `\n`). Now
  `retries:[ \t]*\r?\n[ \t]*attempts:[ \t]*(\d+)`; the two `(?s).*X.*` whole-text matches became
  `contains(".retry(")` and `Pattern.find()` of `kind:[ \t]*VirtualService`. Same checks, same strictness.

## P28 — Showcase (company Claude sandbox, 2026-12-14)

Nothing below was compiled, run or rendered. UNVERIFIED items need the local run to confirm.

- **S1 UNVERIFIED:** `gh run download <current run id> --name release-sbom` inside the `github-release` job
  of the same workflow run. Artifacts from upload-artifact v4+ are expected to be downloadable while the
  run is still in progress. No `actions/download-artifact` SHA is recorded in VERSIONS.md, so this avoids
  an unpinned action. If it fails on the first tag: resolve a `actions/download-artifact` SHA into
  VERSIONS.md and use it instead.
- **S2 RESOLVED (local run 2026-12-14):** YES - `gifenc` 1.0.3 loads with `require("gifenc")`
  (CommonJS main) and exports `GIFEncoder`, `quantize`, `applyPalette`; `upng-js` 2.1.0 exports
  `decode` and `toRGBA8`. `scripts/demo-gif/make-gif.cjs` ran unmodified: `5 frames, 1440x900,
  157010 bytes` (see S3). `verify p28` "demo-gif" check passed on the produced file.
- **S3 RESOLVED (local run 2026-12-14):** YES - the GIF fits under 2 MB at full size on the first
  try: `docs/demo/rota-demo.gif` = **157010 bytes** (5 frames, 1440x900, scale 1/1; the halving
  fallback was not needed). The 2 MB limit was not changed.
- **D1 Decision: release permissions.** Creating a GitHub Release needs `contents: write`. It is given to a
  new `github-release` job only; the image job keeps `contents: read`, `packages` + `id-token` write.
  `scripts/verify_p19.ps1` "perms" now checks the two jobs separately (same strictness per job, one new
  scoped grant). Recorded here because it touches a P19 gate.
- **D2 Decision: release SBOMs.** The image job now builds both SBOMs (`sbom-java, sbom-web`, as the ci.yml
  `sbom` job does; adds the pinned setup-node). The cosign attestation still uses the Java SBOM only.
- **D3 Decision: ROADMAP.** The old proposed P28 (supply-chain admission) is renumbered P32. CHANGELOG.md
  moved from proposed P29 into P28.
- **D4 Decision: Mockito and Bean Validation** are listed in STACK.md but unused; COVERAGE.md shows them as
  "not used" with the reason instead of adding token usages.
- **D5 Honest limit added to README:** the fixtures have 3 employees / 14 seats, while the required hook
  speaks of 40 people. The README says so plainly.
- **Q1 (Samet):** CHANGELOG.md dates v1.0.0 as 2026-12-14. Change the date in the same PR as the tag if
  you tag on another day (the release job matches `## [1.0.0]`, not the date).

### P28 addendum: Mockito + Bean Validation (company Claude sandbox, 2026-12-14)

- **M1 UNVERIFIED (JDK 27 + Mockito):** Mockito's inline mock maker attaches its agent at runtime (JDK
  21+ prints a warning) and Byte Buddy must know class-file version 71. Versions come from the Spring Boot
  4.1.2 parent (no new pins). If the tests fail with "Java 27 (71) is not supported" or an agent-attach
  error: mechanical fix in the surefire config of application, saga and bootstrap, either
  `-Dnet.bytebuddy.experimental=true` or `-javaagent:${org.mockito:mockito-core:jar}` (via
  `dependency:properties`). No test change.
- **M2 UNVERIFIED (Spring Framework 7 API):** `HandlerMethodValidationException.getParameterValidationResults()`,
  `ParameterValidationResult.getMethodParameter()` / `getResolvableErrors()`, and that `MessageSourceResolvable.getCodes()`
  ends with the constraint simple name (`NotBlank`, `Size`, `Pattern`, `Min`, `Max`). The rule text is mapped
  from that code, so a wrong assumption only changes the message to "is invalid" (RequestValidationTest
  would show it).
- **M3 UNVERIFIED:** `@MockitoBean SchedulingPort` replaces the default-profile bean `schedulingAdapter`
  (declared type SolverSchedulingAdapter; only profile `obs` injects that concrete type).
- **D6 Decision:** validation checks shape only (blank, length, id characters). The fixture allow-list
  stays in the use cases, so `../fixtures/mini` and `sick` on /solve still answer `unknown_fixture`
  (RosterApiTest, SecurityHardeningTest unchanged) and gRPC/GraphQL keep refusing the same names (ADR 0009).
- **D7 Decision:** the 400 message is `<name>: <rule>` with fixed English rule text keyed by the constraint,
  not the validator's localized message, so Accept-Language cannot change the body and the value is never
  echoed.
- **D8 Decision:** Mockito only where the collaborator is the point (ports of SolveRoster/RepairSickCall,
  the saga's steps and step store, the solver behind the REST boundary). Value objects, fixtures and
  adapters stay real; the fake-based UseCasesTest/EventEmissionTest are kept as they are.
- **N1 (pre-existing, not changed):** `docs/contracts/openapi/rota.yaml` line with
  ``description: One line per employee, `<employeeId>: <why not>`.`` is not strict YAML (": " in a plain
  scalar); PyYAML rejects the file there. Quote it in a later contract fix if a strict parser is added.

### P28 addendum: verify-all tooling (company Claude sandbox, 2026-12-15)

- **V1 UNVERIFIED:** `-Background` uses `Start-Process` (hidden window on Windows, output to
  `target/verify-all.console.log`). If the agent shell kills its whole process tree (Windows job object)
  the detached run may still die with it; then start it from an ordinary PowerShell window. The state is
  written after every phase, so `-Resume` continues from there either way.
- **V2 UNVERIFIED:** PowerShell 7 `ConvertFrom-Json` turns ISO timestamps into `[datetime]`; both scripts
  convert them back to UTC text (`ConvertTo-UtcText`). Check that a resumed run keeps the same
  `provenAt` text.
- **V3 UNVERIFIED:** `[System.IO.File]::Move(src, dst, overwrite)` over a file that `verify-status.ps1` is
  reading; the writer retries 10 x 200 ms on IOException.
- **V4 UNVERIFIED:** the toolchain fingerprint runs `scripts/env.ps1` in a child pwsh and keeps only its
  `java -version` lines (plus `node --version` and the Docker server version). Only its hash is written to
  `docs/verify-all.json`, never the JDK path.
- **D9 Decision: what CACHED means.** Key = SHA-256 over the content of every file matched by the phase's
  manifest globs, plus every repository path its verify script names literally (safety net), plus the
  verify script, plus the global inputs (VERSIONS.md, root pom.xml, scripts/env.ps1, scripts/verify.ps1,
  .github/workflows/**) and the toolchain fingerprint. Generated evidence files (`outputs` in the manifest:
  docs/verify-all.*, docs/perf/results.json, the demo screenshot, docs/eval/*.json, scanner reports) are
  not inputs. Proofs are machine-local (`target/verify-cache.json`); a failure removes the proof for its
  key. External inputs that are not files (Docker images by tag, Maven/npm registries, the embedding model
  download) are covered only through pins in VERSIONS.md (global) and the lockfiles.
- **D10 Decision: never cached:** p18 (Trivy/gitleaks databases), p19 (Sonar/ZAP/scanners/actionlint),
  p20 (live cluster, Argo CD, Helm), p21 (remote chart repository; ADR 0019). They declare no paths.
- **D11 Decision: -Resume** keeps a green record only when it was made on the current HEAD and the same
  working-tree hash (outputs excluded); the label stays as recorded (FRESH or CACHED).
