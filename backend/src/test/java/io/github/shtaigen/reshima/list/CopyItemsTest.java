package io.github.shtaigen.reshima.list;

import static io.github.shtaigen.reshima.list.WeeklyCloseJobTest.FIRST_CLOSE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.group.Role;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * {@code POST /api/groups/{groupId}/lists/{listId}/copy} (ADR-007 Copy API; FR-19, IT-01, BR-05, BR-06, BR-13,
 * ADR-008): the copied values, the processing order, the duplicate rule with the unit (step 1g-3 plan review Q1),
 * the 9999 limit and one {@code revision + 1} per copy.
 */
class CopyItemsTest extends CopyApiTest {

    /** The copy runs at this moment: the clock stays where the close left it. */
    static final Instant NOW = FIRST_CLOSE;

    @Test
    void fr19_neededAndBought_intoEmptyList_allCreated_everyColumn_revisionPlusOneOnce() throws Exception {
        Owner o = owner("Mom");
        TestUser dad = newUser("Dad");
        addMember(o.group(), dad, Role.MEMBER, DEFAULT_NOW);
        long milk = addedWith(o.user(), o.group(), o.list(), "  Milk 3%", "2.5", Unit.L, Category.DAIRY_EGGS,
                " fresh ");
        long bread = addedWith(o.user(), o.group(), o.list(), "Bread", "1", Unit.PCS, Category.BAKERY, null);
        long apples = addedWith(o.user(), o.group(), o.list(), "Apples", "1.25", Unit.KG, Category.PRODUCE, null);
        markBought(o.user(), o.group(), o.list(), bread);
        long active = closeAt(o.group(), NOW);
        long revision = revision(active);

        MvcResult result = copy(dad, o.group(), active, copyJson(o.list(), milk, bread, apples));

        List<Map<String, Object>> rows = itemRows(active);
        assertThat(rows).hasSize(3);
        List<Long> created = rows.stream().map(row -> ((Number) row.get("id")).longValue()).toList();
        assertCopied(result, created, List.of());
        assertThat(revision(active)).isEqualTo(revision + 1);
        long[] sources = {milk, bread, apples};
        for (int i = 0; i < 3; i++) {
            Map<String, Object> source = itemRow(sources[i]);
            Map<String, Object> copy = rows.get(i);
            assertThat(copy.get("list_id")).isEqualTo(active);
            for (String column : List.of("name", "quantity", "unit", "category", "note")) {
                assertThat(copy.get(column)).as(column).isEqualTo(source.get(column));
            }
            assertThat(copy.get("name_normalized")).isEqualTo(ItemName.normalize((String) source.get("name")));
            assertThat(copy.get("status")).isEqualTo("NEEDED");
            assertThat(copy.get("added_by")).isEqualTo(dad.id());
            assertThat(copy.get("added_by_name")).isEqualTo("Dad");
            assertThat(copy.get("bought_by")).isNull();
            assertThat(copy.get("bought_by_name")).isNull();
            assertThat(copy.get("bought_at")).isNull();
            assertThat(instant("select created_at from items where id = ?", copy.get("id"))).isEqualTo(NOW);
            assertThat(instant("select updated_at from items where id = ?", copy.get("id"))).isEqualTo(NOW);
            assertThat(copy.get("version")).isEqualTo(0L);
        }
        assertThat(rows.getFirst().get("name")).isEqualTo("Milk 3%");
        assertThat(rows.getFirst().get("note")).isEqualTo("fresh");
        assertThat(rows.getFirst().get("quantity")).isEqualTo(new BigDecimal("2.50"));
    }

