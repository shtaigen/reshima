package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/**
 * FR-14 edit (ADR-007 edit and delete, ADR-008): a full replacement of name, unit, category and note with the
 * item's {@code version} (BR-14); {@code version + 1}, {@code updated_at} and {@code revision + 1} on a real
 * change; the same values without a write; 409 {@code STALE_VERSION} for any other version.
 */
class EditItemTest extends ListApiTest {

    static final Instant LATER = DEFAULT_NOW.plusSeconds(600);

    /** Mom's group with "milk" added at DEFAULT_NOW; the clock then moves to LATER. */
    record Milk(Owner o, long item) {
    }

    Milk milk() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        CLOCK.set(LATER);
        return new Milk(o, item);
    }

    MvcResult editOk(Owner o, long item, String json) throws Exception {
        return edit(o, item, json).andExpect(status().isOk()).andReturn();
    }

    @Test
    void fr14_allFourFieldsChanged_200_bodyEqualsRow_versionUpdatedAtRevision() throws Exception {
        Milk m = milk();
        long revision = revision(m.o().list());

        MvcResult result = editOk(m.o(), m.item(), editJson("  Oat MILK ", "L", "DAIRY_EGGS", " 2% ", 0));

        JSONAssert.assertEquals(itemJson(m.item()), body(result), true);
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isNull();
        Map<String, Object> row = itemRow(m.item());
        assertThat(row.get("name")).isEqualTo("Oat MILK");
        assertThat(row.get("name_normalized")).isEqualTo("oat milk");
        assertThat(row.get("unit")).isEqualTo("L");
        assertThat(row.get("category")).isEqualTo("DAIRY_EGGS");
        assertThat(row.get("note")).isEqualTo("2%");
        assertThat(row.get("version")).isEqualTo(1L);
        assertThat(row.get("quantity")).isEqualTo(new BigDecimal("1.00"));
        assertThat(row.get("status")).isEqualTo("NEEDED");
        assertThat(instant("select updated_at from items where id = ?", m.item())).isEqualTo(LATER);
        assertThat(instant("select created_at from items where id = ?", m.item())).isEqualTo(DEFAULT_NOW);
        assertThat(revision(m.o().list())).isEqualTo(revision + 1);
    }

    /** Each field changed alone is a change: 200, {@code version + 1}, {@code revision + 1}. */
    @Test
    void fr14_eachFieldAlone_changed() throws Exception {
        List<String> bodies = List.of(
                editJson("bread", "PCS", "OTHER", null, 0),
                editJson("milk", "KG", "OTHER", null, 0),
                editJson("milk", "PCS", "BAKERY", null, 0),
                editJson("milk", "PCS", "OTHER", "fresh", 0));
        for (String json : bodies) {
            Milk m = milk();
            long revision = revision(m.o().list());

            MvcResult result = editOk(m.o(), m.item(), json);

            JSONAssert.assertEquals(itemJson(m.item()), body(result), true);
            JSONAssert.assertEquals(json.replace("\"version\":0", "\"version\":1"), body(result), false);
            assertThat(version(m.item())).isEqualTo(1);
            assertThat(revision(m.o().list())).isEqualTo(revision + 1);
        }
    }

    /** The note is cleared by null, by a missing field and by a blank string. */
    @Test
    void br04_noteCleared_byNull_missing_blank() throws Exception {
        Owner o = owner("Mom");
        long item = addedItem(o, "milk");
        long version = 0;
        for (int i = 0; i < 3; i++) {
            Map<String, Object> withNote = editFields("milk", "PCS", "OTHER", "fresh", version++);
            editOk(o, item, json(withNote));
            assertThat(itemRow(item).get("note")).isEqualTo("fresh");

            Map<String, Object> cleared = editFields("milk", "PCS", "OTHER", "   ", version++);
            switch (i) {
                case 0 -> cleared.put("note", null);
                case 1 -> cleared.remove("note");
                default -> { /* "   " */ }
            }
            MvcResult result = editOk(o, item, json(cleared));

            assertThat(itemRow(item).get("note")).isNull();
            JSONAssert.assertEquals(itemJson(item), body(result), true);
        }
        assertThat(version(item)).isEqualTo(6);
    }

    /** FR-14: no quantity in the edit; a {@code quantity} in the body is ignored (an unknown property). */
    @Test
    void fr14_quantityInTheBody_ignored() throws Exception {
        Milk m = milk();
        Map<String, Object> fields = editFields("bread", "PCS", "OTHER", null, 0);
        fields.put("quantity", 5);

        MvcResult result = editOk(m.o(), m.item(), json(fields));

        assertThat(quantity(m.item())).isEqualTo(new BigDecimal("1.00"));
        assertThat(body(result)).contains("\"quantity\":1.00,");
        assertThat(itemRow(m.item()).get("name")).isEqualTo("bread");
    }

    /** FR-14: a BOUGHT item can be edited; status and {@code bought_*} stay. */
    @Test
    void fr14_boughtItem_edited_statusAndBoughtFieldsKept() throws Exception {
        Milk m = milk();
        TestUser dad = newUser("Dad");
        markBoughtInSql(m.item(), dad, DEFAULT_NOW.plusSeconds(60));
        Map<String, Object> before = itemRow(m.item());

        MvcResult result = editOk(m.o(), m.item(), editJson("Oat milk", "L", "DAIRY_EGGS", null, 0));

        Map<String, Object> after = itemRow(m.item());
        JSONAssert.assertEquals(itemJson(m.item()), body(result), true);
        for (String column : List.of("status", "bought_by", "bought_by_name", "bought_at", "quantity")) {
            assertThat(after.get(column)).as(column).isEqualTo(before.get(column));
        }
        assertThat(after.get("status")).isEqualTo("BOUGHT");
        assertThat(after.get("version")).isEqualTo(1L);
    }

    /** BR-06 is not applied to the edit: a rename to another NEEDED item's name → 200, both items stay. */
    @Test
    void br06_renameToAnotherNeededItemsName_200_bothStay() throws Exception {
        Owner o = owner("Mom");
        long milk = addedItem(o, "Milk");
        long bread = addedItem(o, "bread");

        editOk(o, bread, editJson(" MILK", "PCS", "OTHER", null, 0));

        assertThat(itemCount(o.list())).isEqualTo(2);
        assertThat(count("""
                select count(*) from items where list_id = ? and status = 'NEEDED' and name_normalized = 'milk'
                """, o.list())).isEqualTo(2);
        assertThat(itemRow(milk).get("version")).isEqualTo(0L);
    }

    // --- the same values (ADR-007, ADR-008) ---

    /** The same stored values with the current version: 200 with the item, nothing written. */
    @Test
    void adr008_sameValues_200_nothingWritten() throws Exception {
        Milk m = milk();
        editOk(m.o(), m.item(), editJson("Milk", "L", "DAIRY_EGGS", "2%", 0)); // version 1
        CLOCK.set(LATER.plusSeconds(60));
        String itemXmin = xmin("items", m.item());
        String listXmin = xmin("week_lists", m.o().list());
        Map<String, Object> row = itemRow(m.item());
        long revision = revision(m.o().list());

        for (String json : List.of(editJson("Milk", "L", "DAIRY_EGGS", "2%", 1),
                editJson("  Milk\t", "L", "DAIRY_EGGS", " 2% ", 1))) {
            MvcResult result = editOk(m.o(), m.item(), json);

            JSONAssert.assertEquals(itemJson(m.item()), body(result), true);
            assertThat(xmin("items", m.item())).isEqualTo(itemXmin);
            assertThat(xmin("week_lists", m.o().list())).isEqualTo(listXmin);
            assertThat(itemRow(m.item())).isEqualTo(row);
            assertThat(revision(m.o().list())).isEqualTo(revision);
        }
        assertThat(instant("select updated_at from items where id = ?", m.item())).isEqualTo(LATER);
        assertThat(version(m.item())).isEqualTo(1);
    }

    // --- STALE_VERSION (BR-14) ---

    /** A lower and a higher version → 409 with the body, nothing written; the current version → 200. */
    @Test
    void br14_staleVersionLowerAndHigher_409_nothingWritten_currentVersion200() throws Exception {
        Milk m = milk();
        editOk(m.o(), m.item(), editJson("Milk", "PCS", "OTHER", null, 0)); // version 1
        String change = "Oat milk";
        String itemXmin = xmin("items", m.item());
        String listXmin = xmin("week_lists", m.o().list());
        Map<String, Object> row = itemRow(m.item());
        long revision = revision(m.o().list());

        for (long stale : new long[] {0, 2, -1, Long.MAX_VALUE}) {
            MvcResult result = edit(m.o(), m.item(), editJson(change, "L", "DRINKS", null, stale))
                    .andExpect(status().isConflict()).andReturn();

            JSONAssert.assertEquals(STALE_VERSION, body(result), true);
            assertThat(xmin("items", m.item())).isEqualTo(itemXmin);
            assertThat(xmin("week_lists", m.o().list())).isEqualTo(listXmin);
            assertThat(itemRow(m.item())).isEqualTo(row);
            assertThat(revision(m.o().list())).isEqualTo(revision);
        }

        editOk(m.o(), m.item(), editJson(change, "L", "DRINKS", null, 1));
        assertThat(version(m.item())).isEqualTo(2);
        assertThat(itemRow(m.item()).get("name")).isEqualTo(change);
    }

    /** A stale version with the same values → 409, not 200 (the version is checked before the same values). */
    @Test
    void br14_staleVersionWithSameValues_409() throws Exception {
        Milk m = milk();
        String itemXmin = xmin("items", m.item());
        String listXmin = xmin("week_lists", m.o().list());

        MvcResult result = edit(m.o(), m.item(), sameValuesJson("milk", 1)).andExpect(status().isConflict()).andReturn();

        JSONAssert.assertEquals(STALE_VERSION, body(result), true);
        assertThat(xmin("items", m.item())).isEqualTo(itemXmin);
        assertThat(xmin("week_lists", m.o().list())).isEqualTo(listXmin);
        editOk(m.o(), m.item(), sameValuesJson("milk", 0));
    }

    /** The edit appears in the active list as returned. */
    @Test
    void fr14_editedItem_inTheActiveListAsReturned() throws Exception {
        Milk m = milk();

        String edited = body(editOk(m.o(), m.item(), editJson("Oat milk", "L", "DAIRY_EGGS", "2%", 0)));

        String list = body(getActive(m.o().user(), m.o().group()).andExpect(status().isOk()).andReturn());
        JSONAssert.assertEquals("{\"items\":[" + edited + "]}", list, false);
    }
}
