package io.github.shtaigen.reshima.list;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Row of {@code items} (V1). Part of the {@link WeekList} aggregate (ADR-004): created only by
 * {@link WeekList#addItem} and changed only through {@link WeekList}'s methods, under the list lock
 * (ADR-007). Users are ids, not associations; their names are copied (BR-08). {@code version} is a plain
 * column, never {@code @Version}: only the edit of FR-14 raises it (ADR-008), so a delta or a status change
 * leaves it unchanged. Deleted as an orphan when {@link WeekList#deleteItem} removes it from the list's items.
 */
@Entity
@Table(name = "items")
class Item {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "list_id", nullable = false, updatable = false)
    private WeekList list;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "name_normalized", nullable = false)
    private String nameNormalized;

    @Column(name = "quantity", nullable = false, precision = 6, scale = 2)
    private BigDecimal quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "unit", nullable = false, length = 4)
    private Unit unit;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 10)
    private Category category;

    @Column(name = "note", length = 200)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 6)
    private ItemStatus status;

    @Column(name = "added_by", updatable = false)
    private Long addedBy;

    @Column(name = "added_by_name", nullable = false, length = 100, updatable = false)
    private String addedByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "bought_by")
    private Long boughtBy;

    @Column(name = "bought_by_name", length = 100)
    private String boughtByName;

    @Column(name = "bought_at")
    private Instant boughtAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "version", nullable = false)
    private long version;

    protected Item() {
    }

    /** A new NEEDED item (IT-01): {@code created_at} = {@code updated_at} = now, version 0 (ADR-007). */
    Item(WeekList list, NewItem values, long addedBy, String addedByName, Instant now) {
        this.list = list;
        this.name = values.name();
        this.nameNormalized = values.nameNormalized();
        this.quantity = values.quantity();
        this.unit = values.unit();
        this.category = values.category();
        this.note = values.note();
        this.status = ItemStatus.NEEDED;
        this.addedBy = addedBy;
        this.addedByName = addedByName;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** A delta's result, already checked by {@link WeekList#changeQuantity} (BR-05). Status unchanged. */
    void changeQuantity(BigDecimal quantity, Instant now) {
        this.quantity = quantity;
        this.updatedAt = now;
    }

    /** IT-02: the buyer and the time (ADR-003 checks: {@code bought_at} and the name set with BOUGHT). */
    void markBought(long boughtBy, String boughtByName, Instant now) {
        this.status = ItemStatus.BOUGHT;
        this.boughtBy = boughtBy;
        this.boughtByName = boughtByName;
        this.boughtAt = now;
        this.updatedAt = now;
    }

    /** IT-03: undo clears all three {@code bought_*} fields (ADR-003). */
    void markNeeded(Instant now) {
        this.status = ItemStatus.NEEDED;
        this.boughtBy = null;
        this.boughtByName = null;
        this.boughtAt = null;
        this.updatedAt = now;
    }

    /**
     * FR-14 same-values check (ADR-007): the four editable fields equal the stored ones. The name is compared
     * exactly (already stripped), so a change of case or of niqqud is a change; the note is null for none.
     */
    boolean hasEditableValues(ItemEdit values) {
        return name.equals(values.name())
                && unit == values.unit()
                && category == values.category()
                && Objects.equals(note, values.note());
    }

    /**
     * FR-14 edit, already checked by {@link WeekList#editItem}: the four fields and the normalized name,
     * {@code updated_at} and {@code version + 1} (ADR-008). Quantity, status and {@code bought_*} stay.
     */
    void edit(ItemEdit values, Instant now) {
        this.name = values.name();
        this.nameNormalized = values.nameNormalized();
        this.unit = values.unit();
        this.category = values.category();
        this.note = values.note();
        this.updatedAt = now;
        this.version++;
    }

    Long getId() {
        return id;
    }

    String getName() {
        return name;
    }

    String getNameNormalized() {
        return nameNormalized;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    Unit getUnit() {
        return unit;
    }

    Category getCategory() {
        return category;
    }

    @Nullable String getNote() {
        return note;
    }

    ItemStatus getStatus() {
        return status;
    }

    @Nullable Long getAddedBy() {
        return addedBy;
    }

    String getAddedByName() {
        return addedByName;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    @Nullable Long getBoughtBy() {
        return boughtBy;
    }

    @Nullable String getBoughtByName() {
        return boughtByName;
    }

    @Nullable Instant getBoughtAt() {
        return boughtAt;
    }

    Instant getUpdatedAt() {
        return updatedAt;
    }

    long getVersion() {
        return version;
    }
}
