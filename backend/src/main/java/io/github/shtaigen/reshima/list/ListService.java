package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ConflictException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import io.github.shtaigen.reshima.user.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The active list, item add, quantity delta, status, edit and delete, the history and the copy from it (ADR-007;
 * FR-12..FR-16, FR-18, FR-19; BR-01, BR-04..BR-07, BR-09, BR-12..BR-14). Every item change goes through
 * {@link WeekList} under the list lock. Item names, notes, deltas, statuses and versions are never logged and
 * never put into an exception (NFR-02).
 */
@Service
public class ListService {

    /** ADR-007 defaults for a missing or null field. The only place they are defined (ADR-003). */
    static final BigDecimal DEFAULT_QUANTITY = BigDecimal.ONE;
    static final Unit DEFAULT_UNIT = Unit.PCS;
    static final Category DEFAULT_CATEGORY = Category.OTHER;

    /** The stored ADMIN role (V1 {@code ck_memberships_role}); {@code list/} does not import {@code group/}. */
    static final String ADMIN_ROLE = "ADMIN";

    private final WeekListRepository weekLists;
    private final Clock clock;

    ListService(WeekListRepository weekLists, Clock clock) {
        this.weekLists = weekLists;
        this.clock = clock;
    }

    /**
     * FR-12 with ADR-010, one read-only transaction, no lock. Statement 1: the ACTIVE list joined with the
     * caller's membership (no row → 404, BR-01), so membership is decided before the condition. The ETag comes
     * from that row; a match → {@link ActiveListView.NotModified} without touching the items (the lazy collection
     * stays uninitialized). Otherwise statement 2 reads the items, so {@code revision} is never newer than the
     * items; ordered by {@link ItemOrder}; the body and the ETag come from the same row.
     */
    @Transactional(readOnly = true)
    public ActiveListView active(long caller, long groupId, IfNoneMatch condition) {
        WeekList list = weekLists.findActiveForCaller(groupId, caller).orElseThrow(NotFoundException::new);
        ListETag etag = ListETag.of(list);
        if (condition.matches(etag)) {
            return new ActiveListView.NotModified(etag);
        }
        List<ItemResponse> items = list.getItems().stream()
                .sorted(ItemOrder.COMPARATOR)
                .map(ItemResponse::from)
                .toList();
        return new ActiveListView.Modified(etag, new ActiveListResponse(list.getId(), list.getStartedAt(),
                list.getClosesAt(), list.getRevision(), items));
    }

    /**
     * FR-18 list of weeks (ADR-007 History API), one read-only transaction, no lock. Step 1: the caller's role
     * (no row → 404, BR-01), needed because an empty list is a valid answer for a member. Step 2: the ARCHIVED
     * weeks joined with the caller's membership, newest first, each with its NEEDED count (BR-11, NFR-05).
     */
    @Transactional(readOnly = true)
    public List<ArchivedListSummary> archivedWeeks(long caller, long groupId) {
        weekLists.findCallerRole(groupId, caller).orElseThrow(NotFoundException::new);   // step 1
        return weekLists.findArchivedWeeksForCaller(groupId, caller).stream()            // step 2
                .map(ArchivedListSummary::from)
                .toList();
    }

    /**
     * FR-18 one archived week (ADR-007 History API), one read-only transaction, no lock. Step 1: the ARCHIVED
     * list joined with the caller's membership (no row → 404: also the ACTIVE list, BR-01). Step 2: its items,
     * loaded lazily, all statuses, ordered by {@link ItemOrder}.
     */
    @Transactional(readOnly = true)
    public ArchivedListResponse archivedWeek(long caller, long groupId, long listId) {
        WeekList list = weekLists.findArchivedForCaller(listId, groupId, caller)         // step 1
                .orElseThrow(NotFoundException::new);
        List<ItemResponse> items = list.getItems().stream()                               // step 2
                .sorted(ItemOrder.COMPARATOR)
                .map(ItemResponse::from)
                .toList();
        return new ArchivedListResponse(list.getId(), list.getStartedAt(), list.getClosesAt(),
                list.getClosedAt(), items);
    }

    /**
     * FR-13 in one transaction (ADR-007): field validation before any query (400); step 1, the list locked
     * through the caller's membership (404); step 2, {@link WeekList#addItem} (409 {@code LIST_ARCHIVED}, 409
     * {@code DUPLICATE} with the existing item, or the new item and {@code revision + 1}).
     */
    @Transactional
    public ItemResponse addItem(CurrentUser caller, long groupId, long listId, AddItemRequest request) {
        NewItem values = ItemInput.validate(request.name(),
                request.quantity() != null ? request.quantity() : DEFAULT_QUANTITY,
                request.unit() != null ? request.unit() : DEFAULT_UNIT,
                request.category() != null ? request.category() : DEFAULT_CATEGORY,
                request.note());
        WeekList list = weekLists.lockForCaller(listId, groupId, caller.id())      // step 1
                .orElseThrow(NotFoundException::new);
        Item item;
        try {
            item = list.addItem(values, request.onDuplicate(), caller.id(), caller.displayName(), now()); // step 2
        } catch (DuplicateItemException duplicate) {
            throw new ConflictException(ConflictCode.DUPLICATE,
                    Map.of("duplicate", ItemResponse.from(duplicate.existing())));
        }
        weekLists.flush(); // inserts the item (its id) and writes the revision
        return ItemResponse.from(item);
    }

