package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ConflictException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** {@link WeekList#addItem} as plain unit tests (ADR-004): BR-12, BR-06 and the revision (ADR-008). */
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

    /** The same name without a choice and no NEEDED match: the cause of the 409 removed → added. */
    @Test
    void br06_differentName_noChoice_added() {
        WeekList list = activeList();
        added(list, "milk", 1, T0);

        list.addItem(values("bread"), null, CALLER, "Mom", T0.plusSeconds(1));

        assertThat(list.getItems()).hasSize(2);
        assertThat(list.getRevision()).isEqualTo(2);
    }
}
