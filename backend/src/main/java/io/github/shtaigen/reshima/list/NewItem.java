package io.github.shtaigen.reshima.list;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * The values of a new item after validation ({@link ItemInput}): {@code name} stripped, {@code nameNormalized}
 * from {@link ItemName#normalize}, {@code quantity} with scale 2 (as {@code numeric(6,2)} stores it), {@code note}
 * null when empty after stripping.
 */
record NewItem(String name, String nameNormalized, BigDecimal quantity, Unit unit, Category category,
               @Nullable String note) {
}
