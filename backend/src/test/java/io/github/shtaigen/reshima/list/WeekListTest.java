package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ConflictException;
import io.github.shtaigen.reshima.common.error.InvalidFieldException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@link WeekList#addItem}, {@link WeekList#changeQuantity} and {@link WeekList#setStatus} as plain unit
 * tests (ADR-004): BR-12, BR-06, BR-05 results, IT-02/IT-03 and the revision (ADR-008).
 */
class WeekListTest {

    static final Instant T0 = Instant.parse("2026-12-08T10:00:00Z");
    static final long CALLER = 7;

    static WeekList activeList() {
        return WeekList.active(1, T0.minusSeconds(3600), T0.plusSeconds(86400));
    }

    static NewItem values(String name) {
        return new NewItem(name, ItemName.normalize(name), new BigDecimal("1.00"), Unit.PCS, Category.OTHER, null);
    }

    /** Adds an item and gives it an id, as the database would. */
    static Item added(WeekList list, String name, long id, Instant at) {
        Item item = list.addItem(values(name), OnDuplicate.ADD_SEPARATE, CALLER, "Mom", at);
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    static void archive(WeekList list) {
        ReflectionTestUtils.setField(list, "status", ListStatus.ARCHIVED);
        ReflectionTestUtils.setField(list, "closedAt", T0);
    }

    @Test
    void fr13_newItem_neededWithAuthorTimesAndVersion0_revisionPlusOne() {
        WeekList list = activeList();

        Item item = list.addItem(values("  Milk "), null, CALLER, "Mom", T0);

        assertThat(item.getStatus()).isEqualTo(ItemStatus.NEEDED);
        assertThat(item.getAddedBy()).isEqualTo(CALLER);
        assertThat(item.getAddedByName()).isEqualTo("Mom");
        assertThat(item.getCreatedAt()).isEqualTo(T0);
        assertThat(item.getUpdatedAt()).isEqualTo(T0);
        assertThat(item.getVersion()).isZero();
        assertThat(item.getBoughtBy()).isNull();
        assertThat(item.getBoughtByName()).isNull();
        assertThat(item.getBoughtAt()).isNull();
        assertThat(list.getItems()).containsExactly(item);
        assertThat(list.getRevision()).isEqualTo(1);
    }

    /** BR-12 before BR-06: an archived list with a duplicate is LIST_ARCHIVED, and nothing changes. */
    @Test
    void br12_archivedList_listArchived_beforeTheDuplicateCheck() {
        WeekList list = activeList();
        added(list, "milk", 1, T0);
        archive(list);
        long revision = list.getRevision();

        assertThatThrownBy(() -> list.addItem(values("milk"), null, CALLER, "Mom", T0))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.code()).isEqualTo(ConflictCode.LIST_ARCHIVED));
        assertThatThrownBy(() -> list.addItem(values("bread"), OnDuplicate.ADD_SEPARATE, CALLER, "Mom", T0))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.code()).isEqualTo(ConflictCode.LIST_ARCHIVED));
        assertThat(list.getItems()).hasSize(1);
        assertThat(list.getRevision()).isEqualTo(revision);
    }

    /** BR-06: several NEEDED duplicates, the first by created_at, then id (equal created_at). */
    @Test
    void br06_neededDuplicate_duplicateWithTheFirstByCreatedAtThenId() {
        WeekList list = activeList();
        added(list, "Milk", 30, T0.plusSeconds(2));
        Item firstById = added(list, "MILK", 10, T0.plusSeconds(1));
        added(list, "milk", 20, T0.plusSeconds(1));
        long revision = list.getRevision();

        assertThatThrownBy(() -> list.addItem(values(" milk "), null, CALLER, "Mom", T0.plusSeconds(5)))
                .isInstanceOfSatisfying(DuplicateItemException.class,
                        e -> assertThat(e.existing()).isSameAs(firstById));
        assertThat(list.getItems()).hasSize(3);
        assertThat(list.getRevision()).isEqualTo(revision);
    }

    @Test
    void br06_boughtItemWithTheSameName_isNotADuplicate_added() {
        WeekList list = activeList();
        Item bought = added(list, "milk", 1, T0);
        ReflectionTestUtils.setField(bought, "status", ItemStatus.BOUGHT);

        Item item = list.addItem(values("milk"), null, CALLER, "Mom", T0.plusSeconds(1));

        assertThat(list.getItems()).containsExactly(bought, item);
        assertThat(list.getRevision()).isEqualTo(2);
    }

    @Test
    void br06_addSeparate_withADuplicate_added() {
        WeekList list = activeList();
        added(list, "milk", 1, T0);

        Item item = list.addItem(values("milk"), OnDuplicate.ADD_SEPARATE, CALLER, "Mom", T0.plusSeconds(1));

        assertThat(list.getItems()).hasSize(2).contains(item);
        assertThat(list.getRevision()).isEqualTo(2);
    }

    @Test
    void br06_addSeparate_withoutADuplicate_added() {
        WeekList list = activeList();

        Item item = list.addItem(values("milk"), OnDuplicate.ADD_SEPARATE, CALLER, "Mom", T0);

        assertThat(list.getItems()).containsExactly(item);
        assertThat(list.getRevision()).isEqualTo(1);
    }

    // --- quantity delta and status (step 1e-2) ---

    static final Instant T1 = T0.plusSeconds(60);
    static final long BUYER = 9;

    static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    static void assertConflict(Runnable change, ConflictCode code) {
        assertThatThrownBy(change::run).isInstanceOfSatisfying(ConflictException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    static void assertInvalidDelta(Runnable change, String message) {
        assertThatThrownBy(change::run).isInstanceOfSatisfying(InvalidFieldException.class, e -> {
            assertThat(e.field()).isEqualTo("delta");
            assertThat(e.fixedMessage()).isEqualTo(message);
        });
    }

    /** Every field of the item and the list's revision, for "nothing changed". */
    static List<Object> snapshot(WeekList list, Item item) {
        return Arrays.asList(item.getQuantity(), item.getStatus(), item.getBoughtBy(), item.getBoughtByName(),
                item.getBoughtAt(), item.getUpdatedAt(), item.getVersion(), list.getRevision());
    }

    @Test
    void br09_delta_newQuantityUpdatedAtRevisionPlusOne_versionUnchanged() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);

        Item changed = list.changeQuantity(1, dec("0.25"), T1);

        assertThat(changed).isSameAs(item);
        assertThat(item.getQuantity()).isEqualTo(dec("1.25"));
        assertThat(item.getUpdatedAt()).isEqualTo(T1);
        assertThat(item.getCreatedAt()).isEqualTo(T0);
        assertThat(item.getVersion()).isZero();
        assertThat(item.getStatus()).isEqualTo(ItemStatus.NEEDED);
        assertThat(list.getRevision()).isEqualTo(2);
    }

    /** BR-05: the result must stay in (0, 9999]; the boundaries are valid, nothing changes when it fails. */
    @Test
    void br05_deltaResultOutOfRange_400OnDelta_nothingChanged_boundariesValid() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        List<Object> before = snapshot(list, item);

        assertInvalidDelta(() -> list.changeQuantity(1, dec("-1.00"), T1), ItemInput.RESULT_NOT_POSITIVE);
        assertInvalidDelta(() -> list.changeQuantity(1, dec("-2.00"), T1), ItemInput.RESULT_NOT_POSITIVE);
        assertInvalidDelta(() -> list.changeQuantity(1, dec("9998.01"), T1), ItemInput.RESULT_TOO_LARGE);
        assertThat(snapshot(list, item)).isEqualTo(before);

        list.changeQuantity(1, dec("-0.99"), T1);
        assertThat(item.getQuantity()).isEqualTo(dec("0.01"));
        list.changeQuantity(1, dec("9998.99"), T1);
        assertThat(item.getQuantity()).isEqualTo(dec("9999.00"));
    }

    @Test
    void br01_missingItem_notFound_nothingChanged() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        List<Object> before = snapshot(list, item);

        assertThatThrownBy(() -> list.changeQuantity(2, dec("1.00"), T1)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> list.setStatus(2, ItemStatus.BOUGHT, BUYER, "Dad", T1))
                .isInstanceOf(NotFoundException.class);
        assertThat(snapshot(list, item)).isEqualTo(before);
    }

    /** ADR-007 order: the item first, then BR-12, before the result check and before the same-status case. */
    @Test
    void br12_archived_listArchived_afterTheItem_beforeResultCheckAndSameStatus() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        archive(list);
        List<Object> before = snapshot(list, item);

        assertThatThrownBy(() -> list.changeQuantity(2, dec("1.00"), T1)).isInstanceOf(NotFoundException.class);
        assertConflict(() -> list.changeQuantity(1, dec("1.00"), T1), ConflictCode.LIST_ARCHIVED);
        assertConflict(() -> list.changeQuantity(1, dec("-5.00"), T1), ConflictCode.LIST_ARCHIVED);
        assertConflict(() -> list.setStatus(1, ItemStatus.BOUGHT, BUYER, "Dad", T1), ConflictCode.LIST_ARCHIVED);
        assertConflict(() -> list.setStatus(1, ItemStatus.NEEDED, BUYER, "Dad", T1), ConflictCode.LIST_ARCHIVED);
        assertThat(snapshot(list, item)).isEqualTo(before);
    }

    @Test
    void it02_bought_setsBuyerNameAndTime_revisionPlusOne() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);

        list.setStatus(1, ItemStatus.BOUGHT, BUYER, "Dad", T1);

        assertThat(item.getStatus()).isEqualTo(ItemStatus.BOUGHT);
        assertThat(item.getBoughtBy()).isEqualTo(BUYER);
        assertThat(item.getBoughtByName()).isEqualTo("Dad");
        assertThat(item.getBoughtAt()).isEqualTo(T1);
        assertThat(item.getUpdatedAt()).isEqualTo(T1);
        assertThat(item.getVersion()).isZero();
        assertThat(list.getRevision()).isEqualTo(2);
    }

    @Test
    void it03_needed_clearsTheThreeFields_revisionPlusOne() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        list.setStatus(1, ItemStatus.BOUGHT, BUYER, "Dad", T1);

        list.setStatus(1, ItemStatus.NEEDED, CALLER, "Mom", T1.plusSeconds(60));

        assertThat(item.getStatus()).isEqualTo(ItemStatus.NEEDED);
        assertThat(item.getBoughtBy()).isNull();
        assertThat(item.getBoughtByName()).isNull();
        assertThat(item.getBoughtAt()).isNull();
        assertThat(item.getUpdatedAt()).isEqualTo(T1.plusSeconds(60));
        assertThat(list.getRevision()).isEqualTo(3);
    }

    /** ADR-008: the same status again changes nothing, the first buyer stays (also another caller, later). */
    @Test
    void adr008_sameStatus_nothingChanged_firstBuyerStays() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        List<Object> needed = snapshot(list, item);

        assertThat(list.setStatus(1, ItemStatus.NEEDED, BUYER, "Dad", T1)).isSameAs(item);
        assertThat(snapshot(list, item)).isEqualTo(needed);

        list.setStatus(1, ItemStatus.BOUGHT, BUYER, "Dad", T1);
        List<Object> bought = snapshot(list, item);
        list.setStatus(1, ItemStatus.BOUGHT, CALLER, "Mom", T1.plusSeconds(60));
        assertThat(snapshot(list, item)).isEqualTo(bought);
        assertThat(item.getBoughtByName()).isEqualTo("Dad");
    }

    /** ADR-007 (user decision): a delta on a BOUGHT item keeps the status and the bought fields. */
    @Test
    void fr15_deltaOnBoughtItem_staysBought_boughtFieldsKept() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        list.setStatus(1, ItemStatus.BOUGHT, BUYER, "Dad", T1);

        list.changeQuantity(1, dec("1.00"), T1.plusSeconds(60));

        assertThat(item.getQuantity()).isEqualTo(dec("2.00"));
        assertThat(item.getStatus()).isEqualTo(ItemStatus.BOUGHT);
        assertThat(item.getBoughtBy()).isEqualTo(BUYER);
        assertThat(item.getBoughtByName()).isEqualTo("Dad");
        assertThat(item.getBoughtAt()).isEqualTo(T1);
        assertThat(item.getUpdatedAt()).isEqualTo(T1.plusSeconds(60));
        assertThat(list.getRevision()).isEqualTo(3);
    }

    /** The same name without a choice and no NEEDED match: the cause of the 409 removed → added. */
    @Test
    void br06_differentName_noChoice_added() {
        WeekList list = activeList();
        added(list, "milk", 1, T0);

        list.addItem(values("bread"), null, CALLER, "Mom", T0.plusSeconds(1));

        assertThat(list.getItems()).hasSize(2);
        assertThat(list.getRevision()).isEqualTo(2);
    }

    /** ADR-011 close step 3, LS-02, BR-11: ARCHIVED with {@code closed_at}; revision and items unchanged. */
    @Test
    void ls02_archive_statusAndClosedAt_revisionAndItemsUnchanged_br11() {
        WeekList list = activeList();
        Item milk = added(list, "milk", 1, T0);
        Item bread = added(list, "bread", 2, T0);
        list.setStatus(2, ItemStatus.BOUGHT, CALLER, "Mom", T0.plusSeconds(1));
        long revision = list.getRevision();
        Instant now = T0.plusSeconds(60);

        list.archive(now);

        assertThat(list.getStatus()).isEqualTo(ListStatus.ARCHIVED);
        assertThat(list.getClosedAt()).isEqualTo(now);
        assertThat(list.getRevision()).isEqualTo(revision);
        assertThat(list.getItems()).containsExactly(milk, bread);
        assertThat(milk.getStatus()).isEqualTo(ItemStatus.NEEDED);
        assertThat(bread.getStatus()).isEqualTo(ItemStatus.BOUGHT);
    }

    /** ADR-011 close step 3: only an ACTIVE list is archived; the close's step 2 guarantees it. */
    @Test
    void adr011_archiveAnArchivedList_illegalState_nothingChanged() {
        WeekList list = activeList();
        archive(list);

        assertThatThrownBy(() -> list.archive(T0.plusSeconds(60))).isInstanceOf(IllegalStateException.class);
        assertThat(list.getClosedAt()).isEqualTo(T0);
    }
}
