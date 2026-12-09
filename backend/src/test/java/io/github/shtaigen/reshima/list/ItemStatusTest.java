package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.shtaigen.reshima.group.Role;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/**
 * FR-15 mark bought and undo (IT-02, IT-03; ADR-007 quantity and status; ADR-008): a {@code PUT} of the target
 * status. A change sets or clears the {@code bought_*} fields, {@code updated_at} and {@code revision + 1}; the
 * same status again writes nothing (proved by {@code xmin}).
 */
class ItemStatusTest extends ListApiTest {

    static final Instant LATER = DEFAULT_NOW.plusSeconds(60).plusNanos(123_456_789);
    static final Instant LATER2 = DEFAULT_NOW.plusSeconds(120).plusNanos(987_654_321);

    record Family(Owner mom, TestUser dad) {
    }

    Family family() throws Exception {
        Owner mom = owner("Mom");
        TestUser dad = newUser("Dad");
        addMember(mom.group(), dad, Role.MEMBER, DEFAULT_NOW);
        return new Family(mom, dad);
    }

    MvcResult put(Owner o, TestUser caller, long item, String status) throws Exception {
        return setStatus(caller, o.group(), o.list(), item, statusJson(status)).andExpect(status().isOk()).andReturn();
    }

    /** IT-02 by a member who is not the author (BR-07): buyer id, display name, time; revision + 1. */
    @Test
    void it02_bought_byAnotherMember_setsTheThreeFields() throws Exception {
        Family f = family();
        Owner o = f.mom();
        long item = addedItem(o, "milk");
        long revision = revision(o.list());
        CLOCK.set(LATER);

        MvcResult result = put(o, f.dad(), item, "BOUGHT");

        JSONAssert.assertEquals(itemJson(item), body(result), true);
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isNull();
        Map<String, Object> row = jdbc.queryForMap("select * from items where id = ?", item);
        assertThat(row.get("status")).isEqualTo("BOUGHT");
        assertThat(row.get("bought_by")).isEqualTo(f.dad().id());
        assertThat(row.get("bought_by_name")).isEqualTo("Dad");
        assertThat(row.get("added_by")).isEqualTo(o.user().id());
        Instant at = LATER.truncatedTo(ChronoUnit.MICROS);
        assertThat(instant("select bought_at from items where id = ?", item)).isEqualTo(at);
        assertThat(instant("select updated_at from items where id = ?", item)).isEqualTo(at);
        assertThat(instant("select created_at from items where id = ?", item)).isEqualTo(DEFAULT_NOW);
        assertThat(row.get("version")).isEqualTo(0L);
        assertThat(revision(o.list())).isEqualTo(revision + 1);
    }

    /** IT-03: undo clears all three bought fields (ADR-003 checks). */
    @Test
    void it03_needed_clearsTheThreeFields() throws Exception {
        Family f = family();
        Owner o = f.mom();
        long item = addedItem(o, "milk");
        CLOCK.set(LATER);
        put(o, f.dad(), item, "BOUGHT");
        long revision = revision(o.list());
        CLOCK.set(LATER2);

        MvcResult result = put(o, o.user(), item, "NEEDED");

        JSONAssert.assertEquals(itemJson(item), body(result), true);
        Map<String, Object> row = jdbc.queryForMap("select * from items where id = ?", item);
        assertThat(row.get("status")).isEqualTo("NEEDED");
        assertThat(row.get("bought_by")).isNull();
        assertThat(row.get("bought_by_name")).isNull();
        assertThat(row.get("bought_at")).isNull();
        assertThat(instant("select updated_at from items where id = ?", item))
                .isEqualTo(LATER2.truncatedTo(ChronoUnit.MICROS));
        assertThat(row.get("version")).isEqualTo(0L);
        assertThat(revision(o.list())).isEqualTo(revision + 1);
    }

    /** ADR-007: undo does not apply BR-06; two NEEDED items with the same normalized name may result. */
    @Test
    void it03_undoWithASameNameNeededItem_200_twoNeededRows() throws Exception {
        Family f = family();
        Owner o = f.mom();
        long bought = addedItem(o, "Milk");
        put(o, f.dad(), bought, "BOUGHT");
        long needed = addedItem(o, " milk ");

        put(o, o.user(), bought, "NEEDED");

        assertThat(count("""
                select count(*) from items where list_id = ? and status = 'NEEDED' and name_normalized = 'milk'
                """, o.list())).isEqualTo(2);
        assertThat(jdbc.queryForList("select id from items where list_id = ? order by id", Long.class, o.list()))
                .containsExactly(bought, needed);
    }

    /**
     * ADR-008: BOUGHT again, by another user and later, is 200 with the item and writes nothing: the item and
     * list rows keep their xmin, the first buyer, bought_at, updated_at and revision stay.
     */
    @Test
    void adr008_boughtAgain_byAnotherUser_200_nothingWritten_firstBuyerStays() throws Exception {
        Family f = family();
        Owner o = f.mom();
        long item = addedItem(o, "milk");
        CLOCK.set(LATER);
        put(o, f.dad(), item, "BOUGHT");
        assertNoWrite(o, item, o.user(), "BOUGHT");
        assertThat(jdbc.queryForObject("select bought_by_name from items where id = ?", String.class, item))
                .isEqualTo("Dad");
    }

    @Test
    void adr008_neededAgain_200_nothingWritten() throws Exception {
        Family f = family();
        Owner o = f.mom();
        long item = addedItem(o, "milk");
        assertNoWrite(o, item, f.dad(), "NEEDED");
    }

    /** With the clock moved, the same status by {@code caller}: 200 with the row as before, no write at all. */
    void assertNoWrite(Owner o, long item, TestUser caller, String sameStatus) throws Exception {
        List<?> before = state(o.group());
        String itemXmin = xmin("items", item);
        String listXmin = xmin("week_lists", o.list());
        String itemBefore = itemJson(item);
        CLOCK.set(LATER2);

        MvcResult result = put(o, caller, item, sameStatus);

        JSONAssert.assertEquals(itemBefore, body(result), true);
        assertThat(state(o.group())).isEqualTo(before);
        assertThat(xmin("items", item)).isEqualTo(itemXmin);
        assertThat(xmin("week_lists", o.list())).isEqualTo(listXmin);
    }

    /** ADR-005 and ADR-007: unknown, lower-case, numeric, numeric-string, missing or null status → 400. */
    @Test
    void adr005_badStatus_400WithoutErrors_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        for (String bad : List.of("{\"status\":\"UNKNOWN\"}", "{\"status\":\"bought\"}", "{\"status\":0}",
                "{\"status\":\"0\"}", "{\"status\":true}", "{}", "{\"status\":null}", "")) {
            List<?> before = state(o.group());
            String itemXmin = xmin("items", item);

            MvcResult result = setStatus(o, item, bad).andExpect(status().isBadRequest()).andReturn();

            JSONAssert.assertEquals(BAD_REQUEST, body(result), true);
            assertThat(state(o.group())).as(bad).isEqualTo(before);
            assertThat(xmin("items", item)).as(bad).isEqualTo(itemXmin);
        }
        setStatus(o, item, statusJson("BOUGHT")).andExpect(status().isOk());
    }
}
