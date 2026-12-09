package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/** FR-13: {@code POST /api/groups/{groupId}/lists/{listId}/items}, the successful add (ADR-007; BR-04, BR-05). */
class AddItemTest extends ListApiTest {

    long createdId(MvcResult result) {
        return ((Number) JsonPath.read(body(result), "$.id")).longValue();
    }

    Map<String, Object> row(long itemId) {
        return jdbc.queryForMap("select * from items where id = ?", itemId);
    }

    static Instant at(Object timestamptz) {
        return switch (timestamptz) {
            case Timestamp timestamp -> timestamp.toInstant();
            case OffsetDateTime time -> time.toInstant();
            default -> throw new IllegalArgumentException(timestamptz.getClass().getName());
        };
    }

    /** Every column of the row; the body is exactly the row; Location; revision + 1. */
    @Test
    void fr13_add_201_locationBodyAndEveryColumn_revisionPlusOne() throws Exception {
        Owner o = owner("Mom");
        CLOCK.set(DEFAULT_NOW.plusNanos(123_456_789));

        MvcResult result = addItem(o, """
                {"name":"  Milk 3%  ","quantity":2.5,"unit":"L","category":"DAIRY_EGGS","note":"  the blue one  "}""")
                .andExpect(status().isCreated()).andReturn();

        long id = createdId(result);
        assertThat(result.getResponse().getHeader("Location"))
                .isEqualTo("/api/groups/" + o.group() + "/lists/" + o.list() + "/items/" + id);
        Map<String, Object> row = row(id);
        Instant now = DEFAULT_NOW.plusNanos(123_456_000); // truncated to microseconds (ADR-003)
        assertThat(((Number) row.get("list_id")).longValue()).isEqualTo(o.list());
        assertThat(row.get("name")).isEqualTo("Milk 3%");
        assertThat(row.get("name_normalized")).isEqualTo("milk 3%");
        assertThat((BigDecimal) row.get("quantity")).isEqualTo(new BigDecimal("2.50"));
        assertThat(row.get("unit")).isEqualTo("L");
        assertThat(row.get("category")).isEqualTo("DAIRY_EGGS");
        assertThat(row.get("note")).isEqualTo("the blue one");
        assertThat(row.get("status")).isEqualTo("NEEDED");
        assertThat(((Number) row.get("added_by")).longValue()).isEqualTo(o.user().id());
        assertThat(row.get("added_by_name")).isEqualTo("Mom");
        assertThat(at(row.get("created_at"))).isEqualTo(now);
        assertThat(at(row.get("updated_at"))).isEqualTo(now);
        assertThat(((Number) row.get("version")).longValue()).isZero();
        assertThat(row.get("bought_by")).isNull();
        assertThat(row.get("bought_by_name")).isNull();
        assertThat(row.get("bought_at")).isNull();
        assertThat(revision(o.list())).isEqualTo(1);

        JSONAssert.assertEquals(itemJson(id), body(result), true);
        assertThat(body(result)).contains("\"quantity\":2.50", "\"createdAt\":\"2026-12-08T10:00:00.123456Z\"");
    }

    /** ADR-007 defaults for missing and for null fields: quantity 1, PCS, OTHER, no note. */
    @Test
    void fr13_defaults_missingAndNullFields() throws Exception {
        Owner o = owner("Mom");

        long missing = createdId(addItem(o, nameJson("Bread")).andExpect(status().isCreated()).andReturn());
        long nulls = createdId(addItem(o, """
                {"name":"Butter","quantity":null,"unit":null,"category":null,"note":null,"onDuplicate":null}""")
                .andExpect(status().isCreated()).andReturn());

        for (long id : new long[] {missing, nulls}) {
            Map<String, Object> row = row(id);
            assertThat((BigDecimal) row.get("quantity")).isEqualTo(new BigDecimal("1.00"));
            assertThat(row.get("unit")).isEqualTo("PCS");
            assertThat(row.get("category")).isEqualTo("OTHER");
            assertThat(row.get("note")).isNull();
        }
        assertThat(revision(o.list())).isEqualTo(2);
    }

