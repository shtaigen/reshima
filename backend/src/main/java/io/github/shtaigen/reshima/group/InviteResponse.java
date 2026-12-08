package io.github.shtaigen.reshima.group;

import java.time.Instant;

/** An invite as ADMINs see it (ADR-007, FR-06). {@code created_by} is not returned. */
public record InviteResponse(long id, String code, Instant createdAt, Instant expiresAt) {
}
