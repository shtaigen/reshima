package io.github.shtaigen.reshima.list;

/**
 * The ETag of the active list (ADR-010): weak, {@code W/"<listId>-<revision>"}, both decimal. The only place it
 * is built. The list id is part of it because the next week's list starts again at revision 0 (LS-02).
 */
record ListETag(long listId, long revision) {

    static ListETag of(WeekList list) {
        return new ListETag(list.getId(), list.getRevision());
    }

    /** The opaque tag without quotes and without {@code W/}: what weak comparison compares (RFC 9110 §8.8.3.2). */
    String opaqueTag() {
        return listId + "-" + revision;
    }

    /** The value of the {@code ETag} response header. */
    String headerValue() {
        return "W/\"" + opaqueTag() + "\"";
    }
}