    /**
     * FR-19 copy in one transaction (ADR-007 Copy API): the {@code itemIds} field checks before any query (400);
     * step 1, the target locked through the caller's membership (404); step 2, the source read in a new statement
     * as an ARCHIVED week of the group, without a lock (404: an archived week never changes its copied fields,
     * BR-12); step 3, {@link WeekList#copyItems} (404 item, 409 {@code LIST_ARCHIVED}, or the copy and
     * {@code revision + 1} once); step 4, the flush (the ids of the new items), then the response. Any error
     * writes nothing. Not {@code addItem} in a loop: it raises {@code revision} per item and throws on a duplicate.
     */
    @Transactional
    public CopyItemsResponse copyItems(CurrentUser caller, long groupId, long listId, long sourceListId,
                                       long[] itemIds) {
        Set<Long> ids = ItemInput.validateItemIds(itemIds);
        WeekList target = weekLists.lockForCaller(listId, groupId, caller.id())                  // step 1
                .orElseThrow(NotFoundException::new);
        WeekList source = weekLists.findArchivedForCaller(sourceListId, groupId, caller.id())   // step 2
                .orElseThrow(NotFoundException::new);
        CopiedItems copied = target.copyItems(source, ids, caller.id(), caller.displayName(), now()); // step 3
        weekLists.flush(); // step 4: inserts the new items (their ids), writes the revision and the raised items
        return new CopyItemsResponse(responses(copied.created()), responses(copied.increased()));
    }

    private static List<ItemResponse> responses(List<Item> items) {
        return items.stream().map(ItemResponse::from).toList();
    }

    /**
     * FR-15 quantity delta in one transaction (ADR-007, ADR-008): the {@code delta} field checks before any
     * query (400); step 1, the list locked through the caller's membership (404); step 2,
     * {@link WeekList#changeQuantity} (404 item, 409 {@code LIST_ARCHIVED}, 400 result, or the change and
     * {@code revision + 1}). The lock makes concurrent deltas run one after another (BR-09).
     */
    @Transactional
    public ItemResponse changeQuantity(CurrentUser caller, long groupId, long listId, long itemId,
                                       BigDecimal delta) {
        BigDecimal checked = ItemInput.validateDelta(delta);
        WeekList list = weekLists.lockForCaller(listId, groupId, caller.id())      // step 1
                .orElseThrow(NotFoundException::new);
        return ItemResponse.from(list.changeQuantity(itemId, checked, now()));     // step 2
    }

    /**
     * FR-15 mark bought or undo in one transaction (ADR-007, ADR-008): step 1, the list locked through the
     * caller's membership (404); step 2, {@link WeekList#setStatus} (404 item, 409 {@code LIST_ARCHIVED}, the
     * same status without a write, or the change and {@code revision + 1}).
     */
    @Transactional
    public ItemResponse setStatus(CurrentUser caller, long groupId, long listId, long itemId, ItemStatus status) {
        WeekList list = weekLists.lockForCaller(listId, groupId, caller.id())      // step 1
                .orElseThrow(NotFoundException::new);
        return ItemResponse.from(list.setStatus(itemId, status, caller.id(), caller.displayName(), now())); // step 2
    }

    /**
     * FR-14 edit in one transaction (ADR-007 edit and delete): the {@code name} and {@code note} checks before
     * any query (400); step 1, the list locked through the caller's membership (404); step 2, the caller's role
     * read again (404); step 3, {@link WeekList#editItem} (404 item, 403, 409 {@code LIST_ARCHIVED}, 409
     * {@code STALE_VERSION}, the same values without a write, or the change). {@code unit}, {@code category}
     * and {@code version} are non-null (checked by the controller).
     */
    @Transactional
    public ItemResponse editItem(CurrentUser caller, long groupId, long listId, long itemId, Unit unit,
                                 Category category, long version, EditItemRequest request) {
        ItemEdit values = ItemInput.validateEdit(request.name(), unit, category, request.note());
        WeekList list = weekLists.lockForCaller(listId, groupId, caller.id())      // step 1
                .orElseThrow(NotFoundException::new);
        boolean admin = isAdmin(groupId, caller);                                   // step 2
        Item item = list.editItem(itemId, values, version, caller.id(), admin, now()); // step 3
        weekLists.flush(); // writes the item and the revision
        return ItemResponse.from(item);
    }

    /**
     * FR-16 delete in one transaction (ADR-007 edit and delete): step 1, the list locked through the caller's
     * membership (404); step 2, the caller's role read again (404); step 3, {@link WeekList#deleteItem} (404
     * item, 403, 409 {@code LIST_ARCHIVED}, or the item deleted and {@code revision + 1}).
     */
    @Transactional
    public void deleteItem(CurrentUser caller, long groupId, long listId, long itemId) {
        WeekList list = weekLists.lockForCaller(listId, groupId, caller.id())      // step 1
                .orElseThrow(NotFoundException::new);
        boolean admin = isAdmin(groupId, caller);                                   // step 2
        list.deleteItem(itemId, caller.id(), admin);                                // step 3
        weekLists.flush(); // deletes the orphan and writes the revision
    }

    /**
     * Step 2 of edit and delete: the role in a new statement after the lock, always, also for the author
     * (ADR-007). Never the role of the locking statement or of a read before it. No row → 404.
     */
    private boolean isAdmin(long groupId, CurrentUser caller) {
        String role = weekLists.findCallerRole(groupId, caller.id()).orElseThrow(NotFoundException::new);
        return ADMIN_ROLE.equals(role);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
