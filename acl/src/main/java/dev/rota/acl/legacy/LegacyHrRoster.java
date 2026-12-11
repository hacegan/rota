package dev.rota.acl.legacy;

import java.util.List;

/**
 * The legacy HR system's roster export ("HRX" format, version 2.3), exactly in ITS vocabulary:
 * personnel numbers, qualification codes, duty slots, absences, "dd.MM.yyyy" days and "HH:mm" clock
 * times (with "24:00" meaning end of day). Only the ACL reads these types (ArchUnit:
 * AclArchitectureTest); nothing in the domain, application or adapters may see them.
 */
public record LegacyHrRoster(ExportHeader exportHeader, Site site, List<Staff> staff, List<DutySlot> dutySlots,
                             List<Absence> absences) {

    public record ExportHeader(String system, String version, String generated) {
    }

    public record Site(String siteCode, String tz) {
    }

    /** One employee. weeklyCap / contractHrs are strings like "40h". */
    public record Staff(String personnelNo, String fullName, List<String> qualifications, String weeklyCap,
                        String contractHrs, List<DayWindow> availableDays) {
    }

    /** A clock window on one day; "to" before "from" crosses midnight, "24:00" is the end of the day. */
    public record DayWindow(String day, String from, String to) {
    }

    /** A shift to staff: needs = qualification code, headcount = people. */
    public record DutySlot(String slotRef, String day, String from, String to, String needs, Integer headcount) {
    }

    /** Time a person is away (SICK, VAC, TRN, ...). Removes availability. */
    public record Absence(String personnelNo, String day, String from, String to, String reasonCode) {
    }
}
