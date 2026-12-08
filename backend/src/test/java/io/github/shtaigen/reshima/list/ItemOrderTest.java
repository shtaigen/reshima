package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** NFR-05 item order: category (requirements section 5), NEEDED before BOUGHT, created_at, id. */
class ItemOrderTest {

    static final Instant T0 = Instant.parse("2026-12-08T10:00:00Z");

    static Item item(long id, Category category, ItemStatus status, Instant createdAt) {
        WeekList list = WeekList.active(1, T0.minusSeconds(3600), T0.plusSeconds(86400));
        Item item = list.addItem(new NewItem("x" + id, "x" + id, BigDecimal.ONE, Unit.PCS, category, null),
                OnDuplicate.ADD_SEPARATE, 1, "Mom", createdAt);
        ReflectionTestUtils.setField(item, "id", id);
        ReflectionTestUtils.setField(item, "status", status);
        return item;
    }

    @Test
    void nfr05_categoryConstants_inTheOrderOfRequirementsSection5() {
        assertThat(Arrays.stream(Category.values()).map(Enum::name)).containsExactly(
                "PRODUCE", "DAIRY_EGGS", "MEAT_FISH", "BAKERY", "DRY_GOODS",
                "FROZEN", "DRINKS", "HOUSEHOLD", "HYGIENE", "OTHER");
    }

    /** Every category, both statuses; a later NEEDED item still comes before an earlier BOUGHT one. */
    @Test
    void nfr05_everyCategory_neededBeforeBought() {
        List<Item> expected = new ArrayList<>();
        long id = 1;
        for (Category category : Category.values()) {
            expected.add(item(id++, category, ItemStatus.NEEDED, T0.plusSeconds(10)));
            expected.add(item(id++, category, ItemStatus.BOUGHT, T0));
        }
        List<Item> shuffled = new ArrayList<>(expected);
        Collections.reverse(shuffled);

        assertThat(shuffled.stream().sorted(ItemOrder.COMPARATOR).toList()).containsExactlyElementsOf(expected);
    }

    @Test
    void nfr05_sameCategoryAndStatus_byCreatedAtThenId() {
        Item late = item(1, Category.DAIRY_EGGS, ItemStatus.NEEDED, T0.plusSeconds(1));
        Item earlyHighId = item(9, Category.DAIRY_EGGS, ItemStatus.NEEDED, T0);
        Item earlyLowId = item(5, Category.DAIRY_EGGS, ItemStatus.NEEDED, T0);

        assertThat(List.of(late, earlyHighId, earlyLowId).stream().sorted(ItemOrder.COMPARATOR).toList())
                .containsExactly(earlyLowId, earlyHighId, late);
    }
}
