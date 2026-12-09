package io.github.shtaigen.reshima.common.error;

/**
 * Stable 409 reasons, sent as the extension member {@code code} (ADR-005). The client shows a text in the
 * user's language by this code (NFR-07). A code is not an id.
 */
public enum ConflictCode {
    /** BR-03: a group must keep at least one ADMIN. */
    LAST_ADMIN,
    /** BR-06: a NEEDED item with the same normalized name; the 409 carries it in {@code duplicate}. */
    DUPLICATE,
    /** BR-12: the list is ARCHIVED and read-only. Checked before {@link #DUPLICATE}. */
    LIST_ARCHIVED,
    /** BR-14: the edit's {@code version} is not the item's current one. Checked after {@link #LIST_ARCHIVED}. */
    STALE_VERSION
}
