package dev.rota.acl;

import dev.rota.acl.legacy.LegacyHrRoster;
import dev.rota.domain.Employee;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.Shift;
import dev.rota.domain.TimeRange;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Anti-corruption layer (P27, ADR 0016): the legacy HR roster export (HRX 2.3) in, a domain
 * {@link SchedulingProblem} out. Every translation rule is explicit here and covered by AclContractTest:
 * <ul>
 *   <li>personnelNo -> employee id, fullName -> name;</li>
 *   <li>qualification codes -> skills by {@link #SKILLS} (an unknown code is an error, never guessed);</li>
 *   <li>"40h" weeklyCap / contractHrs -> whole hours;</li>
 *   <li>"dd.MM.yyyy" + "HH:mm" in the site's IANA zone -> instants; "24:00" = next midnight; a "to"
 *       at or before "from" crosses midnight;</li>
 *   <li>availableDays -> availability windows, minus every absence (any reasonCode);</li>
 *   <li>dutySlots -> shifts (slotRef -> id, needs -> required skill, headcount >= 1).</li>
 * </ul>
 * Unknown legacy fields are ignored (tolerant reader); missing required fields are errors. The legacy
 * types never leave this class: the public API speaks only JSON text, a path, and domain types.
 */
public final class LegacyHrRosterTranslator {

    /** Supported export versions. A new HRX version needs a reviewed translation, not a silent pass. */
    public static final Set<String> SUPPORTED_VERSIONS = Set.of("2.3");

    /** Legacy qualification code -> domain skill. */
    public static final Map<String, String> SKILLS = Map.of(
            "BAR", "barista",
            "CSH", "cashier",
            "SUP", "supervisor");

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.uuuu");
    private static final Pattern CLOCK = Pattern.compile("([01]\\d|2[0-4]):([0-5]\\d)");
    private static final Pattern HOURS = Pattern.compile("(\\d{1,3})h");

    private final JsonMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    public SchedulingProblem translate(Path export) {
        try {
            return translate(Files.readString(export, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read legacy export " + export, e);
        }
    }

    public SchedulingProblem translate(String exportJson) {
        LegacyHrRoster legacy;
        try {
            legacy = mapper.readValue(exportJson, LegacyHrRoster.class);
        } catch (JacksonException e) {
            throw new LegacyTranslationException("legacy export is not valid HRX JSON: " + e.getOriginalMessage(), e);
        }
        return translate(legacy);
    }

    private SchedulingProblem translate(LegacyHrRoster legacy) {
        if (legacy == null || legacy.exportHeader() == null || !SUPPORTED_VERSIONS.contains(legacy.exportHeader().version())) {
            throw new LegacyTranslationException("unsupported HRX export version "
                    + (legacy == null || legacy.exportHeader() == null ? "(missing)" : legacy.exportHeader().version())
                    + "; supported: " + SUPPORTED_VERSIONS);
        }
        ZoneId zone = zone(legacy.site());
        List<LegacyHrRoster.Absence> absences = legacy.absences() == null ? List.of() : legacy.absences();

        List<Employee> employees = new ArrayList<>();
        Set<String> personnelNos = new LinkedHashSet<>();
        for (LegacyHrRoster.Staff staff : required(legacy.staff(), "staff")) {
            String id = required(staff.personnelNo(), "staff.personnelNo");
            if (!personnelNos.add(id)) {
                throw new LegacyTranslationException("duplicate personnelNo " + id);
            }
            Employee employee = new Employee(id, required(staff.fullName(), "fullName of " + id),
                    skills(staff.qualifications(), "personnelNo " + id),
                    hours(staff.weeklyCap(), "weeklyCap of " + id), hours(staff.contractHrs(), "contractHrs of " + id),
                    windows(staff.availableDays(), zone, "availableDays of " + id));
            for (LegacyHrRoster.Absence absence : absences) {
                if (id.equals(absence.personnelNo())) {
                    employee = employee.withoutAvailability(range(absence.day(), absence.from(), absence.to(), zone,
                            "absence of " + id + " on " + absence.day()));
                }
            }
            employees.add(employee);
        }
        for (LegacyHrRoster.Absence absence : absences) {
            if (!personnelNos.contains(absence.personnelNo())) {
                throw new LegacyTranslationException("absence for unknown personnelNo " + absence.personnelNo());
            }
        }

        List<Shift> shifts = new ArrayList<>();
        for (LegacyHrRoster.DutySlot slot : required(legacy.dutySlots(), "dutySlots")) {
            String ref = required(slot.slotRef(), "dutySlots.slotRef");
            String skill = skill(required(slot.needs(), "needs of " + ref), "slotRef " + ref);
            int headcount = slot.headcount() == null ? 1 : slot.headcount();
            if (headcount < 1) {
                throw new LegacyTranslationException("headcount of " + ref + " must be >= 1, was " + headcount);
            }
            shifts.add(new Shift(ref, range(slot.day(), slot.from(), slot.to(), zone, "slotRef " + ref), skill, headcount));
        }
        try {
            return new SchedulingProblem(zone, employees, shifts);
        } catch (IllegalArgumentException e) {
            throw new LegacyTranslationException("translated roster is not a valid problem: " + e.getMessage(), e);
        }
    }

    private static ZoneId zone(LegacyHrRoster.Site site) {
        String tz = required(site == null ? null : site.tz(), "site.tz");
        try {
            return ZoneId.of(tz);
        } catch (DateTimeException e) {
            throw new LegacyTranslationException("site.tz '" + tz + "' is not an IANA zone id", e);
        }
    }

    private static Set<String> skills(List<String> codes, String where) {
        Set<String> skills = new LinkedHashSet<>();
        for (String code : required(codes, "qualifications of " + where)) {
            skills.add(skill(code, where));
        }
        return skills;
    }

    private static String skill(String code, String where) {
        String skill = SKILLS.get(code);
        if (skill == null) {
            throw new LegacyTranslationException("unknown qualification code '" + code + "' (" + where + "); known: "
                    + SKILLS.keySet());
        }
        return skill;
    }

    private static int hours(String value, String where) {
        Matcher m = HOURS.matcher(required(value, where));
        if (!m.matches()) {
            throw new LegacyTranslationException(where + " must look like '40h', was '" + value + "'");
        }
        return Integer.parseInt(m.group(1));
    }

    private static List<TimeRange> windows(List<LegacyHrRoster.DayWindow> days, ZoneId zone, String where) {
        List<TimeRange> windows = new ArrayList<>();
        for (LegacyHrRoster.DayWindow day : days == null ? List.<LegacyHrRoster.DayWindow>of() : days) {
            windows.add(range(day.day(), day.from(), day.to(), zone, where + " " + day.day()));
        }
        return windows;
    }

    /** Legacy day + clock window -> instants in the site zone; "24:00" = next midnight; to <= from crosses midnight. */
    static TimeRange range(String day, String from, String to, ZoneId zone, String where) {
        LocalDate date;
        try {
            date = LocalDate.parse(required(day, "day of " + where), DAY);
        } catch (DateTimeException e) {
            throw new LegacyTranslationException("day of " + where + " must be dd.MM.yyyy, was '" + day + "'", e);
        }
        int start = minutes(from, "from of " + where);
        int end = minutes(to, "to of " + where);
        if (start == 24 * 60) {
            throw new LegacyTranslationException("from of " + where + " cannot be 24:00");
        }
        ZonedDateTime startAt = date.atStartOfDay(zone).plusMinutes(start);
        LocalDate endDate = end <= start ? date.plusDays(1) : date;
        ZonedDateTime endAt = end == 24 * 60 ? date.plusDays(1).atStartOfDay(zone)
                : ZonedDateTime.of(endDate, LocalTime.of(end / 60, end % 60), zone);
        return new TimeRange(startAt.toInstant(), endAt.toInstant());
    }

    private static int minutes(String clock, String where) {
        Matcher m = CLOCK.matcher(required(clock, where));
        if (!m.matches() || (m.group(1).equals("24") && !m.group(2).equals("00"))) {
            throw new LegacyTranslationException(where + " must be HH:mm (00:00..24:00), was '" + clock + "'");
        }
        return Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
    }

    private static <T> T required(T value, String what) {
        if (value == null || (value instanceof String s && s.isBlank())) {
            throw new LegacyTranslationException("missing required legacy field: " + what);
        }
        return value;
    }
}
