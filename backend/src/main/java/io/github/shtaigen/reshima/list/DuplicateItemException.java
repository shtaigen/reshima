package io.github.shtaigen.reshima.list;

/**
 * BR-06 inside the aggregate: {@link WeekList#addItem} found a NEEDED item with the same normalized name.
 * {@link ListService} turns it into 409 {@code DUPLICATE} with the existing item as a DTO, so the entity never
 * leaves the service layer (ADR-004, ADR-005). No message and no stack trace: nothing from it is logged.
 */
final class DuplicateItemException extends RuntimeException {

    private final transient Item existing;

    DuplicateItemException(Item existing) {
        super(null, null, false, false);
        this.existing = existing;
    }

    Item existing() {
        return existing;
    }
}
