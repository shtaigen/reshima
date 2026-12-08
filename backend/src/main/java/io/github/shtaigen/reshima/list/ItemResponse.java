package io.github.shtaigen.reshima.list;

import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * {@code item} of ADR-007: in the active list, in the 201 of an add, and as {@code duplicate} in the 409.
 * {@code quantity} has scale 2, as {@code numeric(6,2)} stores it ({@code 1.00}). User ids are null after the
 * user was deleted; the names stay (BR-08). No emails.
 */
public record ItemResponse(long id, String name, BigDecimal quantity, Unit unit, Category category,
                           @Nullable String note, ItemStatus status, @Nullable Long addedById, String addedByName,
                           Instant createdAt, @Nullable Long boughtById, @Nullable String boughtByName,
                           @Nullable Instant boughtAt, Instant updatedAt, long version) {

    static ItemResponse from(Item item) {
        return new ItemResponse(item.getId(), item.getName(), item.getQuantity(), item.getUnit(),
                item.getCategory(), item.getNote(), item.getStatus(), item.getAddedBy(), item.getAddedByName(),
                item.getCreatedAt(), item.getBoughtBy(), item.getBoughtByName(), item.getBoughtAt(),
                item.getUpdatedAt(), item.getVersion());
    }
}
