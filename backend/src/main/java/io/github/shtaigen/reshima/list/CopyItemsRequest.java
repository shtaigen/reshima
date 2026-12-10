package io.github.shtaigen.reshima.list;

import org.jspecify.annotations.Nullable;

/**
 * {@code POST .../lists/{listId}/copy} body (ADR-007 Copy API). A missing or null {@code sourceListId} or
 * {@code itemIds} is rejected by the controller (400 without {@code errors}). {@code itemIds} is a {@code long[]},
 * not a {@code List<Long>}: Jackson 3 fails a null element for a primitive array
 * ({@code FAIL_ON_NULL_FOR_PRIMITIVES}, on by default), while a list would hold a Java null. A float, a string, a
 * boolean, a non-array or an overflowing number fails in Jackson too (ADR-005): all 400 without {@code errors}.
 */
public record CopyItemsRequest(@Nullable Long sourceListId, long @Nullable [] itemIds) {
}
