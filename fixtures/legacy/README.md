# Legacy HR roster export (P27, ADR 0016)

`hr-roster.json` is a synthetic export of an imagined legacy HR system ("HRX" 2.3). It deliberately
speaks a different language than Rota: `personnelNo` instead of employee id, qualification codes
(`BAR`, `CSH`, `SUP`) instead of skills, `dutySlots` with `needs` and `headcount` instead of shifts,
`dd.MM.yyyy` days with `HH:mm` clock times (`24:00` = end of day, `to` before `from` = across midnight),
`weeklyCap` / `contractHrs` as `"40h"` strings, and `absences` with reason codes.

The `acl` module (`LegacyHrRosterTranslator`) is the only code that reads it; `AclContractTest` pins every
translation rule. Names are invented. Extra fields (`costCentre`, `payGrade`) are ignored on purpose
(tolerant reader).
