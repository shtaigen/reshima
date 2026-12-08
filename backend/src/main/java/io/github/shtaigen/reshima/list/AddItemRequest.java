package io.github.shtaigen.reshima.list;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * {@code POST .../lists/{listId}/items} body (ADR-007). A missing or null field takes its default in
 * {@link ListService}; a missing or null name fails BR-04 like a blank one. Enums accept only their constant
 * names, and a string, empty string or boolean for {@code quantity} is 400 (ADR-005).
 */
public record AddItemRequest(@Nullable String name, @Nullable BigDecimal quantity, @Nullable Unit unit,
                             @Nullable Category category, @Nullable String note,
                             @Nullable OnDuplicate onDuplicate) {
}
