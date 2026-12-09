package io.github.shtaigen.reshima.list;

import org.jspecify.annotations.Nullable;

/**
 * The four fields of an FR-14 edit after validation ({@link ItemInput#validateEdit}): {@code name} stripped,
 * {@code nameNormalized} from {@link ItemName#normalize} (BR-13), {@code note} null when empty after stripping.
 * No quantity: it changes only by deltas (ADR-008).
 */
record ItemEdit(String name, String nameNormalized, Unit unit, Category category, @Nullable String note) {
}