    /** BR-04: a note of only whitespace is stored as null. */
    @Test
    void br04_blankNote_storedAsNull() throws Exception {
        Owner o = owner("Mom");

        long id = createdId(addItem(o, json(Map.of("name", "Bread", "note", "   \t ")))
                .andExpect(status().isCreated()).andReturn());

        assertThat(row(id).get("note")).isNull();
        assertThat((Object) JsonPath.read(body(getActive(o.user(), o.group()).andReturn()), "$.items[0].note")).isNull();
    }

    /** ADR-007: 1.500 and 1e2 are valid; the body has the stored scale 2, never an exponent. */
    @Test
    void br05_quantityWithTrailingZerosOrExponent_storedAndWrittenWithScale2() throws Exception {
        Owner o = owner("Mom");

        MvcResult exponent = addItem(o, "{\"name\":\"Eggs\",\"quantity\":1e2}").andExpect(status().isCreated()).andReturn();
        MvcResult trailing = addItem(o, "{\"name\":\"Flour\",\"quantity\":1.500}").andExpect(status().isCreated()).andReturn();
        MvcResult integer = addItem(o, "{\"name\":\"Salt\",\"quantity\":3}").andExpect(status().isCreated()).andReturn();

        assertThat(body(exponent)).contains("\"quantity\":100.00");
        assertThat(body(trailing)).contains("\"quantity\":1.50");
        assertThat(body(integer)).contains("\"quantity\":3.00");
        assertThat((BigDecimal) row(createdId(exponent)).get("quantity")).isEqualTo(new BigDecimal("100.00"));
        assertThat((BigDecimal) row(createdId(trailing)).get("quantity")).isEqualTo(new BigDecimal("1.50"));
    }

    /** ADR-007: an ACTIVE list past closes_at is writable until the close job archives it. */
    @Test
    void adr007_activeListPastClosesAt_201() throws Exception {
        Owner o = owner("Mom");
        CLOCK.set(instant("select closes_at from week_lists where id = ?", o.list()).plusSeconds(30));

        addItem(o, nameJson("Bread")).andExpect(status().isCreated());

        assertThat(itemCount(o.list())).isEqualTo(1);
    }

    /**
     * ADR-007: there is no GET of one item. Since step 1e-3 the edit (PUT) and the delete (DELETE) map the
     * Location's path, so GET on it is 405 with the Problem Details body and {@code Allow} naming both.
     */
    @Test
    void adr007_getOnTheLocation_405() throws Exception {
        Owner o = owner("Mom");
        String location = addItem(o, nameJson("Bread")).andExpect(status().isCreated()).andReturn()
                .getResponse().getHeader("Location");

        MvcResult result = mvc.perform(bearer(get(location), o.user().token()))
                .andExpect(status().isMethodNotAllowed()).andReturn();

        assertThat(result.getResponse().getContentType()).isEqualTo("application/problem+json");
        JSONAssert.assertEquals(METHOD_NOT_ALLOWED, body(result), true);
        assertThat(Arrays.stream(result.getResponse().getHeader("Allow").split(",")).map(String::strip))
                .containsExactlyInAnyOrder("PUT", "DELETE");
        assertThat(itemCount(o.list())).isEqualTo(1);
    }

    /** The item appears in the active list exactly as the 201 returned it. */
    @Test
    void fr13_addedItem_inTheActiveListAsReturned() throws Exception {
        Owner o = owner("Mom");
        String created = body(addItem(o, nameJson("Bread")).andExpect(status().isCreated()).andReturn());

        String list = body(getActive(o.user(), o.group()).andExpect(status().isOk()).andReturn());

        JSONAssert.assertEquals("{\"items\":[" + created + "]}", list, false);
        assertThat(((Number) JsonPath.read(list, "$.items.length()")).intValue()).isEqualTo(1);
        assertThat(((Number) JsonPath.read(list, "$.revision")).longValue()).isEqualTo(1);
    }
}
