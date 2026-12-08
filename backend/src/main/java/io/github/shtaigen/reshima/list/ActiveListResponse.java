package io.github.shtaigen.reshima.list;

import java.time.Instant;
import java.util.List;

/** {@code GET /api/groups/{groupId}/lists/active} (ADR-007): the list and its items in NFR-05 order. */
public record ActiveListResponse(long id, Instant startedAt, Instant closesAt, long revision,
                                 List<ItemResponse> items) {
}
