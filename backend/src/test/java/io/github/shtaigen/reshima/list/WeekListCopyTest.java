package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeekListTest.CALLER;
import static io.github.shtaigen.reshima.list.WeekListTest.T0;
import static io.github.shtaigen.reshima.list.WeekListTest.activeList;
import static io.github.shtaigen.reshima.list.WeekListTest.archive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ConflictException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@link WeekList#copyItems} as plain unit tests (ADR-004, ADR-007 Copy API): the order of checks (404 item before
 * 409 {@code LIST_ARCHIVED}), the duplicate rule of FR-19 (BR-06 with the unit, BR-05, BR-13), items created by the
 * same copy (no id yet), the response sets and one {@code revision + 1} (ADR-008).
 */
class WeekListCopyTest {

    static final Instant NOW = T0.plusSeconds(3600);
    static final long COPIER = 8;

    /** A stored item of {@code list} with an id, as the database would hold it. */
    static Item stored(WeekList list, String name, String quantity, Unit unit, long id, Instant at) {
        NewItem values = new NewItem(name, ItemName.normalize(name), new BigDecimal(quantity), unit,
                Category.DAIRY_EGGS, "note of " + name);
        Item item = list.addItem(values, OnDuplicate.ADD_SEPARATE, CALLER, "Mom", at);
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    static WeekList archivedWeek() {
        WeekList week = activeList();
        return week;
    }

    static void bought(Item item) {
        ReflectionTestUtils.setField(item, "status", ItemStatus.BOUGHT);
        ReflectionTestUtils.setField(item, "boughtBy", CALLER);
        ReflectionTestUtils.setField(item, "boughtByName", "Mom");
        ReflectionTestUtils.setField(item, "boughtAt", T0);
    }

    static List<Object> state(WeekList list) {
        List<Object> state = new ArrayList<>();
        state.add(list.getRevision());
        for (Item item : list.getItems()) {
            state.add(Arrays.asList(item.getId(), item.getQuantity(), item.getUpdatedAt(), item.getVersion(),
                    item.getStatus()));
        }
        return state;
    }

    // --- order of checks ---

    @Test
    void br01_unknownItemId_notFound_beforeListArchived_nothingChanged() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        stored(target, "Milk", "1.00", Unit.PCS, 10, T0);
        archive(target);
        List<Object> before = state(target);

        assertThatThrownBy(() -> target.copyItems(source, Set.of(1L, 99L), COPIER, "Dad", NOW))
                .isInstanceOf(NotFoundException.class);
        assertThat(state(target)).isEqualTo(before);
    }

    @Test
    void br12_archivedTarget_validIds_listArchived_nothingChanged() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        stored(target, "Milk", "1.00", Unit.PCS, 10, T0);
        archive(target);
        List<Object> before = state(target);

