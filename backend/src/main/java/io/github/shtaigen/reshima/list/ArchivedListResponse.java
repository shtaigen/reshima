package io.github.shtaigen.reshima.list;

import java.time.Instant;
import java.util.List;

/**
 * {@code GET /api/groups/{groupId}/lists/{listId}} (ADR-007 History API, FR-18): one archived week with all its
 * items in NFR-05 order. No {@code revision}: an archived list never changes again (BR-12) and the history has
 * no ETag.
 */
public record ArchivedListResponse(long id, Instant startedAt, Instant closesAt, Instant closedAt,
                                   List<ItemResponse> items) {
}
