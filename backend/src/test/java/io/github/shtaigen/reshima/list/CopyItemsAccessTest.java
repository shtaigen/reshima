package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.SECOND_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.shtaigen.reshima.group.Role;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The copy's 404s and 409 (ADR-007 Copy API; BR-01, BR-12) and their order: target (404) → source (404) → items
 * (404) → target archived (409 {@code LIST_ARCHIVED}). Every error writes nothing in any list; each case is paired
 * with the request that differs only by its cause.
 */
class CopyItemsAccessTest extends CopyApiTest {

    /** An archived week with Milk and Bread and an empty ACTIVE list. */
    record Fixture(Owner o, long week, long active, long milk, long bread) {
    }

    /** A group created at {@code DEFAULT_NOW}, so its first week is due at {@code FIRST_CLOSE}. */
    Fixture fixture(String name) throws Exception {
        CLOCK.set(DEFAULT_NOW);
        Owner o = owner(name);
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        long active = closeAt(o.group(), FIRST_CLOSE);
        return new Fixture(o, o.list(), active, milk, bread);
    }

    /** Every list of the group with its items, for "nothing written in any list". */
    List<List<Map<String, Object>>> lists(Fixture f) {
        return jdbc.queryForList("select id from week_lists where group_id = ? order by id", Long.class,
                f.o().group()).stream().map(this::snapshot).toList();
    }

    void assertNotFound(MvcResult result) throws Exception {
        assertStatus(result, 404, NOT_FOUND);
    }

    // --- target ---

    @Test
    void br01_nonMember_missingGroup_404_member200() throws Exception {
        Fixture f = fixture("Mom");
        TestUser outsider = newUser("Outsider");
        var before = lists(f);
        String body = copyJson(f.week(), f.milk());

        assertNotFound(copy(outsider, f.o().group(), f.active(), body));
        assertNotFound(copy(f.o().user(), Long.MAX_VALUE, f.active(), body));
        assertThat(lists(f)).isEqualTo(before);

        addMember(f.o().group(), outsider, Role.MEMBER, DEFAULT_NOW);
        assertThat(copy(outsider, f.o().group(), f.active(), body).getResponse().getStatus()).isEqualTo(200);
    }

    /** A target list of another group, for a member of both groups → 404; the right group → 200. */
    @Test
    void br01_targetOfAnotherGroup_memberOfBoth_404() throws Exception {
        Fixture f = fixture("Mom");
        Owner other = owner("Aunt");
        addMember(other.group(), f.o().user(), Role.MEMBER, DEFAULT_NOW);
        var before = lists(f);
        var otherBefore = snapshot(other.list());
        String body = copyJson(f.week(), f.milk());

        assertNotFound(copy(f.o().user(), f.o().group(), other.list(), body));
        assertThat(lists(f)).isEqualTo(before);
        assertThat(snapshot(other.list())).isEqualTo(otherBefore);
        assertThat(copy(f.o().user(), f.o().group(), f.active(), body).getResponse().getStatus()).isEqualTo(200);
    }

