package io.github.shtaigen.reshima.list;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.test.web.servlet.MvcResult;

/** BR-06 duplicates with the BR-13 normalization (ADR-009, ADR-007, ADR-005 {@code duplicate}). */
class DuplicateItemTest extends ListApiTest {

    /** 409 with the existing item; nothing written; then {@code ADD_SEPARATE} (only the cause removed) → 201. */
    MvcResult assertDuplicate(Owner o, String bodyJson, long existing) throws Exception {
        List<?> before = state(o.group());
        long revision = revision(o.list());

        MvcResult result = addItem(o, bodyJson).andExpect(status().isConflict()).andReturn();

        JSONAssert.assertEquals(duplicateBody(itemJson(existing)), body(result), true);
        assertThat(state(o.group())).isEqualTo(before);
        assertThat(revision(o.list())).isEqualTo(revision);
        return result;
    }

    @Test
    void br06_sameName_409WithTheExistingItem_exactly_nothingWritten() throws Exception {
        Owner o = owner("Mom");
        String created = body(addItem(o, json(Map.of("name", "Milk", "quantity", 2, "unit", "L",
                "category", "DAIRY_EGGS", "note", "blue"))).andExpect(status().isCreated()).andReturn());
        long existing = ((Number) JsonPath.read(created, "$.id")).longValue();

        MvcResult result = assertDuplicate(o, nameJson("Milk"), existing);

        // `duplicate` is serialized exactly like an item of the list (and of the 201)
        JSONAssert.assertEquals(duplicateBody(created), body(result), true);
        assertThat(body(result)).contains("\"quantity\":2.00");
        addItem(o, json(Map.of("name", "Milk", "onDuplicate", "ADD_SEPARATE"))).andExpect(status().isCreated());
        assertThat(itemCount(o.list())).isEqualTo(2);
    }

    /** The match is on the normalized name: case, spaces and niqqud do not matter. */
    @Test
    void br13_matchAfterNormalization() throws Exception {
        Owner o = owner("Mom");
        long milk = insertItem(o.list(), "milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        long chalav = insertItem(o.list(), "חלב", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);

        assertDuplicate(o, nameJson("  MILK "), milk);
        assertDuplicate(o, nameJson("חָלָב"), chalav);
        // the cause removed: a different name is added
        addItem(o, nameJson("  MILKS ")).andExpect(status().isCreated());
    }

    /** A BOUGHT item is not a duplicate (BR-06). */
    @Test
    void br06_boughtItem_notADuplicate_201() throws Exception {
        Owner o = owner("Mom");
        insertItem(o.list(), "Milk", ItemStatus.BOUGHT, Category.DAIRY_EGGS, DEFAULT_NOW);

        addItem(o, nameJson("milk")).andExpect(status().isCreated());

        assertThat(itemCount(o.list())).isEqualTo(2);
        assertThat(revision(o.list())).isEqualTo(1);
    }

    /** Only items of the list itself count: a NEEDED item of the group's archived list is not a duplicate. */
    @Test
    void br06_itemOfAnArchivedList_notADuplicate_201() throws Exception {
        Owner o = owner("Mom");
        insertItem(o.list(), "Milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        long active = archiveAndStartNew(o.group(), o.list(), DEFAULT_NOW.plusSeconds(60));

        addItem(o.user(), o.group(), active, nameJson("Milk")).andExpect(status().isCreated());

        assertThat(itemCount(active)).isEqualTo(1);
        assertThat(itemCount(o.list())).isEqualTo(1);
    }

    /** Several NEEDED duplicates: the first by created_at, then id (two with the same created_at). */
    @Test
    void br06_severalNeeded_theFirstByCreatedAtThenId() throws Exception {
        Owner o = owner("Mom");
        insertItem(o.list(), "milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW.plusSeconds(10));
        long first = insertItem(o.list(), "Milk", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);
        insertItem(o.list(), "MILK", ItemStatus.NEEDED, Category.DAIRY_EGGS, DEFAULT_NOW);

        assertDuplicate(o, nameJson("milk"), first);
    }

    /** ADD_SEPARATE inserts a second row with the same normalized name. */
    @Test
    void adr009_addSeparate_twoRows() throws Exception {
        Owner o = owner("Mom");
        addItem(o, nameJson("Milk")).andExpect(status().isCreated());

        addItem(o, json(Map.of("name", "milk", "onDuplicate", "ADD_SEPARATE"))).andExpect(status().isCreated());

        assertThat(itemRows(o.list())).extracting(row -> row.get("name_normalized")).containsExactly("milk", "milk");
        assertThat(revision(o.list())).isEqualTo(2);
    }
}
