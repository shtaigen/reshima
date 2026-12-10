package io.github.shtaigen.reshima.list;

import java.time.Instant;

/**
 * One element of {@code GET /api/groups/{groupId}/lists/archived} (ADR-007 History API, FR-18): an archived week
 * and the number of its items left NEEDED (BR-11).
 */
public record ArchivedListSummary(long id, Instant startedAt, Instant closesAt, Instant closedAt,
                                  long notBoughtCount) {

    static ArchivedListSummary from(ArchivedListRow row) {
        return new ArchivedListSummary(row.id(), row.startedAt(), row.closesAt(), row.closedAt(),
                row.notBoughtCount());
    }
}
