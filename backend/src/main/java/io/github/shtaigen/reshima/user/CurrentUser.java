package io.github.shtaigen.reshima.user;

import org.jspecify.annotations.Nullable;

/**
 * The caller, resolved from the token and provisioned in {@code users} (ADR-006, FR-01). Every
 * endpoint that needs the caller takes it as a parameter; {@link CurrentUserArgumentResolver}
 * supplies it.
 */
public record CurrentUser(long id, @Nullable String email, String displayName) {
}
