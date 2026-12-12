package io.github.shtaigen.reshima.group;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.DayOfWeek;
import org.jspecify.annotations.Nullable;

/**
 * {@code PUT /api/groups/{groupId}} body (ADR-007 "Group settings"): a full replacement, every field required.
 * An unknown day fails in Jackson; a missing or null day is rejected by the controller: both are 400 without
 * {@code errors}. The other fields are checked by the service ({@link GroupName}, {@link ScheduleInput}).
 */
public record UpdateGroupRequest(
        @Nullable String name,
        @Nullable DayOfWeek closeDayOfWeek,
        @Schema(pattern = ScheduleInput.TIME_PATTERN, example = "22:00") @Nullable String closeLocalTime,
        @Schema(example = "Asia/Jerusalem") @Nullable String timeZone) {
}
