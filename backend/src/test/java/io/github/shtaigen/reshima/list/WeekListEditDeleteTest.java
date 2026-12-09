package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeekListTest.CALLER;
import static io.github.shtaigen.reshima.list.WeekListTest.T0;
import static io.github.shtaigen.reshima.list.WeekListTest.activeList;
import static io.github.shtaigen.reshima.list.WeekListTest.added;
import static io.github.shtaigen.reshima.list.WeekListTest.archive;
import static io.github.shtaigen.reshima.list.WeekListTest.assertConflict;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.shtaigen.reshima.common.error.ConflictCode;
import io.github.shtaigen.reshima.common.error.ForbiddenException;
import io.github.shtaigen.reshima.common.error.NotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@link WeekList#editItem} and {@link WeekList#deleteItem} as plain unit tests (ADR-004): BR-07 (author or
 * ADMIN), BR-12, BR-14 (version), the same-values case and the order of checks of ADR-007 edit and delete.
 */
class WeekListEditDeleteTest {

    static final long OTHER = 8;
    static final Instant T1 = T0.plusSeconds(120);

    static ItemEdit edit(String name, Unit unit, Category category, String note) {
        return new ItemEdit(name, ItemName.normalize(name), unit, category, note);
    }

    static final ItemEdit CHANGED = edit("Oat milk", Unit.L, Category.DAIRY_EGGS, "2%");

    /** Every stored field of the item, for "nothing changed". */
    static List<Object> snapshot(Item item) {
        return List.of(String.valueOf(item.getName()), item.getNameNormalized(), item.getQuantity(), item.getUnit(),
                item.getCategory(), String.valueOf(item.getNote()), item.getStatus(),
                String.valueOf(item.getAddedBy()), item.getAddedByName(), item.getCreatedAt(),
                String.valueOf(item.getBoughtBy()), String.valueOf(item.getBoughtByName()),
                String.valueOf(item.getBoughtAt()), item.getUpdatedAt(), item.getVersion());
    }

    static void assertChanged(Item item, ItemEdit values, long version) {
        assertThat(item.getName()).isEqualTo(values.name());
        assertThat(item.getNameNormalized()).isEqualTo(values.nameNormalized());
        assertThat(item.getUnit()).isEqualTo(values.unit());
        assertThat(item.getCategory()).isEqualTo(values.category());
        assertThat(item.getNote()).isEqualTo(values.note());
        assertThat(item.getVersion()).isEqualTo(version);
        assertThat(item.getUpdatedAt()).isEqualTo(T1);
        assertThat(item.getCreatedAt()).isEqualTo(T0);
    }

    // --- edit: who (BR-07) ---

    @Test
    void br07_editByAuthor_changed_versionPlusOne_revisionPlusOne() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        long revision = list.getRevision();

        Item result = list.editItem(1, CHANGED, 0, CALLER, false, T1);

