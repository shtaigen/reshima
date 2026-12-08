package io.github.shtaigen.reshima.group;

import java.time.Instant;

/** A member of a group (ADR-007, FR-08). Never the email: only {@code GET /api/me} shows the caller's own. */
public record MemberResponse(long userId, String displayName, Role role, Instant joinedAt) {
}
