package io.github.shtaigen.reshima.user;

import org.jspecify.annotations.Nullable;

/** Body of {@code GET /api/me} (ADR-006). */
record MeResponse(long id, @Nullable String email, String displayName) {
}
