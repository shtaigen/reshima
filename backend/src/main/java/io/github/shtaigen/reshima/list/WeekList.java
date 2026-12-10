package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ConflictException;
import io.github.shtaigen.reshima.common.error.ForbiddenException;
import io.github.shtaigen.reshima.common.error.InvalidFieldException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.ColumnResult;
import jakarta.persistence.ConstructorResult;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.SqlResultSetMapping;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Row of {@code week_lists} (V1) and the aggregate root for its items (ADR-004): every item change goes
 * through it, so BR-05 (delta results), BR-06, BR-07, BR-12 and BR-14 live here and are plain unit tests.
 * The items are a lazy one-to-many; a change loads the list with the lock of ADR-007 first, so the items are
 * read after the lock.
 *
 * <p>{@code ArchivedListRow}: the typed result mapping of the history's weeks statement (ADR-007 History API,
 * {@link WeekListRepository#findArchivedWeeksForCaller}). Explicit column types, so {@code timestamptz} is read
 * as {@code Instant} and {@code count(*)} as {@code Long}; Spring Data's untyped DTO path does no conversion.
 */
@Entity
@Table(name = "week_lists")
@SqlResultSetMapping(name = "ArchivedListRow", classes = @ConstructorResult(targetClass = ArchivedListRow.class,
        columns = {
                @ColumnResult(name = "id", type = Long.class),
                @ColumnResult(name = "started_at", type = Instant.class),
                @ColumnResult(name = "closes_at", type = Instant.class),
                @ColumnResult(name = "closed_at", type = Instant.class),
                @ColumnResult(name = "not_bought_count", type = Long.class)}))
public class WeekList {

    /**
     * BR-06: of several NEEDED duplicates, the first by {@code created_at, id} (ADR-007). An item created by a copy
     * has no id before the flush; it sorts after the loaded items with the same {@code created_at} (its id, given at
     * the flush, is higher), and among such items {@code min} keeps the first created.
     */
    private static final Comparator<Item> FIRST_ADDED = Comparator.comparing(Item::getCreatedAt)
            .thenComparing(Item::getId, Comparator.nullsLast(Comparator.naturalOrder()));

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

    /**
     * {@code orphanRemoval}: an item removed from this collection ({@link #deleteItem}) is deleted at flush, in
     * the same transaction and under the list lock (Hibernate's orphan delete on {@code PERSIST_ON_FLUSH}).
     */
    @OneToMany(mappedBy = "list", cascade = CascadeType.PERSIST, orphanRemoval = true)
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
     * ADR-011 close step 3 (LS-02): {@code status = ARCHIVED}, {@code closed_at = now}. {@code revision} is not
     * changed and the items stay as they are, NEEDED ones included (BR-11). Called only on the list locked by
     * {@link WeekListRepository#lockDue}, which returns ACTIVE lists only, so a list that is not ACTIVE is a bug.
     */
    void archive(Instant now) {
        if (status != ListStatus.ACTIVE) {
            throw new IllegalStateException("Only an ACTIVE list can be archived");
        }
        status = ListStatus.ARCHIVED;
        closedAt = now;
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
     * FR-19 copy, ADR-007 Copy API step 3, on the locked ACTIVE target. In this order: every id among the source
     * week's items, else 404; this list is not ACTIVE → 409 {@code LIST_ARCHIVED} (BR-12); then each selected item
     * in the source's {@code created_at, id} order: the first NEEDED item of this list by {@code created_at, id} with
     * the same normalized name and the same unit is raised to the sum if the sum is at most 9999 (BR-06, BR-05;
     * {@code updated_at}, {@code version} unchanged); otherwise (none, or the sum above 9999: no further item is
     * tried) a new NEEDED item by the caller (IT-01). Then {@code revision + 1} once (ADR-008). Nothing changes when
     * a check fails. The loop runs over a snapshot of the selected items, never over {@code source.items}: were
     * source and target one instance, adding to the same collection while iterating it would fail.
     */
    CopiedItems copyItems(WeekList source, Set<Long> itemIds, long callerId, String callerName, Instant now) {
        Map<Long, Item> sourceItems = new HashMap<>();
        for (Item item : source.getItems()) {
            sourceItems.put(item.getId(), item);
        }
        List<Item> selected = new ArrayList<>(itemIds.size());
        for (Long itemId : itemIds) {
            Item item = sourceItems.get(itemId);
            if (item == null) {
                throw new NotFoundException();
            }
            selected.add(item);
        }
        if (status != ListStatus.ACTIVE) {
            throw new ConflictException(ConflictCode.LIST_ARCHIVED);
        }
        selected.sort(FIRST_ADDED);

        Set<Item> created = new LinkedHashSet<>();
        Set<Item> increased = new LinkedHashSet<>();
        for (Item copied : selected) {
            String nameNormalized = ItemName.normalize(copied.getName());
            Optional<Item> same = findSameNameAndUnit(nameNormalized, copied.getUnit());
            if (same.isPresent()) {
                Item existing = same.get();
                BigDecimal sum = existing.getQuantity().add(copied.getQuantity());
                if (sum.compareTo(ItemInput.QUANTITY_MAX) <= 0) {
                    existing.changeQuantity(sum, now);
                    if (!created.contains(existing)) {
                        increased.add(existing);
                    }
                    continue;
                }
            }
            Item item = new Item(this, NewItem.copiedFrom(copied), callerId, callerName, now);
            items.add(item);
            created.add(item);
        }
        revision++;
        return new CopiedItems(List.copyOf(created), List.copyOf(increased));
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

    /**
     * FR-14 edit, ADR-007 edit step 3. In this order: the item among this list's items, else 404; neither its
     * author nor an ADMIN → 403 (BR-07); the list is not ACTIVE → 409 {@code LIST_ARCHIVED} (BR-12);
     * {@code version} is not the item's → 409 {@code STALE_VERSION} (BR-14); the same stored values → the item
     * unchanged, nothing set, so nothing is written; otherwise the four fields, {@code version + 1},
     * {@code updated_at} and {@code revision + 1} (ADR-008). BR-06 is not applied. The caller's role is read by
     * the service after the list lock and passed in as {@code callerIsAdmin}.
     */
    Item editItem(long itemId, ItemEdit values, long version, long callerId, boolean callerIsAdmin, Instant now) {
        Item item = findItemFor(itemId, callerId, callerIsAdmin);
        if (status != ListStatus.ACTIVE) {
            throw new ConflictException(ConflictCode.LIST_ARCHIVED);
        }
        if (version != item.getVersion()) {
            throw new ConflictException(ConflictCode.STALE_VERSION);
        }
        if (item.hasEditableValues(values)) {
            return item;
        }
        item.edit(values, now);
        revision++;
        return item;
    }

    /**
     * FR-16 delete (IT-04), ADR-007 delete step 3. In this order: the item among this list's items, else 404;
     * neither its author nor an ADMIN → 403 (BR-07); the list is not ACTIVE → 409 {@code LIST_ARCHIVED}
     * (BR-12); otherwise the item leaves the collection (deleted as an orphan at flush) and
     * {@code revision + 1} (ADR-008). No version (BR-14 covers the edit only).
     */
    void deleteItem(long itemId, long callerId, boolean callerIsAdmin) {
        Item item = findItemFor(itemId, callerId, callerIsAdmin);
        if (status != ListStatus.ACTIVE) {
            throw new ConflictException(ConflictCode.LIST_ARCHIVED);
        }
        items.remove(item);
        revision++;
    }

    /**
     * The item (404 if absent), then BR-07: its author ({@code added_by = caller}) or an ADMIN, else 403. An
     * item whose author was deleted ({@code added_by} null) is an ADMIN's only.
     */
    private Item findItemFor(long itemId, long callerId, boolean callerIsAdmin) {
        Item item = findItem(itemId);
        Long author = item.getAddedBy();
        boolean isAuthor = author != null && author == callerId;
        if (!isAuthor && !callerIsAdmin) {
            throw new ForbiddenException();
        }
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

    /** ADR-007 Copy API (Q1 of the step 1g-3 plan review): the unit is part of the match. */
    private Optional<Item> findSameNameAndUnit(String nameNormalized, Unit unit) {
        return items.stream()
                .filter(item -> item.getStatus() == ItemStatus.NEEDED)
                .filter(item -> item.getNameNormalized().equals(nameNormalized))
                .filter(item -> item.getUnit() == unit)
                .min(FIRST_ADDED);
    }

    Long getId() {
        return id;
    }

    Long getGroupId() {
        return groupId;
    }

    Instant getClosedAt() {
        return closedAt;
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
