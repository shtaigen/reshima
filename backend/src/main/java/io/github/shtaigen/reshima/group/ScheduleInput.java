package io.github.shtaigen.reshima.group;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Field checks of the weekly schedule in {@code PUT /api/groups/{groupId}} (ADR-007 "Group settings", BR-10).
 * The time is parsed and formatted only here ({@code HH:mm}); a zone is valid only if it is one of
 * {@link ZoneId#getAvailableZoneIds()}, never because {@link ZoneId#of} accepts it (a fixed offset such as
 * {@code +02:00} has no daylight saving).
 */
final class ScheduleInput {

    /** ADR-007: exactly {@code HH:mm}, {@code 00:00} .. {@code 23:59}; also the OpenAPI {@code pattern}. */
    static final String TIME_PATTERN = "^([01][0-9]|2[0-3]):[0-5][0-9]$";
    static final String TIME_FORMAT = "must be a time in HH:mm format";
    static final String UNKNOWN_ZONE = "must be a known time zone";

    /**
     * Held once: {@code ZoneId.getAvailableZoneIds()} copies the whole set on every call (JDK 21
     * {@code ZoneId.java} L290-292). It changes only if a {@code ZoneRulesProvider} is registered at runtime,
     * and none is.
     */
    static final Set<String> AVAILABLE_ZONES = Set.copyOf(ZoneId.getAvailableZoneIds());

    private static final Pattern TIME = Pattern.compile(TIME_PATTERN);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private ScheduleInput() {
    }

    /**
     * The time with seconds 0, or empty if {@code raw} is null or not exactly {@code HH:mm}. The whole string
     * must match ({@code matches()}, so a trailing line break fails); the digits are ASCII ({@code [0-9]}).
     */
    static Optional<LocalTime> closeTime(@Nullable String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        Matcher matcher = TIME.matcher(raw);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(LocalTime.of(Integer.parseInt(raw, 0, 2, 10), Integer.parseInt(raw, 3, 5, 10)));
    }

    /** Exactly one of the available zone ids, case-sensitive; false for null. */
    static boolean isAvailableZone(@Nullable String raw) {
        return raw != null && AVAILABLE_ZONES.contains(raw);
    }

    /** {@code HH:mm} for responses; never {@code LocalTime.toString()}. */
    static String format(LocalTime time) {
        return HH_MM.format(time);
    }
}
