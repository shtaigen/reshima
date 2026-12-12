package io.github.shtaigen.reshima.group;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.DayOfWeek;

/**
 * A group with the caller's role in it and its weekly schedule (ADR-007 "Group settings": the one shape of
 * create, list, get, join and the settings {@code PUT}). Built only by {@link GroupRow#toResponse()}.
 */
public record GroupResponse(
        long id,
        String name,
        Role role,
        DayOfWeek closeDayOfWeek,
        @Schema(pattern = ScheduleInput.TIME_PATTERN, example = "22:00") String closeLocalTime,
        @Schema(example = "Asia/Jerusalem") String timeZone) {
}
