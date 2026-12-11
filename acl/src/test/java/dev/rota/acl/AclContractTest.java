package dev.rota.acl;

import dev.rota.domain.Employee;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.Shift;
import dev.rota.domain.TimeRange;
import dev.rota.solver.RosterSolver;
import dev.rota.solver.SolveResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P27 contract tests of the anti-corruption layer (ADR 0016): every translation rule of
 * {@link LegacyHrRosterTranslator} against the legacy fixture fixtures/legacy/hr-roster.json and
 * against hand-made broken exports. If the legacy format or a rule changes, a test here must change.
 */
class AclContractTest {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");
    private final LegacyHrRosterTranslator translator = new LegacyHrRosterTranslator();

    @Test
    void fixtureTranslatesIntoTheDomainVocabulary() {
        SchedulingProblem problem = translator.translate(fixture());

        assertEquals(IST, problem.zone());
        Map<String, Employee> staff = problem.employees().stream().collect(Collectors.toMap(Employee::id, Function.identity()));
        assertEquals(Set.of("P-1001", "P-1002", "P-1003", "P-1004"), staff.keySet());
        assertEquals("Deniz Arslan", staff.get("P-1001").name());
        assertEquals(Set.of("barista", "cashier"), staff.get("P-1001").skills(), "BAR/CSH -> barista/cashier");
        assertEquals(Set.of("supervisor", "barista"), staff.get("P-1003").skills(), "SUP -> supervisor");
        assertEquals(30, staff.get("P-1002").maxHoursPerWeek(), "weeklyCap '30h'");
        assertEquals(32, staff.get("P-1003").contractHoursPerWeek(), "contractHrs '32h'");

        Map<String, Shift> shifts = problem.shifts().stream().collect(Collectors.toMap(Shift::id, Function.identity()));
        assertEquals(6, shifts.size());
        assertEquals("barista", shifts.get("D-01").requiredSkill());
        assertEquals(1, shifts.get("D-01").headcount());
        assertEquals(range("2026-11-23T08:00", "2026-11-23T14:00"), shifts.get("D-01").time(), "dd.MM.yyyy + HH:mm in the site zone");
    }

    @Test
    void clockRulesMidnightCrossingAndTwentyFour() {
        Map<String, Shift> shifts = translator.translate(fixture()).shifts().stream()
                .collect(Collectors.toMap(Shift::id, Function.identity()));

        assertEquals(range("2026-11-23T22:00", "2026-11-24T06:00"), shifts.get("D-03").time(), "'to' before 'from' crosses midnight");
        assertEquals(range("2026-11-24T14:00", "2026-11-25T00:00"), shifts.get("D-05").time(), "'24:00' is the next midnight");
    }

    @Test
    void absencesRemoveAvailability() {
        Employee selin = translator.translate(fixture()).employees().stream()
                .filter(e -> e.id().equals("P-1004")).findFirst().orElseThrow();

        assertEquals(1, selin.availability().size(), "the SICK day 24.11 is gone, 23.11 stays");
        assertEquals(range("2026-11-23T07:00", "2026-11-24T00:00"), selin.availability().get(0));
    }

    @Test
    void translatedRosterIsSolvableByTheRealSolver() {
        SolveResult result = new RosterSolver(Duration.ofSeconds(10), Duration.ofSeconds(2)).solve(translator.translate(fixture()));

        assertEquals(0, result.hardScore(), "the translated problem must be feasible");
        assertTrue(result.unassigned().isEmpty(), result.toReport("legacy", IST));
    }

    @Test
    void unknownQualificationIsAnErrorNotAGuess() {
        LegacyTranslationException e = assertThrows(LegacyTranslationException.class,
                () -> translator.translate(fixture().replace("\"needs\": \"SUP\"", "\"needs\": \"FRK\"")));
        assertTrue(e.getMessage().contains("FRK") && e.getMessage().contains("D-03"), e.getMessage());
    }

    @Test
    void malformedValuesNameTheLegacyRecord() {
        assertMessage(fixture().replace("\"day\": \"24.11.2026\", \"from\": \"08:00\", \"to\": \"14:00\", \"needs\": \"BAR\"",
                "\"day\": \"2026-11-24\", \"from\": \"08:00\", \"to\": \"14:00\", \"needs\": \"BAR\""), "D-04");
        assertMessage(fixture().replace("\"weeklyCap\": \"30h\"", "\"weeklyCap\": \"thirty\""), "P-1002");
        assertMessage(fixture().replace("\"from\": \"14:00\", \"to\": \"20:00\"", "\"from\": \"14:00\", \"to\": \"25:00\""), "D-02");
        assertMessage(fixture().replace("\"tz\": \"Europe/Istanbul\"", "\"tz\": \"Istanbul\""), "site.tz");
    }

    @Test
    void missingRequiredFieldsAndUnsupportedVersionsAreRejected() {
        assertMessage(fixture().replace("\"personnelNo\": \"P-1002\", ", ""), "personnelNo");
        assertMessage(fixture().replace("\"version\": \"2.3\"", "\"version\": \"3.0\""), "unsupported HRX export version");
        assertMessage(fixture().replace("\"personnelNo\": \"P-1004\", \"day\"", "\"personnelNo\": \"P-9999\", \"day\""), "P-9999");
        assertMessage("{ not json", "not valid HRX JSON");
    }

    @Test
    void unknownLegacyFieldsAreIgnored() {
        String withExtras = fixture().replace("\"costCentre\": \"4711\"", "\"costCentre\": \"4711\", \"region\": \"EMEA\"");
        assertEquals(4, translator.translate(withExtras).employees().size());
    }

    @Test
    void translationIsDeterministic() {
        assertEquals(translator.translate(fixture()), translator.translate(fixture()));
        assertFalse(translator.translate(fixture()).shifts().isEmpty());
    }

    private void assertMessage(String export, String expected) {
        LegacyTranslationException e = assertThrows(LegacyTranslationException.class, () -> translator.translate(export));
        assertTrue(e.getMessage().contains(expected), "expected '" + expected + "' in: " + e.getMessage());
    }

    private static TimeRange range(String start, String end) {
        return new TimeRange(Instant.from(java.time.LocalDateTime.parse(start).atZone(IST)),
                Instant.from(java.time.LocalDateTime.parse(end).atZone(IST)));
    }

    static String fixture() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("fixtures/legacy/hr-roster.json");
            if (Files.isRegularFile(file)) {
                try {
                    return Files.readString(file);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
        }
        throw new IllegalStateException("fixtures/legacy/hr-roster.json not found");
    }
}
