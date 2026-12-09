package io.github.shtaigen.reshima.list;

import org.jspecify.annotations.Nullable;

/**
 * {@code PUT .../items/{itemId}} body (ADR-007 edit): a full replacement of the four fields of FR-14, without
 * defaults. A missing or null name fails BR-04 like a blank one; a missing or null note means no note. A missing
 * or null {@code unit}, {@code category} or {@code version} is rejected by the controller (400 without
 * {@code errors}). {@code version} is a wrapper so that a missing value is seen; a float, a string, an empty
 * string or a boolean fails in Jackson (ADR-005). A {@code quantity} is an unknown property and is ignored.
 */
public record EditItemRequest(@Nullable String name, @Nullable Unit unit, @Nullable Category category,
                              @Nullable String note, @Nullable Long version) {
}
