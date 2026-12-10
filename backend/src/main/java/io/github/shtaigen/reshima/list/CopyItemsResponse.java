package io.github.shtaigen.reshima.list;

import java.util.List;

/**
 * The 200 of a copy (ADR-007 Copy API): the items of the active list this copy created and those it raised. Each
 * item appears at most once, in its final state; an item created and then raised by the same copy is only in
 * {@code created}. Both arrays are in processing order (the source week's {@code created_at, id}).
 */
public record CopyItemsResponse(List<ItemResponse> created, List<ItemResponse> increased) {
}
