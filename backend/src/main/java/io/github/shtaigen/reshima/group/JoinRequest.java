package io.github.shtaigen.reshima.group;

import org.jspecify.annotations.Nullable;

/**
 * {@code POST /api/invites/join} body (ADR-007, FR-07). A code that is not a JSON string fails in Jackson
 * (ADR-005); a missing or null one is rejected by the controller: both are 400 without {@code errors}.
 */
public record JoinRequest(@Nullable String code) {
}
