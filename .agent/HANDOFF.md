# Handoff — P19 Sonar gate fixes (company Claude sandbox → local Windows)

Date: 2026-12-04. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was compiled, tested, scanned, committed or pushed.

**Where P19 stands.**
- The workflows are in `.github/workflows/` (commit `d82e3a2`). Local `verify p19` and `p08` are
  green.
- The first CI run (47302453555) failed only in `sonar-quality-gate`. Gate `rota-ci` = ERROR, with
  reliability rating 4 (D) and security rating 3 (C).
- This handoff fixes the 5 issues behind those ratings. The gate itself is untouched.

## What changed (5 issues, 3 source files, 2 test files)

| Sonar issue | Fix | Test |
| --- | --- | --- |
| `java:S8696` × 2, BUG, `solver/.../PlanningMapper.java:121`: `==` on `DayOfWeek` | new package-private `isWeekend(DayOfWeek)`, an exhaustive `switch`; `weekendKey` calls it. Same result. | new `PlanningMapperCalendarTest.onlySaturdayAndSundayAreWeekend` (all 7 days + every day of 2026-W48) |
| `java:S2789`, BUG, `persistence/.../PostgresRosterRepository.java:47`: null-check on `Optional` | the transaction returns a nullable `Roster`; `findById` returns `Optional.ofNullable(found)` | existing `PostgresRosterRepositoryTest` (round trips, unknown id, null id) |
| `java:S2077` × 2, VULNERABILITY, `search/.../RosterSearch.java:97,113`: SQL built with `String.formatted` | both queries as constant text blocks; the assignment subquery written out twice; same SQL; the roster id stays the only bind parameter | new `SearchQueryTest.indexQueriesAreConstantWithOnlyTheRosterIdBound` and `writeSideAndBulkShareTheSameAssignmentSubquery` (guards against the copies drifting) |

Hotspots: `sonar-hotspots.json` lists 0 to review, so there was nothing to do.

Not done, on purpose:
- no change to `rota-ci` (thresholds, conditions);
- no rule suppression, no `NOSONAR`, no ignore multicriteria;
- no change to the API contract, solver semantics, fixtures or existing test intent.

**Probable false positive, recorded (QUESTIONS P19 W1).** S8696 on `DayOfWeek`: an enum, for which
`==` is correct (JLS §8.9). It was fixed with equivalent code anyway. If the rule fires on enums
again, write the proposed ADR "Sonar S8696 on enums" before changing the quality profile.

## Local steps

```powershell
git pull --rebase origin main
pwsh -NoProfile -File scripts/test.ps1          # solver, persistence and search tests changed
pwsh -NoProfile -File scripts/sonar-scan.ps1    # expect exit 0: gate rota-ci OK
pwsh -NoProfile -File scripts/verify.ps1 p19
pwsh -NoProfile -File scripts/verify.ps1 p08
```

After `sonar-scan.ps1`, check:
- `docs/security/reports/sonar-quality-gate.json`: `qualityGate: OK`, and both
  `software_quality_*_rating` = 1;
- `docs/security/reports/sonar-issues.json`: `total: 0`.

Then commit and push. The `ci.yml` run on `main` must be 8/8 green. Only then:
1. mark P19 DONE;
2. run `pwsh -NoProfile -File scripts/apply-branch-protection.ps1 -DryRun`, then without `-DryRun`.

## If the gate is still red

1. **New issues in `sonar-issues.json`:** fix them the same way (code, not suppression). Hand them to
   Opus if the fix changes semantics.
2. **`sonar-issues.json` is empty but the ratings are still above 1:** the export misses
   CODE_SMELL-typed issues that carry a reliability or security impact (QUESTIONS W4).
   - Query those issues with `/api/issues/search?componentKeys=rota&impactSoftwareQualities=RELIABILITY,SECURITY`
     (the parameter name is UNVERIFIED for this version).
   - Then hand them over.
3. **S8696 still reported on `PlanningMapper`:** the switch has no `==`, so the rule misreads enums.
   Write the W1 ADR, and ask Samet before touching the quality profile.
4. **Never:** raise thresholds, drop conditions, add NOSONAR or ignore rules.

## Risks

- **None of the changed code has been compiled or run.** That covers the exhaustive `switch` on
  `DayOfWeek` (Java 27, no `default`), the `orElse(null)` inside the transaction, and the
  text-block SQL.
- **The search SQL is now duplicated.** The new test keeps both copies identical; any later edit
  must change both.
- **The export may not list every issue that drives the ratings** (W4).
