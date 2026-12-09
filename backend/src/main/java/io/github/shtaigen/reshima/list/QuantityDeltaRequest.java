package io.github.shtaigen.reshima.list;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * {@code POST .../items/{itemId}/quantity} body (ADR-007). {@code delta} is a JSON number; a string, an empty
 * string or a boolean fails in Jackson (ADR-005); a missing or null one is rejected by the controller: both
 * are 400 without {@code errors}.
 */
public record QuantityDeltaRequest(@Nullable BigDecimal delta) {
}