    /** BR-12: the target is the week closed meanwhile (a stale id) → 409; the new active id → 200. */
    @Test
    void br12_targetArchived_staleIdAfterClose_409ListArchived() throws Exception {
        Fixture f = fixture("Mom");
        long thirdWeek = closeAt(f.o().group(), SECOND_CLOSE);
        var before = lists(f);

        MvcResult result = copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.milk()));

        assertStatus(result, 409, LIST_ARCHIVED);
        assertThat(lists(f)).isEqualTo(before);
        assertThat(copy(f.o().user(), f.o().group(), thirdWeek, copyJson(f.week(), f.milk()))
                .getResponse().getStatus()).isEqualTo(200);
    }

    // --- source ---

    /** The ACTIVE list as the source → 404 (only ARCHIVED weeks are sources); the archived week → 200. */
    @Test
    void br01_activeListAsSource_404() throws Exception {
        Fixture f = fixture("Mom");
        long eggs = addedItemBy(f.o().user(), f.o().group(), f.active(), "Eggs");
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.active(), eggs)));
        assertThat(lists(f)).isEqualTo(before);
        assertThat(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.milk()))
                .getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void br01_missingSource_404() throws Exception {
        Fixture f = fixture("Mom");
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(Long.MAX_VALUE, f.milk())));
        assertThat(lists(f)).isEqualTo(before);
    }

    /** An archived week of another group, for a member of both groups → 404. */
    @Test
    void br01_sourceOfAnotherGroup_memberOfBoth_404() throws Exception {
        Fixture f = fixture("Mom");
        Fixture other = fixture("Aunt");
        addMember(other.o().group(), f.o().user(), Role.MEMBER, DEFAULT_NOW);
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(other.week(), other.milk())));
        assertThat(lists(f)).isEqualTo(before);
        assertThat(copy(f.o().user(), other.o().group(), other.active(), copyJson(other.week(), other.milk()))
                .getResponse().getStatus()).isEqualTo(200);
    }

    // --- items ---

    /**
     * An item of another week of the same group (here: the ACTIVE list's item, the lookup mutation's target) →
     * 404, nothing written though Milk is valid; without it → 200.
     */
    @Test
    void br01_itemOfAnotherWeekOfTheGroup_404_nothingWritten() throws Exception {
        Fixture f = fixture("Mom");
        long eggs = addedItemBy(f.o().user(), f.o().group(), f.active(), "Eggs");
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.milk(), eggs)));
        assertThat(lists(f)).isEqualTo(before);
        assertThat(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.milk()))
                .getResponse().getStatus()).isEqualTo(200);
    }

    /**
     * Only an item of the ACTIVE list (another week of the group) as a source item → 404, nothing written. This is
     * the effect of the lookup mutation (ADR-007, Q2 of the step 1g-3 plan review): a lookup over the target's
     * items finds Eggs and "copies" it (raising itself) → 200.
     */
    @Test
    void br01_onlyAnItemOfTheActiveList_404_notCopied() throws Exception {
        Fixture f = fixture("Mom");
        long eggs = addedItemBy(f.o().user(), f.o().group(), f.active(), "Eggs");
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), eggs)));
        assertThat(lists(f)).isEqualTo(before);
        assertThat(quantity(eggs)).isEqualTo(new BigDecimal("1.00"));
    }

    /** An item of an earlier archived week of the same group → 404. */
    @Test
    void br01_itemOfAnotherArchivedWeek_404() throws Exception {
        Fixture f = fixture("Mom");
        long eggs = addedItemBy(f.o().user(), f.o().group(), f.active(), "Eggs");
        closeAt(f.o().group(), SECOND_CLOSE);
        long active = activeListId(f.o().group());
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), active, copyJson(f.week(), f.milk(), eggs)));
        assertThat(lists(f)).isEqualTo(before);
        assertThat(copy(f.o().user(), f.o().group(), active, copyJson(f.active(), eggs))
                .getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void br01_itemOfAnotherGroup_404() throws Exception {
        Fixture f = fixture("Mom");
        Fixture other = fixture("Aunt");
        addMember(other.o().group(), f.o().user(), Role.MEMBER, DEFAULT_NOW);
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.milk(), other.milk())));
        assertThat(lists(f)).isEqualTo(before);
    }

    @Test
    void br01_missingItem_404() throws Exception {
        Fixture f = fixture("Mom");
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.bread(), Long.MAX_VALUE)));
        assertThat(lists(f)).isEqualTo(before);
    }

    // --- order with two causes ---

    /** A missing source and an archived target: 404 (the source before the target's state). */
    @Test
    void order_missingSourceAndArchivedTarget_404() throws Exception {
        Fixture f = fixture("Mom");
        closeAt(f.o().group(), SECOND_CLOSE);
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(Long.MAX_VALUE, f.milk())));
        assertThat(lists(f)).isEqualTo(before);
        assertStatus(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.milk())), 409,
                LIST_ARCHIVED);
    }

    /** A foreign item and an archived target: 404 (the addressed items before the target's state). */
    @Test
    void order_foreignItemAndArchivedTarget_404() throws Exception {
        Fixture f = fixture("Mom");
        closeAt(f.o().group(), SECOND_CLOSE);
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), f.active(), copyJson(f.week(), f.milk(), Long.MAX_VALUE)));
        assertThat(lists(f)).isEqualTo(before);
    }

    /** A missing target and a missing source: 404. */
    @Test
    void order_missingTargetAndMissingSource_404() throws Exception {
        Fixture f = fixture("Mom");
        var before = lists(f);

        assertNotFound(copy(f.o().user(), f.o().group(), Long.MAX_VALUE, copyJson(Long.MAX_VALUE, f.milk())));
        assertThat(lists(f)).isEqualTo(before);
    }
}