        assertThat(result).isSameAs(item);
        assertChanged(item, CHANGED, 1);
        assertThat(item.getQuantity()).isEqualByComparingTo("1.00");
        assertThat(list.getRevision()).isEqualTo(revision + 1);
    }

    @Test
    void br07_editByAdminNotAuthor_changed() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);

        list.editItem(1, CHANGED, 0, OTHER, true, T1);

        assertChanged(item, CHANGED, 1);
    }

    @Test
    void br07_editByMemberNotAuthor_403_nothingChanged() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        List<Object> before = snapshot(item);
        long revision = list.getRevision();

        assertThatThrownBy(() -> list.editItem(1, CHANGED, 0, OTHER, false, T1))
                .isInstanceOf(ForbiddenException.class);

        assertThat(snapshot(item)).isEqualTo(before);
        assertThat(list.getRevision()).isEqualTo(revision);
    }

    /** FR-03: the author was deleted ({@code added_by} null): a MEMBER → 403, an ADMIN passes. */
    @Test
    void br07_authorDeleted_member403_adminPasses() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        ReflectionTestUtils.setField(item, "addedBy", null);
        List<Object> before = snapshot(item);

        assertThatThrownBy(() -> list.editItem(1, CHANGED, 0, CALLER, false, T1))
                .isInstanceOf(ForbiddenException.class);
        assertThat(snapshot(item)).isEqualTo(before);

        list.editItem(1, CHANGED, 0, CALLER, true, T1);
        assertChanged(item, CHANGED, 1);
    }

    // --- edit: version (BR-14) and the same values ---

    @Test
    void br14_staleVersionLowerAndHigher_409_nothingChanged() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        list.editItem(1, CHANGED, 0, CALLER, false, T1); // version 1
        List<Object> before = snapshot(item);
        long revision = list.getRevision();
        ItemEdit other = edit("Rice milk", Unit.ML, Category.DRINKS, null);

        assertConflict(() -> list.editItem(1, other, 0, CALLER, false, T1.plusSeconds(1)), ConflictCode.STALE_VERSION);
        assertConflict(() -> list.editItem(1, other, 2, CALLER, false, T1.plusSeconds(1)), ConflictCode.STALE_VERSION);

        assertThat(snapshot(item)).isEqualTo(before);
        assertThat(list.getRevision()).isEqualTo(revision);

        list.editItem(1, other, 1, CALLER, false, T1.plusSeconds(1));
        assertThat(item.getVersion()).isEqualTo(2);
    }

    @Test
    void adr008_sameValues_nothingChanged() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        List<Object> before = snapshot(item);
        long revision = list.getRevision();

        Item result = list.editItem(1, edit("milk", Unit.PCS, Category.OTHER, null), 0, CALLER, false, T1);

        assertThat(result).isSameAs(item);
        assertThat(snapshot(item)).isEqualTo(before);
        assertThat(list.getRevision()).isEqualTo(revision);
    }

    /** A change of case only is a change (compared as stored, ADR-007), though the normalized name is equal. */
    @Test
    void adr007_caseOnly_isAChange() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        long revision = list.getRevision();
        ItemEdit upper = edit("Milk", Unit.PCS, Category.OTHER, null);

        list.editItem(1, upper, 0, CALLER, false, T1);

        assertChanged(item, upper, 1);
        assertThat(item.getNameNormalized()).isEqualTo("milk");
        assertThat(list.getRevision()).isEqualTo(revision + 1);
    }

    /** Each one of the four fields alone is a change; a note equal to the stored one is not. */
    @Test
    void adr007_eachFieldAlone_isAChange() {
        for (ItemEdit values : List.of(edit("bread", Unit.PCS, Category.OTHER, null),
                edit("milk", Unit.KG, Category.OTHER, null), edit("milk", Unit.PCS, Category.BAKERY, null),
                edit("milk", Unit.PCS, Category.OTHER, "fresh"))) {
            WeekList list = activeList();
            Item item = added(list, "milk", 1, T0);

            list.editItem(1, values, 0, CALLER, false, T1);

            assertChanged(item, values, 1);
        }
    }

    /** FR-14: a BOUGHT item can be edited; its status, {@code bought_*} and quantity stay. */
    @Test
    void fr14_editOfBoughtItem_keepsStatusBoughtFieldsAndQuantity() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        list.setStatus(1, ItemStatus.BOUGHT, OTHER, "Dad", T0.plusSeconds(60));
        list.changeQuantity(1, new BigDecimal("2.00"), T0.plusSeconds(61));

        list.editItem(1, CHANGED, 0, CALLER, false, T1);

        assertChanged(item, CHANGED, 1);
        assertThat(item.getStatus()).isEqualTo(ItemStatus.BOUGHT);
        assertThat(item.getBoughtBy()).isEqualTo(OTHER);
        assertThat(item.getBoughtByName()).isEqualTo("Dad");
        assertThat(item.getBoughtAt()).isEqualTo(T0.plusSeconds(60));
        assertThat(item.getQuantity()).isEqualByComparingTo("3.00");
    }

    // --- edit: order of checks (ADR-007) ---

    @Test
    void adr007_editOrder_404_then403_thenListArchived_thenStaleVersion() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        archive(list);
        List<Object> before = snapshot(item);
        long revision = list.getRevision();

        // a missing item: 404, also for a MEMBER non-author with a stale version on an archived list
        assertThatThrownBy(() -> list.editItem(2, CHANGED, 5, OTHER, false, T1)).isInstanceOf(NotFoundException.class);
        // a MEMBER non-author on an archived list with a stale version: 403
        assertThatThrownBy(() -> list.editItem(1, CHANGED, 5, OTHER, false, T1)).isInstanceOf(ForbiddenException.class);
        // the author on an archived list with a stale version: LIST_ARCHIVED
        assertConflict(() -> list.editItem(1, CHANGED, 5, CALLER, false, T1), ConflictCode.LIST_ARCHIVED);
        // the same values on an archived list: still LIST_ARCHIVED
        assertConflict(() -> list.editItem(1, edit("milk", Unit.PCS, Category.OTHER, null), 0, CALLER, false, T1),
                ConflictCode.LIST_ARCHIVED);

        assertThat(snapshot(item)).isEqualTo(before);
        assertThat(list.getRevision()).isEqualTo(revision);
    }

    /** On an active list a stale version with the same values is 409, not 200 (version before same values). */
    @Test
    void adr007_staleVersionWithSameValues_409() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        List<Object> before = snapshot(item);

        assertConflict(() -> list.editItem(1, edit("milk", Unit.PCS, Category.OTHER, null), 1, CALLER, false, T1),
                ConflictCode.STALE_VERSION);

        assertThat(snapshot(item)).isEqualTo(before);
    }

    // --- delete (FR-16, IT-04) ---

    @Test
    void it04_deleteByAuthor_removed_revisionPlusOne() {
        WeekList list = activeList();
        added(list, "milk", 1, T0);
        Item bread = added(list, "bread", 2, T0);
        long revision = list.getRevision();

        list.deleteItem(1, CALLER, false);

        assertThat(list.getItems()).containsExactly(bread);
        assertThat(list.getRevision()).isEqualTo(revision + 1);
    }

    @Test
    void br07_deleteByAdminNotAuthor_removed() {
        WeekList list = activeList();
        added(list, "milk", 1, T0);
        long revision = list.getRevision();

        list.deleteItem(1, OTHER, true);

        assertThat(list.getItems()).isEmpty();
        assertThat(list.getRevision()).isEqualTo(revision + 1);
    }

    @Test
    void it04_deleteOfBoughtItem_removed() {
        WeekList list = activeList();
        added(list, "milk", 1, T0);
        list.setStatus(1, ItemStatus.BOUGHT, OTHER, "Dad", T1);

        list.deleteItem(1, CALLER, false);

        assertThat(list.getItems()).isEmpty();
    }

    @Test
    void br07_deleteByMemberNotAuthor_403_stillPresent() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        long revision = list.getRevision();

        assertThatThrownBy(() -> list.deleteItem(1, OTHER, false)).isInstanceOf(ForbiddenException.class);

        assertThat(list.getItems()).containsExactly(item);
        assertThat(list.getRevision()).isEqualTo(revision);
    }

    @Test
    void br07_deleteAuthorDeleted_member403_adminPasses() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        ReflectionTestUtils.setField(item, "addedBy", null);

        assertThatThrownBy(() -> list.deleteItem(1, CALLER, false)).isInstanceOf(ForbiddenException.class);
        assertThat(list.getItems()).containsExactly(item);

        list.deleteItem(1, CALLER, true);
        assertThat(list.getItems()).isEmpty();
    }

    @Test
    void adr007_deleteOrder_404_then403_thenListArchived() {
        WeekList list = activeList();
        Item item = added(list, "milk", 1, T0);
        archive(list);
        long revision = list.getRevision();

        assertThatThrownBy(() -> list.deleteItem(2, OTHER, false)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> list.deleteItem(1, OTHER, false)).isInstanceOf(ForbiddenException.class);
        assertConflict(() -> list.deleteItem(1, CALLER, false), ConflictCode.LIST_ARCHIVED);
        assertConflict(() -> list.deleteItem(1, OTHER, true), ConflictCode.LIST_ARCHIVED);

        assertThat(list.getItems()).containsExactly(item);
        assertThat(list.getRevision()).isEqualTo(revision);
    }
}
