package io.github.shtaigen.reshima.list;

/**
 * {@code items.category} (V1 {@code ck_items_category}). The constants are in the order of requirements
 * section 5, which is the NFR-05 display order: {@link ItemOrder} sorts by {@link #ordinal()}. Do not reorder.
 */
public enum Category {
    PRODUCE,
    DAIRY_EGGS,
    MEAT_FISH,
    BAKERY,
    DRY_GOODS,
    FROZEN,
    DRINKS,
    HOUSEHOLD,
    HYGIENE,
    OTHER
}
