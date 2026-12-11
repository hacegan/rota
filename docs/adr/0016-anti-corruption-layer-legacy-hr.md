# ADR 0016: An anti-corruption layer for the legacy HR roster export

- Status: Proposed (P27, code written, not verified yet)
- Date: 2026-12-11
- Context phase: P27
- Related: ADR 0001/0003 (hexagonal layers, ArchUnit), `acl/` module, `fixtures/legacy/hr-roster.json`,
  `acl/src/test/java/dev/rota/acl/AclContractTest.java`, `AclArchitectureTest.java`.

## Context

Real rostering rarely starts from a clean model. Staff, qualifications and absences usually live in an
HR system with its own vocabulary and its own quirks. Our stand-in is an "HRX 2.3" export
(`fixtures/legacy/hr-roster.json`): `personnelNo` instead of employee id, qualification codes (`BAR`,
`CSH`, `SUP`) instead of skills, `dutySlots` with `needs` / `headcount`, `dd.MM.yyyy` days with `HH:mm`
clock times where `24:00` means end of day and a `to` before `from` crosses midnight, `"40h"` strings for
hours, and absences with reason codes.

If those words and rules leak into the domain, every later change in the HR export ripples through the
solver, the API and the tests. The usual failure mode is quiet: a code like `FRK` is mapped to "some
skill" by a helpful default and rosters are wrong without anyone noticing.

## Decision

1. A separate module `acl` with one public entry point, `LegacyHrRosterTranslator`: legacy JSON (text or
   path) in, domain `SchedulingProblem` out. It depends on `domain` and a JSON parser only.
2. The legacy model (`dev.rota.acl.legacy.LegacyHrRoster`) is visible only inside `acl`. ArchUnit
   (`AclArchitectureTest`) fails the build if any other package touches it or if a public ACL signature
   mentions it; domain and application rules forbid depending on `acl` at all.
3. Every rule is explicit and has a contract test (`AclContractTest`): vocabulary mapping, clock rules
   (`24:00`, midnight crossing, site zone), absences removing availability, hours parsing, required
   fields, supported export versions, and "the translated problem is solvable by the real solver".
4. Unknown is an error, never a guess: an unknown qualification code, an unsupported export version,
   a malformed day or clock, or an absence for an unknown person stops the import with a message naming
   the legacy record (personnelNo / slotRef). Unknown extra fields are ignored (tolerant reader), because
   new columns in an export should not break us, while new meanings should.

## Consequences

- A new HRX version or a new qualification code is a reviewed code change with a test, by design.
- The ACL is not wired into the API yet (no endpoint imports HRX files); it is a proven translation
  boundary that an import endpoint or a batch job can call later without touching the domain.
- The translation is one-way (legacy -> domain). Writing rosters back into the HR system would need its
  own translator and contract tests.

## Alternatives rejected

- **Map the legacy JSON straight into domain records with annotations**: the domain would carry the
  legacy names and parsing rules; exactly the leak this ADR prevents.
- **Lenient defaults for unknown codes**: silent wrong rosters are worse than a failed import.
