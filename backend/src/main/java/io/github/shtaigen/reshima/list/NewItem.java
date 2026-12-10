package io.github.shtaigen.reshima.list;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * The values of a new item: either after validation ({@link ItemInput}): {@code name} stripped,
 * {@code nameNormalized} from {@link ItemName#normalize}, {@code quantity} with scale 2 (as {@code numeric(6,2)}
 * stores it), {@code note} null when empty after stripping; or copied from a stored item ({@link #copiedFrom}).
 */
record NewItem(String name, String nameNormalized, BigDecimal quantity, Unit unit, Category category,
               @Nullable String note) {

    /**
     * ADR-007 Copy API: name (as stored), quantity, unit, category and note of a stored item. The stored values
     * already satisfy BR-04 and BR-05, so they are not validated again; {@code name_normalized} is computed again
     * (BR-13). Request input never comes here: it goes through {@link ItemInput#validate}.
     */
    static NewItem copiedFrom(Item stored) {
        return new NewItem(stored.getName(), ItemName.normalize(stored.getName()), stored.getQuantity(),
                stored.getUnit(), stored.getCategory(), stored.getNote());
    }
}
