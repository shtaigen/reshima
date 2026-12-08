package io.github.shtaigen.reshima.list;

import java.util.Comparator;

/**
 * Item order of the active list (NFR-05, ADR-007): category in the order of requirements section 5
 * ({@link Category} order), then NEEDED before BOUGHT (explicit, because alphabetical order would put BOUGHT
 * first), then {@code created_at}, then {@code id}.
 */
final class ItemOrder {

    static final Comparator<Item> COMPARATOR = Comparator
            .comparing((Item item) -> item.getCategory().ordinal())
            .thenComparing(item -> statusRank(item.getStatus()))
            .thenComparing(Item::getCreatedAt)
            .thenComparing(Item::getId);

    private ItemOrder() {
    }

    private static int statusRank(ItemStatus status) {
        return switch (status) {
            case NEEDED -> 0;
            case BOUGHT -> 1;
        };
    }
}
