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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The active list, item add, quantity delta and status (ADR-007; FR-12, FR-13, FR-15; BR-01, BR-04..BR-07,
 * BR-09, BR-12, BR-13). Every item change goes through {@link WeekList} under the list lock. Item names,
 * notes, deltas and statuses are never logged and never put into an exception (NFR-02).
 */
@Service
public class ListService {

    /** ADR-007 defaults for a missing or null field. The only place they are defined (ADR-003). */
    static final BigDecimal DEFAULT_QUANTITY = BigDecimal.ONE;
    static final Unit DEFAULT_UNIT = Unit.PCS;
    static final Category DEFAULT_CATEGORY = Category.OTHER;

    private final WeekListRepository weekLists;
    private final Clock clock;

    ListService(WeekListRepository weekLists, Clock clock) {
        this.weekLists = weekLists;
        this.clock = clock;
    }

    /**
     * FR-12: the ACTIVE list joined with the caller's membership (no row → 404, BR-01), then its items in a
     * second statement, so {@code revision} is never newer than the items; ordered by {@link ItemOrder}.
     */
    @Transactional(readOnly = true)
    public ActiveListResponse active(long caller, long groupId) {
        WeekList list = weekLists.findActiveForCaller(groupId, caller).orElseThrow(NotFoundException::new);
        List<ItemResponse> items = list.getItems().stream()
                .sorted(ItemOrder.COMPARATOR)
                .map(ItemResponse::from)
                .toList();
        return new ActiveListResponse(list.getId(), list.getStartedAt(), list.getClosesAt(), list.getRevision(),
                items);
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

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
