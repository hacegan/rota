# Handoff — P28 addendum: Mockito + Bean Validation (company Claude sandbox → local Windows)

Date: 2026-12-14. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox; nothing was
compiled, run or committed. UNVERIFIED items: `.agent/QUESTIONS.md` P28 M1-M3; decisions D6-D8.

## What changed

- **Mockito** (test scope, versions from the Boot parent):
  `application/.../UseCaseInteractionTest.java` (SolveRoster, RepairSickCall with every port mocked: call
  order, exact arguments, no store/event on solver failure, no event on failed save, unknown fixture
  touches nothing); `saga/.../PublishRepairSagaTest.java` (step order, compensation newest first, failed
  compensation -> COMPENSATION_FAILED, infeasible repair writes nothing); `bootstrap/.../RequestValidationTest.java`
  (`@MockitoBean SchedulingPort`: invalid input never reaches the solver, plus a positive control).
- **Bean Validation** (`spring-boot-starter-validation`): `@NotBlank @Size(max = 32)` on every `fixture`,
  `@Pattern` on roster/job/saga ids, `@NotBlank @Size` / `@Min @Max` on knowledge q/k, `@Valid` AI bodies
  with constraints; `ApiExceptionHandler` maps both validation exceptions to one 400
  `{"error":"invalid_parameter","message":"<name>: <rule>"}`. `rota.yaml` declares the limits and a new
  `InvalidParameter` response. The fixture allow-list is unchanged (`unknown_fixture` as before).
- **COVERAGE** rows Mockito and Bean Validation are now `used`, phase P28, `verify p28`; ADR 0018 item 11
  and CHANGELOG updated. **verify_p28** gains `mockito` and `validation` (it now runs one Maven test run).

## Run (local Windows, after the PR is merged)

```powershell
git switch main
git pull --rebase origin main
pwsh -NoProfile -File scripts/verify.ps1 p28 *> .agent/verify_p28.out.txt; $LASTEXITCODE | Out-File .agent/verify_p28.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p06 *> .agent/verify_p06.out.txt; $LASTEXITCODE | Out-File .agent/verify_p06.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p08 *> .agent/verify_p08.out.txt; $LASTEXITCODE | Out-File .agent/verify_p08.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p23 *> .agent/verify_p23.out.txt; $LASTEXITCODE | Out-File .agent/verify_p23.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p15 *> .agent/verify_p15.out.txt; $LASTEXITCODE | Out-File .agent/verify_p15.exit.txt
pwsh -NoProfile -File scripts/verify.ps1 p25 *> .agent/verify_p25.out.txt; $LASTEXITCODE | Out-File .agent/verify_p25.exit.txt
```

Docker must run (p28 actionlint, p15/p23/p25 containers). Ports 8080 and 3000 free for p08/p23. p08 rewrites
the demo frames; do not rebuild the GIF unless asked (the committed one is still valid).

On all exit 0: STATE -> P28 DONE (with these outputs), commit on a branch `chore: local verify P28 [P28]`
and merge through a PR. If p28 fails on `mockito` with a Byte Buddy / agent error, apply the mechanical
fix in QUESTIONS M1 and rerun; never loosen a check or an assertion. Otherwise send the failing out file and
the `*/target/surefire-reports/*.txt` that the FAIL line names.