        assertThatThrownBy(() -> target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.code()).isEqualTo(ConflictCode.LIST_ARCHIVED));
        assertThat(state(target)).isEqualTo(before);
    }

    /** An item of the target is not an item of the source (the lookup is over the source's items). */
    @Test
    void br01_itemOfTheTarget_notFound() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        stored(target, "Bread", "1.00", Unit.PCS, 10, T0);

        assertThatThrownBy(() -> target.copyItems(source, Set.of(10L), COPIER, "Dad", NOW))
                .isInstanceOf(NotFoundException.class);
        assertThat(target.getItems()).hasSize(1);
    }

    // --- copied values (IT-01) ---

    @Test
    void it01_newItem_copiedValues_neededByCaller_revisionPlusOneOnce() {
        WeekList source = archivedWeek();
        Item milk = stored(source, "  Milk", "2.50", Unit.L, 1, T0);
        Item bread = stored(source, "Bread", "1.00", Unit.PCS, 2, T0.plusSeconds(1));
        bought(bread);
        archive(source);
        WeekList target = activeList();
        long revision = target.getRevision();

        CopiedItems copied = target.copyItems(source, Set.of(1L, 2L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).isEmpty();
        assertThat(copied.created()).hasSize(2);
        Item first = copied.created().getFirst();
        assertThat(first.getName()).isEqualTo("  Milk");
        assertThat(first.getNameNormalized()).isEqualTo("milk");
        assertThat(first.getQuantity()).isEqualByComparingTo("2.50");
        assertThat(first.getUnit()).isEqualTo(Unit.L);
        assertThat(first.getCategory()).isEqualTo(Category.DAIRY_EGGS);
        assertThat(first.getNote()).isEqualTo("note of   Milk");
        assertThat(first.getStatus()).isEqualTo(ItemStatus.NEEDED);
        assertThat(first.getAddedBy()).isEqualTo(COPIER);
        assertThat(first.getAddedByName()).isEqualTo("Dad");
        assertThat(first.getCreatedAt()).isEqualTo(NOW);
        assertThat(first.getUpdatedAt()).isEqualTo(NOW);
        assertThat(first.getVersion()).isZero();
        Item second = copied.created().get(1);
        assertThat(second.getStatus()).isEqualTo(ItemStatus.NEEDED);
        assertThat(second.getBoughtBy()).isNull();
        assertThat(second.getBoughtByName()).isNull();
        assertThat(second.getBoughtAt()).isNull();
        assertThat(target.getItems()).containsExactly(first, second);
        assertThat(target.getRevision()).isEqualTo(revision + 1);
        assertThat(milk.getStatus()).isEqualTo(ItemStatus.NEEDED);
        assertThat(bread.getStatus()).isEqualTo(ItemStatus.BOUGHT);
        assertThat(source.getItems()).containsExactly(milk, bread);
    }

    @Test
    void fr19_processingOrder_sourceCreatedAtThenId() {
        WeekList source = archivedWeek();
        stored(source, "Cheese", "1.00", Unit.PCS, 1, T0.plusSeconds(5));
        stored(source, "Bread", "1.00", Unit.PCS, 3, T0);
        stored(source, "Apples", "1.00", Unit.PCS, 2, T0);
        archive(source);
        WeekList target = activeList();

        CopiedItems copied = target.copyItems(source, Set.of(3L, 1L, 2L), COPIER, "Dad", NOW);

        assertThat(copied.created()).extracting(Item::getName).containsExactly("Apples", "Bread", "Cheese");
    }

    // --- duplicate rule (BR-06, BR-05, BR-13; Q1 of the step 1g-3 plan review) ---

    @Test
    void br06_sameNameSameUnit_raised_updatedAtNow_versionUnchanged() {
        WeekList source = archivedWeek();
        stored(source, "MILK ", "1.50", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        Item milk = stored(target, "milk", "2.00", Unit.PCS, 10, T0);
        ReflectionTestUtils.setField(milk, "version", 3L);

        CopiedItems copied = target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW);

        assertThat(copied.created()).isEmpty();
        assertThat(copied.increased()).containsExactly(milk);
        assertThat(milk.getQuantity()).isEqualByComparingTo("3.50");
        assertThat(milk.getQuantity().scale()).isEqualTo(2);
        assertThat(milk.getUpdatedAt()).isEqualTo(NOW);
        assertThat(milk.getVersion()).isEqualTo(3);
        assertThat(target.getItems()).hasSize(1);
    }

    @Test
    void br06_anotherUnit_newItem() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.KG, 1, T0);
        archive(source);
        WeekList target = activeList();
        Item milk = stored(target, "Milk", "1.00", Unit.PCS, 10, T0);

        CopiedItems copied = target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).isEmpty();
        assertThat(copied.created()).hasSize(1);
        assertThat(milk.getQuantity()).isEqualByComparingTo("1.00");
    }

    /** Q1: an earlier item of the name in another unit does not hide a later one in the same unit. */
    @Test
    void br06_earlierItemInAnotherUnit_doesNotHide_laterSameUnitRaised() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        Item litres = stored(target, "Milk", "1.00", Unit.L, 10, T0);
        Item pieces = stored(target, "Milk", "1.00", Unit.PCS, 11, T0.plusSeconds(1));

        CopiedItems copied = target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).containsExactly(pieces);
        assertThat(pieces.getQuantity()).isEqualByComparingTo("2.00");
        assertThat(litres.getQuantity()).isEqualByComparingTo("1.00");
        assertThat(copied.created()).isEmpty();
    }

    @Test
    void br06_severalSameUnitDuplicates_firstByCreatedAtThenId_raised() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        Item later = stored(target, "Milk", "1.00", Unit.PCS, 10, T0.plusSeconds(2));
        Item secondById = stored(target, "milk", "1.00", Unit.PCS, 12, T0.plusSeconds(1));
        Item firstById = stored(target, "MILK", "1.00", Unit.PCS, 11, T0.plusSeconds(1));

        CopiedItems copied = target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).containsExactly(firstById);
        assertThat(firstById.getQuantity()).isEqualByComparingTo("2.00");
        assertThat(secondById.getQuantity()).isEqualByComparingTo("1.00");
        assertThat(later.getQuantity()).isEqualByComparingTo("1.00");
    }

    @Test
    void br06_boughtItem_notADuplicate_newItem() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        Item bought = stored(target, "Milk", "1.00", Unit.PCS, 10, T0);
        bought(bought);

        CopiedItems copied = target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW);

        assertThat(copied.created()).hasSize(1);
        assertThat(bought.getQuantity()).isEqualByComparingTo("1.00");
    }

    @Test
    void br05_sumExactly9999_raised() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "0.01", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        Item milk = stored(target, "Milk", "9998.99", Unit.PCS, 10, T0);

        CopiedItems copied = target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).containsExactly(milk);
        assertThat(milk.getQuantity()).isEqualByComparingTo("9999.00");
    }

    /** Above 9999 with the first same-unit item: a new item; a later item that would fit is not tried. */
    @Test
    void br05_sumAbove9999_newItem_noFurtherCandidate() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        archive(source);
        WeekList target = activeList();
        Item full = stored(target, "Milk", "9999.00", Unit.PCS, 10, T0);
        Item small = stored(target, "Milk", "1.00", Unit.PCS, 11, T0.plusSeconds(1));

        CopiedItems copied = target.copyItems(source, Set.of(1L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).isEmpty();
        assertThat(copied.created()).hasSize(1);
        assertThat(copied.created().getFirst().getQuantity()).isEqualByComparingTo("1.00");
        assertThat(full.getQuantity()).isEqualByComparingTo("9999.00");
        assertThat(small.getQuantity()).isEqualByComparingTo("1.00");
    }

    // --- duplicates inside the selection (items without ids) ---

    /** The second "milk" raises the copy of the first, which has no id yet; the item is only in created. */
    @Test
    void fr19_duplicatesInSelection_sameUnit_oneCreated_finalQuantity() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        stored(source, "milk", "2.00", Unit.PCS, 2, T0);
        stored(source, "MILK", "3.00", Unit.PCS, 3, T0.plusSeconds(1));
        archive(source);
        WeekList target = activeList();
        Item existingAtNow = stored(target, "Bread", "1.00", Unit.PCS, 10, NOW);

        CopiedItems copied = target.copyItems(source, Set.of(1L, 2L, 3L), COPIER, "Dad", NOW);

        assertThat(copied.created()).hasSize(1);
        assertThat(copied.increased()).isEmpty();
        Item milk = copied.created().getFirst();
        assertThat(milk.getName()).isEqualTo("Milk");
        assertThat(milk.getQuantity()).isEqualByComparingTo("6.00");
        assertThat(target.getItems()).containsExactly(existingAtNow, milk);
    }

    /** Two new items of the same name and unit (via the 9999 rule): the first created is raised later. */
    @Test
    void fr19_twoNewItemsWithoutIds_firstCreatedIsTheCandidate() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "5000.00", Unit.PCS, 1, T0);
        stored(source, "Milk", "5000.00", Unit.PCS, 2, T0.plusSeconds(1));
        stored(source, "Milk", "1.00", Unit.PCS, 3, T0.plusSeconds(2));
        archive(source);
        WeekList target = activeList();

        CopiedItems copied = target.copyItems(source, Set.of(1L, 2L, 3L), COPIER, "Dad", NOW);

        assertThat(copied.created()).extracting(Item::getQuantity)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("5001.00"), new BigDecimal("5000.00"));
        assertThat(copied.increased()).isEmpty();
    }

    @Test
    void fr19_duplicatesInSelection_anotherUnit_twoItems() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        stored(source, "Milk", "1.00", Unit.L, 2, T0.plusSeconds(1));
        archive(source);
        WeekList target = activeList();

        CopiedItems copied = target.copyItems(source, Set.of(1L, 2L), COPIER, "Dad", NOW);

        assertThat(copied.created()).extracting(Item::getUnit).containsExactly(Unit.PCS, Unit.L);
    }

    @Test
    void fr19_activeItemRaisedTwice_onceInIncreased_finalQuantity() {
        WeekList source = archivedWeek();
        stored(source, "Milk", "1.00", Unit.PCS, 1, T0);
        stored(source, "Bread", "1.00", Unit.PCS, 2, T0.plusSeconds(1));
        stored(source, "milk", "2.00", Unit.PCS, 3, T0.plusSeconds(2));
        archive(source);
        WeekList target = activeList();
        Item milk = stored(target, "Milk", "1.00", Unit.PCS, 10, T0);
        long revision = target.getRevision();

        CopiedItems copied = target.copyItems(source, Set.of(1L, 2L, 3L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).containsExactly(milk);
        assertThat(milk.getQuantity()).isEqualByComparingTo("4.00");
        assertThat(copied.created()).extracting(Item::getName).containsExactly("Bread");
        assertThat(target.getRevision()).isEqualTo(revision + 1);
    }

    /**
     * The same instance as source and target (only reachable if the source statement returned the target's row,
     * the mutation of ADR-007): the snapshot keeps the loop off the collection it adds to, so there is no
     * {@code ConcurrentModificationException}; each item raises itself.
     */
    @Test
    void sameInstance_noConcurrentModification_eachItemRaisesItself() {
        WeekList list = activeList();
        Item milk = stored(list, "Milk", "1.00", Unit.PCS, 1, T0);
        Item bread = stored(list, "Bread", "1.00", Unit.KG, 2, T0.plusSeconds(1));

        CopiedItems copied = list.copyItems(list, Set.of(1L, 2L), COPIER, "Dad", NOW);

        assertThat(copied.increased()).containsExactly(milk, bread);
        assertThat(milk.getQuantity()).isEqualByComparingTo("2.00");
        assertThat(list.getItems()).hasSize(2);
    }
}
