package io.github.shtaigen.reshima.common.error;

/**
 * Stable 409 reasons, sent as the extension member {@code code} (ADR-005). The client shows a text in the
 * user's language by this code (NFR-07). A code is not an id.
 */
public enum ConflictCode {
    /** BR-03: a group must keep at least one ADMIN. */
    LAST_ADMIN
}
