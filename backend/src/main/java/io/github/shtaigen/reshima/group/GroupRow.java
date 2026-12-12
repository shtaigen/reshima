package io.github.shtaigen.reshima.group;

import java.time.DayOfWeek;
import java.time.LocalTime;

/**
 * A group as the queries read it (JPQL {@code select new}) or as the service has it, with the caller's role.
 * {@link #toResponse()} is the only mapping to {@link GroupResponse}; it formats the time as {@code HH:mm}.
 */
record GroupRow(long id, String name, Role role, DayOfWeek closeDayOfWeek, LocalTime closeLocalTime,
                String timeZone) {

    static GroupRow of(Group group, Role role) {
        return new GroupRow(group.getId(), group.getName(), role, group.getCloseDayOfWeek(),
                group.getCloseLocalTime(), group.getTimeZone());
    }

    GroupResponse toResponse() {
        return new GroupResponse(id, name, role, closeDayOfWeek, ScheduleInput.format(closeLocalTime), timeZone);
    }
}
