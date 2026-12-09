package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.shtaigen.reshima.group.Role;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/**
 * FR-15 quantity delta (ADR-007 quantity and status; BR-05, BR-07, BR-09; ADR-008): 200 with the item as
 * stored, {@code updated_at} and {@code revision + 1}, {@code version} unchanged.
 */
class ChangeQuantityTest extends ListApiTest {

    /** Later than the add, with nanoseconds, so µs truncation (ADR-003) shows. */
    static final Instant LATER = DEFAULT_NOW.plusSeconds(60).plusNanos(123_456_789);

    /**
     * The delta is applied: 200, the body STRICT-equal to the row, the quantity with scale 2 in the body text
     * and the row, {@code updated_at} = the clock, {@code created_at} and {@code version} unchanged,
     * {@code revision + 1}, no {@code Location}.
     */
    MvcResult assertChanged(Owner o, TestUser caller, long itemId, String delta, String expected) throws Exception {
        long revision = revision(o.list());
        Instant createdAt = instant("select created_at from items where id = ?", itemId);
        CLOCK.set(LATER);

        MvcResult result = changeQuantity(caller, o.group(), o.list(), itemId, deltaJson(delta))
                .andExpect(status().isOk()).andReturn();

        JSONAssert.assertEquals(itemJson(itemId), body(result), true);
        assertThat(body(result)).as(delta).contains("\"quantity\":" + expected + ",");
        assertThat(quantity(itemId)).isEqualTo(new BigDecimal(expected));
        assertThat(instant("select updated_at from items where id = ?", itemId))
                .isEqualTo(LATER.truncatedTo(ChronoUnit.MICROS));
        assertThat(instant("select created_at from items where id = ?", itemId)).isEqualTo(createdAt);
        assertThat(jdbc.queryForObject("select version from items where id = ?", Long.class, itemId)).isZero();
        assertThat(revision(o.list())).isEqualTo(revision + 1);
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isNull();
        CLOCK.set(DEFAULT_NOW);
        return result;
    }

    @Test
    void br09_deltas_plusOneMinusHalfQuarter_onOne() throws Exception {
        Owner o = owner("Mom");

        assertChanged(o, o.user(), addedItem(o, "a"), "1", "2.00");      // integer token
        assertChanged(o, o.user(), addedItem(o, "b"), "1.0", "2.00");
        assertChanged(o, o.user(), addedItem(o, "c"), "-0.5", "0.50");
        assertChanged(o, o.user(), addedItem(o, "d"), "0.25", "1.25");
    }

    /** BR-05 boundaries of the result: down to 0.01, up to 9999.00; 9998.99 passes the field check. */
    @Test
    void br05_resultBoundaries_001And9999_accepted() throws Exception {
        Owner o = owner("Mom");

        assertChanged(o, o.user(), addedItem(o, "a"), "-0.99", "0.01");
        long b = addedItem(o, "b");
        setQuantity(b, "9998.00");
        assertChanged(o, o.user(), b, "1", "9999.00");
        long c = addedItem(o, "c");
        setQuantity(c, "0.01");
        assertChanged(o, o.user(), c, "9998.99", "9999.00");
    }

    /** The response and the row keep scale 2 whatever form the delta takes (ADR-007: item as stored). */
    @Test
    void br05_resultKeepsScale2_exponentAndTrailingZeros() throws Exception {
        Owner o = owner("Mom");

        assertChanged(o, o.user(), addedItem(o, "a"), "1e2", "101.00");
        assertChanged(o, o.user(), addedItem(o, "b"), "0.500", "1.50");
    }

    /** BR-07: any member, also not the author. */
    @Test
    void br07_anotherMember_changesTheAuthorsItem() throws Exception {
        Owner o = owner("Mom");
        TestUser dad = newUser("Dad");
        addMember(o.group(), dad, Role.MEMBER, DEFAULT_NOW);
        long item = addedItem(o, "milk");

        assertChanged(o, dad, item, "2", "3.00");
    }

    /** ADR-009: the 409 DUPLICATE gives the existing item; the client raises its quantity by its id. */
    @Test
    void adr009_duplicate_thenDeltaOnTheDuplicatesId() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        int items = itemCount(o.list());

        String conflict = addItem(o, nameJson(" milk ")).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        long duplicateId = ((Number) JsonPath.read(conflict, "$.duplicate.id")).longValue();
        assertThat(duplicateId).isEqualTo(milk);

        assertChanged(o, o.user(), duplicateId, "1", "2.00");
        assertThat(itemCount(o.list())).isEqualTo(items);
    }

    /** ADR-007 (user decision): a delta on a BOUGHT item is allowed and keeps BOUGHT and the bought fields. */
    @Test
    void fr15_deltaOnBoughtItem_200_staysBought_boughtFieldsUnchanged() throws Exception {
        Owner o = owner("Mom");
        TestUser dad = newUser("Dad");
        addMember(o.group(), dad, Role.MEMBER, DEFAULT_NOW);
        long item = addedItem(o, "milk");
        markBoughtInSql(item, dad, DEFAULT_NOW.plusSeconds(10));
        Map<String, Object> before = jdbc.queryForMap(
                "select status, bought_by, bought_by_name, bought_at from items where id = ?", item);

        assertChanged(o, o.user(), item, "1", "2.00");

        assertThat(jdbc.queryForMap("select status, bought_by, bought_by_name, bought_at from items where id = ?", item))
                .isEqualTo(before);
        assertThat(before.get("status")).isEqualTo("BOUGHT");
    }
}
