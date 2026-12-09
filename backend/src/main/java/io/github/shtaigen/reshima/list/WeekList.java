package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ConflictException;
import io.github.shtaigen.reshima.common.error.InvalidFieldException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Row of {@code week_lists} (V1) and the aggregate root for its items (ADR-004): every item change goes
 * through it, so BR-05 (delta results), BR-06 and BR-12 live here and are plain unit tests. The items are a
 * lazy one-to-many; a change loads the list with the lock of ADR-007 first, so the items are read after the
 * lock.
 */
@Entity
@Table(name = "week_lists")
public class WeekList {

    /** BR-06: of several NEEDED duplicates, the first by {@code created_at, id} (ADR-007). */
    private static final Comparator<Item> FIRST_ADDED =
            Comparator.comparing(Item::getCreatedAt).thenComparing(Item::getId);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false, updatable = false)
    private Long groupId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 8)
    private ListStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "closes_at", nullable = false)
    private Instant closesAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "revision", nullable = false)
    private long revision;

    @OneToMany(mappedBy = "list", cascade = CascadeType.PERSIST)
    private List<Item> items = new ArrayList<>();

    protected WeekList() {
    }

    /** A new ACTIVE list (LS-01); the instants are already truncated to microseconds (ADR-003). */
    public static WeekList active(long groupId, Instant startedAt, Instant closesAt) {
        WeekList list = new WeekList();
        list.groupId = groupId;
        list.status = ListStatus.ACTIVE;
        list.startedAt = startedAt;
        list.closesAt = closesAt;
        return list;
    }

    /**
     * FR-13, ADR-007 add step 2. In this order: the list is not ACTIVE → 409 {@code LIST_ARCHIVED} (BR-12);
     * without {@code onDuplicate}, a NEEDED item with the same normalized name → {@link DuplicateItemException}
     * with the first by {@code created_at, id} (BR-06); otherwise a new NEEDED item and {@code revision + 1}
     * (ADR-008). Nothing changes when a check fails.
     */
    Item addItem(NewItem values, @Nullable OnDuplicate onDuplicate, long callerId, String callerName, Instant now) {
        if (status != ListStatus.ACTIVE) {
            throw new ConflictException(ConflictCode.LIST_ARCHIVED);
        }
        if (onDuplicate == null) {
            findDuplicate(values.nameNormalized()).ifPresent(existing -> {
                throw new DuplicateItemException(existing);
            });
        }
        Item item = new Item(this, values, callerId, callerName, now);
        items.add(item);
        revision++;
        return item;
    }

    /**
     * FR-15 delta, ADR-007 quantity step 2. In this order: the item among this list's items, else 404 (BR-01:
     * also an item of another list or group); the list is not ACTIVE → 409 {@code LIST_ARCHIVED} (BR-12); the
     * result {@code <= 0} or {@code > 9999} → 400 on {@code delta} (BR-05); otherwise the new quantity,
     * {@code updated_at} and {@code revision + 1} (ADR-008). The status and {@code bought_*} stay (a delta on a
     * BOUGHT item keeps it BOUGHT). {@code delta} has scale 2 ({@link ItemInput#validateDelta}), as does the
     * quantity, so the sum is exact with scale 2. Nothing changes when a check fails.
     */
    Item changeQuantity(long itemId, BigDecimal delta, Instant now) {
        Item item = findItem(itemId);
        if (status != ListStatus.ACTIVE) {
            throw new ConflictException(ConflictCode.LIST_ARCHIVED);
        }
        BigDecimal result = item.getQuantity().add(delta);
        if (result.signum() <= 0) {
            throw new InvalidFieldException("delta", ItemInput.RESULT_NOT_POSITIVE);
        }
        if (result.compareTo(ItemInput.QUANTITY_MAX) > 0) {
            throw new InvalidFieldException("delta", ItemInput.RESULT_TOO_LARGE);
        }
        item.changeQuantity(result, now);
        revision++;
        return item;
    }

    /**
     * FR-15 mark bought or undo (IT-02, IT-03), ADR-007 status step 2. In this order: the item among this
     * list's items, else 404; the list is not ACTIVE → 409 {@code LIST_ARCHIVED} (BR-12); the same status →
     * the item unchanged, nothing set, so nothing is written (the first buyer stays); otherwise the new status
     * and {@code revision + 1} (ADR-008). Undo does not apply BR-06.
     */
    Item setStatus(long itemId, ItemStatus target, long callerId, String callerName, Instant now) {
        Item item = findItem(itemId);
        if (status != ListStatus.ACTIVE) {
            throw new ConflictException(ConflictCode.LIST_ARCHIVED);
        }
        if (item.getStatus() == target) {
            return item;
        }
        if (target == ItemStatus.BOUGHT) {
            item.markBought(callerId, callerName, now);
        } else {
            item.markNeeded(now);
        }
        revision++;
        return item;
    }

    /** The item with this id among this list's items (loaded lazily, after the list lock); else 404. */
    private Item findItem(long itemId) {
        for (Item item : items) {
            if (item.getId() != null && item.getId() == itemId) {
                return item;
            }
        }
        throw new NotFoundException();
    }

    private Optional<Item> findDuplicate(String nameNormalized) {
        return items.stream()
                .filter(item -> item.getStatus() == ItemStatus.NEEDED)
                .filter(item -> item.getNameNormalized().equals(nameNormalized))
                .min(FIRST_ADDED);
    }

    Long getId() {
        return id;
    }

    ListStatus getStatus() {
        return status;
    }

    Instant getStartedAt() {
        return startedAt;
    }

    Instant getClosesAt() {
        return closesAt;
    }

    long getRevision() {
        return revision;
    }

    /** The items, loaded on first access (a new statement). */
    List<Item> getItems() {
        return items;
    }
}
