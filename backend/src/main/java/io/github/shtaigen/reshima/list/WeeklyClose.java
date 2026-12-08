package io.github.shtaigen.reshima.list;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;

/** The weekly schedule of a group (BR-10, ADR-011). */
public final class WeeklyClose {

    private WeeklyClose() {
    }

    /**
     * The first schedule moment strictly after {@code now}: the next {@code day} at {@code time} local in
     * {@code zone}. A schedule moment equal to {@code now} gives the one a week later. Daylight saving is
     * handled by {@link ZonedDateTime#of}, which resolves a local time in a gap or an overlap by the zone
     * rules.
     */
    public static Instant nextClosesAt(Instant now, DayOfWeek day, LocalTime time, ZoneId zone) {
        LocalDate date = now.atZone(zone).toLocalDate().with(TemporalAdjusters.nextOrSame(day));
        Instant candidate = ZonedDateTime.of(date, time, zone).toInstant();
        if (!candidate.isAfter(now)) {
            candidate = ZonedDateTime.of(date.plusWeeks(1), time, zone).toInstant();
        }
        return candidate;
    }
}