    @Test
    void fr19_sourceWeekUnchanged() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "Bread");
        markBought(o.user(), o.group(), o.list(), bread);
        long active = closeAt(o.group(), NOW);
        List<Map<String, Object>> before = snapshot(o.list());

        MvcResult result = copy(o, o.list(), milk, bread);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(snapshot(o.list())).isEqualTo(before);
        assertThat(itemCount(active)).isEqualTo(2);
    }

    /**
     * Processing order is the source's {@code created_at, id}, not the order of {@code itemIds}: Cheese has the
     * lowest id but the latest {@code created_at}; Apples and Bread share one {@code created_at}.
     */
    @Test
    void fr19_processingOrderBySourceCreatedAtId_notRequestOrder() throws Exception {
        Owner o = owner("Mom");
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofHours(2)));
        long cheese = addedItem(o, "Cheese");
        CLOCK.set(DEFAULT_NOW.plus(Duration.ofHours(1)));
        long apples = addedItem(o, "Apples");
        long bread = addedItem(o, "Bread");
        long active = closeAt(o.group(), NOW);
        long existing = added(o, "bread", "1", Unit.PCS);

        MvcResult result = copy(o, o.list(), cheese, bread, apples);

        List<Long> created = responseIds(result, "created");
        assertThat(created).hasSize(2);
        assertThat(itemRow(created.get(0)).get("name")).isEqualTo("Apples");
        assertThat(itemRow(created.get(1)).get("name")).isEqualTo("Cheese");
        assertThat(created.get(0)).isLessThan(created.get(1));
        assertCopied(result, created, List.of(existing));
        assertThat(itemCount(active)).isEqualTo(3);
    }

    // --- duplicate rule (BR-06, BR-13, BR-05) ---

    @Test
    void br06_sameNameSameUnit_raised_updatedAtNow_versionUnchanged_inIncreased() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "Milk", "1.5", Unit.L);
        long active = closeAt(o.group(), NOW);
        long milk = added(o, "Milk", "2", Unit.L);
        edit(o.user(), o.group(), active, milk, editJson("Milk", "L", "OTHER", "edited", 0))
                .andExpect(status().isOk());
        Instant copyTime = NOW.plus(Duration.ofHours(1));
        CLOCK.set(copyTime);
        long revision = revision(active);

        MvcResult result = copy(o, o.list(), source);

        assertCopied(result, List.of(), List.of(milk));
        assertThat(quantity(milk)).isEqualTo(new BigDecimal("3.50"));
        assertThat(instant("select updated_at from items where id = ?", milk)).isEqualTo(copyTime);
        assertThat(instant("select created_at from items where id = ?", milk)).isEqualTo(NOW);
        assertThat(version(milk)).isEqualTo(1);
        assertThat(itemCount(active)).isEqualTo(1);
        assertThat(revision(active)).isEqualTo(revision + 1);
    }

    /** BR-13: case, niqqud and spaces differ only; the stored name of the active item stays. */
    @Test
    void br13_normalizationOnlyMatch_raised() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "  חָלָב   Tnuva ", "1", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long milk = added(o, "חלב tnuva", "1", Unit.PCS);

        MvcResult result = copy(o, o.list(), source);

        assertCopied(result, List.of(), List.of(milk));
        assertThat(quantity(milk)).isEqualTo(new BigDecimal("2.00"));
        assertThat(itemRow(milk).get("name")).isEqualTo("חלב tnuva");
        assertThat(itemCount(active)).isEqualTo(1);
    }

    @Test
    void br06_anotherUnit_newItem() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "Milk", "1", Unit.KG);
        long active = closeAt(o.group(), NOW);
        long milk = added(o, "Milk", "1", Unit.PCS);
        String xmin = xmin("items", milk);

        MvcResult result = copy(o, o.list(), source);

        assertThat(quantity(milk)).isEqualTo(new BigDecimal("1.00"));
        assertThat(xmin("items", milk)).isEqualTo(xmin);
        assertThat(itemCount(active)).isEqualTo(2);
        long copied = responseIds(result, "created").getFirst();
        assertCopied(result, List.of(copied), List.of());
        assertThat(itemRow(copied).get("unit")).isEqualTo("KG");
    }

    /** Q1 of the step 1g-3 plan review: milk L, then milk PCS in the active list; copying milk PCS raises PCS. */
    @Test
    void br06_milkLThenMilkPcs_copyMilkPcs_pcsItemRaised() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "milk", "1", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long litres = added(o, "Milk", "1", Unit.L);
        long pieces = added(o, "Milk", "1", Unit.PCS);
        String litresXmin = xmin("items", litres);

        MvcResult result = copy(o, o.list(), source);

        assertCopied(result, List.of(), List.of(pieces));
        assertThat(quantity(pieces)).isEqualTo(new BigDecimal("2.00"));
        assertThat(xmin("items", litres)).isEqualTo(litresXmin);
        assertThat(itemCount(active)).isEqualTo(2);
    }

    @Test
    void br06_boughtActiveItem_notDuplicate_newItem() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "Milk", "1", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long bought = added(o, "Milk", "1", Unit.PCS);
        markBought(o.user(), o.group(), active, bought);
        String xmin = xmin("items", bought);

        MvcResult result = copy(o, o.list(), source);

        long copied = responseIds(result, "created").getFirst();
        assertCopied(result, List.of(copied), List.of());
        assertThat(xmin("items", bought)).isEqualTo(xmin);
        assertThat(itemCount(active)).isEqualTo(2);
    }

    /** The first NEEDED same-unit item by {@code created_at, id}: the second added has the earlier time. */
    @Test
    void br06_severalNeededDuplicates_firstByCreatedAtId_raised() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "Milk", "1", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long later = added(o, "Milk", "1", Unit.PCS);
        CLOCK.set(NOW.minus(Duration.ofMinutes(5)));
        long earlier = added(o, "milk", "1", Unit.PCS);
        long sameTimeHigherId = added(o, "MILK", "1", Unit.PCS);
        CLOCK.set(NOW);

        MvcResult result = copy(o, o.list(), source);

        assertCopied(result, List.of(), List.of(earlier));
        assertThat(quantity(earlier)).isEqualTo(new BigDecimal("2.00"));
        assertThat(quantity(later)).isEqualTo(new BigDecimal("1.00"));
        assertThat(quantity(sameTimeHigherId)).isEqualTo(new BigDecimal("1.00"));
    }

    @Test
    void br05_sumExactly9999_raised() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "Milk", "0.01", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long milk = added(o, "Milk", "9998.99", Unit.PCS);

        MvcResult result = copy(o, o.list(), source);

        assertCopied(result, List.of(), List.of(milk));
        assertThat(quantity(milk)).isEqualTo(new BigDecimal("9999.00"));
        assertThat(itemCount(active)).isEqualTo(1);
    }

    @Test
    void br05_sumAbove9999_newItem_existingQuantityUnchanged() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "Milk", "1", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long milk = added(o, "Milk", "9999", Unit.PCS);
        String xmin = xmin("items", milk);

        MvcResult result = copy(o, o.list(), source);

        long copied = responseIds(result, "created").getFirst();
        assertCopied(result, List.of(copied), List.of());
        assertThat(quantity(copied)).isEqualTo(new BigDecimal("1.00"));
        assertThat(quantity(milk)).isEqualTo(new BigDecimal("9999.00"));
        assertThat(xmin("items", milk)).isEqualTo(xmin);
    }

    /** The first same-unit item would overflow: a new item; the second, which would fit, is not tried. */
    @Test
    void br05_firstSameUnitItemOverflows_newItem_secondNotTried() throws Exception {
        Owner o = owner("Mom");
        long source = added(o, "Milk", "1", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long full = added(o, "Milk", "9999", Unit.PCS);
        long small = added(o, "Milk", "1", Unit.PCS);
        String fullXmin = xmin("items", full);
        String smallXmin = xmin("items", small);

        MvcResult result = copy(o, o.list(), source);

        long copied = responseIds(result, "created").getFirst();
        assertCopied(result, List.of(copied), List.of());
        assertThat(xmin("items", full)).isEqualTo(fullXmin);
        assertThat(xmin("items", small)).isEqualTo(smallXmin);
        assertThat(itemCount(active)).isEqualTo(3);
    }

    /** Two "Milk" PCS in the selection: the first is created, the second raises it; only in created, 3.00. */
    @Test
    void fr19_duplicatesInSelection_sameUnit_oneCreatedWithFinalQuantity() throws Exception {
        Owner o = owner("Mom");
        long first = added(o, "Milk", "1", Unit.PCS);
        long second = added(o, "milk", "2", Unit.PCS);
        long active = closeAt(o.group(), NOW);

        MvcResult result = copy(o, o.list(), second, first);

        assertThat(itemCount(active)).isEqualTo(1);
        long copied = responseIds(result, "created").getFirst();
        assertCopied(result, List.of(copied), List.of());
        assertThat(quantity(copied)).isEqualTo(new BigDecimal("3.00"));
        assertThat(itemRow(copied).get("name")).isEqualTo("Milk");
    }

    @Test
    void fr19_duplicatesInSelection_anotherUnit_twoItems() throws Exception {
        Owner o = owner("Mom");
        long pieces = added(o, "Milk", "1", Unit.PCS);
        long litres = added(o, "Milk", "1", Unit.L);
        long active = closeAt(o.group(), NOW);

        MvcResult result = copy(o, o.list(), pieces, litres);

        List<Long> created = responseIds(result, "created");
        assertCopied(result, created, List.of());
        assertThat(created).hasSize(2);
        assertThat(itemRow(created.get(0)).get("unit")).isEqualTo("PCS");
        assertThat(itemRow(created.get(1)).get("unit")).isEqualTo("L");
        assertThat(itemCount(active)).isEqualTo(2);
    }

    @Test
    void fr19_activeItemRaisedByTwoSourceItems_onceInIncreased_finalQuantity() throws Exception {
        Owner o = owner("Mom");
        long first = added(o, "Milk", "1", Unit.PCS);
        long bread = added(o, "Bread", "1", Unit.PCS);
        long second = added(o, "MILK", "2", Unit.PCS);
        long active = closeAt(o.group(), NOW);
        long milk = added(o, "milk", "1", Unit.PCS);
        long revision = revision(active);

        MvcResult result = copy(o, o.list(), first, bread, second);

        long copiedBread = responseIds(result, "created").getFirst();
        assertCopied(result, List.of(copiedBread), List.of(milk));
        assertThat(quantity(milk)).isEqualTo(new BigDecimal("4.00"));
        assertThat(revision(active)).isEqualTo(revision + 1);
    }
}
