package io.github.shtaigen.reshima.list;

import java.time.Instant;

/** The outcome of closing one group (ADR-011); the job logs it. Ids and an instant only, never names (NFR-02). */
sealed interface CloseResult {

    long groupId();

    /** The list was archived and the next one started (LS-02). */
    record Closed(long groupId, long archivedListId, long newListId, Instant newClosesAt) implements CloseResult {
    }

    /** Nothing written. */
    record Skipped(long groupId, Reason reason) implements CloseResult {
    }

    enum Reason {
        /** Step 1 found no group row: the group was deleted meanwhile. */
        NO_GROUP,
        /** Step 2 found no due ACTIVE list: already closed, or not due. */
        NOT_DUE
    }
}
